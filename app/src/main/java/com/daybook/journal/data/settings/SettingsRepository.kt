package com.daybook.journal.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** 深浅色模式。 */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * 语音识别用哪套引擎。
 *
 *   · [SYSTEM]  —— 调用手机系统自带的语音识别服务，不用下载模型；是否离线取决于机型和系统
 *   · [OFFLINE] —— 用随 App 下载的 Whisper 模型，完全在本机转写，不联网
 *
 * 设备上没有系统识别服务时，[SYSTEM] 会自动落到 [OFFLINE]（见 VoiceInputController）。
 */
enum class VoiceEngine { SYSTEM, OFFLINE }

/**
 * 语音识别模型的档位（Whisper 的 ggml 量化版）。
 *
 * Whisper 的模型是「越大越准、也越慢」的取舍：
 *   · [BASE]  57MB，下载快、转写也快，中文准确率一般
 *   · [SMALL] 181MB，均衡：比 f16 原版小一半多，准确率基本持平
 *   · [LARGE] 547MB，large-v3-turbo 量化版，中文最准，转写也最慢
 *
 * 这里只放文件名和**精确字节数**（用来判定「下完整了没有」，也用来在下载完后校验完整性），
 * 下载地址由 [com.daybook.journal.data.media.VoiceModelDownloader] 负责拼 ——
 * 设置层不应该知道 URL 长什么样。
 */
enum class VoiceModelTier(val fileName: String, val expectedBytes: Long) {
    BASE("ggml-base-q5_1.bin", 59_707_625L),
    SMALL("ggml-small-q5_1.bin", 190_085_487L),
    LARGE("ggml-large-v3-turbo-q5_0.bin", 574_041_195L),
}

/** 用户可调的外观与行为设置。 */
data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** API 31+ 用系统壁纸取色。 */
    val dynamicColor: Boolean = true,
    /** 字号倍率，4 档。 */
    val fontScale: Float = FONT_SCALE_DEFAULT,
    /** 快速记录：打开 App 直接进编辑器。 */
    val quickCapture: Boolean = false,
    /** 置顶保护：开启后已置顶的日记不能被删除（左右滑、多选、编辑器都拦住）。 */
    val protectPinned: Boolean = false,
    /** 语音识别引擎。 */
    val voiceEngine: VoiceEngine = VoiceEngine.SYSTEM,
    /** 离线模型的档位。 */
    val voiceModelTier: VoiceModelTier = VoiceModelTier.SMALL,
) {
    companion object {
        const val FONT_SCALE_DEFAULT = 1f
        /** 设置页的四个档位。 */
        val FONT_SCALE_STEPS = listOf(0.9f, 1.0f, 1.15f, 1.3f)
    }
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    val settings: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        UserSettings(
            themeMode = prefs[KEY_THEME_MODE]
                ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: true,
            fontScale = prefs[KEY_FONT_SCALE] ?: UserSettings.FONT_SCALE_DEFAULT,
            quickCapture = prefs[KEY_QUICK_CAPTURE] ?: false,
            protectPinned = prefs[KEY_PROTECT_PINNED] ?: false,
            voiceEngine = prefs[KEY_VOICE_ENGINE]
                ?.let { runCatching { VoiceEngine.valueOf(it) }.getOrNull() }
                ?: VoiceEngine.SYSTEM,
            voiceModelTier = prefs[KEY_VOICE_TIER]
                ?.let { runCatching { VoiceModelTier.valueOf(it) }.getOrNull() }
                ?: VoiceModelTier.SMALL,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setFontScale(scale: Float) {
        context.settingsDataStore.edit {
            it[KEY_FONT_SCALE] = scale.coerceIn(
                UserSettings.FONT_SCALE_STEPS.first(),
                UserSettings.FONT_SCALE_STEPS.last(),
            )
        }
    }

    suspend fun setQuickCapture(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_QUICK_CAPTURE] = enabled }
    }

    suspend fun setProtectPinned(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_PROTECT_PINNED] = enabled }
    }

    suspend fun setVoiceEngine(engine: VoiceEngine) {
        context.settingsDataStore.edit { it[KEY_VOICE_ENGINE] = engine.name }
    }

    suspend fun setVoiceModelTier(tier: VoiceModelTier) {
        context.settingsDataStore.edit { it[KEY_VOICE_TIER] = tier.name }
    }

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_FONT_SCALE = floatPreferencesKey("font_scale")
        val KEY_QUICK_CAPTURE = booleanPreferencesKey("quick_capture")
        val KEY_PROTECT_PINNED = booleanPreferencesKey("protect_pinned")
        val KEY_VOICE_ENGINE = stringPreferencesKey("voice_engine")
        val KEY_VOICE_TIER = stringPreferencesKey("voice_model_tier")
    }
}
