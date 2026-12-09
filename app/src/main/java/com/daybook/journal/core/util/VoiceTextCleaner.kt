package com.daybook.journal.core.util

/**
 * 把语音识别出来的原始文本做一次**保守**清理。
 *
 * 只做「不需要理解语义就能确定做对」的事：
 *   · 去掉静音标记（Whisper 在没声音的地方会输出 `[BLANK_AUDIO]` 之类）
 *   · 去掉中文之间的多余空格（中文习惯里词间不留空格）
 *   · 合并紧挨着的重复词（「就是就是」→「就是」）
 *   · 合并重复标点（「，，」→「，」）
 *   · 去掉独立出现的语气词（「嗯」「呃」这类）
 *
 * **不做**的事，一样重要：
 *   · 不补标点、不改句末 —— 标点交给 Whisper 自己给，看够不够再说
 *   · 不改语序、不换词 —— 那是语言模型的活，规则硬猜只会把话改坏
 *
 * 换句话说：这一步是「把口水擦掉」，不是「把话说通」。
 */
fun cleanVoiceText(raw: String): String {
    if (raw.isBlank()) return ""

    var text = raw

    // 静音/噪音标记整段去掉
    text = AUDIO_MARKER.replace(text, "")
    // 中文之间的空格多半是识别带出来的，不是用户打的
    text = CJK_SPACE.replace(text, "")
    // 连说两遍以上才合并；单说一遍不动
    text = REPEATED_WORD.replace(text) { it.groupValues[1] }
    text = REPEATED_PUNCT.replace(text) { it.groupValues[1] }
    // 语气词连同它后面的逗号一起去掉，免得留下「，今天」这种开头
    text = FILLER.replace(text) { it.groupValues[1] }
    // 语气词删掉后可能又凑出重复标点，再收一次
    text = REPEATED_PUNCT.replace(text) { it.groupValues[1] }

    return text.trim()
}

/** Whisper 在静音、音乐、听不清处输出的方括号标记。 */
private val AUDIO_MARKER = Regex(
    "\\[(BLANK_AUDIO|MUSIC|NOISE|SOUND|SILENCE|INAUDIBLE|APPLAUSE|LAUGHTER)\\]",
    RegexOption.IGNORE_CASE,
)

/** 两个汉字之间多余的空格或制表符。 */
private val CJK_SPACE = Regex("(?<=[\\u4e00-\\u9fa5])[ \\t]+(?=[\\u4e00-\\u9fa5])")

/**
 * 紧挨着的重复词：两到三个汉字的词连说两遍以上。
 *
 * 限制成 2–3 字是为了不碰叠词：「天天」「看看」是正常的，
 * 它们不满足「重复一个 2–3 字的整体」这个条件。
 */
private val REPEATED_WORD = Regex("([\\u4e00-\\u9fa5]{2,3})\\1+")

/** 重复的中文标点。省略号不在此列。 */
private val REPEATED_PUNCT = Regex("([，。！？、；：])\\1+")

/**
 * 独立出现的语气词。
 *
 * 前后必须是标点、空格或行首行尾 —— 「嗯」在词中间（比如「嗯哼」）不算。
 * 组 1 保留前面的分隔符，这样删掉语气词后句子还接得上。
 */
private val FILLER = Regex("(^|[，。！？、；：\\s])(嗯|呃|哦|啊|唉|哎)[，、]?")
