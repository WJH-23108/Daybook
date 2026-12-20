package com.daybook.journal.feature.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daybook.journal.data.repository.RecentlyDeletedHolder
import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.core.ui.VoiceHost
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.data.media.VoiceInputController
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.TimelineCard
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** 选中的这些日记当前的置顶状态，决定按钮该显示「置顶」还是「取消置顶」。 */
enum class PinActionState { ALL_PINNED, NONE_PINNED, MIXED }

/**
 * 时间线的界面状态。
 *
 * 注意这里所有的派生字段都是**普通 val**，不是 `get()` ——
 * 写成 getter 的话，每次重组读到它都会把整个 cards 列表遍历一遍，
 * 而它们其实只在状态真正变化时才会变。列表一长，这里就是纯粹的每帧浪费。
 * （非构造参数不参与 data class 的 equals，所以也不会影响状态去重。）
 */
data class TimelineUiState(
    val cards: List<TimelineCard> = emptyList(),
    /** 首次加载中：用来避免「还没有日记」空态一闪而过。 */
    val isLoading: Boolean = true,
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    /** 置顶保护开关：打开时已置顶的日记不能被删除。 */
    val protectPinned: Boolean = false,
    /** 这次操作里因「置顶保护」而被拒绝删除的篇数；提示过一次后清零。 */
    val blockedPinnedCount: Int = 0,
) {
    val selectedCount: Int = selectedIds.size

    val allSelected: Boolean = cards.isNotEmpty() && selectedIds.size == cards.size

    /** 选中的日记本身（复制、分享要用内容，不只是 id）。 */
    val selectedEntries: List<JournalEntry> =
        cards.filter { it.entry.id in selectedIds }.map { it.entry }

    /**
     * 置顶按钮要做什么。
     *
     * 全是已置顶 → 只能取消置顶；全未置顶 → 只能置顶；**两种混在一起就不给这个按钮**，
     * 因为「点一下到底会发生什么」对用户是说不清的。
     */
    val pinActionState: PinActionState = run {
        val selected = cards.filter { it.entry.id in selectedIds }
        when {
            selected.isEmpty() -> PinActionState.MIXED
            selected.none { it.entry.pinned } -> PinActionState.NONE_PINNED
            selected.all { it.entry.pinned } -> PinActionState.ALL_PINNED
            else -> PinActionState.MIXED
        }
    }
}

