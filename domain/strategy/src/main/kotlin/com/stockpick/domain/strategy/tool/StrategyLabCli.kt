@file:Suppress("MagicNumber") // 参数网格与百分比换算就是业务常量

package com.stockpick.domain.strategy.tool

import com.stockpick.domain.strategy.engine.BacktestConfig
import com.stockpick.domain.strategy.engine.BacktestEngine
import com.stockpick.domain.strategy.engine.BacktestSignal
import com.stockpick.domain.strategy.engine.BacktestStats
import com.stockpick.domain.strategy.engine.FilterEvaluator
import com.stockpick.domain.strategy.engine.FactorCalculator
import com.stockpick.domain.strategy.engine.RuleEvaluator
import com.stockpick.domain.strategy.model.BuyMode
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.FilterRules
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.QuoteFacts
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.StrategyRules
import java.io.File
import java.time.LocalDate

/**
 * 全市场策略实验室：漏斗诊断、候选策略横评、参数搜索。
 *
 * 与 [BacktestCli] 的分工：
 * - 本工具只负责「找出哪些条件把信号杀光了」「哪一组参数在全样本上更稳」；
 * - 收益/胜率的最终数字仍走 [BacktestEngine]，成交模拟与 App 卖出判定同一份代码。
 *
 * 用法：
 * ```
 * gradle :domain:strategy:lab -PlabArgs="--mode funnel --start 2026-07-01 --end 2026-12-25"
 * gradle :domain:strategy:lab -PlabArgs="--mode suite  --start 2026-07-01 --end 2026-12-25"
 * gradle :domain:strategy:lab -PlabArgs="--mode sweep  --start 2026-07-01 --end 2026-12-25"
 * ```
 */
@Suppress("TooManyFunctions", "LargeClass") // 诊断、横评、搜索三块共用一套加载与格式化，拆文件反而绕
object StrategyLabCli {
    private const val PERCENT = 100.0
    private const val YI = 100_000_000.0
    private const val MIN_TRADES = 120
    private const val TRAIN_END = "2026-09-30"

    private val report = StringBuilder()
    private var tables: List<BarTable> = emptyList()
    private var series: List<KlineSeries> = emptyList()

    @JvmStatic
    fun main(args: Array<String>) {
        val options = parse(args)
        val csv = options["--csv"] ?: "tests/backtest/data/klines_all_a.csv"
        val start = LocalDate.parse(options["--start"] ?: "2026-07-01")
        val end = LocalDate.parse(options["--end"] ?: "2026-12-25")
        val mode = options["--mode"] ?: "funnel"
        val out = options["--out"]
        val file = File(csv)
        if (!file.exists()) {
            println("找不到数据文件：$csv")
            return
        }
        val loaded = load(file)
        series = loaded.map { it.second }
        tables = loaded.map { it.first }
        line("样本 ${tables.size} 只，窗口 $start ~ $end，双边成本 0.25%，训练/验证切分 $TRAIN_END")
        line()
        when (mode) {
            "funnel" -> funnel(Factory.rules(), start, end)
            "suite" -> suite(start, end)
            "sweep" -> sweep(start, end)
            else -> line("未知模式：$mode（可选 funnel / suite / sweep）")
        }
        if (out != null) {
            File(out).apply { parentFile?.mkdirs() }.writeText(report.toString())
            println("已写入 $out")
        } else {
            print(report)
        }
    }

    // ---------------------------------------------------------------- 漏斗诊断

