package com.daybook.journal.domain.model

/**
 * 一篇日记的完整内容（编辑器与导出用）。
 *
 * [images] 用 id 索引，图片块渲染时不必再查库。
 */
data class EntryDetail(
    val entry: JournalEntry,
    val blocks: List<EntryBlock>,
    val images: Map<String, JournalImage> = emptyMap(),
)
