package com.stockpick.domain.manage.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
/** 回归：merge 不能把用户对内置项（停用、改参）的修改覆盖回默认。 */
class ManageDefaultsMergeTest {

    private fun emptySnapshot() = ManageSnapshot(
        source = SourceSettings(),
        pools = emptyList(),
        strategies = emptyList(),
    )

    @Test
    fun `merge 补齐五个内置策略与两个内置池`() {
        val merged = ManageDefaults.merge(emptySnapshot())
        assertEquals(5, merged.strategies.size)
        assertEquals(2, merged.pools.size)
        assertTrue(merged.pools.all { it.builtIn })
        // 条件筛选出厂默认关闭：不能一装好就悄悄把票筛没
        assertTrue(merged.strategies.none { it.category == StrategyCategory.FILTER && it.enabled })
    }

    @Test
    fun `merge 保留内置策略的停用状态`() {
        val disabledPick = ManageDefaults.strategies()
            .first { it.id == ManageDefaults.STRATEGY_PICK_MA }
            .copy(enabled = false)
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = listOf(disabledPick)))
        val pick = merged.strategies.first { it.id == ManageDefaults.STRATEGY_PICK_MA }
        assertEquals(false, pick.enabled)
    }

    @Test
    fun `merge 保留内置策略的自定义参数`() {
        val editedSell = ManageDefaults.strategies()
            .first { it.id == ManageDefaults.STRATEGY_SELL_STOP }
            .copy(params = mapOf("止损" to "-5%", "止盈" to "+30%"))
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = listOf(editedSell)))
        val sell = merged.strategies.first { it.id == ManageDefaults.STRATEGY_SELL_STOP }
        assertEquals(mapOf("止损" to "-5%", "止盈" to "+30%"), sell.params)
    }

    @Test
    fun `merge 在用户已有自建池时仍补回内置池`() {
        val custom = StockPool(
            id = "pool-x",
            name = "自选",
            kind = PoolKind.CUSTOM,
            symbols = listOf("600519.SH"),
        )
        val merged = ManageDefaults.merge(emptySnapshot().copy(pools = listOf(custom)))
        assertEquals(3, merged.pools.size)
        assertTrue(merged.pools.any { it.id == ManageDefaults.POOL_ALL_A })
        assertTrue(merged.pools.any { it.id == "pool-x" })
    }

    @Test
    fun `旧版打分策略的数据源权重被迁移为个股四因子权重`() {
        val legacy = ManageDefaults.strategies()
            .first { it.id == ManageDefaults.STRATEGY_SCORE_FACTOR }
            .copy(params = mapOf("成功率" to "40", "延迟" to "37", "新鲜度" to "13", "稳定性" to "10"))
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = listOf(legacy)))
        val score = merged.strategies.first { it.id == ManageDefaults.STRATEGY_SCORE_FACTOR }
        assertEquals(ManageDefaults.SCORE_WEIGHTS, score.params)
    }

    @Test
    fun `已改为四因子权重后保留用户自定义值`() {
        val edited = ManageDefaults.strategies()
            .first { it.id == ManageDefaults.STRATEGY_SCORE_FACTOR }
            .copy(params = mapOf("趋势" to "50", "动量" to "30", "量能" to "10", "位置" to "10"))
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = listOf(edited)))
        val score = merged.strategies.first { it.id == ManageDefaults.STRATEGY_SCORE_FACTOR }
        assertEquals("50", score.params["趋势"])
    }
}
