package com.stockpick.domain.manage.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
/** 回归：merge 不能把用户对内置项（停用、改参）的修改覆盖回默认。 */
@Suppress("TooManyFunctions") // 每个 case 就是一条「不许覆盖」的契约，拆开反而看不出成套
class ManageDefaultsMergeTest {

    private fun emptySnapshot() = ManageSnapshot(
        source = SourceSettings(),
        pools = emptyList(),
        strategies = emptyList(),
    )

    @Test
    fun `merge 补齐十九个内置策略且不预置股票池`() {
        val merged = ManageDefaults.merge(emptySnapshot())
        // M27：五类示例 10 条 + 尾盘战法 1 条；M35：四只票各一条选股 + 一条卖出，共 8 条个股专属
        assertEquals(19, merged.strategies.size)
        assertTrue(merged.pools.isEmpty())
        // 条件筛选出厂默认关闭：不能一装好就悄悄把票筛没
        assertTrue(merged.strategies.none { it.category == StrategyCategory.FILTER && it.enabled })
    }

    @Test
    fun `旧的四条默认策略没改过参数就让位给短线四件套`() {
        val legacy = ManageDefaults.strategies()
            .filter { it.id in setOf(ManageDefaults.STRATEGY_PICK_MA, ManageDefaults.STRATEGY_BUY_PULLBACK) }
            .map { it.copy(enabled = true) }
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = legacy))
        assertTrue(merged.strategies.none { it.id == ManageDefaults.STRATEGY_PICK_MA && it.enabled })
        assertTrue(merged.strategies.first { it.id == ManageDefaults.STRATEGY_PICK_BREAKOUT }.enabled)
    }

    @Test
    fun `用户改过参数的旧策略保持原样并不被新预设顶掉`() {
        val edited = ManageDefaults.strategies()
            .first { it.id == ManageDefaults.STRATEGY_PICK_MA }
            .copy(enabled = true, params = mapOf("周期" to "30", "突破幅度" to "2%"))
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = listOf(edited)))
        val pick = merged.strategies.first { it.id == ManageDefaults.STRATEGY_PICK_MA }
        assertTrue(pick.enabled)
        assertEquals("30", pick.params["周期"])
        // 同类只有一条启用：用户改过的那条说了算
        val enabledPicks = merged.strategies.filter { it.category == StrategyCategory.PICK && it.enabled }
        assertEquals(listOf(ManageDefaults.STRATEGY_PICK_MA), enabledPicks.map { it.id })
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
    fun `merge 保留自建池并清掉旧版内置池`() {
        val custom = StockPool(
            id = "pool-x",
            name = "自选",
            kind = PoolKind.CUSTOM,
            symbols = listOf("600519.SH"),
        )
        val legacyBuiltIn = listOf(
            StockPool(id = "pool-all-a", name = "A股", kind = PoolKind.ALL_A, builtIn = true),
            StockPool(id = "pool-szse", name = "深证交易所上市股票", kind = PoolKind.SZ_ONLY, builtIn = true),
        )
        val merged = ManageDefaults.merge(emptySnapshot().copy(pools = legacyBuiltIn + custom))
        assertEquals(1, merged.pools.size)
        assertEquals("pool-x", merged.pools.single().id)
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

    @Test
    fun `M12 出厂参数升级到 M13 并补上连涨与低开`() {
        val m12Pick = linkedMapOf(
            "突破天数" to "60",
            "突破幅度" to "0.5%",
            "量能倍数" to "3.0",
            "量能上限" to "6.0",
            "涨幅下限" to "3",
            "涨幅上限" to "7",
            "收盘分位" to "0.5",
            "距MA20下限" to "6",
            "距MA20上限" to "15",
        )
        val m12Buy = linkedMapOf("方式" to "次日开盘", "最大高开" to "0%")
        val legacy = listOf(
            ManageDefaults.strategies().first { it.id == ManageDefaults.STRATEGY_PICK_BREAKOUT }
                .copy(params = m12Pick),
            ManageDefaults.strategies().first { it.id == ManageDefaults.STRATEGY_BUY_BREAKOUT }
                .copy(params = m12Buy),
        )
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = legacy))
        val pick = merged.strategies.first { it.id == ManageDefaults.STRATEGY_PICK_BREAKOUT }
        val buy = merged.strategies.first { it.id == ManageDefaults.STRATEGY_BUY_BREAKOUT }
        assertEquals("4", pick.params["连涨上限"])
        assertEquals("-1%", buy.params["低开幅度"])
    }

    @Test
    fun `用户改过的连涨上限不会被迁移覆盖`() {
        val edited = ManageDefaults.strategies()
            .first { it.id == ManageDefaults.STRATEGY_PICK_BREAKOUT }
            .copy(params = ManageDefaults.BREAKOUT_PICK_PARAMS + ("连涨上限" to "6"))
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = listOf(edited)))
        val pick = merged.strategies.first { it.id == ManageDefaults.STRATEGY_PICK_BREAKOUT }
        assertEquals("6", pick.params["连涨上限"])
    }

    @Test
    fun `1-4日短线模板默认停用`() {
        val merged = ManageDefaults.merge(emptySnapshot())
        val scalp = merged.strategies.first { it.id == ManageDefaults.STRATEGY_SELL_SCALP }
        assertEquals(false, scalp.enabled)
        assertEquals("4", scalp.params["持仓天数"])
        assertTrue(merged.strategies.any { it.category == StrategyCategory.SELL && it.enabled })
    }

    /** M27：老档（只有五类）加载后必须补出尾盘战法条目，否则策略管理里看不到这张卡、池也绑不上。 */
    @Test
    fun `merge 给只有五类的老档补出尾盘战法条目`() {
        val legacy = ManageDefaults.strategies().filter { it.category.inCombined }
        val merged = ManageDefaults.merge(emptySnapshot().copy(strategies = legacy))
        val tail = merged.strategies.first { it.category == StrategyCategory.TAIL }
        assertEquals(ManageDefaults.STRATEGY_TAIL, tail.id)
        assertTrue(tail.enabled)
        assertTrue(tail.builtIn)
        // 参数存在 tail-config.json，条目本身不该带参数，否则表单会凭空多出一组输入框
        assertTrue(tail.params.isEmpty())
    }

    /** M27：尾盘不参与盘中五类，参数表也不给它出输入框。 */
    @Test
    fun `尾盘战法不进五类参数表`() {
        assertTrue(StrategyParamSchema.fields(StrategyCategory.TAIL).isEmpty())
        assertTrue(StrategyParamSchema.defaults(StrategyCategory.TAIL).isEmpty())
        assertEquals(false, StrategyCategory.TAIL.inCombined)
        assertTrue(StrategyCategory.entries.filter { it.inCombined }.size == 5)
    }
}
