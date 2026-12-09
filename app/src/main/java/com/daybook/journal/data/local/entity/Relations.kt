package com.daybook.journal.data.local.entity

/** 日历打点的投影：某天有几篇。 */
data class DayCount(
    val dayKey: Int,
    val count: Int,
)

/** 缩略图投影：某篇日记的一张缩略图文件名。 */
data class EntryThumb(
    val entryId: String,
    val thumbName: String,
)

/**
 * 设置页统计卡的投影。
 *
 * SQLite 的 `LENGTH()` 对 TEXT 返回**字符数**而不是字节数 —— 中文一个字算一个，正合直觉。
 */
data class EntryStats(
    val entryCount: Int,
    val totalChars: Int,
    val activeDays: Int,
)
