package com.daybook.journal.data.export

import android.content.Context
import android.net.Uri
import com.daybook.journal.core.util.LocalImages
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ExportResult {
    data class Success(val entryCount: Int, val imageCount: Int, val fileName: String) : ExportResult
    data class Failure(val message: String) : ExportResult
}

/**
 * 导出器：一次产出 ZIP，里面同时有给机器看的 JSON 和给人看的 Markdown。
 *
 * 设计取舍：
 *   · 只写一个文件，用户点一次就拿到全部；不用选三次目录
 *   · JSON 用手写的（org.json 是平台自带），不为导出再引一个序列化库
 *   · 图片只打包压缩图，不打包缩略图 —— 缩略图是可再生的中间产物
 *   · 落点是 SAF 给回来的 Uri，所以不需要任何存储权限
 *
 * 内容生成在 [ExportWriter] 里（纯函数、可测），这里只负责 IO。
 */
@Singleton
class JournalExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: JournalRepository,
) {

    suspend fun exportToZip(target: Uri): ExportResult = withContext(Dispatchers.IO) {
        runCatching {
            val entries = repository.observeTimeline().first()
            val details = entries.mapNotNull { repository.getDetail(it.id) }
            val images = details.flatMap { it.images.values }.distinctBy { it.id }

            val stream = context.contentResolver.openOutputStream(target)
                ?: return@runCatching ExportResult.Failure("无法写入所选位置")

            ZipOutputStream(BufferedOutputStream(stream)).use { zip ->
                zip.writeEntry("manifest.json", ExportWriter.manifest(details.size, images.size, System.currentTimeMillis()))
                zip.writeEntry("entries.json", ExportWriter.entriesJson(details))

                val usedNames = mutableMapOf<String, Int>()
                details.forEach { detail ->
                    val name = ExportWriter.markdownFileName(detail, usedNames)
                    zip.writeEntry("markdown/$name", ExportWriter.markdown(detail))
                }

                images.forEach { image ->
                    val file = LocalImages.file(context, image.fileName)
                    if (file.exists()) {
                        zip.putNextEntry(ZipEntry("images/${image.fileName}"))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }

            ExportResult.Success(
                entryCount = details.size,
                imageCount = images.size,
                fileName = target.lastPathSegment.orEmpty(),
            )
        }.getOrElse { error ->
            ExportResult.Failure(error.message ?: "导出失败")
        }
    }

    /** 默认文件名，交给 SAF 的 CreateDocument 预填。 */
    fun defaultFileName(): String = ExportWriter.zipFileName(System.currentTimeMillis())

    private fun ZipOutputStream.writeEntry(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }
}
