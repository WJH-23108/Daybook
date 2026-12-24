package com.daybook.journal.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import coil.compose.AsyncImage
import com.daybook.journal.R
import com.daybook.journal.core.designsystem.DaybookMotion
import com.daybook.journal.core.util.LocalImages
import com.daybook.journal.domain.model.JournalImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

@Composable
fun ImageViewer(
    image: JournalImage,
    onDismiss: () -> Unit,
    onShare: (() -> Unit)? = null,
) {
    ImageViewer(
        images = listOf(image),
        initialPage = 0,
        onDismiss = onDismiss,
        onShare = onShare?.let { share -> { _: JournalImage -> share() } },
    )
}

@Composable
fun ImageViewer(
    images: List<JournalImage>,
    initialPage: Int,
    onDismiss: () -> Unit,
    onShare: ((JournalImage) -> Unit)? = null,
) {
    if (images.isEmpty()) return
    val pager = rememberPagerState(initialPage.coerceIn(images.indices)) { images.size }
    var dismissProgress by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Color.Black.copy(alpha = 1f - dismissProgress * 0.72f))
            },
        ) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = images.size > 1,
            ) { index ->
                ViewerPage(images[index], index, pager, onDismiss) { dismissProgress = it }
            }

            Row(
                modifier = Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onShare != null) {
                    IconButton(onClick = { images.getOrNull(pager.currentPage)?.let(onShare) }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ph_share_network),
                            contentDescription = stringResource(R.string.action_share),
                            tint = Color.White,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        painter = painterResource(R.drawable.ic_ph_x),
                        contentDescription = stringResource(R.string.action_close),
                        tint = Color.White,
                    )
                }
            }
            if (images.size > 1) {
                Text(
                    text = stringResource(R.string.viewer_page, pager.currentPage + 1, images.size),
                    modifier = Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(16.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun ViewerPage(
    image: JournalImage,
    page: Int,
    pager: PagerState,
    onDismiss: () -> Unit,
    onDismissProgress: (Float) -> Unit,
) {
    val context = LocalContext.current
    val file = remember(context, image.fileName) { LocalImages.file(context, image.fileName) }
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    val updateProgress by rememberUpdatedState(onDismissProgress)
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    val view = remember(image.id) { ImageTransform(image.width, image.height) }
    var animation by remember(image.id) { mutableStateOf<Job?>(null) }
    var dragY by remember(image.id) { mutableFloatStateOf(0f) }
    val animationSpec = tween<Float>(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing)

    fun updateDrag(offset: Float) {
        dragY = offset.coerceAtLeast(0f)
        updateProgress((dragY / view.viewport.height.coerceAtLeast(1) * 2).coerceIn(0f, 1f))
    }

    AsyncImage(
        model = file,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize()
            .clipToBounds()
            .onSizeChanged { view.resize(it) }
            .pointerInput(view, direction, page) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    animation?.cancel()
                    val dismissThreshold = min(112.dp.toPx(), size.height * 0.22f)
                    val slop = viewConfiguration.touchSlop
                    var movement = Offset.Zero
                    var mode: ViewerDrag? = null
                    var pageDrag = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed } || event.changes.any { it.isConsumed }) break

                        val pan = event.calculatePan()
                        val fingers = event.changes.count { it.pressed && it.previousPressed }
                        if (fingers == 0) continue
                        if (fingers > 1) {
                            if (mode == ViewerDrag.Dismiss) updateDrag(0f)
                            mode = ViewerDrag.Transform
                        }
                        if (mode == null) {
                            movement += pan
                            if (movement.getDistance() <= slop) continue
                            val horizontal = abs(movement.x) > abs(movement.y)
                            val canPan = view.scale > 1.01f &&
                                (!horizontal || view.canPanHorizontally(movement.x))
                            mode = when {
                                canPan -> ViewerDrag.Transform
                                view.scale <= 1.01f && !horizontal && movement.y > 0f -> ViewerDrag.Dismiss
                                else -> break // 水平滑动从图片边缘开始时，直接交给 Pager。
                            }
                        }
                        when (mode) {
                            ViewerDrag.Transform -> {
                                val before = view.offset
                                view.transform(event.calculateCentroid(useCurrent = false), pan, event.calculateZoom())
                                if (fingers == 1 && abs(pan.x) > abs(pan.y) && pager.pageCount > 1) {
                                    // 已消费的拖动不能重新交给父手势，触边后只转交横向余量。
                                    val consumed = view.offset.x - before.x
                                    pageDrag += pager.dispatchRawDelta((pan.x - consumed) * direction)
                                }
                            }
                            ViewerDrag.Dismiss -> updateDrag(dragY + pan.y)
                        }
                        event.changes.forEach { it.consume() }
                    }
                    if (pageDrag != 0f) {
                        val threshold = size.width * 0.2f
                        val target = when {
                            pageDrag > threshold -> page + 1
                            pageDrag < -threshold -> page - 1
                            else -> page
                        }.coerceIn(0, pager.pageCount - 1)
                        animation = scope.launch { pager.animateScrollToPage(target) }
                    }
                    if (dragY >= dismissThreshold && dragY > 0f) {
                        dismiss()
                    } else if (dragY > 0f) {
                        animation = scope.launch {
                            Animatable(dragY).animateTo(0f, animationSpec) { updateDrag(value) }
                        }
                    }
                }
            }
            .pointerInput(view) {
                detectTapGestures(
                    onTap = { dismiss() },
                    onDoubleTap = { tap ->
                        animation?.cancel()
                        val fromScale = view.scale
                        val fromOffset = view.offset
                        val targetScale = if (fromScale > 1.01f) 1f else 2.5f
                        val targetOffset = if (targetScale == 1f) Offset.Zero
                        else view.zoomOffset(tap, targetScale)
                        animation = scope.launch {
                            Animatable(0f).animateTo(1f, animationSpec) {
                                view.setTransform(
                                    fromScale + (targetScale - fromScale) * value,
                                    fromOffset + (targetOffset - fromOffset) * value,
                                )
                            }
                        }
                    },
                )
            }
            .graphicsLayer {
                scaleX = view.scale
                scaleY = view.scale
                translationX = view.offset.x
                translationY = view.offset.y + dragY
            },
    )
}

