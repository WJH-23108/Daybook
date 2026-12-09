package com.daybook.journal.core.util

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 上一次崩溃的现场。
 *
 * 为什么要有这个：release 包开了 R8，用户手机上闪退时既看不到堆栈、也连不上 adb，
 * 只能靠「装个包再闪一次」来复现。把堆栈写到文件里，重开 App 就能在设置里看到，
 * 这是唯一不需要把手机接到电脑上的排查方式。
 *
 * 只保留最近一次 —— 排查要的是「刚刚那次为什么崩」，堆一屋子历史记录没有意义。
 */
private const val CRASH_FILE = "last-crash.txt"

fun crashLogFile(context: Context): File = File(context.filesDir, CRASH_FILE)

/** 读出上次的崩溃记录；没有就返回 null。 */
fun readCrashLog(context: Context): String? = runCatching {
    val file = crashLogFile(context)
    if (file.exists() && file.length() > 0) file.readText() else null
}.getOrNull()

/** 清掉崩溃记录（用户看过之后可以删）。 */
fun clearCrashLog(context: Context) {
    runCatching { crashLogFile(context).delete() }
}

/** 把崩溃堆栈落盘。任何异常都不往外抛 —— 崩溃处理器自己再崩就彻底没线索了。 */
fun writeCrashLog(context: Context, thread: Thread, error: Throwable) {
    runCatching {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
        val text = buildString {
            appendLine("时间：$timestamp")
            appendLine("版本：$version")
            appendLine("线程：${thread.name}")
            appendLine()
            append(error.stackTraceToString())
        }
        crashLogFile(context).writeText(text)
    }
}

/**
 * 读语音模块的执行记录。
 *
 * 原生层崩溃不会经过 Java 的未捕获异常处理器，拿不到堆栈；
 * 这种情况下「最后写下的是哪一步」就是唯一线索。
 */
fun readVoiceTrace(context: Context): String? = runCatching {
    val file = File(context.filesDir, VOICE_TRACE_FILE)
    if (file.exists() && file.length() > 0) {
        // 只取最后一段，前面多半是之前几次的
        file.readText().takeLast(VOICE_TRACE_LIMIT)
    } else {
        null
    }
}.getOrNull()

/** 清掉语音执行记录。 */
fun clearVoiceTrace(context: Context) {
    runCatching { File(context.filesDir, VOICE_TRACE_FILE).delete() }
}

private const val VOICE_TRACE_FILE = "voice-trace.txt"
private const val VOICE_TRACE_LIMIT = 6000
