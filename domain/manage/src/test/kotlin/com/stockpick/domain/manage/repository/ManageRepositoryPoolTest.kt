package com.stockpick.domain.manage.repository

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@Suppress("TooManyFunctions") // 池的增删改查与迁移各占一条用例，拆类反而看不到全貌
class ManageRepositoryPoolTest {
    private fun repository(store: FakeManageStore = FakeManageStore()) = ManageRepository(store)

    @Test
    fun `默认没有内置股票池`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.state.value.pools.isEmpty())
        assertTrue(repo.state.value.pools.none { it.builtIn })
    }

    @Test
    fun `旧档的两个内置范围池被迁移清除`() = runTest {
        val store = FakeManageStore(
            current = ManageSnapshot(
                pools = listOf(
                    StockPool("pool-all-a", "A股", PoolKind.ALL_A, builtIn = true),
                    StockPool("pool-szse", "深证交易所上市股票", PoolKind.SZ_ONLY, builtIn = true),
                    StockPool("pool-keep", "自选", PoolKind.CUSTOM, listOf("600519.SH")),
                ),
            ),
        )
        val repo = repository(store)
        repo.load()
        assertEquals(listOf("pool-keep"), repo.state.value.pools.map { it.id })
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
    fun `自选池允许先建空池再搜索添加`() = runTest {
        val repo = repository()
        repo.load()
        val result = repo.createPool("待选", PoolKind.CUSTOM, "  ")
        assertTrue(result is Outcome.Success)
        val pool = repo.state.value.pools.first { it.name == "待选" }
        assertTrue(pool.symbols.isEmpty())
    }

    @Test
    fun `不可解析的代码仍被拒绝`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.createPool("坏代码", PoolKind.CUSTOM, "not-a-code") is Outcome.Failure)
    }

    @Test
    fun `名称重复被拒绝`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.createPool("短线", PoolKind.CUSTOM, "600519") is Outcome.Success)
        assertTrue(repo.createPool("短线", PoolKind.CUSTOM, "000001") is Outcome.Failure)
    }

    @Test
    fun `旧版内置池 id 已不存在`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.deletePool("pool-all-a") is Outcome.Failure)
        assertTrue(repo.renamePool("pool-szse", "深市") is Outcome.Failure)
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
    fun `搜索添加按增量合并并去重`() = runTest {
        val repo = repository()
        repo.load()
        repo.createPool("批量", PoolKind.CUSTOM, "600519")
        val pool = repo.state.value.pools.first { it.name == "批量" }
        assertTrue(repo.addPoolSymbols(pool.id, listOf("600519.SH", "000001", "300750.SZ")) is Outcome.Success)
        val updated = repo.state.value.pools.first { it.id == pool.id }
        assertEquals(listOf("600519.SH", "000001.SZ", "300750.SZ"), updated.symbols)
        // 再添加同一批不产生重复，也不报错
        assertTrue(repo.addPoolSymbols(pool.id, listOf("000001.SZ")) is Outcome.Success)
        val afterSecond = repo.state.value.pools.first { it.id == pool.id }
        assertEquals(listOf("600519.SH", "000001.SZ", "300750.SZ"), afterSecond.symbols)
    }

    @Test
    fun `搜索添加拒绝空列表与非法代码`() = runTest {
        val repo = repository()
        repo.load()
        repo.createPool("空", PoolKind.CUSTOM, "")
        val pool = repo.state.value.pools.first { it.name == "空" }
        assertTrue(repo.addPoolSymbols(pool.id, emptyList()) is Outcome.Failure)
        assertTrue(repo.addPoolSymbols(pool.id, listOf("bad")) is Outcome.Failure)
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

    @Test
    fun `移除单只不影响其他成分股`() = runTest {
        val repo = repository()
        repo.load()
        repo.createPool("删一只", PoolKind.CUSTOM, "600519, 000001, 300750")
        val pool = repo.state.value.pools.first { it.name == "删一只" }
        assertTrue(repo.removePoolSymbol(pool.id, "000001.SZ") is Outcome.Success)
        assertEquals(listOf("600519.SH", "300750.SZ"), repo.state.value.pools.first { it.id == pool.id }.symbols)
        // 再删已不存在的、或非法代码，都不改变内容
        assertTrue(repo.removePoolSymbol(pool.id, "000001.SZ") is Outcome.Success)
        assertEquals(listOf("600519.SH", "300750.SZ"), repo.state.value.pools.first { it.id == pool.id }.symbols)
        assertTrue(repo.removePoolSymbol(pool.id, "bad") is Outcome.Failure)
        assertTrue(repo.removePoolSymbol("pool-missing", "600519.SH") is Outcome.Failure)
    }

    @Test
    fun `移除后落盘再读仍生效`() = runTest {
        val store = FakeManageStore()
        val repo = repository(store)
        repo.load()
        repo.createPool("持久", PoolKind.CUSTOM, "600519, 000001")
        val pool = repo.state.value.pools.first()
        repo.removePoolSymbol(pool.id, "600519.SH")
        val reloaded = repository(store)
        reloaded.load()
        assertEquals(listOf("000001.SZ"), reloaded.state.value.pools.first().symbols)
    }

    @Test
    fun `新建池默认保留本地数据`() = runTest {
        val repo = repository()
        repo.load()
        repo.createPool("默认", PoolKind.CUSTOM, "600519")
        assertTrue(repo.state.value.pools.first { it.name == "默认" }.keepLocalData)
    }

    @Test
    fun `可以关掉池的本地数据保留并落盘`() = runTest {
        val store = FakeManageStore()
        val repo = repository(store)
        repo.load()
        repo.createPool("只看不存", PoolKind.CUSTOM, "600519")
        val pool = repo.state.value.pools.first()

        assertTrue(repo.setPoolLocalData(pool.id, false) is Outcome.Success)
        assertFalse(repo.state.value.pools.first().keepLocalData)
        // 落盘后再读，开关保持关闭
        val reloaded = repository(store)
        reloaded.load()
        assertFalse(reloaded.state.value.pools.first().keepLocalData)

        // 重复设置同一个值不报错
        assertTrue(repo.setPoolLocalData(pool.id, false) is Outcome.Success)
        assertFalse(repo.setPoolLocalData("pool-missing", true) is Outcome.Success)
    }

    @Test
    fun `绑定策略按管理页顺序保存并落盘`() = runTest {
        val store = FakeManageStore()
        val repo = repository(store)
        repo.load()
        repo.createPool("绑定池", PoolKind.CUSTOM, "600519")
        val pool = repo.state.value.pools.first()
        val ids = repo.state.value.strategies.map { it.id }
        // 倒序传入：落盘顺序仍按管理页（顺序影响"同类取第一条"的展示与生效）
        assertTrue(repo.setPoolStrategies(pool.id, ids.take(3).reversed()) is Outcome.Success)
        assertEquals(ids.take(3), repo.state.value.pools.first { it.id == pool.id }.strategyIds)

        val reloaded = repository(store)
        reloaded.load()
        assertEquals(ids.take(3), reloaded.state.value.pools.first { it.id == pool.id }.strategyIds)
    }

    @Test
    fun `绑定策略忽略未知 id 并可用空列表恢复跟随全局`() = runTest {
        val repo = repository()
        repo.load()
        repo.createPool("跟随", PoolKind.CUSTOM, "600519")
        val pool = repo.state.value.pools.first()
        val first = repo.state.value.strategies.first().id

        assertTrue(repo.setPoolStrategies(pool.id, listOf(first, "strategy-missing")) is Outcome.Success)
        assertEquals(listOf(first), repo.state.value.pools.first { it.id == pool.id }.strategyIds)
        assertTrue(repo.state.value.pools.first { it.id == pool.id }.bound)

        // 空列表 = 清空绑定，回到跟随全局
        assertTrue(repo.setPoolStrategies(pool.id, emptyList()) is Outcome.Success)
        assertFalse(repo.state.value.pools.first { it.id == pool.id }.bound)
        assertFalse(repo.setPoolStrategies("pool-missing", listOf(first)) is Outcome.Success)
    }

    @Test
    fun `单池绑定超过上限时模型拒绝构造`() {
        assertThrows<IllegalArgumentException> {
            StockPool(
                id = "pool-over",
                name = "超限",
                kind = PoolKind.CUSTOM,
                strategyIds = List(StockPool.BIND_LIMIT + 1) { "strategy-$it" },
            )
        }
    }
}
