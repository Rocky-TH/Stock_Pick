package com.stockpick.domain.manage.repository

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.CustomSourceSpec
import com.stockpick.domain.manage.model.SourceMode
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ManageRepositorySourceTest {
    private fun repository(store: FakeManageStore = FakeManageStore()) = ManageRepository(store)

    @Test
    fun `首次加载落出厂默认并对外广播`() = runTest {
        val store = FakeManageStore()
        val repo = repository(store)
        val loaded = repo.load()
        assertTrue(loaded is Outcome.Success)
        assertEquals(0, repo.state.value.pools.size)
        assertEquals(11, repo.state.value.strategies.size)
        assertEquals(SourceMode.AUTO, repo.state.value.source.mode)
    }

    @Test
    fun `手动模式必须指定数据源`() = runTest {
        val repo = repository()
        repo.load()
        val result = repo.setSourceMode(SourceMode.MANUAL, null)
        assertTrue(result is Outcome.Failure)
        assertTrue((result as Outcome.Failure).error.toString().contains("手动模式"))
    }

    @Test
    fun `不能钉选已被禁用的源`() = runTest {
        val repo = repository()
        repo.load()
        repo.setSourceEnabled("sina", false)
        val result = repo.setSourceMode(SourceMode.MANUAL, "sina")
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `自动模式下设置钉选后切换模式`() = runTest {
        val repo = repository()
        repo.load()
        repo.setSourceMode(SourceMode.MANUAL, "tencent")
        assertEquals(SourceMode.MANUAL, repo.state.value.source.mode)
        assertEquals("tencent", repo.state.value.source.pinnedSourceId)
        repo.setSourceMode(SourceMode.AUTO, null)
        assertEquals(SourceMode.AUTO, repo.state.value.source.mode)
        assertEquals(null, repo.state.value.source.pinnedSourceId)
    }

    @Test
    fun `至少保留一个可用源`() = runTest {
        val repo = repository()
        repo.load()
        listOf("tencent", "eastmoney", "sina").forEach { repo.setSourceEnabled(it, false) }
        val result = repo.setSourceEnabled("xueqiu", false)
        assertTrue(result is Outcome.Failure)
        assertEquals(3, repo.state.value.source.disabledSourceIds.size)
    }

    @Test
    fun `自定义源 ID 不得与内置源或已有自定义源重复`() = runTest {
        val repo = repository()
        repo.load()
        val spec = customSpec("custom-abc123")
        assertTrue(repo.addCustomSource(spec) is Outcome.Success)
        assertTrue(repo.addCustomSource(customSpec("custom-abc123")) is Outcome.Failure)
    }

    @Test
    fun `删除自定义源会解除钉选并回自动模式`() = runTest {
        val repo = repository()
        repo.load()
        repo.addCustomSource(customSpec("custom-abc123"))
        repo.setSourceMode(SourceMode.MANUAL, "custom-abc123")
        repo.removeCustomSource("custom-abc123")
        assertEquals(SourceMode.AUTO, repo.state.value.source.mode)
        assertEquals(null, repo.state.value.source.pinnedSourceId)
        assertEquals(0, repo.state.value.source.customSources.size)
    }

    @Test
    fun `写盘失败时内存状态不变`() = runTest {
        val store = FakeManageStore()
        val repo = repository(store)
        repo.load()
        store.failOnSave = true
        val result = repo.setSourceEnabled("sina", false)
        assertTrue(result is Outcome.Failure)
        assertTrue(repo.state.value.source.disabledSourceIds.isEmpty())
    }

    private fun customSpec(id: String) = CustomSourceSpec(
        id = id,
        displayName = "自建代理",
        urlTemplate = "https://example.com/q={code}",
        priorScore = 45.0,
    )
}

