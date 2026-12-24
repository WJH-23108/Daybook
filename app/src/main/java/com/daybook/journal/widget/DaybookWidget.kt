package com.daybook.journal.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.daybook.journal.MainActivity
import com.daybook.journal.R
import com.daybook.journal.core.designsystem.LightColors
import com.daybook.journal.core.designsystem.DarkColors
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.core.util.LocalImages
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/** 组件跳转用的 action，MainActivity 会把它翻译成路由。 */
object WidgetActions {
    const val ACTION_NEW_ENTRY = "com.daybook.journal.action.NEW_ENTRY"
    const val ACTION_REVIEW = "com.daybook.journal.action.REVIEW"
    const val EXTRA_ENTRY_ID = "com.daybook.journal.extra.ENTRY_ID"
}

/** 从 Application 组件里取仓库 —— Glance 组件不是 Activity，拿不到 @Inject。 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun journalRepository(): JournalRepository
}

/**
 * 桌面组件：显示最新一篇日记的摘要、心情与缩略图，并带「新建 / 回顾」两个按钮。
 *
 * 只提供 2x2 与 4x2 两种响应式布局（横竖都可拉，但默认给这两档）。
 */
class DaybookWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(COMPACT_SIZE, WIDE_SIZE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repository = EntryPointAccessors
            .fromApplication(context, WidgetEntryPoint::class.java)
            .journalRepository()

        val entry = runCatching { repository.latestEntry() }.getOrNull()
        val detail = entry?.let { runCatching { repository.getDetail(it.id) }.getOrNull() }
        val thumbnail = detail?.let { loadThumbnail(context, it) }

        provideContent {
            // 新系统沿用壁纸配色，旧系统在渲染时按深浅模式选择暖纸色。
            GlanceTheme {
                val size = LocalSize.current
                val isWide = size.width >= WIDE_SIZE.width
                WidgetContent(entry = entry, thumbnail = thumbnail, isWide = isWide)
            }
        }
    }

    private fun loadThumbnail(context: Context, detail: EntryDetail): Bitmap? {
        val imageBlock = detail.blocks.filterIsInstance<EntryBlock.Image>().firstOrNull() ?: return null
        val image = detail.images[imageBlock.imageId] ?: return null
        val file = LocalImages.file(context, image.thumbName)
        if (!file.exists()) return null
        // 缩略图只有 256px，直接解码，不进 Bitmap 池
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    companion object {
        val COMPACT_SIZE = DpSize(110.dp, 110.dp)
        val WIDE_SIZE = DpSize(250.dp, 110.dp)
    }
}

@Composable
private fun WidgetContent(
    entry: JournalEntry?,
    thumbnail: Bitmap?,
    isWide: Boolean,
) {
    val context = androidx.glance.LocalContext.current
    val colors = widgetColors()
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(20.dp)
            .background(colors.surface)
            .padding(14.dp)
            .clickable(actionStartActivity(latestEntryIntent(context, entry))),
    ) {
        if (entry == null) {
            Text(
                text = context.getString(R.string.widget_empty_title),
                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 13.sp),
                modifier = GlanceModifier.defaultWeight(),
            )
            Row(GlanceModifier.fillMaxWidth()) {
                Spacer(GlanceModifier.defaultWeight())
                WidgetButton(
                    label = context.getString(R.string.widget_empty_action),
                    intent = newEntryIntent(context),
                    emphasized = true,
                )
            }
            return@Column
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            entry.moodGlyph()?.let { glyph ->
                Text(
                    text = "$glyph ",
                    style = TextStyle(color = colors.onSurface, fontSize = 14.sp),
                )
            }
            Text(
                text = DayKeys.formatShort(entry.dayKey),
                style = TextStyle(
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }

        val photoOnly = entry.plainText.isBlank() && thumbnail != null
        Text(
            text = if (photoOnly) context.getString(R.string.widget_image_only)
            else entry.summary(if (isWide) 120 else 60),
            style = TextStyle(
                color = if (photoOnly) colors.onSurfaceVariant else colors.onSurface,
                fontSize = 13.sp,
            ),
            maxLines = if (isWide) 3 else 2,
            modifier = GlanceModifier
                .padding(top = 6.dp)
                .defaultWeight(),
        )

        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (thumbnail != null) {
                Image(
                    provider = ImageProvider(thumbnail),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = GlanceModifier
                        .size(if (isWide) 36.dp else 30.dp)
                        .cornerRadius(8.dp),
                )
            }
            Spacer(GlanceModifier.defaultWeight())
            if (isWide) {
                WidgetButton(
                    label = context.getString(R.string.widget_new_entry),
                    intent = newEntryIntent(context),
                    emphasized = true,
                )
                WidgetButton(
                    label = context.getString(R.string.widget_review),
                    intent = reviewIntent(context),
                    emphasized = false,
                    modifier = GlanceModifier.padding(start = 6.dp),
                )
            } else {
                WidgetButton(
                    label = "＋",
                    intent = newEntryIntent(context),
                    emphasized = true,
                )
            }
        }
    }
}

