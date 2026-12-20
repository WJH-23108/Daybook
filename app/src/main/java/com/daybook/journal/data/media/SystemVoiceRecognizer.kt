package com.daybook.journal.data.media

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.daybook.journal.R
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 系统自带的语音识别（Android `SpeechRecognizer`）。
 *
 * 和 [VoiceRecognizer]（本地 Whisper）是两条独立的路径，由 VoiceInputController 按设置选：
 * 这条路**不用下载任何模型**，点开就能说；系统引擎还自带「边说边出字」（partial results）
 * 和实时音量（onRmsChanged），所以体验比「录完再等几秒」更快。
 *
 * 代价是识别质量 / 是否离线取决于手机厂商的引擎：这里用系统**默认**的识别服务，
 * 由厂商决定走本地还是联网。
 *
 * 不强制走设备端（不调 `createOnDeviceSpeechRecognizer`、也不带 `EXTRA_PREFER_OFFLINE`）：
 * 不少机型的设备端服务报「可用」，但对应语言的离线语言包没装，一开口就报
 * LANGUAGE_UNAVAILABLE；系统默认服务会自己选择可用的路径，兼容性好得多。
 *
 * 所有 `SpeechRecognizer` 的创建和调用都必须在主线程 —— 这里统一 post 到主线程，
 * 调用方（ViewModel 的协程）不用关心线程。
 *
 * 另外有两个体验上的处理：
 *   · 启动延后一小会儿：点击麦克风后先让「准备中」的弹窗画出来，再去做绑定系统服务
 *     这些重活，不至于点下去像卡了一下；
 *   · 不因为一次静音就结束：厂商引擎在没听到声音时会较快回调 NO_MATCH / SPEECH_TIMEOUT，
 *     只要用户还没点「完成」，就自动重新听 —— 直到真的识别出文字，或达到整次会话上限
 *     [INITIAL_WAIT_MS] / [VOICE_END_WAIT_MS]。规则直接跟频谱使用的同一份实时音量挂钩：
 *     **只要还检测到人声就不会停**；人声消失后等 [VOICE_END_WAIT_MS]（10 秒）才收尾；
 *     而一开始还没开口的那段等待是 [INITIAL_WAIT_MS]（5 秒）。
 *
 * 语音活动以系统引擎自己的判断为准：onBeginningOfSpeech 到 onEndOfSpeech 之间就是正在说话，
 * 这期间再用与频谱同一份 onRmsChanged 实时音量续时（音量低于阈值 / 安静就让它走到 10 秒）。
 * 说完之后重新给 10 秒；**之后的音量抖动（底噪、环境突发声）不再续时** —— 否则安静的房间
 * 里一直有底噪，倒计时会被无限续上，用户说完也永远结束不了。
 *
 * 出字之后不立刻收尾：引擎给出识别文字（[RECOGNIZED_WAIT_MS]）只是把等待缩短成 5 秒，
 * 期间还能接着补一句 —— 5 秒内没有新的文字才把目前听到的整段交出去。
 */
