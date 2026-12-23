package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.manage.ManageTab
import com.stockpick.app.strategy.RunRecord
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TITLE_FONT = 20
private const val ROW_TITLE_FONT = 14
private const val LABEL_FONT = 11
private const val STAT_FONT = 15
private const val STAT_LABEL_FONT = 9
private const val CORNER = 8
private const val THIN_DIVIDER = 0.5
private const val CELL_WEIGHT = 1f
private const val CELL_GAP = 4

/** 个人中心上的入口回调；用对象打包，避免七个参数堆在一个签名里。 */
internal class ProfileActions(
    val onHoldings: () -> Unit,
    val onManager: (ManageTab) -> Unit,
    val onInspect: () -> Unit,
    val onUpdate: () -> Unit,
)

/** 页面选项：是否 debug 包、各入口回调，以及启动静默检查发现的新版本。 */
internal class ProfileOptions(
    val debug: Boolean,
    val actions: ProfileActions,
    val updateBadge: String? = null,
)

/** 个人中心：一眼看清"几个池、几笔仓、几条策略、几个源"，再点进各管理页。 */
@Composable
internal fun ProfileScreen(snapshot: ManageSnapshot, lastRun: RunRecord?, options: ProfileOptions) {
    val enabledStrategies = snapshot.strategies.count { it.enabled }
    val sourceCount = SOURCE_COUNT + snapshot.source.customSources.size - snapshot.source.disabledSourceIds.size
    val customSymbols = snapshot.pools.firstOrNull { it.kind == PoolKind.CUSTOM }?.symbols?.size ?: 0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .background(StockColors.Background),
    ) {
        Text(
            text = "我的",
            color = StockColors.Text,
            fontSize = TITLE_FONT.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        StatGrid(
            listOf(
                "持仓" to "${snapshot.holdings.size}",
                "自选" to "$customSymbols",
                "启用策略" to "$enabledStrategies/${snapshot.strategies.size}",
                "可用数据源" to "$sourceCount",
            ),
        )
        SectionLabel("最近运行")
        LastRunCard(lastRun)
        SectionLabel("管理")
        MenuSection(snapshot, options)
        Disclaimer()
    }
}

/** 页脚口径：本程序只做选股与评分，不接交易通道。 */
@Composable
private fun Disclaimer() {
    Text(
        text = "本程序只做选股与评分，不提供任何交易功能；结果仅供参考，不构成投资建议。",
        color = StockColors.SubText,
        fontSize = LABEL_FONT.sp,
        lineHeight = DISCLAIMER_LINE.sp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = LABEL_FONT.sp,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun MenuSection(snapshot: ManageSnapshot, options: ProfileOptions) {
    Column(modifier = Modifier.fillMaxWidth().background(StockColors.Card)) {
        MenuRow("持仓管理", "真实成本参与止损止盈判定", options.actions.onHoldings)
        MenuRow("数据源", "自动打分 / 手动钉选 / 自定义源", { options.actions.onManager(ManageTab.SOURCE) })
        MenuRow("股票池", "自建股票池，支持搜索与条件筛选添加", { options.actions.onManager(ManageTab.POOL) })
        MenuRow("策略参数", "选股 / 条件筛选 / 打分权重 / 买入 / 卖出", { options.actions.onManager(ManageTab.STRATEGY) })
        MenuRow("交易缓存", "日线落盘，策略离线也能跑整池", { options.actions.onManager(ManageTab.CACHE) })
        val badge = options.updateBadge
        MenuRow(
            title = "软件升级",
            subtitle = badge?.let { "发现新版本 $it，点开查看" } ?: "覆盖安装新版本，池、策略与本地库保留",
            onClick = options.actions.onUpdate,
            highlight = badge != null,
        )
        if (options.debug) MenuRow("行情自检", "选源结果、各源分数与报价明细", options.actions.onInspect)
        Text(
            text = "持仓 ${snapshot.holdings.size} 笔 · 策略 ${snapshot.strategies.size} 条 · 池 ${snapshot.pools.size} 个",
            color = StockColors.SubText,
            fontSize = LABEL_FONT.sp,
            modifier = Modifier.padding(16.dp),
        )
    }
}

private const val SOURCE_COUNT = 4
private const val MILLIS_PER_SECOND = 1000

/** 免责声明的行高（sp），比正文略宽一点，两行才不挤。 */
private const val DISCLAIMER_LINE = 18

/**
 * 顶部四项统计压成一行「标签页」：数值 + 标签上下叠，行高约 40dp。
 *
 * 原来是 2×2 的大卡片，一块占 60dp 多、两块就把「最近运行」挤出首屏；
 * 压成一行后四块仍能一眼扫完，下面真正要点的入口整体上移。
 */
@Composable
private fun StatGrid(stats: List<Pair<String, String>>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(CELL_GAP.dp),
    ) {
        stats.forEach { (label, value) -> StatCell(label, value, Modifier.weight(CELL_WEIGHT)) }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier) {
    Column(
        modifier = modifier
            .background(StockColors.Card, RoundedCornerShape(CORNER.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(value, color = StockColors.Accent, fontSize = STAT_FONT.sp, fontWeight = FontWeight.Bold)
        Text(label, color = StockColors.SubText, fontSize = STAT_LABEL_FONT.sp, maxLines = 1)
    }
}

@Composable
private fun LastRunCard(lastRun: RunRecord?) {
    val text = if (lastRun == null) {
        "还没有运行记录，去「选股」跑一次"
    } else {
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(lastRun.ranAt))
        val seconds = lastRun.elapsedMs / MILLIS_PER_SECOND
        "$time · ${lastRun.poolName} 入选 ${lastRun.picked}/${lastRun.analyzed} · ${seconds}s"
    }
    Text(
        text = text,
        color = if (lastRun == null) StockColors.SubText else StockColors.Text,
        fontSize = 12.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .background(StockColors.Card, RoundedCornerShape(CORNER.dp))
            .padding(12.dp),
    )
}

@Suppress("LongParameterList") // 标题 + 副标题 + 点击 + 是否高亮，四个都是行本身的属性
@Composable
private fun MenuRow(title: String, subtitle: String, onClick: () -> Unit, highlight: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = StockColors.Text, fontSize = ROW_TITLE_FONT.sp)
            Text(
                text = subtitle,
                color = if (highlight) StockColors.Accent else StockColors.SubText,
                fontSize = LABEL_FONT.sp,
            )
        }
        Text("›", color = StockColors.SubText, fontSize = 16.sp)
    }
    HorizontalDivider(
        color = StockColors.Divider,
        thickness = THIN_DIVIDER.dp,
        modifier = Modifier.padding(start = 16.dp),
    )
}
