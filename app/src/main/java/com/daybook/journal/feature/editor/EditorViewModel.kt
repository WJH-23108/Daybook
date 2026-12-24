package com.daybook.journal.feature.editor

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.text.TextRange
import com.daybook.journal.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daybook.journal.core.ui.VoiceHost
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.data.media.ImageStore
import com.daybook.journal.data.media.VoiceInputController
import com.daybook.journal.data.repository.RecentlyDeletedHolder
import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.model.Mood
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class EditorCursorEdit(val blockId: String, val selection: TextRange, val revision: Int)

enum class SaveState { Pending, Saving, Saved }

data class EditorUiState(
    val createdAt: Long = 0L,
    val dayKey: Int = 0,
    val blocks: List<EntryBlock> = emptyList(),
    val mood: Mood? = null,
    val moodEmoji: String? = null,
    val pinned: Boolean = false,
    val images: Map<String, JournalImage> = emptyMap(),
    val recentEmoji: List<String> = emptyList(),
    val saveState: SaveState = SaveState.Saved,
    val isLoading: Boolean = true,
    val isNew: Boolean = false,
    /** 置位后页面应自行关闭（保存完毕或已删除）。 */
    val finished: Boolean = false,
    /** 一次性提示（Snackbar），消费后置空。 */
    @StringRes val message: Int? = null,
    val cursorEdit: EditorCursorEdit? = null,
) {
    /** 一张白纸：没写一个字，也没选心情、没加图片。 */
    val isBlank: Boolean
        get() = mood == null && moodEmoji == null &&
            blocks.all { it is EntryBlock.Text && it.text.isBlank() }

    /** 拼出正文纯文本，供搜索、复制与分享使用。 */
    fun plainText(): String = blocks
        .filterIsInstance<EntryBlock.Text>()
        .map { it.text.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n\n")

    /**
     * 是否允许删掉这个块。
     *
     * 已经不再有界面入口（「删除这一段」的 × 已移除），保留它只是为了将来可能的后台清理逻辑
     * 有个统一的判断处。
     */
    fun canRemoveBlock(@Suppress("UNUSED_PARAMETER") blockId: String): Boolean = blocks.size > 1
}

/**
 * 收敛正文里的空段落：**只保留最后一个**，其余删掉。
 *
 * 空段落是「接下来要写的地方」，不是内容。它会在两个场景里被自动补出来 ——
 * 插图之后（否则图片下面没法接着写）、点正文空白想写字时。
 * 一旦有两处都补了，正文里就会堆出一排「写点什么…」。
 *
 * 保留**最后一个**（而不是第一个）：那才是继续写作的位置。
 */
fun List<EntryBlock>.collapseEmptyTextBlocks(): List<EntryBlock> {
    val lastEmptyIndex = indexOfLast { it is EntryBlock.Text && it.text.isBlank() }
    if (lastEmptyIndex < 0) return this

    return filterIndexed { index, block ->
        block !is EntryBlock.Text || block.text.isNotBlank() || index == lastEmptyIndex
    }
}

/** 末尾那个空段落（落笔处），没有则返回 null。 */
fun List<EntryBlock>.trailingEmptyTextBlock(): EntryBlock.Text? =
    lastOrNull() as? EntryBlock.Text
        ?: filterIsInstance<EntryBlock.Text>().lastOrNull { it.text.isBlank() }

@HiltViewModel
class EditorViewModel @Inject constructor(
    private val repository: JournalRepository,
    private val imageStore: ImageStore,
    private val recentlyDeleted: RecentlyDeletedHolder,
    private val settingsRepository: SettingsRepository,
    private val voiceInput: VoiceInputController,
    savedStateHandle: SavedStateHandle,
) : ViewModel(), VoiceHost {

    /**
     * 进入编辑器的目标 id；新建时为 null。
     *
     * 公开是因为共享元素要拿它做 key，而且必须在**构造时**就确定 ——
     * 等 state 加载完再算，首次组合就已经错过了转场。
     */
    val requestedEntryId: String? = savedStateHandle.get<String>(ARG_ENTRY_ID)

    /**
     * 落库后的日记 id。
     *
     * **新建的日记在写下第一个字之前根本不会进数据库** —— 这样「点一下写日记又退出来」
     * 既不会在时间线上留下一条空记录，也不需要事后去删一条空日记。
     * 编辑已有日记时，它在打开的那一刻就等于 [requestedEntryId]。
     */
    private var persistedId: String? = null

    /**
     * 正文是受控输入框，这里**故意用 Compose 的 snapshot state 而不是 StateFlow**。
     *
     * `BasicTextField` 每帧都会拿外部的 value 去校准自己的内部编辑状态。
     * 若 value 来自 StateFlow（`collectAsStateWithLifecycle` 至少要跨一次帧对齐的调度），
     * 校准就发生在回显之前：用户刚敲进去的字符会被旧值覆盖，下一帧再补回来 ——
     * 连打时表现为吞字、光标回跳，也就是肉眼看到的「抽搐」。
     *
     * snapshot state 的写入在同一帧内就能被读到，没有这一跳。写入全部发生在
     * viewModelScope（Main.immediate）里，单线程访问，不需要 Flow 的原子更新语义。
     */
    var state by mutableStateOf(EditorUiState())
        private set

    private var saveJob: Job? = null
    private var exitJob: Job? = null
    private val saveMutex = Mutex()
    private var editRevision = 0
    private var lastFocusedBlockId: String? = null
    private var lastSelection: TextRange? = null

    init {
        load()
        observeRecentEmoji()
    }

    private fun load() {
        viewModelScope.launch {
            val existingId = requestedEntryId
            if (existingId == null) {
                // 新建：只在内存里起一个草稿，先不落库
                val now = System.currentTimeMillis()
                state = state.copy(
                    createdAt = now,
                    dayKey = DayKeys.of(now),
                    blocks = listOf(newTextBlock()),
                    isLoading = false,
                    isNew = true,
                )
                return@launch
            }

            val detail = repository.getDetail(existingId)
            val createdAt = detail?.entry?.createdAt ?: System.currentTimeMillis()
            persistedId = existingId
            state = state.copy(
                createdAt = createdAt,
                dayKey = DayKeys.of(createdAt),
                blocks = detail?.blocks.orEmpty().ifEmpty { listOf(newTextBlock()) },
                mood = detail?.entry?.mood,
                moodEmoji = detail?.entry?.moodEmoji,
                pinned = detail?.entry?.pinned ?: false,
                images = detail?.images.orEmpty(),
                isLoading = false,
                isNew = false,
            )
        }
    }

    private fun observeRecentEmoji() {
        viewModelScope.launch {
            repository.observeRecentEmoji().collect { recent ->
                state = state.copy(recentEmoji = recent)
            }
        }
    }

    // ---------- 正文 ----------

    fun onTextChange(blockId: String, text: String) {
        state = state.copy(
            blocks = state.blocks.map { block ->
                if (block is EntryBlock.Text && block.id == blockId) block.copy(text = text) else block
            },
        )
        scheduleSave()
    }

    /** 在指定块之后插入一个空文本块；[afterBlockId] 为空则追加在末尾。 */
    fun insertTextBlockAfter(afterBlockId: String?) {        val block = newTextBlock()
        val index = state.blocks.indexOfFirst { it.id == afterBlockId }
        state = if (index < 0) {
            state.copy(blocks = state.blocks + block)
        } else {
            state.copy(blocks = state.blocks.toMutableList().apply { add(index + 1, block) })
        }
        scheduleSave()
    }

    /**
     * 追加一个空段落，返回它的 id。
     *
     * 用于「正文里一个段落都没有，但用户点了空白想写字」（比如这篇只剩图片）。
     * 若已经存在落笔处，直接复用 —— 绝不补第二个，否则正文里会堆出一排「写点什么…」。
     */
    fun appendTextBlock(): String {
        state.blocks.trailingEmptyTextBlock()?.let { return it.id }

        val block = newTextBlock()
        state = state.copy(blocks = state.blocks + block)
        scheduleSave()
        return block.id
    }

    /**
     * 把某个块挪到新的位置。[toIndex] 是**移除该块之后**的目标下标。
     *
     * 编辑器里唯一的调序入口是长按图片上下拖 —— 段落能选中文字，长按拖动会跟选词打架，
     * 而「把图片拖下去」本来就等价于「把段落提上来」，所以只给图片开这个口子。
     */
    fun moveBlock(blockId: String, toIndex: Int) {
        val from = state.blocks.indexOfFirst { it.id == blockId }
        if (from < 0) return

        val reordered = state.blocks.toMutableList().apply {
            val block = removeAt(from)
            add(toIndex.coerceIn(0, size), block)
        }
        if (reordered == state.blocks) return

        state = state.copy(blocks = reordered)
        scheduleSave()
    }

    fun removeBlock(blockId: String) {
        val remaining = state.blocks.filterNot { it.id == blockId }
        // 编辑器不能没有块：删光了就补一个空段落，否则用户会盯着空白页无处落笔
        state = state.copy(blocks = remaining.ifEmpty { listOf(newTextBlock()) })
        scheduleSave()
    }

    // 光标移动只更新插入位置，避免重建块列表打断选词。
    fun onSelectionChange(blockId: String, selection: TextRange) {
        lastFocusedBlockId = blockId
        lastSelection = selection
    }

    private fun insertionTarget(): EntryBlock.Text = state.blocks.filterIsInstance<EntryBlock.Text>()
        .let { blocks -> blocks.firstOrNull { it.id == lastFocusedBlockId } ?: blocks.lastOrNull() }
        ?: newTextBlock()

    private fun replaceText(target: EntryBlock.Text, range: TextRange, text: String) {
        val updated = target.copy(text = target.text.replaceRange(range.min, range.max, text))
        val selection = TextRange(range.min + text.length)
        val blocks = if (target in state.blocks) {
            state.blocks.map { if (it.id == target.id) updated else it }
        } else {
            state.blocks + updated
        }
        if (lastFocusedBlockId == target.id) lastSelection = selection
        state = state.copy(
            blocks = blocks,
            cursorEdit = EditorCursorEdit(target.id, selection, (state.cursorEdit?.revision ?: 0) + 1),
        )
        scheduleSave()
    }

    fun insertEmoji(glyph: String) {
        val target = insertionTarget()
        val range = lastSelection?.takeIf { target.id == lastFocusedBlockId }
            ?.let { TextRange(it.start.coerceIn(0, target.text.length), it.end.coerceIn(0, target.text.length)) }
            ?: TextRange(target.text.length)
        replaceText(target, range, glyph)
        viewModelScope.launch { repository.rememberEmoji(glyph) }
    }

    /** 导入图片：压缩落盘 → 入库 → 追加「图片块 + 后续文本块」。 */
    fun addImage(uri: Uri) {
        viewModelScope.launch {
            val image = imageStore.importFrom(uri)
            if (image == null) {
                state = state.copy(message = R.string.editor_image_import_failed)
                return@launch
            }
            repository.addImage(image)
            state = state.copy(
                blocks = (
                    state.blocks +
                        EntryBlock.Image(id = newId(), imageId = image.id) +
                        newTextBlock()
                    ).collapseEmptyTextBlocks(),
                images = state.images + (image.id to image),
            )
            scheduleSave()
        }
    }

    fun removeImageBlock(blockId: String, imageId: String) {
        removeBlock(blockId)
        viewModelScope.launch {
            // 图片行与文件一起删；若还别处引用则不会被清掉（孤儿判定在 repository 里）
            repository.findOrphanImages()
                .firstOrNull { it.id == imageId }
                ?.let { repository.deleteImage(it.id) }
        }
    }

    // ---------- 心情 / 元信息 ----------

    fun setMood(mood: Mood?) {
        state = state.copy(mood = mood, moodEmoji = null)
        scheduleSave()
    }

    fun setMoodEmoji(glyph: String) {
        state = state.copy(moodEmoji = glyph)
        viewModelScope.launch { repository.rememberEmoji(glyph) }
        scheduleSave()
    }

    fun togglePinned() {
        state = state.copy(pinned = !state.pinned)
        scheduleSave()
    }

    // ---------- 语音输入 ----------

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
                if (t is CancellationException) throw t
                onError("语音出错：${t.javaClass.simpleName}: ${t.message ?: ""}")
            }
        }
    }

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

    fun appendText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        val target = insertionTarget()
        // 拉丁单词之间留空格，中文与已有标点保持原样。
        val separator = if (target.text.lastOrNull()?.isLatinWordPart() == true &&
            trimmed.first().isLatinWordPart()
        ) " " else ""
        replaceText(target, TextRange(target.text.length), separator + trimmed)
    }

    private fun Char.isLatinWordPart(): Boolean =
        isDigit() || Character.UnicodeScript.of(code) == Character.UnicodeScript.LATIN

    // ---------- 生命周期 ----------

    fun consumeMessage() {
        state = state.copy(message = null)
    }

    /**
     * 返回。
     *
     * 从没落库过的草稿（新建后又什么都没写）直接丢弃 —— 数据库里从头到尾没发生过写入，
     * 时间线上也就不会闪出一条空记录。
     */
    fun onClose() {
        if (exitJob?.isActive == true || state.finished) return
        saveJob?.cancel()
        exitJob = viewModelScope.launch {
            saveMutex.withLock {
                do {
                    val revision = editRevision
                    if (persistedId != null || !state.isBlank) persist()
                } while (editRevision != revision)
                state = state.copy(finished = true)
            }
        }
    }

    fun deleteEntry() {
        if (exitJob?.isActive == true || state.finished) return
        exitJob = viewModelScope.launch {
            saveMutex.withLock { deletePersistedEntry() }
        }
    }

    private suspend fun deletePersistedEntry() {
        val id = persistedId
        if (id != null && settingsRepository.settings.first().protectPinned && state.pinned) {
            state = state.copy(message = R.string.editor_pinned_delete_blocked)
            return
        }

        saveJob?.cancel()
        if (id != null) {
            // 撤销条由返回后的时间线接手，退出编辑器后仍然可撤销。
            repository.deleteEntry(id)
            recentlyDeleted.mark(listOf(id))
        }
        persistedId = null
        state = state.copy(finished = true)
    }

    // ---------- 自动保存 ----------

    private fun scheduleSave() {
        editRevision++
        if (exitJob?.isActive == true || state.finished) return
        state = state.copy(saveState = SaveState.Pending)
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            saveMutex.withLock {
                // 创建和写入之间若被取消，会留下空记录。
                withContext(NonCancellable) { persist() }
            }
        }
    }

    private suspend fun persist() {
        val snapshot = state
        val revision = editRevision

        /*
         * 空内容不落库。
         *
         * 判断的是**当前内容是否为空**，而不是「有没有编辑过」—— 后者会把「写了一行又删光」
         * 的日记存成一条空白记录。若这条日记之前已经落过库（新建时确实写过东西），
         * 现在被清空了就直接删掉它，时间线上不该留着一篇空日记。
         */
        if (snapshot.isBlank) {
            persistedId?.let { id ->
                repository.deleteEntry(id)
                /*
                 * 这里**故意不**调 recentlyDeleted.mark。
                 *
                 * 走这条路的意思是「本来就没写成，所以不留痕迹」，不是「删掉了一篇日记」。
                 * 弹一个「已删除 · 撤销」的提示反而让人以为删掉了什么，还会挡住视线。
                 * （用户主动点删除走的是 deleteEntry()，那条路仍然有撤销。）
                 */
                persistedId = null
            }
            if (editRevision == revision) state = state.copy(saveState = SaveState.Saved)
            return
        }

        state = state.copy(saveState = SaveState.Saving)

        val entryId = persistedId ?: repository.createEntry(snapshot.createdAt).also { persistedId = it }

        repository.saveEntry(
            EntryDetail(
                entry = JournalEntry(
                    id = entryId,
                    createdAt = snapshot.createdAt,
                    updatedAt = System.currentTimeMillis(),
                    dayKey = snapshot.dayKey,
                    plainText = snapshot.plainText(),
                    mood = snapshot.mood,
                    moodEmoji = snapshot.moodEmoji,
                    pinned = snapshot.pinned,
                ),
                /*
                 * 空段落不入库。
                 *
                 * 段落对用户是不可见的，它是编辑时的脚手架 —— 插图后自动补的那个空段落、
                 * 或者点空白补出来的落笔处，都不该变成数据。
                 * 于是「点了空白但一个字没写就返回」不会留下任何痕迹。
                 */
                blocks = snapshot.blocks.collapseEmptyTextBlocks(),
                images = snapshot.images,
            ),
        )
        // 避免旧快照保存完成时，把新输入的状态标成已保存或清理它的段落。
        if (editRevision != revision) return
        state = state.copy(saveState = SaveState.Saved)

        /*
         * 保存成功后顺手把内存里的空段落也收敛掉。
         *
         * 入库已经过滤了，但内存里如果还留着两个落笔处，正文在编辑状态下就一直
         * 显示两行「写点什么…」。只在真的多出来时才改，避免无谓的重组。
         */
        val collapsed = state.blocks.collapseEmptyTextBlocks()
        if (collapsed.size != state.blocks.size) {
            state = state.copy(blocks = collapsed)
        }
    }

    private fun newId(): String = UUID.randomUUID().toString()

    private fun newTextBlock(): EntryBlock.Text = EntryBlock.Text(id = newId(), text = "")

    companion object {
        const val ARG_ENTRY_ID = "entryId"

        /** 停止输入多久之后落库。太短会频繁写库，太长会让人觉得「没保存」。 */
        private const val SAVE_DEBOUNCE_MS = 400L
    }
}
