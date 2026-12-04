package com.stockpick.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 同步调度：注册 15 分钟周期任务 + 启动时补跑一次。
 *
 * WorkManager 的周期下限就是 15 分钟，且受 Doze/省电策略影响会被推迟；
 * 这是 Android 的既有约束，界面上的「上次同步」时间就是这个事实的呈现。
 * 想立刻更新时用 [syncNow]（缓存页按钮）走一次性任务，不受周期限制。
 */
@Singleton
class SyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun ensurePeriodic() {
        val request = PeriodicWorkRequestBuilder<MarketSyncWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(networkConstraint())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            MarketSyncWorker.NAME_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    /** 启动 / 手动同步：合并成一个一次性任务，避免连点排队。 */
    fun syncNow() {
        val request = OneTimeWorkRequestBuilder<MarketSyncWorker>()
            .setConstraints(networkConstraint())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MarketSyncWorker.NAME_ONCE,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    private fun networkConstraint(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    companion object {
        const val INTERVAL_MINUTES = 15L
    }
}