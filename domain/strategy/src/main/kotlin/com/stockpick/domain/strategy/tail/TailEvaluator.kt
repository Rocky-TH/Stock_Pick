package com.stockpick.domain.strategy.tail

import com.stockpick.domain.strategy.model.DailyBar
import java.util.Locale

/**
 * 尾盘战法判定：一只票的当日快照 → 过滤结论 + 买入打分 + 买卖计划。
 *
 * 纯计算、不联网、不碰 UI：分时均价线占比由调用方算好传进来（[TailFacts.aboveAvgRatio]），
 * 近期涨停由日线自己数，所以这一层可以完整单测。
 *
 * 判定顺序刻意与实战一致：先过滤（涨幅/换手/量比/市值/涨停/分时/回撤/成交额），
 * 全部通过才算「可买」；分数只影响排序与是否达到可买线，不会把不合格的票抬进名单。
 */
@Suppress("TooManyFunctions") // 过滤、打分、计划三段各几个小函数，拆类会把同一份快照的复用拆散
object TailEvaluator {
    private const val PERCENT = 100.0

    /** 量比甜点：1.5~3 倍最强，超过 4 倍按出货扣分。 */
    private const val VOL_SWEET_LOW = 1.5
    private const val VOL_SWEET_HIGH = 3.0
    private const val VOL_OVERHEAT = 4.0
    private const val LIMIT_TOLERANCE = 0.3

    /** 量能归一化的分段增益：1→1.5 倍爬到 0.6，1.5→3 倍再爬 0.4，3→4 倍回落 0.4，过热只留 0.3。 */
    private const val VOL_FLOOR = 1.0
    private const val VOL_RISE_GAIN = 0.6
    private const val VOL_SWEET_GAIN = 0.4
    private const val VOL_OVERHEAT_FLOOR = 0.3

    /** 分时强度基线：均价线上方占比到 45% 起算，到 100% 给满分。 */
    private const val STRENGTH_BASE = 0.45

    /** 近窗口出现过涨停的动量加分。 */
    private const val LIMIT_UP_BONUS = 0.15

    /** 涨停幅度：主板 10%、创业板/科创 20%、北交所 30%；代码前缀取前 6 位判断板块。 */
    private const val LIMIT_MAIN = 10.0
    private const val LIMIT_GROWTH = 20.0
    private const val LIMIT_BSE = 30.0
    private const val CODE_PREFIX_LEN = 6

    /** 涨幅甜点中心：2%~5% 区间里 3.5% 附近最舒服。 */
    private const val CHANGE_CENTER = 3.5
    private const val CHANGE_HALF_SPAN = 1.5

    /** 市值甜点：50~150 亿；低于 50 亿从 0.3 起随规模爬升，高于 150 亿按超出比例衰减。 */
    private const val CAP_SWEET_LOW = 50.0
    private const val CAP_SWEET_HIGH = 150.0
    private const val CAP_RAMP_FLOOR = 0.3
    private const val CAP_RAMP_BASE = 30.0
    private const val CAP_RAMP_SPAN = 20.0
    private const val CAP_RAMP_GAIN = 0.7
    private const val CAP_DECAY_GAIN = 0.7

    /** 首笔仓位比例，其余按笔数均分。 */
    private const val FIRST_TRANCHE = 40.0
    private const val FULL_PERCENT = 100.0

    /**
     * 单只判定。[bars] 是日线（最后一根为当日），[rules] 为三段规则，
     * [scannedAt] 只用于落盘与展示，不参与计算。
     */
    @Suppress("LongParameterList") // 代码、名称、快照、日线、规则、时间六件事互不重叠
    fun evaluate(
        code: String,
        name: String,
        facts: TailFacts,
        bars: List<DailyBar>,
        rules: TailRules,
        scannedAt: Long,
    ): TailDecision {
        val changePct = changeOf(facts)
        val limitUpDays = limitUpDays(code, bars, rules.pick.limitUpLookback)
        val checks = checks(facts.copy(changePct = changePct), rules.pick, limitUpDays)
        val parts = scoreParts(facts.copy(changePct = changePct), rules.score, limitUpDays)
        val score = parts.sumOf { it.score }
        val fails = checks.filter { !it.pass }
        val verdict = when {
            fails.isNotEmpty() -> TailVerdict.DROP
            score >= rules.score.passScore -> TailVerdict.BUY
            else -> TailVerdict.WATCH
        }
        return TailDecision(
            code = code,
            name = name,
            scannedAt = scannedAt,
            facts = facts.copy(changePct = changePct),
            score = score,
            verdict = verdict,
            scoreParts = parts,
            reasons = checks.map { it.text },
            rejectReason = fails.firstOrNull()?.text ?: watchNote(score, rules.score.passScore),
            limitUpDays = limitUpDays,
            plan = if (verdict == TailVerdict.DROP) null else planOf(facts.copy(changePct = changePct), rules),
        )
    }

