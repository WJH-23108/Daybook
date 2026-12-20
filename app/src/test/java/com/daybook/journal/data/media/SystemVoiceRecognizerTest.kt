package com.daybook.journal.data.media

import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.util.concurrent.TimeUnit

/**
 * 系统语音「一次静音就催用户再说一次」的回归测试。
 *
 * 手机厂商的 SpeechRecognizer 在用户停顿一下之后，常常回调 NO_MATCH / SPEECH_TIMEOUT。
 * 现在的约定跟频谱共用同一份实时音量：还检测得到人声就一直听；人声消失后等 10 秒；
 * 刚打开还没开口的等待是 5 秒。一次 NO_MATCH 只重新开始听，不直接收尾。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SystemVoiceRecognizerTest {

    private lateinit var recognizer: SystemVoiceRecognizer
    private var doneText: String? = null
    private var errorText: String? = null
    private var doneCount = 0
    private val transcripts = mutableListOf<String>()

    @Before
    fun setUp() {
        ShadowSpeechRecognizer.reset()
        doneText = null
        errorText = null
        doneCount = 0
        transcripts.clear()
        recognizer = SystemVoiceRecognizer(ApplicationProvider.getApplicationContext<Context>())
    }

    private fun requestStart() {
        recognizer.start(
            onReady = {},
            onLevel = {},
            onTranscript = { transcripts.add(it) },
            onDone = {
                doneText = it
                doneCount++
            },
            onError = { errorText = it },
        )
    }

    private fun start() {
        requestStart()
        idle(48) // 启动是延后一小会儿的，先让「准备中」画出来
    }

    private fun shadow(): ShadowSpeechRecognizer =
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    /**
     * Robolectric 的 ShadowSpeechRecognizer 没有 `triggerOnBeginningOfSpeech()`，
     * 但状态里存着真的 listener —— 取出来直接触发它。
     */
    private fun speechListener(): RecognitionListener {
        val state = ShadowSpeechRecognizer::class.java.getDeclaredField("state")
            .apply { isAccessible = true }
            .get(shadow())
        return state.javaClass.getDeclaredField("recognitionListener")
            .apply { isAccessible = true }
            .get(state) as RecognitionListener
    }

    private fun idle(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    private fun results(text: String): Bundle = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    @Test
    fun `no match while the user is still speaking does not end the session, and a result waits five seconds`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        shadow.triggerOnPartialResults(results("今天去了"))
        shadow.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)

        assertThat(doneText).isNull()
        assertThat(errorText).isNull()

        idle(150) // 等它自动重新开始听
        shadow.triggerOnResults(results("今天去了图书馆"))
        // 出字不等于说完了：还要再等 5 秒
        assertThat(doneText).isNull()

        idle(5_200)
        assertThat(doneText).isEqualTo("今天去了图书馆")
        assertThat(doneCount).isEqualTo(1)
    }

    @Test
    fun `speech timeout and empty final result keep the session alive`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        shadow.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        assertThat(doneText).isNull()

        idle(150)
        shadow.triggerOnResults(results(""))
        assertThat(doneText).isNull()

        idle(150)
        shadow.triggerOnResults(results("终于说完了"))
        assertThat(doneText).isNull()

        idle(5_200)
        assertThat(doneText).isEqualTo("终于说完了")
    }

    @Test
    fun `an engine that fails instantly over and over is not restarted forever`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())

        repeat(5) { index ->
            shadow.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
            if (index < 4) {
                assertThat(doneText).isNull()
                idle(150)
            }
        }

        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `stopping after some partial text returns that text instead of asking again`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        shadow.triggerOnPartialResults(results("写了一半"))
        recognizer.stop()
        idle(10)

        shadow.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)

        assertThat(doneText).isEqualTo("写了一半")
        assertThat(errorText).isNull()
    }

    @Test
    fun `pure silence ends the session after five seconds`() {
        start()
        shadow().triggerOnReadyForSpeech(Bundle())

        idle(4_800)
        assertThat(doneText).isNull()

        idle(400)
        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `after voice has been detected but no text arrives, silence ends after ten seconds, not five`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()

        idle(3_000)
        shadow.triggerOnRmsChanged(3f) // 频谱检测到人声

        idle(9_000) // 早就超过一开始的 5 秒了，但离「无人声 10 秒」还差一点
        assertThat(doneText).isNull()

        idle(1_200)
        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `recognized text shortens the wait to five seconds`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()

        idle(3_000)
        shadow.triggerOnPartialResults(results("说了一句"))

        idle(4_000) // 如果还按 10 秒算，这时不该结束
        assertThat(doneText).isNull()

        idle(1_500) // 出字后 5 秒到点
        assertThat(doneText).isEqualTo("说了一句")
    }

    @Test
    fun `speaking again after a round finished appends to the earlier text instead of replacing it`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()
        shadow.triggerOnPartialResults(results("第一句"))
        shadow.triggerOnResults(results("第一句"))

        idle(400) // 引擎重新开始听
        speechListener().onBeginningOfSpeech()
        shadow.triggerOnRmsChanged(3f)
        shadow.triggerOnPartialResults(results("第二句"))
        shadow.triggerOnResults(results("第二句"))

        assertThat(transcripts.last()).isEqualTo("第一句第二句")
        assertThat(doneText).isNull()

        idle(5_200)
        assertThat(doneText).isEqualTo("第一句第二句")
    }

    @Test
    fun `talking for longer than ten seconds is never cut off, and the countdown starts after speech ends`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()

        // 连续说 14 秒，每 0.7 秒都有音量回调（频谱一直在动）
        repeat(20) {
            idle(700)
            shadow.triggerOnRmsChanged(3f)
        }
        assertThat(doneText).isNull()

        shadow.triggerOnPartialResults(results("我还在说"))
        shadow.triggerOnEndOfSpeech()

        idle(9_800)
        assertThat(doneText).isNull()

        idle(300)
        assertThat(doneText).isEqualTo("我还在说")
    }

    @Test
    fun `voice detected again during the ten second grace period cancels the timeout`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()

        shadow.triggerOnRmsChanged(3f)
        idle(9_000)
        shadow.triggerOnRmsChanged(3f) // 又说话了：重新给 10 秒

        idle(5_000)
        assertThat(doneText).isNull() // 已经超过第一次的 10 秒截止了

        idle(5_200)
        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `a beginning-of-speech callback also switches the wait from five to ten seconds`() {
        start()
        shadow().triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()

        idle(6_000) // 超过一开始的 5 秒，但人声证据把等待换成了 10 秒
        assertThat(doneText).isNull()

        idle(4_300)
        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `after speech ends there is a fresh ten second silence window`() {
        start()
        shadow().triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()

        idle(3_000)
        speechListener().onEndOfSpeech()

        idle(9_800)
        assertThat(doneText).isNull()

        idle(400)
        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `ambient volume spikes without engine-confirmed speech do not extend the initial five second wait`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())

        repeat(9) {
            idle(500)
            // 底噪 / 环境声也能让音量冲高，但引擎从没报「开始说话」—— 不能拿它一直续时
            shadow.triggerOnRmsChanged(3f)
        }
        assertThat(doneText).isNull()

        idle(600)
        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `after the engine reports speech has ended, ambient volume spikes no longer extend the ten second window`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()
        shadow.triggerOnRmsChanged(3f)
        shadow.triggerOnPartialResults(results("说完了"))
        speechListener().onEndOfSpeech()

        idle(5_000)
        shadow.triggerOnRmsChanged(3f) // 说完之后的突发声，不再续时
        shadow.triggerOnRmsChanged(2f)
        idle(4_000)
        assertThat(doneText).isNull()

        idle(1_300)
        assertThat(doneText).isEqualTo("说完了")
    }

    @Test
    fun `while the engine reports speech in progress, volume above the threshold still extends the countdown`() {
        start()
        val shadow = shadow()
        shadow.triggerOnReadyForSpeech(Bundle())
        speechListener().onBeginningOfSpeech()
        shadow.triggerOnRmsChanged(3f)

        idle(5_000)
        shadow.triggerOnRmsChanged(0.8f) // 说话中，高于阈值 → 还在说

        idle(5_000) // 已经超过第一次的 10 秒截止
        assertThat(doneText).isNull()

        idle(5_300)
        assertThat(doneText).isEqualTo("")
    }

    @Test
    fun `offensive word masking is explicitly turned off`() {
        start()

        val intent = shadow().lastRecognizerIntent
        assertThat(intent).isNotNull()
        assertThat(
            intent.getBooleanExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, true),
        ).isFalse()
    }

    @Test
    fun `cancel before the delayed start runs prevents the recognizer from starting later`() {
        requestStart()
        recognizer.cancel()
        idle(100)

        assertThat(doneText).isNull()
        assertThat(errorText).isNull()
        assertThat(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isNull()
    }

    @Test
    fun `the speech service is not bound synchronously inside the click handler`() {
        requestStart()
        // 点击的那一刻不该做主线程重活：返回后界面先画「准备中」这一帧
        assertThat(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isNull()

        idle(48)
        assertThat(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isNotNull()
    }
}
