package com.stockpick.domain.manage.repository

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageDefaults
import com.stockpick.domain.manage.model.PoolKind
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ManageRepositoryPoolTest {
    private fun repository(store: FakeManageStore = FakeManageStore()) = ManageRepository(store)

    @Test
    fun `默认含A股与深市两个内置池`() = runTest {
        val repo = repository()
        repo.load()
        val builtIns = repo.state.value.pools.filter { it.builtIn }
        assertEquals(2, builtIns.size)
        assertEquals(PoolKind.ALL_A, builtIns[0].kind)
        assertEquals("A股", builtIns[0].name)
        assertEquals(PoolKind.SZ_ONLY, builtIns[1].kind)
        assertEquals("深证交易所上市股票", builtIns[1].name)
    }

    @Test
    fun `新建自选池会归一代码并去重`() = runTest {
        val repo = repository()
        repo.load()
        val result = repo.createPool("核心持仓", PoolKind.CUSTOM, "600519, 000001，600519")
        assertTrue(result is Outcome.Success)
        val pool = repo.state.value.pools.first { it.name == "核心持仓" }
        assertEquals(listOf("600519.SH", "000001.SZ"), pool.symbols)
        assertEquals(PoolKind.CUSTOM, pool.kind)
    }

    @Test
    fun `自选池必须有可解析代码`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.createPool("空池", PoolKind.CUSTOM, "  ") is Outcome.Failure)
    }

    @Test
    fun `名称重复被拒绝`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.createPool("短线", PoolKind.CUSTOM, "600519") is Outcome.Success)
        assertTrue(repo.createPool("短线", PoolKind.CUSTOM, "000001") is Outcome.Failure)
    }

    @Test
    fun `内置池不可删除也不可改名`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.deletePool(ManageDefaults.POOL_ALL_A) is Outcome.Failure)
        assertTrue(repo.renamePool(ManageDefaults.POOL_SZSE, "深市") is Outcome.Failure)
    }

    @Test
    fun `自选池可改名并删除`() = runTest {
        val repo = repository()
        repo.load()
        repo.createPool("打新", PoolKind.CUSTOM, "601318")
        val pool = repo.state.value.pools.first { it.name == "打新" }
        assertTrue(repo.renamePool(pool.id, "打新池") is Outcome.Success)
        assertTrue(repo.deletePool(pool.id) is Outcome.Success)
        assertTrue(repo.state.value.pools.none { it.id == pool.id })
    }

    @Test
    fun `内置范围池不支持手工改代码`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.setPoolSymbols(ManageDefaults.POOL_ALL_A, "600519") is Outcome.Failure)
    }

    @Test
    fun `自选池可整体替换代码`() = runTest {
        val repo = repository()
        repo.load()
        repo.createPool("观察", PoolKind.CUSTOM, "600519")
        val pool = repo.state.value.pools.first { it.name == "观察" }
        assertTrue(repo.setPoolSymbols(pool.id, "000001, 300750.SZ") is Outcome.Success)
        val updated = repo.state.value.pools.first { it.id == pool.id }
        assertEquals(listOf("000001.SZ", "300750.SZ"), updated.symbols)
    }
}
