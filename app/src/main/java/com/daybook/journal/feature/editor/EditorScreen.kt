package com.daybook.journal.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.annotation.DrawableRes
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import com.daybook.journal.R
import com.daybook.journal.core.ui.DaybookTopAppBar
import com.daybook.journal.core.designsystem.DaybookMotion
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.core.designsystem.DaybookTheme
import com.daybook.journal.core.ui.EmojiPickerSheet
import com.daybook.journal.core.ui.EmojiTarget
import com.daybook.journal.core.ui.ImageViewer
import com.daybook.journal.core.ui.LocalAnimatedVisibilityScope
import com.daybook.journal.core.ui.LocalSharedTransitionScope
import com.daybook.journal.core.ui.MoodRow
import com.daybook.journal.core.ui.entryContainerKey
import com.daybook.journal.core.ui.previewBlocks
import com.daybook.journal.core.ui.rememberVoiceInput
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.core.util.LocalImages
import com.daybook.journal.core.util.Sharing
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.JournalImage
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 编辑器。新建与编辑是同一个页面（没传 `entryId` 即新建）。
 *
 * 退出即保存：没有「保存」按钮，顶栏的小圆点表示状态。新建后一字未写就退出的话，
 * 这条草稿根本没进过数据库（见 [EditorViewModel.persistedId]）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun EditorScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EditorViewModel = hiltViewModel(),
) {
    val state = viewModel.state
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    /** 正文的滚动状态。要由我们自己控制（居中），所以提到外面来。 */
    val scrollState = rememberScrollState()

    /*
     * 正文视口高度，把「焦点所在段落居中」时要拿它算目标位置。
     * 用 Box 实测的高度、而不是屏幕高度 —— 键盘弹起后两者并不相同。
     */
    var viewportHeight by remember { mutableStateOf(0) }

    /** 当前正在编辑的段落。键盘占位后要按它再居中一次。 */
    var focusedBlockId by remember { mutableStateOf<String?>(null) }

    /*
     * 与时间线上的那张卡片共享同一个 key：打开时卡片「长成」整页，返回时缩回卡片 ——
     * 转场方向天然就是「哪里来回哪去」。
     * 新建日记没有源卡片（requestedEntryId 为 null），不参与共享，走普通推入。
     */
    val sharedScope = LocalSharedTransitionScope.current
    val visibilityScope = LocalAnimatedVisibilityScope.current
    val containerId = viewModel.requestedEntryId
    val sharedModifier =
        if (SHARED_TRANSITION_ENABLED && sharedScope != null && visibilityScope != null && containerId != null) {
        with(sharedScope) {
            Modifier.sharedBounds(
                sharedContentState = rememberSharedContentState(key = entryContainerKey(containerId)),
                animatedVisibilityScope = visibilityScope,
                enter = fadeIn(tween(DaybookMotion.MEDIUM_MS)),
                exit = fadeOut(tween(DaybookMotion.FAST_MS)),
                boundsTransform = { _, _ ->
                    tween(durationMillis = DaybookMotion.SLOW_MS, easing = FastOutSlowInEasing)
                },
            )
        }
    } else {
        Modifier
    }

    var emojiTarget by remember { mutableStateOf<EmojiTarget?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }
    var viewingImage by remember { mutableStateOf<JournalImage?>(null) }

    /*
     * 正文的焦点请求，用「块 id + 一次性令牌」而不是裸 id。
     *
     * 裸 id 的死角：同一个块被连续请求两次时值没变，`LaunchedEffect` 不会重启，
     * 表现就是「点了没反应」。段落被删掉又新建、或连点两次空白，都很容易撞上。
     */
    var focusRequest by remember { mutableStateOf<FocusRequest?>(null) }
    var focusToken by remember { mutableStateOf(0L) }

    /**
     * 每个块在正文里的位置与高度（内容坐标）。
     *
     * 拖动落点、以及「点到哪儿就把光标放哪儿」都要用它，所以声明在两者之前。
     */
    val blockLayouts = remember { mutableStateMapOf<String, BlockLayout>() }

    /**
     * 请正文接手焦点，落到**离点击位置最近**的那一段。
     *
     * 刻意不再「一律给最后一段」：长文里只要判断偏一次，焦点就跑到文末、
     * 页面跟着滚到底部，观感就是「点一下，整页跳走了」。
     * 按落点找最近的一段之后，即使坐标判断有偏差，后果也只是落到邻近段落。
     *
     * **一段都没有**时（比如这篇只剩图片）现补一个空段落再给焦点 ——
     * 否则用户盯着一屏图片无处落笔。
     */
    fun requestBodyFocus(tapY: Float) {
        val textBlocks = state.blocks.filterIsInstance<EntryBlock.Text>()
        val targetId = if (textBlocks.isEmpty()) {
            viewModel.appendTextBlock()
        } else {
            textBlocks.minByOrNull { block ->
                val layout = blockLayouts[block.id] ?: return@minByOrNull Float.MAX_VALUE
                abs(layout.centerY - tapY)
            }?.id ?: textBlocks.last().id
        }
        focusToken += 1
        focusRequest = FocusRequest(blockId = targetId, token = focusToken)
    }

    /**
     * 把某一段滚到视野**中上部**，光标附近就是阅读位置。
     *
     * 两个要点：
     *
     * 1. **坐标要换算**。`blockLayouts` 记的是**视口坐标**（`onGloballyPositioned` 量出来的，
     *    已经扣掉了滚动量），而 `animateScrollTo` 要的是**内容坐标**。不把当前滚动量加回去，
     *    就会少滚一截 —— 段落越靠下差得越多，长文里表现为「移不到位」。
     *
     * 2. **不追求正中**。键盘吃掉下半屏之后，正中反而偏低；把落点放在视口约 35% 处，
     *    光标落在中上部，上方留白读起来更稳，也离键盘更远。
     *
     * 不用 bringIntoView 是因为它只保证「滚进视野」，往哪边滚由系统挑最近的边，观感是乱跳。
     */
    fun centerOnBlock(blockId: String) {
        val layout = blockLayouts[blockId] ?: return
        val viewport = viewportHeight.takeIf { it > 0 } ?: return

        val contentCenterY = layout.centerY + scrollState.value
        val target = (contentCenterY - viewport * FOCUS_LINE_RATIO).roundToInt()
        scope.launch {
            scrollState.animateScrollTo(target.coerceIn(0, scrollState.maxValue))
        }
    }

    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val imeHeight = WindowInsets.ime.getBottom(density)
    val keyboardVisible = imeHeight > 0

    /*
     * 键盘占位后视野变矮，居中要重算一次 —— 否则刚算好的位置会被键盘顶偏。
     * 只做一次，避免拖动/输入过程中反复滚动（那正是「乱跳」的来源）。
     */
    LaunchedEffect(imeHeight) {
        val id = focusedBlockId ?: return@LaunchedEffect
        if (imeHeight <= 0) return@LaunchedEffect
        delay(KEYBOARD_SETTLE_MS)
        centerOnBlock(id)
    }

    /*
     * 图片拖动排序的状态。
     *
     * [dragOffsetY] 是被拖那张图相对它原位置的位移；[blockLayouts] 记录每个块在正文里的
     * 位置与高度，松手时用它来算「落在两个块之间的哪儿」。用 map 而不是给每块存状态，
     * 是为了让落点计算能俯视整个正文，而不是各自为政。
     */
    var draggingBlockId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val haptics = LocalHapticFeedback.current

    /** 正文此刻的块 id，按显示顺序。落点与让位都按它算，拖动中每帧算一次。 */
    val blockIds = state.blocks.map { it.id }

    /**
     * 被拖图片此刻的中心（跟着手指走）。
     */
    val draggedCenterY: Float? = draggingBlockId?.let { id ->
        blockLayouts[id]?.let { it.centerY + dragOffsetY }
    }

    /**
     * 落点下标，拖动过程中实时算。
     *
     * 一个值管两件事：下方的块据此**实时让位**（没有让位，用户根本看不出会落在哪，只能松手试一次）；
     * 松手时也落到这里 —— 让位与落位同源，看到的缝隙就是落点。
     */
    val dropIndex: Int? = resolveDropIndex(
        blockIds = blockIds,
        layouts = blockLayouts,
        draggedId = draggingBlockId,
        draggedCenterY = draggedCenterY,
    )

    // 每跨过一格就轻轻震一下，等于「过了一道门槛」的确认
    LaunchedEffect(dropIndex) {
        if (dropIndex != null) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    /**
     * 松手：落到**此刻**的位置。
     *
     * 这里刻意重算一次落点，而不是复用上面那个 [dropIndex]。
     * [dropIndex] 是每次重组重新算出来的 val，而手指抬起的那一刻，
     * 最后一次 onDrag 引起的重组未必已经跑完 —— 于是松手用的会是**落后一帧**的落点，
     * 位移小的时候那一帧之差足以让落点退回原位，表现就是「拖到位了、松手却弹回去」。
     */
    fun finishDrag() {
        val draggedId = draggingBlockId
        if (draggedId != null) {
            val target = resolveDropIndex(
                blockIds = blockIds,
                layouts = blockLayouts,
                draggedId = draggedId,
                draggedCenterY = blockLayouts[draggedId]?.let { it.centerY + dragOffsetY },
            )
            if (target != null) {
                viewModel.moveBlock(draggedId, target)
            }
        }
        draggingBlockId = null
        dragOffsetY = 0f
    }

    /*
     * 键盘收起后，把焦点也一并收掉。
     *
     * 否则焦点还留在段落上、光标一直在那儿闪 —— 看起来像「还在编辑」，
     * 而用户按下返回键的本意恰恰是退出编辑状态。光标该跟着键盘一起走。
     *
     * 延后一拍是为了躲开键盘收起动画过程中的 insets 抖动，
     * 免得动画中间那一瞬间的「不可见」被当成「已经收起」而误清焦点。
     * 清掉之后点正文空白照常能重新拿回焦点（那条路会同时唤键盘）。
     */
    LaunchedEffect(keyboardVisible) {
        if (!keyboardVisible) {
            delay(KEYBOARD_SETTLE_MS)
            runCatching { focusManager.clearFocus() }
        }
    }

    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingCaptureUri
        pendingCaptureUri = null
        if (saved && uri != null) viewModel.addImage(uri)
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK_COUNT),
    ) { uris -> uris.forEach { viewModel.addImage(it) } }

    // 语音输入：识别完直接追加成新的一段，不用切出去再进来
    val voice = rememberVoiceInput(
        host = viewModel,
        onResult = viewModel::appendText,
    )

    BackHandler(enabled = !state.finished) { viewModel.onClose() }

    LaunchedEffect(state.finished) {
        if (state.finished) onBack()
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(context.getString(message))
        viewModel.consumeMessage()
    }

    Scaffold(
        modifier = modifier.then(sharedModifier),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            EditorTopBar(
                dayKey = state.dayKey,
                pinned = state.pinned,
                onBack = viewModel::onClose,
                onTogglePinned = viewModel::togglePinned,
                onCopy = {
                    val text = state.plainText()
                    if (text.isBlank()) {
                        Toast.makeText(context, R.string.timeline_nothing_to_copy, Toast.LENGTH_SHORT).show()
                    } else {
                        copyToClipboard(context, text)
                    }
                },
                onShare = {
                    val text = state.plainText()
                    // 只带当前真正被引用的图片，别把已经删掉的块留下的图片也发出去
                    val imageFiles = state.blocks
                        .filterIsInstance<EntryBlock.Image>()
                        .mapNotNull { state.images[it.imageId] }
                        .map { LocalImages.file(context, it.fileName) }
                    val shared = Sharing.shareEntry(
                        context = context,
                        text = text,
                        imageFiles = imageFiles,
                        chooserTitle = context.getString(R.string.editor_share),
                    )
                    if (!shared) {
                        // 既没文字也没图片，说一声，别让用户以为点漏了
                        Toast.makeText(context, R.string.timeline_nothing_to_copy, Toast.LENGTH_SHORT).show()
                    }
                },
                onPasteImage = { pasteImageFromClipboard(context, viewModel) },
                onVoice = voice.start,
                onDelete = { showDeleteDialog = true },
            )
        },
        bottomBar = {
            EditorToolbar(
                onPickImages = {
                    galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onTakePhoto = {
                    val uri = createCaptureUri(context)
                    if (uri != null) {
                        pendingCaptureUri = uri
                        captureLauncher.launch(uri)
                    }
                },
                onInsertEmoji = { emojiTarget = EmojiTarget.Body },
            )
        },
    ) { innerPadding ->
        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding))
        } else {
            /*
             * 外层 Box 负责「点空白处也能开始写」。
             *
             * Compose 的事件从内往外冒泡：输入框自己会消费点击（定位光标），图片也会消费
             * （打开大图），所以只有真正落在段落与段落之间的空隙、以及列表下方的空白上的
             * 点击才会走到这里。点到哪儿都只是把光标送到最后一个段落，不会改变任何内容。
             */
            val blankTapSource = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    // 记下正文视口的高度：居中要按它算，键盘弹起后它会变
                    .onGloballyPositioned { coords -> viewportHeight = coords.size.height }
                    /*
                     * 「点空白处开始写」。
                     *
                     * 这里**不能**用普通的 clickable，而且点在段落上时必须什么都不做 ——
                     * 原因是 BasicTextField 内部的双击选词要求两次点击都归它：
                     * 它第一次抬手时不消费 up（要先看是不是长按），那个 up 会冒泡到这里；
                     * 一旦我们在这里抢着改焦点，双击序列就断了 ——
                     * 表现正是「长按能选、双击选不中」（长按走的是另一条分支，不受影响）。
                     *
                     * 所以只在「落点不在任何段落上」时才把焦点交给正文。
                     */
                    .pointerInput(state.blocks, blockLayouts.size) {
                        detectTapGestures { offset ->
                            val onTextBlock = state.blocks
                                .filterIsInstance<EntryBlock.Text>()
                                .any { block ->
                                    val layout = blockLayouts[block.id] ?: return@any false
                                    offset.y >= layout.top && offset.y <= layout.top + layout.height
                                }
                            // 点在段落之外：把焦点交给离落点最近的那一段
                            if (!onTextBlock) requestBodyFocus(offset.y)
                        }
                    },
            ) {
                /*
                 * 用 Column + verticalScroll，而不是 LazyColumn：键盘高度由底部工具条自己
                 * 用 windowInsetsPadding 处理（Scaffold 已把它算进 innerPadding），
                 * 这里**不能再加 imePadding()** —— 否则可视区被扣两次，写到第三行光标就出界。
                 * 普通滚动容器对输入框的 bringIntoView 也更可靠，光标会跟着自动滚进视野。
                 */
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = DaybookSpacing.screenHorizontal),
                ) {
                    MoodRow(
                        mood = state.mood,
                        moodEmoji = state.moodEmoji,
                        onSelectMood = viewModel::setMood,
                        onPickCustomEmoji = { emojiTarget = EmojiTarget.Mood },
                        modifier = Modifier.padding(vertical = 4.dp),
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )

                    // key 是必要的：没有它，插入/删除块时光标位置会串到别的块上
                    state.blocks.forEach { block ->
                        key(block.id) {
                            val isDragging = draggingBlockId == block.id

                            /*
                             * 让位：落点后面的块整体下移一个被拖块的高度，
                             * 正文里空出那条「图片将要掉进去的缝」。
                             *
                             * 只有落点**真的离开了原位**才让（判定见 shouldMakeRoom）：
                             * 否则拿起图片的那一瞬间正文就自己让开一格，看着像「已经挪到位」，
                             * 松手却什么都没换 —— 也就是「明明让位了，松手又回去了」。
                             */
                            val makeRoom = shouldMakeRoom(
                                blockId = block.id,
                                blockIds = blockIds,
                                draggedId = draggingBlockId,
                                dropIndex = dropIndex,
                            )
                            /*
                             * 让位的高度按**缩放后**的预览尺寸算。
                             *
                             * 被拖的图已经缩到 45%，如果还要求下面让出整张图的高度，
                             * 相邻的卡片就会「嗖」地跑出去很远；而缩略图实际只占那么一小块。
                             * 让位尺寸与预览尺寸共用同一个系数，视觉和布局才对得上。
                             */
                            val draggedHeight = (
                                (draggingBlockId?.let { blockLayouts[it]?.height } ?: 0) *
                                    DRAG_PREVIEW_SCALE
                                ).toInt()
                            val roomShift by animateFloatAsState(
                                targetValue = if (makeRoom) draggedHeight.toFloat() else 0f,
                                animationSpec = tween(DaybookMotion.FAST_MS),
                                label = "roomShift",
                            )

                            BlockItem(
                                block = block,
                                image = (block as? EntryBlock.Image)?.let { state.images[it.imageId] },
                                requestFocusToken = focusRequest?.takeIf { it.blockId == block.id }?.token,
                                onFocusHandled = { focusRequest = null },
                                onTextChange = { viewModel.onTextChange(block.id, it) },
                                cursorEdit = state.cursorEdit?.takeIf { it.blockId == block.id },
                                onSelectionChange = { viewModel.onSelectionChange(block.id, it) },
                                onTextFocused = {
                                    focusedBlockId = block.id
                                    centerOnBlock(block.id)
                                },
                                onRemoveImage = {
                                    val imageId = (block as? EntryBlock.Image)?.imageId
                                    if (imageId != null) {
                                        viewModel.removeImageBlock(block.id, imageId)
                                    } else {
                                        viewModel.removeBlock(block.id)
                                    }
                                },
                                onImageClick = { viewingImage = it },
                                isDragging = isDragging,
                                onDragStart = {
                                    // 拿起来的一瞬间给一下系统触感，确认「抓住了」
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    draggingBlockId = block.id
                                    dragOffsetY = 0f
                                },
                                onDrag = { dragOffsetY += it },
                                onDragEnd = ::finishDrag,
                                modifier = Modifier
                                    /*
                                     * 记录位置**必须在 offset 之前**。
                                     *
                                     * offset 是布局修饰符，挂在它后面的 onGloballyPositioned
                                     * 会连位移一起量进去。让位一发生，被让位的块就把「让位后的位置」
                                     * 写了进来，而落点计算又会加上手指偏移 —— 位移被算了两次，
                                     * 算出的落点就回到原位，表现就是「明明让位了，松手各回各家」。
                                     */
                                    .onGloballyPositioned { coords ->
                                        blockLayouts[block.id] = BlockLayout(
                                            top = coords.positionInParent().y,
                                            height = coords.size.height,
                                        )
                                    }
                                    .zIndex(if (isDragging) 1f else 0f)
                                    .offset {
                                        IntOffset(
                                            x = 0,
                                            y = if (isDragging) {
                                                dragOffsetY.roundToInt()
                                            } else {
                                                roomShift.roundToInt()
                                            },
                                        )
                                    },
                            )
                        }
                    }

                    Spacer(Modifier.height(48.dp))
                }
            }
        }
    }

    val target = emojiTarget
    if (target != null) {
        EmojiPickerSheet(
            recent = state.recentEmoji,
            onPick = { glyph ->
                when (target) {
                    EmojiTarget.Body -> viewModel.insertEmoji(glyph)
                    EmojiTarget.Mood -> viewModel.setMoodEmoji(glyph)
                }
                emojiTarget = null
            },
            onDismiss = { emojiTarget = null },
        )
    }

    viewingImage?.let { image ->
        val images = remember(state.blocks, state.images) {
            state.blocks.filterIsInstance<EntryBlock.Image>().mapNotNull { state.images[it.imageId] }
        }
        if (images.isNotEmpty()) ImageViewer(
            images = images,
            initialPage = images.indexOf(image).coerceAtLeast(0),
            onDismiss = { viewingImage = null },
            onShare = { currentImage ->
                val shared = Sharing.shareImages(
                    context = context,
                    files = listOf(LocalImages.file(context, currentImage.fileName)),
                    chooserTitle = context.getString(R.string.action_share),
                )
                if (!shared) {
                    scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.share_image_missing))
                    }
                }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.editor_delete_confirm_title)) },
            text = { Text(stringResource(R.string.editor_delete_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteEntry()
                    },
                ) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTopBar(
    dayKey: Int,
    pinned: Boolean,
    onBack: () -> Unit,
    onTogglePinned: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onPasteImage: () -> Unit,
    onVoice: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val today = remember { DayKeys.of(System.currentTimeMillis()) }

    DaybookTopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_arrow_left),
                    contentDescription = stringResource(R.string.action_back),
                )
            }
        },
        title = {
            /*
             * 不指定 style，用 M3 TopAppBar 默认的 titleLarge —— 与时间线/日历/搜索/设置保持一致。
             *
             * 保存状态不再显示：自动保存本来就是这个编辑器的默认行为，
             * 顶栏一直挂个「已保存」既不提供信息，也在跟标题抢注意力。
             */
            Text(text = DayKeys.formatDate(dayKey.takeIf { it > 0 } ?: today))
        },
        actions = {
            // 语音输入放在菜单左边：它是「写」的动作，和置顶/分享/删除不是一类
            IconButton(onClick = onVoice) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_microphone),
                    contentDescription = stringResource(R.string.timeline_voice_input),
                )
            }
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_dots_three_vertical),
                    contentDescription = stringResource(R.string.action_more),
                )
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = {
                        Text(stringResource(if (pinned) R.string.editor_unpin else R.string.editor_pin))
                    },
                    onClick = {
                        menuExpanded = false
                        onTogglePinned()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.editor_copy)) },
                    onClick = {
                        menuExpanded = false
                        onCopy()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.editor_share)) },
                    onClick = {
                        menuExpanded = false
                        onShare()
                    },
                )

                // 分隔线的位置不是随手加的：上面三项作用于「内容」，下面两项作用于「这一篇」，
                // 「删除」再用一条线单独隔开。菜单项挤成一坨就分不出哪些是同类操作。
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                DropdownMenuItem(
                    text = { Text(stringResource(R.string.editor_paste_image)) },
                    onClick = {
                        menuExpanded = false
                        onPasteImage()
                    },
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                DropdownMenuItem(
                    text = { Text(stringResource(R.string.editor_delete)) },
                    colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        },
    )
}

