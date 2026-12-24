package com.stockpick.domain.strategy.tail

/**
 * 尾盘套利（尾盘战法）的规则与结论模型。
 *
 * 口径来自实战共识：14:30 之后板块、资金与分时强弱基本定型，早盘诱多的概率大幅下降，
 * 因此把「选股 — 买入 — 次日处置」三段都压在收盘前 30 分钟与次日开盘 30 分钟内完成。
 * 本文件只描述规则与数据，判定在 [TailEvaluator]，参数解析在 [TailParams]。
 */

/**
 * 尾盘选股过滤：涨幅 2%~5%、换手 4%~12%、量比 > 1、流通市值适中、近期有涨停、分时多数时间在均价线上方。
 *
 * 每条阈值都能关掉（填 0 或负值即不启用），默认值取最常见的实战口径：
 * 涨幅下限 2% 保证「今天有人拉」，上限 5% 避开尾盘追涨停；
 * 换手上限 12% 是「换手过高多半是出货」的经验线；
 * 市值窗口 30~300 亿兼顾流动性与拉升空间。
 */
data class TailPickRules(
    val enabled: Boolean = true,
    val changeMinPct: Double = 2.0,
    val changeMaxPct: Double = 5.0,
    val turnoverMinPct: Double = 4.0,
    val turnoverMaxPct: Double = 12.0,
    val volRatioMin: Double = 1.0,
    val floatCapMinYi: Double = 30.0,
    val floatCapMaxYi: Double = 300.0,
    /** 近 N 个交易日内是否出现涨停；0 表示不看这条。 */
    val limitUpLookback: Int = 10,
    val requireLimitUp: Boolean = true,
    /** 分时价格站在均价线上方的时间占比下限；0 表示不看分时。 */
    val aboveAvgMinRatio: Double = 0.5,
    /** 现价距当日最高价的回撤上限（%），避开尾盘冲高回落；0 表示不限。 */
    val maxPullbackFromHighPct: Double = 3.0,
    /** 当日成交额下限（亿元），太冷清的票次日不容易出；0 表示不限。 */
    val minAmountYi: Double = 1.0,
)

/**
 * 买入打分：四维加权，分数只用于「值不值得下手」与排序，不改变过滤结论。
 *
 * 分时强度看的是「尾盘还在均价上方的时间占比」，量能看量比的甜点区（1.5~3 倍最强，
 * 超过 4 倍按出货扣分），动量看涨幅在 2%~5% 区间里的居中程度并给「近期涨停」加分，
 * 市值看 50~150 亿的甜点区。加权后 ≥ [passScore] 才标记为「可买」。
 */
data class TailScoreRules(
    val strengthWeight: Double = 30.0,
    val volumeWeight: Double = 25.0,
    val momentumWeight: Double = 25.0,
    val capWeight: Double = 20.0,
    val passScore: Double = 60.0,
)

/**
 * 买入执行：14:35~14:55 分 [tranches] 笔买入，越靠近收盘越谨慎。
 *
 * [maxChasePct] 是「相对扫描价还能追多少」：尾盘最后几分钟急拉往往是诱多，
 * 高出扫描价 1% 以上就不再下单；[minAmountYi] 是下单前的流动性复核。
 */
data class TailBuyRules(
    val enabled: Boolean = true,
    val windowStart: String = "14:35",
    val windowEnd: String = "14:55",
    val tranches: Int = 3,
    val maxChasePct: Double = 1.0,
    val minAmountYi: Double = 1.0,
)

/**
 * 次日处置：9:30~10:00 处理完，不留到下午。
 *
 * 高开冲高（≥[gapTakePct]）分两笔走；摸到 [takeProfitPct] 直接走；
 * 低开跌破 [weakOpenPct] 或盘中跌破 -[stopLossPct] 立即走；
 * 只有「缩量涨停」这种少数情况允许继续持有（[holdLimitUp]）。
 */
