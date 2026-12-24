package com.daybook.journal.feature.changelog

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.daybook.journal.R
import com.daybook.journal.core.ui.DaybookTopAppBar
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.core.ui.EmptyState

/**
 * 更新日志。
 *
 * 内容直接读构建时同步进 assets 的 `CHANGELOG.md`（与仓库根目录那一份同源），
 * 所以不需要在代码里再维护一遍版本历史。
 *
 * 每个版本会先显示一段「简介」—— 那段话说明这次更新是干什么的，下面的条目只补细节。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangelogScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val releases = remember { loadChangelog(context) }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DaybookTopAppBar(
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ph_arrow_left),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                title = { Text(stringResource(R.string.changelog_title)) },
            )
        },
    ) { innerPadding ->
        if (releases.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.changelog_empty),
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(
                    start = DaybookSpacing.screenHorizontal,
                    end = DaybookSpacing.screenHorizontal,
                    top = 4.dp,
                    bottom = 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                items(items = releases, key = { it.version }) { release ->
                    ReleaseSection(release)
                }
            }
        }
    }
}

@Composable
private fun ReleaseSection(release: Release) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = release.version,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (release.date.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = release.date,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 简介：排在条目之前，字号与正文一致但颜色收一档，视觉上从属于版本号
        if (release.summary.isNotEmpty()) {
            Text(
                text = release.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        release.groups.forEach { group ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // 隐式分组（没写 ### 小节）的标题为空，不占位
                if (group.title.isNotEmpty()) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                group.items.forEach { item ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = item,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(start = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

// ---------- 解析 ----------

internal data class Release(
    val version: String,
    val date: String,
    /** 版本标题下、第一个小节之前的那段话。可能为空（老版本没写）。 */
    val summary: String,
    val groups: List<ReleaseGroup>,
)

internal data class ReleaseGroup(
    val title: String,
    val items: List<String>,
)

/**
 * 极简 Markdown 解析：只认四种行。
 *
 * `## 1.2.3 — 日期` 开一个版本；紧随其后、`###` 之前的一段普通文字是简介；
 * `### 小节` 开一个分组；`- 条目` 收一条内容。
 * 其余（文档大标题、分隔线、表格）一律忽略 —— 刻意不引 Markdown 库，
 * 因为这份文档的格式由我们自己控制，保持简单比通用更重要。
 */
internal fun parseChangelog(markdown: String): List<Release> {
    val releases = mutableListOf<Release>()
    var version: String? = null
    var date = ""
    val summaryLines = mutableListOf<String>()
    var groups = mutableListOf<ReleaseGroup>()
    var groupTitle: String? = null
    var items = mutableListOf<String>()

    fun flushGroup() {
        val title = groupTitle
        if (title != null && items.isNotEmpty()) {
            groups += ReleaseGroup(title, items.toList())
        }
        groupTitle = null
        items = mutableListOf()
    }

    fun flushRelease() {
        flushGroup()
        val current = version
        if (current != null && (groups.isNotEmpty() || summaryLines.isNotEmpty())) {
            releases += Release(
                version = current,
                date = date,
                summary = summaryLines.joinToString(" ").trim(),
                groups = groups.toList(),
            )
        }
        version = null
        date = ""
        summaryLines.clear()
        groups = mutableListOf()
    }

    markdown.lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        when {
            line.startsWith("## ") -> {
                flushRelease()
                val heading = line.removePrefix("## ").trim()
                // 形如「0.2.0 — 2026-10-15」或「0.1.0 - 2026-10-15」
                val separator = heading.indexOfFirst { it == '—' || it == '-' }
                if (separator > 0) {
                    version = heading.substring(0, separator).trim()
                    date = heading.substring(separator + 1).trim().trimStart('-', '—').trim()
                } else {
                    version = heading
                    date = ""
                }
            }

            line.startsWith("### ") -> {
                flushGroup()
                groupTitle = line.removePrefix("### ").trim()
            }

            // 条目：允许不写 `### 小节` —— 日志现在就是扁平的，
            // 此时归入一个标题为空的隐式分组，UI 不显示空标题。
            line.startsWith("- ") && version != null -> {
                if (groupTitle == null) groupTitle = ""
                items += line.removePrefix("- ").trim()
            }

            // 简介：版本已经开始，但还没进入任何小节，且这行是普通段落
            version != null && groupTitle == null && isPlainParagraph(line) -> {
                summaryLines += line
            }

            else -> Unit
        }
    }
    flushRelease()

    return releases
}

/** 排除标题、分隔线、表格、列表项 —— 剩下的才算简介段落。 */
private fun isPlainParagraph(line: String): Boolean =
    line.isNotEmpty() &&
        line != "---" &&
        !line.startsWith("#") &&
        !line.startsWith("-") &&
        !line.startsWith("|") &&
        !line.startsWith(">") &&
        !line.startsWith("```")

private fun loadChangelog(context: Context): List<Release> = runCatching {
    val markdown = context.assets.open(CHANGELOG_ASSET).bufferedReader().use { it.readText() }
    parseChangelog(markdown)
}.getOrDefault(emptyList())

private const val CHANGELOG_ASSET = "CHANGELOG.md"
