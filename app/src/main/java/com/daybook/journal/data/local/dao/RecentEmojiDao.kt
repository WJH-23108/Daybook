package com.daybook.journal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.daybook.journal.data.local.entity.RecentEmojiEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentEmojiDao {

    @Query("SELECT emoji FROM recent_emoji ORDER BY usedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecentEmojiEntity)

    /** 只保留最近 [keep] 个，防止这张表无限增长。 */
    @Query(
        """
        DELETE FROM recent_emoji
        WHERE emoji NOT IN (SELECT emoji FROM recent_emoji ORDER BY usedAt DESC LIMIT :keep)
        """,
    )
    suspend fun trimTo(keep: Int)
}
