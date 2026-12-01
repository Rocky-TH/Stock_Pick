package com.stockpick.domain.strategy.model

/**
 * 把管理页的「键=值」参数转成引擎规则。
 *
 * 容错策略：值缺省、带 `%`、带正负号、写成中文全角都尽量吃下去；
 * 实在解析不了的键直接忽略并用默认值，不让一个错别字让整批运行失败。
 */
object RuleParams {
    private const val PERCENT_DIVISOR = 1.0
    private const val DEFAULT_PERIOD = 20
    private const val PERIOD_MAX = 250
    private const val DEFAULT_BREAKOUT = 3.0
    private const val DEFAULT_PULLBACK = 3.0
    private const val DEFAULT_STOP = 8.0
    private const val DEFAULT_TAKE = 15.0
    private const val DEFAULT_HOLDING = 20
    private const val HOLDING_MIN = 2

    fun pick(params: Map<String, String>): PickRules {
        val period = number(params, listOf("周期", "均线周期", "period"))?.toInt()
            ?.takeIf { it in 2..PERIOD_MAX } ?: DEFAULT_PERIOD
        val breakout = magnitude(params, listOf("突破幅度", "涨幅阈值", "breakout")) ?: DEFAULT_BREAKOUT
        return PickRules(period = period, breakoutPct = breakout)
    }

    fun buy(params: Map<String, String>): BuyRules {
        val pullback = magnitude(params, listOf("回踩幅度", "回撤", "pullback")) ?: DEFAULT_PULLBACK
        return BuyRules(pullbackPct = pullback)
    }

    fun sell(params: Map<String, String>): SellRules {
        val stop = magnitude(params, listOf("止损", "止损幅度", "stop")) ?: DEFAULT_STOP
        val take = magnitude(params, listOf("止盈", "止盈幅度", "take")) ?: DEFAULT_TAKE
        val holding = number(params, listOf("持仓天数", "holding"))?.toInt() ?: DEFAULT_HOLDING
        return SellRules(
            stopLossPct = stop,
            takeProfitPct = take,
            holdingDays = holding.coerceIn(HOLDING_MIN, PERIOD_MAX),
        )
    }

    /** 打分策略参数若是「趋势/动量/量能/位置」则采用，否则保留默认（管理页那组是数据源权重）。 */
    fun score(params: Map<String, String>): ScoreRules {
        val defaults = ScoreRules()
        return ScoreRules(
            trendWeight = number(params, listOf("趋势", "trend")) ?: defaults.trendWeight,
            momentumWeight = number(params, listOf("动量", "momentum")) ?: defaults.momentumWeight,
            volumeWeight = number(params, listOf("量能", "volume")) ?: defaults.volumeWeight,
            positionWeight = number(params, listOf("位置", "position")) ?: defaults.positionWeight,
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