@Composable
private fun EditorToolbar(
    onPickImages: () -> Unit,
    onTakePhoto: () -> Unit,
    onInsertEmoji: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // 键盘高度在这里统一处理：Scaffold 会把工具条的实际高度算进 innerPadding，
                // 所以正文区不需要（也不该）再叠一次 imePadding
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ToolbarAction(R.drawable.ic_ph_image, stringResource(R.string.editor_gallery), onPickImages)
            ToolbarAction(R.drawable.ic_ph_camera, stringResource(R.string.editor_camera), onTakePhoto)
            ToolbarAction(R.drawable.ic_ph_smiley, stringResource(R.string.editor_emoji), onInsertEmoji)
        }
    }
}

@Composable
private fun ToolbarAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null || text.isBlank()) {
        Toast.makeText(context, R.string.timeline_nothing_to_copy, Toast.LENGTH_SHORT).show()
        return
    }
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_name), text))
    Toast.makeText(context, R.string.timeline_copied, Toast.LENGTH_SHORT).show()
}

/**
 * 拍照落点放在 cache 里，通过 FileProvider 授权给相机 App 写入。
 * 这样**不需要声明 CAMERA 权限**，也不用申请存储权限。
 */
private fun createCaptureUri(context: Context): Uri? = runCatching {
    val dir = File(context.cacheDir, CAPTURE_DIR).apply { mkdirs() }
    val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}.getOrNull()

