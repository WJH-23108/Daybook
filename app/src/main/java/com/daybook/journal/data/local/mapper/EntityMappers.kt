package com.daybook.journal.data.local.mapper

import com.daybook.journal.data.local.entity.BlockEntity
import com.daybook.journal.data.local.entity.EntryEntity
import com.daybook.journal.data.local.entity.ImageEntity
import com.daybook.journal.domain.model.BlockType
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.model.Mood

/**
 * 实体 ↔ 领域模型 的搬运。
 *
 * 放在一层薄薄的 mapper 里，好处是数据库的列名/可空性变化不会漏到 UI 层，
 * 也让单元测试可以直接对着领域模型断言。
 */

fun EntryEntity.toDomain(): JournalEntry = JournalEntry(
    id = id,
    createdAt = createdAt,
    updatedAt = updatedAt,
    dayKey = dayKey,
    plainText = plainText,
    mood = Mood.fromLevel(mood),
    moodEmoji = moodEmoji,
    pinned = pinned,
)

/**
 * 领域 → 实体。
 *
 * 注意 [EntryEntity.pinnedAt] 这里给的是 `null`：置顶时间只由「置顶」这个动作写入，
 * 而领域模型只关心「是否置顶」、不携带时间。所以**保存正文时不能直接用它的结果覆盖行**，
 * 否则每写一个字就把置顶时间冲掉、排序乱掉 —— 见 `RoomJournalRepository.saveEntry`，
 * 那里会把原有的 pinnedAt 读回来。
 */
fun JournalEntry.toEntity(
    deletedAt: Long? = null,
    syncState: String = SYNC_STATE_LOCAL,
): EntryEntity = EntryEntity(
    id = id,
    createdAt = createdAt,
    updatedAt = updatedAt,
    dayKey = dayKey,
    plainText = plainText,
    mood = mood?.level,
    moodEmoji = moodEmoji,
    pinned = pinned,
    pinnedAt = null,
    deletedAt = deletedAt,
    syncState = syncState,
)

/**
 * 块实体 → 领域块。
 *
 * 认不出的类型返回 null，由上层的 `mapNotNull` 丢掉。这里要处理两种情况：
 *   · 已废弃的 `divider`（0.2.0 移除了分隔线，但老数据里还留着）
 *   · 未来版本才有的新类型（当前版本渲染不了）
 * 另外 `type=image` 却没有 imageId 的脏数据也返回 null —— 一条坏记录不该让整篇日记打不开。
 */
fun BlockEntity.toDomainOrNull(): EntryBlock? = when (BlockType.fromWire(type)) {
    BlockType.TEXT -> EntryBlock.Text(id = id, text = text.orEmpty())
    BlockType.IMAGE -> imageId?.let { EntryBlock.Image(id = id, imageId = it) }
    null -> null
}

fun EntryBlock.toEntity(entryId: String, orderIndex: Int): BlockEntity = when (this) {
    is EntryBlock.Text -> BlockEntity(
        id = id,
        entryId = entryId,
        orderIndex = orderIndex,
        type = BlockType.TEXT.wire,
        text = text,
        imageId = null,
    )

    is EntryBlock.Image -> BlockEntity(
        id = id,
        entryId = entryId,
        orderIndex = orderIndex,
        type = BlockType.IMAGE.wire,
        text = null,
        imageId = imageId,
    )
}

fun ImageEntity.toDomain(): JournalImage = JournalImage(
    id = id,
    fileName = fileName,
    thumbName = thumbName,
    width = width,
    height = height,
    sizeBytes = sizeBytes,
    createdAt = createdAt,
)

fun JournalImage.toEntity(sha256: String? = null): ImageEntity = ImageEntity(
    id = id,
    fileName = fileName,
    thumbName = thumbName,
    width = width,
    height = height,
    sizeBytes = sizeBytes,
    sha256 = sha256,
    createdAt = createdAt,
)

const val SYNC_STATE_LOCAL = "local"
const val SYNC_STATE_DIRTY = "dirty"
