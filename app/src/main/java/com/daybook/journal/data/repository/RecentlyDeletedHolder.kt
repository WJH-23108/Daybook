package com.daybook.journal.data.repository

import com.daybook.journal.domain.repository.JournalRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** 刚被软删除、还在撤销窗口内的日记。 */
data class PendingDeletion(
    val entryIds: List<String>,
    val deletedAt: Long,
)

/**
 * 「刚删掉的日记」的暂存处，**同时负责撤销窗口的倒计时**。
 *
 * 计时必须放在这里，而不是页面里 —— 它要**实时**走完：
 * 用户删完立刻跳去别的页面、过一会儿再回来，撤销窗口早该关了。
 * 之前在 TimelineScreen 的 LaunchedEffect 里数秒，一离开页面协程就被取消，
 * 回来又重新数一遍，于是变成「在当前界面停留三秒」而不是「删除后三秒」。
 *
 * 这个类是 @Singleton，生命周期跟进程一样长，页面进出影响不到倒计时。
 */
@Singleton
class RecentlyDeletedHolder @Inject constructor(
    private val repository: JournalRepository,
) {

    /** 跟进程同寿的作用域，就是为了让倒计时不受页面进出影响。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var expiryJob: Job? = null

    private val _pending = MutableStateFlow<PendingDeletion?>(null)
    val pending: StateFlow<PendingDeletion?> = _pending.asStateFlow()

    /**
     * 记下一批刚软删的日记并开始倒计时；到点就真正落库删除。
     *
     * 编辑器与时间线都能删日记，撤销提示只在有界面的地方弹
     * （某页删完就退出了，提示得由下一个页面接住），所以状态放这里交接。
     */
    fun mark(entryIds: List<String>) {
        if (entryIds.isEmpty()) return
        _pending.value = PendingDeletion(entryIds = entryIds, deletedAt = System.currentTimeMillis())

        expiryJob?.cancel()
        expiryJob = scope.launch {
            delay(UNDO_WINDOW_MS)

            /*
             * 到点前再确认一次「这一批还在等撤销」。
             *
             * 撤销刚好卡在 3 秒边界上时，cancel() 可能拦不住已经开始执行的这一帧 ——
             * 那时 pending 已经被换掉或清空，再删就是把用户刚救回来的日记又删了。
             */
            if (_pending.value?.entryIds != entryIds) return@launch

            entryIds.forEach { runCatching { repository.purgeEntry(it) } }
            _pending.value = null
        }
    }

    /**
     * 撤销：把这几篇恢复回来，并停掉倒计时。
     *
     * 顺序是这次修复的核心，**不能反**：
     *
     *   1. 先把恢复任务发到自己的 scope 上（独立于页面协程，取消不了）
     *   2. 再清空 pending —— 清空会让 `TimelineScreen` 里以它为 key 的
     *      `LaunchedEffect` 重启、Snackbar 消失，也会让 [mark] 里待执行的 purge
     *      因为「pending 已经不是这一批」而主动放弃
     *
     * 反过来（先清空、再 launch）时，清空引起的重组会抢在 launch 前面，
     * 恢复任务可能还没被调度就被丢掉 —— 表现就是「点了撤销、条子消失、日记却没回来」。
     * 而如果清空放在协程内部（等恢复完再清），那 3 秒边界上的 purge 仍会照删不误。
     */
    fun restore(entryIds: List<String>) {
        expiryJob?.cancel()
        expiryJob = null

        scope.launch {
            entryIds.forEach { runCatching { repository.restoreEntry(it) } }
        }

        _pending.value = null
    }

    /** 丢弃这个窗口（不恢复、也不等它到点）。 */
    fun clear() {
        expiryJob?.cancel()
        _pending.value = null
    }

    companion object {
        /** 撤销窗口长度。 */
        const val UNDO_WINDOW_MS = 3_000L
    }
}
