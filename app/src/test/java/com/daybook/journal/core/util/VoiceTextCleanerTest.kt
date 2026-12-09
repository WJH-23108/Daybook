package com.daybook.journal.core.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** [cleanVoiceText] 只该做那些「不需要理解语义就能确定做对」的清理。 */
class VoiceTextCleanerTest {

    @Test
    fun `去掉开头的语气词和它的逗号`() {
        assertThat(cleanVoiceText("嗯，今天天气不错")).isEqualTo("今天天气不错")
    }

    @Test
    fun `去掉句子中间的独立语气词`() {
        assertThat(cleanVoiceText("今天很好，呃，明天也行"))
            .isEqualTo("今天很好，明天也行")
    }

    @Test
    fun `词中间的嗯哼不算语气词`() {
        assertThat(cleanVoiceText("他嗯哼了一声")).isEqualTo("他嗯哼了一声")
    }

    @Test
    fun `合并紧挨着的重复词`() {
        assertThat(cleanVoiceText("就是就是那个意思")).isEqualTo("就是那个意思")
    }

    @Test
    fun `合并三字词的重复`() {
        assertThat(cleanVoiceText("我觉得我觉得可以")).isEqualTo("我觉得可以")
    }

    @Test
    fun `叠词不能被误合并`() {
        assertThat(cleanVoiceText("天天开心，看看再说")).isEqualTo("天天开心，看看再说")
    }

    @Test
    fun `合并重复标点`() {
        assertThat(cleanVoiceText("好的，，我知道了")).isEqualTo("好的，我知道了")
    }

    @Test
    fun `省略号保持原样`() {
        assertThat(cleanVoiceText("我想想……")).isEqualTo("我想想……")
    }

    @Test
    fun `去掉中文之间的空格`() {
        assertThat(cleanVoiceText("我 想 去 超市")).isEqualTo("我想去超市")
    }

    @Test
    fun `英文之间的空格保留`() {
        assertThat(cleanVoiceText("用 GitHub Actions 跑")).isEqualTo("用 GitHub Actions 跑")
    }

    @Test
    fun `去掉静音标记`() {
        assertThat(cleanVoiceText("[BLANK_AUDIO]")).isEmpty()
    }

    @Test
    fun `静音标记前后有内容时只去标记`() {
        assertThat(cleanVoiceText("你好[BLANK_AUDIO]再见"))
            .isEqualTo("你好再见")
    }

    @Test
    fun `不补句末标点`() {
        assertThat(cleanVoiceText("今天去超市")).isEqualTo("今天去超市")
    }

    @Test
    fun `空输入返回空`() {
        assertThat(cleanVoiceText("")).isEmpty()
        assertThat(cleanVoiceText("   ")).isEmpty()
    }

    @Test
    fun `首尾空白被去掉`() {
        assertThat(cleanVoiceText("  今天很好  ")).isEqualTo("今天很好")
    }
}
