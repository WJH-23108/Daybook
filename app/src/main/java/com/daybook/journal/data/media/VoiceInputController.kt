package com.daybook.journal.data.media

import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.data.settings.VoiceEngine
import com.daybook.journal.data.settings.VoiceModelTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 语音输入的调度器：按设置把请求分给「系统语音」或「离线 Whisper」。
 *
 * 两条路对界面暴露的是同一组回调（onReady / onLevel / onPartial / onTranscript / onDone / onError），
 * 所以页面和弹窗完全不用关心当前用的是哪套引擎：
 *
 *   · 系统语音：不用下载，边说边出字（onTranscript），音量来自引擎的 onRmsChanged；
 *   · 离线 Whisper：要先把模型下完整，录完再转写（onPartial 给的是已录秒数）。
 *
 * 设置里选了系统语音、但这台设备没有系统识别服务时，自动落回离线模型。
 */
@Singleton
class VoiceInputController @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val offline: VoiceRecognizer,
    private val system: SystemVoiceRecognizer,
) {

    private enum class Active { NONE, SYSTEM, OFFLINE }

    @Volatile
    private var active = Active.NONE

    /**
     * 每次 start 拿一个递增的编号。取消（或开始新的一轮）会让旧编号失效 ——
     * 特别是离线模型加载是耗时的挂起调用，用户在「准备中」点了完成时，
     * 加载返回后不能再自己开始录音 / 回调 onReady。
     */
    private var session = 0
    private var starting = false
    private var ready = false

    /** 缓存系统语音服务是否可用：点麦克风时不再同步跑一次包管理查询。 */
    @Volatile
    private var systemAvailableCache: Boolean? = null

    /** 这台设备是否有系统语音识别服务（设置页用来决定「系统语音」选项能不能选）。 */
    fun isSystemAvailable(): Boolean =
        systemAvailableCache ?: system.isAvailable().also { systemAvailableCache = it }

    /**
     * 在 IO 线程上核对系统语音服务，并把结果缓存下来。
     *
     * `SpeechRecognizer.isRecognitionAvailable` 背后是一次包管理查询，放在主线程上
     * 就是用户点击麦克风之后「卡一下」的来源之一。
     */
    private suspend fun systemAvailableOffMain(): Boolean {
        systemAvailableCache?.let { return it }
        val available = withContext(Dispatchers.IO) {
            runCatching { system.isAvailable() }.getOrDefault(false)
        }
        systemAvailableCache = available
        return available
    }

    /** 当前实际生效的引擎。 */
    suspend fun effectiveEngine(): VoiceEngine {
        val preferred = settingsRepository.settings.first().voiceEngine
        return if (preferred == VoiceEngine.SYSTEM && systemAvailableOffMain()) {
            VoiceEngine.SYSTEM
        } else {
            VoiceEngine.OFFLINE
        }
    }

    /** 当前设置下是否正在用系统语音（设置页/提示用）。 */
    suspend fun isUsingSystem(): Boolean = effectiveEngine() == VoiceEngine.SYSTEM

    suspend fun start(
        onReady: () -> Unit,
        onLevel: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onTranscript: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val token = ++session
        starting = true
        ready = false
        val engine = effectiveEngine()
        if (token != session) return

        when (engine) {
            VoiceEngine.SYSTEM -> {
                active = Active.SYSTEM
                system.start(
                    onReady = {
                        if (token == session) {
                            ready = true
                            starting = false
                            onReady()
                        }
                    },
                    onLevel = { value -> if (token == session) onLevel(value) },
                    onTranscript = { text -> if (token == session) onTranscript(text) },
                    onDone = { text ->
                        if (token == session) {
                            active = Active.NONE
                            starting = false
                            ready = false
                            onDone(text)
                        }
                    },
                    onError = { message ->
                        if (token == session) {
                            active = Active.NONE
                            starting = false
                            ready = false
                            onError(message)
                        }
                    },
                )
            }

            VoiceEngine.OFFLINE -> {
                active = Active.OFFLINE
                val reason = try {
                    offline.prepare()
                } catch (e: CancellationException) {
                    active = Active.NONE
                    starting = false
                    throw e
                }
                // 加载模型期间用户已经取消 / 开始了新一轮：悄悄收场，别把弹窗又顶出来
                if (token != session) return
                if (reason != null) {
                    active = Active.NONE
                    starting = false
                    // 模型没下（ERROR_MODEL_MISSING）原样透传：界面据此弹下载引导
                    onError(reason)
                    return
                }
                // 打开麦克风 / 建录音线程都是阻塞活，放 IO 线程做：
                // 原先在准备完之后回到主线程才做，用户会看到弹窗出来后卡一下
                withContext(Dispatchers.IO) {
                    offline.start(
                        onPartial = { value -> if (token == session) onPartial(value) },
                        onFinal = { text ->
                            if (token == session) {
                                active = Active.NONE
                                starting = false
                                ready = false
                                onDone(text)
                            }
                        },
                        onError = { message ->
                            if (token == session) {
                                active = Active.NONE
                                starting = false
                                ready = false
                                onError(message)
                            }
                        },
                        onLevel = { value -> if (token == session) onLevel(value) },
                    )
                }
                if (token != session) {
                    // 在这两行之间被取消：把刚开起来的录音收掉
                    offline.cancel()
                    return
                }
                // offline.start 也可能同步报错（例如麦克风打开失败）：那已经走过 onError 了，
                // 不能再补一个 onReady 把界面顶回「正在听」
                if (active != Active.OFFLINE) return
                ready = true
                starting = false
                onReady()
            }
        }
    }

    /** 说完了，让当前引擎收尾并出结果。 */
    fun stop() {
        // 还在准备（加载模型 / 启动系统引擎）时点完成，意思是「算了」，
        // 不是「说完了」—— 取消掉，别等准备完自己开始听
        if (starting && !ready) {
            cancel()
            return
        }
        when (active) {
            Active.SYSTEM -> system.stop()
            Active.OFFLINE -> offline.stop()
            Active.NONE -> Unit
        }
    }

    /** 放弃本次会话（离开页面等）。 */
    fun cancel() {
        session++
        starting = false
        ready = false
        when (active) {
            Active.SYSTEM -> system.cancel()
            Active.OFFLINE -> offline.cancel()
            Active.NONE -> Unit
        }
        active = Active.NONE
    }

    fun isModelReadyFor(tier: VoiceModelTier): Boolean = offline.isModelReadyFor(tier)

    suspend fun downloadModel(onProgress: (Int) -> Unit): String? = offline.downloadModel(onProgress)
}
