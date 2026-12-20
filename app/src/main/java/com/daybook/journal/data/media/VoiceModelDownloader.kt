package com.daybook.journal.data.media

import android.content.Context
import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.data.settings.VoiceModelTier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 下载离线识别模型（Whisper 的 ggml 量化版）。
 *
 * 模型不进 APK —— 塞进去安装包就要涨几十上百 MB，而绝大多数人只下这一次。
 * **下过一次之后完全离线**：识别时只读本地文件，不碰网络。
 *
 * ## 为什么要自己管下载，而不是交给页面的 ViewModel
 *
 * 之前下载跑在页面的 `viewModelScope` 里：点「后台下载」后只要退出那一页、切走或系统回收
 * 进程，协程就被取消了 —— 用户回来只看到进度没了 / 还是「未下载」，只能从头再来。
 * 现在下载跑在这个单例自己的 [scope] 里：离开页面、切页都不影响；进程被杀后
 * `.part` 留在磁盘上，下次点下载会从断点接着下。
 *
 * ## 网络层的几个坑
 *
 * · 地址用 hf-mirror（HuggingFace 的国内镜像），它会 **308 重定向**到真正的文件地址；
 *   `HttpURLConnection` 不保证跟 308，所以手动跟（顺带保证 Range 头一路带着）。
 * · 服务端不认 `Range` 时返回 200 全量：必须把 `.part` 截断重写，否则旧尾巴会留在文件里。
 * · 下完必须核对**精确字节数** —— 只判断「大于某个值」会把下了一半的文件当成完整的。
 */
