package com.daybook.journal.domain.model

/**
 * 一篇日记的元数据（不含正文块）。
 *
 * 时间线、日历、搜索列表都只需要这些字段，不必读 blocks，列表滚动才不会卡。
 */
data class JournalEntry(
    val id: String,
    /** 创建时间，epoch millis（UTC）。时间线按它倒序。 */
    val createdAt: Long,
    /** 最后编辑时间，epoch millis（UTC）。 */
    val updatedAt: Long,
    /** 本地日期 yyyyMMdd，日历打点与「今日是否已写」用。 */
    val dayKey: Int,
    /** 正文纯文本快照，用于列表摘要与搜索。 */
    val plainText: String,
    val mood: Mood?,
    /** 用户自选 Emoji；非空时优先于 [mood] 显示。 */
    val moodEmoji: String?,
    val pinned: Boolean,
) {
    /** 列表摘要：取正文首个非空行，超出 [maxLength] 截断。 */
    fun summary(maxLength: Int = 80): String {
        val line = plainText.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (line.length <= maxLength) line else line.take(maxLength).trimEnd() + "…"
    }

    /** 心情显示优先级：自定义 Emoji > 档位 Emoji > 无。 */
    fun moodGlyph(): String? = moodEmoji ?: mood?.emoji
}
