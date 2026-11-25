package com.stockpick.domain.market.model

/** 行情源能力。选源时按所需能力硬过滤，未实现的能力不得申报。 */
enum class Capability { SNAPSHOT, BATCH, DEPTH, HISTORY, STREAM, CALENDAR }

/**
 * 数据源静态描述：由适配器声明，参与选源排序与限流。
 *
 * @param priorScore 冷启动先验分（0~100），无历史样本时直接用它排序
 */
data class SourceDescriptor(
    val id: String,
    val displayName: String,
    val capabilities: Set<Capability>,
    val maxPerRequest: Int,
    val expectedLatencyMs: Int,
    val quotaPerMinute: Int,
    val requiresAuth: Boolean = false,
    val priorScore: Double = DEFAULT_PRIOR_SCORE,
) {
    init {
        require(id.isNotBlank()) { "source id must not be blank" }
        require(maxPerRequest > 0) { "maxPerRequest must be positive" }
        require(expectedLatencyMs > 0) { "expectedLatencyMs must be positive" }
        require(quotaPerMinute > 0) { "quotaPerMinute must be positive" }
    }

    companion object {
        const val DEFAULT_PRIOR_SCORE: Double = 55.0
    }
}

/** 失败分类，用于区分「网络挂了」和「字段变了」。 */
enum class FailureKind { TIMEOUT, HTTP, PARSE, EMPTY, UNKNOWN }

/** 单次请求结果，由网络/解析边界产生，交给 [HealthRecorder] 记账。 */
sealed interface AttemptOutcome {
    data class Success(val latencyMs: Long) : AttemptOutcome

    data class Failure(val kind: FailureKind, val detail: String = "") : AttemptOutcome
}

data class FailureCounts(
    val timeout: Int = 0,
    val http: Int = 0,
    val parse: Int = 0,
    val empty: Int = 0,
    val unknown: Int = 0,
) {
    val total: Int get() = timeout + http + parse + empty + unknown

    fun plus(kind: FailureKind): FailureCounts = when (kind) {
        FailureKind.TIMEOUT -> copy(timeout = timeout + 1)
        FailureKind.HTTP -> copy(http = http + 1)
        FailureKind.PARSE -> copy(parse = parse + 1)
        FailureKind.EMPTY -> copy(empty = empty + 1)
        FailureKind.UNKNOWN -> copy(unknown = unknown + 1)
    }
}

/**
 * 单个数据源的运行期健康指标。
 *
 * 用 EWMA 成功率而不是「成功数/总数」：后者被历史总量稀释，
 * 一个已经连续失败的源仍可能显示高成功率，导致选源选错。
 */
data class SourceHealth(
    val sourceId: String,
    val totalRequests: Long = 0,
    val successCount: Long = 0,
    val ewmaSuccessRate: Double = 0.5,
    val consecutiveFailures: Int = 0,
    val lastSuccessEpochMs: Long = 0,
    val latencySamplesMs: List<Long> = emptyList(),
    val failures: FailureCounts = FailureCounts(),
    val updatedAtEpochMs: Long = 0,
) {
    /** 延迟 p95；无样本返回 null，由上层决定先验值。 */
    fun p95LatencyMs(): Long? {
        if (latencySamplesMs.isEmpty()) return null
        val sorted = latencySamplesMs.sorted()
        val index = ((sorted.size - 1) * P95_PERCENTILE).toInt()
        return sorted[index]
    }

    companion object {
        const val MAX_LATENCY_SAMPLES: Int = 64
        private const val P95_PERCENTILE: Double = 0.95
    }
}

/**
 * 打分权重，四项非负且和为 1。
 *
 * 取值依据 2026-11-25 的端点实测（每源 20 次）：三家成功率均 100%，延迟差异显著
 * （p95：腾讯 143ms / 新浪 166ms / 东财 950ms）。按「功能重要性先验 × 实测区分度」
 * 归一后得到 success 0.40 / latency 0.37 / freshness 0.13 / stability 0.10。
 * 推导过程见 `docs/design/DS-20261121-02` 第 4.2.1 节。
 */
data class ScoreWeights(
    val success: Double = 0.40,
    val latency: Double = 0.37,
    val freshness: Double = 0.13,
    val stability: Double = 0.10,
) {
    init {
        require(success >= 0 && latency >= 0 && freshness >= 0 && stability >= 0) {
            "weights must be non-negative"
        }
        val sum = success + latency + freshness + stability
        require(kotlin.math.abs(sum - 1.0) < WEIGHT_TOLERANCE) { "weights must sum to 1, actual=$sum" }
    }

    companion object {
        private const val WEIGHT_TOLERANCE = 1e-6
    }
}

enum class ScoreState { WARMUP, ACTIVE, DEGRADED, DISABLED }

data class ScoreBreakdown(
    val successDim: Double,
    val latencyDim: Double,
    val freshnessDim: Double,
    val stabilityDim: Double,
    val rawScore: Double,
)

/** 一次打分的完整结果，包含可解释的分解项，便于日志与设置页展示。 */
data class SourceScore(
    val sourceId: String,
    val descriptor: SourceDescriptor,
    val total: Double,
    val breakdown: ScoreBreakdown,
    val state: ScoreState,
    val sampleCount: Long,
    val computedAtEpochMs: Long,
)