    /** 涨幅以「现价 / 昨收」为准，缺昨收才退回档案里的涨幅字段。 */
    private fun changeOf(facts: TailFacts): Double =
        if (facts.prevClose > 0.0) (facts.last / facts.prevClose - 1.0) * PERCENT else facts.changePct

    /** 一条过滤结果：是否通过 + 给人看的整句（通过项也带具体值，便于核对参数是否生效）。 */
    private data class Check(val pass: Boolean, val text: String)

    /**
     * 八条过滤。每条都把「实际值 / 要求值」写进文本：
     * 列表行展示第一条未通过的原因，详情里看全量，一眼能判断是参数太严还是票确实不够。
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod") // 八条判定的同一屏对照，拆开反而看不出顺序
    private fun checks(facts: TailFacts, rules: TailPickRules, limitUpDays: Int): List<Check> {
        val out = mutableListOf<Check>()
        if (facts.last <= 0.0) return listOf(Check(false, "无当日行情，无法判定"))
        out += rangeCheck("涨幅", facts.changePct, rules.changeMinPct, rules.changeMaxPct, "%")
        out += rangeCheck("换手率", facts.turnoverRate, rules.turnoverMinPct, rules.turnoverMaxPct, "%")
        out += minCheck("量比", facts.volRatio, rules.volRatioMin, "")
        out += rangeCheck("流通市值", facts.floatCapYi, rules.floatCapMinYi, rules.floatCapMaxYi, "亿")
        out += minCheck("成交额", facts.amountYi, rules.minAmountYi, "亿")
        if (rules.requireLimitUp && rules.limitUpLookback > 0) {
            out += if (limitUpDays > 0) {
                Check(true, "近${rules.limitUpLookback}日涨停 $limitUpDays 次")
            } else {
                Check(false, "近${rules.limitUpLookback}日无涨停（要求至少 1 次）")
            }
        }
        out += avgLineCheck(facts.aboveAvgRatio, rules.aboveAvgMinRatio)
        out += pullbackCheck(facts, rules.maxPullbackFromHighPct)
        return out
    }

    /** 区间检查：两端都为 0 表示不看这条。 */
    @Suppress("LongParameterList") // 区间检查要标签/值/上下限/单位四件套，拆对象反而每次调用都要 new
    private fun rangeCheck(label: String, value: Double, min: Double, max: Double, unit: String): Check {
        val text = String.format(Locale.CHINA, "%s %.2f%s", label, value, unit)
        if (min <= 0.0 && max <= 0.0) return Check(true, "$text（不限）")
        val pass = (min <= 0.0 || value >= min) && (max <= 0.0 || value <= max)
        val need = if (max > 0.0) "${trim(min)}~${trim(max)}$unit" else "≥${trim(min)}$unit"
        return Check(pass, if (pass) "$text（$need）" else "✗ $text（需 $need）")
    }

    /** 单边下限检查。 */
    @Suppress("LongParameterList") // 标签/值/下限/单位，与 rangeCheck 保持同一签名习惯
    private fun minCheck(label: String, value: Double, min: Double, unit: String): Check {
        val text = String.format(Locale.CHINA, "%s %.2f%s", label, value, unit)
        if (min <= 0.0) return Check(true, "$text（不限）")
        return if (value >= min) Check(true, "$text（≥${trim(min)}$unit）")
        else Check(false, "✗ $text（需 ≥${trim(min)}$unit）")
    }

    /** 分时均价线占比：缺失按「不判罚」处理，宁可少给分也不凭空判强判弱。 */
    private fun avgLineCheck(ratio: Double?, min: Double): Check {
        if (min <= 0.0) return Check(true, "分时不参与（已关闭）")
        if (ratio == null) return Check(true, "分时缺失，均价线条件跳过")
        val text = String.format(Locale.CHINA, "均价线上方 %.0f%%", ratio * PERCENT)
        return if (ratio >= min) Check(true, "$text（≥${String.format(Locale.CHINA, "%.0f%%", min * PERCENT)}）")
        else Check(false, "✗ $text（需 ≥${String.format(Locale.CHINA, "%.0f%%", min * PERCENT)}）")
    }