data class TailSellRules(
    val enabled: Boolean = true,
    val windowStart: String = "09:30",
    val windowEnd: String = "10:00",
    val takeProfitPct: Double = 2.5,
    val stopLossPct: Double = 2.0,
    val gapTakePct: Double = 3.0,
    val weakOpenPct: Double = -1.0,
    val holdLimitUp: Boolean = true,
)

/** 三段规则打包，一次扫描用同一份。 */
data class TailRules(
    val pick: TailPickRules = TailPickRules(),
    val score: TailScoreRules = TailScoreRules(),
    val buy: TailBuyRules = TailBuyRules(),
    val sell: TailSellRules = TailSellRules(),
)

/**
 * 一只票的当日快照：档案里的涨幅/换手/量比/流通市值/成交额 + 分时均价线占比。
 *
 * [aboveAvgRatio] 为 null 表示没取到分时（离线或数据源失败），此时「站上均价线」这条按缺失处理，
 * 不计入未命中，也不给分时强度分——宁可少给分，也不要凭空判它强或弱。
 */
data class TailFacts(
    val last: Double = 0.0,
    val prevClose: Double = 0.0,
    val changePct: Double = 0.0,
    val turnoverRate: Double = 0.0,
    val volRatio: Double = 0.0,
    val floatCapYi: Double = 0.0,
    val amountYi: Double = 0.0,
    val high: Double = 0.0,
    val low: Double = 0.0,
    val aboveAvgRatio: Double? = null,
    /** 今开：次日处置要用高开/低开口径判断，扫描当日不参与判定。 */
    val open: Double = 0.0,
)

/** 买入分批的一笔：时间点 + 仓位比例 + 触发条件（人话，直接照着下单）。 */
data class TailTranche(
    val time: String,
    val weightPct: Double,
    val condition: String,
)

/** 一只票的处置建议：买什么价、怎么分批、次日怎么走。 */
data class TailPlan(
    val buyLimit: Double,
    val tranches: List<TailTranche>,
    val sellLines: List<String>,
)

/** 四维打分的明细，界面按「维度 + 得分」逐条展示。 */
data class TailScorePart(
    val label: String,
    val score: Double,
    val note: String,
)

/** 结论等级：可买 / 观察（分数够但条件有缺）/ 淘汰。 */
enum class TailVerdict(val label: String) {
    BUY("可买"),
    WATCH("观察"),
    DROP("淘汰"),
}

/**
 * 一只票的尾盘结论。
 *
 * [reasons] 是所有过滤条件的逐条结果（含通过项），[rejectReason] 只放第一条未通过的原因，
 * 列表行上展示它，详情里再看全量；[scoreParts] 与 [score] 同源，避免界面另算一遍。
 */
data class TailDecision(
    val code: String,
    val name: String,
    val scannedAt: Long,
    val facts: TailFacts,
    val score: Double,
    val verdict: TailVerdict,
    val scoreParts: List<TailScorePart> = emptyList(),
    val reasons: List<String> = emptyList(),
    val rejectReason: String? = null,
    val limitUpDays: Int = 0,
    val plan: TailPlan? = null,
) {
    val passed: Boolean get() = verdict == TailVerdict.BUY
}

/** 一次扫描的完整结果，落盘与界面共用。 */
data class TailBatch(
    val decisions: List<TailDecision> = emptyList(),
    val scannedAt: Long = 0L,
    val poolId: String = "",
    val poolName: String = "",
    val analyzed: Int = 0,
    val failed: Int = 0,
    val elapsedMs: Long = 0L,
    val rulesText: String = "",
    /** 是否「仅用本地缓存」跑的：不发行情请求，缺数据的票记失败。 */
    val offline: Boolean = false,
) {
    val picked: Int get() = decisions.count { it.passed }
    val watched: Int get() = decisions.count { it.verdict == TailVerdict.WATCH }
}
