@file:Suppress("TooManyFunctions")

package com.stockpick.domain.market.router

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.model.SourceHealth
import com.stockpick.domain.market.repository.ChangeReason
import com.stockpick.domain.market.repository.SourceChangeEvent
import com.stockpick.domain.market.scoring.HealthRecorder
import com.stockpick.domain.market.scoring.SourceScorer
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.SourceHealthStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class SourceRouterTest {
    private val now = 1_000_000L
    private val clock = { now }

    private fun descriptor(id: String, prior: Double = 60.0) = SourceDescriptor(
        id = id,
        displayName = id,
        capabilities = setOf(Capability.SNAPSHOT, Capability.BATCH),
        maxPerRequest = 50,
        expectedLatencyMs = 150,
        quotaPerMinute = 60,
        priorScore = prior,
    )

    private fun quote(code: String) = Quote(
        code = code,
        last = 10.0,
        open = 10.0,
        high = 10.0,
        low = 10.0,
        prevClose = 10.0,
        volume = 1_000L,
        turnover = 10_000.0,
        timestamp = Instant.ofEpochMilli(now),
    )

    private class FakeSource(
        override val descriptor: SourceDescriptor,
        private val ready: Boolean = true,
        private val behavior: suspend () -> Outcome<List<Quote>>,
    ) : MarketDataSource {
        override val isReady: Boolean get() = ready

        override suspend fun snapshot(codes: List<String>): Outcome<List<Quote>> = behavior()
    }

    private class FakeStore(initial: List<SourceHealth> = emptyList()) : SourceHealthStore {
        var saved = 0
            private set
        private var health = initial

        override suspend fun load(): List<SourceHealth> = health

        override suspend fun save(health: Collection<SourceHealth>): Outcome<Unit> {
            this.health = health.toList()
            saved++
            return Outcome.Success(Unit)
        }
    }

    private fun router(
        sources: List<MarketDataSource>,
        store: SourceHealthStore = FakeStore(),
        config: RouterConfig = RouterConfig(),
    ): SourceRouter {
        val recorder = HealthRecorder(clock = clock)
        val scorer = SourceScorer(clock = clock)
        return SourceRouter(
            deps = RouterDependencies(sources, recorder, scorer, store, clock),
            config = config,
        )
    }

    private fun healthy(sourceId: String) = SourceHealth(
        sourceId = sourceId,
        totalRequests = 10,
        successCount = 10,
        ewmaSuccessRate = 1.0,
        lastSuccessEpochMs = now,
        latencySamplesMs = listOf(100L),
        updatedAtEpochMs = now,
    )

    @Test
    fun `启动时按历史分数选出最高分源`() = runTest {
        val subject = router(
            listOf(
                FakeSource(descriptor("tencent")) { Outcome.Success(listOf(quote("600519.SH"))) },
                FakeSource(descriptor("eastmoney")) { Outcome.Success(listOf(quote("600519.SH"))) },
            ),
            FakeStore(listOf(healthy("tencent"))),
        )
        val result = subject.bootstrap()
        assertEquals("tencent", result.successOrFail().primary?.sourceId)
        assertEquals("tencent", subject.currentSourceId())
    }

    @Test
    fun `首选失败时切到备选并产生降级事件`() = runTest {
        val subject = router(
            listOf(
                FakeSource(descriptor("tencent", prior = 80.0)) { Outcome.Failure(AppError.Network("http 500")) },
                FakeSource(descriptor("eastmoney")) { Outcome.Success(listOf(quote("600519.SH"))) },
            ),
        )
        subject.bootstrap()
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(TIMEOUT_MS) { subject.sourceEvents.firstMatch(ChangeReason.FAILOVER) }
        }
        val batch = subject.quotes(listOf("600519.SH")).successOrFail()
        assertEquals("eastmoney", batch.sourceId)
        assertEquals("eastmoney", subject.currentSourceId())
        assertEquals("tencent", event.await().previousSourceId)
    }

    @Test
    fun `全链失败返回数据不可用`() = runTest {
        val subject = router(
            listOf(
                FakeSource(descriptor("tencent")) { Outcome.Failure(AppError.Network("timeout")) },
                FakeSource(descriptor("eastmoney")) { Outcome.Failure(AppError.Network("http 503")) },
            ),
        )
        val result = subject.quotes(listOf("600519.SH"))
        assertTrue(result is Outcome.Failure)
        assertTrue((result as Outcome.Failure).error is AppError.DataUnavailable)
    }

    @Test
    fun `空代码列表被拒绝`() = runTest {
        val subject = router(listOf(FakeSource(descriptor("tencent")) { Outcome.Success(emptyList()) }))
        val result = subject.quotes(emptyList())
        assertTrue(result is Outcome.Failure)
        assertTrue((result as Outcome.Failure).error is AppError.InvalidConfig)
    }

    @Test
    fun `flush 会把健康数据交给存储`() = runTest {
        val store = FakeStore()
        val subject = router(
            listOf(FakeSource(descriptor("tencent")) { Outcome.Success(listOf(quote("600519.SH"))) }),
            store,
        )
        subject.bootstrap()
        subject.quotes(listOf("600519.SH"))
        subject.flush()
        assertTrue(store.saved >= 1)
    }

    @Test
    fun `返回空批次时继续尝试下一个源`() = runTest {
        val subject = router(
            listOf(
                FakeSource(descriptor("tencent", prior = 80.0)) { Outcome.Success(emptyList()) },
                FakeSource(descriptor("sina")) { Outcome.Success(listOf(quote("600519.SH"))) },
            ),
        )
        val batch = subject.quotes(listOf("600519.SH")).successOrFail()
        assertEquals("sina", batch.sourceId)
        assertEquals(2, batch.attempts)
    }

    @Test
    fun `未配置凭证的源即使先验分最高也不参与选源`() = runTest {
        val subject = router(
            listOf(
                FakeSource(descriptor("xueqiu", prior = 90.0), ready = false) {
                    Outcome.Success(listOf(quote("600519.SH")))
                },
                FakeSource(descriptor("tencent", prior = 70.0)) { Outcome.Success(listOf(quote("600519.SH"))) },
            ),
        )
        val election = subject.bootstrap().successOrFail()
        assertEquals("tencent", election.primary?.sourceId)
        assertTrue(election.excluded.any { it.sourceId == "xueqiu" && it.reason.contains("credentials") })
        assertEquals("tencent", subject.lastSelection()?.primary?.sourceId)
    }

    @Test
    fun `诊断重算立即采用最新样本`() = runTest {
        val subject = router(
            listOf(FakeSource(descriptor("tencent")) { Outcome.Success(listOf(quote("600519.SH"))) }),
        )
        subject.bootstrap()
        subject.quotes(listOf("600519.SH"))

        val rescored = subject.rescoreNow().successOrFail()
        assertEquals("tencent", rescored.primary?.sourceId)
        assertTrue((rescored.primary?.sampleCount ?: 0) >= 1)

        val stat = subject.healthSnapshot().first { it.sourceId == "tencent" }
        assertEquals(1, stat.totalRequests)
        assertTrue(stat.lastSuccessEpochMs > 0)
    }

    @Test
    fun `管理页禁用的源被剔除且不参与打分`() = runTest {
        val subject = router(
            listOf(
                FakeSource(descriptor("tencent", prior = 82.0)) { Outcome.Success(listOf(quote("600519.SH"))) },
                FakeSource(descriptor("sina", prior = 60.0)) { Outcome.Success(listOf(quote("600519.SH"))) },
            ),
        )
        subject.bootstrap()
        val election = subject.setSelectionOverride(setOf("tencent"), null).successOrFail()
        assertEquals("sina", election.primary?.sourceId)
        assertTrue(election.excluded.any { it.sourceId == "tencent" && it.reason == "disabled by user" })
        assertEquals(listOf("sina"), subject.lastSelection()?.chain?.map { it.sourceId })
    }

    @Test
    fun `手动钉选让低分源成为首选`() = runTest {
        val subject = router(
            listOf(
                FakeSource(descriptor("tencent", prior = 82.0)) { Outcome.Success(listOf(quote("600519.SH"))) },
                FakeSource(descriptor("sina", prior = 55.0)) { Outcome.Success(listOf(quote("600519.SH"))) },
            ),
        )
        subject.bootstrap()
        val election = subject.setSelectionOverride(emptySet(), "sina").successOrFail()
        assertEquals("sina", election.primary?.sourceId)
        assertTrue(election.manual)
        assertEquals("sina", subject.currentSourceId())
    }

    @Test
    fun `运行期注册的自定义源参与选源`() = runTest {
        val subject = router(
            listOf(FakeSource(descriptor("tencent", prior = 70.0)) { Outcome.Success(listOf(quote("600519.SH"))) }),
        )
        subject.bootstrap()
        val custom = FakeSource(descriptor("custom-proxy1", prior = 75.0)) {
            Outcome.Success(listOf(quote("600519.SH")))
        }
        val election = subject.setExtraSources(listOf(custom)).successOrFail()
        assertEquals("custom-proxy1", election.primary?.sourceId)
        val batch = subject.quotes(listOf("600519.SH")).successOrFail()
        assertEquals("custom-proxy1", batch.sourceId)
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}

private fun <T> Outcome<T>.successOrFail(): T = when (this) {
    is Outcome.Success -> data
    is Outcome.Failure -> throw AssertionError("expected success but got $error")
}

private suspend fun Flow<SourceChangeEvent>.firstMatch(reason: ChangeReason): SourceChangeEvent =
    first { it.reason == reason }
