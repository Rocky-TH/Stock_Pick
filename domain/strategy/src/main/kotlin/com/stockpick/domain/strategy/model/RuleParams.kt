package com.stockpick.domain.strategy.model

/**
 * 把管理页的「键=值」参数转成引擎规则。
 *
 * 容错策略：值缺省、带 `%`、带正负号、写成中文全角都尽量吃下去；
 * 实在解析不了的键直接忽略并用默认值，不让一个错别字让整批运行失败。
 */
@Suppress("TooManyFunctions") // 选股/筛选/买入/卖出/打分各一组小解析函数，拆文件反而更难找
object RuleParams {
    private const val PERCENT_DIVISOR = 1.0
    private const val DEFAULT_PERIOD = 20
    private const val PERIOD_MAX = 250
    private const val DEFAULT_BREAKOUT = 3.0
    private const val DEFAULT_PULLBACK = 3.0
    private const val DEFAULT_MAX_GAP = 5.0
    private const val DEFAULT_STOP = 8.0
    private const val DEFAULT_TAKE = 15.0
    private const val DEFAULT_HOLDING = 20
    private const val HOLDING_MIN = 2

    fun pick(params: Map<String, String>): PickRules {
        val period = number(params, listOf("周期", "均线周期", "period"))?.toInt()
            ?.takeIf { it in 2..PERIOD_MAX } ?: DEFAULT_PERIOD
        val breakout = magnitude(params, listOf("突破幅度", "涨幅阈值", "breakout")) ?: DEFAULT_BREAKOUT
        val lookback = number(params, listOf("突破天数", "新高天数", "lookback"))?.toInt()
            ?.takeIf { it in 1..PERIOD_MAX } ?: 0
        return PickRules(
            period = period,
            breakoutPct = breakout,
            lookback = lookback,
            volumeMultiple = magnitude(params, listOf("量能倍数", "放量倍数", "volMultiple")) ?: 0.0,
            volumeMaxMultiple = magnitude(params, listOf("量能上限", "量能上限倍数", "volMax")) ?: 0.0,
            changeMinPct = number(params, listOf("涨幅下限", "changeMin")),
            changeMaxPct = number(params, listOf("涨幅上限", "changeMax")),
            closePosMin = number(params, listOf("收盘分位", "closePos"))?.coerceIn(0.0, 1.0) ?: 0.0,
            ma20DistMinPct = number(params, listOf("距MA20下限", "距20日线下限", "dist20Min")),
            ma20DistMaxPct = number(params, listOf("距MA20上限", "距20日线上限", "dist20Max")),
            maxUpStreak = number(params, listOf("连涨上限", "连涨天数", "upStreak"))?.toInt()
                ?.takeIf { it in 1..PERIOD_MAX } ?: 0,
            maxRangePct = number(params, listOf("振幅上限", "振幅", "rangeMax"))
                ?.takeIf { it > 0.0 },
            change5MinPct = number(params, listOf("5日涨幅下限", "五日涨幅下限", "change5Min")),
            change5MaxPct = number(params, listOf("5日涨幅上限", "五日涨幅上限", "change5Max")),
            indexMa20DistMinPct = number(params, listOf("大盘距MA20下限", "指数距MA20下限", "indexDist20Min")),
            indexChangeMinPct = number(params, listOf("大盘涨幅下限", "指数涨幅下限", "indexChangeMin")),
        )
    }

    fun buy(params: Map<String, String>): BuyRules {
        val pullback = magnitude(params, listOf("回踩幅度", "回撤", "pullback")) ?: DEFAULT_PULLBACK
        val mode = if (buyModeIsNextOpen(params)) BuyMode.NEXT_OPEN else BuyMode.PULLBACK
        val maxGap = magnitude(params, listOf("最大高开", "高开上限", "maxGap")) ?: DEFAULT_MAX_GAP
        return BuyRules(pullbackPct = pullback, mode = mode, maxGapPct = maxGap, minGapPct = minGap(params))
    }

    /**
     * 低开要求：写成 `-1%` 或 `1%` 都按「开盘低于信号日收盘 1%」理解，
     * 统一存成负值，0 或缺失表示不要求低开。
     */
    private fun minGap(params: Map<String, String>): Double? =
        number(params, listOf("低开幅度", "最小低开", "minGap"))
            ?.takeIf { kotlin.math.abs(it) > 0.0 }
            ?.let { -kotlin.math.abs(it) }

    /** 买入方式：写「次日开盘 / 开盘买 / next_open」都按次日开盘执行；其余按回踩。 */
    private fun buyModeIsNextOpen(params: Map<String, String>): Boolean {
        val raw = params["方式"] ?: params["买入方式"] ?: params["mode"] ?: return false
        val text = raw.trim().lowercase()
        return text.contains("开盘") || text.contains("next") || text.contains("open")
    }

