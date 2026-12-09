package com.daybook.journal.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
            // 用 Glance 的默认 M3 配色：组件跟随系统深浅色，不自造一套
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

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(20.dp)
            .background(GlanceTheme.colors.surface)
            .padding(14.dp)
            .clickable(actionStartActivity(latestEntryIntent(context, entry))),
    ) {
        if (entry == null) {
            Text(
                text = context.getString(R.string.widget_empty_title),
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                modifier = GlanceModifier.defaultWeight(),
            )
            WidgetButton(
                label = context.getString(R.string.widget_empty_action),
                intent = newEntryIntent(context),
                emphasized = true,
            )
            return@Column
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            entry.moodGlyph()?.let { glyph ->
                Text(
                    text = "$glyph ",
                    style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp),
                )
            }
            Text(
                text = DayKeys.formatShort(entry.dayKey),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }

        Text(
            text = entry.summary(if (isWide) 120 else 60),
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp),
            maxLines = if (isWide) 3 else 2,
            modifier = GlanceModifier
                .padding(top = 6.dp)
                .defaultWeight(),
        )

        Row(
            modifier = GlanceModifier.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (thumbnail != null) {
                Image(
                    provider = ImageProvider(thumbnail),
                    contentDescription = null,
                    modifier = GlanceModifier
                        .size(if (isWide) 44.dp else 36.dp)
                        .cornerRadius(8.dp),
                )
            }
            if (isWide) {
                WidgetButton(
                    label = context.getString(R.string.widget_new_entry),
                    intent = newEntryIntent(context),
                    emphasized = true,
                    modifier = GlanceModifier.padding(start = 8.dp),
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
                    modifier = GlanceModifier.padding(start = 8.dp),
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
    Text(
        text = label,
        style = TextStyle(
            color = if (emphasized) {
                GlanceTheme.colors.onPrimary
            } else {
                GlanceTheme.colors.onSecondaryContainer
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        ),
        modifier = modifier
            .cornerRadius(10.dp)
            .background(
                if (emphasized) {
                    GlanceTheme.colors.primary
                } else {
                    GlanceTheme.colors.secondaryContainer
                },
            )
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .clickable(actionStartActivity(intent)),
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
