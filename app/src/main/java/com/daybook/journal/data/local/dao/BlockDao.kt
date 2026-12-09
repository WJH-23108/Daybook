package com.daybook.journal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.daybook.journal.data.local.entity.BlockEntity
import com.daybook.journal.data.local.entity.EntryThumb
import kotlinx.coroutines.flow.Flow

@Dao
interface BlockDao {

    @Query("SELECT * FROM blocks WHERE entryId = :entryId ORDER BY orderIndex ASC")
    suspend fun forEntry(entryId: String): List<BlockEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(blocks: List<BlockEntity>)

    @Query("DELETE FROM blocks WHERE entryId = :entryId")
    suspend fun deleteForEntry(entryId: String)

    /** 仍被引用的图片 id，用于判断哪些图片是孤儿。 */
    @Query("SELECT DISTINCT imageId FROM blocks WHERE imageId IS NOT NULL")
    suspend fun referencedImageIds(): List<String>

    /** 时间线卡片用的缩略图：按日记分组后在上层截断。 */
    @Query(
        """
        SELECT b.entryId AS entryId, i.thumbName AS thumbName
        FROM blocks b
        INNER JOIN images i ON b.imageId = i.id
        WHERE b.type = 'image'
        ORDER BY b.entryId ASC, b.orderIndex ASC
        """,
    )
    fun observeThumbsByEntry(): Flow<List<EntryThumb>>
}
