package com.daybook.journal

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.daybook.journal.core.util.writeCrashLog
import com.daybook.journal.domain.repository.JournalRepository
import com.daybook.journal.widget.DaybookWidgetUpdater
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class DaybookApplication : Application(), ImageLoaderFactory {

    @Inject
    lateinit var journalRepository: JournalRepository

    @Inject
    lateinit var widgetUpdater: DaybookWidgetUpdater

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        observeForWidgetRefresh()
    }

    /**
     * 把未捕获异常的堆栈写到私有目录，重开 App 后能在设置里看到。
     *
     * 装的包开了 R8，用户手机上闪退时既看不到堆栈也连不上电脑，
     * 不留这一份就完全没法定位。
     */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            writeCrashLog(this, thread, error)
            // 交回原来的处理器，系统的「应用已停止」对话框照常弹
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * 图片加载器的缓存策略。
     *
     * 默认值（内存缓存占可用内存 25%、磁盘缓存 250MB）是给「图片社交」类应用定的。
     * 这里的图片全部是本地私有目录里的小图，而且顺手都存了 256px 缩略图：
     *
     *   · 内存池缩到 20% —— 池子越大，GC 每次扫过的区域越大，反而更容易在滚动时掉帧；
     *   · 磁盘缓存压到 64MB —— 本地文件本来就在磁盘上，Coil 这层磁盘缓存只是「解码结果」
     *     的复用，不需要按原图容量预留；
     *   · 关掉淡入 —— 列表滚动时每张新出现的图少一帧合成。
     *
     * 一句话：这里要的不是「缓存得多」，是「缓存得刚好，且不拖累 GC」。
     */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(MEMORY_CACHE_PERCENT)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil-images"))
                    .maxSizeBytes(DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(false)
            .build()

    /**
     * 数据变了就刷桌面组件。
     *
     * 这里有两道闸门，都不是可有可无的：
     *
     * **先只看最新一篇** —— 组件显示的无非是它的摘要、心情和缩略图。之前是整条时间线
     * 一变就刷，而编辑器自动保存每 400ms 写一次库，等于打字时不停地把刷新排进队列。
     *
     * **再拉长去抖到 1.5 秒** —— `updateAll` 是跨进程的：每次调用都意味着组件重绘加一次
     * IPC。这是「打字掉帧」里最容易被忽略的一笔账，因为它发生在别的进程，本地看不出是谁干的。
     *
     * 两道闸门之后，只有「最新一篇真的变了」才会刷，而且最多 1.5 秒一次。
     */
    @OptIn(FlowPreview::class)
    private fun observeForWidgetRefresh() {
        appScope.launch {
            /*
             * 先让启动跑完。
             *
             * 冷启动那几百毫秒里，主界面自己也在打第一批数据库查询；这条组件刷新订阅
             * 如果同时开工，就是两拨查询抢同一个 IO 线程池 —— 用户看到的正是「开屏卡一下」。
             * 晚两秒开始，组件的内容又不会变旧。
             */
            delay(WIDGET_REFRESH_START_DELAY_MS)

            journalRepository.observeTimeline()
                .map { entries -> entries.firstOrNull() }
                .distinctUntilChanged()
                .debounce(WIDGET_REFRESH_DEBOUNCE_MS)
                .collect { widgetUpdater.refreshAll() }
        }
    }

    private companion object {
        const val WIDGET_REFRESH_START_DELAY_MS = 2_000L
        const val WIDGET_REFRESH_DEBOUNCE_MS = 1_500L

        /** 内存缓存占可用内存的比例（Coil 默认 0.25）。 */
        const val MEMORY_CACHE_PERCENT = 0.20

        /** 解码结果磁盘缓存上限（Coil 默认 250MB）。 */
        const val DISK_CACHE_BYTES = 64L * 1024 * 1024
    }
}
