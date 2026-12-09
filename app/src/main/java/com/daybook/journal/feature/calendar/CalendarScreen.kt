package com.daybook.journal.feature.calendar

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daybook.journal.R
import com.daybook.journal.core.ui.DaybookTopAppBar
import com.daybook.journal.core.designsystem.DaybookMotion
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.core.ui.EmptyState
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.domain.model.JournalEntry

/** 日历：月视图 + 打点，下方列出选中那天的日记。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    onOpenEntry: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CalendarViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DaybookTopAppBar(
                title = { Text(stringResource(R.string.nav_calendar)) },
                actions = {
                    // 翻到几个月之外以后，一键回到今天
                    TextButton(onClick = viewModel::goToToday) {
                        Text(stringResource(R.string.calendar_today))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            MonthHeader(
                month = state.visibleMonth,
                onPrevious = viewModel::showPreviousMonth,
                onNext = viewModel::showNextMonth,
            )
            WeekdayHeader()
            MonthGrid(
                month = state.visibleMonth,
                selectedDay = state.selectedDay,
                markers = state.markers,
                onSelect = viewModel::selectDay,
            )

            HorizontalDivider(
                modifier = Modifier.padding(top = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            if (state.selectedDayEntries.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.calendar_day_empty),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = DaybookSpacing.screenHorizontal,
                        end = DaybookSpacing.screenHorizontal,
                        top = 12.dp,
                        bottom = 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items = state.selectedDayEntries, key = { it.id }) { entry ->
                        DayEntryRow(entry = entry, onClick = { onOpenEntry(entry.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthHeader(
    month: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val date = DayKeys.toLocalDate(if (month > 0) month else DayKeys.of(System.currentTimeMillis()))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${date.year}年${date.monthValue}月",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 12.dp),
        )
        Box(Modifier.weight(1f))
        IconButton(onClick = onPrevious) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_left),
                contentDescription = stringResource(R.string.calendar_previous_month),
            )
        }
        IconButton(onClick = onNext) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_right),
                contentDescription = stringResource(R.string.calendar_next_month),
            )
        }
    }
}

@Composable
private fun WeekdayHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        WEEKDAY_LABELS.forEach { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MonthGrid(
    month: Int,
    selectedDay: Int,
    markers: Map<Int, Int>,
    onSelect: (Int) -> Unit,
) {
    val firstDate = DayKeys.toLocalDate(DayKeys.firstDayOfMonth(month))
    // 周日排在第一列：dayOfWeek.value 里周一是 1，所以取模转成「周日 = 0」
    val leadingBlanks = firstDate.dayOfWeek.value % 7
    val daysInMonth = firstDate.lengthOfMonth()
    val rowCount = (leadingBlanks + daysInMonth + 6) / 7
    val today = DayKeys.of(System.currentTimeMillis())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
    ) {
        repeat(rowCount) { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val dayOfMonth = row * 7 + column - leadingBlanks + 1
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (dayOfMonth in 1..daysInMonth) {
                            val dayKey = DayKeys.of(firstDate.year, firstDate.monthValue, dayOfMonth)
                            DayCell(
                                dayOfMonth = dayOfMonth,
                                isSelected = dayKey == selectedDay,
                                isToday = dayKey == today,
                                hasEntries = markers.containsKey(dayKey),
                                onClick = { onSelect(dayKey) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    dayOfMonth: Int,
    isSelected: Boolean,
    isToday: Boolean,
    hasEntries: Boolean,
    onClick: () -> Unit,
) {
    val background by animateColorAsState(
        targetValue = when {
            isSelected -> MaterialTheme.colorScheme.primary
            isToday -> MaterialTheme.colorScheme.surfaceContainerHighest
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = DaybookMotion.FAST_MS),
        label = "dayCellBackground",
    )
    val contentColor = if (isSelected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
            )
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            !hasEntries -> Color.Transparent
                            isSelected -> MaterialTheme.colorScheme.onPrimary
                            else -> MaterialTheme.colorScheme.primary
                        },
                    ),
            )
        }
    }
}

@Composable
private fun DayEntryRow(entry: JournalEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            // 缓存，别每次重组都重新格式化
            text = remember(entry.createdAt) { DayKeys.formatTime(entry.createdAt) },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            /*
             * 只有图片、没有文字的日记，摘要会是空的 —— 那样在日历里看起来就像一条空白记录。
             *
             * 这里可以直接判「有没有文字」：空日记根本不会落库（见 EditorViewModel.persist），
             * 所以能出现在这里的、又没有文字的，必定是纯图片日记。
             */
            text = entry.summary(maxLength = 40).ifBlank { stringResource(R.string.calendar_image_only) },
            style = MaterialTheme.typography.bodyMedium,
            color = if (entry.plainText.isBlank()) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        )
        val glyph = entry.moodGlyph()
        if (glyph != null) {
            Text(text = glyph, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private val WEEKDAY_LABELS = listOf("日", "一", "二", "三", "四", "五", "六")