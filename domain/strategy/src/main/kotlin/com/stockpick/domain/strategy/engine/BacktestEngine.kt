package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.StrategyRules
import java.time.LocalDate

/** 回测参数：窗口、成本、止损语义、每日限仓。 */
data class BacktestConfig(
    val start: LocalDate,
    val end: LocalDate,
    /** 双边成本（佣金 + 印花税 + 滑点），默认 0.25%。 */
    val costRate: Double = 0.0025,
    /** 每日最多开仓几只，0 表示不限。按打分从高到低取。 */
    val maxPerDay: Int = 0,
    /**
     * 止损按收盘价判定（App 的卖出信号就是看收盘）。
     *
     * true：收盘跌破止损价才走，按收盘价成交——盘中插针不会被扫出去；
     * false：盘中最低价触及即走，按止损价成交——更保守，回撤更小但更容易被洗。
     */
    val stopOnClose: Boolean = true,
)

/** 出场原因。 */
enum class ExitReason(val label: String) {
    TAKE_PROFIT("止盈"),
    STOP_LOSS("止损"),
    BREAK_MA("破线"),
    TIME("到期"),
    DATA_END("数据截断"),
}

/** 一笔模拟交易：次日开盘买入，按规则逐日推进出场。 */
data class BacktestTrade(
    val symbol: String,
    val signalDate: LocalDate,
    val entryDate: LocalDate,
    val entryPrice: Double,
    val exitPrice: Double,
    /** 已扣除 [BacktestConfig.costRate] 的净收益（比例，0.05 = +5%）。 */
    val netReturn: Double,
    val holdingDays: Int,
    val reason: ExitReason,
)

/** 回测汇总：胜率、≥5% 占比、平均收益，以及按出场原因的分布。 */
data class BacktestStats(
    val trades: List<BacktestTrade>,
    val hitFiveRate: Double,
    val winRate: Double,
    val averageReturn: Double,
    val averageDays: Double,
    val byReason: Map<ExitReason, List<Double>>,
) {
    companion object {
        const val HIT_THRESHOLD = 0.05

        fun of(trades: List<BacktestTrade>): BacktestStats {
            if (trades.isEmpty()) {
                return BacktestStats(emptyList(), 0.0, 0.0, 0.0, 0.0, emptyMap())
            }
            val returns = trades.map { it.netReturn }
            return BacktestStats(
                trades = trades,
                hitFiveRate = returns.count { it >= HIT_THRESHOLD }.toDouble() / returns.size,
                winRate = returns.count { it > 0.0 }.toDouble() / returns.size,
                averageReturn = returns.average(),
                averageDays = trades.map { it.holdingDays }.average(),
                byReason = trades.groupBy({ it.reason }, { it.netReturn }),
            )
        }
    }
}

/**
 * 回测信号：某只票在某一天通过了选股规则，[score] 用于每日限仓排序。
 * 拆出来是为了让「同一批信号、换不同卖出规则」能反复跑，不必每次重扫全样本。
 */
data class BacktestSignal(
    val symbol: String,
    val index: Int,
    val date: LocalDate,
    val score: Double,
)

/**
 * 逐 bar 回测：信号只用当日及之前的日线，次日开盘入场，之后逐日判定止盈/止损/破线/到期。
 *
 * 不做网络与持久化；与 App 内选股共用同一套 [RuleEvaluator]，避免「验的是一套、跑的是另一套」。
 */
object BacktestEngine {
    private const val PERCENT = 100.0
    private const val MIN_BARS = 62
    private const val MAIN_LIMIT = 0.10
    private const val GEM_LIMIT = 0.20
    private const val LIMIT_NEAR = 0.95

    fun run(
        series: List<KlineSeries>,
        rules: StrategyRules,
        config: BacktestConfig,
    ): BacktestStats = run(scan(series, rules, config), series, rules, config)

    /** 用已经扫好的信号跑一遍出场，方便网格只扫一次信号、多组卖出参数对比。 */
    @Suppress("LongParameterList") // 信号、全样本、规则、配置各一件事，合并成一个对象反而更绕
    fun run(
        signals: List<BacktestSignal>,
        series: List<KlineSeries>,
        rules: StrategyRules,
        config: BacktestConfig,
    ): BacktestStats {
        val barsByCode = series.associate { it.code to it.bars }
        val picked = if (config.maxPerDay > 0) pickDaily(signals, config.maxPerDay) else signals
        val trades = picked.mapNotNull { simulate(barsByCode, it, rules, config) }
        return BacktestStats.of(trades)
    }

    fun scan(
        series: List<KlineSeries>,
        rules: StrategyRules,
        config: BacktestConfig,
    ): List<BacktestSignal> = series.flatMap { scan(it, rules, config) }

