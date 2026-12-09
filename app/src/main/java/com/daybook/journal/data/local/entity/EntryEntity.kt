package com.daybook.journal.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 日记主表。
 *
 * 时间统一存 UTC epoch millis；主键用 UUID 而非自增，二期上云时不需要做 id 重映射。
 */
@Entity(
    tableName = "entries",
    indices = [
        Index("createdAt"),
        Index("dayKey"),
        // 时间线的排序是 pinnedAt IS NULL, pinnedAt DESC, createdAt DESC
        Index("pinnedAt", "createdAt"),
    ],
)
data class EntryEntity(
    @PrimaryKey val id: String,
    val createdAt: Long,
    val updatedAt: Long,
    val dayKey: Int,
    val plainText: String,
    val mood: Int?,
    val moodEmoji: String?,
    val pinned: Boolean,
    /**
     * 置顶时间；未置顶为 null。
     *
     * 排序靠它而不是布尔值，是为了让**最后置顶的那篇排在最前** ——
     * 只按 pinned 排的话，同属置顶的几篇只能再按创建时间排，
     * 于是刚置顶的旧日记会掉到历史置顶的下面。
     */
    val pinnedAt: Long?,
    /** 软删除时间；一期不写，回收站二期启用。 */
    val deletedAt: Long?,
    /** 二期同步状态：local / dirty / synced。 */
    val syncState: String,
)