    /** 出厂放量突破逐条条件的通过人数：先看哪一条把 5000 只杀到 0。 */
    @Suppress("LongMethod") // 漏斗就是一条条往下数，拆开看不出级联
    private fun funnel(rules: StrategyRules, start: LocalDate, end: LocalDate) {
        val pick = rules.pick
        val days = tradingDays(start, end)
        val dayIndex = days.withIndex().associate { it.value to it.index }
        val perDay = IntArray(days.size)
        val layers = namedLayers(pick)
        val counts = LongArray(layers.size + 1)
        val barDays = LongArray(layers.size + 1)
        var barDayTotal = 0L
        for (table in tables) {
            for (index in 0 until table.size) {
                if (table.date(index) < start || table.date(index) > end) continue
                if (index < 61) continue
                barDayTotal += 1
                var pass = true
                for ((layer, entry) in layers.withIndex()) {
                    if (!pass) break
                    pass = entry.second(table, index)
                    if (pass) counts[layer] += 1
                }
                if (pass) {
                    counts[layers.size] += 1
                    perDay[dayIndex[table.date(index)] ?: 0] += 1
                }
            }
        }
        line("### 漏斗（出厂放量突破，逐层累计通过）")
        line()
        line("| 层 | 条件 | 通过（股票·日） | 占全样本 |")
        line("| --- | --- | --- | --- |")
        line("| 0 | 全样本（有 62 根日线） | $barDayTotal | 100.0% |")
        for ((index, layer) in layers.withIndex()) {
            line("| ${index + 1} | ${layer.first} | ${counts[index]} | ${share(counts[index], barDayTotal)} |")
        }
        line("| 合计 | 全部条件同时成立 | ${counts[layers.size]} | ${share(counts[layers.size], barDayTotal)} |")
        line()
        val zeros = perDay.count { it == 0 }
        val sorted = perDay.sorted()
        line(
            "窗口 ${days.size} 个交易日：0 只入选 $zeros 天，" +
                "中位 ${sorted.getOrNull(sorted.size / 2) ?: 0} 只/天，" +
                "最多 ${sorted.lastOrNull() ?: 0} 只/天，合计 ${perDay.sum()} 笔信号。",
        )
        line()
        line("| 每日入选只数区间 | 天数 |")
        line("| --- | --- |")
        for ((label, range) in buckets()) {
            line("| $label | ${perDay.count { it in range }} |")
        }
        line()
        lastDayDiagnosis(rules, end, barDayTotal)
        ceiling(rules, start, end)
    }

    /** 最后一交易日的失败原因分布：直接回答「为什么跑 1000+ 只一只都不入选」。 */
    private fun lastDayDiagnosis(rules: StrategyRules, end: LocalDate, barDayTotal: Long) {
        val lastDate = tables.flatMap { table -> table.bars.map { it.date } }.maxOrNull() ?: end
        val reasons = linkedMapOf<String, Int>()
        var evaluated = 0
        val near = mutableListOf<Pair<String, String>>()
        for (table in tables) {
            val index = table.bars.indexOfLast { it.date <= lastDate }
            if (index < 61) continue
            evaluated += 1
            val window = table.bars.subList(0, index + 1)
            val metrics = FactorCalculator.metrics(window, rules.pick.lookback.coerceAtLeast(1))
            val change = table.changeAt(index)
            val failure = RuleEvaluator.pickFailure(window, metrics, table.closeAt(index), change, rules.pick)
            if (failure == null) {
                near += table.code to "全部通过"
                continue
            }
            val key = failure.substringBefore(" ").substringBefore("（").substringBefore("：").take(12)
            reasons[key] = (reasons[key] ?: 0) + 1
        }
        line("### 最后交易日 $lastDate 的失败原因（评估 $evaluated 只，全样本 $barDayTotal 股票·日）")
        line()
        line("| 第一条没满足的条件 | 只数 | 占比 |")
        line("| --- | --- | --- |")
        reasons.entries.sortedByDescending { it.value }.take(10)
            .forEach { line("| ${it.key} | ${it.value} | ${share(it.value.toLong(), evaluated.toLong())} |") }
        line()
        near.take(5).forEach { line("- 通过：${it.first} ${it.second}") }
        line()
    }

