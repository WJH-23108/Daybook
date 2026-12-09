package com.daybook.journal.data.export

import android.content.Context
import android.net.Uri
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.data.media.ImageStore
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.model.JournalImage
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ImportResult {
    data class Success(
        val entryCount: Int,
        val imageCount: Int,
        /** 解析时被跳过的坏条目数。 */
        val skipped: Int,
    ) : ImportResult

    data class Failure(val message: String) : ImportResult
}

/**
 * 导入器：读回 [JournalExporter] 产出的 ZIP。
 *
 * 与导出**一一对应**：同一个 `entries.json`、同一个 `images/` 目录。
 * Markdown 不参与导入 —— 它是给人看的，机器读 JSON 才可靠。
 *
 * 几个刻意的决定：
 *
 *   · **全部换新 id**。导入是「追加」不是「覆盖」：同一份包导入两次应该得到两份，
 *     而不是把原来的覆盖掉。block、image 的 id 也一并重建。
 *   · **dayKey 按本地时区重算**，不用包里的值 —— 换了时区之后，
 *     「哪一天写的」要按当前本地日期算才对得上日历。
 *   · **图片走和相册选图同一条压缩流程**（[ImageStore.importFromBytes]），
 *     所以导入进来的图片和原生的没有区别，缩略图也有。
 *   · **置顶在保存之后再补**：`pinnedAt` 只由 `setPinned` 写入，
 *     直接塞进 `saveEntry` 会被下一次保存清掉。
 */
@Singleton
class JournalImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: JournalRepository,
    private val imageStore: ImageStore,
) {

    suspend fun importFromZip(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        runCatching {
            val zipBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching ImportResult.Failure("无法读取所选文件")

            var entriesJson: String? = null
            // 键是 ZIP 内路径（如 images/abc.jpg），与 entries.json 里的 "file" 字段一致
            val imageBytesByPath = mutableMapOf<String, ByteArray>()

            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    when {
                        entry.name == ENTRY_JSON ->
                            entriesJson = zip.readBytes().toString(Charsets.UTF_8)

                        entry.name.startsWith(IMAGE_PREFIX) && !entry.isDirectory ->
                            imageBytesByPath[entry.name] = zip.readBytes()
                    }
                    zip.closeEntry()
                }
            }

            val json = entriesJson
                ?: return@runCatching ImportResult.Failure("压缩包里没有 $ENTRY_JSON")

            val parsed = ImportWriter.parseEntries(json)
            if (parsed.entries.isEmpty()) {
                return@runCatching ImportResult.Failure("没有可导入的日记")
            }

            var imported = 0
            var importedImages = 0

            parsed.entries.forEach { parsedEntry ->
                val images = mutableMapOf<String, JournalImage>()
                val blocks = mutableListOf<EntryBlock>()

                parsedEntry.blocks.forEach { parsedBlock ->
                    val text = parsedBlock.text
                    val imageFile = parsedBlock.imageFile
                    when {
                        text != null -> blocks += EntryBlock.Text(
                            id = UUID.randomUUID().toString(),
                            text = text,
                        )

                        imageFile != null -> {
                            val bytes = imageBytesByPath[imageFile]
                            val image = bytes?.let { imageStore.importFromBytes(it) }
                            if (image != null) {
                                images[image.id] = image
                                blocks += EntryBlock.Image(
                                    id = UUID.randomUUID().toString(),
                                    imageId = image.id,
                                )
                            }
                        }
                    }
                }

                // 一个字、一张图都没有的条目跳过 —— 时间线上不该多出空条
                if (blocks.isEmpty()) return@forEach

                val newId = repository.createEntry(parsedEntry.createdAt)
                repository.saveEntry(
                    EntryDetail(
                        entry = JournalEntry(
                            id = newId,
                            createdAt = parsedEntry.createdAt,
                            updatedAt = parsedEntry.updatedAt,
                            // 按本地时区重算：换时区后「哪一天」要跟当前日期对上
                            dayKey = DayKeys.of(parsedEntry.createdAt),
                            plainText = parsedEntry.plainText,
                            mood = parsedEntry.mood,
                            moodEmoji = parsedEntry.moodEmoji,
                            pinned = parsedEntry.pinned,
                        ),
                        blocks = blocks,
                        images = images,
                    ),
                )

                // 图片元数据要单独落库：saveEntry 只写 entries 与 blocks
                images.values.forEach { image ->
                    repository.addImage(image)
                    importedImages++
                }

                // 置顶补在保存之后：pinnedAt 只由 setPinned 写
                if (parsedEntry.pinned) repository.setPinned(newId, true)

                imported++
            }

            if (imported == 0) {
                ImportResult.Failure("没有可导入的日记")
            } else {
                ImportResult.Success(imported, importedImages, parsed.skipped)
            }
        }.getOrElse { error ->
            ImportResult.Failure(error.message ?: "导入失败")
        }
    }

    private companion object {
        const val ENTRY_JSON = "entries.json"
        const val IMAGE_PREFIX = "images/"
    }
}