    private fun scan(item: KlineSeries, rules: StrategyRules, config: BacktestConfig): List<BacktestSignal> {
        val bars = item.bars
        val out = mutableListOf<BacktestSignal>()
        val priorDays = if (rules.pick.lookback > 0) rules.pick.lookback else FactorCalculator.PRIOR_HIGH_DEFAULT
        for (index in MIN_BARS until bars.size - 1) {
            val date = bars[index].date
            if (date < config.start || date > config.end) continue
            val window = bars.subList(0, index + 1)
            val changePct = Indicators.changeRatio(bars[index].close, bars[index - 1].close) * PERCENT
            val metrics = FactorCalculator.metrics(window, priorDays)
            if (!RuleEvaluator.pickPassed(window, metrics, bars[index].close, changePct, rules.pick)) continue
            out += BacktestSignal(item.code, index, date, FactorCalculator.score(metrics, rules.score))
        }
        return out
    }

    /**
     * 入场价能不能接受。
     *
     * 追高上限走买入规则，保证「回测里能不能买」和 App 里「买点提示」是同一个数；
     * 低开要求必须真的跌到阈值以下，否则这笔直接放弃（不是延后到更低的价位再买）。
     */
    private fun priceAllowed(entry: Double, signalClose: Double, buy: BuyRules): Boolean {
        if (entry >= signalClose * (1.0 + buy.maxGapPct / PERCENT)) return false
        val minGap = buy.minGapPct?.takeIf { it < 0.0 } ?: return true
        return entry <= signalClose * (1.0 + minGap / PERCENT)
    }

    /** 每日只留分数最高的 N 个，模拟有限资金；同分按代码稳定排序。 */
    private fun pickDaily(signals: List<BacktestSignal>, maxPerDay: Int): List<BacktestSignal> =
        signals.groupBy { it.date }.values.flatMap { items ->
            items.sortedWith(compareByDescending<BacktestSignal> { it.score }.thenBy { it.symbol }).take(maxPerDay)
        }

    @Suppress("ReturnCount", "LongParameterList") // 出场判定是短路链，且需要样本/信号/规则/配置四样上下文
    private fun simulate(
        barsByCode: Map<String, List<DailyBar>>,
        candidate: BacktestSignal,
        rules: StrategyRules,
        config: BacktestConfig,
    ): BacktestTrade? {
        val bars = barsByCode[candidate.symbol] ?: return null
        val signalBar = bars[candidate.index]
        val entryBar = bars[candidate.index + 1]
        val entry = entryBar.open
        if (entry <= 0.0) return null
        if (!priceAllowed(entry, signalBar.close, rules.buy)) return null
        if (entry >= signalBar.close * (1.0 + limitOf(candidate.symbol) * LIMIT_NEAR)) return null

        val sell = rules.sell
        val takePrice = entry * (1.0 + sell.takeProfitPct / PERCENT)
        val stopPrice = entry * (1.0 - sell.stopLossPct / PERCENT)
        val hold = sell.holdingDays.coerceAtLeast(1)
        for (offset in 0..hold) {
            val index = candidate.index + 1 + offset
            if (index >= bars.size) break
            val bar = bars[index]
            val stopHit = if (config.stopOnClose) bar.close <= stopPrice else bar.low <= stopPrice
            if (stopHit) {
                val exit = if (config.stopOnClose) bar.close else stopPrice
                if (exit > 0.0) {
                    return trade(candidate, entryBar, entry, exit, offset, ExitReason.STOP_LOSS, config)
                }
            }
            if (bar.high >= takePrice) {
                return trade(candidate, entryBar, entry, takePrice, offset, ExitReason.TAKE_PROFIT, config)
            }
            if (sell.breakMaDays > 0 && offset > 0) {
                val ma = Indicators.ma(bars.subList(0, index + 1), sell.breakMaDays)
                if (ma != null && bar.close < ma) {
                    return trade(candidate, entryBar, entry, bar.close, offset, ExitReason.BREAK_MA, config)
                }
            }
            if (offset == hold) {
                return trade(candidate, entryBar, entry, bar.close, offset, ExitReason.TIME, config)
            }
        }
        return trade(candidate, entryBar, entry, bars.last().close, hold, ExitReason.DATA_END, config)
    }

    @Suppress("LongParameterList") // 交易对象字段较多，单独抽 builder 反而更绕
    private fun trade(
        candidate: BacktestSignal,
        entryBar: DailyBar,
        entry: Double,
        exit: Double,
        offset: Int,
        reason: ExitReason,
        config: BacktestConfig,
    ): BacktestTrade = BacktestTrade(
        symbol = candidate.symbol,
        signalDate = candidate.date,
        entryDate = entryBar.date,
        entryPrice = entry,
        exitPrice = exit,
        netReturn = exit / entry - 1.0 - config.costRate,
        holdingDays = offset,
        reason = reason,
    )

    /** 涨跌停幅度：创业板/科创板 20%，其余 10%。 */
    private fun limitOf(symbol: String): Double {
        val code = symbol.substringBefore('.')
        return if (code.startsWith("300") || code.startsWith("301") || code.startsWith("688")) {
            GEM_LIMIT
        } else {
            MAIN_LIMIT
        }
    }
}