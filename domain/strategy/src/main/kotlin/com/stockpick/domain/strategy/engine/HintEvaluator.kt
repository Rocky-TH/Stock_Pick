package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.BuyMode
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.FilterRules
import com.stockpick.domain.strategy.model.HintKind
import com.stockpick.domain.strategy.model.IndexFacts
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.QuoteFacts
import com.stockpick.domain.strategy.model.RuleParams
import com.stockpick.domain.strategy.model.RuleSpec
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.StrategyHint
import com.stockpick.domain.strategy.model.StrategyMetrics
import java.util.Locale

/**
 * 按「生效策略」逐条判定的提示器。
 *
 * 引擎合并规则只保留每类第一条启用策略（见 app 层 StrategyRulesBuilder.from），
 * 用户开了两条卖出策略时只能看到合并后的信号，看不出是哪条给的。
 * 这里对每条启用策略单独算一遍：选股给「命中/未命中 + 差在哪」，打分给各自分数，
 * 卖出给各自的触发情况，买入给执行口径。
 *
 * 纯计算、不联网、不碰 UI，与 [StrategyEngine] 同样可单测。
 */
@Suppress("TooManyFunctions") // 五类策略各一段判定，拆类会把「同一份指标」的复用拆散
object HintEvaluator {
    private const val PERCENT = 100.0
    private const val MIN_BARS = 62
    /** 打分到 60 分以上算「偏强」，与结果页的分色阈值一致。 */
    private const val SCORE_STRONG = 60.0

    /**
     * 逐条判定。[series] 需要完整日线（不是详情页那 60 根）；
     * 数据不足 [MIN_BARS] 根时返回空列表，由调用方按「无提示」处理。
     */
    @Suppress("LongParameterList") // 日线、策略清单、成本、档案快照四件事互不重叠
    fun build(
        series: KlineSeries,
        specs: List<RuleSpec>,
        costPrice: Double? = null,
        facts: QuoteFacts = QuoteFacts(),
        index: IndexFacts? = null,
    ): List<StrategyHint> {
        val bars = series.bars
        if (bars.size < MIN_BARS) return emptyList()
        val close = bars.last().close
        val changePct = Indicators.changeRatio(close, bars[bars.size - 2].close) * PERCENT
        val snap = Snapshot(bars, close, changePct, index)
        return specs.filter { it.enabled }.map { spec ->
            when (spec.kind) {
                HintKind.PICK -> pickHint(spec, snap)
                HintKind.FILTER -> filterHint(spec, snap, facts)
                HintKind.SCORE -> scoreHint(spec, snap)
                HintKind.BUY -> buyHint(spec, snap)
                HintKind.SELL -> sellHint(spec, bars, costPrice)
            }
        }
    }

    /** 一只票的当日快照：最后一根收盘、当日涨幅与完整日线，五类判定共用同一份，避免各算各的。 */
    private class Snapshot(
        val bars: List<DailyBar>,
        val close: Double,
        val changePct: Double,
        /** 大盘快照：个股模式的「环境档」条件要用；null 表示没取到。 */
        val index: IndexFacts? = null,
    )

    /** 选股：命中就是命中，未命中把第一条不满足的条件原样摆出来。 */
    private fun pickHint(spec: RuleSpec, snap: Snapshot): StrategyHint {
        val rules = RuleParams.pick(spec.params)
        val metrics = metricsOf(snap.bars, rules.lookback)
        val failure = RuleEvaluator.pickFailure(snap.bars, metrics, snap.close, snap.changePct, rules, snap.index)
        return StrategyHint(
            id = spec.id,
            name = spec.name,
            kind = HintKind.PICK,
            verdict = if (failure == null) "命中" else "未命中",
            detail = failure ?: pickText(rules),
            hit = failure == null,
        )
    }

