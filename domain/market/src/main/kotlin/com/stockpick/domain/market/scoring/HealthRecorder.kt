package com.stockpick.domain.market.scoring

import com.stockpick.domain.market.model.AttemptOutcome
import com.stockpick.domain.market.model.SourceHealth

/**
 * 健康指标记账器。纯函数式：输入旧状态与本次结果，输出新状态，
 * 不持有可变字段，便于并发使用与单测。
 */
class HealthRecorder(
    private val clock: () -> Long,
    private val ewmaAlpha: Double = DEFAULT_EWMA_ALPHA,
    private val maxSamples: Int = SourceHealth.MAX_LATENCY_SAMPLES,
) {
    init {
        require(ewmaAlpha > 0 && ewmaAlpha < 1) { "ewmaAlpha must be in (0,1)" }
        require(maxSamples > 0) { "maxSamples must be positive" }
    }

    fun record(health: SourceHealth, outcome: AttemptOutcome): SourceHealth {
        val now = clock()
        return when (outcome) {
            is AttemptOutcome.Success -> onSuccess(health, outcome.latencyMs, now)
            is AttemptOutcome.Failure -> onFailure(health, outcome, now)
        }
    }

    private fun onSuccess(health: SourceHealth, latencyMs: Long, now: Long): SourceHealth {
        val newEwma = if (health.totalRequests == 0L) {
            1.0
        } else {
            ewmaAlpha + (1 - ewmaAlpha) * health.ewmaSuccessRate
        }
        val samples = (health.latencySamplesMs + latencyMs.coerceAtLeast(0)).takeLast(maxSamples)
        return health.copy(
            totalRequests = health.totalRequests + 1,
            successCount = health.successCount + 1,
            ewmaSuccessRate = newEwma,
            consecutiveFailures = 0,
            lastSuccessEpochMs = now,
            latencySamplesMs = samples,
            updatedAtEpochMs = now,
        )
    }

    private fun onFailure(health: SourceHealth, outcome: AttemptOutcome.Failure, now: Long): SourceHealth {
        val newEwma = if (health.totalRequests == 0L) 0.0 else (1 - ewmaAlpha) * health.ewmaSuccessRate
        return health.copy(
            totalRequests = health.totalRequests + 1,
            ewmaSuccessRate = newEwma,
            consecutiveFailures = health.consecutiveFailures + 1,
            failures = health.failures.plus(outcome.kind),
            updatedAtEpochMs = now,
        )
    }

    companion object {
        const val DEFAULT_EWMA_ALPHA: Double = 0.05
    }
}