@HiltViewModel
class TimelineViewModel @Inject constructor(
    private val repository: JournalRepository,
    private val recentlyDeleted: RecentlyDeletedHolder,
    private val settingsRepository: SettingsRepository,
    private val voiceInput: VoiceInputController,
) : ViewModel(), VoiceHost {

    private val _selection = MutableStateFlow(SelectionState())

    /** 因「置顶保护」被拒绝删除的篇数，提示后清零。 */
    private val _blockedPinned = MutableStateFlow(0)

    /** 刚被软删、还在撤销窗口内的日记（编辑器删完退回来也在这里）。 */
    val pendingDeletion = recentlyDeleted.pending

    val uiState: StateFlow<TimelineUiState> = combine(
        repository.observeTimelineCards(),
        _selection,
        settingsRepository.settings,
        _blockedPinned,
    ) { cards, selection, settings, blocked ->
        TimelineUiState(
            cards = cards,
            isLoading = false,
            selectionMode = selection.active,
            selectedIds = selection.ids,
            protectPinned = settings.protectPinned,
            blockedPinnedCount = blocked,
        )
    }
        .catch { emit(TimelineUiState(isLoading = false)) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = TimelineUiState(),
        )

    // ---------- 多选 ----------

    /** 长按进入多选，并把按住的这一篇先选上。 */
    fun startSelection(entryId: String) {
        _selection.value = SelectionState(active = true, ids = setOf(entryId))
    }

    fun toggleSelection(entryId: String) {
        _selection.update { current ->
            val ids = if (entryId in current.ids) current.ids - entryId else current.ids + entryId
            // 取消到一篇不剩就自动退出多选，省得用户还得再点一次叉
            if (ids.isEmpty()) SelectionState() else SelectionState(active = true, ids = ids)
        }
    }

    fun selectAll() {
        val all = uiState.value.cards.map { it.entry.id }.toSet()
        _selection.value = SelectionState(active = all.isNotEmpty(), ids = all)
    }

    fun clearSelection() {
        _selection.value = SelectionState(active = true, ids = emptySet())
    }

    fun exitSelection() {
        _selection.value = SelectionState()
    }

    /**
     * 批量置顶 / 取消置顶。
     *
     * 做完就**退出多选**：置顶是个一次性动作，点完就该回到正常浏览，
     * 让用户再手动点一次「退出」是多余的。
     */
    fun setPinnedForSelected(pinned: Boolean) {
        val ids = uiState.value.selectedIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            // 一条 SQL 搞定整批，不再逐篇发事务
            repository.setPinnedForEntries(ids.toList(), pinned)
            _selection.value = SelectionState()
        }
    }

    /** 单篇置顶 / 取消置顶（供卡片右滑使用，不进多选）。 */
    fun togglePinned(entryId: String, pinned: Boolean) {
        viewModelScope.launch { repository.setPinned(entryId, pinned) }
    }

    /**
     * 单篇删除（供卡片左滑使用）。与多选删除走**同一段代码**，撤销行为因此完全一致。
     */
    fun deleteOne(entryId: String) {
        deleteEntries(listOf(entryId))
    }

    /** 提示已经展示过，清零计数，避免重复弹同一条。 */
    fun consumeBlockedPinned() {
        _blockedPinned.value = 0
    }

    /**
     * 开始语音输入。具体走系统识别还是离线模型，由 [VoiceInputController] 按设置决定。
     *
     * [onReady] 在真正开始听之后回调 —— 离线模型首次加载有一两秒空窗，
     * UI 得能区分「准备中」和「正在听」。
     */
    override fun startVoiceInput(
        onReady: () -> Unit,
        onLevel: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onTranscript: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                voiceInput.start(
                    onReady = onReady,
                    onLevel = onLevel,
                    onPartial = onPartial,
                    onTranscript = onTranscript,
                    onDone = onDone,
                    onError = onError,
                )
            } catch (t: Throwable) {
                // CancellationException 是页面退出导致的，不是错误
                if (t is CancellationException) throw t
                onError("语音出错：${t.javaClass.simpleName}: ${t.message ?: ""}")
            }
        }
    }

    /** 停止录音；识别结果会走 [startVoiceInput] 里的 `onDone`。 */
    override fun stopVoiceInput() {
        voiceInput.stop()
    }

    override fun cancelVoiceInput() {
        voiceInput.cancel()
    }

    override fun downloadVoiceModel(
        onProgress: (Int) -> Unit,
        onDone: (String?) -> Unit,
    ) {
        viewModelScope.launch {
            onDone(voiceInput.downloadModel(onProgress))
        }
    }

    /**
     * 用一段现成的文字新建一篇日记（语音输入用）。
     *
     * 先落库再进编辑器，而不是把文字塞进导航参数 ——
     * 导航参数要过 URL 编码，长句子既容易出错也不该承担这个职责。
     */
    fun createEntryWithText(text: String, onCreated: (String) -> Unit) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val id = repository.createEntry(now)
            repository.saveEntry(
                EntryDetail(
                    entry = JournalEntry(
                        id = id,
                        createdAt = now,
                        updatedAt = now,
                        dayKey = DayKeys.of(now),
                        plainText = trimmed,
                        mood = null,
                        moodEmoji = null,
                        pinned = false,
                    ),
                    blocks = listOf(
                        EntryBlock.Text(id = UUID.randomUUID().toString(), text = trimmed),
                    ),
                ),
            )
            onCreated(id)
        }
    }

    // ---------- 删除与撤销 ----------

    /**
     * 批量删除。走软删除，并把这批 id 交给 [RecentlyDeletedHolder] ——
     * 那边既负责弹撤销条所需的状态，也负责 3 秒后真正落库删除。
     *
     * 开了「置顶保护」时，选中的已置顶日记会被**跳过**，其余照删；
     * 被跳过的篇数记下来让页面提示一声，否则用户会觉得「点了删除却没反应」。
     */
    fun deleteSelected() {
        val ids = uiState.value.selectedIds
        if (ids.isEmpty()) return
        deleteEntries(ids.toList())
        _selection.value = SelectionState()
    }

    /**
     * 删除的唯一实现。左滑、多选、以后可能新增的入口都从这里走 ——
     * 之前左滑和多选各写一份，改了一处就漏了另一处，撤销行为还对不上。
     */
    private fun deleteEntries(ids: List<String>) {
        val state = uiState.value
        val targets = state.cards.filter { it.entry.id in ids }.map { it.entry }
        if (targets.isEmpty()) return

        val deletable = if (state.protectPinned) {
            targets.filterNot { it.pinned }
        } else {
            targets
        }
        val blocked = targets.size - deletable.size

        viewModelScope.launch {
            if (deletable.isNotEmpty()) {
                val ids = deletable.map { it.id }
                repository.deleteEntries(ids)
                recentlyDeleted.mark(ids)
            }
            if (blocked > 0) _blockedPinned.value += blocked
        }
    }

    /**
     * 撤销删除。恢复由 [RecentlyDeletedHolder] 一并做掉，它同时会停掉那边的倒计时。
     */
    fun undoDelete(entryIds: List<String>) {
        recentlyDeleted.restore(entryIds)
    }

    private data class SelectionState(
        val active: Boolean = false,
        val ids: Set<String> = emptySet(),
    )

    private companion object {
        /** 页面切走 5 秒内回来不重建订阅，避免来回切换时闪空白。 */
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
