package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.BuyMode
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.IndexFacts
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.model.StrategyMetrics
import java.util.Locale

/**
 * 三条规则的判定，全部基于"最后一根日线"，不预测、不引入未来数据。
 *
 * 「放量突破」新增的三条过滤（量能倍数、当日涨幅区间、收盘分位）只在参数开启时生效，
 * 参数缺省时行为与 M5 的「均线突破」完全一致。
 *
 * 每个条件都有一对「是否通过 / 差在哪」的实现：选股用前者，逐条提示用后者，
 * 两边共用同一套阈值，避免提示与入选结论互相矛盾。
 */
@Suppress("TooManyFunctions") // 通过与否 + 未命中理由成对出现，拆类会把同一条件的两份实现分开
object RuleEvaluator {
    private const val PERCENT = 100.0
    private const val MIN_SELL_BARS = 2

    /** 5 日涨幅要跨 5 个交易日，至少 6 根；少了就退化为当日涨幅。 */
    private const val CHANGE5_BARS = 6

    /**
     * 均线突破：收盘高于 N 日均线 `breakoutPct` 以上，且 5 日线在 N 日线上方（多头）。
     * 新高突破（`lookback > 0`）：收盘高于前 N 日最高价 `breakoutPct`%，再叠加可选过滤。
     */
    @Suppress("LongParameterList") // 判定需要日线、指标、收盘、涨幅与规则，拆开反而要传更多上下文
    fun pickPassed(
        bars: List<DailyBar>,
        metrics: StrategyMetrics,
        close: Double,
        changePct: Double,
        rules: PickRules,
        index: IndexFacts? = null,
    ): Boolean = pickFailure(bars, metrics, close, changePct, rules, index) == null

    /**
     * 与 [pickPassed] 同一套判定，但返回「第一条没满足的条件」而不是布尔值。
     *
     * 详情页要按生效策略逐条提示，只说「未命中」等于没说；这里把实际值和对标值一起给出来
     * （如「量能 1.8 倍 < 3.0 倍」），用户能一眼判断是参数太严还是这只票确实不够。
     * 全部满足返回 null。
     */
    @Suppress("LongParameterList", "CyclomaticComplexMethod") // 与 pickPassed 一一对应，拆开就失去同源保证
    fun pickFailure(
        bars: List<DailyBar>,
        metrics: StrategyMetrics,
        close: Double,
        changePct: Double,
        rules: PickRules,
        index: IndexFacts? = null,
    ): String? {
        if (!rules.enabled) return "策略未启用"
        val volume = bars.last().volume.toDouble()
        if (rules.volumeMultiple > 0.0) {
            if (metrics.avgVolume20 <= 0.0) return "20 日均量缺失，无法判断量能"
            if (volume < metrics.avgVolume20 * rules.volumeMultiple) {
                return "量能 ${ratio(volume, metrics.avgVolume20)} 倍 < ${one(rules.volumeMultiple)} 倍"
            }
        }
        if (rules.volumeMaxMultiple > 0.0 && metrics.avgVolume20 > 0.0) {
            if (volume > metrics.avgVolume20 * rules.volumeMaxMultiple) {
                return "量能 ${ratio(volume, metrics.avgVolume20)} 倍 > ${one(rules.volumeMaxMultiple)} 倍"
            }
        }
        rules.changeMinPct?.let { if (changePct < it) return "涨幅 ${pct(changePct)} < ${pct(it)}" }
        rules.changeMaxPct?.let { if (changePct > it) return "涨幅 ${pct(changePct)} > ${pct(it)}" }
        if (rules.closePosMin > 0.0 && metrics.closePos < rules.closePosMin) {
            return "收盘分位 ${two(metrics.closePos)} < ${two(rules.closePosMin)}"
        }
        ma20DistFailure(metrics, close, rules)?.let { return it }
        if (rules.maxUpStreak > 0) {
            val streak = upStreak(bars)
            if (streak > rules.maxUpStreak) return "连涨 $streak 日 > ${rules.maxUpStreak} 日"
        }
        rangeFailure(bars, rules.maxRangePct)?.let { return it }
        change5Failure(bars, rules, changePct)?.let { return it }
        indexFailure(index, rules)?.let { return it }
        return breakoutFailure(metrics, close, rules)
    }

