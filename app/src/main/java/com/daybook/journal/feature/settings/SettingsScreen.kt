package com.daybook.journal.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalConfiguration
import java.text.NumberFormat
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daybook.journal.R
import com.daybook.journal.core.ui.DaybookTopAppBar
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.data.local.entity.EntryStats
import com.daybook.journal.data.settings.ThemeMode
import com.daybook.journal.data.settings.UserSettings
import com.daybook.journal.data.settings.VoiceEngine
import com.daybook.journal.data.settings.VoiceModelTier

/** 设置：统计、外观（深浅色 / 动态取色 / 字号 / 快速记录）、数据（占用、导出）、关于。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onOpenChangelog: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = state.settings
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    // 离开设置页期间下载会继续；回来时重新核对一下模型文件是否已经下好
    LaunchedEffect(Unit) { viewModel.refreshVoiceModelState() }

    // SAF 的 CreateDocument：由用户挑位置，App 不需要任何存储权限
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let(viewModel::export) }

    // 导入用 OpenDocument 选回那个 ZIP —— 同样不需要存储权限
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) viewModel.import(uri) }

    LaunchedEffect(state.exportState) {
        when (val export = state.exportState) {
            is ExportUiState.Done -> {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.settings_export_done, export.entryCount, export.imageCount),
                )
                viewModel.consumeExportState()
            }

            is ExportUiState.Failed -> {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.settings_export_failed, export.message),
                )
                viewModel.consumeExportState()
            }

            else -> Unit
        }
    }

    LaunchedEffect(state.importState) {
        when (val import = state.importState) {
            is ImportUiState.Done -> {
                val message = if (import.skipped > 0) {
                    context.getString(R.string.settings_import_done_partial, import.entryCount, import.skipped)
                } else {
                    context.getString(R.string.settings_import_done, import.entryCount)
                }
                snackbarHostState.showSnackbar(message)
                viewModel.consumeImportState()
            }

            is ImportUiState.Failed -> {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.settings_import_failed, import.message),
                )
                viewModel.consumeImportState()
            }

            else -> Unit
        }
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            DaybookTopAppBar(
                title = { Text(stringResource(R.string.nav_settings)) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = DaybookSpacing.screenHorizontal)
                .padding(bottom = 24.dp),
        ) {
            // 统计放在最上面：打开设置第一眼就能看到自己写了多少
            StatsCard(stats = state.stats, modifier = Modifier.padding(top = 8.dp))

            SectionTitle(stringResource(R.string.settings_appearance))
            SettingsGroup {
                SettingLabel(stringResource(R.string.settings_theme))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = ThemeMode.entries.size,
                            ),
                            label = { Text(stringResource(mode.labelRes())) },
                        )
                    }
                }

                GroupDivider()

                SwitchRow(
                    title = stringResource(R.string.settings_dynamic_color),
                    subtitle = stringResource(R.string.settings_dynamic_color_desc),
                    checked = settings.dynamicColor,
                    onCheckedChange = viewModel::setDynamicColor,
                )

                GroupDivider()

                SettingLabel(stringResource(R.string.settings_font_scale))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UserSettings.FONT_SCALE_STEPS.forEach { scale ->
                        FilterChip(
                            selected = kotlin.math.abs(settings.fontScale - scale) < 0.01f,
                            onClick = { viewModel.setFontScale(scale) },
                            label = { Text(fontScaleLabel(scale)) },
                        )
                    }
                }

                GroupDivider()

                SwitchRow(
                    title = stringResource(R.string.settings_quick_capture),
                    subtitle = stringResource(R.string.settings_quick_capture_desc),
                    checked = settings.quickCapture,
                    onCheckedChange = viewModel::setQuickCapture,
                )

                GroupDivider()

                SwitchRow(
                    title = stringResource(R.string.settings_protect_pinned),
                    subtitle = stringResource(R.string.settings_protect_pinned_desc),
                    checked = settings.protectPinned,
                    onCheckedChange = viewModel::setProtectPinned,
                )
            }

            SectionTitle(stringResource(R.string.settings_data))
            SettingsGroup {
                InfoRow(
                    title = stringResource(R.string.settings_storage),
                    value = formatBytes(state.imageBytes),
                )

                GroupDivider()

                InfoRow(
                    title = stringResource(R.string.settings_privacy),
                    value = stringResource(R.string.settings_privacy_value),
                )

                GroupDivider()

                /*
                 * 导出在左、导入在右，并排一行：两者是同一件事的两个方向，
                 * 分开两行反而让人以为它们各自独立。
                 */
                Row(
                    modifier = Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = { exportLauncher.launch(viewModel.defaultExportFileName()) },
                        enabled = state.exportState != ExportUiState.Running &&
                            state.importState != ImportUiState.Running,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(
                                if (state.exportState == ExportUiState.Running) {
                                    R.string.settings_export_running
                                } else {
                                    R.string.settings_export
                                },
                            ),
                        )
                    }

                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/zip")) },
                        enabled = state.importState != ImportUiState.Running &&
                            state.exportState != ExportUiState.Running,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(
                                if (state.importState == ImportUiState.Running) {
                                    R.string.settings_import_running
                                } else {
                                    R.string.settings_import
                                },
                            ),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_export_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            /*
             * 语音模型单独成项，而不是只在「点麦克风」时才出现：
             * 几百 MB 的下载如果只藏在一个按钮后面，弹窗一关就没地方找回来了。
             */
            SectionTitle(stringResource(R.string.settings_voice))
            SettingsGroup {
                /*
                 * 先选引擎：系统语音零下载，离线 Whisper 要下模型。
                 * 默认走系统语音；没有系统识别服务的设备会自动落到离线模型。
                 */
                SettingLabel(stringResource(R.string.settings_voice_engine))
                val systemAvailable = state.voiceModel.systemAvailable
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    VoiceEngine.entries.forEachIndexed { index, engine ->
                        SegmentedButton(
                            selected = settings.voiceEngine == engine,
                            onClick = { viewModel.setVoiceEngine(engine) },
                            enabled = engine == VoiceEngine.OFFLINE || systemAvailable,
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = VoiceEngine.entries.size,
                            ),
                            label = {
                                Text(
                                    stringResource(
                                        when (engine) {
                                            VoiceEngine.SYSTEM -> R.string.settings_voice_engine_system
                                            VoiceEngine.OFFLINE -> R.string.settings_voice_engine_offline
                                        },
                                    ),
                                )
                            },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_voice_engine_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (settings.voiceEngine == VoiceEngine.SYSTEM && !systemAvailable) {
                    Text(
                        text = stringResource(R.string.settings_voice_engine_unavailable),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                // 只有真正会用到离线模型时才显示档位和下载：选了系统语音就不用被这些打扰
                if (settings.voiceEngine == VoiceEngine.OFFLINE || !systemAvailable) {
                    GroupDivider()

                    /*
                     * 档位决定了下面「识别模型」那一行用的是哪个文件、要下多少。
                     * 换档之后旧文件会被自动删掉，新档位需要重新下载 —— 这一点写在下面的说明里。
                     */
                    SettingLabel(stringResource(R.string.settings_voice_tier))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        VoiceModelTier.entries.forEachIndexed { index, tier ->
                            SegmentedButton(
                                selected = settings.voiceModelTier == tier,
                                onClick = { viewModel.setVoiceModelTier(tier) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = VoiceModelTier.entries.size,
                                ),
                                label = {
                                    Text(
                                        stringResource(
                                            when (tier) {
                                                VoiceModelTier.BASE -> R.string.settings_voice_tier_base
                                                VoiceModelTier.SMALL -> R.string.settings_voice_tier_small
                                                VoiceModelTier.LARGE -> R.string.settings_voice_tier_large
                                            },
                                        ),
                                    )
                                },
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.settings_voice_tier_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )

                    GroupDivider()

                    InfoRow(
                        title = stringResource(R.string.settings_voice_model),
                        value = when {
                            state.voiceModel.downloading && state.voiceModel.percent >= 0 ->
                                stringResource(R.string.voice_model_progress, state.voiceModel.percent)

                            state.voiceModel.downloading -> stringResource(R.string.voice_model_connecting)
                            state.voiceModel.ready -> stringResource(R.string.settings_voice_model_ready)
                            else -> stringResource(R.string.settings_voice_model_missing)
                        },
                    )
                    if (state.voiceModel.downloading) {
                        if (state.voiceModel.percent >= 0) {
                            LinearProgressIndicator(
                                progress = { state.voiceModel.percent / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                            )
                        }
                    }
                    if (!state.voiceModel.ready) {
                        OutlinedButton(
                            onClick = viewModel::downloadVoiceModel,
                            enabled = !state.voiceModel.downloading,
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            Text(stringResource(R.string.voice_model_download))
                        }
                    }
                    state.voiceModel.error?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_voice_model_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            SectionTitle(stringResource(R.string.settings_about))
            SettingsGroup {
                InfoRow(
                    title = stringResource(R.string.settings_version),
                    value = appVersion(),
                )

                GroupDivider()

                SettingLink(
                    title = stringResource(R.string.settings_changelog),
                    onClick = onOpenChangelog,
                )
            }
        }
    }
}

/**
 * 统计卡：三个数字并排。
 *
 * 数字用 headline 字号、单位小一号放在旁边 —— 一眼看到的是「我有 128 篇」，而不是「128 篇日记」这串字。
 */
@Composable
private fun StatsCard(stats: EntryStats, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatItem(
            value = format.format(stats.entryCount),
            unit = stringResource(R.string.stats_unit_entry),
            label = stringResource(R.string.stats_entries),
            modifier = Modifier.weight(1f),
        )
        StatDivider()
        StatItem(
            value = format.format(stats.totalChars),
            unit = stringResource(R.string.stats_unit_char),
            label = stringResource(R.string.stats_chars),
            modifier = Modifier.weight(1f),
        )
        StatDivider()
        StatItem(
            value = format.format(stats.activeDays),
            unit = stringResource(R.string.stats_unit_day),
            label = stringResource(R.string.stats_days),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatItem(value: String, unit: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = unit,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 3.dp, bottom = 3.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StatDivider() {
    VerticalDivider(
        modifier = Modifier.padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/**
 * 分组标题。
 *
 * 组与组之间留足 28dp，而标题到它自己的第一行只隔 6dp —— 靠这个「上远下近」的关系
 * 把层级表达清楚，比堆一圈分隔线更干净。
 */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 28.dp, bottom = 8.dp),
    )
}

/**
 * 一组设置的容器：圆角卡片，与时间线卡片同一个 `surfaceContainer` 底色。
 *
 * 之前这里是裸 Row 直接铺在页面底色上，和时间线的卡片风格对不上；
 * 加上容器之后，「外观 / 数据 / 语音 / 关于」四组各自成块，扫一眼就知道边界在哪。
 *
 * 不加阴影也不加描边 —— 和 EntryCard 一样靠色差「托」起来。
 */
@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        content = content,
    )
}

/** 组内行与行之间的细分隔线，缩进对齐文字。 */
@Composable
private fun GroupDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    )
}

@Composable
private fun SettingLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 与 SettingLink / SwitchRow 同一行高：设置页里所有行要看起来像一条线
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 可点击的条目，右侧带箭头 —— 与 InfoRow 用同一套左右边距和行高，保证视觉对齐。 */
@Composable
private fun SettingLink(title: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 14.dp),
        )
        Icon(
            painter = painterResource(R.drawable.ic_ph_caret_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun appVersion(): String {
    val context = LocalContext.current
    return remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "—"
    }
}

private fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.settings_theme_system
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
}

@Composable
private fun fontScaleLabel(scale: Float): String = when {
    scale < 1f -> stringResource(R.string.settings_font_small)
    scale == 1f -> stringResource(R.string.settings_font_normal)
    scale < 1.2f -> stringResource(R.string.settings_font_large)
    else -> stringResource(R.string.settings_font_extra_large)
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 MB"
    bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
}
