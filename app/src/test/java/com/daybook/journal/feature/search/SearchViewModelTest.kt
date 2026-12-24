package com.daybook.journal.feature.search

import com.daybook.journal.data.local.entity.EntryStats
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.model.Mood
import com.daybook.journal.domain.model.TimelineCard
import com.daybook.journal.domain.repository.JournalRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * 搜索框输入契约的回归测试。
 *
 * 背景：曾经把 `OutlinedTextField` 的 value 绑到了去抖后的查询值，于是每敲一个字都会被
 * 「退回」再补回来（吞字、光标回跳，连打时一个字都不显示）。后来即使换成即时值，
 * 只要还绕一趟 `StateFlow`，回显仍会晚一帧，同样吞字。
 *
 * 所以这里锁死一条契约：**`query` 必须与输入同步可见，不经过任何节流**。
 * 去抖只允许作用在查库那一步。谁要是再把它改回去抖流，这个测试会红。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `typed characters appear in query immediately, without waiting for debounce`() {
        val viewModel = SearchViewModel(FakeJournalRepository())

        viewModel.onQueryChange("人")
        assertThat(viewModel.query.value).isEqualTo("人")

        viewModel.onQueryChange("人类")
        assertThat(viewModel.query.value).isEqualTo("人类")

        viewModel.onQueryChange("人类简史")
        assertThat(viewModel.query.value).isEqualTo("人类简史")
    }

    @Test
    fun `clearing the box empties query immediately`() {
        val viewModel = SearchViewModel(FakeJournalRepository())

        viewModel.onQueryChange("读书")
        viewModel.onQueryChange("")

        assertThat(viewModel.query.value).isEmpty()
    }

    @Test
    fun `query keeps the raw text including surrounding spaces`() {
        val viewModel = SearchViewModel(FakeJournalRepository())

        // 输入框里保留用户敲的空格；只有拿去查库的那份才做 trim
        viewModel.onQueryChange("  读书  ")
        assertThat(viewModel.query.value).isEqualTo("  读书  ")
    }

    @Test
    fun `initial query is empty`() {
        val viewModel = SearchViewModel(FakeJournalRepository())
        assertThat(viewModel.query.value).isEmpty()
    }

    /** 只为构造 ViewModel 而存在的最小实现，所有查询都返回空。 */
    private class FakeJournalRepository : JournalRepository {
        override fun observeTimeline(): Flow<List<JournalEntry>> = flowOf(emptyList())
        override fun observeTimelineCards(): Flow<List<TimelineCard>> = flowOf(emptyList())
        override fun observeEntriesOnDay(dayKey: Int): Flow<List<JournalEntry>> = flowOf(emptyList())
        override fun observeDayMarkers(fromDayKey: Int, toDayKey: Int): Flow<Map<Int, Int>> = flowOf(emptyMap())
        override fun observeStats(): Flow<EntryStats> = flowOf(EntryStats(0, 0, 0))
        override fun observeRecentEmoji(limit: Int): Flow<List<String>> = flowOf(emptyList())
        override fun search(query: String): Flow<List<JournalEntry>> = flowOf(emptyList())
        override suspend fun getDetail(entryId: String): EntryDetail? = null
        override suspend fun latestEntry(): JournalEntry? = null
        override suspend fun randomEntry(excludingId: String?): JournalEntry? = null
        override suspend fun hasEntryOnDay(dayKey: Int): Boolean = false
        override suspend fun createEntry(createdAt: Long): String = "fake-id"
        override suspend fun saveEntry(detail: EntryDetail) = Unit
        override suspend fun setMood(entryId: String, mood: Mood?, moodEmoji: String?) = Unit
        override suspend fun setPinned(entryId: String, pinned: Boolean) = Unit
        override suspend fun setPinnedForEntries(entryIds: List<String>, pinned: Boolean) = Unit
        override suspend fun deleteEntry(entryId: String) = Unit
        override suspend fun deleteEntries(entryIds: List<String>) = Unit
        override suspend fun restoreEntry(entryId: String) = Unit
        override suspend fun restoreEntries(entryIds: List<String>) = Unit
        override suspend fun purgeEntry(entryId: String) = Unit
        override suspend fun purgeEntries(entryIds: List<String>) = Unit
        override suspend fun purgeExpiredDeletions(olderThan: Long) = Unit
        override suspend fun rememberEmoji(emoji: String) = Unit
        override suspend fun addImage(image: JournalImage) = Unit
        override suspend fun findOrphanImages(): List<JournalImage> = emptyList()
        override suspend fun deleteImage(imageId: String) = Unit
    }
}
