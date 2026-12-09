package com.daybook.journal.data.media

import android.content.Context
import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.data.settings.VoiceModelTier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 下载离线识别模型（Whisper）。
 *
 * 模型不进 APK —— 141MB / 465MB 塞进去安装包就没法看了，而绝大多数人只下这一次。
 * **下过一次之后完全离线**：识别时只读本地文件，不碰网络。
 *
 * 地址用 hf-mirror（HuggingFace 的国内镜像）：官方源在国内基本连不上。
 *
 * 档位由 [SettingsRepository] 决定，这里只负责按当前档位拼文件名和地址。
 */
@Singleton
class VoiceModelDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
    settingsRepository: SettingsRepository,
) {

    /** 当前档位。设置变化时由 [init] 里的订阅更新。 */
    @Volatile
    private var tier: VoiceModelTier = VoiceModelTier.SMALL

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            var previous: VoiceModelTier? = null
            settingsRepository.settings.collect { settings ->
                tier = settings.voiceModelTier
                if (previous != null && previous != tier) {
                    // 换档了：把别的档位留下的文件删掉，不然白占几百 MB
                    VoiceModelTier.entries.filter { it != tier }.forEach { other ->
                        runCatching { File(dir(), other.fileName).delete() }
                        runCatching { File(dir(), "${other.fileName}.part").delete() }
                    }
                }
                previous = tier
            }
        }
    }

    fun currentTier(): VoiceModelTier = tier

    fun modelFile(): File = File(dir(), tier.fileName)

    private fun dir(): File = File(context.filesDir, MODEL_DIR)

    private fun partFile(): File = File(dir(), "${tier.fileName}.part")

    /** 文件在、且大小不像半截文件，才算可用。 */
    fun isReady(): Boolean = modelFile().length() >= tier.minBytes

    /**
     * 清掉前面几代引擎留下的模型目录。
     *
     * · `vosk-model` —— 0.13.0 之前的 Vosk，解压出来 65MB
     * · `sensevoice` —— 0.13.x 的 sherpa-onnx，228MB
     */
    fun cleanupLegacy() {
        LEGACY_DIRS.forEach { name ->
            runCatching {
                val legacy = File(context.filesDir, name)
                if (legacy.exists()) legacy.deleteRecursively()
            }
        }
    }

    /**
     * 下载当前档位的模型。返回 `null` 表示成功，否则返回具体原因。
     *
     * [onProgress] 传 0..100；总长度未知时传 -1。
     *
     * 支持断点续传：中途失败会把已下的字节留在 `.part` 里，下次接着下。
     */
    suspend fun download(onProgress: (Int) -> Unit): String? = withContext(Dispatchers.IO) {
        try {
            dir().mkdirs()
            if (isReady()) return@withContext null

            val reason = fetch(urlFor(tier), modelFile(), "模型", onProgress)
            if (reason != null) return@withContext reason

            if (!isReady()) return@withContext "下载完成但文件不完整，请重试"
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            "${e.javaClass.simpleName}: ${e.message ?: "无详细信息"}"
        }
    }

    /** 单文件下载 + 断点续传。返回 `null` 表示成功。 */
    private suspend fun fetch(
        url: String,
        target: File,
        label: String,
        onProgress: (Int) -> Unit,
    ): String? {
        val part = partFile()
        var startAt = if (part.exists()) part.length() else 0L

        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            if (startAt > 0) setRequestProperty("Range", "bytes=$startAt-")
        }

        try {
            val code = connection.responseCode
            val resumeSupported = code == HttpURLConnection.HTTP_PARTIAL
            if (code != HttpURLConnection.HTTP_OK && !resumeSupported) {
                return "$label 下载失败（HTTP $code）"
            }
            // 服务端不认 Range，只能从零开始
            if (!resumeSupported) startAt = 0L

            val contentLength = connection.contentLength.coerceAtLeast(0) + startAt
            var downloaded = startAt

            RandomAccessFile(part, "rw").use { file ->
                file.seek(startAt)
                connection.inputStream.use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var lastReported = -1
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        file.write(buffer, 0, read)
                        downloaded += read

                        val percent = if (contentLength > 0) {
                            ((downloaded * 100) / contentLength).toInt().coerceIn(0, 100)
                        } else {
                            -1
                        }
                        if (percent != lastReported) {
                            lastReported = percent
                            onProgress(percent)
                        }
                    }
                }
            }

            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                part.delete()
            }
            if (target.length() <= 0) return "$label 保存失败"
            return null
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        /** 模型目录名（私有存储下的子目录）。 */
        const val MODEL_DIR = "whisper"

        /** 前面几代引擎的目录，只用于升级后清理。 */
        val LEGACY_DIRS = listOf("vosk-model", "sensevoice")

        const val BUFFER_SIZE = 64 * 1024

        const val USER_AGENT = "Daybook/1.0 (Android)"

        const val BASE_URL = "https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/"

        fun urlFor(tier: VoiceModelTier): String = BASE_URL + tier.fileName
    }
}
