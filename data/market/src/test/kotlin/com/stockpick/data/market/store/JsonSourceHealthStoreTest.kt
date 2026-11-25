package com.stockpick.data.market.store

import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.model.FailureCounts
import com.stockpick.domain.market.model.SourceHealth
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class JsonSourceHealthStoreTest {
    @TempDir
    lateinit var tempDir: Path

    private fun store() = JsonSourceHealthStore(File(tempDir.toFile(), JsonSourceHealthStore.FILE_NAME))

    private val sample = SourceHealth(
        sourceId = "tencent",
        totalRequests = 12,
        successCount = 10,
        ewmaSuccessRate = 0.87,
        consecutiveFailures = 2,
        lastSuccessEpochMs = 1_760_000_000_000L,
        latencySamplesMs = listOf(100L, 120L, 140L),
        failures = FailureCounts(timeout = 1, http = 1),
        updatedAtEpochMs = 1_760_000_100_000L,
    )

    @Test
    fun `写入后能原样读回`() = runTest {
        val store = store()
        val saved = store.save(listOf(sample))
        assertTrue(saved is Outcome.Success)
        assertEquals(listOf(sample), store.load())
    }

    @Test
    fun `文件不存在时返回空集合`() = runTest {
        assertEquals(emptyList<SourceHealth>(), store().load())
    }

    @Test
    fun `坏文件降级为空集合且不抛异常`() = runTest {
        val file = File(tempDir.toFile(), JsonSourceHealthStore.FILE_NAME)
        file.writeText("{broken json")
        assertEquals(emptyList<SourceHealth>(), store().load())
    }

    @Test
    fun `多次写入不残留临时文件`() = runTest {
        val store = store()
        store.save(listOf(sample))
        store.save(listOf(sample.copy(totalRequests = 13)))
        val tmp = File(tempDir.toFile(), "${JsonSourceHealthStore.FILE_NAME}.tmp")
        assertFalse(tmp.exists())
        assertEquals(13L, store.load().first().totalRequests)
    }
}
