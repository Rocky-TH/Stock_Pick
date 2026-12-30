package com.stockpick.domain.manage.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 个股专属策略的解析口径（M35）。
 *
 * 这三条是「不同股票用不同策略」的全部行为契约：
 * 命中专属的股票换成专属那套、同类全局对它让位、没命中的股票一点不受影响。
 */
class StrategyScopeTest {
    private val globalPick = StrategyItem(
        id = "stg-pick-breakout",
        category = StrategyCategory.PICK,
        name = "放量突破",
        params = mapOf("量能倍数" to "3.0"),
    )
    private val globalSell = StrategyItem(
        id = "stg-sell-quick",
        category = StrategyCategory.SELL,
        name = "短线快打",
        params = mapOf("持仓天数" to "30"),
    )
    private val scopedPick = StrategyItem(
        id = "stg-pick-mode-002281",
        category = StrategyCategory.PICK,
        name = "光迅科技·大盘强势",
        params = mapOf("大盘距MA20下限" to "2.33"),
        symbols = listOf("002281.SZ"),
    )
    private val scopedSell = StrategyItem(
        id = "stg-sell-mode-002281",
        category = StrategyCategory.SELL,
        name = "光迅科技·4日快打",
        params = mapOf("持仓天数" to "4"),
        symbols = listOf("002281.SZ"),
    )
    private val all = listOf(globalPick, globalSell, scopedPick, scopedSell)

    @Test
    fun `命中专属的股票换用专属策略`() {
        val picked = StrategyScope.forSymbol(all, "002281.SZ")
        assertEquals(2, picked.size)
        assertEquals(setOf(scopedPick.id, scopedSell.id), picked.map { it.id }.toSet())
        assertFalse(picked.any { it.id == globalPick.id })
    }

    @Test
    fun `没命中的股票完全不受影响`() {
        val other = StrategyScope.forSymbol(all, "600000.SH")
        assertEquals(all.map { it.id }, other.map { it.id })
        assertTrue(StrategyScope.scopedSymbols(all).contains("002281.SZ"))
        assertFalse(StrategyScope.hasScoped(all, "600000.SH"))
    }

    @Test
    fun `只有一类有专属时另一类仍用全局`() {
        val onlyPick = listOf(globalPick, globalSell, scopedPick)
        val picked = StrategyScope.forSymbol(onlyPick, "002281.SZ")
        assertEquals(2, picked.size)
        assertTrue(picked.any { it.id == scopedPick.id })
        // 卖出没有专属条目，必须继续沿用全局那条，不能因为「本股有专属」就整体消失
        assertTrue(picked.any { it.id == globalSell.id })
    }

    @Test
    fun `适用范围文案只在有范围时出现`() {
        assertEquals("适用 002281.SZ", StrategyScope.scopeText(scopedPick))
        assertEquals("", StrategyScope.scopeText(globalPick))
    }

    @Test
    fun `出厂只默认启用样本外仍为正的光迅专属策略`() {
        val strategies = ManageDefaults.strategies()
        val scoped = strategies.filter { it.symbols.isNotEmpty() }
        // 四只票各有选股 + 卖出两条，共 8 条
        assertEquals(8, scoped.size)
        assertEquals(
            setOf(ManageDefaults.STRATEGY_PICK_MODE_GX, ManageDefaults.STRATEGY_SELL_MODE_GX),
            scoped.filter { it.enabled }.map { it.id }.toSet(),
        )
        // 每只票的选股与卖出必须成对，免得用户启用选股后没有配套的 4 日卖出
        val codes = scoped.map { it.symbols.single() }.distinct()
        assertEquals(4, codes.size)
        codes.forEach { code ->
            assertEquals(
                setOf(StrategyCategory.PICK, StrategyCategory.SELL),
                scoped.filter { code in it.symbols }.map { it.category }.toSet(),
            )
        }
    }
}
