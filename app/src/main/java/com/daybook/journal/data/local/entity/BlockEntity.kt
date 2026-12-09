package com.daybook.journal.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 正文块表。删除日记时级联删除它下面的块。
 *
 * `(entryId, orderIndex)` 联合索引覆盖「按篇取正文」这个最高频查询。
 */
@Entity(
    tableName = "blocks",
    foreignKeys = [
        ForeignKey(
            entity = EntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("entryId"), Index("entryId", "orderIndex"), Index("imageId")],
)
data class BlockEntity(
    @PrimaryKey val id: String,
    val entryId: String,
    val orderIndex: Int,
    /** text / image / divider，见 BlockType。 */
    val type: String,
    val text: String?,
    val imageId: String?,
)
