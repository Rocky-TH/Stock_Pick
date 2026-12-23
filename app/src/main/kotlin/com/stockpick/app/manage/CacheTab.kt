package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.market.model.StockDbStats
import com.stockpick.domain.strategy.model.CacheStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MB = 1024.0 * 1024.0
private const val TIME_PATTERN = "MM-dd HH:mm"

/** 本地股票库的长口径说明：默认收起，点「说明」才展开。 */
private const val DB_NOTE =
    "后台每 15 分钟同步一次（WorkManager 下限，系统省电策略可能推迟）；" +
        "档案 15 分钟内、分时（盘中 60 秒 / 收盘后当天）、北向（当日已刷新）都不会重复请求。\n" +
        "分时只同步「股票池 → 保留本地数据」打开的池；关掉的池不进分时，库里已有的分时会被清掉。\n" +
        "北向只有季度持股比例：交易所 2024-08 起停止披露北向实时净买入与每日个股持股，" +
        "因此这里显示的是报告期口径，不是当日资金流；每个交易日首轮同步时刷新一次并落库。"

private const val KLINE_NOTE =
    "选股页勾「仅缓存」即完全离线跑：只读盘上已有的日线，未覆盖的票计入失败；" +
        "不勾则自动补抓，补抓完会落盘给下次用。"

/**
 * 数据管理页：本地股票库（档案/分时/北向）+ 交易数据缓存（日线）两块。
 *
 * 两块都遵循「库里有就不联网」：这里只负责看规模、触发同步、必要时清空。
 * 统计项压成一行一项，长口径说明收进「说明 ▾」，一屏就能看完全部数字。
 */
@Composable
fun CacheTab(ctx: ManagerContext) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionHeader("本地股票库", "档案、分时、北向都落 SQLite：库里有就不再请求，只补缺的和过期的")
        DbSection(ctx)
        HorizontalDivider(color = StockColors.Divider)
        SectionHeader("交易数据缓存", "日线按代码落本地，源链「腾讯 → 新浪 → 东财」逐级兜底")
        CacheSection(ctx)
        Text(
            text = "覆盖建议：全 A 约 5565 只，跑一次全池就能把多数票的 90 根日线留在盘上。",
            color = StockColors.SubText,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 本地股票库区块：规模 + 立即同步 + 清空分时。 */
@Composable
private fun DbSection(ctx: ManagerContext) {
    val scope = rememberCoroutineScope()
    var db by remember { mutableStateOf(ctx.database.dbStats()) }
    var syncing by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }

    DbStatCard(
        model = DbModel(db, syncing),
        actions = DbActions(
            onSync = { ctx.syncIn(scope, { syncing = it }, onDone = { db = ctx.database.dbStats() }) },
            onRefresh = { db = ctx.database.dbStats() },
            onClearIntraday = { confirming = true },
        ),
    )
    if (confirming) {
        ClearIntradayDialog(ctx, onDismiss = { confirming = false }, onCleared = { db = ctx.database.dbStats() })
    }
}

/** 立即同步：先给「只补缺的」提示，跑完把命中/补抓数字报出来。 */
private fun ManagerContext.syncIn(
    scope: CoroutineScope,
    onSyncing: (Boolean) -> Unit,
    onDone: () -> Unit,
) {
    onSyncing(true)
    scope.launch {
        messenger.onNotice("同步中：先读库，只补缺的部分…")
        val text = syncMessage(this@syncIn)
        onSyncing(false)
        onDone()
        messenger.onNotice(text)
    }
}

@Composable
private fun ClearIntradayDialog(ctx: ManagerContext, onDismiss: () -> Unit, onCleared: () -> Unit) {
    val scope = rememberCoroutineScope()
    ConfirmDialog(
        title = "清空分时数据",
        message = "将删除库里所有分钟级分时（档案与北向不受影响），下次打开详情会重新联网补当天分时。确定吗？",
        confirmLabel = "清空",
        onConfirm = {
            onDismiss()
            scope.launch {
                ctx.database.clearIntraday()
                onCleared()
                ctx.messenger.onNotice("分时数据已清空")
            }
        },
        onDismiss = onDismiss,
    )
}