/**
 * Glance 的 Button 在窄组件里会挤压布局，这里用带背景的 Text 自己拼一个，
 * 顺便统一两个按钮的样式。
 */
@Composable
private fun WidgetButton(
    label: String,
    intent: Intent,
    emphasized: Boolean,
    modifier: GlanceModifier = GlanceModifier,
) {
    val colors = widgetColors()
    Text(
        text = label,
        style = TextStyle(
            color = if (emphasized) {
                colors.onPrimary
            } else {
                colors.onSecondaryContainer
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        ),
        modifier = modifier
            .cornerRadius(10.dp)
            .background(
                if (emphasized) {
                    colors.primary
                } else {
                    colors.secondaryContainer
                },
            )
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .clickable(actionStartActivity(intent)),
    )
}

private val paperColors = WidgetColors(
    surface = ColorProvider(day = LightColors.surface, night = DarkColors.surface),
    onSurface = ColorProvider(day = LightColors.onSurface, night = DarkColors.onSurface),
    onSurfaceVariant = ColorProvider(day = LightColors.onSurfaceVariant, night = DarkColors.onSurfaceVariant),
    primary = ColorProvider(day = LightColors.primary, night = DarkColors.primary),
    onPrimary = ColorProvider(day = LightColors.onPrimary, night = DarkColors.onPrimary),
    secondaryContainer = ColorProvider(day = LightColors.secondaryContainer, night = DarkColors.secondaryContainer),
    onSecondaryContainer = ColorProvider(day = LightColors.onSecondaryContainer, night = DarkColors.onSecondaryContainer),
)

private data class WidgetColors(
    val surface: androidx.glance.unit.ColorProvider,
    val onSurface: androidx.glance.unit.ColorProvider,
    val onSurfaceVariant: androidx.glance.unit.ColorProvider,
    val primary: androidx.glance.unit.ColorProvider,
    val onPrimary: androidx.glance.unit.ColorProvider,
    val secondaryContainer: androidx.glance.unit.ColorProvider,
    val onSecondaryContainer: androidx.glance.unit.ColorProvider,
)

@Composable
private fun widgetColors(): WidgetColors {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return paperColors
    val colors = GlanceTheme.colors
    return WidgetColors(
        colors.surface, colors.onSurface, colors.onSurfaceVariant, colors.primary,
        colors.onPrimary, colors.secondaryContainer, colors.onSecondaryContainer,
    )
}

private fun baseIntent(context: Context) = Intent(context, MainActivity::class.java).apply {
    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
}

private fun newEntryIntent(context: Context): Intent =
    baseIntent(context).setAction(WidgetActions.ACTION_NEW_ENTRY)

private fun reviewIntent(context: Context): Intent =
    baseIntent(context).setAction(WidgetActions.ACTION_REVIEW)

/** 点整张卡片：有新日记就打开它，没有就走新建。 */
private fun latestEntryIntent(context: Context, entry: JournalEntry?): Intent =
    if (entry == null) {
        newEntryIntent(context)
    } else {
        baseIntent(context).putExtra(WidgetActions.EXTRA_ENTRY_ID, entry.id)
    }
