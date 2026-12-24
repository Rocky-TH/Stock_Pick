package com.stockpick.domain.strategy.tail

/**
 * 尾盘战法参数的键值解析：界面/落盘都用「中文键 → 字符串值」，这里统一转成规则对象。
 *
 * 与 [com.stockpick.domain.strategy.model.RuleParams] 同一套容错思路：值可以带 `%`、
 * 带正负号、写成全角；解析不了的键忽略并用默认值，不让一个错别字让整轮扫描失败。
 */
@Suppress("TooManyFunctions") // 四组参数各一对「解析 / 描述」，拆文件反而更难对照
object TailParams {
    private const val PERCENT = 100.0
    private const val YI = 100_000_000.0
    private const val MIN_OF_HOUR = 60
    private const val MAX_TRANCHES = 5
    private const val DEFAULT_TRANCHES = 3

    fun pick(params: Map<String, String>): TailPickRules {
        val defaults = TailPickRules()
        return TailPickRules(
            changeMinPct = number(params, "涨幅下限") ?: defaults.changeMinPct,
            changeMaxPct = number(params, "涨幅上限") ?: defaults.changeMaxPct,
            turnoverMinPct = number(params, "换手下限") ?: defaults.turnoverMinPct,
            turnoverMaxPct = number(params, "换手上限") ?: defaults.turnoverMaxPct,
            volRatioMin = number(params, "量比下限") ?: defaults.volRatioMin,
            floatCapMinYi = number(params, "市值下限") ?: defaults.floatCapMinYi,
            floatCapMaxYi = number(params, "市值上限") ?: defaults.floatCapMaxYi,
            limitUpLookback = count(params, "涨停窗口") ?: defaults.limitUpLookback,
            requireLimitUp = flag(params, "要求涨停", defaults.requireLimitUp),
            aboveAvgMinRatio = ratio(params, "均线上方占比") ?: defaults.aboveAvgMinRatio,
            maxPullbackFromHighPct = number(params, "回撤上限") ?: defaults.maxPullbackFromHighPct,
            minAmountYi = number(params, "成交额下限") ?: defaults.minAmountYi,
        )
    }

    fun score(params: Map<String, String>): TailScoreRules {
        val defaults = TailScoreRules()
        return TailScoreRules(
            strengthWeight = number(params, "分时强度权重") ?: defaults.strengthWeight,
            volumeWeight = number(params, "量能权重") ?: defaults.volumeWeight,
            momentumWeight = number(params, "动量权重") ?: defaults.momentumWeight,
            capWeight = number(params, "市值权重") ?: defaults.capWeight,
            passScore = number(params, "可买分数") ?: defaults.passScore,
        )
    }

    fun buy(params: Map<String, String>): TailBuyRules {
        val defaults = TailBuyRules()
        return TailBuyRules(
            windowStart = clockText(params["买入开始"]) ?: defaults.windowStart,
            windowEnd = clockText(params["买入结束"]) ?: defaults.windowEnd,
            tranches = (count(params, "分批笔数") ?: DEFAULT_TRANCHES).coerceIn(1, MAX_TRANCHES),
            maxChasePct = number(params, "追高上限") ?: defaults.maxChasePct,
            minAmountYi = number(params, "成交额复核") ?: defaults.minAmountYi,
        )
    }

    fun sell(params: Map<String, String>): TailSellRules {
        val defaults = TailSellRules()
        return TailSellRules(
            windowStart = clockText(params["卖出开始"]) ?: defaults.windowStart,
            windowEnd = clockText(params["卖出结束"]) ?: defaults.windowEnd,
            takeProfitPct = number(params, "次日止盈") ?: defaults.takeProfitPct,
            stopLossPct = magnitude(params, "次日止损") ?: defaults.stopLossPct,
            gapTakePct = magnitude(params, "高开离场") ?: defaults.gapTakePct,
            weakOpenPct = magnitude(params, "低开离场")?.let { -it } ?: defaults.weakOpenPct,
            holdLimitUp = flag(params, "缩量涨停持有", defaults.holdLimitUp),
        )
    }

    /** 一次解析四组参数。 */
    @Suppress("LongParameterList") // 四组参数各自独立，打包成一个中间对象只是多一层
    fun rules(
        pick: Map<String, String>,
        score: Map<String, String>,
        buy: Map<String, String>,
        sell: Map<String, String>,
    ): TailRules = TailRules(pick(pick), score(score), buy(buy), sell(sell))

    /** 运行结果顶上的一句话口径，界面与报告都用它，避免各写一套。 */
    fun describe(rules: TailRules): String {
        val pick = rules.pick
        val sell = rules.sell
        val parts = mutableListOf(
            "选股 涨幅${trim(pick.changeMinPct)}~${trim(pick.changeMaxPct)}%" +
                "/换手${trim(pick.turnoverMinPct)}~${trim(pick.turnoverMaxPct)}%" +
                "/量比≥${trim(pick.volRatioMin)}",
            "市值${trim(pick.floatCapMinYi)}~${trim(pick.floatCapMaxYi)}亿",
        )
        if (pick.requireLimitUp && pick.limitUpLookback > 0) parts += "近${pick.limitUpLookback}日有涨停"
        if (pick.aboveAvgMinRatio > 0) parts += "均价线上方≥${percent(pick.aboveAvgMinRatio)}"
        if (pick.maxPullbackFromHighPct > 0) parts += "距高点回撤≤${trim(pick.maxPullbackFromHighPct)}%"
        parts += "买入 ${rules.buy.windowStart}~${rules.buy.windowEnd} 分${rules.buy.tranches}笔"
        parts += "次日 ${sell.windowStart}~${sell.windowEnd} 止盈${trim(sell.takeProfitPct)}%/止损${trim(sell.stopLossPct)}%"
        parts += "可买≥${trim(rules.score.passScore)}分"
        return parts.joinToString(" · ")
    }

