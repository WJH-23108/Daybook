package com.daybook.journal

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daybook.journal.core.designsystem.DaybookTheme
import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.data.settings.ThemeMode
import com.daybook.journal.data.settings.UserSettings
import com.daybook.journal.feature.home.DaybookApp
import com.daybook.journal.feature.home.NavigationRequest
import com.daybook.journal.widget.WidgetActions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * 唯一的 Activity。
 *
 * 三个职责：
 *  1. 把 DataStore 里的外观设置注入主题（改设置立刻全局生效）
 *  2. 把来自桌面组件 / 磁贴的 Intent 翻译成路由，交给 [DaybookApp] 执行
 *  3. 处理「快速记录」：开启后**冷启动**直接落到编辑器
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val pendingNavigation = MutableStateFlow<NavigationRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 只在首次创建时消费外部 Intent；旋转屏幕重建不该再跳一次
        if (savedInstanceState == null) {
            pendingNavigation.value = navigationFor(intent)
        }

        setContent {
            /*
             * initialValue 用 null 表示「设置还没读出来」。
             *
             * 这一步是必要的：DataStore 是异步的，若拿 UserSettings() 兜底，
             * 就没法区分「设置还没加载」和「加载出来是 false」，快速记录会时灵时不灵。
             */
            val loadedSettings by settingsRepository.settings
                .map<UserSettings, UserSettings?> { it }
                .collectAsStateWithLifecycle(initialValue = null)

            val settings = loadedSettings ?: UserSettings()

            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            /*
             * 系统栏（状态栏、导航栏）跟着**App 选的主题**走，而不是跟着系统深色模式走。
             *
             * 之前在 themes.xml 里用 values / values-night 两份 windowLightStatusBar 控制，
             * 那个选择依据是「系统的深色模式」—— 于是 App 内切换深浅色时，状态栏那一块
             * 不归 App 管，就停在原地不动；切到别的页面重建视图才被纠正过来。
             *
             * 这里改成显式指定，并在主题变化时重新应用，App 与系统栏就永远同步。
             * 背景一律透明：颜色由我们自己的内容画上去。
             */
            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = systemBarStyle(darkTheme),
                    navigationBarStyle = systemBarStyle(darkTheme),
                )
            }

            DaybookTheme(
                darkTheme = darkTheme,
                dynamicColor = settings.dynamicColor,
                fontScale = settings.fontScale,
            ) {
                /*
                 * 窗口底色跟着 App 主题走。
                 *
                 * themes.xml 里的 windowBackground 是按 values / values-night 选的，
                 * 也就是**按系统深色模式**——App 内选了浅色、系统却是深色时，
                 * 内容绘制之前露出的那一层（状态栏区域）会是深色，与页面颜色明显断层。
                 * 这里显式覆盖成当前主题的底色，断层就没有了。
                 *
                 * 颜色要先在组合里读出来：SideEffect 的 lambda 不是 @Composable，里面读不了 MaterialTheme。
                 */
                val windowBackgroundArgb = MaterialTheme.colorScheme.background.toArgb()
                SideEffect {
                    window.setBackgroundDrawable(ColorDrawable(windowBackgroundArgb))
                }

                val navigation by pendingNavigation.collectAsStateWithLifecycle()

                /*
                 * 快速记录：只在**本次冷启动**判断一次。
                 *
                 * 关键在 quickCaptureEvaluated —— 它在第一次拿到真实设置后就置位并再也不动。
                 * 否则用户刚在设置页打开这个开关，设置一流到这儿就会立刻把人弹进编辑器，
                 * 变成「想改设置却被扔进写日记」。开关只该影响下一次启动。
                 *
                 * 如果这次启动是组件/磁贴带上来的（navigation 非空），让它优先。
                 */
                var quickCaptureEvaluated by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(loadedSettings) {
                    val loaded = loadedSettings ?: return@LaunchedEffect
                    if (quickCaptureEvaluated) return@LaunchedEffect
                    quickCaptureEvaluated = true
                    if (navigation == null && loaded.quickCapture) {
                        pendingNavigation.value = NavigationRequest(ROUTE_EDITOR)
                    }
                }

                DaybookApp(
                    navigation = navigation,
                    onNavigationHandled = { pendingNavigation.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // App 已经开着时从磁贴/组件再进来，走这里
        pendingNavigation.value = navigationFor(intent)
    }

    private fun navigationFor(intent: Intent?): NavigationRequest? {
        if (intent == null) return null
        val entryId = intent.getStringExtra(WidgetActions.EXTRA_ENTRY_ID)
        return when {
            intent.action == WidgetActions.ACTION_NEW_ENTRY -> NavigationRequest(ROUTE_EDITOR)
            intent.action == WidgetActions.ACTION_REVIEW -> NavigationRequest(ROUTE_REVIEW)
            !entryId.isNullOrEmpty() -> NavigationRequest("$ROUTE_EDITOR?entryId=$entryId")
            else -> null
        }
    }

    private companion object {
        const val ROUTE_EDITOR = "editor"
        const val ROUTE_REVIEW = "review"
    }
}

/**
 * 系统栏样式：背景全透明（颜色由我们自己的内容画），图标颜色随主题深浅。
 */
private fun systemBarStyle(darkTheme: Boolean): SystemBarStyle = if (darkTheme) {
    SystemBarStyle.dark(Color.TRANSPARENT)
} else {
    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
}
