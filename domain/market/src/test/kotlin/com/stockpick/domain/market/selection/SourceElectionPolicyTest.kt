@file:Suppress("LongParameterList")

package com.stockpick.domain.market.selection

import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.ScoreBreakdown
import com.stockpick.domain.market.model.ScoreState
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.model.SourceScore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceElectionPolicyTest {
    private val policy = SourceElectionPolicy()
    private val now = 1_000L

    private fun descriptor(id: String, vararg caps: Capability, latency: Int = 150) = SourceDescriptor(
        id = id,
        displayName = id,
        capabilities = caps.toSet(),
        maxPerRequest = 50,
        expectedLatencyMs = latency,
        quotaPerMinute = 60,
    )

    private fun score(
        id: String,
        total: Double,
        vararg caps: Capability,
        state: ScoreState = ScoreState.ACTIVE,
        latency: Int = 150,
    ) = SourceScore(
        sourceId = id,
        descriptor = descriptor(id, *caps, latency = latency),
        total = total,
        breakdown = ScoreBreakdown(1.0, 1.0, 1.0, 1.0, total / 100),
        state = state,
        sampleCount = 10,
        computedAtEpochMs = now,
    )

    @Test
    fun `按分数降序选取首选并截取两个备选`() {
        val scores = listOf(
            score("tencent", 80.0, Capability.SNAPSHOT, Capability.BATCH),
            score("eastmoney", 70.0, Capability.SNAPSHOT, Capability.BATCH),
            score("sina", 60.0, Capability.SNAPSHOT, Capability.BATCH),
            score("weak", 5.0, Capability.SNAPSHOT, Capability.BATCH),
        )
        val result = policy.elect(scores, setOf(Capability.SNAPSHOT), now)
        assertEquals("tencent", result.primary?.sourceId)
        assertEquals(listOf("eastmoney", "sina"), result.fallbacks.map { it.sourceId })
        assertTrue(result.excluded.any { it.sourceId == "weak" })
    }

    @Test
    fun `能力不足的源被硬过滤并记录原因`() {
        val scores = listOf(
            score("tencent", 90.0, Capability.SNAPSHOT, Capability.BATCH),
            score("sina", 55.0, Capability.SNAPSHOT, Capability.BATCH, Capability.DEPTH),
        )
        val result = policy.elect(scores, setOf(Capability.DEPTH), now)
        assertEquals("sina", result.primary?.sourceId)
        val excluded = result.excluded.first { it.sourceId == "tencent" }
        assertTrue(excluded.reason.contains("missing capabilities"))
    }

    @Test
    fun `最高分低于可选阈值时仍选但标记降级启动`() {
        val result = policy.elect(
            listOf(score("sina", 35.0, Capability.SNAPSHOT)),
            setOf(Capability.SNAPSHOT),
            now,
        )
        assertEquals("sina", result.primary?.sourceId)
        assertTrue(result.degradedStart)
    }

    @Test
    fun `低于硬下限视为不可用`() {
        val result = policy.elect(listOf(score("broken", 5.0, Capability.SNAPSHOT)), setOf(Capability.SNAPSHOT), now)
        assertNull(result.primary)
    }

    @Test
    fun `禁用源不参与排序`() {
        val result = policy.elect(
            listOf(
                score("xueqiu", 95.0, Capability.SNAPSHOT, state = ScoreState.DISABLED),
                score("tencent", 70.0, Capability.SNAPSHOT),
            ),
            setOf(Capability.SNAPSHOT),
            now,
        )
        assertEquals("tencent", result.primary?.sourceId)
        assertTrue(result.excluded.any { it.sourceId == "xueqiu" && it.reason == "disabled" })
    }

    @Test
    fun `同分时按声明延迟排序`() {
        val result = policy.elect(
            listOf(
                score("slow", 70.0, Capability.SNAPSHOT, latency = 500),
                score("fast", 70.0, Capability.SNAPSHOT, latency = 100),
            ),
            setOf(Capability.SNAPSHOT),
            now,
        )
        assertEquals("fast", result.primary?.sourceId)
    }

    @Test
    fun `钉选源即使分数更低也作为首选并标记 manual`() {
        val result = policy.elect(
            ElectionRequest(
                scores = listOf(
                    score("tencent", 82.0, Capability.SNAPSHOT),
                    score("sina", 60.0, Capability.SNAPSHOT),
                ),
                required = setOf(Capability.SNAPSHOT),
                nowMs = now,
                pinnedId = "sina",
            ),
        )
        assertEquals("sina", result.primary?.sourceId)
        assertTrue(result.manual)
        assertEquals(listOf("tencent"), result.fallbacks.map { it.sourceId })
    }

    @Test
    fun `钉选未知源时回落自动排序并记录剔除原因`() {
        val result = policy.elect(
            ElectionRequest(
                scores = listOf(score("tencent", 70.0, Capability.SNAPSHOT)),
                required = setOf(Capability.SNAPSHOT),
                nowMs = now,
                pinnedId = "gone",
            ),
        )
        assertEquals("tencent", result.primary?.sourceId)
        assertTrue(!result.manual)
        assertTrue(result.excluded.any { it.sourceId == "gone" && it.reason == "pinned source unknown" })
    }
}

