package com.stockpick.app.manage

import com.stockpick.app.backtest.PoolBacktestStore
import com.stockpick.app.backtest.PoolBacktester
import com.stockpick.app.storage.StockDatabase
import com.stockpick.app.sync.MarketSyncService
import com.stockpick.app.sync.SyncScheduler
import com.stockpick.app.tail.TailUiDeps
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.adapter.custom.CustomTemplateSource
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.SourceSettings
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.StockProfileSource
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.strategy.spi.KlineSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 提示通道：错误走红色，保存成功走普通色，避免"已保存"也显示成报错。 */
class Messenger(val onError: (String?) -> Unit, val onNotice: (String?) -> Unit)

/** 管理页的共享依赖：仓储、路由器、传输层、成分清单、行情档案、凭证存储、日线缓存、本地库与同步，以及提示回调。 */
@Suppress("LongParameterList") // 这些都是管理页直接使用的门面，拆包只会增加一层转发
class ManagerContext(
    val repository: ManageRepository,
    val router: SourceRouter,
    val transport: QuoteTransport,
    val universe: StockUniverse,
    val profiles: StockProfileSource,
    val credentials: XueqiuCookieStore,
    val klines: KlineSource,
    val database: StockDatabase,
    val sync: MarketSyncService,
    val scheduler: SyncScheduler,
    val messenger: Messenger,
    /** 池级历史回测：真实日线（本地库优先）+ 该池绑定的策略。 */
    val backtester: PoolBacktester = PoolBacktester(klines),
    /** 每池最近一次回测结论，进池即可回显。 */
    val backtests: PoolBacktestStore? = null,
    /**
     * 尾盘战法的配置 + 排程入口：「策略管理」页里要能开关定时、改四组参数，
     * 与选股页共用同一份 `files/tail/tail-config.json`，两处改完立即一致。
     */
    val tail: TailUiDeps? = null,
)

/** 执行一次管理写操作：成功则把数据源配置同步给路由器，失败只提示不动状态。 */
fun ManagerContext.run(scope: CoroutineScope, action: suspend () -> Outcome<ManageSnapshot>) {
    scope.launch {
        when (val result = action()) {
            is Outcome.Failure -> messenger.onError("操作失败：${result.error}")
            is Outcome.Success -> {
                messenger.onError(null)
                syncSources(result.data.source)
            }
        }
    }
}

/** 把禁用集合、钉选源、自定义源一次性灌给路由器，立即重算选源。 */
suspend fun ManagerContext.syncSources(settings: SourceSettings) {
    val extras = settings.customSources.map { spec ->
        CustomTemplateSource(
            transport = transport,
            descriptor = CustomTemplateSource.descriptorOf(spec.id, spec.displayName, spec.priorScore),
            urlTemplate = spec.urlTemplate,
            protocol = spec.protocol,
        )
    }
    router.setExtraSources(extras)
    val pinned = settings.pinnedSourceId.takeIf { settings.mode == SourceMode.MANUAL }
    router.setSelectionOverride(settings.disabledSourceIds, pinned)
}

/** 凭证变化后重算选源（例如刚录入雪球 Cookie，源从"未就绪"变为可参与）。 */
suspend fun ManagerContext.reselect() {
    syncSources(repository.state.value.source)
}
