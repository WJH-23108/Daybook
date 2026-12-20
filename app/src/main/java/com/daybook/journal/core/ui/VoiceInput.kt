package com.daybook.journal.core.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.daybook.journal.R
import com.daybook.journal.data.media.VoiceRecognizer
import kotlinx.coroutines.isActive
import kotlin.math.abs

/**
 * 语音输入的六个阶段。
 *
 * [NeedsDownload] 是「模型还没下」——和「正在准备」要分开，前者要用户做决定。
 * [Transcribing] 是「录完了，正在转文字」——Whisper 在手机上比实时慢，
 * 这一段可能有十几秒，必须让用户看见「在干活」，不能一声不响。
 */
enum class VoicePhase { Idle, Preparing, Listening, NeedsDownload, Downloading, Transcribing }

/**
 * 页面只要能开始/停止录音、能把模型下下来就行。
 *
 * 时间线和编辑器各实现一份（各自转给 ViewModel），
 * 权限申请、各种浮层、下载引导这些都只写一份，由 [rememberVoiceInput] 统一处理。
 */
interface VoiceHost {
    fun startVoiceInput(
        onReady: () -> Unit,
        onLevel: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onTranscript: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (String) -> Unit,
    )

    fun stopVoiceInput()

    /** 放弃这次语音输入，识别到的东西全部丢掉。 */
    fun cancelVoiceInput()

    /** 下载识别模型。[onDone] 传 `null` 表示成功。 */
    fun downloadVoiceModel(
        onProgress: (Int) -> Unit,
        onDone: (String?) -> Unit,
    )
}

/** 交给页面的东西：挂到按钮上的 [start]，以及当前状态（用于禁用按钮等）。 */
class VoiceInputState(
    val phase: VoicePhase,
    val text: String,
    val start: () -> Unit,
    val stop: () -> Unit,
)

/**
 * 语音输入的统一入口。挂上就能用：点 [VoiceInputState.start] 会先要权限、再开录音，
 * 说完跑完识别交回 [onResult]。
 *
 * 模型没下时会先弹一个下载确认，下完自动接着录音。
 */