@Singleton
class SystemVoiceRecognizer @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val main = Handler(Looper.getMainLooper())

    private var recognizer: SpeechRecognizer? = null
    private var callbacks: Callbacks? = null
    private var active = false
    private var readyReported = false

    /**
     * 已经说完、但还留在这次语音输入里的文字。
     *
     * 引擎每识别完一轮就会停一次；我们多等 5 秒是为了让用户接着补。用户补的下一句
     * 如果直接覆盖 `lastPartial`，前面那句就丢了 —— 所以每轮结束把该轮文字并进
     * [accumulated]，下一轮的 partial 显示成「accumulated + 本轮」。
     */
    private var accumulated = ""

    /** 当前这一轮引擎正在出的半句。 */
    private var lastPartial = ""
    private var startTimeout: Runnable? = null
    private var stopTimeout: Runnable? = null
    private var sessionTimeout: Runnable? = null
    private var sessionDeadline = 0L
    private var lastAttemptAt = 0L
    private var rapidFailures = 0
    private var currentIntent: Intent? = null

    /** 系统引擎报告开始说话（onBeginningOfSpeech）之后、报告说完（onEndOfSpeech）之前。 */
    private var engineSpeechActive = false

    /** 上一次「因为出了新文字」而重置倒计时时的那段文字；同样的文字重复上报不算新内容。 */
    private var notedPartial = ""

    /** 用户已经点了「完成」——接下来收到的结果（哪怕是错误）都按最终结果收尾。 */
    private var stopRequested = false

    /**
     * 每次 [start] 的自增令牌。启动是延后执行的：如果这期间用户取消 / 又点了一次，
     * 旧的那次在 Runnable 里发现令牌变了就放弃，不能稍后自己偷偷启动录音。
     */
    @Volatile
    private var pendingStartToken = 0

    private data class Callbacks(
        val onReady: () -> Unit,
        val onLevel: (Float) -> Unit,
        val onTranscript: (String) -> Unit,
        val onDone: (String) -> Unit,
        val onError: (String) -> Unit,
    )

    /** 系统里有没有可用的语音识别服务。 */
    fun isAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    fun start(
        onReady: () -> Unit,
        onLevel: (Float) -> Unit,
        onTranscript: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val token = ++pendingStartToken
        // 先让界面把「准备中」这一帧画出来。创建 / 绑定系统识别服务都在主线程，
        // 紧跟着点击同步做的话，用户看到的就是按下去之后卡一下。
        main.postDelayed({
            if (token != pendingStartToken) return@postDelayed
            startInternal(Callbacks(onReady, onLevel, onTranscript, onDone, onError))
        }, START_DELAY_MS)
    }

    private fun startInternal(cb: Callbacks) {
        releaseInternal()
        callbacks = cb

        val rec = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (t: Throwable) {
            callbacks = null
            cb.onError(context.getString(R.string.voice_system_unavailable))
            return
        }
        recognizer = rec
        rec.setRecognitionListener(listener)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            // 边说边出字：弹窗里能实时看到识别到哪了
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Android 13+ 的 EXTRA_MASK_OFFENSIVE_WORDS 默认是 true —— 会把脏话打码。
            // 日记是用户自己的话，原样保留，不替用户「净化」。
            putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        currentIntent = intent

        try {
            active = true
            readyReported = false
            accumulated = ""
            lastPartial = ""
            stopRequested = false
            rapidFailures = 0
            engineSpeechActive = false
            notedPartial = ""
            val now = SystemClock.uptimeMillis()
            // 还没有检测到人声：给 5 秒开口时间（和「说完之后」的 10 秒不同）
            sessionDeadline = now + INITIAL_WAIT_MS
            lastAttemptAt = now
            rec.startListening(intent)
            scheduleStartTimeout()
            scheduleSessionTimeout()
        } catch (t: Throwable) {
            callbacks = null
            releaseInternal()
            cb.onError(context.getString(R.string.voice_system_unavailable))
        }
    }

    /** 说完，等最终结果。结果走 [start] 里注册的 `onDone`。 */
    fun stop() {
        main.post {
            if (!active || stopRequested) return@post
            val rec = recognizer ?: return@post
            stopRequested = true
            cancelStartTimeout()
            cancelSessionTimeout()
            runCatching { rec.stopListening() }

            // 有的机型 stopListening 后迟迟不回调：用已识别到的片段兜底交差
            cancelStopTimeout()
            val timeout = Runnable {
                stopTimeout = null
                if (active) finishResult(combinedText())
            }
            stopTimeout = timeout
            main.postDelayed(timeout, STOP_TIMEOUT_MS)
        }
    }

    /** 放弃本次录音，不留结果。 */
    fun cancel() {
        pendingStartToken++
        main.post { releaseInternal() }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            markReady()
        }

        override fun onBeginningOfSpeech() {
            engineSpeechActive = true
            markReady()
            noteVoiceEvidence()
        }

        override fun onEndOfSpeech() {
            engineSpeechActive = false
            // 从「说完」这一刻起数 10 秒
            noteVoiceEvidence()
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onRmsChanged(rmsdB: Float) {
            val cb = callbacks ?: return
            // 有的厂商引擎不发 onReadyForSpeech，但音量回调已经在走了；
            // 收到任何「它在工作」的信号就算准备好了，别让兜底超时把好好的识别掐掉
            markReady()
            // 只有引擎确认正在说话（onBeginning 之后、onEnd 之前）时，实时音量才算「还在说」；
            // 说完之后的底噪 / 突发声不再续时，否则 10 秒倒计时永远走不完。
            if (engineSpeechActive && rmsdB >= SPEECH_RMS_DB) noteVoiceEvidence()
            // 系统给的 rmsdB 大致在 -2..10 之间，映射到 0..1 交给频谱
            cb.onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val cb = callbacks ?: return
            markReady()
            val text = bestResult(partialResults)
            if (text.isNotEmpty()) {
                lastPartial = text
                val combined = combinedText()
                cb.onTranscript(combined)
                if (combined != notedPartial) {
                    notedPartial = combined
                    noteRecognizedText()
                }
            }
        }

        override fun onResults(results: Bundle?) {
            if (callbacks == null) return
            // 引擎已经交结果了，这一轮说话结束；后面的等待按「出字 5 秒 / 空结果 10 秒」算
            engineSpeechActive = false
            val text = bestResult(results)
            if (text.isNotEmpty()) {
                // 出字不等于说完了：交出去之前再等 5 秒，用户可能接着补一句。
                // 用户已经点过「完成」时不拖，直接给结果。
                lastPartial = text
                if (stopRequested) {
                    commitRound(text)
                    finishResult(accumulated)
                    return
                }
                // 这一轮说完了：把文字并进已积累部分，而不是覆盖前面那句
                commitRound(text)
                callbacks?.onTranscript(accumulated)
                // 同一段文字被引擎重复上报时不再续时，否则会一直等下去
                if (accumulated != notedPartial) {
                    notedPartial = accumulated
                    noteRecognizedText()
                }
                continueOrFinish()
                return
            }
            when {
                // 用户已经点了完成：中途识别到的片段就是全部结果
                stopRequested -> {
                    commitRound(lastPartial)
                    finishResult(accumulated)
                }
                // 引擎空手而归（静音结束），但前面已经出过字：并进积累区，再等 5 秒
                lastPartial.isNotEmpty() -> {
                    commitRound(lastPartial)
                    callbacks?.onTranscript(accumulated)
                    if (accumulated != notedPartial) {
                        notedPartial = accumulated
                        noteRecognizedText()
                    }
                    continueOrFinish()
                }
                else -> continueOrFinish()
            }
        }

        override fun onError(error: Int) {
            if (callbacks == null) return
            when (error) {
                // 没说话 / 没听清：不算失败。用户还没点完成就重新听，别催他说第二次
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> if (stopRequested) {
                    commitRound(lastPartial)
                    finishResult(accumulated)
                } else {
                    // 这一轮虽然没给最终结果，但半句已经出字了：并进积累区，别丢
                    if (lastPartial.isNotEmpty()) {
                        commitRound(lastPartial)
                        callbacks?.onTranscript(accumulated)
                        if (accumulated != notedPartial) {
                            notedPartial = accumulated
                            noteRecognizedText()
                        }
                    }
                    continueOrFinish()
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    finishError(context.getString(R.string.timeline_voice_denied))

                // 已经停下来等结果，或已经有识别文字：先用已有文字交差，别让一条报错盖掉用户说的话
                else -> if (stopRequested || lastPartial.isNotEmpty()) {
                    commitRound(lastPartial)
                    finishResult(accumulated)
                } else {
                    finishError(context.getString(R.string.voice_system_failed, errorLabel(error)))
                }
            }
        }
    }

    /**
     * 引擎因为静音 / 没匹配上结束，而用户还开着语音：
     * 只要不是坏掉式地秒失败，就隔一小会儿重新开始听；是否收尾看实时人声和等待时限。
     */
    private fun continueOrFinish() {
        if (!active) return
        if (stopRequested) {
            finishResult(combinedText())
            return
        }
        // 引擎在「还在说」的半途中报错 / 空结果：从这一刻起算 10 秒
        if (engineSpeechActive) {
            engineSpeechActive = false
            noteVoiceEvidence()
        }
        val now = SystemClock.uptimeMillis()
        if (now >= sessionDeadline) {
            finishResult(combinedText())
            return
        }
        // 正常静音结束通常要过一两秒；如果每次都在几百毫秒内秒失败，说明引擎本身不可用，
        // 连续几次就收尾，避免在 60 秒里空转几百次。
        rapidFailures = if (now - lastAttemptAt < RAPID_ERROR_MS) rapidFailures + 1 else 0
        if (rapidFailures >= MAX_RAPID_FAILURES) {
            finishResult(combinedText())
            return
        }
        main.postDelayed({ restartListening() }, RESTART_DELAY_MS)
    }

    /** 复用同一个系统识别器，重新进入监听。 */
    private fun restartListening() {
        if (!active || stopRequested) return
        val rec = recognizer ?: return
        val intent = currentIntent ?: return
        cancelStartTimeout()
        lastAttemptAt = SystemClock.uptimeMillis()
        try {
            rec.startListening(intent)
            if (!readyReported) scheduleStartTimeout()
        } catch (t: Throwable) {
            finishError(context.getString(R.string.voice_system_unavailable))
        }
    }

    /** 第一次收到「引擎真的在听」的信号时通知界面进入监听态，且只通知一次。 */
    private fun markReady() {
        val cb = callbacks ?: return
        if (!active || readyReported) return
        readyReported = true
        cancelStartTimeout()
        cb.onReady()
    }

    /**
     * 还检测得到人声（或有同等的语音证据）：把「无人声后 10 秒」的截止时间往后推。
     * 这是唯一会把截止时间设成 10 秒的地方；一开始的 5 秒在 [startInternal] 里，不会被这条延长。
     */
    private fun noteVoiceEvidence() {
        if (!active || stopRequested) return
        sessionDeadline = SystemClock.uptimeMillis() + VOICE_END_WAIT_MS
        scheduleSessionTimeout()
    }

    /**
     * 引擎已经吐出识别文字：把等待缩短成 [RECOGNIZED_WAIT_MS]（5 秒）。
     * 这 5 秒内又出字就重新计时；到点没有新文字，才把目前听到的整段交出去。
     */
    private fun noteRecognizedText() {
        if (!active || stopRequested) return
        sessionDeadline = SystemClock.uptimeMillis() + RECOGNIZED_WAIT_MS
        scheduleSessionTimeout()
    }

    /** 已说完的整段 + 当前这一轮还在出的半句。界面显示和最终结果都用它。 */
    private fun combinedText(): String = joinText(accumulated, lastPartial)

    /**
     * 把当前这一轮的文字并进 [accumulated]。
     *
     * 引擎每识别完一轮就停一次，而我们为了「接着说」会重新开始听。如果不把这一轮的
     * 文字存下来，下一轮会从头覆盖 —— 用户前面说的话就没了。
     */
    private fun commitRound(round: String) {
        accumulated = joinText(accumulated, round)
        lastPartial = ""
    }

    /**
     * 拼接两段话。
     *
     * 中文之间不加空格；两边分别是英文/数字时才补一个空格，免得粘成一个单词。
     * 如果后一段本身就是前一段的前缀（引擎重复上报），返回较长的那个，不重复追加。
     */
    private fun joinText(head: String, tail: String): String {
        val a = head.trim()
        val b = tail.trim()
        if (b.isEmpty()) return a
        if (a.isEmpty()) return b
        if (a.endsWith(b)) return a
        if (b.startsWith(a)) return b
        val needSpace = a.last().isAsciiWord() && b.first().isAsciiWord()
        return if (needSpace) "$a $b" else a + b
    }

    private fun Char.isAsciiWord(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    private fun scheduleStartTimeout() {
        cancelStartTimeout()
        // 有的厂商引擎既不回调 onReady 也不报错：别让界面永远停在「准备中」
        val timeout = Runnable {
            startTimeout = null
            if (active && !readyReported) {
                finishError(context.getString(R.string.voice_system_no_response))
            }
        }
        startTimeout = timeout
        main.postDelayed(timeout, START_TIMEOUT_MS)
    }

    private fun scheduleSessionTimeout() {
        cancelSessionTimeout()
        val timeout = Runnable {
            sessionTimeout = null
            // 注意用 combinedText()：accumulated 里是前面几轮已经说完的话，不能只交当前这轮
            if (active && !stopRequested) finishResult(combinedText())
        }
        sessionTimeout = timeout
        main.postDelayed(timeout, (sessionDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0L))
    }

    private fun bestResult(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            .orEmpty()
            .trim()

    private fun finishResult(text: String) {
        val cb = callbacks
        releaseInternal()
        cb?.onDone(text)
    }

    private fun finishError(message: String) {
        val cb = callbacks
        releaseInternal()
        cb?.onError(message)
    }

    private fun cancelStartTimeout() {
        startTimeout?.let { main.removeCallbacks(it) }
        startTimeout = null
    }

    private fun cancelStopTimeout() {
        stopTimeout?.let { main.removeCallbacks(it) }
        stopTimeout = null
    }

    private fun cancelSessionTimeout() {
        sessionTimeout?.let { main.removeCallbacks(it) }
        sessionTimeout = null
    }

    private fun releaseInternal() {
        cancelStartTimeout()
        cancelStopTimeout()
        cancelSessionTimeout()
        active = false
        readyReported = false
        accumulated = ""
        lastPartial = ""
        stopRequested = false
        rapidFailures = 0
        engineSpeechActive = false
        notedPartial = ""
        currentIntent = null
        callbacks = null
        recognizer?.let { rec ->
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
        recognizer = null
    }

    private fun errorLabel(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "录音出错"
        SpeechRecognizer.ERROR_CLIENT -> "客户端出错"
        SpeechRecognizer.ERROR_NETWORK -> "需要联网"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "网络超时"
        SpeechRecognizer.ERROR_SERVER -> "服务异常"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "识别服务正忙"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "不支持当前语言"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "系统缺少对应语言包"
        else -> "错误码 $code"
    }

    private companion object {
        const val START_DELAY_MS = 48L
        const val START_TIMEOUT_MS = 10_000L
        const val STOP_TIMEOUT_MS = 12_000L

        /** 打开之后还没检测到人声：等 5 秒开口时间，没有就收尾。 */
        const val INITIAL_WAIT_MS = 5_000L

        /** 已经有人声之后：人声不消失就不停；人声消失后等 10 秒再收尾。 */
        const val VOICE_END_WAIT_MS = 10_000L

        /** 引擎已经出了字：再等 5 秒，期间继续听用户有没有补充。 */
        const val RECOGNIZED_WAIT_MS = 5_000L

        /** 静音被引擎结束之后，隔多久重新开始听。 */
        const val RESTART_DELAY_MS = 150L

        /** 距离上次开始听不到这么久就报「没听清」，算秒失败。 */
        const val RAPID_ERROR_MS = 400L
        const val MAX_RAPID_FAILURES = 5

        /**
         * 引擎确认正在说话期间，实时音量高于这个值才算「还检测得到人声」并续时。
         * 安静时 onRmsChanged 仍可能在 0 dB 上下抖，所以不能把阈值压到 0。
         */
        const val SPEECH_RMS_DB = 0.5f
    }
}
