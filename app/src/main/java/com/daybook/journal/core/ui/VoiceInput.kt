package com.daybook.journal.core.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.daybook.journal.R
import com.daybook.journal.data.media.VoiceRecognizer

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
        onPartial: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (String) -> Unit,
    )

    fun stopVoiceInput()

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
    var progress by remember { mutableStateOf(-1) }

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
        phase = if (wasListening) VoicePhase.Transcribing else VoicePhase.Idle
    }

    fun begin() {
        text = ""
        phase = VoicePhase.Preparing
        host.startVoiceInput(
            onReady = {
                phase = VoicePhase.Listening
                text = ""
            },
            onPartial = { text = it },
            onDone = { result ->
                phase = VoicePhase.Idle
                text = ""
                if (result.isBlank()) {
                    Toast.makeText(context, R.string.timeline_voice_empty, Toast.LENGTH_SHORT).show()
                } else {
                    onResult(result)
                }
            },
            onError = { message ->
                text = ""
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
        progress = progress,
        onStop = ::stop,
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
    progress: Int,
    onStop: () -> Unit,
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

        VoicePhase.Preparing, VoicePhase.Listening -> AlertDialog(
            onDismissRequest = onStop,
            title = {
                Text(
                    stringResource(
                        if (phase == VoicePhase.Preparing) {
                            R.string.timeline_voice_preparing
                        } else {
                            R.string.timeline_voice_listening
                        },
                    ),
                )
            },
            text = {
                Text(
                    when {
                        phase == VoicePhase.Preparing ->
                            stringResource(R.string.timeline_voice_preparing_hint)
                        text.isBlank() ->
                            stringResource(R.string.timeline_voice_hint)
                        // text 在录音阶段装的是「已录秒数」
                        else -> stringResource(R.string.timeline_voice_elapsed, text)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = onStop) {
                    Text(stringResource(R.string.timeline_voice_done))
                }
            },
        )

        VoicePhase.Idle -> Unit
    }
}
