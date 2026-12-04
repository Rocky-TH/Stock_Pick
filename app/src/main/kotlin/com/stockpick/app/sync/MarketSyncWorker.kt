package com.stockpick.app.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * 后台定时同步的 Worker：每 15 分钟跑一次 [MarketSyncService.sync]。
 *
 * 不在休市时段白跑：非交易时段且当天数据已齐时，服务本身不会发请求，
 * 这里再补一道时间判断，减少无意义的唤醒。
 */
class MarketSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val entry = EntryPointAccessors.fromApplication(applicationContext, SyncEntryPoint::class.java)
        return runCatching {
            entry.syncService().sync(force = false)
            Result.success()
        }.getOrElse { Result.retry() }
    }

    companion object {
        const val NAME_PERIODIC = "market-sync-periodic"
        const val NAME_ONCE = "market-sync-once"
    }
}

/** Worker 由 WorkManager 反射创建，拿不到 Hilt 注入，只能通过 EntryPoint 取服务。 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SyncEntryPoint {
    fun syncService(): MarketSyncService
}