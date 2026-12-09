package com.daybook.journal.data.export

import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 导出内容生成。
 *
 * 刻意做成不碰 Context、不碰文件系统的纯函数：导出格式是最需要"钉死"的东西
 * （用户要拿去别处用），把逻辑与 IO 分开，它就能被普通单元测试直接断言。
 * [JournalExporter] 只负责把这里产出的字符串与图片塞进 ZIP。
 */
object ExportWriter {

    fun manifest(entryCount: Int, imageCount: Int, exportedAt: Long): String = JSONObject().apply {
        put("format", "daybook-export")
        put("version", 1)
        put("exportedAt", exportedAt)
        put("exportedAtIso", OffsetDateTime.ofInstant(Instant.ofEpochMilli(exportedAt), ZoneId.systemDefault()).toString())
        put("entryCount", entryCount)
        put("imageCount", imageCount)
    }.toString(2)

    fun entriesJson(details: List<EntryDetail>): String {
        val entries = JSONArray()
        details.forEach { detail ->
            entries.put(entryObject(detail))
        }
        return JSONObject().apply {
            put("version", 1)
            put("entries", entries)
        }.toString(2)
    }

    /** 每篇一份 Markdown，带 YAML front-matter，图片引用 `images/` 下的相对路径。 */
    fun markdown(detail: EntryDetail): String = buildString {
        val meta = detail.entry
        append("---\n")
        append("date: ").append(iso(meta.createdAt)).append('\n')
        append("updated: ").append(iso(meta.updatedAt)).append('\n')
        meta.mood?.let { append("mood: ").append(it.name).append('\n') }
        meta.moodEmoji?.let { append("moodEmoji: ").append(it).append('\n') }
        append("---\n\n")

        detail.blocks.forEach { block ->
            when (block) {
                is EntryBlock.Text -> if (block.text.isNotBlank()) {
                    append(block.text).append("\n\n")
                }

                is EntryBlock.Image -> detail.images[block.imageId]?.let { image ->
                    append("![](images/").append(image.fileName).append(")\n\n")
                }
            }
        }
    }

    /**
     * `2026-10-14.md`；同一天的第二篇是 `2026-10-14-2.md`，以此类推。
     * [used] 由调用方在同一次导出里复用，用来计数。
     */
    fun markdownFileName(detail: EntryDetail, used: MutableMap<String, Int>): String {
        val day = DAY_FORMAT.format(
            Instant.ofEpochMilli(detail.entry.createdAt).atZone(ZoneId.systemDefault()).toLocalDate(),
        )
        val seen = used.merge(day, 1, Int::plus) ?: 1
        return if (seen == 1) "$day.md" else "$day-$seen.md"
    }

    /** ZIP 文件名：`daybook-20261014-2130.zip`。 */
    fun zipFileName(now: Long): String =
        "daybook-${ZIP_STAMP_FORMAT.format(OffsetDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault()))}.zip"

    private fun entryObject(detail: EntryDetail): JSONObject {
        val meta = detail.entry
        return JSONObject().apply {
            put("id", meta.id)
            put("createdAt", meta.createdAt)
            put("updatedAt", meta.updatedAt)
            put("dayKey", meta.dayKey)
            put("pinned", meta.pinned)
            meta.mood?.let { put("mood", it.name) }
            meta.moodEmoji?.let { put("moodEmoji", it) }
            put("plainText", meta.plainText)

            val blocks = JSONArray()
            detail.blocks.forEach { block ->
                blocks.put(
                    JSONObject().apply {
                        when (block) {
                            is EntryBlock.Text -> {
                                put("type", "text")
                                put("text", block.text)
                            }

                            is EntryBlock.Image -> {
                                put("type", "image")
                                detail.images[block.imageId]
                                    ?.let { put("file", "images/${it.fileName}") }
                            }
                        }
                    },
                )
            }
            put("blocks", blocks)
        }
    }

    private fun iso(epochMillis: Long): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault()).toString()

    private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val ZIP_STAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
}
