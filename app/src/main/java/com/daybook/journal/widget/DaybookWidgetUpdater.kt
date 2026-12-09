package com.daybook.journal.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** 系统通过这个 Receiver 触达组件。 */
class DaybookWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DaybookWidget()
}

/**
 * 组件刷新。
 *
 * 日记一写就刷，而不是按固定间隔轮询 —— 用户要求「组件不频繁刷新」，
 * 而事件驱动刷新既及时又不耗电。
 */
@Singleton
class DaybookWidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun refreshAll() {
        runCatching { DaybookWidget().updateAll(context) }
    }
}
