@file:Suppress("MagicNumber") // 回测脚本里的窗口/阈值就是业务常量，抽成常量反而难读

package com.stockpick.domain.strategy.tool

import com.stockpick.domain.strategy.engine.BacktestConfig
import com.stockpick.domain.strategy.engine.BacktestEngine
import com.stockpick.domain.strategy.engine.BacktestSignal
import com.stockpick.domain.strategy.engine.BacktestStats
import com.stockpick.domain.strategy.engine.ExitReason
import com.stockpick.domain.strategy.model.BuyMode
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.StrategyRules
import java.io.File
import java.time.LocalDate

/**
 * 命令行回测：读 CSV 日线 → 跑 [BacktestEngine] → 输出 Markdown。
 *
 * 目的只有一个：让「11 月验证」用的就是 App 里那套规则代码，而不是另写一份 Python 脚本。
 *
 * 用法：
 * ```
 * gradle :domain:strategy:backtest -PbacktestArgs="--start 2026-11-02 --end 2026-11-30"
 * gradle :domain:strategy:backtest -PbacktestArgs="--grid --start 2026-11-02 --end 2026-11-30"
 * ```
 */
@Suppress("TooManyFunctions") // 解析、加载、评估、网格、天花板各司其职
object BacktestCli {
    private const val PERCENT = 100.0
    private const val MIN_TRADES = 15

    private val report = StringBuilder()

    /** 本次运行使用的基线规则，由命令行参数覆盖出厂值后固定。 */
    private var base: StrategyRules = breakoutRules()

    @JvmStatic
    @Suppress("LongMethod") // 命令行入口：解析参数 → 跑回测 → 落文件
    fun main(args: Array<String>) {
        val options = mutableMapOf<String, String>()
        var gridMode = false
        var index = 0
        while (index < args.size) {
            if (args[index] == "--grid") {
                gridMode = true
                index += 1
            } else if (index + 1 < args.size) {
                options[args[index]] = args[index + 1]
                index += 2
            } else {
                index += 1
            }
        }
        val csv = options["--csv"] ?: "tests/backtest/data/klines_2026.csv"
        val start = LocalDate.parse(options["--start"] ?: "2026-11-02")
        val end = LocalDate.parse(options["--end"] ?: "2026-11-30")
        val maxPerDay = options["--max-per-day"]?.toInt() ?: 0
        val stopOnClose = options["--stop-on-close"]?.toBooleanStrictOrNull() ?: true
        val out = options["--out"]

        val file = File(csv)
        if (!file.exists()) {
            println("找不到数据文件：$csv")
            return
        }
        val series = load(file)
        val config = BacktestConfig(start = start, end = end, maxPerDay = maxPerDay, stopOnClose = stopOnClose)
        base = rulesFrom(options)
        line("样本 ${series.size} 只，窗口 $start ~ $end，每日限 $maxPerDay 只，双边成本 0.25%")
        line()
        if (gridMode) {
            grid(series, config)
            ceiling(series, config)
        } else {
            evaluate(series, config)
            ceiling(series, config)
        }
        if (out != null) {
            File(out).apply { parentFile?.mkdirs() }.writeText(report.toString())
            println("已写入 $out")
        } else {
            print(report)
        }
    }

    /** 出厂策略 + 短线/去分位等对照，先看清「每一条参数到底带来多少」。 */
    private fun evaluate(series: List<KlineSeries>, config: BacktestConfig) {
        val final = base
        statsBlock("出厂参数（放量突破 + 低开 1% 才买 + 短线快打）", BacktestEngine.run(series, final, config), final)
        val scalpSell = SellRules(stopLossPct = 3.0, takeProfitPct = 2.5, holdingDays = 4, breakMaDays = 0)
        val scalp = final.copy(sell = scalpSell)
        statsBlock("同一选股 + 1~4 日短线（止盈2.5/止损3/持有4）", BacktestEngine.run(series, scalp, config), scalp)
        val noGap = final.copy(buy = final.buy.copy(minGapPct = null))
        statsBlock("对照：不限低开（开盘即买）", BacktestEngine.run(series, noGap, config), noGap)
        val noStreak = final.copy(pick = final.pick.copy(maxUpStreak = 0))
        statsBlock("对照：去掉连涨上限", BacktestEngine.run(series, noStreak, config), noStreak)
        val noPos = final.copy(pick = final.pick.copy(closePosMin = 0.0))
        statsBlock("对照：去掉收盘分位", BacktestEngine.run(series, noPos, config), noPos)
    }

