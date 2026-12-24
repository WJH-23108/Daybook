package com.daybook.journal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.daybook.journal.data.local.entity.DayCount
import com.daybook.journal.data.local.entity.EntryEntity
import com.daybook.journal.data.local.entity.EntryStats
import kotlinx.coroutines.flow.Flow

@Dao
interface EntryDao {

    @Query(
        "SELECT * FROM entries WHERE deletedAt IS NULL " +
            "ORDER BY pinnedAt IS NULL, pinnedAt DESC, createdAt DESC",
    )
    fun observeTimeline(): Flow<List<EntryEntity>>

    @Query("SELECT * FROM entries WHERE deletedAt IS NULL AND dayKey = :dayKey ORDER BY createdAt DESC")
    fun observeOnDay(dayKey: Int): Flow<List<EntryEntity>>

    @Query(
        """
        SELECT dayKey AS dayKey, COUNT(*) AS count FROM entries
        WHERE deletedAt IS NULL AND dayKey BETWEEN :fromDayKey AND :toDayKey
        GROUP BY dayKey
        """,
    )
    fun observeDayMarkers(fromDayKey: Int, toDayKey: Int): Flow<List<DayCount>>

    /** 设置页的统计。一次查询出三个数字，不分别跑三趟。 */
    @Query(
        """
        SELECT COUNT(*) AS entryCount,
               COALESCE(SUM(LENGTH(plainText)), 0) AS totalChars,
               COUNT(DISTINCT dayKey) AS activeDays
        FROM entries WHERE deletedAt IS NULL
        """,
    )
    fun observeStats(): Flow<EntryStats>

    @Query(
        """
        SELECT * FROM entries
        WHERE deletedAt IS NULL AND plainText LIKE '%' || :query || '%'
        ORDER BY createdAt DESC
        """,
    )
    fun search(query: String): Flow<List<EntryEntity>>

    @Query("SELECT * FROM entries WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): EntryEntity?

    @Query("SELECT * FROM entries WHERE deletedAt IS NULL ORDER BY createdAt DESC LIMIT 1")
    suspend fun latest(): EntryEntity?

    /**
     * 随机一篇。
     *
     * 不用 `ORDER BY RANDOM() LIMIT 1` —— 那要给**每一行**生成随机数再全表排序，
     * 日记攒到几千篇时「随机回顾」会明显卡一下。
     *
     * 改成「先数总数，再随机取一个下标」，只读两行。分布同样是均匀的，
     * 而且下标越界时会回绕到 0，不会返回空。
     */
    @Query(
        """
        SELECT * FROM entries WHERE deletedAt IS NULL AND (:excludingId IS NULL OR id != :excludingId)
        ORDER BY createdAt DESC
        LIMIT 1 OFFSET (
            SELECT CASE
                WHEN COUNT(*) = 0 THEN 0
                ELSE abs(random()) % COUNT(*)
            END
            FROM entries WHERE deletedAt IS NULL AND (:excludingId IS NULL OR id != :excludingId)
        )
        """,
    )
    suspend fun random(excludingId: String?): EntryEntity?

    @Query("SELECT COUNT(*) FROM entries WHERE deletedAt IS NULL AND dayKey = :dayKey")
    suspend fun countOnDay(dayKey: Int): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: EntryEntity)

    /** 软删除：只是从所有查询里消失，行还在，撤销窗口内可以原样恢复。 */
    @Query("UPDATE entries SET deletedAt = :deletedAt WHERE id = :id")
    suspend fun softDelete(id: String, deletedAt: Long)

    /** 撤销：把软删除标记抹掉。 */
    @Query("UPDATE entries SET deletedAt = NULL WHERE id = :id")
    suspend fun restore(id: String)

    /** 真删（撤销窗口过后）。blocks 由外键 CASCADE 带走。 */
    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun purge(id: String)

    /** 批量真删。空列表会让 `IN ()` 变成语法错误，调用方需保证非空。 */
    @Query("DELETE FROM entries WHERE id IN (:ids)")
    suspend fun purgeIds(ids: List<String>)

    /** 清理超期的软删除记录，避免撤销窗口过后还留着数据。 */
    @Query("SELECT id FROM entries WHERE deletedAt IS NOT NULL AND deletedAt < :before")
    suspend fun softDeletedBefore(before: Long): List<String>

    @Query("UPDATE entries SET plainText = :plainText, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updatePlainText(id: String, plainText: String, updatedAt: Long)

    @Query("UPDATE entries SET mood = :mood, moodEmoji = :moodEmoji, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateMood(id: String, mood: Int?, moodEmoji: String?, updatedAt: Long)

    @Query(
        "UPDATE entries SET pinned = :pinned, pinnedAt = :pinnedAt, updatedAt = :updatedAt " +
            "WHERE id = :id",
    )
    suspend fun updatePinned(id: String, pinned: Boolean, pinnedAt: Long?, updatedAt: Long)

    // ---------- 批量 ----------

    /**
     * 批量置顶 / 取消置顶。
     *
     * 多选一次勾几十篇是常态，逐条 UPDATE 等于几十个独立事务 ——
     * 每个事务都要走一遍提交和 Flow 失效通知。合成一条语句后只有一次提交。
     * 语义与 [updatePinned] 完全一致，差别只在作用范围。
     */
    @Query(
        "UPDATE entries SET pinned = :pinned, pinnedAt = :pinnedAt, updatedAt = :updatedAt " +
            "WHERE id IN (:ids)",
    )
    suspend fun updatePinnedForIds(ids: List<String>, pinned: Boolean, pinnedAt: Long?, updatedAt: Long)

    /**
     * 批量软删除。
     *
     * 注意：空列表会让 `IN ()` 变成语法错误，调用方必须保证非空。
     */
    @Query("UPDATE entries SET deletedAt = :deletedAt WHERE id IN (:ids)")
    suspend fun softDeleteIds(ids: List<String>, deletedAt: Long)

    /** 批量撤销软删除。同样要求 ids 非空。 */
    @Query("UPDATE entries SET deletedAt = NULL WHERE id IN (:ids)")
    suspend fun restoreIds(ids: List<String>)

    /**
     * 清理超期的软删除记录。
     *
     * 原本是「先查 id 列表，再逐条 DELETE」，积压一多就是两趟 + N 次提交；
     * 现在一条语句直接删，blocks 由外键 CASCADE 带走。
     */
    @Query("DELETE FROM entries WHERE deletedAt IS NOT NULL AND deletedAt < :before")
    suspend fun purgeSoftDeletedBefore(before: Long)
}
