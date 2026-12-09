package com.daybook.journal.core.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * 分享。
 *
 * 一律走系统分享面板（`ACTION_SEND`），不接任何第三方 SDK ——
 * 分享目标由用户自己决定，App 不碰网络。
 *
 * 每个方法都返回**是否真的拉起了面板**。调用方必须处理 false：
 * 「点了分享却什么都没发生」是最让人一头雾水的体验。
 */
object Sharing {

    fun shareText(context: Context, text: String, chooserTitle: String): Boolean {
        if (text.isBlank()) return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
        return true
    }

    /**
     * 分享图片。单张用 `ACTION_SEND`，多张用 `ACTION_SEND_MULTIPLE`。
     *
     * 图片在 App 私有目录里，必须经 FileProvider 授权给目标 App 读取 ——
     * 所以要带 `FLAG_GRANT_READ_URI_PERMISSION`，否则对方拿到 Uri 也读不出来。
     */
    fun shareImages(context: Context, files: List<File>, chooserTitle: String): Boolean {
        val existing = files.filter { it.exists() }
        if (existing.isEmpty()) return false

        val uris = existing.map { file ->
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }

        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, chooserTitle))
        return true
    }

    /**
     * 分享一篇日记：有文字就带上文字，有图片就带上图片。
     *
     * 纯图片日记（只有图没有字）也能分享出去 —— 这是它和 [shareText] 的区别。
     * 两者都没有时返回 false，由调用方给用户一句「这篇还没有内容」。
     */
    fun shareEntry(
        context: Context,
        text: String,
        imageFiles: List<File>,
        chooserTitle: String,
    ): Boolean {
        val hasText = text.isNotBlank()
        val existing = imageFiles.filter { it.exists() }
        val uris = existing.map { file ->
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }

        if (!hasText && uris.isEmpty()) return false

        // 只有图片、没有文字：按图片分享，让接收方直接看到图
        if (!hasText) {
            return shareImages(context, existing, chooserTitle)
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, text)
            if (uris.isNotEmpty()) {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uris.first())
            } else {
                type = "text/plain"
            }
        }
        if (uris.isNotEmpty()) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
        return true
    }
}
