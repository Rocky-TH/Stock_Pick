package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val NAME_FONT = 14
private const val SUB_FONT = 11
private const val SECOND = 1000.0
private const val TIME_PATTERN = "MM-dd HH:mm"

/**
 * 池头：池名 + 展开/收起，第二行给「池内只数 + 上次运行」。
 *
 * 两行排版的原因：字号从 12 提到 14 之后，一行放「池名（2 个池）· 池内 11 只 · 上次 12-25 21:44 入选 0/11」
 * 必然被截成「上次 12-25 21:4…」，时间和入选数一起丢掉。拆开后池名和结论各自完整。
 */
@Composable
internal fun PoolHead(state: StrategyUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .clickable { state.togglePreview() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = poolScopeTitle(state),
                color = StockColors.Text,
                fontSize = NAME_FONT.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (state.previewOpen) "▴ 收起" else "▾ 展开",
                color = StockColors.Accent,
                fontSize = SUB_FONT.sp,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        Text(
            text = poolScopeSummary(state),
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

/** 第一行：范围名（「所有股票池」时补池数量）。 */
private fun poolScopeTitle(state: StrategyUiState): String = when {
    state.scopeName.isBlank() -> "还没有股票池"
    state.isAllPools -> "${state.scopeName}（${state.customPools.size} 个池）"
    else -> state.scopeName
}

/** 第二行：池内只数 + 上次运行的一句话结论。 */
private fun poolScopeSummary(state: StrategyUiState): String {
    val head = "池内 ${state.poolTotal} 只"
    val last = state.lastForPool ?: return "$head · 还没跑过"
    val time = SimpleDateFormat(TIME_PATTERN, Locale.CHINA).format(Date(last.ranAt))
    return "$head · 上次 $time 入选 ${last.picked}/${last.analyzed}"
}

/** 只看入选 / 排序：只影响下面这张池内表格，不触发重新运行。 */
@Composable
internal fun PoolFilterRow(state: StrategyUiState) {
    if (state.poolRows.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (state.onlyPicked) "只看入选 ▾" else "全部股票 ▾",
            color = StockColors.Accent,
            fontSize = SUB_FONT.sp,
            modifier = Modifier.clickable { state.toggleOnlyPicked() }.padding(vertical = 4.dp),
        )
        Spacer(Modifier.weight(1f))
        Text("排序", color = StockColors.SubText, fontSize = SUB_FONT.sp)
        ResultSort.entries.forEach { sort ->
            Text(
                text = sort.label,
                color = if (sort == state.sort) StockColors.Accent else StockColors.SubText,
                fontSize = SUB_FONT.sp,
                fontWeight = if (sort == state.sort) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .padding(start = 10.dp, top = 4.dp, bottom = 4.dp)
                    .clickable { state.selectSort(sort) },
            )
        }
    }
}

/** 表格底部：口径提示、截断提示、没跑过时的上次名单。 */
@Composable
internal fun PoolFooter(state: StrategyUiState) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        state.poolNote?.let { Hint(it) }
        when {
            state.pools.isEmpty() -> Hint("到「我的 → 股票池」新建一个池，再用「搜索添加」挑几只股票")
            state.poolTotal == 0 -> Hint("这个池还没有股票：进池用「搜索添加」挑几只再回来")
            state.report == null && state.snapCount > 0 ->
                Hint("下面是上次运行的得分与信号：点任意一行看上次明细，点「运行」刷新本轮结果")
            state.report == null -> Hint("还没跑过这个池：点上方「运行」，跑完每只票后面会补上得分与信号")
            else -> Hint("点任意一行看策略明细（评分构成、五类提示、日/周/月 K 线）")
        }
        if (state.poolHidden > 0) {
            Hint("池内共 ${state.poolTotal} 只，这里只列前 $MAX_POOL_ROWS 只；其余到「我的 → 股票池」进池查看")
        }
        if (state.report == null && state.lastForPool != null) LastRunBlock(state)
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = SUB_FONT.sp,
        modifier = Modifier.padding(vertical = 1.dp),
    )
}

/** 上次运行：一句话 + 需要时展开名单与规则，避免默认把一串代码铺满屏幕。 */
@Composable
private fun LastRunBlock(state: StrategyUiState) {
    val last = state.lastForPool ?: return
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "上次运行 ${last.elapsedMs / SECOND}s · 入选 ${last.picked} 只",
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (state.lastRunOpen) "▴ 收起名单" else "▾ 入选名单",
            color = StockColors.Accent,
            fontSize = SUB_FONT.sp,
            modifier = Modifier
                .clickable { state.toggleLastRun() }
                .padding(2.dp),
        )
    }
    if (state.lastRunOpen) {
        LastRunCodes(last.codes)
        Text(
            text = "当时规则：${last.rulesText}",
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 展开后的入选名单：只给 6 位代码，一屏放得下，也方便对照行情页搜索。 */
@Composable
private fun LastRunCodes(codes: List<String>) {
    Text(
        text = if (codes.isEmpty()) {
            "上次没有入选的股票"
        } else {
            "入选代码：${codes.joinToString(" ") { it.substringBefore('.') }}"
        },
        color = StockColors.Text,
        fontSize = SUB_FONT.sp,
    )
}
