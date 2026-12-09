package com.daybook.journal.tile

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.daybook.journal.MainActivity
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.domain.repository.JournalRepository
import com.daybook.journal.widget.WidgetActions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 快捷设置磁贴：一键开始写今天的日记。
 *
 * 磁贴**不能**直接做输入 —— 平台上它只是一个开关/按钮，
 * 所以这里只负责「跳转到编辑器并聚焦输入」，复杂输入交给 Activity。
 *
 * 副标题顺带回答「今天写了没」，不用打开 App 就能看到。
 */
@AndroidEntryPoint
class NewEntryTileService : TileService() {

    @Inject
    lateinit var journalRepository: JournalRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    /** 点击：直接把用户送进「新建日记」页面。 */
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            action = WidgetActions.ACTION_NEW_ENTRY
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapseCompat(intent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun startActivityAndCollapseCompat(intent: Intent) {
        val pendingIntent = android.app.PendingIntent.getActivity(
            this,
            0,
            intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        startActivityAndCollapse(pendingIntent)
    }

    private fun refreshTile() {
        val dayKey = DayKeys.of(System.currentTimeMillis())
        scope.launch {
            val writtenToday = runCatching { journalRepository.hasEntryOnDay(dayKey) }.getOrDefault(false)
            val tile = qsTile ?: return@launch
            tile.state = Tile.STATE_INACTIVE
            // 「今天已写」用副标题表达，而不是把磁贴变成开关 —— 它的行为始终是「去写」
            tile.subtitle = if (writtenToday) getString(com.daybook.journal.R.string.tile_written_today) else null
            tile.updateTile()
        }
    }
}
