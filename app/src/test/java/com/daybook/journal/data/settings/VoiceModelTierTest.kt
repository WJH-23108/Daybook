package com.daybook.journal.data.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 离线模型档位的「身份证」。
 *
 * 文件名和字节数必须和 Hugging Face 上真实的 ggml 文件对得上：
 * 下载器现在按**精确字节数**判断是否下完整，这里写错一个数字，
 * 用户就会陷入「下载完 → 校验失败 → 再下」的死循环。所以锁在测试里。
 */
class VoiceModelTierTest {

    @Test
    fun `quantized model files and exact sizes match the published models`() {
        assertThat(VoiceModelTier.BASE.fileName).isEqualTo("ggml-base-q5_1.bin")
        assertThat(VoiceModelTier.BASE.expectedBytes).isEqualTo(59_707_625L)

        assertThat(VoiceModelTier.SMALL.fileName).isEqualTo("ggml-small-q5_1.bin")
        assertThat(VoiceModelTier.SMALL.expectedBytes).isEqualTo(190_085_487L)

        assertThat(VoiceModelTier.LARGE.fileName).isEqualTo("ggml-large-v3-turbo-q5_0.bin")
        assertThat(VoiceModelTier.LARGE.expectedBytes).isEqualTo(574_041_195L)
    }

    @Test
    fun `tiers get larger from fast to accurate`() {
        val sizes = VoiceModelTier.entries.map { it.expectedBytes }
        assertThat(sizes).isInOrder()
        assertThat(VoiceModelTier.entries.map { it.fileName }.toSet()).hasSize(VoiceModelTier.entries.size)
    }

    @Test
    fun `system voice is the default so a fresh install never needs a model download`() {
        val defaults = UserSettings()
        assertThat(defaults.voiceEngine).isEqualTo(VoiceEngine.SYSTEM)
        assertThat(defaults.voiceModelTier).isEqualTo(VoiceModelTier.SMALL)
    }
}
