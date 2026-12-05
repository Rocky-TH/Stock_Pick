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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
private const val LABEL_FONT = 11
private const val VALUE_FONT = 15
private const val NOTE_LINE = 16
private const val TIME_PATTERN = "MM-dd HH:mm"

/**
 * 数据管理页：本地股票库（档案/分时/北向）+ 交易数据缓存（日线）两块。
 *
 * 两块都遵循「库里有就不联网」：这里只负责看规模、触发同步、必要时清空。
 */
@Composable
fun CacheTab(ctx: ManagerContext) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader(
            "本地股票库",
            "档案、分时、北向持股都落在 SQLite：库里有就不再请求，只补缺的和过期的；" +
                "股票池关掉「保留本地数据」后，该池成分股的分时只在详情页临时抓、不入库",
        )
        DbSection(ctx)
        SectionHeader(
            "交易数据缓存",
            "日线按代码落在本地，源链「腾讯 → 新浪 → 东财」：前一家取不到自动换下一家，都失败才用盘上旧数据",
        )
        CacheSection(ctx)
        SectionHeader(
            "覆盖建议",
            "全 A 约 5565 只；一次全池跑完即可把多数票的 90 根日线留在盘上，之后可勾「仅缓存」离线复跑",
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
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRow("行情档案", "${stats.profiles} 只")
            StatRow("全市场清单", "${stats.universe} 只")
            StatRow("分时覆盖", "${stats.intradaySymbols} 只（近 5 个交易日）")
            StatRow("北向持股", "${stats.northbound} 只（报告期口径 · 每日刷新）")
            StatRow("数据库体积", megabyte(stats.bytes))
            StatRow(
                "上次同步",
                if (stats.lastSyncAt > 0L) timeText(stats.lastSyncAt) else "本次安装后还没同步过",
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = actions.onSync, enabled = !model.syncing) {
                    Text(if (model.syncing) "同步中…" else "立即同步", fontSize = LABEL_FONT.sp)
                }
                TextButton(onClick = actions.onRefresh) { Text("刷新统计", fontSize = LABEL_FONT.sp) }
                TextButton(onClick = actions.onClearIntraday) { Text("清空分时", fontSize = LABEL_FONT.sp) }
            }
            Text(
                text = "后台每 15 分钟同步一次（WorkManager 下限，且受系统省电策略影响会推迟）；" +
                    "档案 15 分钟内、分时（盘中 60 秒 / 收盘后当天）、北向（当日已刷新）都不会重复请求。\n" +
                    "分时只同步「股票池 → 保留本地数据」打开的池；关掉的池不进分时，库里已有的分时会被清掉。\n" +
                    "北向只有季度持股比例：交易所 2024-08 起停止披露北向实时净买入与每日个股持股，" +
                    "因此这里显示的是报告期口径，不是当日资金流；数据每个交易日首轮同步时刷新一次并落库。",
                color = StockColors.SubText,
                fontSize = LABEL_FONT.sp,
                lineHeight = NOTE_LINE.sp,
            )
        }
    }
}

@Composable
private fun CacheStatCard(stats: CacheStats, onRefresh: () -> Unit, onClear: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRow("覆盖股票", "${stats.entries} 只")
            StatRow("最新交易日", stats.lastDate ?: "暂无缓存")
            StatRow("占用空间", megabyte(stats.bytes))
            StatRow("本次命中", "${stats.hits} 次 / 未命中 ${stats.misses} 次")
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onRefresh) { Text("刷新统计", fontSize = LABEL_FONT.sp) }
                TextButton(onClick = onClear) { Text("清空缓存", fontSize = LABEL_FONT.sp) }
            }
            Text(
                text = "选股页勾「仅缓存」即完全离线跑：只读盘上已有的日线，未覆盖的票计入失败；" +
                    "不勾则自动补抓，补抓完会落盘给下次用。",
                color = StockColors.SubText,
                fontSize = LABEL_FONT.sp,
                lineHeight = NOTE_LINE.sp,
            )
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = StockColors.SubText, fontSize = LABEL_FONT.sp, modifier = Modifier.weight(1f))
        Text(value, color = StockColors.Text, fontSize = VALUE_FONT.sp)
    }
}

/** 体积按 MB 显示：缓存上限就是几十 MB 量级。 */
private fun megabyte(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / MB)

private fun timeText(at: Long): String = SimpleDateFormat(TIME_PATTERN, Locale.CHINA).format(Date(at))