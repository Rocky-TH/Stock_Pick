package com.stockpick.domain.strategy.model

/**
 * 选股规则：两种口径，参数缺省时保持旧的「均线突破」行为。
 *
 * - 均线突破：收盘高于 [period] 日均线 [breakoutPct]% 且 MA5 > MA20。
 * - 新高突破（[lookback] > 0）：收盘高于前 [lookback] 日最高价 [breakoutPct]%，
 *   并可叠加量能倍数、当日涨幅区间、收盘分位三个过滤，对应「放量突破」。
 */
data class PickRules(
    val enabled: Boolean = true,
    val period: Int = 20,
    val breakoutPct: Double = 3.0,
    /** >0 时改用「前 N 日最高价」判定突破；0 表示沿用均线突破。 */
    val lookback: Int = 0,
    /** >0 时要求当日量能 ≥ 该倍数 × 20 日均量。 */
    val volumeMultiple: Double = 0.0,
    /** >0 时要求当日量能 ≤ 该倍数 × 20 日均量：量能放到 6 倍以上多是出货，不追。 */
    val volumeMaxMultiple: Double = 0.0,
    /** 当日涨幅下限（%），null 表示不限。 */
    val changeMinPct: Double? = null,
    /** 当日涨幅上限（%），用于避开涨停追高。 */
    val changeMaxPct: Double? = null,
    /** >0 时要求收盘位于当日振幅的该分位以上（0.7 = 收盘在上 30%）。 */
    val closePosMin: Double = 0.0,
    /** 收盘距 20 日线的最低幅度（%），null 表示不限：太低是没启动，太高是已经追高。 */
    val ma20DistMinPct: Double? = null,
    /** 收盘距 20 日线的最高幅度（%），null 表示不限。 */
    val ma20DistMaxPct: Double? = null,
    /** >0 时要求连续上涨天数 ≤ 该值：连涨 5 天以上再追，接的是别人最后一棒。 */
    val maxUpStreak: Int = 0,
    /** 当日振幅上限（%），null 表示不限：振幅 10% 以上的突破当天已经消耗掉大部分空间。 */
    val maxRangePct: Double? = null,
    /** 近 5 日累计涨幅下限（%），null 表示不限；个股模式用（如招行「5 日涨 1~3.6%」）。 */
    val change5MinPct: Double? = null,
    /** 近 5 日累计涨幅上限（%）。 */
    val change5MaxPct: Double? = null,
    /** 大盘（沪深300）收盘距其 MA20 的幅度下限（%），null 表示不限；个股模式的「环境档」。 */
    val indexMa20DistMinPct: Double? = null,
    /** 大盘当日涨跌幅下限（%），null 表示不限。 */
    val indexChangeMinPct: Double? = null,
)

/** 打分权重：四因子之外可再加「突破强度」与「量能爆发」两维，权重为 0 时不参与。 */
data class ScoreRules(
    val trendWeight: Double = 35.0,
    val momentumWeight: Double = 25.0,
    val volumeWeight: Double = 20.0,
    val positionWeight: Double = 20.0,
    /** 突破强度：收盘相对前 N 日最高价的超出幅度。 */
    val breakoutWeight: Double = 0.0,
    /** 量能爆发：当日量能 / 20 日均量，超过 1 倍开始得分。 */
    val surgeWeight: Double = 0.0,
)

/** 买入方式：回踩均线，或突破信号的次日开盘直接买。 */
enum class BuyMode(val label: String) {
    PULLBACK("回踩买入"),
    NEXT_OPEN("次日开盘"),
}

/**
 * 买入规则。
 *
 * [BuyMode.NEXT_OPEN] 只描述执行口径（次日开盘、高开超过 [maxGapPct] 放弃），
 * 不再额外产生「回踩买点」信号——选股信号本身就是买点。
 */
data class BuyRules(
    val enabled: Boolean = true,
    val pullbackPct: Double = 3.0,
    val mode: BuyMode = BuyMode.PULLBACK,
    /** 次日开盘高于信号日收盘的幅度上限（%），超过视为追不进。 */
    val maxGapPct: Double = 5.0,
    /**
     * 次日开盘必须低于信号日收盘的幅度（%），负值，如 -1.0 表示开盘要低开 1% 以上才买；
     * null / 0 表示不要求低开。
     */
    val minGapPct: Double? = null,
)

/**
 * 卖出规则：止损/止盈/最长持有天数，可选「收盘跌破 N 日线离场」。
 *
 * [holdingDays] 同时充当没有真实持仓成本时的模拟成本回看天数；
 * [breakMaDays] > 0 时，收盘跌破该均线即视为离场信号。
 */
data class SellRules(
    val enabled: Boolean = true,
    val stopLossPct: Double = 8.0,
    val takeProfitPct: Double = 15.0,
    val holdingDays: Int = 20,
    val breakMaDays: Int = 0,
)

/** 大盘当日快照：个股模式的「环境档」条件用它，取不到时为 null（条件按缺失处理）。 */
data class IndexFacts(
    val name: String = "沪深300",
    /** 指数当日涨跌幅（%）。 */
    val changePct: Double = 0.0,
    /** 指数收盘距其 MA20 的幅度（%）。 */
    val ma20DistPct: Double = 0.0,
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
    PICK("突破信号"),
    BUY("回踩买点"),
    SELL_STOP("触发止损"),
    SELL_TAKE("触发止盈"),
    SELL_BREAK("跌破均线"),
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
    /** 前 N 日最高价（不含当日），新高突破用；0 表示数据不足。 */
    val priorHigh: Double = 0.0,
    /** 20 日均量（手），量能倍数用。 */
    val avgVolume20: Double = 0.0,
    /** 收盘在当日振幅中的位置（0=最低，1=最高）。 */
    val closePos: Double = 0.0,
    /** 最后一根收盘价，突破强度得分用。 */
    val close: Double = 0.0,
)

/**
 * 单只标的的策略结论。
 *
 * [bars] 只带最后 [CHART_BARS] 根日线，供详情页画 K 线；默认空列表，方便测试构造。
 * [costPrice] 非空表示这只票在持仓里，卖出信号按真实成本判定，[pnlPct] 即真实浮动盈亏。
 * [filterNote] 非空表示被条件筛选淘汰，内容是不会写进排序的理由（如「成交额 0.8 亿 < 1.0 亿」）。
 * [hints] 是「按生效策略逐条判定」的结果（见 HintEvaluator），空表示本次没有逐条提示。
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
    val hints: List<StrategyHint> = emptyList(),
) {
    companion object {
        const val CHART_BARS = 60
    }
}