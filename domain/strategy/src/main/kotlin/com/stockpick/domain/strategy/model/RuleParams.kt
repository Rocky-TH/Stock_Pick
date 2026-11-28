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

    private fun number(params: Map<String, String>, keys: List<String>): Double? {
        val raw = keys.firstNotNullOfOrNull { key -> params[key]?.takeIf { it.isNotBlank() } } ?: return null
        val cleaned = raw.replace("%", "").replace("＋", "+").replace("－", "-").trim()
        return cleaned.toDoubleOrNull()?.div(PERCENT_DIVISOR)
    }

    private fun magnitude(params: Map<String, String>, keys: List<String>): Double? =
        number(params, keys)?.let { kotlin.math.abs(it) }
}