    /** 突破本体：新高口径与均线口径分别给出「差多少」。 */
    private fun breakoutFailure(metrics: StrategyMetrics, close: Double, rules: PickRules): String? {
        if (rules.lookback > 0) {
            if (metrics.priorHigh <= 0.0) return "前 ${rules.lookback} 日最高价缺失"
            val threshold = metrics.priorHigh * (1.0 + rules.breakoutPct / PERCENT)
            if (close <= threshold) {
                return "未创 ${rules.lookback} 日新高：需 > ${two(threshold)}（现 ${two(close)}）"
            }
        } else {
            val threshold = metrics.ma20 * (1.0 + rules.breakoutPct / PERCENT)
            if (close <= threshold) {
                return "收盘 ${two(close)} 未高于 MA20×${two(1.0 + rules.breakoutPct / PERCENT)}（${two(threshold)}）"
            }
        }
        if (metrics.ma5 <= metrics.ma20) {
            return "MA5 ${two(metrics.ma5)} 未站上 MA20 ${two(metrics.ma20)}"
        }
        return null
    }

    /**
     * 收盘距 20 日线的幅度窗口：太低说明还没启动，太高说明已经站在山顶上。
     * 两端都可留空；20 日线缺失时按通过处理（数据不足由突破条件自己兜住）。
     */
    private fun ma20DistFailure(metrics: StrategyMetrics, close: Double, rules: PickRules): String? {
        if (rules.ma20DistMinPct == null && rules.ma20DistMaxPct == null) return null
        if (metrics.ma20 <= 0.0) return null
        val dist = (close / metrics.ma20 - 1.0) * PERCENT
        rules.ma20DistMinPct?.let { if (dist < it) return "距MA20 ${pct(dist)} < ${pct(it)}" }
        rules.ma20DistMaxPct?.let { if (dist > it) return "距MA20 ${pct(dist)} > ${pct(it)}" }
        return null
    }

    /**
     * 近 5 日累计涨幅窗口：个股模式里「已经涨了一小段但没涨过头」的档位。
     * 两侧都可留空；根数不足 6 根时退化为「今日涨幅」，不让它静默通过。
     */
    private fun change5Failure(bars: List<DailyBar>, rules: PickRules, changePct: Double): String? {
        if (rules.change5MinPct == null && rules.change5MaxPct == null) return null
        val value = if (bars.size >= CHANGE5_BARS) {
            Indicators.changeRatio(bars.last().close, bars[bars.size - CHANGE5_BARS].close) * PERCENT
        } else {
            changePct
        }
        rules.change5MinPct?.let { if (value < it) return "5日涨幅 ${pct(value)} < ${pct(it)}" }
        rules.change5MaxPct?.let { if (value > it) return "5日涨幅 ${pct(value)} > ${pct(it)}" }
        return null
    }

    /** 大盘环境档：指数距 MA20 与当日涨跌两个下限；指数没取到时按「缺失」拦下并说明。 */
    private fun indexFailure(index: IndexFacts?, rules: PickRules): String? {
        val needMa = rules.indexMa20DistMinPct != null
        val needChg = rules.indexChangeMinPct != null
        if (!needMa && !needChg) return null
        if (index == null) return "大盘数据缺失，无法判断环境档"
        rules.indexMa20DistMinPct?.let {
            if (index.ma20DistPct < it) {
                return "${index.name} 距MA20 ${pct(index.ma20DistPct)} < ${pct(it)}"
            }
        }
        rules.indexChangeMinPct?.let {
            if (index.changePct < it) {
                return "${index.name} 当日 ${pct(index.changePct)} < ${pct(it)}"
            }
        }
        return null
    }

