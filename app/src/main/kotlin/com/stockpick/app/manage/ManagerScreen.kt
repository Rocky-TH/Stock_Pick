package com.stockpick.app.manage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import kotlinx.coroutines.delay

enum class ManageTab(val label: String) {
    SOURCE("数据源"),
    POOL("股票池"),
    STRATEGY("策略"),
    CACHE("缓存"),
}

/** 提示自动消失，避免"已保存"字样一直挂在页面上。 */
private const val NOTICE_MILLIS = 4000L
private const val TITLE_FONT = 14
private const val TAB_FONT = 13
private const val TAB_UNDERLINE_WIDTH = 20
private const val TAB_UNDERLINE_HEIGHT = 2
private const val THIN_DIVIDER = 0.5

/**
 * 管理页的入参：依赖、默认页签与返回回调。尾盘战法在策略页里自带扫描与结果弹窗，不再跨页跳转。
 *
 * [openTailResults] 是通知点开的直达标记：进页面就直接弹「尾盘扫描结果」，
 * 弹窗打开后调 [onTailResultsShown] 把标记清零，免得切页签又弹一次。
 */
class ManagerRoute(
    val ctx: ManagerContext,
    val initialTab: ManageTab,
    val onBack: () -> Unit,
    val openTailResults: Boolean = false,
    val onTailResultsShown: () -> Unit = {},
)

/** 管理中心：同花顺式外壳（返回 + 标题 + 下划线页签），三块配置在一个页面内切换，写完立即同步给路由。 */
@Suppress("LongMethod") // 页面骨架：标题、页签、两行提示、分隔线与内容挂载，属于同一个作用域
@Composable
fun ManagerScreen(route: ManagerRoute, modifier: Modifier = Modifier) {
    val ctx = route.ctx
    val snapshot by ctx.repository.state.collectAsState()
    val scope = rememberCoroutineScope()
    var tab by remember(route.initialTab) { mutableStateOf(route.initialTab) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val bound = remember(ctx) {
        ManagerContext(
            repository = ctx.repository,
            router = ctx.router,
            transport = ctx.transport,
            universe = ctx.universe,
            profiles = ctx.profiles,
            credentials = ctx.credentials,
            klines = ctx.klines,
            database = ctx.database,
            sync = ctx.sync,
            scheduler = ctx.scheduler,
            messenger = Messenger(onError = { error = it }, onNotice = { notice = it }),
            backtester = ctx.backtester,
            backtests = ctx.backtests,
            tail = ctx.tail,
        )
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MILLIS)
            notice = null
        }
    }
    Column(modifier = modifier.fillMaxSize().background(StockColors.Background)) {
        BackBar(route.onBack)
        TabStrip(tab) { tab = it }
        HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
            error?.let { Text(it, fontSize = 11.sp, color = StockColors.Accent) }
            notice?.let {
                Text(
                    text = it,
                    fontSize = 11.sp,
                    color = StockColors.Accent,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            Box(modifier = Modifier.fillMaxSize()) {
                when (tab) {
                    ManageTab.SOURCE -> SourceTab(bound, snapshot)
                    ManageTab.POOL -> PoolTab(bound, snapshot, scope)
                    ManageTab.STRATEGY -> StrategyTab(
                        ctx = bound,
                        snapshot = snapshot,
                        openTailResults = route.openTailResults,
                        onTailResultsShown = route.onTailResultsShown,
                    )
                    ManageTab.CACHE -> CacheTab(bound)
                }
            }
        }
    }
}

/** 返回条压到 6dp 内边距：管理页里内容才是主角，标题行只占一条窄带。 */
@Composable
private fun BackBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹ 返回",
            color = StockColors.SubText,
            fontSize = TAB_FONT.sp,
            modifier = Modifier.clickable(onClick = onBack).padding(end = 8.dp),
        )
        Text("管理中心", color = StockColors.Text, fontSize = TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 下划线页签，选中红字 + 红条，与底部 tab 保持同一套视觉。 */
@Composable
private fun TabStrip(selected: ManageTab, onSelect: (ManageTab) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(StockColors.Card),
        horizontalArrangement = Arrangement.Start,
    ) {
        ManageTab.entries.forEach { entry ->
            val active = entry == selected
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onSelect(entry) }.padding(horizontal = 14.dp, vertical = 5.dp),
            ) {
                Text(
                    text = entry.label,
                    color = if (active) StockColors.Accent else StockColors.SubText,
                    fontSize = TAB_FONT.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
                Text(
                    text = " ",
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(width = TAB_UNDERLINE_WIDTH.dp, height = TAB_UNDERLINE_HEIGHT.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(if (active) StockColors.Accent else Color.Transparent),
                    fontSize = 1.sp,
                )
            }
        }
    }
}
