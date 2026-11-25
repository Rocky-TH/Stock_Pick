@file:Suppress("LongParameterList")

package com.stockpick.domain.market.scoring

import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.ScoreState
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.model.SourceHealth
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceScorerTest {
    private val now = 10_000_000L
    private val clock = { now }
    private val scorer = SourceScorer(clock = clock)

    private val descriptor = SourceDescriptor(
        id = "tencent",
        displayName = "腾讯行情",
        capabilities = setOf(Capability.SNAPSHOT, Capability.BATCH),
        maxPerRequest = 50,
        expectedLatencyMs = 150,
        quotaPerMinute = 120,
        priorScore = 70.0,
    )

    private fun health(
        total: Long = 10,
        ewma: Double = 1.0,
        consecutive: Int = 0,
        samples: List<Long> = listOf(100L, 120L, 140L),
        lastSuccess: Long = now,
        updatedAt: Long = now,
    ) = SourceHealth(
        sourceId = descriptor.id,
        totalRequests = total,
        successCount = total,
        ewmaSuccessRate = ewma,
        consecutiveFailures = consecutive,
        lastSuccessEpochMs = lastSuccess,
        latencySamplesMs = samples,
        updatedAtEpochMs = updatedAt,
    )

    @Test
    fun `无历史样本直接使用先验分`() {
        val score = scorer.score(descriptor, SourceHealth(descriptor.id))
        assertEquals(70.0, score.total)
        assertEquals(ScoreState.WARMUP, score.state)
        assertEquals(0L, score.sampleCount)
    }

    @Test
    fun `全优样本得满分`() {
        val score = scorer.score(descriptor, health())
        assertEquals(100.0, score.total)
        assertEquals(ScoreState.ACTIVE, score.state)
        assertEquals(1.0, score.breakdown.latencyDim)
    }

    @Test
    fun `延迟到 1200ms 时延迟维度归零`() {
        val score = scorer.score(descriptor, health(samples = listOf(1_200L)))
        assertEquals(0.0, score.breakdown.latencyDim)
        assertEquals(63.0, score.total)
    }

    @Test
    fun `延迟中位数区间线性映射`() {
        val score = scorer.score(descriptor, health(samples = listOf(675L)))
        assertEquals(0.5, score.breakdown.latencyDim, 1e-9)
        assertEquals(81.5, score.total, 1e-9)
    }

    @Test
    fun `连续三次失败进入降级态`() {
        val score = scorer.score(descriptor, health(consecutive = 3))
        assertEquals(ScoreState.DEGRADED, score.state)
        assertTrue(score.total < 100.0)
    }

    @Test
    fun `样本不足十次时与先验分混合`() {
        val score = scorer.score(descriptor, health(total = 1, samples = emptyList()))
        assertTrue(score.total in 70.0..84.9) { "actual=${score.total}" }
        assertEquals(ScoreState.WARMUP, score.state)
    }

    @Test
    fun `超过七天未更新按四成权重回退先验`() {
        val stale = health(updatedAt = now - 8L * 24 * 3600 * 1000)
        val score = scorer.score(descriptor, stale)
        assertEquals(100.0 * 0.6 + 70.0 * 0.4, score.total, 1e-9)
    }

    @Test
    fun `坏样本 NaN 被压成零分维度`() {
        val score = scorer.score(descriptor, health(ewma = Double.NaN))
        assertEquals(0.0, score.breakdown.successDim)
        assertEquals(60.0, score.total, 1e-9)
    }

    @Test
    fun `新鲜度随时间衰减`() {
        val score = scorer.score(descriptor, health(lastSuccess = now - 60_000L))
        assertEquals(0.0, score.breakdown.freshnessDim)
    }
}