@Singleton
class VoiceModelDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** 当前共享的下载任务；多个调用方（设置页 / 语音弹窗）会挂到同一个任务上。 */
    private var job: Deferred<String?>? = null
    private var jobTier: VoiceModelTier? = null

    /** 当前任务的进度（0..100，-1 表示刚开始）。 */
    private val percent = MutableStateFlow(-1)

    init {
        scope.launch {
            // 清掉前几代引擎的目录，以及旧版 f16 模型（换成量化版后不再使用，白占几百 MB）
            cleanupLegacy()

            var previous: VoiceModelTier? = null
            settingsRepository.settings.collect { settings ->
                val current = settings.voiceModelTier
                if (previous != null && previous != current) {
                    // 换档了：停掉旧档位的下载任务，把旧档位的文件删掉，不然白占几百 MB
                    synchronized(lock) {
                        job?.cancel()
                        job = null
                        jobTier = null
                    }
                    deleteOtherTiers(current)
                }
                previous = current
            }
        }
    }

    /** 设置里当前选的档位。 */
    suspend fun resolveTier(): VoiceModelTier = settingsRepository.settings.first().voiceModelTier

    fun modelFile(tier: VoiceModelTier): File = File(dir(), tier.fileName)

    private fun partFile(tier: VoiceModelTier): File = File(dir(), "${tier.fileName}.part")

    private fun dir(): File = File(context.filesDir, MODEL_DIR)

    /** 文件在、且字节数**精确等于**预期，才算可用。半截文件不能拿来加载。 */
    fun isReadyFor(tier: VoiceModelTier): Boolean = modelFile(tier).length() == tier.expectedBytes

    /** 一次下载的尝试次数（断了就从断点重试）。 */
    private val maxAttempts = 3

    /**
     * 下载当前档位的模型。返回 `null` 表示成功，否则返回具体原因。
     *
     * [onProgress] 传 0..100；刚开始时为 -1。
     *
     * 下载任务挂在单例的 [scope] 上，调用方取消（离开页面）**不会**中断下载；
     * 下次再调会挂到同一个任务上继续看进度。支持断点续传，失败自动从断点重试。
     */
    suspend fun download(onProgress: (Int) -> Unit): String? {
        val tier = resolveTier()
        if (isReadyFor(tier)) return null

        val active = synchronized(lock) {
            val existing = job
            if (existing != null && existing.isActive && jobTier == tier) {
                existing
            } else {
                existing?.cancel()
                percent.value = -1
                jobTier = tier
                scope.async {
                    val self = coroutineContext[Job]
                    try {
                        doDownload(tier)
                    } finally {
                        synchronized(lock) {
                            if (job === self) job = null
                        }
                    }
                }.also { job = it }
            }
        }

        return coroutineScope {
            val reporter = launch { percent.collect { onProgress(it) } }
            try {
                active.await()
            } finally {
                reporter.cancel()
            }
        }
    }

    /**
     * 清掉前面几代留下的模型。
     *
     * · `vosk-model` —— 0.13.0 之前的 Vosk，解压出来 65MB
     * · `sensevoice` —— 0.13.x 的 sherpa-onnx，228MB
     * · `ggml-base.bin` / `ggml-small.bin` —— 0.17.0 及之前的 f16 原版，已换成量化版
     */
    fun cleanupLegacy() {
        LEGACY_DIRS.forEach { name ->
            runCatching {
                val legacy = File(context.filesDir, name)
                if (legacy.exists()) legacy.deleteRecursively()
            }
        }
        LEGACY_MODEL_FILES.forEach { name ->
            runCatching { File(dir(), name).delete() }
            runCatching { File(dir(), "$name.part").delete() }
        }
    }

    private fun deleteOtherTiers(keep: VoiceModelTier) {
        VoiceModelTier.entries.filter { it != keep }.forEach { other ->
            runCatching { modelFile(other).delete() }
            runCatching { partFile(other).delete() }
        }
    }

    /** 真正的下载循环：最多试 [maxAttempts] 次，每次从 `.part` 的断点续。 */
    private suspend fun doDownload(tier: VoiceModelTier): String? = withContext(Dispatchers.IO) {
        dir().mkdirs()
        if (isReadyFor(tier)) return@withContext null

        var lastReason = "未知错误"
        for (attempt in 1..maxAttempts) {
            val reason = try {
                fetchOnce(tier)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                "${e.javaClass.simpleName}: ${e.message ?: "无详细信息"}"
            }
            if (reason == null) return@withContext null
            lastReason = reason
            if (attempt < maxAttempts) {
                delay(RETRY_DELAY_MS * attempt)
            }
        }
        lastReason
    }

    /**
     * 下完整个文件（或从断点下到完整）并落盘。返回 `null` 表示成功。
     *
     * 失败时 `.part` 保留，下次调用从它的长度接着下。
     */
    private suspend fun fetchOnce(tier: VoiceModelTier): String? {
        val target = modelFile(tier)
        val part = partFile(tier)
        val expected = tier.expectedBytes

        // 残留的 .part 比目标还大，说明是异常文件（比如旧版本留下的）：丢掉重来
        if (part.exists() && part.length() > expected) part.delete()

        var startAt = if (part.exists()) part.length() else 0L
        var connection = openFollowing(urlFor(tier), startAt)
        try {
            var code = connection.responseCode
            if (code == HTTP_RANGE_NOT_SATISFIABLE && startAt > 0) {
                // 断点信息和服务端对不上：丢掉 .part，从零开始
                part.delete()
                connection.disconnect()
                startAt = 0L
                connection = openFollowing(urlFor(tier), 0L)
                code = connection.responseCode
            }
            val resume = code == HttpURLConnection.HTTP_PARTIAL
            if (code != HttpURLConnection.HTTP_OK && !resume) {
                return "下载失败（HTTP $code）"
            }
            // 服务端不认 Range，只能从零开始
            if (!resume) startAt = 0L
            percent.value = ((startAt * 100) / expected).toInt().coerceIn(0, 100)

            RandomAccessFile(part, "rw").use { file ->
                // 200 全量重下时必须截断，不然上次下载的旧尾巴会留在文件末尾
                if (startAt == 0L) file.setLength(0)
                file.seek(startAt)
                var downloaded = startAt
                var lastPercent = -1
                connection.inputStream.use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        file.write(buffer, 0, read)
                        downloaded += read
                        val p = ((downloaded * 100) / expected).toInt().coerceIn(0, 100)
                        if (p != lastPercent) {
                            lastPercent = p
                            percent.value = p
                        }
                    }
                }
                // 先把数据刷到磁盘再改名：改名是原子的，但数据还在页缓存里时可能留下空文件
                file.fd.sync()
            }
        } finally {
            connection.disconnect()
        }

        val got = part.length()
        if (got < expected) {
            val at = (got * 100 / expected).toInt()
            return "下载中断（已下 $at%），再点一次会接着下"
        }
        if (got != expected) {
            part.delete()
            return "文件大小不对，已清掉重来"
        }

        if (target.exists() && !target.delete()) return "无法覆盖旧文件，请重试"
        if (!part.renameTo(target)) {
            try {
                part.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output, BUFFER_SIZE) }
                }
                part.delete()
            } catch (e: Throwable) {
                runCatching { target.delete() }
                return "保存失败：${e.javaClass.simpleName}"
            }
        }
        if (!isReadyFor(tier)) return "下载完成但校验不通过，请重试"
        percent.value = 100
        return null
    }

    /**
     * 打开连接并手动跟完重定向。
     *
     * 不用 `instanceFollowRedirects`：① 308 不一定被跟；② 跨主机重定向时 Range 头的
     * 保留行为不可靠。手动跟能保证每一跳都带上同一组头。
     */
    private fun openFollowing(url: String, startAt: Long): HttpURLConnection {
        var current = URL(url)
        repeat(MAX_REDIRECTS + 1) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
                // 禁止透明压缩：二进制下载要的是原始字节，Range / 长度才对得上
                setRequestProperty("Accept-Encoding", "identity")
                if (startAt > 0) setRequestProperty("Range", "bytes=$startAt-")
            }
            val code = connection.responseCode
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("重定向缺少地址")
                // URL(base, location) 同时支持绝对地址和相对地址
                current = URL(current, location)
            } else {
                return connection
            }
        }
        throw IOException("重定向次数过多")
    }

    companion object {
        /** 模型目录名（私有存储下的子目录，卸载才清）。 */
        const val MODEL_DIR = "whisper"

        /** 前面几代引擎的目录，只用于升级后清理。 */
        private val LEGACY_DIRS = listOf("vosk-model", "sensevoice")

        /** 旧版 f16 模型文件名，换成量化版后清理掉。 */
        private val LEGACY_MODEL_FILES = listOf("ggml-base.bin", "ggml-small.bin")

        private const val BUFFER_SIZE = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val RETRY_DELAY_MS = 1_000L
        private const val MAX_REDIRECTS = 6
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        private const val USER_AGENT = "Daybook/1.0 (Android)"

        private const val BASE_URL = "https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/"

        fun urlFor(tier: VoiceModelTier): String = BASE_URL + tier.fileName
    }
}