    /**
     * 参数网格：选股参数扫一遍（信号只算一次），再做卖出参数的笛卡尔积。
     * 排序只看「≥5% 占比」，同时把笔数和平均收益一起打出来，避免被小样本骗。
     */
    @Suppress("LongMethod", "MaxLineLength") // 网格就是三层循环 + 两张表
    private fun grid(series: List<KlineSeries>, config: BacktestConfig) {
        val exits = mutableListOf<SellRules>()
        for (take in listOf(5.5, 6.5, 8.0)) {
            for (stop in listOf(2.5, 3.0, 5.0, 8.0)) {
                for (hold in listOf(3, 5, 10, 20)) {
                    for (breakMa in listOf(0, 5)) {
                        exits += SellRules(
                            stopLossPct = stop,
                            takeProfitPct = take,
                            holdingDays = hold,
                            breakMaDays = breakMa,
                        )
                    }
                }
            }
        }
        val rows = mutableListOf<GridRow>()
        for (lookback in listOf(10, 15, 20, 30)) {
            for (vol in listOf(1.5, 2.0)) {
                for (pos in listOf(0.5, 0.7, 0.85)) {
                    for (chgMax in listOf(7.0, 9.5)) {
                        val rules = base.copy(pick = base.pick.copy(
                            lookback = lookback,
                            volumeMultiple = vol,
                            closePosMin = pos,
                            changeMaxPct = chgMax,
                        ))
                        val signals: List<BacktestSignal> = BacktestEngine.scan(series, rules, config)
                        if (signals.size < MIN_TRADES) continue
                        for (sell in exits) {
                            val stats = BacktestEngine.run(signals, series, rules.copy(sell = sell), config)
                            rows += GridRow(lookback, vol, pos, chgMax, sell, stats)
                        }
                    }
                }
            }
        }
        line("## 网格：按 ≥5% 占比排序（笔数 ≥ $MIN_TRADES）")
        line()
        line(GRID_HEADER)
        line(GRID_DIVIDER)
        rows.sortedWith(
            compareByDescending<GridRow> { it.stats.hitFiveRate }.thenByDescending { it.stats.averageReturn },
        )
            .take(15).forEach { line(gridRow(it)) }
        line()
        line("## 网格：按平均收益排序")
        line()
        line(GRID_HEADER)
        line(GRID_DIVIDER)
        rows.sortedByDescending { it.stats.averageReturn }.take(10).forEach { line(gridRow(it)) }
        line()
        val best = rows.maxOfOrNull { it.stats.hitFiveRate } ?: 0.0
        line("网格最优 ≥5% 占比：${pct(best)}；共 ${rows.size} 组组合。")
    }

    private const val GRID_HEADER =
        "| 突破天数 | 量能倍数 | 收盘分位 | 涨幅上限 | 止盈/止损/持有/破线 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |"
    private const val GRID_DIVIDER =
        "| --- | --- | --- | --- | --- | --- | --- | --- | --- |"

    private fun gridRow(row: GridRow): String {
        val sell = row.sell
        val exit = "${fmt(sell.takeProfitPct)}/${fmt(sell.stopLossPct)}/${sell.holdingDays}/" +
            if (sell.breakMaDays > 0) "${sell.breakMaDays}日" else "不限"
        return "| ${row.lookback} | ${fmt(row.vol)} | ${pos(row.pos)} | ${fmt(row.chgMax)} | $exit | " +
            "${row.stats.trades.size} | ${pct(row.stats.hitFiveRate)} | ${pct(row.stats.winRate)} | " +
            "${signed(row.stats.averageReturn)} |"
    }

    /** 网格一行：选股参数 + 卖出参数 + 统计结果。 */
    data class GridRow(
        val lookback: Int,
        val vol: Double,
        val pos: Double,
        val chgMax: Double,
        val sell: SellRules,
        val stats: BacktestStats,
    )

