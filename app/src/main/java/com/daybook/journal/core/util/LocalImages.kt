package com.daybook.journal.core.util

import android.content.Context
import java.io.File

/**
 * 图片私有目录的唯一入口。
 *
 * 「images」这个目录名在 data 层（ImageStore 写文件）和 UI 层（Coil 读文件）都要用，
 * 放在这里一处定义，避免两处写死、日后改名漏改。
 */
object LocalImages {

    private const val DIR_NAME = "images"

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME)

    fun file(context: Context, name: String): File = File(dir(context), name)
}
