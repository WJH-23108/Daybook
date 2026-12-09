package com.daybook.journal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.daybook.journal.data.local.entity.ImageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ImageDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(image: ImageEntity)

    @Query("SELECT * FROM images WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ImageEntity?

    @Query("SELECT * FROM images WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<ImageEntity>

    @Query("SELECT * FROM images")
    suspend fun all(): List<ImageEntity>

    /** 没有任何块引用的图片。 */
    @Query("SELECT * FROM images WHERE id NOT IN (SELECT imageId FROM blocks WHERE imageId IS NOT NULL)")
    suspend fun orphans(): List<ImageEntity>

    @Query("DELETE FROM images WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 图片占用的总字节数（设置页「存储占用」）。 */
    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM images")
    fun observeTotalBytes(): Flow<Long>
}
