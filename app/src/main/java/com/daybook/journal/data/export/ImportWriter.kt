package com.daybook.journal.data.export

import com.daybook.journal.domain.model.Mood
import org.json.JSONObject

/**
 * 导入解析：把导出 ZIP 里的 `entries.json` 读回结构化数据。
 *
 * 与 [ExportWriter] 一一对应，且**同样不碰 Context、不碰文件系统**：
 * 格式解析是最容易出错、也最需要单测覆盖的部分，和 IO 分开才测得住。
 *
 * 容错原则：**一篇坏数据不该让整次导入失败**。
 *   · 无法解析的条目直接跳过（计入 [ParseResult.skipped]）
 *   · 认不出的块类型跳过，不影响同篇其他块
 *   · 缺少 `blocks` 时用 `plainText` 兜底成一段，至少内容还在
 */
object ImportWriter {

    /** 解析出来的一篇（还没落库）。 */
    data class ParsedEntry(
        val createdAt: Long,
        val updatedAt: Long,
        val pinned: Boolean,
        val mood: Mood?,
        val moodEmoji: String?,
        val plainText: String,
        val blocks: List<ParsedBlock>,
    )

    /**
     * 解析出来的一块。
     *
     * 用「二选一」而不是密封类，是因为它只是 JSON 的中间形态；
     * 换成领域块要等图片落到磁盘、拿到新的 imageId 才行。
     */
    data class ParsedBlock(
        val text: String? = null,
        /** ZIP 内的相对路径，如 `images/abc.jpg`。 */
        val imageFile: String? = null,
    )

    data class ParseResult(
        val entries: List<ParsedEntry>,
        /** 被跳过的坏条目数。 */
        val skipped: Int,
    )

    fun parseEntries(json: String): ParseResult {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return ParseResult(emptyList(), skipped = 1)

        val array = root.optJSONArray("entries") ?: return ParseResult(emptyList(), skipped = 1)

        val entries = mutableListOf<ParsedEntry>()
        var skipped = 0
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index)
            val parsed = obj?.let { runCatching { parseEntry(it) }.getOrNull() }
            if (parsed == null) skipped++ else entries += parsed
        }
        return ParseResult(entries = entries, skipped = skipped)
    }

    private fun parseEntry(obj: JSONObject): ParsedEntry {
        val createdAt = obj.getLong("createdAt")
        val updatedAt = obj.optLong("updatedAt", createdAt)
        val plainText = obj.optString("plainText")

        val blocks = mutableListOf<ParsedBlock>()
        val array = obj.optJSONArray("blocks")
        if (array != null) {
            for (index in 0 until array.length()) {
                val block = array.optJSONObject(index) ?: continue
                when (block.optString("type")) {
                    "text" -> {
                        val text = block.optString("text")
                        if (text.isNotBlank()) blocks += ParsedBlock(text = text)
                    }

                    "image" -> {
                        val file = block.optString("file")
                        if (file.isNotBlank()) blocks += ParsedBlock(imageFile = file)
                    }

                    // 认不出的块（比如将来才有的类型）跳过，不影响同篇其他内容
                    else -> Unit
                }
            }
        }

        // blocks 全空但 plainText 有内容时兜底成一段，至少字还在
        if (blocks.isEmpty() && plainText.isNotBlank()) {
            blocks += ParsedBlock(text = plainText)
        }

        return ParsedEntry(
            createdAt = createdAt,
            updatedAt = updatedAt,
            pinned = obj.optBoolean("pinned", false),
            mood = obj.optString("mood").takeIf { it.isNotBlank() }
                ?.let { name -> runCatching { Mood.valueOf(name) }.getOrNull() },
            moodEmoji = obj.optString("moodEmoji").takeIf { it.isNotBlank() },
            plainText = plainText,
            blocks = blocks,
        )
    }
}
