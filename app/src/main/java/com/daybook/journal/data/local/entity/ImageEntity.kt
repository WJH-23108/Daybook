package com.daybook.journal.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 图片元数据表。二进制文件在私有目录，这张表只记文件名与尺寸。
 *
 * 独立成表（而不是塞进 blocks）的好处：孤儿图片可清理、二期同步可单独传媒体、导出只需遍历一张表。
 */
@Entity(
    tableName = "images",
    indices = [Index("sha256")],
)
data class ImageEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val thumbName: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    /** 内容指纹，导入去重用；一期可为空。 */
    val sha256: String?,
    val createdAt: Long,
)