    /**
     * 与 App 出厂预设一致（M13 归因后重标）：60 日新高 + 量能 3~6 倍 + 涨幅 3~7% +
     * 收盘分位 0.5 + 距 20 日线 6~15% + 连涨不超过 4 天；次日开盘要低开 1% 以上才买，
     * 止盈 5.5% / 收盘止损 6% / 最多持有 30 日。
     *
     * 参数来自 2024-07 ~ 2026-12（29 个月、1012 只）的赢亏归因：亏单平均连涨 4.4 天、
     * 赢单 3.4 天；无条件开盘买的胜率 72%，等到低开 1% 再接是 83%。
     */
    fun breakoutRules(): StrategyRules = StrategyRules(
        pick = PickRules(
            period = 20,
            breakoutPct = 0.5,
            lookback = 60,
            volumeMultiple = 3.0,
            volumeMaxMultiple = 6.0,
            changeMinPct = 3.0,
            changeMaxPct = 7.0,
            closePosMin = 0.5,
            ma20DistMinPct = 6.0,
            ma20DistMaxPct = 15.0,
            maxUpStreak = 4,
        ),
        buy = BuyRules(mode = BuyMode.NEXT_OPEN, maxGapPct = 0.0, minGapPct = -1.0),
        sell = SellRules(stopLossPct = 6.0, takeProfitPct = 5.5, holdingDays = 30, breakMaDays = 0),
        score = ScoreRules(
            trendWeight = 0.0,
            momentumWeight = 20.0,
            volumeWeight = 0.0,
            positionWeight = 15.0,
            breakoutWeight = 30.0,
            surgeWeight = 35.0,
        ),
    )

    /** 命令行覆盖出厂参数：`--lookback 15 --vol 2.0 --pos 0.7 --take 5.5 --stop 3 --hold 10`。 */
    private fun rulesFrom(options: Map<String, String>): StrategyRules {
        val base = breakoutRules()
        val pick = base.pick.copy(
            lookback = options["--lookback"]?.toInt() ?: base.pick.lookback,
            volumeMultiple = options["--vol"]?.toDouble() ?: base.pick.volumeMultiple,
            volumeMaxMultiple = options["--vol-cap"]?.toDouble() ?: base.pick.volumeMaxMultiple,
            closePosMin = options["--pos"]?.toDouble() ?: base.pick.closePosMin,
            changeMinPct = options["--chg-min"]?.toDouble() ?: base.pick.changeMinPct,
            changeMaxPct = options["--chg-max"]?.toDouble() ?: base.pick.changeMaxPct,
            ma20DistMinPct = options["--dist20-min"]?.toDouble() ?: base.pick.ma20DistMinPct,
            ma20DistMaxPct = options["--dist20-max"]?.toDouble() ?: base.pick.ma20DistMaxPct,
            maxUpStreak = options["--up-streak"]?.toInt() ?: base.pick.maxUpStreak,
            maxRangePct = options["--range-max"]?.toDouble() ?: base.pick.maxRangePct,
        )
        val sell = base.sell.copy(
            takeProfitPct = options["--take"]?.toDouble() ?: base.sell.takeProfitPct,
            stopLossPct = options["--stop"]?.toDouble() ?: base.sell.stopLossPct,
            holdingDays = options["--hold"]?.toInt() ?: base.sell.holdingDays,
            breakMaDays = options["--break-ma"]?.toInt() ?: base.sell.breakMaDays,
        )
        val buy = base.buy.copy(
            maxGapPct = options["--max-gap"]?.toDouble() ?: base.buy.maxGapPct,
            minGapPct = options["--min-gap"]?.toDouble()?.let { -kotlin.math.abs(it) } ?: base.buy.minGapPct,
        )
        return base.copy(pick = pick, sell = sell, buy = buy)
    }

    /**
     * 天花板：信号入场后 5/10/20 日内「最高价曾经触及 +5%」的比例。
     *
     * 这是任何止盈规则都不可能超越的上界——不管怎么调止损止盈，能做到「≥5% 收益」的笔数
     * 也超不过「价格曾经涨到过 +5%」的笔数。用它说明 90% 目标的物理上限。
     */
    private fun ceiling(series: List<KlineSeries>, config: BacktestConfig) {
        val rules = base
        val signals = BacktestEngine.scan(series, rules, config)
        val barsByCode = series.associate { it.code to it.bars }
        line("### 天花板：入场后最高价触及 +5% 的比例（信号 ${signals.size} 笔）")
        line()
        line("| 观察窗口 | 触及 +5% | 占比 |")
        line("| --- | --- | --- |")
        for (horizon in listOf(5, 10, 20)) {
            var hits = 0
            var total = 0
            for (signal in signals) {
                val bars = barsByCode[signal.symbol] ?: continue
                val entryIndex = signal.index + 1
                if (entryIndex >= bars.size) continue
                val entry = bars[entryIndex].open
                if (entry <= 0.0) continue
                total += 1
                val last = minOf(entryIndex + horizon, bars.size - 1)
                val peak = (entryIndex..last).maxOf { bars[it].high }
                if (peak >= entry * 1.05) hits += 1
            }
            line("| $horizon 日 | $hits/$total | ${if (total > 0) pct(hits.toDouble() / total) else "-"} |")
        }
        line()
        line("结论：止盈规则再松，能兑现 ≥5% 的比例也不会超过上表；90% 在这些样本上不可达。")
        line()
    }