    /** 条件筛选：把「哪几条不达标」一次说完，缺失字段也会给出「缺失」而不是「不满足」。 */
    private fun filterHint(spec: RuleSpec, snap: Snapshot, facts: QuoteFacts): StrategyHint {
        val rules = RuleParams.filter(spec.params)
        val metrics = metricsOf(snap.bars, 0)
        val note = FilterEvaluator.reject(metrics, snap.changePct, rules, facts)
        val empty = !rules.anyCondition
        return StrategyHint(
            id = spec.id,
            name = spec.name,
            kind = HintKind.FILTER,
            verdict = when {
                empty -> "无条件，放行"
                note == null -> "通过"
                else -> "未通过"
            },
            detail = note ?: if (empty) null else filterText(rules),
            hit = note == null,
        )
    }

    /** 打分：每条打分策略各算各的权重，分数不再被合并成唯一值；理由按维度拆开，看得出哪一维拖后腿。 */
    private fun scoreHint(spec: RuleSpec, snap: Snapshot): StrategyHint {
        val rules = RuleParams.score(spec.params)
        val metrics = metricsOf(snap.bars, 0)
        val parts = FactorCalculator.breakdown(metrics, rules)
        val score = parts.sumOf { it.second }
        return StrategyHint(
            id = spec.id,
            name = spec.name,
            kind = HintKind.SCORE,
            verdict = String.format(Locale.CHINA, "%.1f 分", score),
            detail = scoreText(parts, score),
            hit = score >= SCORE_STRONG,
        )
    }

    /** 买入：次日开盘口径没有「本票是否命中」这一说，明确写成执行口径，别让人误以为已成交。 */
    private fun buyHint(spec: RuleSpec, snap: Snapshot): StrategyHint {
        val rules = RuleParams.buy(spec.params)
        val metrics = metricsOf(snap.bars, 0)
        val hit = RuleEvaluator.buyHit(metrics, snap.close, rules)
        return StrategyHint(
            id = spec.id,
            name = spec.name,
            kind = HintKind.BUY,
            verdict = when {
                rules.mode == BuyMode.NEXT_OPEN -> "次日开盘执行"
                hit -> "回踩买点"
                else -> "未到回踩位"
            },
            detail = buyText(rules),
            hit = hit,
        )
    }

    /** 卖出：每条卖出策略单独判止损/止盈/破线，命中几条写几条，并把三档价位摆出来。 */
    private fun sellHint(
        spec: RuleSpec,
        bars: List<DailyBar>,
        costPrice: Double?,
    ): StrategyHint {
        val rules = RuleParams.sell(spec.params)
        val hits = RuleEvaluator.sellHits(bars, rules, costPrice)
        return StrategyHint(
            id = spec.id,
            name = spec.name,
            kind = HintKind.SELL,
            verdict = hits.joinToString("、") { it.label }.ifBlank { "未触发" },
            detail = sellText(rules, bars, costPrice),
            hit = hits.isNotEmpty(),
        )
    }

    private fun metricsOf(bars: List<DailyBar>, lookback: Int): StrategyMetrics {
        val priorDays = if (lookback > 0) lookback else FactorCalculator.PRIOR_HIGH_DEFAULT
        return FactorCalculator.metrics(bars, priorDays)
    }

    /** 命中时的口径摘要：让人核对「命中的是哪套参数」，不是只看一个绿字。 */
    private fun pickText(rules: PickRules): String = buildList {
        add(
            if (rules.lookback > 0) {
                "${rules.lookback}日新高+${trim(rules.breakoutPct)}%"
            } else {
                "${rules.period}日均线+${trim(rules.breakoutPct)}%"
            },
        )
        if (rules.volumeMultiple > 0) {
            add(
                if (rules.volumeMaxMultiple > 0) {
                    "量能${trim(rules.volumeMultiple)}~${trim(rules.volumeMaxMultiple)}倍"
                } else {
                    "量能≥${trim(rules.volumeMultiple)}倍"
                },
            )
        }
        if (rules.changeMinPct != null || rules.changeMaxPct != null) {
            add("涨幅${rules.changeMinPct?.let(::trim) ?: "0"}~${rules.changeMaxPct?.let(::trim) ?: "涨停"}%")
        }
        if (rules.maxUpStreak > 0) add("连涨≤${rules.maxUpStreak}日")
        rules.maxRangePct?.takeIf { it > 0.0 }?.let { add("振幅≤${trim(it)}%") }
    }.joinToString(" · ")

