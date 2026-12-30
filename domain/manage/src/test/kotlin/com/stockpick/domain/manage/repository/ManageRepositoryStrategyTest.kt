package com.stockpick.domain.manage.repository

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageDefaults
import com.stockpick.domain.manage.model.StrategyCategory
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ManageRepositoryStrategyTest {
    private fun repository(store: FakeManageStore = FakeManageStore()) = ManageRepository(store)

    @Test
    fun `每类策略各有出厂示例`() = runTest {
        val repo = repository()
        repo.load()
        val categories = repo.state.value.strategies.map { it.category }.distinct().sorted()
        assertEquals(StrategyCategory.entries.sorted(), categories)
        // M10 起短线四件套是出厂启用项，条件筛选仍默认关闭；M27 追加尾盘战法这条独立战法
        val enabled = repo.state.value.strategies.filter { it.enabled }
        // M35 追加光迅科技的个股专属选股 + 卖出两条（四只票里只有它样本外仍为正）
        assertEquals(
            listOf(
                ManageDefaults.STRATEGY_PICK_BREAKOUT,
                ManageDefaults.STRATEGY_SCORE_BREAKOUT,
                ManageDefaults.STRATEGY_BUY_BREAKOUT,
                ManageDefaults.STRATEGY_SELL_QUICK,
                ManageDefaults.STRATEGY_TAIL,
                ManageDefaults.STRATEGY_PICK_MODE_GX,
                ManageDefaults.STRATEGY_SELL_MODE_GX,
            ).sorted(),
            enabled.map { it.id }.sorted(),
        )
        // 每个类别最多一条「全局」启用，避免引擎取第一条的歧义；个股专属按代码另行解析
        val global = enabled.filter { it.symbols.isEmpty() }
        assertEquals(global.size, global.map { it.category }.distinct().size)
        // 专属策略必须带代码，否则会和全局策略抢同一个类别
        assertTrue(enabled.filter { it.symbols.isNotEmpty() }.all { it.symbols.size == 1 })
    }

    @Test
    fun `新增策略归属到选中的分类`() = runTest {
        val repo = repository()
        repo.load()
        val result = repo.createStrategy(
            StrategyCategory.PICK,
            "量价齐升",
            mapOf(" 量比 " to " 2.5 ", "" to "x"),
        )
        assertTrue(result is Outcome.Success)
        val item = repo.state.value.strategies.first { it.name == "量价齐升" }
        assertEquals(StrategyCategory.PICK, item.category)
        assertEquals(mapOf("量比" to "2.5"), item.params)
        assertTrue(!item.builtIn)
    }

    @Test
    fun `同类策略名称重复被拒绝`() = runTest {
        val repo = repository()
        repo.load()
        repo.createStrategy(StrategyCategory.BUY, "分批建仓", emptyMap())
        assertTrue(repo.createStrategy(StrategyCategory.BUY, "分批建仓", emptyMap()) is Outcome.Failure)
        assertTrue(repo.createStrategy(StrategyCategory.SELL, "分批建仓", emptyMap()) is Outcome.Success)
    }

    @Test
    fun `策略可改名改参并停用`() = runTest {
        val repo = repository()
        repo.load()
        repo.createStrategy(StrategyCategory.SELL, "移动止盈", mapOf("回撤" to "5%"))
        val item = repo.state.value.strategies.first { it.name == "移动止盈" }
        assertTrue(repo.updateStrategy(item.id, "移动止盈v2", mapOf("回撤" to "8%")) is Outcome.Success)
        val updated = repo.state.value.strategies.first { it.id == item.id }
        assertEquals("移动止盈v2", updated.name)
        assertEquals("8%", updated.params["回撤"])
        assertTrue(repo.setStrategyEnabled(item.id, false) is Outcome.Success)
        assertTrue(!repo.state.value.strategies.first { it.id == item.id }.enabled)
    }

    @Test
    fun `内置策略不可删除但可停用`() = runTest {
        val repo = repository()
        repo.load()
        assertTrue(repo.deleteStrategy(ManageDefaults.STRATEGY_SELL_STOP) is Outcome.Failure)
        assertTrue(repo.setStrategyEnabled(ManageDefaults.STRATEGY_SELL_STOP, false) is Outcome.Success)
    }

    @Test
    fun `删除自建策略后快照不再包含`() = runTest {
        val repo = repository()
        repo.load()
        repo.createStrategy(StrategyCategory.SCORE, "自定义打分", emptyMap())
        val item = repo.state.value.strategies.first { it.name == "自定义打分" }
        assertTrue(repo.deleteStrategy(item.id) is Outcome.Success)
        assertTrue(repo.state.value.strategies.none { it.id == item.id })
    }

    @Test
    fun `存量配置缺内置项时只补策略不补池`() = runTest {
        val store = FakeManageStore(current = ManageDefaults.snapshot().copy(pools = emptyList()))
        val repo = repository(store)
        repo.load()
        assertEquals(0, repo.state.value.pools.count { it.builtIn })
        assertEquals(19, repo.state.value.strategies.count { it.builtIn })
    }
}
