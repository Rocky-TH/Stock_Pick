@file:Suppress("MagicNumber") // 指标窗口与百分比换算就是业务常量，抽常量反而看不出公式

package com.stockpick.domain.strategy.tool

import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.StrategyMetrics

/**
 * 全市场样本的「按列存」日线表：把每只票的指标预先算成 DoubleArray，
 * 让参数搜索只做 O(1) 的阈值比较，不再每换一组参数重算 60 日均线。
 *
 * 判定口径与 [com.stockpick.domain.strategy.engine.RuleEvaluator.pickPassed] 逐条一致
 * （[ToolSignalsTest] 用随机样本 + 多组参数做了等价性校验），探索出来的参数
 * 再交给 [com.stockpick.domain.strategy.engine.BacktestEngine] 复算一遍才是最终数字。
 */
@Suppress("TooManyFunctions") // 列预计算 + 阈值判定同住一张表，拆开就要在各处传一堆数组
class BarTable(val code: String, val bars: List<DailyBar>) {
    private val n = bars.size
    private val close = DoubleArray(n) { bars[it].close }
    private val high = DoubleArray(n) { bars[it].high }
    private val low = DoubleArray(n) { bars[it].low }
    private val volume = DoubleArray(n) { bars[it].volume.toDouble() }
    private val amount = DoubleArray(n) { bars[it].amount }
    private val turnover = DoubleArray(n) { bars[it].turnoverRate }
    private val ma5 = rollingMean(close, 5)
    private val ma20 = rollingMean(close, 20)
    private val ma60 = rollingMean(close, 60)
    private val avgVol5 = rollingMean(volume, 5)
    private val avgVol20 = rollingMean(volume, 20)
    private val high60 = rollingMax(high, 60)
    private val low60 = rollingMin(low, 60)
    private val changePct = DoubleArray(n) { index ->
        if (index == 0 || close[index - 1] <= 0.0) 0.0 else (close[index] / close[index - 1] - 1.0) * 100.0
    }
    private val streak = IntArray(n) { index ->
        var count = 0
        var cursor = index
        while (cursor > 0 && close[cursor] > close[cursor - 1]) {
            count += 1
            cursor -= 1
        }
        count
    }
    private val priorHighCache = HashMap<Int, DoubleArray>()

    val size: Int get() = n

    fun date(index: Int) = bars[index].date

    /** 与 [com.stockpick.domain.strategy.engine.FactorCalculator.metrics] 同口径的指标。 */
    fun metrics(index: Int, priorDays: Int): StrategyMetrics {
        val c = close[index]
        val m5 = ma5[index].takeIf { it > 0.0 } ?: c
        val m20 = ma20[index].takeIf { it > 0.0 } ?: c
        val m60 = ma60[index].takeIf { it > 0.0 } ?: c
        val hi = high60[index].takeIf { it > 0.0 } ?: c
        val lo = if (low60[index] > 0.0) low60[index] else c
        val ratio = if (avgVol20[index] > 0.0) avgVol5[index] / avgVol20[index] else avgVol5[index]
        val bar = bars[index]
        val range = bar.high - bar.low
        val momentum = if (index >= 5 && close[index - 5] > 0.0) c / close[index - 5] - 1.0 else 0.0
        return StrategyMetrics(
            ma5 = m5,
            ma20 = m20,
            ma60 = m60,
            volRatio = ratio,
            position = if (hi > lo) (c - lo) / (hi - lo) else 0.5,
            momentum5 = momentum,
            trend = if (m20 > 0.0) c / m20 - 1.0 else 0.0,
            amount = amount[index],
            drawdownPct = if (hi > 0.0) (c / hi - 1.0) * 100.0 else 0.0,
            priorHigh = priorHigh(index, priorDays),
            avgVolume20 = avgVol20[index],
            closePos = if (range > 0.0) ((c - bar.low) / range).coerceIn(0.0, 1.0) else 0.5,
            close = c,
        )
    }

    /** 前 [days] 日（不含当日）最高价，缓存到 [priorHighCache]，同一组搜索只算一次。 */
    fun priorHigh(index: Int, days: Int): Double {
        if (days <= 0 || index < days) return 0.0
        val series = priorHighCache.getOrPut(days) { rollingPriorMax(high, days) }
        return series[index]
    }