    /** 距离当日最高价的回撤：尾盘冲高回落的票不追。 */
    private fun pullbackCheck(facts: TailFacts, maxPct: Double): Check {
        if (maxPct <= 0.0 || facts.high <= 0.0 || facts.last <= 0.0) return Check(true, "距高点回撤（不限）")
        val pullback = (1.0 - facts.last / facts.high) * PERCENT
        val text = String.format(Locale.CHINA, "距高点回撤 %.2f%%", pullback)
        return if (pullback <= maxPct) Check(true, "$text（≤${trim(maxPct)}%）")
        else Check(false, "✗ $text（需 ≤${trim(maxPct)}%）")
    }

    /**
     * 四维打分：分时强度、量能、动量、市值，各维先归一化到 0~1 再乘权重。
     * 分时缺失时该维给一半分（不奖励也不重罚），避免离线跑分全被压到可买线以下。
     */
    fun scoreParts(facts: TailFacts, rules: TailScoreRules, limitUpDays: Int): List<TailScorePart> {
        val strength = strengthFactor(facts.aboveAvgRatio)
        val volume = volumeFactor(facts.volRatio)
        val momentum = momentumFactor(facts.changePct, limitUpDays)
        val cap = capFactor(facts.floatCapYi)
        return listOf(
            TailScorePart("分时强度", strength * rules.strengthWeight, strengthNote(facts.aboveAvgRatio)),
            TailScorePart("量能", volume * rules.volumeWeight, volumeNote(facts.volRatio)),
            TailScorePart("动量", momentum * rules.momentumWeight, momentumNote(facts.changePct, limitUpDays)),
            TailScorePart("市值", cap * rules.capWeight, capNote(facts.floatCapYi)),
        )
    }

    private fun strengthFactor(ratio: Double?): Double {
        if (ratio == null) return HALF
        return ((ratio - STRENGTH_BASE) / (FULL - STRENGTH_BASE)).coerceIn(0.0, FULL)
    }

    private fun volumeFactor(ratio: Double): Double = when {
        ratio <= 0.0 -> HALF
        ratio < VOL_FLOOR -> 0.0
        ratio < VOL_SWEET_LOW -> (ratio - VOL_FLOOR) / (VOL_SWEET_LOW - VOL_FLOOR) * VOL_RISE_GAIN
        ratio <= VOL_SWEET_HIGH -> VOL_RISE_GAIN +
            (ratio - VOL_SWEET_LOW) / (VOL_SWEET_HIGH - VOL_SWEET_LOW) * VOL_SWEET_GAIN
        ratio <= VOL_OVERHEAT -> FULL -
            (ratio - VOL_SWEET_HIGH) / (VOL_OVERHEAT - VOL_SWEET_HIGH) * VOL_SWEET_GAIN
        else -> VOL_OVERHEAT_FLOOR
    }

    private fun momentumFactor(change: Double, limitUpDays: Int): Double {
        val center = (FULL - kotlin.math.abs(change - CHANGE_CENTER) / CHANGE_HALF_SPAN).coerceIn(0.0, FULL)
        val bonus = if (limitUpDays > 0) LIMIT_UP_BONUS else 0.0
        return (center + bonus).coerceAtMost(FULL)
    }

    private fun capFactor(capYi: Double): Double = when {
        capYi <= 0.0 -> HALF
        capYi < CAP_SWEET_LOW ->
            (CAP_RAMP_FLOOR + (capYi - CAP_RAMP_BASE) / CAP_RAMP_SPAN * CAP_RAMP_GAIN).coerceIn(0.0, FULL)
        capYi <= CAP_SWEET_HIGH -> FULL
        else -> (FULL - (capYi - CAP_SWEET_HIGH) / CAP_SWEET_HIGH * CAP_DECAY_GAIN)
            .coerceIn(CAP_RAMP_FLOOR, FULL)
    }

    private fun strengthNote(ratio: Double?): String = if (ratio == null) {
        "分时缺失，给一半分"
    } else {
        String.format(Locale.CHINA, "均价线上方 %.0f%%", ratio * PERCENT)
    }

    private fun volumeNote(ratio: Double): String = if (ratio <= 0.0) {
        "量比缺失，给一半分"
    } else {
        String.format(Locale.CHINA, "量比 %.2f（甜点 %.1f~%.1f）", ratio, VOL_SWEET_LOW, VOL_SWEET_HIGH)
    }