    /** 连续上涨天数（含最后一天）；数据不足两天返回 0。 */
    private fun upStreak(bars: List<DailyBar>): Int {
        var streak = 0
        var index = bars.size - 1
        while (index > 0 && bars[index].close > bars[index - 1].close) {
            streak += 1
            index -= 1
        }
        return streak
    }

    /** 当日振幅上限：`(high-low)/昨收`，0 或 null 表示不限制。 */
    private fun rangeFailure(bars: List<DailyBar>, maxRangePct: Double?): String? {
        if (maxRangePct == null || maxRangePct <= 0.0) return null
        if (bars.size < 2) return null
        val prevClose = bars[bars.size - 2].close
        if (prevClose <= 0.0) return null
        val bar = bars.last()
        val range = (bar.high - bar.low) / prevClose * PERCENT
        return if (range <= maxRangePct) null else "振幅 ${pct(range)} > ${pct(maxRangePct)}"
    }

    /** 一位小数的百分比文案，带正负号（+3.1% / -2.0%）。 */
    private fun pct(value: Double): String = String.format(Locale.CHINA, "%+.1f%%", value)

    /** 倍数、分位这类不带百分号的数值。 */
    private fun one(value: Double): String = String.format(Locale.CHINA, "%.1f", value)

    private fun two(value: Double): String = String.format(Locale.CHINA, "%.2f", value)

    private fun ratio(volume: Double, average: Double): String =
        if (average <= 0.0) "0.0" else one(volume / average)

    /** 回踩买点：收盘回落到 5 日线下方 `pullbackPct` 以上，但仍在 20 日线上方。 */
    fun buyHit(metrics: StrategyMetrics, close: Double, rules: BuyRules): Boolean {
        if (!rules.enabled || rules.mode != BuyMode.PULLBACK) return false
        val trigger = metrics.ma5 * (1.0 - rules.pullbackPct / PERCENT)
        return close <= trigger && close > metrics.ma20
    }

    /**
     * 止损/止盈/跌破均线：有真实持仓成本就用它，没有才退化为 `holdingDays` 前的收盘价模拟成本。
     * 返回命中的卖出信号（可能为空，也可能同时命中）。
     */
    fun sellHits(
        bars: List<DailyBar>,
        rules: SellRules,
        costPrice: Double? = null,
    ): List<SignalTag> {
        if (!rules.enabled || bars.size < MIN_SELL_BARS) return emptyList()
        val cost = effectiveCost(bars, rules, costPrice)
        val close = bars.last().close
        val pnl = Indicators.changeRatio(close, cost) * PERCENT
        val tags = mutableListOf<SignalTag>()
        if (pnl <= -rules.stopLossPct) tags += SignalTag.SELL_STOP
        if (pnl >= rules.takeProfitPct) tags += SignalTag.SELL_TAKE
        if (rules.breakMaDays > 0 && pnl > -rules.stopLossPct) {
            val ma = Indicators.ma(bars, rules.breakMaDays)
            if (ma != null && close < ma) tags += SignalTag.SELL_BREAK
        }
        return tags
    }

    /**
     * 卖出判定使用的成本价：有真实持仓成本就用它，否则按 `holdingDays` 前的收盘价模拟。
     * 提示层要用同一个成本去算止损/止盈线，所以单独暴露，避免两处各算一遍算出不同线。
     */
    fun effectiveCost(bars: List<DailyBar>, rules: SellRules, costPrice: Double? = null): Double =
        costPrice?.takeIf { it > 0.0 } ?: simulatedCost(bars, rules)

    private fun simulatedCost(bars: List<DailyBar>, rules: SellRules): Double {
        val index = bars.size - rules.holdingDays - 1
        return bars[index.coerceAtLeast(0)].close
    }
}