@Composable
fun rememberVoiceInput(
    host: VoiceHost,
    onResult: (String) -> Unit,
): VoiceInputState {
    val context = LocalContext.current
    var phase by remember { mutableStateOf(VoicePhase.Idle) }
    var text by remember { mutableStateOf("") }
    /** 系统语音在听的过程中实时返回的片段（离线 Whisper 不会用这个）。 */
    var transcript by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(-1) }

    /*
     * 实时音量（0..1），驱动「正在听」时的频谱动画。
     *
     * 它只在 Canvas 的绘制 / 帧循环里读取，**不在组合阶段读取** —— 所以回调无论来得多密，
     * 都不会让整个语音弹窗跟着重组；频谱每 70ms 取一次最新值，按帧平滑过去。
     */
    val level = remember { mutableFloatStateOf(0f) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    /**
     * 结束录音。
     *
     * 只有真的在录音时才进入「解析中」——在准备阶段点关闭没什么可解析的，
     * 那时候进等待态只会让对话框凭空多停留一会儿。
     */
    fun stop() {
        val wasListening = phase == VoicePhase.Listening
        host.stopVoiceInput()
        text = ""
        transcript = ""
        level.floatValue = 0f
        phase = if (wasListening) VoicePhase.Transcribing else VoicePhase.Idle
    }

    fun begin() {
        text = ""
        transcript = ""
        level.floatValue = 0f
        phase = VoicePhase.Preparing
        host.startVoiceInput(
            onReady = {
                phase = VoicePhase.Listening
                text = ""
                transcript = ""
            },
            // 音量回调可能来自录音线程 / 主线程：直接写这个不参与组合的 float 状态，
            // 不再为每一次回调往主线程塞一条消息
            onLevel = { value -> level.floatValue = value.coerceIn(0f, 1f) },
            // 离线识别每秒报一次已录秒数，来自录音线程；切回主线程改文字状态
            onPartial = { value -> mainHandler.post { text = value } },
            onTranscript = { transcript = it },
            onDone = { result ->
                phase = VoicePhase.Idle
                text = ""
                transcript = ""
                level.floatValue = 0f
                if (result.isBlank()) {
                    Toast.makeText(context, R.string.timeline_voice_empty, Toast.LENGTH_SHORT).show()
                } else {
                    onResult(result)
                }
            },
            onError = { message ->
                text = ""
                transcript = ""
                level.floatValue = 0f
                if (message == VoiceRecognizer.ERROR_MODEL_MISSING) {
                    // 模型没下：别报错，引导用户去下
                    phase = VoicePhase.NeedsDownload
                } else {
                    phase = VoicePhase.Idle
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    /** 取消这次语音输入：正在录 / 已经识别的都不要了，弹窗直接关掉。 */
    fun cancel() {
        host.cancelVoiceInput()
        text = ""
        transcript = ""
        level.floatValue = 0f
        phase = VoicePhase.Idle
    }

    fun download() {
        progress = -1
        phase = VoicePhase.Downloading
        host.downloadVoiceModel(
            onProgress = { progress = it },
            onDone = { reason ->
                if (reason == null) {
                    Toast.makeText(context, R.string.voice_model_ready, Toast.LENGTH_SHORT).show()
                    // 用户还停在下载框里就接着录音；已经关掉就算了
                    if (phase == VoicePhase.Downloading) begin()
                    else phase = VoicePhase.Idle
                } else {
                    phase = VoicePhase.Idle
                    Toast.makeText(
                        context,
                        context.getString(R.string.voice_model_failed, reason),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            begin()
        } else {
            Toast.makeText(context, R.string.timeline_voice_denied, Toast.LENGTH_SHORT).show()
        }
    }

    val onMicClick: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) begin() else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    VoiceInputDialog(
        phase = phase,
        text = text,
        transcript = transcript,
        progress = progress,
        level = level,
        onStop = ::stop,
        onCancel = ::cancel,
        onDownload = ::download,
        onHideDownload = { phase = VoicePhase.Idle },
        // 解析中也可以先关掉：转写跑完照样会把文字填进去，不会丢
        onHideTranscribing = { phase = VoicePhase.Idle },
    )

    return VoiceInputState(phase = phase, text = text, start = onMicClick, stop = ::stop)
}

@Composable
private fun VoiceInputDialog(
    phase: VoicePhase,
    text: String,
    transcript: String,
    progress: Int,
    level: State<Float>,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onDownload: () -> Unit,
    onHideDownload: () -> Unit,
    onHideTranscribing: () -> Unit,
) {
    if (phase == VoicePhase.Idle) return

    when (phase) {
        VoicePhase.NeedsDownload -> AlertDialog(
            onDismissRequest = onHideDownload,
            title = { Text(stringResource(R.string.voice_model_needed_title)) },
            text = { Text(stringResource(R.string.voice_model_needed_hint)) },
            confirmButton = {
                TextButton(onClick = onDownload) {
                    Text(stringResource(R.string.voice_model_download))
                }
            },
            dismissButton = {
                TextButton(onClick = onHideDownload) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )

        VoicePhase.Downloading -> AlertDialog(
            // 下载不能靠点外面取消，但可以「藏起来」在后台继续下
            onDismissRequest = onHideDownload,
            title = { Text(stringResource(R.string.voice_model_downloading_title)) },
            text = {
                Column {
                    if (progress >= 0) {
                        Text(stringResource(R.string.voice_model_progress, progress))
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(stringResource(R.string.voice_model_connecting))
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onHideDownload) {
                    Text(stringResource(R.string.voice_model_background))
                }
            },
        )

        // 录完了，正在转文字：这一段最需要「看得见在干活」
        // 而且不允许提前关掉 —— 转写结果要落到「刚才那个位置」，中途关掉用户会以为丢了
        VoicePhase.Transcribing -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.voice_transcribing_title)) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.voice_transcribing_hint))
                }
            },
            confirmButton = {},
        )

        VoicePhase.Preparing -> AlertDialog(
            onDismissRequest = onStop,
            title = { Text(stringResource(R.string.timeline_voice_preparing)) },
            text = { Text(stringResource(R.string.timeline_voice_preparing_hint)) },
            confirmButton = {
                TextButton(onClick = onStop) {
                    Text(stringResource(R.string.timeline_voice_done))
                }
            },
            dismissButton = {
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )

        /*
         * 正在听：把原来的两行字换成随声音起伏的频谱。
         *
         * 说话时柱子会跟着涨落、安静时只剩一点底噪般的短柱 ——
         * 用户不用盯着秒数也知道「它在听」，而且能看出自己有没有出声。
         */
        VoicePhase.Listening -> AlertDialog(
            // 点弹窗外面 = 说完了（保留文字）；要丢掉这次输入得明确点「取消」
            onDismissRequest = onStop,
            title = { Text(stringResource(R.string.timeline_voice_listening)) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    VoiceSpectrum(
                        level = level,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    if (transcript.isNotBlank()) {
                        // 系统语音边说边出字：先让用户看到识别到哪了
                        Text(
                            text = transcript,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                        )
                    } else {
                        Text(
                            text = when {
                                text.isBlank() -> stringResource(R.string.timeline_voice_hint)
                                // 离线 Whisper 的 text 在录音阶段装的是「已录秒数」
                                else -> stringResource(R.string.timeline_voice_elapsed, text)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onStop) {
                    Text(stringResource(R.string.timeline_voice_done))
                }
            },
            // 取消：这次说的话一句都不要，直接关掉（和「完成」不一样）
            dismissButton = {
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )

        VoicePhase.Idle -> Unit
    }
}

/**
 * 语音频谱：一排随声音起伏的柱子。
 *
 * 只有一个「当前音量」标量，没有分频数据 —— 所以让它像滚动波形一样：
 * 每隔一小段时间把音量往左移一格，最右边是最新值，柱高跟着涨落。
 *
 * 性能上的关键：用 **一块 Canvas + 自己按帧循环** 画一圈柱子，而不是每个都
 * `animateFloatAsState`。旧写法每来一个音量就重置 27 段 tween → 每帧都在重组 / 启动动画，
 * 系统语音的 onRmsChanged 来得密一点就会掉帧。现在音量只写一个普通 float 状态，
 * 帧循环在绘制阶段更新柱高，不触发任何重组；采样的节奏也是固定的，不会跟着回调乱跳。
 *
 * 不抖的三个关键：
 *   1. 每格取的是这一段时间内音量的**平均值**，不是某一帧的瞬时值；
 *   2. 平均值先过一道噪声门限（安静时底噪直接归零），再做「起音快、回落慢」的平滑；
 *   3. 滚动时**目标值和显示值一起左移**，每一根柱子追的是自己那一格的目标，
 *      不会出现整排柱子一起追一个刚移过来的新目标（那正是之前乱抖的来源）。
 *
 * @param level 当前音量（0..1），由录音线程 / 系统语音回调写入
 */
@Composable
private fun VoiceSpectrum(
    level: State<Float>,
    modifier: Modifier = Modifier,
) {
    // 谱线少一点：16 根已经能看清节奏，柱子也更宽更稳
    val barCount = 16
    val barColor = MaterialTheme.colorScheme.primary
    // display：屏幕上正在画的高度（0..1）；targets：每一格的目标音量。
    val display = remember { FloatArray(barCount) }
    val targets = remember { FloatArray(barCount) }
    // 自增它只作废 Canvas 的绘制，不触发重组
    val invalidation = remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        val shiftIntervalNs = 90_000_000L
        var lastShift = withFrameNanos { it }
        var sum = 0f
        var count = 0
        var smoothed = 0f
        while (isActive) {
            withFrameNanos { frameTimeNs ->
                // 这一帧的音量先攒着，到时间点再取平均 —— 单帧瞬时值抖动很大
                sum += level.value.coerceIn(0f, 1f)
                count++

                if (frameTimeNs - lastShift >= shiftIntervalNs) {
                    lastShift = frameTimeNs

                    val avg = if (count > 0) sum / count else smoothed
                    sum = 0f
                    count = 0

                    // 噪声门限：安静时的底噪不要画成柱子
                    val gated = ((avg - NOISE_FLOOR) / (1f - NOISE_FLOOR)).coerceIn(0f, 1f)
                    // 起音跟上、回落变慢，避免柱子随每个音节上下乱蹦
                    val rate = if (gated > smoothed) ATTACK_RATE else RELEASE_RATE
                    smoothed += (gated - smoothed) * rate

                    // 目标值和显示值同步左移：每根柱子追的是自己那一格
                    for (i in 0 until barCount - 1) {
                        targets[i] = targets[i + 1]
                        display[i] = display[i + 1]
                    }
                    targets[barCount - 1] = smoothed
                }

                var changed = false
                for (i in 0 until barCount) {
                    val current = display[i]
                    val target = targets[i]
                    val next = if (abs(target - current) < 0.0005f) {
                        target
                    } else {
                        current + (target - current) * FOLLOW_RATE
                    }
                    if (next != current) {
                        display[i] = next
                        changed = true
                    }
                }
                if (changed) invalidation.intValue++
            }
        }
    }

    Canvas(modifier = modifier) {
        // 读一下计数：每帧的柱高变化只让绘制阶段重画，不经过重组
        invalidation.intValue
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(1f)
        val minHeight = 4.dp.toPx().coerceAtMost(size.height)
        val usableHeight = (size.height - minHeight).coerceAtLeast(0f)
        val radius = CornerRadius(barWidth / 2f)
        for (i in 0 until barCount) {
            val barHeight = minHeight + display[i].coerceIn(0f, 1f) * usableHeight
            drawRoundRect(
                color = barColor,
                topLeft = Offset(i * (barWidth + gap), (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

/** 低于这个音量（0..1）当作安静：底噪不画成柱子。 */
private const val NOISE_FLOOR = 0.20f

/** 起音：新声音上来得快一点，看得出张嘴。 */
private const val ATTACK_RATE = 0.55f

/** 回落：慢慢落下去，不在音节之间闪。 */
private const val RELEASE_RATE = 0.16f

/** 每根柱子追赶自己目标值的速度。 */
private const val FOLLOW_RATE = 0.30f
