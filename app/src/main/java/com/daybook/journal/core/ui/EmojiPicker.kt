package com.daybook.journal.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.domain.model.EntryBlock

/** Emoji 面板的用途：插入正文，还是设为心情。 */
enum class EmojiTarget { Body, Mood }

/**
 * Emoji 选择面板。
 *
 * 用系统 Emoji 字形（不打包 emoji 字体/图片），所以这里存的、显示的都是标准 Unicode 字符，
 * 复制到别处一样正常。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPickerSheet(
    recent: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DaybookSpacing.screenHorizontal)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (recent.isNotEmpty()) {
                SectionLabel("最近使用")
                EmojiGrid(emoji = recent, onPick = onPick)
            }
            SectionLabel("常用")
            EmojiGrid(emoji = COMMON_EMOJI, onPick = onPick)
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmojiGrid(emoji: List<String>, onPick: (String) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        emoji.forEach { glyph ->
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable { onPick(glyph) },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = glyph, fontSize = 24.sp)
            }
        }
    }
}

/** 内置常用 Emoji：覆盖「心情 / 日常 / 自然 / 食物 / 活动 / 符号」六类，够日常写日记用。 */
private val COMMON_EMOJI: List<String> = listOf(
    "😄", "🙂", "😐", "😔", "😣", "😪", "🥱", "🤔",
    "😍", "🥳", "😭", "😤", "😅", "🤯", "😴", "🤒",
    "❤️", "🔥", "✨", "🎉", "👏", "🙏", "💪", "🤝",
    "☀️", "🌙", "⭐", "☁️", "🌧️", "❄️", "🌈", "🌊",
    "🌱", "🌸", "🍂", "🌲", "🐱", "🐶", "🐦", "🦋",
    "☕", "🍜", "🍚", "🍰", "🍎", "🍺", "🥗", "🍫",
    "📖", "✍️", "💻", "🎧", "🎬", "🏃", "🚴", "🧘",
    "🚗", "✈️", "🏠", "🏢", "📝", "✅", "❌", "❗",
)

/** 把 Emoji 插到某个文本块末尾（[blockId] 为空时插到第一个文本块）。 */
internal fun appendEmojiToBlock(blocks: List<EntryBlock>, blockId: String?, glyph: String): List<EntryBlock> {
    val targetId = blockId ?: blocks.filterIsInstance<EntryBlock.Text>().firstOrNull()?.id
    return blocks.map { block ->
        if (block is EntryBlock.Text && block.id == targetId) block.copy(text = block.text + glyph) else block
    }
}