    /** 天花板：信号入场后 5/10 日内最高价触及 +5% 的比例。 */
    private fun ceiling(rules: StrategyRules, start: LocalDate, end: LocalDate) {
        val config = BacktestConfig(start = start, end = end)
        val signals = scanAll(rules, start, end, keepAll = true)
        line("### 天花板：信号后最高价触及 +5% 的比例（信号 ${signals.size} 笔）")
        line()
        line("| 观察窗口 | 触及 +5% | 占比 |")
        line("| --- | --- | --- |")
        val barsByCode = series.associate { it.code to it.bars }
        for (horizon in listOf(3, 5, 10)) {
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
                if ((entryIndex..last).maxOf { bars[it].high } >= entry * 1.05) hits += 1
            }
            line("| $horizon 日 | $hits/$total | ${if (total > 0) pct(hits.toDouble() / total) else "-"} |")
        }
        line()
        line("回测配置：${config.costRate * PERCENT}% 双边成本。")
        line()
    }

    // ---------------------------------------------------------------- 候选横评

    private fun suite(start: LocalDate, end: LocalDate) {
        line("### 候选策略横评（同一套 BacktestEngine 出场）")
        line()
        line(
            "| 候选 | 笔数 | 胜率 | ≥5% | 平均收益 | 均持有 | 训练笔数/胜率/≥5% | 验证笔数/胜率/≥5% |",
        )
        line("| --- | --- | --- | --- | --- | --- | --- | --- |")
        for (candidate in Factory.candidates()) {
            val all = runStats(candidate.rules, start, end)
            val train = runStats(candidate.rules, start, LocalDate.parse(TRAIN_END))
            val valid = runStats(candidate.rules, LocalDate.parse(TRAIN_END).plusDays(1), end)
            line(
                "| ${candidate.name} | ${all.trades.size} | ${pct(all.winRate)} | ${pct(all.hitFiveRate)} | " +
                    "${signed(all.averageReturn)} | ${fmt(all.averageDays)} | " +
                    "${cell(train)} | ${cell(valid)} |",
            )
        }
        line()
        line(Factory.note)
        line()
    }

    // ---------------------------------------------------------------- 参数搜索

    /** 选股网格 → 信号只扫一次，再套卖出网格，按验证段 ≥5% 占比排序。 */
    @Suppress("LongMethod") // 三层循环 + 两张排序表
    private fun sweep(start: LocalDate, end: LocalDate) {
        val trainEnd = LocalDate.parse(TRAIN_END)
        val picks = Factory.pickGrid()
        val sells = Factory.sellGrid()
        val config = BacktestConfig(start = start, end = end)
        val dayCount = tradingDays(start, end).size.toDouble()
        val rows = mutableListOf<Row>()
        for ((pickIndex, pick) in picks.withIndex()) {
            val rules = Factory.rules().copy(pick = pick, buy = Factory.buyFor(pick))
            val signals = scanAll(rules, start, end)
            if (signals.size < MIN_TRADES) continue
            for (sell in sells) {
                val withSell = rules.copy(sell = sell)
                val stats = BacktestEngine.run(signals, series, withSell, config)
                if (stats.trades.isEmpty()) continue
                val train = BacktestStats.of(stats.trades.filter { it.entryDate <= trainEnd })
                val valid = BacktestStats.of(stats.trades.filter { it.entryDate > trainEnd })
                if (valid.trades.size < 20) continue
                rows += Row(pickIndex, pick, sell, stats, train, valid, signals.size / dayCount)
            }
            println("pick ${pickIndex + 1}/${picks.size} 完成，累计 ${rows.size} 组")
        }
        line("### 参数搜索：按验证段 ≥5% 占比排序（验证段 ≥20 笔，笔数 ≥ $MIN_TRADES）")
        line()
        line(ROW_HEADER)
        line(ROW_DIVIDER)
        rows.sortedWith(
            compareByDescending<Row> { it.valid.hitFiveRate }
                .thenByDescending { it.valid.winRate }
                .thenByDescending { it.all.trades.size },
        ).take(15).forEach { line(rowLine(it)) }
        line()
        line("### 参数搜索：按验证段平均收益排序")
        line()
        line(ROW_HEADER)
        line(ROW_DIVIDER)
        rows.sortedByDescending { it.valid.averageReturn }.take(10).forEach { line(rowLine(it)) }
        line()
        line("### 覆盖度：每组参数每天平均入选几只（解决「一只都不选」优先看这列）")
        line()
        line("| 20日新高 | 量能 | 涨幅 | 分位 | 距MA20 | 连涨 | 信号/日 | 笔数 | 胜率 | ≥5% | 平均收益 |")
        line("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
        rows.sortedByDescending { it.coverage }.take(10).forEach { row ->
            line(
                "| ${row.pick.lookback} | ${fmt(row.pick.volumeMultiple)}~${fmt(row.pick.volumeMaxMultiple)} | " +
                    "${fmt(row.pick.changeMinPct ?: 0.0)}~${fmt(row.pick.changeMaxPct ?: 0.0)} | " +
                    "${pos(row.pick.closePosMin)} | ${dist(row.pick)} | ${row.pick.maxUpStreak} | " +
                    "${fmt(row.coverage)} | ${row.all.trades.size} | ${pct(row.all.winRate)} | " +
                    "${pct(row.all.hitFiveRate)} | ${signed(row.all.averageReturn)} |",
            )
        }
        line()
    }

    private const val ROW_HEADER =
        "| 选股 | 卖出 | 笔数 | 胜率 | ≥5% | 平均收益 | 训练≥5% | 验证≥5% | 验证平均 | 信号/日 |"
    private const val ROW_DIVIDER = "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |"

    private fun rowLine(row: Row): String =
        "| ${describePick(row.pick)} | ${describeSell(row.sell)} | ${row.all.trades.size} | " +
            "${pct(row.all.winRate)} | ${pct(row.all.hitFiveRate)} | ${signed(row.all.averageReturn)} | " +
            "${pct(trainHit(row))} | ${pct(row.valid.hitFiveRate)} | ${signed(row.valid.averageReturn)} | " +
            "${fmt(row.coverage)} |"

    private fun trainHit(row: Row): Double = row.train.hitFiveRate

    /** 一组规则：先按 BarTable 快速过筛（与引擎同口径），成交模拟仍交给 BacktestEngine。 */
    @Suppress("LongParameterList") // 扫描入口就这四件：规则、窗口、是否留全量信号
    private fun scanAll(
        rules: StrategyRules,
        start: LocalDate,
        end: LocalDate,
        keepAll: Boolean = false,
    ): List<BacktestSignal> {
        val lookback = rules.pick.lookback.coerceAtLeast(1)
        val filter = backtestFilter(rules.filter)
        return tables.flatMap { table ->
            val out = mutableListOf<BacktestSignal>()
            for (index in 61 until table.size - 1) {
                val date = table.date(index)
                if (date < start || date > end) continue
                if (!table.pickHit(index, rules.pick, lookback)) continue
                val rejected = FilterEvaluator.reject(
                    table.metrics(index, lookback),
                    table.changeAt(index),
                    filter,
                    QuoteFacts(turnoverRate = table.turnoverAt(index)),
                )
                if (rejected != null) continue
                out += BacktestSignal(table.code, index, date, 0.0)
            }
            out
        }
    }

    private fun runStats(rules: StrategyRules, start: LocalDate, end: LocalDate): BacktestStats {
        val config = BacktestConfig(start = start, end = end)
        return BacktestEngine.run(scanAll(rules, start, end), series, rules, config)
    }

    private fun cell(stats: BacktestStats): String =
        if (stats.trades.isEmpty()) "0/-/-" else "${stats.trades.size}/${pct(stats.winRate)}/${pct(stats.hitFiveRate)}"

    /** 回测里 PE/PB 没有历史数据，清零这两条，避免把「缺失」误判成「不达标」。 */
    private fun backtestFilter(rules: FilterRules): FilterRules =
        if (!rules.enabled) rules else rules.copy(minPe = 0.0, maxPe = 0.0, minPb = 0.0, maxPb = 0.0)

    // ---------------------------------------------------------------- 数据与格式

    private fun load(file: File): List<Pair<BarTable, KlineSeries>> {
        val grouped = linkedMapOf<String, MutableList<DailyBar>>()
        file.bufferedReader().useLines { lines ->
            lines.drop(1).forEach { row ->
                val cells = row.split(',')
                if (cells.size < 9) return@forEach
                val bar = runCatching {
                    DailyBar(
                        date = LocalDate.parse(cells[1]),
                        open = cells[2].toDouble(),
                        high = cells[3].toDouble(),
                        low = cells[4].toDouble(),
                        close = cells[5].toDouble(),
                        volume = cells[6].toDouble().toLong(),
                        amount = cells[7].toDoubleOrNull() ?: 0.0,
                        turnoverRate = cells[8].toDoubleOrNull() ?: 0.0,
                    )
                }.getOrNull() ?: return@forEach
                grouped.getOrPut(cells[0]) { mutableListOf() } += bar
            }
        }
        return grouped.map { (code, bars) ->
            val sorted = bars.sortedBy { it.date }
            BarTable(code, sorted) to KlineSeries(code, code, sorted)
        }
    }

    private fun tradingDays(start: LocalDate, end: LocalDate): List<LocalDate> =
        tables.asSequence().flatMap { table -> table.bars.asSequence().map { it.date } }
            .filter { it in start..end }.distinct().sorted().toList()

    private fun namedLayers(pick: PickRules): List<Pair<String, (BarTable, Int) -> Boolean>> {
        val lookback = pick.lookback.coerceAtLeast(1)
        return listOf(
            "量能 ≥ ${fmt(pick.volumeMultiple)} 倍" to { t: BarTable, i: Int ->
                t.avgVolume20At(i) > 0.0 && t.volumeAt(i) >= t.avgVolume20At(i) * pick.volumeMultiple
            },
            "量能 ≤ ${fmt(pick.volumeMaxMultiple)} 倍" to { t, i ->
                pick.volumeMaxMultiple <= 0.0 || t.avgVolume20At(i) <= 0.0 ||
                    t.volumeAt(i) <= t.avgVolume20At(i) * pick.volumeMaxMultiple
            },
            "创 ${pick.lookback} 日新高" to { t, i ->
                t.closeAt(i) > t.priorHigh(i, lookback) * (1.0 + pick.breakoutPct / PERCENT)
            },
            "涨幅 ${fmt(pick.changeMinPct ?: 0.0)}~${fmt(pick.changeMaxPct ?: 0.0)}%" to { t, i ->
                val chg = t.changeAt(i)
                (pick.changeMinPct?.let { chg >= it } ?: true) && (pick.changeMaxPct?.let { chg <= it } ?: true)
            },
            "收盘分位 ≥ ${pos(pick.closePosMin)}" to { t, i -> t.closePosAt(i) >= pick.closePosMin },
            "距MA20 ${fmt(pick.ma20DistMinPct ?: 0.0)}~${fmt(pick.ma20DistMaxPct ?: 0.0)}%" to { t, i ->
                val dist = (t.closeAt(i) / t.ma20At(i) - 1.0) * PERCENT
                (pick.ma20DistMinPct?.let { dist >= it } ?: true) && (pick.ma20DistMaxPct?.let { dist <= it } ?: true)
            },
            "连涨 ≤ ${pick.maxUpStreak} 日" to { t, i -> pick.maxUpStreak <= 0 || t.streakAt(i) <= pick.maxUpStreak },
        )
    }

    private fun buckets(): List<Pair<String, IntRange>> = listOf(
        "0" to 0..0,
        "1~2" to 1..2,
        "3~5" to 3..5,
        "6~10" to 6..10,
        "11+" to 11..Int.MAX_VALUE,
    )

    private fun describePick(pick: PickRules): String =
        "${pick.lookback}日新高·量${fmt(pick.volumeMultiple)}~${fmt(pick.volumeMaxMultiple)}" +
            "·涨${fmt(pick.changeMinPct ?: 0.0)}~${fmt(pick.changeMaxPct ?: 0.0)}·位${pos(pick.closePosMin)}" +
            "·距${dist(pick)}·连${pick.maxUpStreak}"

    private fun describeSell(sell: SellRules): String =
        "${fmt(sell.takeProfitPct)}/${fmt(sell.stopLossPct)}/${sell.holdingDays}"

    private fun dist(pick: PickRules): String =
        "${fmt(pick.ma20DistMinPct ?: 0.0)}~${fmt(pick.ma20DistMaxPct ?: 0.0)}"

    private fun parse(args: Array<String>): Map<String, String> {
        val map = mutableMapOf<String, String>()
        var index = 0
        while (index + 1 < args.size) {
            map[args[index]] = args[index + 1]
            index += 2
        }
        return map
    }

    private fun share(part: Long, total: Long): String =
        if (total <= 0) "-" else String.format("%.2f%%", part.toDouble() / total * PERCENT)

    private fun pct(value: Double): String = String.format("%.1f%%", value * PERCENT)

    private fun signed(value: Double): String = String.format("%+.2f%%", value * PERCENT)

    private fun fmt(value: Double): String = String.format("%.2f", value).trimEnd('0').trimEnd('.')

    private fun pos(value: Double): String = String.format("%.2f", value)

    private fun line(text: String = "") {
        report.append(text).append('\n')
    }

    private data class Row(
        val pickIndex: Int,
        val pick: PickRules,
        val sell: SellRules,
        val all: BacktestStats,
        val train: BacktestStats,
        val valid: BacktestStats,
        val coverage: Double,
    )

    /** 出厂规则与候选清单：探索阶段的口径集中在这里，最终选中哪一组再落到 ManageDefaults。 */
    private object Factory {
        const val NOTE = "均线突破为 M5 旧口径对照；首板/尾盘两组只在日线回测上近似（尾盘用次日开盘代替尾盘成交）。"
        val note: String get() = NOTE
        fun rules(): StrategyRules = StrategyRules(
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
            sell = SellRules(stopLossPct = 6.0, takeProfitPct = 5.5, holdingDays = 30),
            score = ScoreRules(
                trendWeight = 0.0,
                momentumWeight = 20.0,
                volumeWeight = 0.0,
                positionWeight = 15.0,
                breakoutWeight = 30.0,
                surgeWeight = 35.0,
            ),
        )

        fun candidates(): List<Candidate> = listOf(
            Candidate("出厂·放量突破", rules()),
            Candidate("A 20日新高·温和放量·低开1%", rules().copy(pick = pickA(), sell = sell(5.5, 6.0, 30))),
            Candidate("B 同上·1~4日短线", rules().copy(pick = pickA(), sell = sell(2.5, 3.0, 4))),
            Candidate("C 低位启动·小涨放量", rules().copy(pick = pickC(), buy = openBuy(2.0), sell = sell(2.5, 3.0, 4))),
            Candidate("D 首板次日", rules().copy(pick = pickLimit(), buy = openBuy(3.0), sell = sell(2.5, 3.0, 2))),
            Candidate("E 尾盘口径（日线近似）", rules().copy(
                pick = pickTail(), buy = openBuy(2.0), sell = sell(2.5, 3.0, 1), filter = tailFilter(),
            )),
            Candidate("F 均线突破（M5 旧口径）", rules().copy(
                pick = PickRules(period = 20, breakoutPct = 3.0),
                buy = openBuy(5.0),
                sell = sell(15.0, 8.0, 20),
            )),
            Candidate("G 优化选股·原卖出（5.5/6/30·低开1%）", rules().copy(pick = pickOpt(), sell = sell(5.5, 6.0, 30))),
            Candidate("H 优化选股·低吸快打（2.5/2.5/10·低开1%）", rules().copy(pick = pickOpt(), sell = sell(2.5, 2.5, 10))),
            Candidate("I 优化选股·原卖出·不限低开", rules().copy(
                pick = pickOpt(), buy = openBuy(1.0), sell = sell(5.5, 6.0, 30),
            )),
            Candidate("J 出厂选股·不限低开（5.5/6/30）", rules().copy(buy = openBuy(1.0))),
        )

        /** 经近半年全市场 + 29 个月长样本双窗口挑出的选股参数：覆盖度与期望的折中点。 */
        fun pickOpt(): PickRules = PickRules(
            period = 20, breakoutPct = 0.5, lookback = 60,
            volumeMultiple = 1.8, volumeMaxMultiple = 6.0,
            changeMinPct = 2.0, changeMaxPct = 6.0,
            closePosMin = 0.75, ma20DistMinPct = 0.0, ma20DistMaxPct = 10.0, maxUpStreak = 4,
        )

        /** 卖出四件套：止盈/止损/持仓天数，破线一律关掉（M12 已验证破线会砍赢家）。 */
        fun sell(take: Double, stop: Double, hold: Int): SellRules =
            SellRules(stopLossPct = stop, takeProfitPct = take, holdingDays = hold)

        fun pickA(): PickRules = PickRules(
            period = 20, breakoutPct = 0.5, lookback = 20,
            volumeMultiple = 1.5, volumeMaxMultiple = 5.0,
            changeMinPct = 2.0, changeMaxPct = 6.0,
            closePosMin = 0.6, ma20DistMinPct = 2.0, ma20DistMaxPct = 12.0, maxUpStreak = 4,
        )

        fun pickC(): PickRules = PickRules(
            period = 20, breakoutPct = 0.3, lookback = 20,
            volumeMultiple = 1.3, volumeMaxMultiple = 4.0,
            changeMinPct = 1.0, changeMaxPct = 5.0,
            closePosMin = 0.6, ma20DistMinPct = 0.0, ma20DistMaxPct = 10.0, maxUpStreak = 5,
        )

        fun pickLimit(): PickRules = PickRules(
            period = 20, breakoutPct = 0.0, lookback = 20,
            volumeMultiple = 1.5, volumeMaxMultiple = 8.0,
            changeMinPct = 9.5, changeMaxPct = 10.6,
            closePosMin = 0.8, ma20DistMinPct = 0.0, ma20DistMaxPct = 20.0,
        )

        fun pickTail(): PickRules = PickRules(
            period = 20, breakoutPct = 0.3, lookback = 20,
            volumeMultiple = 1.2, volumeMaxMultiple = 5.0,
            changeMinPct = 2.0, changeMaxPct = 5.0,
            closePosMin = 0.8,
        )

        fun tailFilter(): FilterRules = FilterRules(
            enabled = true, minAmount = 2.0 * YI, minVolRatio = 1.0,
            minTurnoverRate = 4.0, maxTurnoverRate = 12.0,
        )

        fun openBuy(gap: Double): BuyRules = BuyRules(mode = BuyMode.NEXT_OPEN, maxGapPct = gap, minGapPct = null)

        /** 选股网格：只扫「能不能选出票」相关的维度，卖出参数在 [sellGrid] 里单独扫。 */
        fun pickGrid(): List<PickRules> {
            val out = mutableListOf<PickRules>()
            for (lookback in listOf(20, 60)) {
                for (vol in listOf(1.3, 1.8, 2.5)) {
                    for (change in listOf(1.0 to 5.0, 2.0 to 6.0, 3.0 to 7.0)) {
                        for (pos in listOf(0.6, 0.75)) {
                            for (distance in listOf(0.0 to 10.0, 3.0 to 15.0)) {
                                for (streak in listOf(4, 6)) {
                                    out += PickRules(
                                        period = 20, breakoutPct = 0.3, lookback = lookback,
                                        volumeMultiple = vol, volumeMaxMultiple = 6.0,
                                        changeMinPct = change.first, changeMaxPct = change.second,
                                        closePosMin = pos,
                                        ma20DistMinPct = distance.first, ma20DistMaxPct = distance.second,
                                        maxUpStreak = streak,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            return out
        }

        fun sellGrid(): List<SellRules> = buildList {
            for (take in listOf(2.5, 3.5, 5.5)) {
                for (stop in listOf(2.5, 3.5, 6.0)) {
                    for (hold in listOf(2, 4, 10)) {
                        add(SellRules(stopLossPct = stop, takeProfitPct = take, holdingDays = hold))
                    }
                }
            }
        }

        fun buyFor(pick: PickRules): BuyRules =
            if (pick.changeMinPct != null && pick.changeMinPct >= 9.0) openBuy(3.0) else openBuy(1.0)
    }

    private data class Candidate(val name: String, val rules: StrategyRules)
}