    /** 界面上展示的「参数键 = 当前值」，保存时按同一批键写回。 */
    fun texts(rules: TailRules): Map<String, String> = linkedMapOf(
        "涨幅下限" to trim(rules.pick.changeMinPct),
        "涨幅上限" to trim(rules.pick.changeMaxPct),
        "换手下限" to trim(rules.pick.turnoverMinPct),
        "换手上限" to trim(rules.pick.turnoverMaxPct),
        "量比下限" to trim(rules.pick.volRatioMin),
        "市值下限" to trim(rules.pick.floatCapMinYi),
        "市值上限" to trim(rules.pick.floatCapMaxYi),
        "涨停窗口" to rules.pick.limitUpLookback.toString(),
        "均线上方占比" to trim(rules.pick.aboveAvgMinRatio),
        "回撤上限" to trim(rules.pick.maxPullbackFromHighPct),
        "成交额下限" to trim(rules.pick.minAmountYi),
        "分时强度权重" to trim(rules.score.strengthWeight),
        "量能权重" to trim(rules.score.volumeWeight),
        "动量权重" to trim(rules.score.momentumWeight),
        "市值权重" to trim(rules.score.capWeight),
        "可买分数" to trim(rules.score.passScore),
        "买入开始" to rules.buy.windowStart,
        "买入结束" to rules.buy.windowEnd,
        "分批笔数" to rules.buy.tranches.toString(),
        "追高上限" to trim(rules.buy.maxChasePct),
        "次日止盈" to trim(rules.sell.takeProfitPct),
        "次日止损" to trim(rules.sell.stopLossPct),
        "高开离场" to trim(rules.sell.gapTakePct),
        "低开离场" to trim(kotlin.math.abs(rules.sell.weakOpenPct)),
        "卖出开始" to rules.sell.windowStart,
        "卖出结束" to rules.sell.windowEnd,
    )

    private fun number(params: Map<String, String>, key: String): Double? {
        val raw = params[key]?.takeIf { it.isNotBlank() } ?: return null
        val cleaned = digits(raw).replace("%", "").replace("＋", "+").replace("－", "-").trim()
        return cleaned.toDoubleOrNull()
    }

    /** 全角数字（０~９）折成半角：手填参数时输入法经常带出全角。 */
    private fun digits(raw: String): String = buildString {
        for (ch in raw) append(if (ch in '\uFF10'..'\uFF19') '0' + (ch - '\uFF10') else ch)
    }

    private fun magnitude(params: Map<String, String>, key: String): Double? =
        number(params, key)?.let { kotlin.math.abs(it) }

    private fun count(params: Map<String, String>, key: String): Int? =
        number(params, key)?.toInt()?.takeIf { it >= 0 }

    /** 占比允许写成 0.5（比例）或 50（百分比）。 */
    private fun ratio(params: Map<String, String>, key: String): Double? {
        val value = number(params, key) ?: return null
        return if (value > 1.0) value / PERCENT else value
    }

    /** `14:35` / `1435` / `14：35` 都能吃；非法返回 null 用默认值。 */
    private fun clockText(raw: String?): String? {
        val text = raw?.trim()?.replace("：", ":") ?: return null
        val parts = text.split(":")
        val hour: Int
        val minute: Int
        if (parts.size == 1) {
            if (text.length !in COMPACT_MIN_LEN..COMPACT_MAX_LEN) return null
            val digits = text.padStart(CLOCK_DIGITS, '0')
            hour = digits.take(2).toIntOrNull() ?: return null
            minute = digits.takeLast(2).toIntOrNull() ?: return null
        } else {
            hour = parts.getOrNull(0)?.toIntOrNull() ?: return null
            minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        }
        if (hour !in 0..HOUR_MAX || minute !in 0..MINUTE_MAX) return null
        return String.format(java.util.Locale.CHINA, "%02d:%02d", hour, minute)
    }

    /** 0/否/关/false 都算关；空值取默认。 */
    private fun flag(params: Map<String, String>, key: String, fallback: Boolean): Boolean {
        val raw = params[key]?.takeIf { it.isNotBlank() } ?: return fallback
        return when (raw.trim().lowercase()) {
            "0", "否", "关", "false", "no", "n" -> false
            else -> true
        }
    }

    private const val COMPACT_MIN_LEN = 3
    private const val COMPACT_MAX_LEN = 4
    private const val CLOCK_DIGITS = 4
    private const val HOUR_MAX = 23
    private const val MINUTE_MAX = 59

    private fun trim(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else String.format(java.util.Locale.CHINA, "%.1f", value)

    private fun percent(value: Double): String = String.format(java.util.Locale.CHINA, "%.0f%%", value * PERCENT)

    /** 分钟数换算，供时间窗口判断复用。 */
    fun minutesOf(text: String): Int {
        val parts = text.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return hour * MIN_OF_HOUR + minute
    }

    /** 金额口径：亿元 → 元，与档案里的成交额单位对齐。 */
    fun yiToYuan(yi: Double): Double = yi * YI
}