    private fun filterText(rules: FilterRules): String = buildList {
        if (rules.minAmount > 0) add("成交额≥${trim(rules.minAmount / YI)}亿")
        if (rules.minVolRatio > 0) add("量比≥${trim(rules.minVolRatio)}")
        if (rules.minTurnoverRate > 0) add("换手率≥${trim(rules.minTurnoverRate)}%")
        if (rules.maxPe != 0.0) add("PE≤${trim(rules.maxPe)}")
        if (rules.maxPb != 0.0) add("PB≤${trim(rules.maxPb)}")
    }.joinToString("/").ifBlank { "已配置条件" }

    /** 各维实得分 + 门槛：一眼看出是「维度弱」还是「权重没给分」。 */
    private fun scoreText(parts: List<Pair<String, Double>>, score: Double): String {
        val dims = parts.joinToString("/") { (label, value) ->
            String.format(Locale.CHINA, "%s%.1f", label, value)
        }
        val gap = SCORE_STRONG - score
        val tail = if (gap > 0) {
            String.format(Locale.CHINA, " · 差 %.1f 分到 %.0f", gap, SCORE_STRONG)
        } else {
            String.format(Locale.CHINA, " · 已过 %.0f 分门槛", SCORE_STRONG)
        }
        return (dims.ifBlank { "权重全为 0" }) + tail
    }

    private fun buyText(rules: BuyRules): String = when (rules.mode) {
        BuyMode.PULLBACK -> "回踩5日线${trim(rules.pullbackPct)}%买入"
        BuyMode.NEXT_OPEN -> buildString {
            append("次日开盘买，高开>${trim(rules.maxGapPct)}%放弃")
            val minGap = rules.minGapPct?.takeIf { it < 0.0 }
            if (minGap != null) append("、低开≥${trim(-minGap)}%才买")
        }
    }

    /**
     * 卖出口径 + 三条实际价位。只写「止盈5.5%/止损6%」还得自己心算线在哪，
     * 换成「成本 1700.00 · 止损 1598.00 · 止盈 1793.50 · 现价 1525.00(-10.3%)」可以直接对价。
     */
    private fun sellText(rules: SellRules, bars: List<DailyBar>, costPrice: Double?): String {
        val cost = RuleEvaluator.effectiveCost(bars, rules, costPrice)
        val close = bars.last().close
        val pnl = Indicators.changeRatio(close, cost) * PERCENT
        val lines = buildList {
            add(String.format(Locale.CHINA, "成本 %.2f", cost))
            add(String.format(Locale.CHINA, "止损 %.2f", cost * (1.0 - rules.stopLossPct / PERCENT)))
            if (rules.takeProfitPct > 0) {
                add(String.format(Locale.CHINA, "止盈 %.2f", cost * (1.0 + rules.takeProfitPct / PERCENT)))
            }
            add(String.format(Locale.CHINA, "现价 %.2f(%+.1f%%)", close, pnl))
        }
        val head = buildList {
            add("止盈${trim(rules.takeProfitPct)}%")
            add("止损${trim(rules.stopLossPct)}%")
            add("持有≤${rules.holdingDays}日")
            if (rules.breakMaDays > 0) add("破${rules.breakMaDays}日线离场")
        }.joinToString("/")
        return head + " · " + lines.joinToString(" · ")
    }

    private fun trim(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

    /** 1 亿 = 1e8 元，与筛选口径保持一致。 */
    private const val YI = 100_000_000.0
}