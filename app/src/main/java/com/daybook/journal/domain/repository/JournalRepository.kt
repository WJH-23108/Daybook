package com.daybook.journal.domain.repository

import com.daybook.journal.data.local.entity.EntryStats
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.model.Mood
import com.daybook.journal.domain.model.TimelineCard
import kotlinx.coroutines.flow.Flow

/**
 * 日记仓库。UI 只依赖这个接口，具体实现（Room）可替换——
 * 二期接云同步时换一个实现即可，页面代码不动。
 */
interface JournalRepository {

    // ---------- 读取 ----------

    /** 时间线：置顶优先，其次按创建时间倒序。 */
    fun observeTimeline(): Flow<List<JournalEntry>>

    /** 时间线卡片（含缩略图），列表页用这个。 */
    fun observeTimelineCards(): Flow<List<TimelineCard>>

    /** 某一天的日记（日历点到某天时用）。 */
    fun observeEntriesOnDay(dayKey: Int): Flow<List<JournalEntry>>

    /** 一段日期范围内「每天有几篇」，用于日历打点。key = dayKey。 */
    fun observeDayMarkers(fromDayKey: Int, toDayKey: Int): Flow<Map<Int, Int>>

    /** 设置页统计：日记数、总字数、活跃天数。 */
    fun observeStats(): Flow<EntryStats>

    /** 最近使用的 Emoji，最新在前。 */
    fun observeRecentEmoji(limit: Int = 24): Flow<List<String>>

    fun search(query: String): Flow<List<JournalEntry>>

    suspend fun getDetail(entryId: String): EntryDetail?

    /** 最新一篇（桌面组件用）。 */
    suspend fun latestEntry(): JournalEntry?

    /** 随机一篇（随机回顾 / 桌面组件用）。 */
    suspend fun randomEntry(excludingId: String? = null): JournalEntry?

    /** 今天是否已经写过（磁贴状态用）。 */
    suspend fun hasEntryOnDay(dayKey: Int): Boolean

    // ---------- 写入 ----------

    /** 新建一篇空日记，返回新 id。 */
    suspend fun createEntry(createdAt: Long = System.currentTimeMillis()): String

    /** 整体保存一篇日记（编辑器自动保存调用）。 */
    suspend fun saveEntry(detail: EntryDetail)

    suspend fun setMood(entryId: String, mood: Mood?, moodEmoji: String? = null)

    suspend fun setPinned(entryId: String, pinned: Boolean)

    /**
     * 批量置顶 / 取消置顶。
     *
     * 与 [setPinned] 语义一致，但走一条 SQL —— 多选几十篇时不必几十个事务。
     * 空列表直接返回，不产生查询。
     */
    suspend fun setPinnedForEntries(entryIds: List<String>, pinned: Boolean)

    /**
     * 删除。这是**软删除** —— 日记从所有查询里消失，但数据还在，
     * 撤销窗口内可以 [restoreEntry] 原样复原。
     */
    suspend fun deleteEntry(entryId: String)

    /** 批量软删除。空列表直接返回。 */
    suspend fun deleteEntries(entryIds: List<String>)

    /** 撤销软删除。 */
    suspend fun restoreEntry(entryId: String)

    /** 批量撤销软删除。空列表直接返回。 */
    suspend fun restoreEntries(entryIds: List<String>)

    /** 真删（撤销窗口过后调用）。 */
    suspend fun purgeEntry(entryId: String)

    /** 批量真删。空列表直接返回。 */
    suspend fun purgeEntries(entryIds: List<String>)

    /** 清理掉撤销窗口早已过期的软删除记录。 */
    suspend fun purgeExpiredDeletions(olderThan: Long)

    /** 记一次 Emoji 使用，用于「最近使用」列表。 */
    suspend fun rememberEmoji(emoji: String)

    suspend fun addImage(image: JournalImage)

    /** 找出没有任何块引用的图片（用于清理孤儿文件）。 */
    suspend fun findOrphanImages(): List<JournalImage>

    suspend fun deleteImage(imageId: String)
}
