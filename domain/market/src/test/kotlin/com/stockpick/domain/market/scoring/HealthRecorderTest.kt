package com.stockpick.domain.market.scoring

import com.stockpick.domain.market.model.AttemptOutcome
import com.stockpick.domain.market.model.FailureKind
import com.stockpick.domain.market.model.SourceHealth
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HealthRecorderTest {
    private val clock = { 1_000L }
    private val recorder = HealthRecorder(clock = clock)

    @Test
    fun `首次成功把成功率置为 1 并记录延迟`() {
        val result = recorder.record(SourceHealth("tencent"), AttemptOutcome.Success(120))
        assertEquals(1L, result.totalRequests)
        assertEquals(1L, result.successCount)
        assertEquals(1.0, result.ewmaSuccessRate)
        assertEquals(listOf(120L), result.latencySamplesMs)
        assertEquals(1_000L, result.lastSuccessEpochMs)
    }

    @Test
    fun `失败累加连续失败并按类型计数`() {
        var health = SourceHealth("tencent")
        repeat(3) { health = recorder.record(health, AttemptOutcome.Failure(FailureKind.TIMEOUT)) }
        assertEquals(3, health.consecutiveFailures)
        assertEquals(3, health.failures.timeout)
        assertEquals(3L, health.totalRequests)
        assertTrue(health.ewmaSuccessRate < 0.5)
    }

    @Test
    fun `成功后连续失败清零`() {
        var health = recorder.record(SourceHealth("tencent"), AttemptOutcome.Failure(FailureKind.HTTP))
        health = recorder.record(health, AttemptOutcome.Success(80))
        assertEquals(0, health.consecutiveFailures)
        assertEquals(2L, health.totalRequests)
    }

    @Test
    fun `延迟样本只保留最近 64 个`() {
        var health = SourceHealth("tencent")
        repeat(70) { index -> health = recorder.record(health, AttemptOutcome.Success(index.toLong())) }
        assertEquals(SourceHealth.MAX_LATENCY_SAMPLES, health.latencySamplesMs.size)
        assertEquals(69L, health.latencySamplesMs.last())
    }

    @Test
    fun `p95 取排序后的 95 分位`() {
        val health = SourceHealth("tencent", latencySamplesMs = (1L..100L).toList())
        assertEquals(95L, health.p95LatencyMs())
    }

    @Test
    fun `无延迟样本时 p95 为空`() {
        assertEquals(null, SourceHealth("tencent").p95LatencyMs())
    }
}
