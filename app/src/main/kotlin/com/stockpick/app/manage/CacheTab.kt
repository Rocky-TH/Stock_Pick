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
import com.stockpick.domain.strategy.model.CacheStats
import kotlinx.coroutines.launch
import java.util.Locale

private const val MB = 1024.0 * 1024.0
private const val LABEL_FONT = 11
private const val VALUE_FONT = 15
private const val NOTE_LINE = 16

/** 交易数据缓存管理页：看覆盖/最新交易日/体积，必要时清空重抓。 */
@Composable
fun CacheTab(ctx: ManagerContext) {
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf(ctx.klines.stats()) }
    var confirming by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader(
            "交易数据缓存",
            "日线（开高低收/成交量/成交额）按代码落在本地：策略直接读缓存，跑全池不必每次重抓",
        )
        CacheStatCard(
            stats = stats,
            onRefresh = { stats = ctx.klines.stats() },
            onClear = { confirming = true },
        )
        SectionHeader(
            "覆盖建议",
            "全 A 约 5565 只；一次全池跑完即可把多数票的 90 根日线留在盘上，之后可勾「仅缓存」离线复跑",
        )
    }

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
