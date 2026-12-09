package com.daybook.journal.domain.model

/**
 * 心情档位。
 *
 * 存库只存 [level]（Int），显示用 [emoji]；文案在 UI 层映射，避免 domain 依赖 Android 资源。
 */
enum class Mood(val level: Int, val emoji: String) {
    GREAT(0, "\uD83D\uDE04"),   // 大笑
    GOOD(1, "\uD83D\uDE42"),    // 微笑
    NEUTRAL(2, "\uD83D\uDE10"), // 平静
    LOW(3, "\uD83D\uDE14"),     // 低落
    BAD(4, "\uD83D\uDE23"),     // 烦躁
    ;

    companion object {
        fun fromLevel(level: Int?): Mood? = level?.let { value -> entries.firstOrNull { it.level == value } }
    }
}
