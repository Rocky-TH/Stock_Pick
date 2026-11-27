package com.stockpick.app.manage

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.adapter.custom.CustomTemplateSource
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.SourceSettings
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.QuoteTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 管理页的共享依赖：仓储、路由器、传输层，以及错误提示回调。 */
class ManagerContext(
    val repository: ManageRepository,
    val router: SourceRouter,
    val transport: QuoteTransport,
    val onMessage: (String?) -> Unit,
)

/** 执行一次管理写操作：成功则把数据源配置同步给路由器，失败只提示不动状态。 */
fun ManagerContext.run(scope: CoroutineScope, action: suspend () -> Outcome<ManageSnapshot>) {
    scope.launch {
        when (val result = action()) {
            is Outcome.Failure -> onMessage("操作失败：${result.error}")
            is Outcome.Success -> {
                onMessage(null)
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
        )
    }
    router.setExtraSources(extras)
    val pinned = settings.pinnedSourceId.takeIf { settings.mode == SourceMode.MANUAL }
    router.setSelectionOverride(settings.disabledSourceIds, pinned)
}
