package com.stockpick.app

import android.app.Application
import android.util.Log
import com.stockpick.app.sync.SyncScheduler
import com.stockpick.app.tail.TailNotifier
import com.stockpick.app.tail.TailScheduler
import com.stockpick.app.tail.TailStore
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.adapter.custom.CustomTemplateSource
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.SourceSettings
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.QuoteTransport
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class StockPickApplication : Application() {
    @Inject
    lateinit var sourceRouter: SourceRouter

    @Inject
    lateinit var manageRepository: ManageRepository

    @Inject
    lateinit var quoteTransport: QuoteTransport

    @Inject
    lateinit var syncScheduler: SyncScheduler

    @Inject
    lateinit var tailScheduler: TailScheduler

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            val settings = loadSettings()
            sourceRouter.setExtraSources(customSources(settings))
            val pinned = settings.pinnedSourceId.takeIf { settings.mode == SourceMode.MANUAL }
            val result = sourceRouter.setSelectionOverride(settings.disabledSourceIds, pinned)
            when (result) {
                is Outcome.Success -> Log.i(TAG, "market source elected: ${result.data.primary?.sourceId}")
                is Outcome.Failure -> Log.w(TAG, "market bootstrap failed: ${result.error}")
            }
        }
        // 15 分钟周期同步 + 冷启动补跑一次：库里有的不会再抓，只有缺的/过期的才联网
        syncScheduler.ensurePeriodic()
        syncScheduler.syncNow()
        // 尾盘战法：通知通道 + 按配置排「14:30 扫描 / 次日 09:30 处置」，关掉总开关就不排
        TailNotifier.ensureChannel(this)
        applicationScope.launch {
            val config = TailStore(File(filesDir, TailStore.DIR)).loadConfig()
            if (config.autoScan) {
                tailScheduler.scheduleScan(config.scanTime)
                tailScheduler.scheduleExit(config.sellParams["卖出开始"].orEmpty().ifBlank { "09:30" })
            } else {
                tailScheduler.cancelAll()
            }
        }
    }

    private suspend fun loadSettings(): SourceSettings = when (val result = manageRepository.load()) {
        is Outcome.Success -> result.data.source
        is Outcome.Failure -> SourceSettings()
    }

    /** 把用户登记的自定义源实例化；首版固定腾讯文本协议。 */
    private fun customSources(settings: SourceSettings): List<MarketDataSource> =
        settings.customSources.map { spec ->
            CustomTemplateSource(
                transport = quoteTransport,
                descriptor = CustomTemplateSource.descriptorOf(spec.id, spec.displayName, spec.priorScore),
                urlTemplate = spec.urlTemplate,
                protocol = spec.protocol,
            )
        }

    private companion object {
        const val TAG = "StockPick"
    }
}
