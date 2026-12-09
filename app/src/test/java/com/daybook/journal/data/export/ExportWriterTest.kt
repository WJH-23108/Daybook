package com.daybook.journal.data.export

import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.model.Mood
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 导出格式的回归测试。
 *
 * 导出件是用户会带出 App 的东西，格式一旦漂移（少个字段、图片路径写错）用户很难自查，
 * 所以这里把格式钉死。
 */
class ExportWriterTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private val createdAt: Long = LocalDateTime.of(2026, 10, 14, 21, 3, 0)
        .atZone(zone).toInstant().toEpochMilli()

    private val image = JournalImage(
        id = "img-1",
        fileName = "8f3c.jpg",
        thumbName = "8f3c_thumb.jpg",
        width = 2048,
        height = 1536,
        sizeBytes = 240_000,
        createdAt = createdAt,
    )

    private fun detail(
        id: String = "e1",
        dayKey: Int = 20261014,
        blocks: List<EntryBlock>,
        mood: Mood? = Mood.GOOD,
        images: Map<String, JournalImage> = emptyMap(),
    ) = EntryDetail(
        entry = JournalEntry(
            id = id,
            createdAt = createdAt,
            updatedAt = createdAt + 60_000,
            dayKey = dayKey,
            plainText = blocks.filterIsInstance<EntryBlock.Text>().joinToString("\n\n") { it.text },
            mood = mood,
            moodEmoji = null,
            pinned = false,
        ),
        blocks = blocks,
        images = images,
    )

    // ---------- Markdown ----------

    @Test
    fun `markdown starts with yaml front matter carrying date, updated and mood`() {
        val markdown = ExportWriter.markdown(
            detail(blocks = listOf(EntryBlock.Text("b1", "今天读完了《人类简史》。"))),
        )

        assertThat(markdown).startsWith("---\n")
        assertThat(markdown).contains("date: 2026-10-14T21:03")
        assertThat(markdown).contains("updated: 2026-10-14T21:04")
        assertThat(markdown).contains("mood: GOOD")
        assertThat(markdown).contains("今天读完了《人类简史》。")
    }

    @Test
    fun `markdown no longer writes a tags line`() {
        val markdown = ExportWriter.markdown(
            detail(blocks = listOf(EntryBlock.Text("b1", "内容"))),
        )
        assertThat(markdown).doesNotContain("tags:")
    }

    @Test
    fun `image block becomes a markdown image pointing into the images folder`() {
        val markdown = ExportWriter.markdown(
            detail(
                blocks = listOf(
                    EntryBlock.Text("b1", "配图："),
                    EntryBlock.Image("b2", "img-1"),
                ),
                images = mapOf("img-1" to image),
            ),
        )

        assertThat(markdown).contains("![](images/8f3c.jpg)")
    }

    @Test
    fun `blank text blocks do not leave stray blank paragraphs`() {
        val markdown = ExportWriter.markdown(
            detail(blocks = listOf(EntryBlock.Text("b1", "  "), EntryBlock.Text("b2", "有内容"))),
        )

        assertThat(markdown).endsWith("有内容\n\n")
    }

    @Test
    fun `missing image file reference is skipped instead of writing a broken link`() {
        val markdown = ExportWriter.markdown(
            detail(
                blocks = listOf(EntryBlock.Image("b1", "img-不存在")),
                images = emptyMap(),
            ),
        )

        assertThat(markdown).doesNotContain("![](")
    }

    // ---------- 文件名 ----------

    @Test
    fun `same day entries get numbered file names`() {
        val used = mutableMapOf<String, Int>()
        val first = ExportWriter.markdownFileName(detail(blocks = emptyList()), used)
        val second = ExportWriter.markdownFileName(detail(blocks = emptyList()), used)
        val third = ExportWriter.markdownFileName(detail(blocks = emptyList()), used)

        assertThat(first).isEqualTo("2026-10-14.md")
        assertThat(second).isEqualTo("2026-10-14-2.md")
        assertThat(third).isEqualTo("2026-10-14-3.md")
    }

    @Test
    fun `zip file name is a timestamped daybook archive`() {
        assertThat(ExportWriter.zipFileName(createdAt)).isEqualTo("daybook-20261014-2103.zip")
    }

    // ---------- JSON ----------

    @Test
    fun `entries json carries the full block structure`() {
        val json = ExportWriter.entriesJson(
            listOf(
                detail(
                    id = "e1",
                    blocks = listOf(
                        EntryBlock.Text("b1", "第一段"),
                        EntryBlock.Image("b2", "img-1"),
                    ),
                    images = mapOf("img-1" to image),
                ),
            ),
        )

        val root = JSONObject(json)
        assertThat(root.getInt("version")).isEqualTo(1)

        val entry = root.getJSONArray("entries").getJSONObject(0)
        assertThat(entry.getString("id")).isEqualTo("e1")
        assertThat(entry.getInt("dayKey")).isEqualTo(20261014)
        assertThat(entry.getString("mood")).isEqualTo("GOOD")
        // 0.2.0 起不再导出标签
        assertThat(entry.has("tags")).isFalse()

        val blocks = entry.getJSONArray("blocks")
        assertThat(blocks.length()).isEqualTo(2)
        assertThat(blocks.getJSONObject(0).getString("type")).isEqualTo("text")
        assertThat(blocks.getJSONObject(0).getString("text")).isEqualTo("第一段")
        assertThat(blocks.getJSONObject(1).getString("type")).isEqualTo("image")
        assertThat(blocks.getJSONObject(1).getString("file")).isEqualTo("images/8f3c.jpg")
    }

    @Test
    fun `entry without mood omits the mood field rather than writing null`() {
        val json = ExportWriter.entriesJson(listOf(detail(blocks = emptyList(), mood = null)))
        val entry = JSONObject(json).getJSONArray("entries").getJSONObject(0)

        assertThat(entry.has("mood")).isFalse()
        assertThat(entry.has("moodEmoji")).isFalse()
    }

    @Test
    fun `manifest describes the archive`() {
        val manifest = JSONObject(ExportWriter.manifest(entryCount = 12, imageCount = 5, exportedAt = createdAt))

        assertThat(manifest.getString("format")).isEqualTo("daybook-export")
        assertThat(manifest.getInt("version")).isEqualTo(1)
        assertThat(manifest.getInt("entryCount")).isEqualTo(12)
        assertThat(manifest.getInt("imageCount")).isEqualTo(5)
        assertThat(manifest.getLong("exportedAt")).isEqualTo(createdAt)
    }

    @Test
    fun `an empty journal still produces a valid archive body`() {
        val json = JSONObject(ExportWriter.entriesJson(emptyList()))
        assertThat(json.getJSONArray("entries").length()).isEqualTo(0)

        val manifest = JSONObject(ExportWriter.manifest(0, 0, createdAt))
        assertThat(manifest.getInt("entryCount")).isEqualTo(0)
    }
}
