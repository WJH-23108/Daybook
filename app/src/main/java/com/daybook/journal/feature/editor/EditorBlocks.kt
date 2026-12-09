package com.daybook.journal.feature.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.daybook.journal.R
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
) {
    Box(modifier = modifier.fillMaxWidth()) {
        when (block) {
            is EntryBlock.Text -> TextBlockEditor(
                text = block.text,
                requestFocusToken = requestFocusToken,
                onFocusHandled = onFocusHandled,
                onTextChange = onTextChange,
                onFocused = onTextFocused,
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
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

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

    LaunchedEffect(text) {
        if (field.text != text) {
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
            keyboard?.show()
            onFocusHandled()
        }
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
                if (textChanged) onTextChange(new.text)
            },
            modifier = Modifier
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    if (focusState.isFocused) {
                        // 点到输入框本身时也确认一下键盘在（对付「焦点还在但键盘没了」）
                        keyboard?.show()
                        // 通知外层：把这一段滚到视野中央
                        onFocused()
                    }
                }
                .weight(1f)
                .padding(vertical = 6.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { innerTextField ->
                if (field.text.isEmpty()) {
                    Text(
                        text = "写点什么…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                }
                innerTextField()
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
                    text = "图片已丢失",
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
                contentDescription = "删除图片",
                tint = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 只是为了让上面那行条件修饰符读起来干净一点。 */
