package com.stockpick.domain.strategy.engine

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.strategy.model.IndexFacts
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.QuoteFacts
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.model.StrategyResult
import com.stockpick.domain.strategy.model.StrategyRules

/**
 * 策略引擎：把一只股票的日线 + 用户规则，算成一条可排序的结论。
 *
 * 不做网络、不做持久化、不碰 UI，纯粹可单测。
 */
object StrategyEngine {
    /** 60 日指标 + 当日涨跌至少需要 62 根；再叠加用户周期。 */
    private const val MIN_BARS = 62
    private const val PERCENT = 100.0

    /**
     * @param costPrice 持仓成本：非空时卖出信号与盈亏都按它算；为空则用 holdingDays 前收盘模拟。
     * @param facts 行情档案侧的换手率/PE/PB，条件筛选用到；缺省表示库里没有，判定时按「缺失」处理。
     * @param index 大盘当日快照：个股模式策略的「环境档」条件用它；null 表示指数没取到。
     */
    @Suppress("LongParameterList") // 日线、规则、成本、档案快照四个入参互不重叠，打包反而多一层
    fun evaluate(
        series: KlineSeries,
        rules: StrategyRules = StrategyRules(),
        costPrice: Double? = null,
        facts: QuoteFacts = QuoteFacts(),
        index: IndexFacts? = null,
    ): Outcome<StrategyResult> {
        val bars = series.bars
        val need = maxOf(MIN_BARS, rules.pick.period + 2)
        if (bars.size < need) {
            return Outcome.Failure(
                AppError.DataUnavailable(series.code, "日线不足：${bars.size}/$need"),
            )
        }
        val close = bars.last().close
        val changePct = Indicators.changeRatio(close, bars[bars.size - 2].close) * PERCENT
        val priorDays = if (rules.pick.lookback > 0) rules.pick.lookback else FactorCalculator.PRIOR_HIGH_DEFAULT
        val metrics = FactorCalculator.metrics(bars, priorDays)
        val score = FactorCalculator.score(metrics, rules.score)
        val filterNote = FilterEvaluator.reject(metrics, changePct, rules.filter, facts)
        val signals = buildList {
            if (RuleEvaluator.pickPassed(bars, metrics, close, changePct, rules.pick, index)) add(SignalTag.PICK)
            if (RuleEvaluator.buyHit(metrics, close, rules.buy)) add(SignalTag.BUY)
            addAll(RuleEvaluator.sellHits(bars, rules.sell, costPrice))
        }
        // 入选取「选股策略命中」与「条件筛选全过」的交集：两关都过才算入选。
        val pickOk = if (rules.pick.enabled) SignalTag.PICK in signals else true
        val passed = pickOk && filterNote == null
        return Outcome.Success(
            StrategyResult(
                code = series.code,
                name = series.name ?: series.code,
                last = close,
                changePct = changePct,
                score = score,
                passed = passed,
                signals = signals,
                metrics = metrics,
                bars = bars.takeLast(StrategyResult.CHART_BARS),
                costPrice = costPrice,
                pnlPct = costPrice?.takeIf { it > 0.0 }?.let { Indicators.changeRatio(close, it) * PERCENT },
                filterNote = filterNote,
            ),
        )
    }

    /** 高分在前；同分按代码稳定排序，便于对比两次运行。 */
    fun rank(results: List<StrategyResult>): List<StrategyResult> =
        results.sortedWith(compareByDescending<StrategyResult> { it.score }.thenBy { it.code })
}
