package com.daybook.journal.feature.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.daybook.journal.R
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.daybook.journal.core.util.LocalImages
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.JournalImage
import kotlinx.coroutines.delay

/**
 * 块渲染：按类型分发。目前只有「段落」与「图片」两种。
 *
 * [requestFocusToken] 非空表示「请这一段把焦点抢过去」。用一次性的令牌而不是布尔值：
 * 布尔值在「同一个块连续被请求两次」时值不变，`LaunchedEffect` 不会重启，
 * 表现为点了没反应 —— 这个死角在段落被删掉又新建时特别容易踩到。
 *
 * 拖动相关的几个回调只对图片块生效：段落要能选中文字，长按拖动会跟选词打架，
 * 而调顺序这件事有图片可拖就够了 —— 把图片往下拖，段落自然就上去了。
 */
@Composable
fun BlockItem(
    block: EntryBlock,
    image: JournalImage?,
    requestFocusToken: Long?,
    onFocusHandled: () -> Unit,
    onTextChange: (String) -> Unit,
    onTextFocused: () -> Unit,
    onRemoveImage: () -> Unit,
    onImageClick: (JournalImage) -> Unit,
    isDragging: Boolean,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
    cursorEdit: EditorCursorEdit? = null,
    onSelectionChange: (TextRange) -> Unit = {},
) {
    Box(modifier = modifier.fillMaxWidth()) {
        when (block) {
            is EntryBlock.Text -> TextBlockEditor(
                text = block.text,
                requestFocusToken = requestFocusToken,
                onFocusHandled = onFocusHandled,
                onTextChange = onTextChange,
                onFocused = onTextFocused,
                cursorEdit = cursorEdit,
                onSelectionChange = onSelectionChange,
            )

            is EntryBlock.Image -> ImageBlockView(
                image = image,
                isDragging = isDragging,
                onRemove = onRemoveImage,
                onOpen = onImageClick,
                onDragStart = onDragStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
            )
        }
    }
}