private enum class ViewerDrag { Transform, Dismiss }

private class ImageTransform(private val width: Int, private val height: Int) {
    var viewport = IntSize.Zero
        private set
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    private val fittedSize: Size
        get() {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val fit = min(viewport.width.toFloat() / w, viewport.height.toFloat() / h)
            return Size(w * fit, h * fit)
        }

    fun resize(size: IntSize) {
        viewport = size
        setTransform(scale, offset)
    }

    fun canPanHorizontally(delta: Float): Boolean {
        val bound = horizontalBound(scale)
        return if (delta > 0f) offset.x < bound - 0.5f else offset.x > -bound + 0.5f
    }

    fun transform(centroid: Offset, pan: Offset, zoom: Float) {
        val nextScale = (scale * zoom).coerceIn(1f, 6f)
        setTransform(nextScale, zoomOffset(centroid, nextScale) + pan)
    }

    fun zoomOffset(point: Offset, nextScale: Float): Offset {
        val relative = point - Offset(viewport.width / 2f, viewport.height / 2f)
        return relative + (offset - relative) * (nextScale / scale)
    }

    fun setTransform(newScale: Float, newOffset: Offset) {
        val x = horizontalBound(newScale)
        val y = ((fittedSize.height * newScale - viewport.height) / 2f).coerceAtLeast(0f)
        scale = newScale
        offset = Offset(newOffset.x.coerceIn(-x, x), newOffset.y.coerceIn(-y, y))
    }

    private fun horizontalBound(zoom: Float): Float =
        ((fittedSize.width * zoom - viewport.width) / 2f).coerceAtLeast(0f)
}
