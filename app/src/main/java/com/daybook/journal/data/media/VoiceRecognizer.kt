package com.daybook.journal.data.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.daybook.journal.core.util.cleanVoiceText
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.WhisperModel
import com.daybook.journal.data.settings.VoiceModelTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 离线语音识别（Whisper / whisper.cpp）。
 *
 * 为什么从 sherpa-onnx 换成 Whisper：在目标设备上 sherpa-onnx 一碰就闪退，
 * 换一套完全不同的原生实现试试。这个版本自带 `libwhisper.so` 和 `libc++_shared.so`，
 * 不依赖系统里已有的 C++ 运行时。
 *
 * 代价是识别方式仍然是「录完一次性出字」，而且 Whisper 在手机上跑得比实时慢。
 *
 * ## 关于 [trace]
 *
 * 每次进入语音流程都会往 `voice-trace.txt` 里追加一行。原生崩溃（SIGSEGV）不经过
 * Java 的未捕获异常处理器，拿不到堆栈，只能靠「最后写下的那一行」定位。
 */
@Singleton
class VoiceRecognizer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloader: VoiceModelDownloader,
) {

    private var model: WhisperModel? = null

    /** 当前加载的这个模型是哪个档位；换档后要重新加载。 */
    private var loadedTier: VoiceModelTier? = null

    private var recorder: AudioRecord? = null
    private var captureThread: Thread? = null

    @Volatile
    private var capturing = false

    /** 本次录音累积的 PCM（16bit 单声道）。 */
    private val samples = ArrayList<Short>(SAMPLE_RATE * 30)

    private var onFinalResult: ((String) -> Unit)? = null
    private var onErrorResult: ((String) -> Unit)? = null

    /** 识别在后台协程里跑；调用方 `stop()` 之后不用等。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val traceFile: File get() = File(context.filesDir, TRACE_FILE)

    /** 指定档位的模型是否已经下完整（不代表已加载进内存）。 */
    fun isModelReadyFor(tier: VoiceModelTier): Boolean = downloader.isReadyFor(tier)

    /** 下载模型。返回 `null` 表示成功，否则是失败原因。 */
    suspend fun downloadModel(onProgress: (Int) -> Unit): String? =
        downloader.download(onProgress)

    /**
     * 加载模型。
     *
     * 返回 `null` 表示成功；[ERROR_MODEL_MISSING] 表示模型还没下载；其余是失败原因。
     * 抓 `Throwable`：native 加载失败抛的是 `UnsatisfiedLinkError`（Error 不是 Exception）。
     */
    suspend fun prepare(): String? {
        trace("prepare: 开始")
        return try {
            withContext(Dispatchers.IO) {
                // 直接从设置里取当前档位，而不是读下载器里异步更新的缓存 ——
                // 刚启动就点麦克风时缓存可能还是默认值，会去检查错的文件
                val currentTier = downloader.resolveTier()

                // 已经加载的就是当前档位 → 直接复用
                if (model != null && loadedTier == currentTier) {
                    trace("prepare: 已加载，直接复用")
                    return@withContext null
                }
                // 换过档位：旧模型不再对应当前设置，先放掉
                val stale = model
                if (stale != null) {
                    trace("prepare: 档位变化 ${loadedTier}→${currentTier}，释放旧模型")
                    runCatching { Whisper.releaseModel(stale) }
                    model = null
                    loadedTier = null
                }

                trace("prepare: 检查模型文件 tier=$currentTier")
                if (!downloader.isReadyFor(currentTier)) {
                    trace("prepare: 模型未下载")
                    return@withContext ERROR_MODEL_MISSING
                }

                trace("prepare: 清理旧目录")
                downloader.cleanupLegacy()

                trace("prepare: 加载模型（会加载原生库）")
                val loaded = Whisper.loadModel(context, downloader.modelFile(currentTier).absolutePath)
                trace("prepare: 加载完成 isValid=${loaded.isValid}")
                model = loaded
                loadedTier = currentTier
                null
            }
        } catch (e: CancellationException) {
            trace("prepare: 被取消")
            throw e
        } catch (e: Throwable) {
            trace("prepare: 异常 ${e.javaClass.name}: ${e.message}")
            "${e.javaClass.simpleName}: ${e.message ?: "无详细信息"}"
        }
    }

    /**
     * 开始录音。
     *
     * [onPartial] 回调「已录秒数」—— Whisper 不是流式的，给不了中间文字。
     * [onLevel] 回调当前音量（0..1），给界面画随声音起伏的频谱；在录音线程上回调。
     */
    fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit,
        onLevel: (Float) -> Unit = {},
    ) {
        trace("start: 开始")
        try {
            if (model == null) {
                trace("start: 模型未加载")
                onError(ERROR_MODEL_MISSING)
                return
            }

            trace("start: 释放上一轮")
            stopInternal()

            onFinalResult = onFinal
            onErrorResult = onError

            trace("start: 打开麦克风")
            if (!openRecorder()) {
                trace("start: 麦克风打开失败")
                onError("无法启动麦克风")
                return
            }

            trace("start: 启动录音线程")
            capturing = true
            captureThread = Thread({
                val buffer = ShortArray(READ_BUFFER_SIZE)
                var reportedSecond = -1
                var smoothedLevel = 0f
                while (capturing) {
                    val read = recorder?.read(buffer, 0, buffer.size) ?: break
                    if (read <= 0) continue
                    synchronized(samples) {
                        for (i in 0 until read) samples.add(buffer[i])
                    }

                    /*
                     * 实时音量 → 0..1，给频谱动画用。
                     *
                     * 先用 RMS 衡量这一小段的响度，再开方放大弱音（人声的 RMS 通常
                     * 只有满量程的百分之几，不开方几乎看不出起伏）；起音即跟、回落平滑，
                     * 频谱才不会一说话就抖成锯齿。
                     */
                    var sum = 0.0
                    for (i in 0 until read) {
                        val v = buffer[i] / 32768.0
                        sum += v * v
                    }
                    val rms = kotlin.math.sqrt(sum / read).toFloat()
                    val raw = (kotlin.math.sqrt(rms) * 1.6f).coerceIn(0f, 1f)
                    smoothedLevel = if (raw > smoothedLevel) {
                        raw
                    } else {
                        smoothedLevel * 0.80f + raw * 0.20f
                    }
                    onLevel(smoothedLevel)

                    val seconds = synchronized(samples) { samples.size } / SAMPLE_RATE
                    if (seconds != reportedSecond) {
                        reportedSecond = seconds
                        onPartial(seconds.toString())
                    }
                }
            }, "daybook-voice-capture").apply { isDaemon = true }

            captureThread?.start()
            trace("start: 录音中")
        } catch (e: Throwable) {
            trace("start: 异常 ${e.javaClass.name}: ${e.message}")
            onError("启动录音失败：${e.javaClass.simpleName}: ${e.message ?: ""}")
        }
    }

    /**
     * 停止录音并开始识别。结果走 [start] 里注册的 `onFinal`。
     *
     * Whisper 要的是音频文件，所以先落成 WAV 再交给它。
     */
    fun stop() {
        trace("stop: 开始")
        try {
            val thread = captureThread
            capturing = false
            thread?.join(1_500)

            val pcm = synchronized(samples) {
                val out = ShortArray(samples.size)
                for (i in samples.indices) out[i] = samples[i]
                samples.clear()
                out
            }
            trace("stop: 收到 ${pcm.size} 个采样点")

            releaseRecorder()

            val finalCallback = onFinalResult
            val errorCallback = onErrorResult
            onFinalResult = null
            onErrorResult = null

            if (pcm.isEmpty()) {
                trace("stop: 没有录到声音")
                finalCallback?.invoke("")
                return
            }

            val loaded = model ?: run {
                trace("stop: 模型不见了")
                errorCallback?.invoke(ERROR_MODEL_MISSING)
                return
            }

            scope.launch {
                var wavFile: File? = null
                try {
                    trace("decode: 写 WAV")
                    wavFile = File(context.cacheDir, "voice-${System.currentTimeMillis()}.wav")
                    writeWav(wavFile, pcm)

                    trace("decode: 转写开始")
                    val result = Whisper.transcribe(
                        loaded,
                        wavFile.absolutePath,
                        WhisperConfig(language = LANGUAGE),
                    )
                    // 先擦掉口语里的重复和语气词再交出去；
                    // 这一步不补标点、不改语序，只做能确定做对的清理
                    val cleaned = cleanVoiceText(result.text)
                    trace(
                        "decode: 完成，原文 ${result.text.length} 字 → 清理后 ${cleaned.length} 字，" +
                            "耗时 ${result.processingTimeMs}ms",
                    )
                    finalCallback?.invoke(cleaned)
                } catch (e: CancellationException) {
                    trace("decode: 取消")
                    throw e
                } catch (e: Throwable) {
                    trace("decode: 异常 ${e.javaClass.name}: ${e.message}")
                    errorCallback?.invoke("识别失败：${e.javaClass.simpleName}: ${e.message ?: ""}")
                } finally {
                    runCatching { wavFile?.delete() }
                }
            }
        } catch (e: Throwable) {
            trace("stop: 异常 ${e.javaClass.name}: ${e.message}")
            onErrorResult?.invoke("停止录音失败：${e.javaClass.simpleName}: ${e.message ?: ""}")
        }
    }

    /** 放弃本次录音，不留结果。 */
    fun cancel() {
        trace("cancel")
        onFinalResult = null
        onErrorResult = null
        try {
            stopInternal()
        } catch (e: Throwable) {
            trace("cancel: 异常 ${e.javaClass.name}: ${e.message}")
        }
    }

    /**
     * 把 16bit 单声道 PCM 写成 WAV。
     *
     * 手写 44 字节头而不是引入音频库：格式是固定的，多一个依赖不值得。
     * WAV 的所有整数字段都是**小端序**，而 `RandomAccessFile.writeInt` 写的是大端，
     * 所以要逐字节自己拼。
     */
    private fun writeWav(file: File, pcm: ShortArray) {
        val dataSize = pcm.size * 2
        RandomAccessFile(file, "rw").use { out ->
            out.writeBytes("RIFF")
            out.writeIntLE(36 + dataSize)
            out.writeBytes("WAVE")
            out.writeBytes("fmt ")
            out.writeIntLE(16)
            out.writeShortLE(1) // PCM
            out.writeShortLE(1) // 单声道
            out.writeIntLE(SAMPLE_RATE)
            out.writeIntLE(SAMPLE_RATE * 2) // 每秒字节数
            out.writeShortLE(2) // 每帧字节数
            out.writeShortLE(16) // 位深
            out.writeBytes("data")
            out.writeIntLE(dataSize)

            val buffer = ByteArray(dataSize)
            for (i in pcm.indices) {
                val v = pcm[i].toInt()
                buffer[i * 2] = (v and 0xFF).toByte()
                buffer[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            out.write(buffer)
        }
    }

    private fun RandomAccessFile.writeIntLE(value: Int) {
        write(value and 0xFF)
        write((value shr 8) and 0xFF)
        write((value shr 16) and 0xFF)
        write((value shr 24) and 0xFF)
    }

    private fun RandomAccessFile.writeShortLE(value: Int) {
        write(value and 0xFF)
        write((value shr 8) and 0xFF)
    }

    /** 把执行到哪一步记下来。诊断代码自己不能把主流程拖垮，所以整段吞异常。 */
    private fun trace(step: String) {
        runCatching {
            traceFile.appendText("${System.currentTimeMillis()} $step\n")
        }
    }

    private fun stopInternal() {
        capturing = false
        captureThread?.join(1_500)
        captureThread = null
        releaseRecorder()
        synchronized(samples) { samples.clear() }
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            trace("openRecorder: getMinBufferSize 返回 $minBuffer")
            return false
        }

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuffer * 4,
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            trace("openRecorder: state=${record.state}")
            record.release()
            return false
        }
        record.startRecording()
        recorder = record
        return true
    }

    private fun releaseRecorder() {
        recorder?.let {
            runCatching { it.stop() }
            it.release()
        }
        recorder = null
    }

    companion object {
        /** [prepare] 返回这个值，表示模型还没下载。 */
        const val ERROR_MODEL_MISSING = "MODEL_MISSING"

        /** 诊断文件；设置页会读它。 */
        const val TRACE_FILE = "voice-trace.txt"

        /** Whisper 内部按 16k 处理；这里录 16k 免得多一次重采样。 */
        const val SAMPLE_RATE = 16000

        /** 识别语言。中文。 */
        const val LANGUAGE = "zh"

        /** 一次从 AudioRecord 读多少个采样点（约 64ms）。 */
        const val READ_BUFFER_SIZE = 1024
    }
}