    /**
     * 选股判定（与 [com.stockpick.domain.strategy.engine.RuleEvaluator.pickPassed] 同序同阈值）。
     * 只用于参数搜索的快速筛选，最终统计仍由 [com.stockpick.domain.strategy.engine.BacktestEngine] 产出。
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod") // 与 RuleEvaluator 逐条对应，拆开就失去同源
    fun pickHit(index: Int, rules: PickRules, priorDays: Int): Boolean {
        if (!rules.enabled) return false
        val vol = volume[index]
        val avg = avgVol20[index]
        if (rules.volumeMultiple > 0.0) {
            if (avg <= 0.0) return false
            if (vol < avg * rules.volumeMultiple) return false
        }
        if (rules.volumeMaxMultiple > 0.0 && avg > 0.0 && vol > avg * rules.volumeMaxMultiple) return false
        val change = changePct[index]
        rules.changeMinPct?.let { if (change < it) return false }
        rules.changeMaxPct?.let { if (change > it) return false }
        val pos = if (high[index] - low[index] > 0.0) {
            ((close[index] - low[index]) / (high[index] - low[index])).coerceIn(0.0, 1.0)
        } else {
            0.5
        }
        if (rules.closePosMin > 0.0 && pos < rules.closePosMin) return false
        val m20 = ma20[index].takeIf { it > 0.0 } ?: close[index]
        if (rules.ma20DistMinPct != null || rules.ma20DistMaxPct != null) {
            if (m20 > 0.0) {
                val dist = (close[index] / m20 - 1.0) * 100.0
                rules.ma20DistMinPct?.let { if (dist < it) return false }
                rules.ma20DistMaxPct?.let { if (dist > it) return false }
            }
        }
        if (rules.maxUpStreak > 0 && streak[index] > rules.maxUpStreak) return false
        val rangeMax = rules.maxRangePct
        if (rangeMax != null && rangeMax > 0.0 && index >= 1) {
            val prev = close[index - 1]
            if (prev > 0.0 && (high[index] - low[index]) / prev * 100.0 > rangeMax) return false
        }
        if (rules.lookback > 0) {
            val prior = priorHigh(index, priorDays)
            if (prior <= 0.0) return false
            if (close[index] <= prior * (1.0 + rules.breakoutPct / 100.0)) return false
        } else {
            if (close[index] <= m20 * (1.0 + rules.breakoutPct / 100.0)) return false
        }
        val shortMa = ma5[index].takeIf { it > 0.0 } ?: close[index]
        if (shortMa <= m20) return false
        return true
    }

    /** 条件筛选取用的档案字段：只有换手率有历史，PE/PB 在回测里按缺失处理。 */
    fun turnoverAt(index: Int): Double = turnover[index]

    fun amountAt(index: Int): Double = amount[index]

    fun volRatioAt(index: Int): Double =
        if (avgVol20[index] > 0.0) avgVol5[index] / avgVol20[index] else 0.0

    fun closeAt(index: Int): Double = close[index]

    fun changeAt(index: Int): Double = changePct[index]

    fun ma5At(index: Int): Double = ma5[index].takeIf { it > 0.0 } ?: close[index]

    fun ma20At(index: Int): Double = ma20[index].takeIf { it > 0.0 } ?: close[index]

    fun ma60At(index: Int): Double = ma60[index].takeIf { it > 0.0 } ?: close[index]

    fun highAt(index: Int): Double = high[index]

    fun lowAt(index: Int): Double = low[index]

    fun volumeAt(index: Int): Double = volume[index]

    fun avgVolume20At(index: Int): Double = avgVol20[index]

    fun drawdownAt(index: Int): Double {
        val hi = high60[index]
        return if (hi > 0.0) (close[index] / hi - 1.0) * 100.0 else 0.0
    }

    fun closePosAt(index: Int): Double {
        val range = high[index] - low[index]
        return if (range > 0.0) ((close[index] - low[index]) / range).coerceIn(0.0, 1.0) else 0.5
    }

    fun streakAt(index: Int): Int = streak[index]

    /** 窗口内 [period] 个值的均值；不足 [period] 返回 0，与 Indicators.averageVolume 的「不足即 0」一致。 */
    private fun rollingMean(values: DoubleArray, period: Int): DoubleArray {
        val out = DoubleArray(values.size)
        var sum = 0.0
        for (index in values.indices) {
            sum += values[index]
            if (index >= period) sum -= values[index - period]
            if (index + 1 >= period) out[index] = sum / period
        }
        return out
    }

    private fun rollingMax(values: DoubleArray, period: Int): DoubleArray {
        val out = DoubleArray(values.size)
        for (index in values.indices) {
            if (index + 1 < period) continue
            var best = values[index - period + 1]
            for (cursor in index - period + 2..index) if (values[cursor] > best) best = values[cursor]
            out[index] = best
        }
        return out
    }

    private fun rollingMin(values: DoubleArray, period: Int): DoubleArray {
        val out = DoubleArray(values.size)
        for (index in values.indices) {
            if (index + 1 < period) continue
            var best = values[index - period + 1]
            for (cursor in index - period + 2..index) if (values[cursor] < best) best = values[cursor]
            out[index] = best
        }
        return out
    }

    /** 前 [days] 日最高价（不含当日）：rolling max 向右移一格。 */
    private fun rollingPriorMax(values: DoubleArray, days: Int): DoubleArray {
        val out = DoubleArray(values.size)
        for (index in values.indices) {
            if (index < days) continue
            var best = values[index - days]
            for (cursor in index - days + 1 until index) if (values[cursor] > best) best = values[cursor]
            out[index] = best
        }
        return out
    }
}
