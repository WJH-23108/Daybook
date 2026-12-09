package com.daybook.journal.core.ui

import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.Mood
import com.daybook.journal.domain.model.TimelineCard

/**
 * 预览用假数据。
 *
 * 放在 main 源集（而不是 androidTest）是因为 Compose `@Preview` 编译在 debug 变体里，
 * 需要能访问到这些值；它们体积极小，且被 R8 在 release 里判为无用代码剔除。
 */
val previewCards: List<TimelineCard> = listOf(
    TimelineCard(
        entry = JournalEntry(
            id = "preview-1",
            createdAt = DayKeys.startOfDayMillis(20261014) + 21 * 3_600_000L + 3 * 60_000L,
            updatedAt = DayKeys.startOfDayMillis(20261014) + 21 * 3_600_000L + 20 * 60_000L,
            dayKey = 20261014,
            plainText = "今天读完了《人类简史》。印象最深的是「虚构的故事」那一章——" +
                "人类之所以能大规模协作，靠的不是真实，而是共同相信的想象。",
            mood = Mood.GOOD,
            moodEmoji = null,
            pinned = false,
        ),
        thumbNames = emptyList(),
    ),
    TimelineCard(
        entry = JournalEntry(
            id = "preview-2",
            createdAt = DayKeys.startOfDayMillis(20261013) + 8 * 3_600_000L + 12 * 60_000L,
            updatedAt = DayKeys.startOfDayMillis(20261013) + 8 * 3_600_000L + 30 * 60_000L,
            dayKey = 20261013,
            plainText = "清晨去河边跑了五公里，雾还没散。",
            mood = Mood.GREAT,
            moodEmoji = null,
            pinned = true,
        ),
        thumbNames = emptyList(),
    ),
    TimelineCard(
        entry = JournalEntry(
            id = "preview-3",
            createdAt = DayKeys.startOfDayMillis(20261011) + 23 * 3_600_000L + 40 * 60_000L,
            updatedAt = DayKeys.startOfDayMillis(20261011) + 23 * 3_600_000L + 55 * 60_000L,
            dayKey = 20261011,
            plainText = "有点累，但把拖了三天的方案写完了。",
            mood = null,
            moodEmoji = "🥱",
            pinned = false,
        ),
        thumbNames = emptyList(),
    ),
)

/** 预览用的正文档落，方便在 Studio 里看编辑器排版。 */
val previewBlocks: List<EntryBlock> = listOf(
    EntryBlock.Text(id = "b1", text = "今天读完了《人类简史》。"),
    EntryBlock.Text(id = "b2", text = "印象最深的是「虚构的故事」那一章。"),
)
