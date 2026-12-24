package com.stockpick.app.tail

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.stockpick.domain.strategy.tail.TailSchedule
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 尾盘战法的定时排程：14:30 扫描一次、次日 09:30 处置检查一次，跑完自己接着排下一次。
 *
 * 用「一次性任务 + 自续期」而不是 `PeriodicWorkRequest`：周期任务只能表达「每 N 小时」，
 * 做不到「每个交易日 14:30」；24 小时的周期还会漂移，第二天就跑到 14:47 去了。
 * 这里每次排程都按 [TailSchedule] 现算下一次的绝对时间，Worker 跑完再排下一次。
 *
 * WorkManager 仍受 Doze / 省电策略影响可能晚几分钟，所以扫描窗口留到 15:00、
 * 处置窗口留到 10:00，晚到几分钟不影响结论。
 */
@Singleton
class TailScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /** 排出下一次扫描；[scanTime] 取配置里的时点（默认 14:30）。 */
    fun scheduleScan(scanTime: String) {
        val delay = (TailSchedule.nextScanAt(System.currentTimeMillis(), scanTime) - System.currentTimeMillis())
        enqueue(TailScanWorker.NAME, buildScan(delay))
    }

    /** 排出下一次处置检查；[startTime] 取卖出窗口起点（默认 09:30）。 */
    fun scheduleExit(startTime: String) {
        val delay = (TailSchedule.nextExitAt(System.currentTimeMillis(), startTime) - System.currentTimeMillis())
        enqueue(TailExitWorker.NAME, buildExit(delay))
    }

    /** 关掉定时后撤掉两条待跑任务，避免关了开关后台还在跑。 */
    fun cancelAll() {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(TailScanWorker.NAME)
        manager.cancelUniqueWork(TailExitWorker.NAME)
    }

    private fun buildScan(delayMs: Long): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<TailScanWorker>()
            .setInitialDelay(delayMs.coerceAtLeast(MIN_DELAY_MS), TimeUnit.MILLISECONDS)
            .setConstraints(network())
            .addTag(TailScanWorker.NAME)
            .build()

    private fun buildExit(delayMs: Long): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<TailExitWorker>()
            .setInitialDelay(delayMs.coerceAtLeast(MIN_DELAY_MS), TimeUnit.MILLISECONDS)
            .setConstraints(network())
            .addTag(TailExitWorker.NAME)
            .build()

    private fun enqueue(name: String, request: OneTimeWorkRequest) {
        // REPLACE：配置改过之后重排一次，不留下两条抢同一时点的任务
        WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }

    private fun network(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    companion object {
        /** 至少延后 10 秒：太近的 initialDelay 会被立即执行，导致同一分钟重复跑。 */
        const val MIN_DELAY_MS = 10_000L
    }
}
