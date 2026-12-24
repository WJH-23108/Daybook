package com.daybook.journal.feature.timeline

import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.annotation.DrawableRes
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import com.daybook.journal.core.designsystem.DaybookMotion
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daybook.journal.R
import com.daybook.journal.core.ui.DaybookLargeTopAppBar
import com.daybook.journal.core.ui.DaybookTopAppBar
import com.daybook.journal.core.ui.rememberVoiceInput
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.core.designsystem.DaybookTheme
import com.daybook.journal.core.ui.EmptyState
import com.daybook.journal.core.ui.EntryCard
import com.daybook.journal.core.util.Sharing
import com.daybook.journal.domain.model.JournalEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 时间线：卡片流，按创建时间倒序（置顶优先）。长按进入多选。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    onOpenEntry: (String) -> Unit,
    onNewEntry: () -> Unit,
    onOpenReview: () -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TimelineViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    // 语音输入：权限申请、录音浮层、出错提示都由这个共享组件处理，
    // 这里只需要决定「识别出来的文字怎么用」。
    val voice = rememberVoiceInput(
        host = viewModel,
        onResult = { text ->
            // 先落库再进编辑器：长句子不适合塞进导航参数
            viewModel.createEntryWithText(text) { newId -> onOpenEntry(newId) }
        },
    )

    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf(false) }

    // 多选模式下按返回键先退出多选，而不是直接离开 App
    BackHandler(enabled = state.selectionMode) { viewModel.exitSelection() }

    /*
     * 删除后的撤销条：**只负责显示**，不再自己数秒。
     *
     * 倒计时在 RecentlyDeletedHolder 里（跟进程同寿），所以「删除后 3 秒」是实时走的 ——
     * 删完立刻去别的页面逛一圈再回来，窗口早就关了，不会还挂着一条。
     * 窗口结束时 pending 变空，这个 LaunchedEffect 被取消，Snackbar 随之消失。
     *
     * 删除走的是软删除（只写 deletedAt），所以撤销是瞬时的、也不会因为 App 被杀而丢数据。
     */
    /*
     * 置顶保护拦下删除时给一句提示。
     *
     * 用 Toast 而不是 Snackbar：撤销条也在这个 snackbarHostState 上，
     * 两个 showSnackbar 会互相取消 —— 保护提示一弹，撤销条就被挤掉了。
     * 保护提示不需要「操作」，Toast 足够，也不占那个队列。
     */
    LaunchedEffect(state.blockedPinnedCount) {
        val count = state.blockedPinnedCount
        if (count <= 0) return@LaunchedEffect
        val message = if (count == 1) {
            context.getString(R.string.timeline_pinned_protected_one)
        } else {
            context.getString(R.string.timeline_pinned_protected_many, count)
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.consumeBlockedPinned()
    }

    val pendingDeletion by viewModel.pendingDeletion.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDeletion) {
        val deletion = pendingDeletion ?: return@LaunchedEffect

        val message = if (deletion.entryIds.size == 1) {
            context.getString(R.string.timeline_deleted_one)
        } else {
            context.getString(R.string.timeline_deleted_many, deletion.entryIds.size)
        }

        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = context.getString(R.string.action_undo),
            // 显示多久由数据层的倒计时决定：窗口一关，pending 变空，这里就被取消
            duration = SnackbarDuration.Indefinite,
            withDismissAction = false,
        )

        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoDelete(deletion.entryIds)
        }
    }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (state.selectionMode) {
                SelectionTopBar(
                    selectedCount = state.selectedCount,
                    allSelected = state.allSelected,
                    onExit = viewModel::exitSelection,
                    onToggleAll = {
                        if (state.allSelected) viewModel.clearSelection() else viewModel.selectAll()
                    },
                )
            } else {
                DaybookLargeTopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    // 左上：随机回顾；右上：搜索
                    navigationIcon = {
                        IconButton(onClick = onOpenReview) {
                            Icon(
                                painter = painterResource(R.drawable.ic_ph_shuffle),
                                contentDescription = stringResource(R.string.timeline_review),
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenSearch) {
                            Icon(
                                painter = painterResource(R.drawable.ic_ph_magnifying_glass),
                                contentDescription = stringResource(R.string.nav_search),
                            )
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        bottomBar = {
            // 操作栏只在多选时出现；这样它和 FAB 不会同时占着底部
            if (state.selectionMode) {
                SelectionActionsBar(
                    pinActionState = state.pinActionState,
                    onTogglePin = {
                        val pinned = state.pinActionState == PinActionState.ALL_PINNED
                        viewModel.setPinnedForSelected(pinned = !pinned)
                    },
                    onShare = {
                        val text = sharedText(state.selectedEntries)
                        val shared = Sharing.shareText(
                            context = context,
                            text = text,
                            chooserTitle = context.getString(R.string.timeline_share_title),
                        )
                        if (shared) {
                            viewModel.exitSelection()
                        } else {
                            // 选中的全是纯图片日记，没有文字可分享 —— 不能一声不吭
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    context.getString(R.string.timeline_nothing_to_share),
                                )
                            }
                        }
                    },
                    onDelete = { pendingDelete = true },
                )
            }
        },
        floatingActionButtonPosition = FabPosition.Center,
        floatingActionButton = {
            // 语音和写日记放成一对等大的按钮，居中排 —— 两者都是「新建一篇」的入口，
            // 摆成一大一小会让人以为哪个是次要的。
            if (!state.selectionMode) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FloatingActionButton(
                        onClick = voice.start,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ph_microphone),
                            contentDescription = stringResource(R.string.timeline_voice_input),
                        )
                    }
                    FloatingActionButton(onClick = onNewEntry) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ph_pencil_simple),
                            contentDescription = stringResource(R.string.fab_new_entry),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        /*
         * 位移动画期间需要「抬起来」的那些卡片。
         *
         * LazyColumn 是按顺序绘制的 —— 后画的盖住先画的。置顶会把卡片挪到列表**第一个**，
         * 于是它最先被画，位移动画中就从别人**底下**钻过去；而取消置顶它落到最后，反而在最上层。
         * 同一件事两种观感，根源就在这儿。
         *
         * 顺序一变，就把位置动过的那些卡片临时抬到最上层，动画结束再放回去。
         */
        var liftedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
        var lastOrder by remember { mutableStateOf<List<String>>(emptyList()) }

        LaunchedEffect(state.cards) {
            val currentOrder = state.cards.map { it.entry.id }
            val previousOrder = lastOrder
            // 先记下这一轮的顺序再去做延迟：否则刷新一来协程就被取消，delay 之后的赋值永远不执行
            lastOrder = currentOrder

            if (previousOrder.isEmpty() || currentOrder == previousOrder) return@LaunchedEffect

            val moved = currentOrder.filterIndexed { index, id ->
                previousOrder.indexOf(id) != index
            }.toSet()
            if (moved.isEmpty()) return@LaunchedEffect

            liftedIds = moved
            delay(REORDER_LIFT_MS)
            liftedIds = emptySet()
        }

        when {
            // 还在读库：留白，不要先闪一下「还没有日记」
            state.isLoading -> Box(modifier = Modifier.fillMaxSize().padding(innerPadding))

            state.cards.isEmpty() -> EmptyState(
                title = stringResource(R.string.empty_timeline_title),
                subtitle = stringResource(R.string.empty_timeline_subtitle),
                icon = R.drawable.ic_ph_pencil_simple,
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(
                    start = DaybookSpacing.screenHorizontal,
                    end = DaybookSpacing.screenHorizontal,
                    top = 4.dp,
                    // 给底部导航、FAB 与操作栏留出空间，最后一张卡片不被挡住
                    bottom = 120.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(DaybookSpacing.cardGap),
            ) {
                items(items = state.cards, key = { it.entry.id }) { card ->
                    val selected = card.entry.id in state.selectedIds

                    /*
                     * 左滑删除、右滑置顶。
                     *
                     * 执行动作放在 LaunchedEffect 里观察 currentValue 的变化：
                     * confirmValueChange 返回 false 只是「拒绝切换状态」，构不成一次确认。
                     *
                     * 两个关键点：
                     *
                     * 1. **key 里不能带 card.entry.pinned**。置顶会让 pinned 变化 → LaunchedEffect 重启，
                     *    而那时 reset() 还没跑完、currentValue 仍是 StartToEnd → **又执行一次置顶** →
                     *    pinned 再变 → 再重启…… 反复触发就是「动画抽搐」。
                     *
                     * 2. **card 要用 rememberUpdatedState 托住**。LaunchedEffect 的 block 是首次组合时
                     *    捕获的，直接读 card 会拿到旧的 pinned，于是「取消置顶」会被算成「再置顶一次」。
                     */
                    val swipeState = rememberSwipeToDismissBoxState()
                    val latestCard by rememberUpdatedState(card)
                    LaunchedEffect(swipeState, haptics) {
                        val settled = SwipeToDismissBoxValue.Settled
                        var previousTarget = settled
                        snapshotFlow { swipeState.targetValue }.collect { target ->
                            if (previousTarget == settled && target != settled &&
                                swipeState.currentValue == settled
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            previousTarget = target
                        }
                    }

                    LaunchedEffect(swipeState.currentValue) {
                        when (swipeState.currentValue) {
                            SwipeToDismissBoxValue.EndToStart -> {
                                viewModel.deleteOne(latestCard.entry.id)
                                /*
                                 * 用 snapTo 而不是 reset()：reset 是动画、要几百毫秒，
                                 * 而 deleteOne 会让这个 item 立刻从列表里消失、协程被取消，
                                 * 动画根本跑不完 —— 卡片状态就卡在「已被划走」上，
                                 * 撤销回来后还是一片空白。
                                 * snapTo 是同一帧内立即复位，赶在 item 被移除之前。
                                 */
                                swipeState.snapTo(SwipeToDismissBoxValue.Settled)
                            }

                            SwipeToDismissBoxValue.StartToEnd -> {
                                viewModel.togglePinned(latestCard.entry.id, !latestCard.entry.pinned)
                                swipeState.snapTo(SwipeToDismissBoxValue.Settled)
                            }

                            SwipeToDismissBoxValue.Settled -> Unit
                        }
                    }

                    /*
                     * 置顶或删除之后，卡片滑到新位置，而不是「啪」一下跳过去。
                     *
                     * 只给位移动画，fadeIn/fadeOut 都关掉：列表刷新很频繁
                     * （编辑一次正文就会重发），淡入淡出会让卡片一直闪，比硬跳更扰人。
                     *
                     * zIndex 负责「浮到别人上面」，阴影负责让它看起来真的被拎起来了 ——
                     * 两者都要：LazyColumn 的绘制顺序按 item 下标走，升到顶部的那张
                     * 反而是最先画的，光靠位移动画就会被压住。
                     */
                    SwipeToDismissBox(
                        state = swipeState,
                        enableDismissFromStartToEnd = !state.selectionMode,
                        // 置顶保护：已置顶的日记不给左滑删除入口 ——
                        // 否则滑出一片红、松手却删不掉，比不给滑更让人困惑
                        enableDismissFromEndToStart = !state.selectionMode &&
                            !(state.protectPinned && card.entry.pinned),
                        backgroundContent = {
                            SwipeActionBackground(
                                direction = swipeState.dismissDirection,
                                pinned = card.entry.pinned,
                                armed = swipeState.targetValue != SwipeToDismissBoxValue.Settled,
                            )
                        },
                        modifier = Modifier
                            .zIndex(if (card.entry.id in liftedIds) 1f else 0f)
                            .then(
                                if (card.entry.id in liftedIds) {
                                    Modifier.shadow(
                                        elevation = 12.dp,
                                        shape = MaterialTheme.shapes.medium,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .animateItem(
                                fadeInSpec = null,
                                fadeOutSpec = null,
                                placementSpec = spring(
                                    stiffness = Spring.StiffnessMediumLow,
                                    visibilityThreshold = IntOffset.VisibilityThreshold,
                                ),
                            ),
                    ) {
                        EntryCard(
                            card = card,
                            selectionMode = state.selectionMode,
                            selected = selected,
                            onClick = {
                                if (state.selectionMode) {
                                    viewModel.toggleSelection(card.entry.id)
                                } else {
                                    onOpenEntry(card.entry.id)
                                }
                            },
                            onLongClick = {
                                // 触感反馈：长按的「手感」。视觉反馈（缩放、选择圈）在 EntryCard 内部。
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (state.selectionMode) {
                                    viewModel.toggleSelection(card.entry.id)
                                } else {
                                    viewModel.startSelection(card.entry.id)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (pendingDelete) {
        AlertDialog(
            onDismissRequest = { pendingDelete = false },
            title = {
                Text(stringResource(R.string.timeline_delete_selected_confirm, state.selectedCount))
            },
            text = { Text(stringResource(R.string.editor_delete_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = false
                        viewModel.deleteSelected()
                    },
                ) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/** 多选模式顶栏：退出、已选数量、全选。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onExit: () -> Unit,
    onToggleAll: () -> Unit,
) {
    DaybookTopAppBar(
        navigationIcon = {
            IconButton(onClick = onExit) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_arrow_left),
                    contentDescription = stringResource(R.string.action_cancel),
                )
            }
        },
        title = { Text(stringResource(R.string.timeline_selected_count, selectedCount)) },
        actions = {
            TextButton(onClick = onToggleAll) {
                Text(
                    text = stringResource(
                        if (allSelected) R.string.action_deselect_all else R.string.action_select_all,
                    ),
                )
            }
        },
    )
}

/** 多选模式底部操作栏。置顶按钮的文案与显隐由 [pinActionState] 决定。 */
@Composable
private fun SelectionActionsBar(
    pinActionState: PinActionState,
    onTogglePin: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                // 选的既有置顶又有未置顶时不显示这个按钮 —— 点下去会发生什么说不清
                if (pinActionState != PinActionState.MIXED) {
                    val alreadyPinned = pinActionState == PinActionState.ALL_PINNED
                    SelectionAction(
                        icon = R.drawable.ic_ph_push_pin,
                        label = stringResource(
                            if (alreadyPinned) R.string.timeline_unpin else R.string.timeline_pin,
                        ),
                        onClick = onTogglePin,
                    )
                }
                SelectionAction(R.drawable.ic_ph_share_network, stringResource(R.string.timeline_share), onShare)
                SelectionAction(
                    icon = R.drawable.ic_ph_trash,
                    label = stringResource(R.string.action_delete),
                    onClick = onDelete,
                    destructive = true,
                )
            }
        }
    }
}

@Composable
private fun SelectionAction(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val tint = if (destructive) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
        )
    }
}

/** 多篇拼成一份；单篇时就是正文本身。 */
/**
 * 卡片滑动时露出的底色：左滑是删除（红），右滑是置顶（主色）。
 *
 * 只在滑动过程中可见，所以不追求精致 —— 重点是「方向 → 动作」一眼对得上。
 *
 * @param direction 当前滑动方向；`Settled` 时什么都不画
 * @param pinned 这一篇是否已置顶，决定右滑的文案是「置顶」还是「取消置顶」
 */
@Composable
private fun SwipeActionBackground(
    direction: SwipeToDismissBoxValue,
    pinned: Boolean,
    armed: Boolean,
) {
    if (direction == SwipeToDismissBoxValue.Settled) return

    val iconScale by animateFloatAsState(
        targetValue = if (armed) 1f else 0.88f,
        animationSpec = androidx.compose.animation.core.tween(DaybookMotion.FAST_MS),
        label = "swipeIconScale",
    )
    val isDelete = direction == SwipeToDismissBoxValue.EndToStart
    val container = if (isDelete) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val content = if (isDelete) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(MaterialTheme.shapes.medium)
            .background(container)
            .padding(horizontal = 20.dp),
        contentAlignment = if (isDelete) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(
                    if (isDelete) R.drawable.ic_ph_trash else R.drawable.ic_ph_push_pin,
                ),
                contentDescription = null,
                tint = content,
                modifier = Modifier.graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    isDelete -> stringResource(R.string.action_delete)
                    pinned -> stringResource(R.string.timeline_unpin)
                    else -> stringResource(R.string.timeline_pin)
                },
                style = MaterialTheme.typography.labelLarge,
                color = content,
            )
        }
    }
}

private fun sharedText(entries: List<JournalEntry>): String = entries
    .map { it.plainText.ifBlank { it.summary() } }
    .filter { it.isNotBlank() }
    .joinToString(separator = "\n\n———\n\n")

/** 撤销窗口。用户看到的就是「3 秒内可以后悔」。 */
/**
 * 重排后把「动过的卡片」浮在最上层多久。
 *
 * 略长于位移动画的收尾时间，确保动画结束时它还浮着 —— 提前放回去会在最后几帧露出被遮的模样。
 */
private const val REORDER_LIFT_MS = 500L

// ---------- 预览 ----------

@Preview(name = "时间线 · 浅色", showBackground = true, backgroundColor = 0xFFFBF8F3)
@Preview(
    name = "时间线 · 深色",
    showBackground = true,
    backgroundColor = 0xFF15130F,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun TimelinePreview() {
    DaybookTheme(dynamicColor = false) {
        LazyColumn(
            contentPadding = PaddingValues(DaybookSpacing.screenHorizontal),
            verticalArrangement = Arrangement.spacedBy(DaybookSpacing.cardGap),
        ) {
            items(com.daybook.journal.core.ui.previewCards) { card ->
                EntryCard(
                    card = card,
                    onClick = {},
                    onLongClick = {},
                    selectionMode = card.entry.pinned,
                    selected = card.entry.pinned,
                )
            }
        }
    }
}
