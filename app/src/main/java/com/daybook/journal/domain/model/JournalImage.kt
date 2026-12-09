package com.daybook.journal.domain.model

/** 图片元数据。文件本体在 App 私有目录，这里只记文件名与尺寸。 */
data class JournalImage(
    val id: String,
    /** 压缩图文件名（私有 images 目录下的相对名）。 */
    val fileName: String,
    /** 256px 缩略图文件名。 */
    val thumbName: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val createdAt: Long,
)
