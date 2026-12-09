package com.daybook.journal.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 最近使用的 Emoji。只留最近 N 个，避免无限增长。 */
@Entity(tableName = "recent_emoji")
data class RecentEmojiEntity(
    @PrimaryKey val emoji: String,
    val usedAt: Long,
)