/** 跑一轮同步并把结果压成一行提示，让用户看清「命中多少、补抓多少」。 */
private suspend fun syncMessage(ctx: ManagerContext): String {
    val report = ctx.sync.sync()
    val purge = if (report.intradayPurged > 0) "/清理 ${report.intradayPurged}" else ""
    val northbound = if (report.northboundDailyRefreshed) "当日首次刷新" else "今日已刷新"
    return "同步完成：档案补 ${report.profilesFetched} 只 · " +
        "分时命中 ${report.intradayCached}/新抓 ${report.intradayFetched}$purge（${report.intradayPools} 个池） · " +
        "北向命中 ${report.northboundCached}/新抓 ${report.northboundFetched}（$northbound） · " +
        "失败 ${report.failed}"
}

/** 日线缓存区块：覆盖、最新交易日、体积、命中率。 */
@Composable
private fun CacheSection(ctx: ManagerContext) {
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf(ctx.klines.stats()) }
    var confirming by remember { mutableStateOf(false) }

    CacheStatCard(
        stats = stats,
        onRefresh = { stats = ctx.klines.stats() },
        onClear = { confirming = true },
    )

    if (confirming) {
        ConfirmDialog(
            title = "清空交易数据缓存",
            message = "将删除本地缓存的所有日线，下次运行需要重新联网补抓（较慢，且受行情通道配额限制）。确定吗？",
            confirmLabel = "清空",
            onConfirm = {
                confirming = false
                scope.launch {
                    ctx.klines.clearCache()
                    stats = ctx.klines.stats()
                    ctx.messenger.onNotice("缓存已清空")
                }
            },
            onDismiss = { confirming = false },
        )
    }
}

/** 卡片要显示的数字 + 是否正在同步，打包成一项避免回调堆到五个参数。 */
private class DbModel(val stats: StockDbStats, val syncing: Boolean)

/** 卡片上的三个动作。 */
private class DbActions(
    val onSync: () -> Unit,
    val onRefresh: () -> Unit,
    val onClearIntraday: () -> Unit,
)

@Composable
private fun DbStatCard(model: DbModel, actions: DbActions) {
    val stats = model.stats
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            CompactStatRow("行情档案", "${stats.profiles} 只")
            CompactStatRow("全市场清单", "${stats.universe} 只")
            CompactStatRow("分时覆盖", "${stats.intradaySymbols} 只（近 5 个交易日）")
            CompactStatRow("北向持股", "${stats.northbound} 只（报告期口径）")
            CompactStatRow("数据库体积", megabyte(stats.bytes))
            CompactStatRow(
                "上次同步",
                if (stats.lastSyncAt > 0L) timeText(stats.lastSyncAt) else "本次安装后还没同步过",
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallAction(if (model.syncing) "同步中…" else "立即同步", enabled = !model.syncing) {
                    actions.onSync()
                }
                SmallAction("刷新统计") { actions.onRefresh() }
                SmallAction("清空分时") { actions.onClearIntraday() }
            }
            CollapsibleNote(DB_NOTE)
        }
    }
}

@Composable
private fun CacheStatCard(stats: CacheStats, onRefresh: () -> Unit, onClear: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            CompactStatRow("覆盖股票", "${stats.entries} 只")
            CompactStatRow("最新交易日", stats.lastDate ?: "暂无缓存")
            CompactStatRow("占用空间", megabyte(stats.bytes))
            CompactStatRow("本次命中", "${stats.hits} 次 / 未命中 ${stats.misses} 次")
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallAction("刷新统计", onClick = onRefresh)
                SmallAction("清空缓存", onClick = onClear)
            }
            CollapsibleNote(KLINE_NOTE)
        }
    }
}

/** 体积按 MB 显示：缓存上限就是几十 MB 量级。 */
private fun megabyte(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / MB)

private fun timeText(at: Long): String = SimpleDateFormat(TIME_PATTERN, Locale.CHINA).format(Date(at))
