package com.daybook.journal.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daybook.journal.core.designsystem.DaybookMotion
import com.daybook.journal.domain.model.Mood

/**
 * 心情选择行：5 档 + 一个自定义 Emoji 位。
 *
 * 只用 Emoji 表达心情，不额外配色 —— 界面里已经有动态取色，再加一套色彩语言会打架。
 */
@Composable
fun MoodRow(
    mood: Mood?,
    moodEmoji: String?,
    onSelectMood: (Mood?) -> Unit,
    onPickCustomEmoji: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Mood.entries.forEach { candidate ->
            val selected = moodEmoji == null && mood == candidate
            MoodChip(
                emoji = candidate.emoji,
                selected = selected,
                onClick = { onSelectMood(if (selected) null else candidate) },
            )
        }
        MoodChip(
            emoji = moodEmoji ?: "＋",
            selected = moodEmoji != null,
            onClick = onPickCustomEmoji,
        )
    }
}

@Composable
private fun MoodChip(
    emoji: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val background by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        animationSpec = tween(durationMillis = DaybookMotion.FAST_MS),
        label = "moodChipBackground",
    )
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = emoji, fontSize = 20.sp)
    }
}
