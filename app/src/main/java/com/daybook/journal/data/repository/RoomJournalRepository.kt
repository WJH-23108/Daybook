package com.daybook.journal.data.repository

import androidx.room.withTransaction
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.data.local.DaybookDatabase
import com.daybook.journal.data.local.entity.EntryEntity
import com.daybook.journal.data.local.entity.EntryStats
import com.daybook.journal.data.local.entity.RecentEmojiEntity
import com.daybook.journal.data.local.mapper.SYNC_STATE_LOCAL
import com.daybook.journal.data.local.mapper.toDomain
import com.daybook.journal.data.local.mapper.toDomainOrNull
import com.daybook.journal.data.local.mapper.toEntity
import com.daybook.journal.data.media.ImageStore
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.model.MAX_CARD_THUMBS
import com.daybook.journal.domain.model.Mood
import com.daybook.journal.domain.model.TimelineCard
import com.daybook.journal.domain.repository.JournalRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room 实现的日记仓库。
 *
 * 写操作统一走事务：一篇日记 = entries + blocks 两张表，
 * 中途失败不能留下「有正文没图片」这种半截状态。
 */
@Singleton
class RoomJournalRepository @Inject constructor(
    private val db: DaybookDatabase,
    private val imageStore: ImageStore,
) : JournalRepository {

    private val entryDao = db.entryDao()
    private val blockDao = db.blockDao()
    private val imageDao = db.imageDao()
    private val recentEmojiDao = db.recentEmojiDao()

    // ---------- 读取 ----------

    override fun observeTimeline(): Flow<List<JournalEntry>> =
        entryDao.observeTimeline().map { rows -> rows.map { it.toDomain() } }

    override fun observeTimelineCards(): Flow<List<TimelineCard>> =
        combine(
            entryDao.observeTimeline(),
            blockDao.observeThumbsByEntry(),
        ) { rows, thumbs ->
            val thumbsByEntry = thumbs.groupBy({ it.entryId }, { it.thumbName })
            rows.map { row ->
                val allThumbs = thumbsByEntry[row.id].orEmpty()
                TimelineCard(
                    entry = row.toDomain(),
                    thumbNames = allThumbs.take(MAX_CARD_THUMBS),
                    totalImageCount = allThumbs.size,
                )
            }
        }
            /*
             * 去掉内容没变的重复发射。
             *
             * 编辑一篇日记时，自动保存会 400ms 一次地删掉再插回 blocks 行 ——
             * thumbs 那条 Flow 因此被唤醒，但聚合出来的卡片列表其实一模一样。
             * 不过滤的话，时间线（转场期间它与编辑器同时在组合中）就会被无谓地重组。
             */
            .distinctUntilChanged()

    override fun observeEntriesOnDay(dayKey: Int): Flow<List<JournalEntry>> =
        entryDao.observeOnDay(dayKey).map { rows -> rows.map { it.toDomain() } }

    override fun observeDayMarkers(fromDayKey: Int, toDayKey: Int): Flow<Map<Int, Int>> =
        entryDao.observeDayMarkers(fromDayKey, toDayKey)
            .map { rows -> rows.associate { it.dayKey to it.count } }

    override fun observeStats(): Flow<EntryStats> = entryDao.observeStats()
        /*
         * 统计是全表聚合（COUNT / SUM / COUNT DISTINCT），而它挂在 entries 表的
         * 失效通知上 —— 编辑器自动保存每 400ms 写一次，就触发一次全表聚合，
         * 而写日记期间这三个数字几乎从不变化。
         *
         * 挡掉内容没变的重复发射，设置页的统计就不会被无谓地重组。
         */
        .distinctUntilChanged()

    override fun observeRecentEmoji(limit: Int): Flow<List<String>> =
        recentEmojiDao.observeRecent(limit)

    override fun search(query: String): Flow<List<JournalEntry>> =
        entryDao.search(query.trim()).map { rows -> rows.map { it.toDomain() } }

    override suspend fun getDetail(entryId: String): EntryDetail? {
        val entry = entryDao.findById(entryId)?.toDomain() ?: return null
        // 认不出的块（含废弃的 divider）在这里被丢掉，不会让整篇打不开
        val blocks = blockDao.forEntry(entryId).mapNotNull { it.toDomainOrNull() }
        val imageIds = blocks.filterIsInstance<EntryBlock.Image>().map { it.imageId }
        val images = if (imageIds.isEmpty()) {
            emptyMap()
        } else {
            imageDao.findByIds(imageIds).associate { it.id to it.toDomain() }
        }
        return EntryDetail(entry = entry, blocks = blocks, images = images)
    }

    override suspend fun latestEntry(): JournalEntry? = entryDao.latest()?.toDomain()

    override suspend fun randomEntry(excludingId: String?): JournalEntry? = entryDao.random(excludingId)?.toDomain()

    override suspend fun hasEntryOnDay(dayKey: Int): Boolean = entryDao.countOnDay(dayKey) > 0

    // ---------- 写入 ----------

    override suspend fun createEntry(createdAt: Long): String {
        val id = UUID.randomUUID().toString()
        entryDao.upsert(
            EntryEntity(
                id = id,
                createdAt = createdAt,
                updatedAt = createdAt,
                dayKey = DayKeys.of(createdAt),
                plainText = "",
                mood = null,
                moodEmoji = null,
                pinned = false,
                pinnedAt = null,
                deletedAt = null,
                syncState = SYNC_STATE_LOCAL,
            ),
        )
        return id
    }

    override suspend fun saveEntry(detail: EntryDetail) {
        db.withTransaction {
            /*
             * 保住置顶时间。
             *
             * 领域模型只带「是否置顶」，不带置顶时间；而排序要用时间。
             * 如果直接 upsert(toEntity())，每保存一次正文就把 pinnedAt 写成 null，
             * 置顶顺序立刻乱掉（刚置顶的会掉下去）。所以先读回原值再写。
             */
            val existing = entryDao.findById(detail.entry.id)
            entryDao.upsert(
                detail.entry.toEntity().copy(
                    pinned = existing?.pinned ?: detail.entry.pinned,
                    pinnedAt = existing?.pinnedAt,
                ),
            )

            // 块整体替换：一篇日记的块数量级很小（几十），换来的是无需维护 diff 的简单。
            blockDao.deleteForEntry(detail.entry.id)
            blockDao.upsertAll(
                detail.blocks.mapIndexed { index, block -> block.toEntity(detail.entry.id, index) },
            )
        }
    }

    override suspend fun setMood(entryId: String, mood: Mood?, moodEmoji: String?) {
        entryDao.updateMood(entryId, mood?.level, moodEmoji, System.currentTimeMillis())
    }

    /**
     * 置顶 / 取消置顶。
     *
     * 置顶时记下**此刻**的时间，时间线的排序据此让「最后置顶的排最前」——
     * 只按布尔值排的话，同属置顶的几篇只能再按创建时间排，
     * 刚置顶的旧日记会掉到历史置顶的下面。
     */
    override suspend fun setPinned(entryId: String, pinned: Boolean) {
        val now = System.currentTimeMillis()
        entryDao.updatePinned(
            id = entryId,
            pinned = pinned,
            pinnedAt = if (pinned) now else null,
            updatedAt = now,
        )
    }

    override suspend fun setPinnedForEntries(entryIds: List<String>, pinned: Boolean) {
        // `IN ()` 是语法错误，空列表必须在这里挡住
        if (entryIds.isEmpty()) return
        val now = System.currentTimeMillis()
        entryDao.updatePinnedForIds(
            ids = entryIds,
            pinned = pinned,
            pinnedAt = if (pinned) now else null,
            updatedAt = now,
        )
    }

    /**
     * 软删除。
     *
     * 只写 `deletedAt`，行与块、图片都原样留着 —— 撤销时一个 UPDATE 就能复原。
     * 真正的删除由 [purgeEntry] 在撤销窗口过后执行。
     */
    override suspend fun deleteEntry(entryId: String) {
        entryDao.softDelete(entryId, System.currentTimeMillis())
    }

    override suspend fun deleteEntries(entryIds: List<String>) {
        if (entryIds.isEmpty()) return
        entryDao.softDeleteIds(entryIds, System.currentTimeMillis())
    }

    override suspend fun restoreEntry(entryId: String) {
        entryDao.restore(entryId)
    }

    override suspend fun restoreEntries(entryIds: List<String>) {
        if (entryIds.isEmpty()) return
        entryDao.restoreIds(entryIds)
    }

    /** 真删。blocks 由外键 CASCADE 带走。 */
    override suspend fun purgeEntry(entryId: String) {
        entryDao.purge(entryId)
    }

    override suspend fun purgeEntries(entryIds: List<String>) {
        if (entryIds.isEmpty()) return
        entryDao.purgeIds(entryIds)
    }

    override suspend fun purgeExpiredDeletions(olderThan: Long) {
        entryDao.purgeSoftDeletedBefore(olderThan)
    }

    override suspend fun rememberEmoji(emoji: String) {
        recentEmojiDao.upsert(RecentEmojiEntity(emoji = emoji, usedAt = System.currentTimeMillis()))
        recentEmojiDao.trimTo(MAX_RECENT_EMOJI)
    }

    override suspend fun addImage(image: JournalImage) {
        imageDao.upsert(image.toEntity())
    }

    override suspend fun findOrphanImages(): List<JournalImage> =
        imageDao.orphans().map { it.toDomain() }

    override suspend fun deleteImage(imageId: String) {
        val entity = imageDao.findById(imageId) ?: return
        imageDao.deleteById(imageId)
        imageStore.delete(entity.toDomain())
    }

    private companion object {
        const val MAX_RECENT_EMOJI = 24
    }
}