    private fun momentumNote(change: Double, limitUpDays: Int): String {
        val base = String.format(Locale.CHINA, "涨幅 %+.2f%%", change)
        return if (limitUpDays > 0) "$base · 近窗口涨停 $limitUpDays 次加分" else base
    }

    private fun capNote(capYi: Double): String = if (capYi <= 0.0) {
        "流通市值缺失，给一半分"
    } else {
        String.format(Locale.CHINA, "流通市值 %.0f 亿", capYi)
    }

    /**
     * 近期涨停次数：涨停幅度按板块判定（主板 10%、创业板/科创 20%、北交所 30%），
     * 留 0.3 个点容差（9.7% 也算命中，避免四舍五入把真涨停算漏）。
     */
    fun limitUpDays(code: String, bars: List<DailyBar>, lookback: Int): Int {
        if (lookback <= 0 || bars.size < 2) return 0
        val limit = limitPctOf(code) - LIMIT_TOLERANCE
        val from = (bars.size - 1 - lookback).coerceAtLeast(1)
        var hits = 0
        for (index in from until bars.size) {
            val prev = bars[index - 1].close
            if (prev <= 0.0) continue
            if ((bars[index].close / prev - 1.0) * PERCENT >= limit) hits++
        }
        return hits
    }

    /** 涨停幅度：创业板/科创板 20%，北交所 30%，其余主板 10%。 */
    fun limitPctOf(code: String): Double {
        val digits = code.take(CODE_PREFIX_LEN)
        return when {
            digits.startsWith("300") || digits.startsWith("301") || digits.startsWith("688") -> LIMIT_GROWTH
            digits.startsWith("4") || digits.startsWith("8") || digits.startsWith("920") -> LIMIT_BSE
            else -> LIMIT_MAIN
        }
    }

    /**
     * 次日 09:30~10:00 的处置判定：给定扫描日成本价与当日（次日）快照，返回一句可执行动作。
     *
     * 顺序按实战优先级排：高开冲高先兑现、到止盈线直接走、低开/跌破止损立即走、
     * 只有「缩量涨停」允许继续持有，其余在窗口内处理完。成本缺失（没跑过扫描）时返回提示语。
     */
    @Suppress("LongParameterList") // 代码 + 成本 + 快照 + 卖出规则，四个都是判定必需输入
    fun exitAdvice(code: String, cost: Double, facts: TailFacts, rules: TailSellRules): String {
        if (!rules.enabled) return "次日处置已停用"
        if (cost <= 0.0 || facts.last <= 0.0) return "缺成本或现价，无法判定"
        val changePct = changeOf(facts)
        val pnl = (facts.last / cost - 1.0) * PERCENT
        val gap = if (facts.open > 0.0 && facts.prevClose > 0.0) {
            (facts.open / facts.prevClose - 1.0) * PERCENT
        } else {
            0.0
        }
        val limitUp = changePct >= limitPctOf(code) - LIMIT_TOLERANCE
        return when {
            limitUp && rules.holdLimitUp && facts.volRatio in 0.0..SHRINK_VOL_MAX ->
                String.format(Locale.CHINA, "缩量涨停（量比 %.2f）：可持有，10:00 打开涨停就走", facts.volRatio)
            gap >= rules.gapTakePct ->
                String.format(Locale.CHINA, "高开 %+.2f%%：先走一半，回落 1%% 再走一半", gap)
            pnl >= rules.takeProfitPct ->
                String.format(Locale.CHINA, "已到 %+.2f%%：止盈离场", pnl)
            gap <= rules.weakOpenPct ->
                String.format(Locale.CHINA, "低开 %+.2f%%：开盘走弱，立即离场", gap)
            pnl <= -rules.stopLossPct ->
                String.format(Locale.CHINA, "现价 %+.2f%%：跌破止损，立即离场", pnl)
            else ->
                String.format(Locale.CHINA, "现价 %+.2f%%（高开 %+.2f%%）：未触发阈值，10:00 前处理完", pnl, gap)
        }
    }

    /** 缩量涨停的量比上限：量比回落到 1 以下，说明抛压确实小。 */
    private const val SHRINK_VOL_MAX = 1.0

