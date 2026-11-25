package com.stockpick.domain.market.scoring

import com.stockpick.domain.market.model.ScoreBreakdown
import com.stockpick.domain.market.model.ScoreState
import com.stockpick.domain.market.model.ScoreWeights
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.model.SourceHealth
import com.stockpick.domain.market.model.SourceScore

/** 打分参数集中在这里，权重之外的可调项不散落在代码里。 */
data class ScoreConfig(
    val minSamplesForFullTrust: Long = DEFAULT_MIN_SAMPLES,
    val latencyFullScoreMs: Long = DEFAULT_LATENCY_FULL_MS,
    val latencyZeroScoreMs: Long = DEFAULT_LATENCY_ZERO_MS,
    val freshnessWindowMs: Long = DEFAULT_FRESHNESS_WINDOW_MS,
    val stabilityLimit: Int = DEFAULT_STABILITY_LIMIT,
    val minSelectableScore: Double = DEFAULT_MIN_SELECTABLE,
    val degradeAfterConsecutiveFailures: Int = DEFAULT_DEGRADE_FAILURES,
    val staleHorizonMs: Long = DEFAULT_STALE_HORIZON_MS,
    val staleBlendWithPrior: Double = DEFAULT_STALE_BLEND,
) {
    init {
        require(minSamplesForFullTrust > 0) { "minSamplesForFullTrust must be positive" }
        require(latencyFullScoreMs in 1 until latencyZeroScoreMs) {
            "latencyFullScoreMs must be positive and less than latencyZeroScoreMs"
        }
        require(freshnessWindowMs > 0) { "freshnessWindowMs must be positive" }
        require(stabilityLimit > 0) { "stabilityLimit must be positive" }
        require(minSelectableScore in SCORE_FLOOR..SCORE_CEIL) { "minSelectableScore must be in 0..100" }
        require(staleBlendWithPrior in 0.0..1.0) { "staleBlendWithPrior must be in 0..1" }
    }

    companion object {
        const val DEFAULT_MIN_SAMPLES = 10L

        /** 实测最快 p50 约 105ms、次慢 124ms，取 150ms 为满分线并留余量。 */
        const val DEFAULT_LATENCY_FULL_MS = 150L

        /** 实测最差 p95 为 950ms，取 1200ms 归零，避免一次抖动直接打 0。 */
        const val DEFAULT_LATENCY_ZERO_MS = 1_200L
        const val DEFAULT_FRESHNESS_WINDOW_MS = 60_000L
        const val DEFAULT_STABILITY_LIMIT = 5
        const val DEFAULT_MIN_SELECTABLE = 40.0
        const val DEFAULT_DEGRADE_FAILURES = 3
        const val DEFAULT_STALE_BLEND = 0.4

        private const val MILLIS_PER_HOUR = 3_600_000L
        private const val HOURS_PER_DAY = 24L
        private const val STALE_DAYS = 7L
        const val DEFAULT_STALE_HORIZON_MS = STALE_DAYS * HOURS_PER_DAY * MILLIS_PER_HOUR

        const val SCORE_FLOOR = 0.0
        const val SCORE_CEIL = 100.0
    }
}

/**
 * 平台打分器：成功率 40% + 延迟 37% + 新鲜度 13% + 稳定性 10%（权重按实测区分度校准）。
 *
 * - 无历史样本直接用 `descriptor.priorScore`（冷启动先验）
 * - 样本不足 10 次时与先验分线性混合，避免一次失败把首选打死
 * - 历史数据超过 7 天按 40% 权重回退到先验，防止"很久以前很好"长期霸榜
 */
class SourceScorer(
    private val weights: ScoreWeights = ScoreWeights(),
    private val clock: () -> Long,
    private val config: ScoreConfig = ScoreConfig(),
) {
    fun score(descriptor: SourceDescriptor, health: SourceHealth): SourceScore {
        val now = clock()
        val dims = breakdown(health, now)
        val total = totalScore(descriptor, health, dims)
        return SourceScore(
            sourceId = descriptor.id,
            descriptor = descriptor,
            total = total,
            breakdown = dims,
            state = resolveState(health, total),
            sampleCount = health.totalRequests,
            computedAtEpochMs = now,
        )
    }

    private fun breakdown(health: SourceHealth, now: Long): ScoreBreakdown {
        val success = sanitize(health.ewmaSuccessRate)
        val latency = latencyDim(health.p95LatencyMs())
        val freshness = freshnessDim(health.lastSuccessEpochMs, now)
        val stability = sanitize(1.0 - health.consecutiveFailures.toDouble() / config.stabilityLimit)
        val raw = weights.success * success +
            weights.latency * latency +
            weights.freshness * freshness +
            weights.stability * stability
        return ScoreBreakdown(
            successDim = success,
            latencyDim = latency,
            freshnessDim = freshness,
            stabilityDim = stability,
            rawScore = sanitize(raw),
        )
    }

    private fun totalScore(
        descriptor: SourceDescriptor,
        health: SourceHealth,
        dims: ScoreBreakdown,
    ): Double {
        if (health.totalRequests == 0L) return descriptor.priorScore
        val rawPercent = dims.rawScore * ScoreConfig.SCORE_CEIL
        var total = rawPercent
        if (health.totalRequests < config.minSamplesForFullTrust) {
            val trust = health.totalRequests.toDouble() / config.minSamplesForFullTrust
            total = rawPercent * trust + descriptor.priorScore * (1 - trust)
        }
        if (clock() - health.updatedAtEpochMs > config.staleHorizonMs) {
            total = total * (1 - config.staleBlendWithPrior) +
                descriptor.priorScore * config.staleBlendWithPrior
        }
        return total.coerceIn(ScoreConfig.SCORE_FLOOR, ScoreConfig.SCORE_CEIL)
    }

    private fun latencyDim(p95: Long?): Double {
        if (p95 == null) return NEUTRAL_DIM
        val full = config.latencyFullScoreMs
        val zero = config.latencyZeroScoreMs
        return sanitize(1.0 - (p95 - full).toDouble() / (zero - full))
    }

    private fun freshnessDim(lastSuccess: Long, now: Long): Double {
        if (lastSuccess <= 0) return 0.0
        val age = (now - lastSuccess).coerceAtLeast(0)
        return sanitize(1.0 - age.toDouble() / config.freshnessWindowMs)
    }

    private fun resolveState(health: SourceHealth, total: Double): ScoreState = when {
        health.totalRequests < config.minSamplesForFullTrust -> ScoreState.WARMUP
        health.consecutiveFailures >= config.degradeAfterConsecutiveFailures -> ScoreState.DEGRADED
        total < config.minSelectableScore -> ScoreState.DEGRADED
        else -> ScoreState.ACTIVE
    }

    /** 防御坏样本：NaN/Inf/超界统一压到 [0,1]。 */
    private fun sanitize(value: Double): Double {
        if (value.isNaN() || value.isInfinite() || value < -UPPER_CLAMP || value > UPPER_CLAMP) return 0.0
        return value.coerceIn(0.0, 1.0)
    }

    private companion object {
        const val NEUTRAL_DIM = 0.5
        const val UPPER_CLAMP = 1_000.0
    }
}
