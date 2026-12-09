package com.daybook.journal.domain.model

/**
 * 正文块。正文 = 有序的块列表，这是「图文混排」的载体。
 *
 * 只保留「段落」与「图片」两种 —— 分隔线在 0.2.0 里整体移除了。
 */
sealed interface EntryBlock {
    val id: String

    data class Text(override val id: String, val text: String) : EntryBlock

    /** 图片块只存 [imageId]，二进制在私有目录，元数据在 images 表。 */
    data class Image(override val id: String, val imageId: String) : EntryBlock
}

/**
 * 块的持久化类型标识。
 *
 * [fromWire] 故意返回可空：认不出的类型一律返回 null，由上层的映射函数丢弃该块。
 * 这包括 0.2.0 起废弃的 `divider` —— 老数据里还留着这种块，读出来直接跳过。
 * 宁可少显示一个块，也不要因为一条旧记录让整篇日记打不开。
 */
enum class BlockType(val wire: String) {
    TEXT("text"),
    IMAGE("image"),
    ;

    companion object {
        fun fromWire(wire: String): BlockType? = entries.firstOrNull { it.wire == wire }
    }
}
