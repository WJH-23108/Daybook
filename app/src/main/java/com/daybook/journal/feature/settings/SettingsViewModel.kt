package com.daybook.journal.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daybook.journal.data.export.ExportResult
import com.daybook.journal.data.export.ImportResult
import com.daybook.journal.data.export.JournalExporter
import com.daybook.journal.data.export.JournalImporter
import com.daybook.journal.data.local.entity.EntryStats
import com.daybook.journal.data.media.ImageStore
import com.daybook.journal.data.media.VoiceRecognizer
import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.data.settings.ThemeMode
import com.daybook.journal.data.settings.UserSettings
import com.daybook.journal.data.settings.VoiceModelTier
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** 导出过程的状态，只用于给用户一句反馈。 */
sealed interface ExportUiState {
    data object Idle : ExportUiState
    data object Running : ExportUiState
    data class Done(val entryCount: Int, val imageCount: Int) : ExportUiState
    data class Failed(val message: String) : ExportUiState
}

/**
 * 离线识别模型的状态。
 *
 * 单独做设置项，而不是只靠「点麦克风」触发下载 ——
 * 228MB 的下载只藏在一个按钮后面，关掉弹窗就没地方找回来了。
 */
data class VoiceModelUiState(
    val ready: Boolean = false,
    val downloading: Boolean = false,
    /** 0..100；-1 表示总长度未知。 */
    val percent: Int = -1,
    val error: String? = null,
)

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    /** 图片目录占用字节数。 */
    val imageBytes: Long = 0L,
    val stats: EntryStats = EntryStats(0, 0, 0),
    val exportState: ExportUiState = ExportUiState.Idle,
    val importState: ImportUiState = ImportUiState.Idle,
    val voiceModel: VoiceModelUiState = VoiceModelUiState(),
)

/** 导入进度。与 [ExportUiState] 对称。 */
sealed interface ImportUiState {
    data object Idle : ImportUiState
    data object Running : ImportUiState
    data class Done(val entryCount: Int, val imageCount: Int, val skipped: Int) : ImportUiState
    data class Failed(val message: String) : ImportUiState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val journalExporter: JournalExporter,
    private val journalImporter: JournalImporter,
    journalRepository: JournalRepository,
    imageStore: ImageStore,
    private val voiceRecognizer: VoiceRecognizer,
) : ViewModel() {

    private val _imageBytes = MutableStateFlow(0L)
    private val _exportState = MutableStateFlow<ExportUiState>(ExportUiState.Idle)
    private val _importState = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    private val _voiceModel = MutableStateFlow(VoiceModelUiState())

    /** 存储统计与导入进度先合成一个，免得 combine 参数超限。 */
    private val meta = combine(
        journalRepository.observeStats(),
        _imageBytes,
    ) { stats, bytes -> stats to bytes }

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        meta,
        _exportState,
        _importState,
        _voiceModel,
    ) { settings, (stats, bytes), export, importState, voice ->
        SettingsUiState(
            settings = settings,
            imageBytes = bytes,
            stats = stats,
            exportState = export,
            importState = importState,
            voiceModel = voice,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    init {
        viewModelScope.launch {
            _imageBytes.value = withContext(Dispatchers.IO) { imageStore.totalBytes() }
            _voiceModel.value = VoiceModelUiState(ready = voiceRecognizer.isModelReady())
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDynamicColor(enabled) }
    }

    fun setFontScale(scale: Float) {
        viewModelScope.launch { settingsRepository.setFontScale(scale) }
    }

    fun setQuickCapture(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setQuickCapture(enabled) }
    }

    /** 置顶保护：开启后已置顶的日记不能被删除。 */
    fun setProtectPinned(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setProtectPinned(enabled) }
    }

    /** 语音模型档位：base 小而快，small 大而准。 */
    fun setVoiceModelTier(tier: VoiceModelTier) {
        viewModelScope.launch { settingsRepository.setVoiceModelTier(tier) }
    }

    /** 下载离线识别模型。下载中重复点击直接忽略。 */
    fun downloadVoiceModel() {
        if (_voiceModel.value.downloading) return
        viewModelScope.launch {
            _voiceModel.value = VoiceModelUiState(downloading = true, percent = -1)
            val reason = voiceRecognizer.downloadModel { percent ->
                // 回调来自 IO 线程；StateFlow 的写入本身是线程安全的
                _voiceModel.value = _voiceModel.value.copy(percent = percent)
            }
            _voiceModel.value = VoiceModelUiState(
                ready = reason == null,
                downloading = false,
                percent = -1,
                error = reason,
            )
        }
    }

    /** 导出到用户通过 SAF 选定的位置。 */
    fun export(target: Uri) {
        viewModelScope.launch {
            _exportState.value = ExportUiState.Running
            _exportState.value = when (val result = journalExporter.exportToZip(target)) {
                is ExportResult.Success -> ExportUiState.Done(result.entryCount, result.imageCount)
                is ExportResult.Failure -> ExportUiState.Failed(result.message)
            }
        }
    }

    fun defaultExportFileName(): String = journalExporter.defaultFileName()

    fun consumeExportState() {
        _exportState.value = ExportUiState.Idle
    }

    /** 导入。与 [export] 对称：同一个 ZIP 格式，选完文件就开跑。 */
    fun import(target: Uri) {
        viewModelScope.launch {
            _importState.value = ImportUiState.Running
            _importState.value = when (val result = journalImporter.importFromZip(target)) {
                is ImportResult.Success ->
                    ImportUiState.Done(result.entryCount, result.imageCount, result.skipped)

                is ImportResult.Failure -> ImportUiState.Failed(result.message)
            }
        }
    }

    fun consumeImportState() {
        _importState.value = ImportUiState.Idle
    }
}