    /**
     * 买入与次日处置计划：分批时间、各笔仓位、每笔的触发条件，以及次日四条离场线。
     * 计划只在「可买/观察」时给，淘汰的票不给计划（避免照着不成立的票下单）。
     */
    private fun planOf(facts: TailFacts, rules: TailRules): TailPlan? {
        if (!rules.buy.enabled) return null
        val buyLimit = if (facts.last > 0.0) facts.last * (1.0 + rules.buy.maxChasePct / PERCENT) else 0.0
        val times = trancheTimes(rules.buy.windowStart, rules.buy.windowEnd, rules.buy.tranches)
        val tranches = times.mapIndexed { index, time ->
            TailTranche(
                time = time,
                weightPct = trancheWeight(index, times.size),
                condition = trancheCondition(index, times.size, rules, buyLimit),
            )
        }
        return TailPlan(
            buyLimit = buyLimit,
            tranches = tranches,
            sellLines = sellLines(rules.sell, facts),
        )
    }

    /** 分批时间：首笔在窗口起点，末笔留 3 分钟缓冲，其余均分。 */
    private fun trancheTimes(start: String, end: String, count: Int): List<String> {
        val begin = TailParams.minutesOf(start)
        val finish = (TailParams.minutesOf(end) - LAST_BUFFER_MIN).coerceAtLeast(begin)
        if (count <= 1) return listOf(start)
        val step = (finish - begin).toDouble() / (count - 1)
        return (0 until count).map { index -> minutesText(begin + (step * index).toInt()) }
    }

    /** 首笔 40%，其余按笔数均分；单笔就是 100%。 */
    private fun trancheWeight(index: Int, count: Int): Double = when {
        count <= 1 -> FULL_PERCENT
        index == 0 -> FIRST_TRANCHE
        else -> (FULL_PERCENT - FIRST_TRANCHE) / (count - 1)
    }

    /** 每笔的触发条件：第一笔试探、中间看均价线、最后一笔卡「急拉不追」。 */
    @Suppress("LongParameterList") // 第几笔/共几笔/规则/买入上限，批量生成计划时的最小信息集
    private fun trancheCondition(index: Int, count: Int, rules: TailRules, buyLimit: Double): String {
        val limit = String.format(Locale.CHINA, "%.2f", buyLimit)
        return when {
            count <= 1 -> "现价 ≤ $limit，且分时站在均价线上方"
            index == 0 -> "现价 ≤ $limit（追高不超过 ${trim(rules.buy.maxChasePct)}%），先试探"
            index == count - 1 -> "14:55 前完成；急拉超过 ${trim(rules.buy.maxChasePct)}% 就放弃这笔"
            else -> "较上一笔未跌破均价线，且成交额仍 ≥ ${trim(rules.buy.minAmountYi)} 亿"
        }
    }

    /** 次日四条离场线：高开冲高、常规止盈、低开走弱、缩量涨停。 */
    private fun sellLines(sell: TailSellRules, facts: TailFacts): List<String> {
        if (!sell.enabled) return listOf("次日处置已在参数里关闭")
        val cost = String.format(Locale.CHINA, "%.2f", facts.last)
        return buildList {
            add("高开 ≥ +${trim(sell.gapTakePct)}%：${sell.windowStart} 先走一半，回落 1% 再走一半")
            add("冲高到 +${trim(sell.takeProfitPct)}%（≈${tpPrice(facts.last, sell.takeProfitPct)}）：直接走")
            add("低开 ≤ ${String.format(Locale.CHINA, "%+.1f", sell.weakOpenPct)}% 或跌破 ${slPrice(facts.last, sell)}：立即走")
            if (sell.holdLimitUp) add("缩量涨停：允许持有，10:00 打开涨停就走")
            add("${sell.windowEnd} 前处理完，不留到下午（昨收价 $cost 为成本参考）")
        }
    }

    private fun tpPrice(last: Double, pct: Double): String =
        String.format(Locale.CHINA, "%.2f", last * (1.0 + pct / PERCENT))

    private fun slPrice(last: Double, sell: TailSellRules): String =
        String.format(Locale.CHINA, "%.2f", last * (1.0 - sell.stopLossPct / PERCENT))

    /** 未到可买线时的说明，写清差多少分。 */
    private fun watchNote(score: Double, passScore: Double): String? =
        if (score >= passScore) null else String.format(Locale.CHINA, "得分 %.1f < 可买 %.0f，先观察", score, passScore)

    private fun minutesText(minutes: Int): String =
        String.format(Locale.CHINA, "%02d:%02d", minutes / MINUTES_OF_HOUR, minutes % MINUTES_OF_HOUR)

    private fun trim(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else String.format(Locale.CHINA, "%.1f", value)

    private const val HALF = 0.5
    private const val FULL = 1.0
    private const val LAST_BUFFER_MIN = 3
    private const val MINUTES_OF_HOUR = 60
}
