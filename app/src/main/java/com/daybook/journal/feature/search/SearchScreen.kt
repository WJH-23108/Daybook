package com.daybook.journal.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daybook.journal.R
import com.daybook.journal.core.ui.DaybookTopAppBar
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.core.designsystem.SearchHighlightDay
import com.daybook.journal.core.designsystem.SearchHighlightNight
import com.daybook.journal.core.ui.EmptyState
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.domain.model.JournalEntry

/** 搜索：正文全文检索，命中的词在结果里标黄。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onOpenEntry: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    /*
     * 输入框的值留在 UI 本地，不走 ViewModel 的 StateFlow 往返。
     *
     * 受控输入框的 value 必须在**同一个组合快照**里更新，敲下去的字才会当帧出现。
     * 若绑 ViewModel 的 StateFlow（collectAsStateWithLifecycle 多一跳协程调度），
     * 快速连打时 onValueChange 收到的是尚未回显的旧值，于是出现吞字、光标回跳。
     * 去抖只应该作用在查库那一步，不该作用在回显上。
     */
    var query by rememberSaveable { mutableStateOf(viewModel.query.value) }
    var initialFocusHandled by rememberSaveable { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        if (!initialFocusHandled) {
            initialFocusHandled = true
            if (query.isEmpty()) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { DaybookTopAppBar(title = { Text(stringResource(R.string.nav_search)) }) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = DaybookSpacing.screenHorizontal),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { newValue ->
                    query = newValue // 先本地回显，本帧立即生效
                    viewModel.onQueryChange(newValue)
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                placeholder = { Text(stringResource(R.string.search_hint)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_ph_magnifying_glass),
                        contentDescription = null,
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = {
                            query = ""
                            viewModel.onQueryChange("")
                        }) {
                            Icon(painterResource(R.drawable.ic_ph_x), stringResource(R.string.search_clear))
                        }
                    }
                } else null,
                singleLine = true,
                shape = MaterialTheme.shapes.small,
            )

            /*
             * 结果区用 weight(1f) 占「剩余高度」，而不是 fillMaxSize()：
             * 在 Column 里 fillMaxSize() 会去抢整个高度，与上面的输入框互相挤压。
             */
            when {
                !state.isSearching -> EmptyState(
                    title = stringResource(R.string.search_idle_title),
                    icon = R.drawable.ic_ph_magnifying_glass,
                    subtitle = stringResource(R.string.search_idle_subtitle),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )

                state.results.isEmpty() -> EmptyState(
                    title = stringResource(R.string.search_empty_title),
                    icon = R.drawable.ic_ph_magnifying_glass,
                    subtitle = stringResource(R.string.search_empty_subtitle),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )

                else -> LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "count") {
                        Text(
                            text = stringResource(R.string.search_result_count, state.results.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    items(items = state.results, key = { it.id }) { entry ->
                        SearchResultRow(
                            entry = entry,
                            keyword = query,
                            onClick = {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onOpenEntry(entry.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(entry: JournalEntry, keyword: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                // 缓存，别每次重组都重新格式化
                text = remember(entry.dayKey, entry.createdAt) {
                    "${DayKeys.formatShort(entry.dayKey)} · ${DayKeys.formatTime(entry.createdAt)}"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = highlighted(remember(entry.plainText, keyword) {
                    snippetAroundMatch(entry.plainText, keyword)
                }, keyword),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        val glyph = entry.moodGlyph()
        if (glyph != null) {
            Text(
                text = glyph,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/**
 * 把摘要里**每一处**命中的关键词标黄。
 *
 * 用 AnnotatedString 逐段拼，而不是 `String.replace` 加标记 ——
 * 后者会把插进去的标记再当成正文重新匹配一遍，而且没法控制哪些片段算命中。
 *
 * 深浅色**必须读主题，不能读系统设置**：用户在 App 内手动选了「深色」而系统还是浅色时，
 * `isSystemInDarkTheme()` 返回 false，于是浅色那套亮黄底配上了浅字，命中词几乎看不见。
 * 判据用「背景色亮不亮」，这样动态取色下也成立。
 */
@Composable
private fun highlighted(text: String, keyword: String): AnnotatedString {
    val needle = keyword.trim()
    if (needle.isEmpty()) return AnnotatedString(text)

    // 背景亮度：Material 的 surface 在深色主题下一定更暗，用它判断比读系统设置可靠
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val background = if (dark) SearchHighlightNight else SearchHighlightDay
    // 黄底上必须走深字；深色模式那块暗黄底则反过来用浅字，两边对比度都够
    val foreground = if (dark) Color(0xFFF5F1E8) else Color(0xFF1E1B17)

    return remember(text, needle, dark) {
        buildAnnotatedString {
            var cursor = 0
            while (cursor < text.length) {
                val hit = text.indexOf(needle, cursor, ignoreCase = true)
                if (hit < 0) {
                    append(text.substring(cursor))
                    break
                }
                append(text.substring(cursor, hit))
                withStyle(SpanStyle(background = background, color = foreground)) {
                    append(text.substring(hit, hit + needle.length))
                }
                cursor = hit + needle.length
            }
        }
    }
}
