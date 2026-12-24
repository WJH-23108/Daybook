package com.daybook.journal.core.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import com.daybook.journal.R
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.daybook.journal.core.designsystem.DaybookMotion
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.core.util.LocalImages
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.MAX_CARD_THUMBS
import com.daybook.journal.domain.model.TimelineCard

/**
 * 时间线卡片。
 *
 * 无阴影、无描边，靠 `surfaceContainer` 与页面的 `background` 之间的色差把卡片「托」起来。
 * 按压时整张卡片轻微缩一下（150ms）—— 这是「长按有反应」的视觉那一半，
 * 触感那一半由调用方通过 HapticFeedback 触发。
 *
 * 进入多选模式后，左侧露出选择圈，选中时整张卡片描一圈主色边。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun EntryCard(
    card: TimelineCard,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    val entry = card.entry
    val summary = entry.summary()

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) PRESS_SCALE else 1f,
        animationSpec = tween(durationMillis = DaybookMotion.FAST_MS),
        label = "entryCardPressScale",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0f)
        },
        animationSpec = tween(durationMillis = DaybookMotion.FAST_MS),
        label = "entryCardSelectionBorder",
    )

    /*
     * 共享元素：这张卡片和它展开后的编辑页共用同一个 key。
     * 打开时卡片形状「长成」整页，返回时缩回这张卡片 —— 所以转场方向天然就是「哪里来回哪去」。
     */
    val sharedScope = LocalSharedTransitionScope.current
    val visibilityScope = LocalAnimatedVisibilityScope.current
    val sharedModifier = if (SHARED_TRANSITION_ENABLED && sharedScope != null && visibilityScope != null) {
        with(sharedScope) {
            Modifier.sharedBounds(
                sharedContentState = rememberSharedContentState(key = entryContainerKey(entry.id)),
                animatedVisibilityScope = visibilityScope,
                boundsTransform = { _, _ ->
                    tween(durationMillis = DaybookMotion.SLOW_MS, easing = FastOutSlowInEasing)
                },
            )
        }
    } else {
        Modifier
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            /*
             * 把描边留到淡出结束，常态滚动不挂透明绘制层。
             *
             * 别小看这一条：`border` 即便是全透明也要建一层绘制，列表里每张卡片都挂一个，
             * 滚动时就是白白多出来的开销。（graphicsLayer 留着，因为按压动画要用它。）
             */
            .then(
                if (selectionMode && borderColor.alpha > 0.01f) {
                    Modifier.border(
                        width = 2.dp,
                        color = borderColor,
                        shape = MaterialTheme.shapes.medium,
                    )
                } else {
                    Modifier
                },
            )
            .combinedClickable(
                interactionSource = interactionSource,
                // 保留系统涟漪（点击反馈），缩放负责表达「按住了」
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .then(sharedModifier),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(DaybookSpacing.cardPadding),
            verticalAlignment = Alignment.Top,
        ) {
            AnimatedVisibility(
                visible = selectionMode,
                enter = expandHorizontally(tween(DaybookMotion.FAST_MS), expandFrom = Alignment.Start) +
                    fadeIn(tween(DaybookMotion.FAST_MS)),
                exit = shrinkHorizontally(tween(DaybookMotion.FAST_MS), shrinkTowards = Alignment.Start) +
                    fadeOut(tween(DaybookMotion.FAST_MS)),
            ) {
                Box(Modifier.padding(end = 12.dp)) { SelectionIndicator(selected = selected) }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EntryCardHeader(entry)

                if (summary.isNotEmpty()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (card.hasImages) {
                    ThumbnailRow(card.thumbNames, card.extraImageCount)
                }
            }
        }
    }
}

/** 多选模式下的选择圈：选中时填充主色 + 白色对勾。 */
@Composable
private fun SelectionIndicator(selected: Boolean) {
    val background by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = tween(durationMillis = DaybookMotion.FAST_MS),
        label = "selectionIndicatorBackground",
    )

    Box(
        modifier = Modifier
            .padding(top = 2.dp)
            .size(22.dp)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(
            visible = selected,
            enter = scaleIn(tween(DaybookMotion.FAST_MS), initialScale = 0.8f) + fadeIn(tween(DaybookMotion.FAST_MS)),
            exit = scaleOut(tween(DaybookMotion.FAST_MS), targetScale = 0.8f) + fadeOut(tween(DaybookMotion.FAST_MS)),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun EntryCardHeader(entry: JournalEntry) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val glyph = entry.moodGlyph()
        if (glyph != null) {
            Text(text = glyph, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
        }
        if (entry.pinned) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_push_pin),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            // 日期格式化每秒会被每张卡片调用两次（每次重组都算），缓存住 ——
            // DateTimeFormatter 每次都要分配对象，列表滚动时这是白烧的 CPU。
            text = remember(entry.dayKey, entry.createdAt) {
                "${DayKeys.formatShort(entry.dayKey)} · ${DayKeys.formatTime(entry.createdAt)}"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ThumbnailRow(names: List<String>, extraCount: Int, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val thumbnails = names.take(MAX_CARD_THUMBS)
        thumbnails.forEachIndexed { index, name ->
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))) {
                AsyncImage(
                    model = remember(name) {
                        // 固定解码尺寸和缓存键，卡片重新入屏时可直接复用缩略图。
                        ImageRequest.Builder(context)
                            .data(LocalImages.file(context, name))
                            .size(THUMB_DECODE_PX)
                            .memoryCacheKey(name)
                            .diskCacheKey(name)
                            .build()
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                if (index == thumbnails.lastIndex && extraCount > 0) {
                    Box(
                        modifier = Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+$extraCount", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

/** 按下时缩到 97%：足够察觉，又不会让布局看起来在晃。 */
private const val PRESS_SCALE = 0.97f

/** 卡片缩略图的解码尺寸：显示是 64dp，128px 在两倍屏上也够清晰。 */
private const val THUMB_DECODE_PX = 128

/**
 * 共享元素开关。
 *
 * 之前怀疑它是掉帧源头（SharedTransitionLayout 要每帧追踪所有注册的共享元素，列表里每张卡片都在注册），
 * 实测排除了：关掉它前后，稳态帧耗时都是 5ms 左右，没有差别。
 */
private const val SHARED_TRANSITION_ENABLED = true