/**
 * 段落。
 *
 * 用户视角里没有「段落块」这个概念 —— 正文就是一段连续的文字，段与段之间只是换行。
 * 所以这里**不提供**「删除这一段」的入口（以前那个小 × 是块模型漏出来的破绽，
 * 也是「叉掉之后没法输入」的入口）。空段落由保存时自动清理，不打扰写作。
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TextBlockEditor(
    text: String,
    requestFocusToken: Long?,
    onFocusHandled: () -> Unit,
    onTextChange: (String) -> Unit,
    onFocused: () -> Unit,
    cursorEdit: EditorCursorEdit?,
    onSelectionChange: (TextRange) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current
    val textToolbar = LocalTextToolbar.current

    /*
     * 焦点落进这一段时，通知外面「把这一段滚到视野正中间」。
     *
     * 不再用 bringIntoView：它只保证「滚进视野」，具体滚到上沿还是下沿由系统挑**最近的边**，
     * 所以手指点在不同位置，页面会往不同方向弹 —— 观感就是「随机乱跳」。
     * 居中必须自己算，结果才确定：光标在哪一段，那一段就落在屏幕中央。
     */

    /*
     * 用 TextFieldValue 而不是裸 String —— 只有它带着 selection。
     *
     * 裸 String 的 BasicTextField 在刚拿到焦点时光标总是落在第 0 位，
     * 于是「点空白想接着写」的结果是光标跳到文字最前面，得再按一次才到末尾。
     *
     * text 依然由外部驱动，但只在「外部真的改了文本」（插入 Emoji、块被整体替换）时才覆盖本地；
     * 打字过程中两者始终一致，所以不会有回显滞后那类问题。
     */
    var field by remember {
        mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length)))
    }

    /** 焦点状态：再次点击弹菜单只用「点之前是否已聚焦」这一个判断。 */
    var focused by remember { mutableStateOf(false) }

    /** 文本排版结果：把光标位置换算成屏幕坐标，菜单才能贴在光标旁边。 */
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }

    /** 文本框内容区在窗口里的坐标：配合上一项做 local → root 换算。 */
    var fieldCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }

    /** 每次「轻点」+1，驱动下面重新计算位置并弹菜单。 */
    var menuRequest by remember { mutableIntStateOf(0) }

    var appliedEdit by remember { mutableStateOf<EditorCursorEdit?>(null) }
    LaunchedEffect(text, cursorEdit) {
        if (cursorEdit != null && cursorEdit != appliedEdit) {
            appliedEdit = cursorEdit
            field = TextFieldValue(text = text, selection = TextRange(cursorEdit.selection.end.coerceIn(0, text.length)))
        } else if (field.text != text) {
            field = TextFieldValue(text = text, selection = TextRange(text.length))
        }
    }

    /*
     * 被请求时：拿焦点 + 光标送到末尾 + 拉起键盘。三件事缺一不可：
     *
     *   · 不设 selection，光标会落在文字最前面（见上）；
     *   · 不 show()，则「键盘已收起但焦点还在」的局面下键盘再也回不来 ——
     *     此时 requestFocus() 是空操作，表现就是「点哪儿都没反应，只有点那一行才行」。
     */
    LaunchedEffect(requestFocusToken) {
        if (requestFocusToken != null) {
            runCatching { focusRequester.requestFocus() }
            field = field.copy(selection = TextRange(field.text.length))
            onSelectionChange(field.selection)
            keyboard?.show()
            onFocusHandled()
        }
    }

    /**
     * 在光标/选区位置弹系统文本菜单（复制 / 剪切 / 粘贴 / 全选）。
     *
     * 和长按选词、点光标手柄用的是同一个 [LocalTextToolbar]，所以外观与系统完全一致；
     * 哪些项该出现由传进去的回调决定 —— 传 `null` 那项就不显示：
     *   · 没有选区 → 不给「复制 / 剪切」；没有文字 → 不给「全选」；
     *   · 剪贴板空着 → 不给「粘贴」。
     *
     * 坐标要换算到 root：TextToolbar 内部按整个窗口定位，直接给文本局部坐标菜单会跑偏。
     */
    fun showSelectionMenu() {
        val layout = textLayout ?: return
        val coordinates = fieldCoordinates ?: return
        val value = field
        val content = value.text
        val selection = value.selection
        val hasSelection = !selection.collapsed
        val selected = if (hasSelection) content.substring(selection.min, selection.max) else ""
        val clip = clipboard.getText()?.text.orEmpty()
        // 四项全不可用（空文本 + 空剪贴板）就不弹，免得出来一个空菜单
        if (!hasSelection && clip.isEmpty() && content.isEmpty()) return

        val anchor = (if (hasSelection) selection.max else selection.min).coerceIn(0, content.length)
        val cursorRect = layout.getCursorRect(anchor)
        val topLeft = coordinates.localToRoot(cursorRect.topLeft)
        val bottomRight = coordinates.localToRoot(cursorRect.bottomRight)

        textToolbar.showMenu(
            rect = Rect(topLeft, bottomRight),
            onCopyRequested = if (hasSelection) {
                { clipboard.setText(AnnotatedString(selected)) }
            } else {
                null
            },
            onPasteRequested = if (clip.isNotEmpty()) {
                {
                    val current = field
                    val sel = current.selection
                    val merged = current.text.replaceRange(sel.min, sel.max, clip)
                    field = current.copy(text = merged, selection = TextRange(sel.min + clip.length))
                    onTextChange(merged)
                    onSelectionChange(field.selection)
                }
            } else {
                null
            },
            onCutRequested = if (hasSelection) {
                {
                    clipboard.setText(AnnotatedString(selected))
                    val current = field
                    val sel = current.selection
                    val merged = current.text.removeRange(sel.min, sel.max)
                    field = current.copy(text = merged, selection = TextRange(sel.min))
                    onTextChange(merged)
                    onSelectionChange(field.selection)
                }
            } else {
                null
            },
            onSelectAllRequested = if (content.isNotEmpty()) {
                {
                    field = field.copy(selection = TextRange(0, content.length))
                    onSelectionChange(field.selection)
                    // 全选之后菜单要「升级」成带复制/剪切的版本
                    menuRequest++
                }
            } else {
                null
            },
        )
    }

    LaunchedEffect(menuRequest) {
        if (menuRequest > 0) showSelectionMenu()
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = field,
            onValueChange = { new ->
                /*
                 * 只有**文字真的变了**才上报给 ViewModel。
                 *
                 * 双击选词、拖选择手柄都只改 selection、不改文字。如果照样上报，
                 * ViewModel 那边就会重建整个块列表 → 触发重组 → 参数重新传一遍，
                 * 刚选中的那段 selection 会在这一连串刷新里被冲掉 ——
                 * 表现就是「长按能选、双击选不中」。
                 */
                val textChanged = new.text != field.text
                field = new
                if (focused) onSelectionChange(new.selection)
                if (textChanged) {
                    onTextChange(new.text)
                    // 一开始打字就把「再次点击」弹出的菜单收掉，免得挡着字
                    textToolbar.hide()
                }
            },
            modifier = Modifier
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    focused = focusState.isFocused
                    if (focusState.isFocused) {
                        // 点到输入框本身时也确认一下键盘在（对付「焦点还在但键盘没了」）
                        keyboard?.show()
                        // 通知外层：把这一段滚到视野中央
                        onFocused()
                        val selection = cursorEdit?.takeIf { it != appliedEdit }?.selection ?: field.selection
                        onSelectionChange(selection)
                    } else {
                        textToolbar.hide()
                    }
                }
                /*
                 * 再次点击已聚焦的文本框 → 弹出选择菜单。
                 *
                 * 为什么放在 Initial 阶段且从不消费事件：光标定位仍由 BasicTextField
                 * 自己的手势处理，这里只「旁听」一次轻点，绝不能抢。判断三件事：
                 *   · 按下前就已有焦点（第一次点击是聚焦，不弹菜单，否则一进页面就弹）；
                 *   · 抬起时移动没超过 touchSlop（拖动是在选文字，不是轻点）；
                 *   · 按住时间没到长按时长（长按由 BasicTextField 自己弹选词菜单，别弹两次）。
                 *
                 * 判定成立时只是把 menuRequest +1，真正的弹菜单在 LaunchedEffect 里 ——
                 * 那一拍 BasicTextField 已经把光标挪到点击处，菜单才贴在**新**光标位置。
                 */
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        val wasFocused = focused
                        val downPosition = down.position
                        val downTime = down.uptimeMillis
                        var isTap = true
                        var upTime = downTime
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                isTap = false
                                break
                            }
                            if (!change.pressed) {
                                upTime = change.uptimeMillis
                                break
                            }
                            if ((change.position - downPosition).getDistance() >
                                viewConfiguration.touchSlop
                            ) {
                                isTap = false
                                break
                            }
                        }
                        if (isTap && wasFocused &&
                            upTime - downTime < viewConfiguration.longPressTimeoutMillis
                        ) {
                            menuRequest++
                        }
                    }
                }
                .weight(1f)
                .padding(vertical = 6.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            onTextLayout = { textLayout = it },
            decorationBox = { innerTextField ->
                /*
                 * 这里再包一层 Box 只为拿到内容区坐标：菜单要贴在光标上，
                 * 而 TextLayoutResult 给的是相对文本原点的坐标，必须知道文本原点
                 * 在窗口里的位置才能换算。Box 的左上角就是文本原点。
                 */
                Box(modifier = Modifier.onGloballyPositioned { fieldCoordinates = it }) {
                    if (field.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.editor_block_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                    }
                    innerTextField()
                }
            },
        )
    }
}

