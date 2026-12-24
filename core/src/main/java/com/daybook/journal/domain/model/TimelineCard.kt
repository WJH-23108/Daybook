package com.daybook.journal.domain.model

/**
 * 时间线卡片所需的全部数据，一次查询拼好。
 *
 * 卡片要显示缩略图，如果放在 UI 层各自回表，滚动时会产生 N+1 查询。
 */
data class TimelineCard(
    val entry: JournalEntry,
    /** 前几张图片的缩略图文件名（已截断到 [MAX_CARD_THUMBS]）。 */
    val thumbNames: List<String>,
    val totalImageCount: Int = thumbNames.size,
) {
    val extraImageCount: Int get() = (totalImageCount - thumbNames.size).coerceAtLeast(0)
    val hasImages: Boolean get() = thumbNames.isNotEmpty()
}

/** 卡片上最多显示几张缩略图，多余的合并成「+N」。 */
const val MAX_CARD_THUMBS = 3
