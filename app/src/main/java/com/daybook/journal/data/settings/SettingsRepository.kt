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
 * 语音识别模型的档位。
 *
 * Whisper 的模型是「越大越准、也越慢」的取舍：
 *   · [BASE]  141MB，下载快、转写也快，中文准确率一般
 *   · [SMALL] 465MB，中文明显更准，但下载久、转写慢一倍左右
 *
 * 这里只放文件名和「多大的文件才算下完」，下载地址由 [com.daybook.journal.data.media.VoiceModelDownloader] 负责拼 ——
 * 设置层不应该知道 URL 长什么样。
 */
enum class VoiceModelTier(val fileName: String, val minBytes: Long) {
    BASE("ggml-base.bin", 100L * 1024 * 1024),
    SMALL("ggml-small.bin", 400L * 1024 * 1024),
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
    /** 语音识别模型档位。 */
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

    suspend fun setVoiceModelTier(tier: VoiceModelTier) {
        context.settingsDataStore.edit { it[KEY_VOICE_TIER] = tier.name }
    }

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_FONT_SCALE = floatPreferencesKey("font_scale")
        val KEY_QUICK_CAPTURE = booleanPreferencesKey("quick_capture")
        val KEY_PROTECT_PINNED = booleanPreferencesKey("protect_pinned")
        val KEY_VOICE_TIER = stringPreferencesKey("voice_model_tier")
    }
}