private fun pasteImageFromClipboard(context: Context, viewModel: EditorViewModel) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = clipboard?.primaryClip
    val uri = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).uri else null
    if (uri != null) {
        viewModel.addImage(uri)
    } else {
        Toast.makeText(context, R.string.editor_clipboard_empty, Toast.LENGTH_SHORT).show()
    }
}

private const val MAX_PICK_COUNT = 9
private const val CAPTURE_DIR = "capture"

/** 键盘收起后等这么久再清焦点，避开收起动画里的 insets 抖动。 */
private const val KEYBOARD_SETTLE_MS = 250L

/**
 * 聚焦时把这一段放到视口的多高位置（0 = 顶部，1 = 底部）。
 *
 * 取 0.35 而不是 0.5：键盘吃掉下半屏后，正中会显得偏低；放在中上部，
 * 光标离键盘更远、上方留白也更舒服。
 */
private const val FOCUS_LINE_RATIO = 0.35f

/** 一次焦点请求：交给哪个块，以及本次请求的序号（同值不触发，所以必须带序号）。 */
private data class FocusRequest(val blockId: String, val token: Long)

/** 共享元素开关，与 EntryCard 里那个同义（实测已排除它是掉帧原因）。 */
private const val SHARED_TRANSITION_ENABLED = true

// ---------- 预览 ----------

@Preview(name = "编辑器排版 · 浅色", showBackground = true, backgroundColor = 0xFFFBF8F3)
@Preview(
    name = "编辑器排版 · 深色",
    showBackground = true,
    backgroundColor = 0xFF15130F,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun EditorBlocksPreview() {
    DaybookTheme(dynamicColor = false) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DaybookSpacing.screenHorizontal),
        ) {
            previewBlocks.forEach { block ->
                key(block.id) {
                    BlockItem(
                        block = block,
                        image = null,
                        requestFocusToken = null,
                        onFocusHandled = {},
                        onTextChange = {},
                        onTextFocused = {},
                        onRemoveImage = {},
                        onImageClick = {},
                        isDragging = false,
                        onDragStart = {},
                        onDrag = {},
                        onDragEnd = {},
                    )
                }
            }
        }
    }
}
