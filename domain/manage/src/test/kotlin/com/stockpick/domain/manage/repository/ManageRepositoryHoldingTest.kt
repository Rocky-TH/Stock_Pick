package com.stockpick.domain.manage.repository

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageDefaults
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 持仓：卖出规则的真实成本来源，校验代码归一、成本合法与建仓日保留。 */
class ManageRepositoryHoldingTest {
    private fun repository(store: FakeManageStore = FakeManageStore()) = ManageRepository(store)

    @Test
    fun `添加持仓后代码被归一且成本按输入保存`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.upsertHolding("sh600519", "1720.5", openedAt = 1000L) is Outcome.Success)
        val holding = repo.state.value.holdings.single()
        assertEquals("600519.SH", holding.symbol)
        assertEquals(1720.5, holding.costPrice)
        assertEquals(1000L, holding.openedAt)
    }

    @Test
    fun `改成本时保留原建仓日`() = runTest {
        val repo = repository()
        repo.load()
        repo.upsertHolding("300750", "180", openedAt = 1000L)
        repo.upsertHolding("300750.SZ", "210", openedAt = 2000L)
        val holding = repo.state.value.holdings.single()
        assertEquals(210.0, holding.costPrice)
        assertEquals(1000L, holding.openedAt)
    }

    @Test
    fun `非法代码或成本被拒绝`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.upsertHolding("abc", "10", 1000L) is Outcome.Failure)
        assertTrue(repo.upsertHolding("600519", "0", 1000L) is Outcome.Failure)
        assertTrue(repo.upsertHolding("600519", "-5", 1000L) is Outcome.Failure)
        assertTrue(repo.state.value.holdings.isEmpty())
    }

    @Test
    fun `删除持仓后不再参与卖出判定`() = runTest {
        val repo = repository()
        repo.load()
        repo.upsertHolding("000001", "12.5", 1000L)
        assertTrue(repo.removeHolding("000001.SZ") is Outcome.Success)
        assertTrue(repo.state.value.holdings.isEmpty())
        assertTrue(repo.removeHolding("000001.SZ") is Outcome.Failure)
    }

    @Test
    fun `持仓随快照一并落盘`() = runTest {
        val store = FakeManageStore(current = ManageDefaults.snapshot())
        val repo = repository(store)
        repo.load()
        repo.upsertHolding("600519", "1500", 1000L)
        assertEquals(1, store.current?.holdings?.size)
    }
}
