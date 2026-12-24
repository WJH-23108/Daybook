package com.daybook.journal.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.data.local.DaybookDatabase
import com.daybook.journal.data.media.ImageStore
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.model.Mood
import com.daybook.journal.domain.model.TimelineCard
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 仓库层的行为测试：真的起一个内存 Room，跑真的 SQL。
 *
 * 这些用例覆盖的正是最容易出错的地方 —— 外键级联、块顺序、孤儿图片判定、搜索与渲染顺序。
 *
 * 用普通的 [android.app.Application]：真的 [com.daybook.journal.DaybookApplication] 一启动
 * 就会在后台订阅数据库来刷新桌面组件；测试里关掉内存数据库之后它还在跑，隔一会儿就会把
 * 「数据库已关闭」的异常抛到下一个用例的 runTest 里（经典的 UncaughtExceptionsBeforeTest 抖动）。
 * 这里测的是仓库和 SQL，不需要那个后台订阅。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoomJournalRepositoryTest {

    private lateinit var db: DaybookDatabase
    private lateinit var repository: RoomJournalRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, DaybookDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomJournalRepository(db, ImageStore(context))
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---------- 辅助 ----------

    private fun dayMillis(dayKey: Int, hour: Int = 9): Long =
        DayKeys.startOfDayMillis(dayKey) + hour * 3_600_000L

    private suspend fun createAndSave(
        dayKey: Int,
        text: String,
        mood: Mood? = null,
        blocks: List<EntryBlock>? = null,
    ): String {
        val createdAt = dayMillis(dayKey)
        val id = repository.createEntry(createdAt)
        repository.saveEntry(
            EntryDetail(
                entry = JournalEntry(
                    id = id,
                    createdAt = createdAt,
                    updatedAt = createdAt,
                    dayKey = dayKey,
                    plainText = text,
                    mood = mood,
                    moodEmoji = null,
                    pinned = false,
                ),
                blocks = blocks ?: listOf(EntryBlock.Text(id = "block-$dayKey", text = text)),
            ),
        )
        return id
    }

    private fun entryOf(
        id: String,
        createdAt: Long,
        dayKey: Int,
        text: String = "",
        mood: Mood? = null,
        pinned: Boolean = false,
    ) = JournalEntry(
        id = id,
        createdAt = createdAt,
        updatedAt = createdAt,
        dayKey = dayKey,
        plainText = text,
        mood = mood,
        moodEmoji = null,
        pinned = pinned,
    )

    // ---------- 用例 ----------

    @Test
    fun `new entry starts empty and is visible on the timeline`() = runTest {
        val id = repository.createEntry(dayMillis(20261014))

        val timeline = repository.observeTimeline().first()
        assertThat(timeline.map { it.id }).containsExactly(id)
        assertThat(timeline.first().plainText).isEmpty()
    }

    @Test
    fun `timeline is ordered by createdAt descending and pinned first`() = runTest {
        val older = createAndSave(20261010, "十天前")
        val newer = createAndSave(20261013, "昨天")
        val pinnedOld = createAndSave(20261001, "很久以前但置顶")
        repository.setPinned(pinnedOld, true)

        val timeline = repository.observeTimeline().first()
        assertThat(timeline.map { it.id }).containsExactly(pinnedOld, newer, older).inOrder()
    }

    @Test
    fun `saving keeps block order and reads back the full detail`() = runTest {
        val createdAt = dayMillis(20261014)
        val id = repository.createEntry(createdAt)
        val blocks = listOf(
            EntryBlock.Text(id = "b1", text = "第一段"),
            EntryBlock.Image(id = "b2", imageId = "img-1"),
            EntryBlock.Text(id = "b3", text = "第二段"),
        )
        repository.addImage(
            JournalImage(
                id = "img-1",
                fileName = "img-1.jpg",
                thumbName = "img-1_thumb.jpg",
                width = 2048,
                height = 1536,
                sizeBytes = 1234,
                createdAt = createdAt,
            ),
        )
        repository.saveEntry(
            EntryDetail(
                entry = entryOf(id, createdAt, 20261014, "第一段\n\n第二段", Mood.GREAT),
                blocks = blocks,
            ),
        )

        val detail = repository.getDetail(id)
        assertThat(detail).isNotNull()
        assertThat(detail!!.blocks.map { it.id }).containsExactly("b1", "b2", "b3").inOrder()
        assertThat(detail.images).containsKey("img-1")
        assertThat(detail.entry.mood).isEqualTo(Mood.GREAT)
    }

    @Test
    fun `legacy divider blocks in the database are skipped on read`() = runTest {
        val createdAt = dayMillis(20261014)
        val id = repository.createEntry(createdAt)
        repository.saveEntry(
            EntryDetail(
                entry = entryOf(id, createdAt, 20261014, "上半段\n\n下半段"),
                blocks = listOf(
                    EntryBlock.Text(id = "b1", text = "上半段"),
                    EntryBlock.Text(id = "b2", text = "下半段"),
                ),
            ),
        )

        // 模拟 0.2.0 之前的数据库：手工塞一条 type=divider 的块
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO blocks (id, entryId, orderIndex, type, text, imageId) " +
                "VALUES ('legacy', '$id', 1, 'divider', NULL, NULL)",
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE blocks SET orderIndex = 2 WHERE id = 'b2'",
        )

        val detail = repository.getDetail(id)
        assertThat(detail!!.blocks.map { it.id }).containsExactly("b1", "b2").inOrder()
    }

    @Test
    fun `deleting an entry hides it from the timeline but keeps the row`() = runTest {
        val id = createAndSave(20261014, "待删除")
        repository.deleteEntry(id)

        assertThat(repository.observeTimeline().first()).isEmpty()
        // 软删除：日记行和它的块都还在，撤销窗口内能原样复原
        assertThat(db.blockDao().forEntry(id)).isNotEmpty()
        assertThat(repository.getDetail(id)).isNotNull()
    }

    @Test
    fun `a soft deleted entry can be restored`() = runTest {
        val id = createAndSave(20261014, "删了又后悔")
        repository.deleteEntry(id)
        assertThat(repository.observeTimeline().first()).isEmpty()

        repository.restoreEntry(id)

        assertThat(repository.observeTimeline().first().map { it.id }).containsExactly(id)
        assertThat(repository.getDetail(id)!!.blocks).isNotEmpty()
    }

    @Test
    fun `purging removes the entry and cascades to its blocks for good`() = runTest {
        val id = createAndSave(20261014, "真要删掉")
        repository.deleteEntry(id)
        repository.purgeEntry(id)

        assertThat(db.blockDao().forEntry(id)).isEmpty()
        assertThat(repository.getDetail(id)).isNull()
        assertThat(repository.observeTimeline().first()).isEmpty()
    }

    @Test
    fun `stats count entries, characters and active days`() = runTest {
        createAndSave(20261014, "一二三")
        createAndSave(20261014, "四五六")
        createAndSave(20261012, "七八")

        val stats = repository.observeStats().first()

        assertThat(stats.entryCount).isEqualTo(3)
        assertThat(stats.totalChars).isEqualTo(8)
        assertThat(stats.activeDays).isEqualTo(2)
    }

    @Test
    fun `soft deleted entries stay out of the stats`() = runTest {
        createAndSave(20261014, "留下来的")
        val removed = createAndSave(20261013, "被删掉的")

        repository.deleteEntry(removed)

        val stats = repository.observeStats().first()
        assertThat(stats.entryCount).isEqualTo(1)
        assertThat(stats.totalChars).isEqualTo(4)
        assertThat(stats.activeDays).isEqualTo(1)
    }

    @Test
    fun `day markers count entries per day`() = runTest {
        createAndSave(20261014, "早上", blocks = listOf(EntryBlock.Text("m1", "早上")))
        createAndSave(20261014, "晚上", blocks = listOf(EntryBlock.Text("m2", "晚上")))
        createAndSave(20261012, "前天")

        val markers = repository.observeDayMarkers(20261001, 20261031).first()
        assertThat(markers[20261014]).isEqualTo(2)
        assertThat(markers[20261012]).isEqualTo(1)
        assertThat(markers).doesNotContainKey(20261013)
    }

    @Test
    fun `has entry on day answers the tile question`() = runTest {
        val today = DayKeys.of(System.currentTimeMillis())
        assertThat(repository.hasEntryOnDay(today)).isFalse()

        createAndSave(today, "今天写了")
        assertThat(repository.hasEntryOnDay(today)).isTrue()
    }

    @Test
    fun `search matches the plain text snapshot`() = runTest {
        createAndSave(20261014, "今天读完了《人类简史》")
        createAndSave(20261013, "去河边跑步")

        val hits = repository.search("人类简史").first()
        assertThat(hits).hasSize(1)
        assertThat(hits.first().plainText).contains("人类简史")

        assertThat(repository.search("不存在的词").first()).isEmpty()
    }

    @Test
    fun `random entry picks among non deleted entries`() = runTest {
        assertThat(repository.randomEntry()).isNull()

        val id = createAndSave(20261014, "只有一篇")
        assertThat(repository.randomEntry()?.id).isEqualTo(id)
    }


    @Test
    fun `recent emoji keeps the newest first`() = runTest {
        repository.rememberEmoji("😄")
        repository.rememberEmoji("📖")
        repository.rememberEmoji("☕")

        val recent = repository.observeRecentEmoji().first()
        assertThat(recent.first()).isEqualTo("☕")
        assertThat(recent).containsExactly("☕", "📖", "😄").inOrder()
    }

    @Test
    fun `orphan images are reported once the referencing block is gone`() = runTest {
        val createdAt = dayMillis(20261014)
        val id = repository.createEntry(createdAt)
        repository.addImage(
            JournalImage(
                id = "img-orphan",
                fileName = "o.jpg",
                thumbName = "o_thumb.jpg",
                width = 100,
                height = 100,
                sizeBytes = 10,
                createdAt = createdAt,
            ),
        )
        // 先让图片被引用
        repository.saveEntry(
            EntryDetail(
                entry = entryOf(id, createdAt, 20261014),
                blocks = listOf(EntryBlock.Image(id = "b1", imageId = "img-orphan")),
            ),
        )
        assertThat(repository.findOrphanImages()).isEmpty()

        // 去掉图片块之后它就成孤儿了
        repository.saveEntry(
            EntryDetail(
                entry = entryOf(id, createdAt, 20261014, "只剩文字"),
                blocks = listOf(EntryBlock.Text(id = "b2", text = "只剩文字")),
            ),
        )
        assertThat(repository.findOrphanImages().map { it.id }).containsExactly("img-orphan")
    }

    @Test
    fun `timeline cards carry thumbnails`() = runTest {
        val createdAt = dayMillis(20261014)
        val id = repository.createEntry(createdAt)
        repository.addImage(
            JournalImage(
                id = "img-1",
                fileName = "a.jpg",
                thumbName = "a_thumb.jpg",
                width = 100,
                height = 100,
                sizeBytes = 10,
                createdAt = createdAt,
            ),
        )
        repository.saveEntry(
            EntryDetail(
                entry = entryOf(id, createdAt, 20261014, "带图的一篇", Mood.GOOD),
                blocks = listOf(
                    EntryBlock.Text(id = "b1", text = "带图的一篇"),
                    EntryBlock.Image(id = "b2", imageId = "img-1"),
                ),
            ),
        )

        val card: TimelineCard = repository.observeTimelineCards().first().single()
        assertThat(card.thumbNames).containsExactly("a_thumb.jpg")
        assertThat(card.hasImages).isTrue()
    }

    @Test
    fun `timeline card without images carries no thumbnails`() = runTest {
        createAndSave(20261014, "纯文字一篇")

        val card = repository.observeTimelineCards().first().single()
        assertThat(card.thumbNames).isEmpty()
        assertThat(card.hasImages).isFalse()
    }

    @Test
    fun `timeline preserves the total image count beyond the thumbnail limit`() = runTest {
        val dayKey = 20261014
        val time = dayMillis(dayKey)
        val images = (1..5).map { index ->
            JournalImage("img-$index", "$index.jpg", "${index}_thumb.jpg", 100, 100, 200, time)
        }
        images.forEach { repository.addImage(it) }
        createAndSave(dayKey, "", blocks = images.map { EntryBlock.Image(it.id, it.id) })

        val card = repository.observeTimelineCards().first().single()
        assertThat(card.thumbNames).containsExactly("1_thumb.jpg", "2_thumb.jpg", "3_thumb.jpg").inOrder()
        assertThat(card.totalImageCount).isEqualTo(5)
        assertThat(card.extraImageCount).isEqualTo(2)
        assertThat(TimelineCard(card.entry, card.thumbNames).extraImageCount).isEqualTo(0)
        assertThat(card.copy(totalImageCount = 1).extraImageCount).isEqualTo(0)
    }

    @Test
    fun `random entry can exclude the current review`() = runTest {
        val current = createAndSave(20261014, "正在看")
        assertThat(repository.randomEntry(excludingId = current)).isNull()

        val other = createAndSave(20261015, "另一篇")
        assertThat(repository.randomEntry(excludingId = current)?.id).isEqualTo(other)
    }

    // ---------- 批量操作 ----------

    @Test
    fun `batch pinning applies to every id and leaves the others alone`() = runTest {
        val a = createAndSave(20261014, "甲")
        val b = createAndSave(20261014, "乙")
        val untouched = createAndSave(20261014, "丙")

        repository.setPinnedForEntries(listOf(a, b), pinned = true)

        val pinned = repository.observeTimeline().first().filter { it.pinned }.map { it.id }
        assertThat(pinned).containsExactly(a, b)
        assertThat(repository.getDetail(untouched)!!.entry.pinned).isFalse()
    }

    @Test
    fun `batch unpinning clears pinnedAt so the sort falls back to createdAt`() = runTest {
        val a = createAndSave(20261014, "甲")
        val b = createAndSave(20261013, "乙")
        repository.setPinnedForEntries(listOf(a, b), pinned = true)
        // 两条都是置顶，pinnedAt 相同（同一批写入），只断言两篇都在置顶区
        assertThat(repository.observeTimeline().first().take(2).map { it.id })
            .containsExactly(a, b)

        repository.setPinnedForEntries(listOf(a, b), pinned = false)

        val cards = repository.observeTimeline().first()
        assertThat(cards.none { it.pinned }).isTrue()
        // 都未置顶了，回到按创建时间倒序：a（14 号）在 b（13 号）前面
        assertThat(cards.map { it.id }).containsExactly(a, b).inOrder()
    }

    @Test
    fun `batch pinning with an empty list is a no-op`() = runTest {
        val a = createAndSave(20261014, "甲")

        repository.setPinnedForEntries(emptyList(), pinned = true)

        assertThat(repository.getDetail(a)!!.entry.pinned).isFalse()
    }

    @Test
    fun `batch soft delete hides every id and batch restore brings them back`() = runTest {
        val a = createAndSave(20261014, "甲")
        val b = createAndSave(20261013, "乙")
        val kept = createAndSave(20261012, "丙")

        repository.deleteEntries(listOf(a, b))
        assertThat(repository.observeTimeline().first().map { it.id }).containsExactly(kept)
        // 软删除：行和块都还在
        assertThat(db.blockDao().forEntry(a)).isNotEmpty()

        repository.restoreEntries(listOf(a, b))

        assertThat(repository.observeTimeline().first().map { it.id })
            .containsExactly(a, b, kept)
        assertThat(repository.getDetail(b)!!.blocks).isNotEmpty()
    }

    @Test
    fun `batch delete and restore with empty lists are no-ops`() = runTest {
        val a = createAndSave(20261014, "甲")

        repository.deleteEntries(emptyList())
        repository.restoreEntries(emptyList())

        assertThat(repository.observeTimeline().first().map { it.id }).containsExactly(a)
    }

    @Test
    fun `batch purge cascades to blocks`() = runTest {
        val a = createAndSave(20261014, "甲")
        val b = createAndSave(20261013, "乙")
        repository.deleteEntries(listOf(a, b))

        repository.purgeEntries(listOf(a, b))

        assertThat(repository.observeTimeline().first()).isEmpty()
        assertThat(db.blockDao().forEntry(a)).isEmpty()
        assertThat(db.blockDao().forEntry(b)).isEmpty()
        assertThat(repository.getDetail(a)).isNull()
    }

    @Test
    fun `purging expired deletions removes only the ones past the cutoff`() = runTest {
        val fresh = createAndSave(20261014, "刚删的")
        val stale = createAndSave(20261013, "早就删了的")
        repository.deleteEntries(listOf(fresh, stale))
        // 让 stale 的软删除时间落到很久以前
        db.openHelper.writableDatabase.execSQL(
            "UPDATE entries SET deletedAt = 1 WHERE id = ?",
            arrayOf<Any>(stale),
        )

        repository.purgeExpiredDeletions(olderThan = System.currentTimeMillis() - 1_000)

        assertThat(repository.getDetail(stale)).isNull()
        assertThat(repository.getDetail(fresh)).isNotNull()
    }

    @Test
    fun `random entry never returns a soft deleted one and always returns something`() = runTest {
        val ids = (1..12).map { createAndSave(20261000 + it, "第 $it 篇") }
        val removed = ids.first()
        repository.deleteEntry(removed)

        // 抽几次：不该出现已删的那篇，也不该出现空（offset 越界要能回绕）。
        // 次数刻意不多 —— Robolectric 的 Legacy SQLite shadow 连接池很浅，
        // 连开几十个连接会把它搞坏，反而让后面的测试连锁失败。
        val picked = (1..8).map { repository.randomEntry() }
        assertThat(picked).doesNotContain(null)
        val pickedIds = picked.map { it!!.id }
        assertThat(pickedIds).doesNotContain(removed)
        assertThat(pickedIds.toSet().minus(ids.toSet())).isEmpty()
    }
}