    private fun statsBlock(title: String, stats: BacktestStats, rules: StrategyRules) {
        line("### $title")
        line()
        line("| 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |")
        line("| --- | --- | --- | --- | --- |")
        if (stats.trades.isEmpty()) {
            line("| 0 | - | - | - | - |")
            line()
            return
        }
        line(
            "| ${stats.trades.size} | ${pct(stats.hitFiveRate)} | ${pct(stats.winRate)} | " +
                "${signed(stats.averageReturn)} | ${fmt(stats.averageDays)} |",
        )
        line()
        line("| 出场 | 笔数 | 平均收益 |")
        line("| --- | --- | --- |")
        for (reason in ExitReason.entries) {
            val returns = stats.byReason[reason] ?: continue
            line("| ${reason.label} | ${returns.size} | ${signed(returns.average())} |")
        }
        line()
        line("规则：${describe(rules)}")
        line()
    }

    private fun describe(rules: StrategyRules): String {
        val pick = rules.pick
        val sell = rules.sell
        val dist = "距MA20 ${pick.ma20DistMinPct ?: "-∞"}~${pick.ma20DistMaxPct ?: "+∞"}%"
        val streak = if (pick.maxUpStreak > 0) " · 连涨≤${pick.maxUpStreak}日" else ""
        val minGap = rules.buy.minGapPct?.takeIf { it < 0.0 }?.let { " · 低开≥${fmt(-it)}%才买" } ?: ""
        return "选股 ${pick.lookback}日新高+${fmt(pick.breakoutPct)}% · " +
            "量能${fmt(pick.volumeMultiple)}~${fmt(pick.volumeMaxMultiple)}倍 · " +
            "涨幅${fmt(pick.changeMinPct ?: 0.0)}~${fmt(pick.changeMaxPct ?: 0.0)}% · " +
            "收盘分位≥${pos(pick.closePosMin)} · $dist$streak · 追高≤${fmt(rules.buy.maxGapPct)}%$minGap；" +
            "卖出 止盈${fmt(sell.takeProfitPct)}%/止损${fmt(sell.stopLossPct)}%/" +
            "持有${sell.holdingDays}日/破${sell.breakMaDays}日线"
    }

    private fun load(file: File): List<KlineSeries> {
        val grouped = linkedMapOf<String, MutableList<DailyBar>>()
        file.bufferedReader().useLines { lines ->
            lines.drop(1).forEach { line ->
                val cells = line.split(',')
                if (cells.size < 7) return@forEach
                val bar = runCatching {
                    DailyBar(
                        date = LocalDate.parse(cells[1]),
                        open = cells[2].toDouble(),
                        high = cells[3].toDouble(),
                        low = cells[4].toDouble(),
                        close = cells[5].toDouble(),
                        volume = cells[6].toDouble().toLong(),
                        amount = cells.getOrNull(7)?.toDoubleOrNull() ?: 0.0,
                    )
                }.getOrNull() ?: return@forEach
                grouped.getOrPut(cells[0]) { mutableListOf() } += bar
            }
        }
        return grouped.map { (code, bars) -> KlineSeries(code, code, bars.sortedBy { it.date }) }
    }

    private fun line(text: String = "") {
        report.append(text).append('\n')
    }

    private fun fmt(value: Double): String = String.format("%.1f", value)

    private fun pos(value: Double): String = String.format("%.2f", value)

    private fun pct(value: Double): String = String.format("%.1f%%", value * PERCENT)

    private fun signed(value: Double): String = String.format("%+.2f%%", value * PERCENT)
}