/** 编辑器里的图片按这个尺寸解码：手机屏上够清楚，内存却只有原图四分之一。 */
private const val MAX_IMAGE_DECODE_PX = 1080

/**
 * 拖动时被拎起的那张图缩到多大。
 *
 * 缩到 45% 是刻意的：图片本身往往占大半屏，原尺寸拖动会**挡住落点**，
 * 两张图相邻时更是几乎看不见能落在哪。缩下来之后手指周围能露出上下文，
 * 下面的块也只需要让出这一小段高度，不会「跑得很远」。
 *
 * 让位的高度与此共用同一个值（见 EditorScreen），否则视觉与布局会对不上。
 */
internal const val DRAG_PREVIEW_SCALE = 0.45f

/** 拖动中略微透明，既能看清叠在谁身上，又能看出它「正在被拿着」。 */
private const val DRAG_PREVIEW_ALPHA = 0.9f

/** 等键盘落定再滚视野，避开它滑上来那 300ms 里的抖动。 */
private const val KEYBOARD_SETTLE_MS = 250L

@Composable
private fun ImageBlockView(
    image: JournalImage?,
    isDragging: Boolean,
    onRemove: () -> Unit,
    onOpen: (JournalImage) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val context = LocalContext.current

    /*
     * 用 rememberUpdatedState 托住这三个回调。
     *
     * 关键在于 `pointerInput` 的 key 是图片 id —— key 不变时它**不会重启**，
     * 里面的 lambda 就一直是**第一次组合时**的那一份。而 onDragEnd 捕获了拖动过程中
     * 实时算出的落点（那个值每次重组都是新的），用旧闭包就等于拿到初始的 null，
     * 于是「明明让位了、松手却什么也没发生」。
     */
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            /*
             * 长按之后可以上下拖，把这张图挪到别的位置。
             *
             * 用「长按后拖动」而不是普通拖动：正文本身是滚动容器，
             * 普通拖动会被滚动抢走，而且图片上还有单击查看大图。
             * 长按这个动作不跟任何人冲突。
             */
            .pointerInput(image?.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { currentOnDragStart() },
                    onDrag = { change, amount ->
                        change.consume()
                        currentOnDrag(amount.y)
                    },
                    onDragEnd = { currentOnDragEnd() },
                    onDragCancel = { currentOnDragEnd() },
                )
            },
    ) {
        if (image == null) {
            // 文件丢了也不能让整篇日记打不开，给个明确的占位
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.editor_image_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            // 宽高比取自入库时记录的尺寸，避免加载时列表跳动；极端长图限制在合理区间
            val ratio = (image.width.toFloat() / image.height.toFloat()).coerceIn(0.6f, 2.4f)
            AsyncImage(
                model = remember(image.id) {
                    /*
                     * 显式限定解码尺寸。
                     *
                     * 入库的压缩图长边有 2048，按原尺寸解码一张就是十几 MB；编辑器里一屏可能
                     * 有三四张。限制到 1080 后画质在手机屏上没区别，内存却只剩四分之一，
                     * 直接少一大截 GC 抖动 —— 图片多的日记滚动/进页面时的掉帧主要来自这里。
                     */
                    ImageRequest.Builder(context)
                        .data(LocalImages.file(context, image.fileName))
                        .size(MAX_IMAGE_DECODE_PX)
                        .build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio)
                    .then(if (isDragging) Modifier.shadow(8.dp, MaterialTheme.shapes.small) else Modifier)
                    .clip(MaterialTheme.shapes.small)
                    .graphicsLayer {
                        if (isDragging) {
                            scaleX = DRAG_PREVIEW_SCALE
                            scaleY = DRAG_PREVIEW_SCALE
                            alpha = DRAG_PREVIEW_ALPHA
                        }
                    }
                    // 点图片全屏查看（可捏合放大）
                    .clickable { onOpen(image) },
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_x),
                contentDescription = stringResource(R.string.editor_remove_image),
                tint = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 只是为了让上面那行条件修饰符读起来干净一点。 */
