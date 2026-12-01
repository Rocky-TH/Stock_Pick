package com.stockpick.domain.strategy.model

/** 选股规则：收盘价突破 N 日均线一定幅度，且中短期均线多头。对应内置「均线突破」。 */
data class PickRules(
    val enabled: Boolean = true,
    val period: Int = 20,
    val breakoutPct: Double = 3.0,
)

/**
 * 打分权重：趋势 35 / 动量 25 / 量能 20 / 位置 20，合计 100。
 * 与管理页「四因子加权」的键一一对应（趋势/动量/量能/位置），改权重会直接改变排序。
 */
data class ScoreRules(
    val trendWeight: Double = 35.0,
    val momentumWeight: Double = 25.0,
    val volumeWeight: Double = 20.0,
    val positionWeight: Double = 20.0,
)

/** 买入规则：回踩 5 日均线 N% 且仍在 20 日均线上方。对应内置「回踩买入」。 */
data class BuyRules(
    val enabled: Boolean = true,
    val pullbackPct: Double = 3.0,
)

/** 卖出规则：以 [holdingDays] 前的收盘价为模拟成本，触发止损/止盈。对应内置「止损止盈」。 */
data class SellRules(
    val enabled: Boolean = true,
    val stopLossPct: Double = 8.0,
    val takeProfitPct: Double = 15.0,
    val holdingDays: Int = 20,
)

/** 一次策略运行使用的四条规则，全部来自管理页当前启用状态。 */
data class StrategyRules(
    val pick: PickRules = PickRules(),
    val score: ScoreRules = ScoreRules(),
    val buy: BuyRules = BuyRules(),
    val sell: SellRules = SellRules(),
    val filter: FilterRules = FilterRules(),
)

/** 命中信号，UI 只按标签展示，不用自己拼文案。 */
enum class SignalTag(val label: String) {
    PICK("均线突破"),
    BUY("回踩买点"),
    SELL_STOP("触发止损"),
    SELL_TAKE("触发止盈"),
}

/** 计算出的指标，结果详情弹窗直接展示。 */
data class StrategyMetrics(
    val ma5: Double,
    val ma20: Double,
    val ma60: Double,
    val volRatio: Double,
    val position: Double,
    val momentum5: Double,
    val trend: Double,
    /** 最后一根日线成交额（元）。 */
    val amount: Double = 0.0,
    /** 距 60 日最高收盘的回撤（%）。 */
    val drawdownPct: Double = 0.0,
)

/**
 * 单只标的的策略结论。
 *
 * [bars] 只带最后 [CHART_BARS] 根日线，供详情页画 K 线；默认空列表，方便测试构造。
 * [costPrice] 非空表示这只票在持仓里，卖出信号按真实成本判定，[pnlPct] 即真实浮动盈亏。
 * [filterNote] 非空表示被条件筛选淘汰，内容是不会写进排序的理由（如「成交额 0.8 亿 < 1.0 亿」）。
 */
data class StrategyResult(
    val code: String,
    val name: String,
    val last: Double,
    val changePct: Double,
    val score: Double,
    val passed: Boolean,
    val signals: List<SignalTag>,
    val metrics: StrategyMetrics,
    val bars: List<DailyBar> = emptyList(),
    val costPrice: Double? = null,
    val pnlPct: Double? = null,
    val filterNote: String? = null,
) {
    companion object {
        const val CHART_BARS = 60
    }
}
