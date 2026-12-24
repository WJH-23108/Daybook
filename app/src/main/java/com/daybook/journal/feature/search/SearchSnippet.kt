package com.daybook.journal.feature.search

private val whitespace = Regex("\\s+")

internal fun snippetAroundMatch(plainText: String, keyword: String, radius: Int = 34): String {
    val text = plainText.trim()
    val needle = keyword.trim()
    val context = radius.coerceAtLeast(0)
    val hit = if (needle.isEmpty()) -1 else text.indexOf(needle, ignoreCase = true)
    val start = (hit - context).coerceAtLeast(0).let { index ->
        if (index > 0 && text[index].isLowSurrogate()) index - 1 else index
    }
    val end = if (hit >= 0) {
        (maxOf(hit + needle.length + context, context * 2)).coerceAtMost(text.length)
    } else {
        (context * 2).coerceAtMost(text.length)
    }.let { index ->
        if (index < text.length && text[index].isLowSurrogate()) index + 1 else index
    }
    // 换行会提前耗尽可见行数，保留原始命中词供高亮。
    val body = if (hit >= 0) {
        text.substring(start, hit).replace(whitespace, " ").trimStart() +
            text.substring(hit, hit + needle.length) +
            text.substring(hit + needle.length, end).replace(whitespace, " ").trimEnd()
    } else {
        text.substring(0, end).replace(whitespace, " ").trimEnd()
    }
    return (if (start > 0) "…" else "") + body + (if (end < text.length) "…" else "")
}