    fun sell(params: Map<String, String>): SellRules {
        val stop = magnitude(params, listOf("止损", "止损幅度", "stop")) ?: DEFAULT_STOP
        val take = magnitude(params, listOf("止盈", "止盈幅度", "take")) ?: DEFAULT_TAKE
        val holding = number(params, listOf("持仓天数", "holding"))?.toInt() ?: DEFAULT_HOLDING
        val breakMa = number(params, listOf("跌破均线", "破线天数", "breakMa"))?.toInt()
            ?.takeIf { it in 2..PERIOD_MAX } ?: 0
        return SellRules(
            stopLossPct = stop,
            takeProfitPct = take,
            holdingDays = holding.coerceIn(HOLDING_MIN, PERIOD_MAX),
            breakMaDays = breakMa,
        )
    }

    /** 打分策略参数若是「趋势/动量/量能/位置/突破/量能爆发」则采用，否则保留默认。 */
    fun score(params: Map<String, String>): ScoreRules {
        val defaults = ScoreRules()
        return ScoreRules(
            trendWeight = number(params, listOf("趋势", "trend")) ?: defaults.trendWeight,
            momentumWeight = number(params, listOf("动量", "momentum")) ?: defaults.momentumWeight,
            volumeWeight = number(params, listOf("量能", "volume")) ?: defaults.volumeWeight,
            positionWeight = number(params, listOf("位置", "position")) ?: defaults.positionWeight,
            breakoutWeight = number(params, listOf("突破", "突破强度", "breakout")) ?: 0.0,
            surgeWeight = number(params, listOf("量能爆发", "surge")) ?: 0.0,
        )
    }

    /**
     * 条件筛选参数：金额按「亿」填写，百分比按「%」填写，0/不填表示该条件不启用。
     *
     * 键名同时接受带单位的写法（`成交额下限(亿)`）与短写法（`成交额`、`amount`），
     * 因为管理页是自由文本编辑，用户很难记住唯一写法。
     */
    fun filter(params: Map<String, String>): FilterRules {
        val minAmountYi = number(params, listOf("成交额下限", "成交额下限(亿)", "成交额", "amount"))
        val maxAmountYi = number(params, listOf("成交额上限", "成交额上限(亿)", "amountMax"))
        return FilterRules(
            enabled = true,
            minAmount = minAmountYi?.let { positive(it) * YI } ?: 0.0,
            maxAmount = maxAmountYi?.let { positive(it) * YI } ?: 0.0,
            minChangePct = number(params, listOf("涨幅下限", "涨幅下限(%)", "changeMin")),
            maxChangePct = number(params, listOf("涨幅上限", "涨幅上限(%)", "changeMax")),
            minVolRatio = number(params, listOf("量比下限", "量比", "volRatio"))?.let(::positive) ?: 0.0,
            maxDrawdownPct = number(params, listOf("回撤上限", "回撤上限(%)", "drawdown"))?.let(::positive)
                ?: 0.0,
            requireBull = flag(params, listOf("均线多头", "多头", "bull")),
            minTurnoverRate = number(params, listOf("换手率下限", "换手率下限(%)", "换手率", "turnover"))?.let(::positive)
                ?: 0.0,
            maxTurnoverRate = number(params, listOf("换手率上限", "换手率上限(%)", "turnoverMax"))?.let(::positive)
                ?: 0.0,
            minPe = number(params, listOf("PE下限", "市盈率下限", "peMin")) ?: 0.0,
            maxPe = number(params, listOf("PE上限", "市盈率上限", "peMax")) ?: 0.0,
            minPb = number(params, listOf("PB下限", "市净率下限", "pbMin")) ?: 0.0,
            maxPb = number(params, listOf("PB上限", "市净率上限", "pbMax")) ?: 0.0,
        )
    }

    /** 亿元换算：1 亿 = 1e8 元。 */
    private const val YI = 100_000_000.0

    private fun positive(value: Double): Double = kotlin.math.abs(value)

    /** 0/否/关/false 都算不开；1/是/开/true 算开。 */
    private fun flag(params: Map<String, String>, keys: List<String>): Boolean {
        val raw = keys.firstNotNullOfOrNull { key -> params[key]?.takeIf { it.isNotBlank() } } ?: return false
        return when (raw.trim().lowercase()) {
            "0", "否", "关", "false", "no", "n" -> false
            else -> true
        }
    }

    private fun number(params: Map<String, String>, keys: List<String>): Double? {
        val raw = keys.firstNotNullOfOrNull { key -> params[key]?.takeIf { it.isNotBlank() } } ?: return null
        val cleaned = raw.replace("%", "").replace("＋", "+").replace("－", "-").trim()
        return cleaned.toDoubleOrNull()?.div(PERCENT_DIVISOR)
    }

    private fun magnitude(params: Map<String, String>, keys: List<String>): Double? =
        number(params, keys)?.let { kotlin.math.abs(it) }
}
