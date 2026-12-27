package com.stockpick.domain.manage.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 尾盘定时扫描的池口径：M28 起「所有股票池」= 全部自建池。
 *
 * 这几条契约直接对应一次真实的用户困惑：2 个池，报告里却写「参与 1/2 个池」——
 * 因为只绑了盘中五类的池被旧口径静默排除。现在绑定只做标记，范围不再收窄。
 */
class TailScopeTest {

    private fun pool(id: String, binding: List<String> = emptyList()) = StockPool(
        id = id,
        name = "池-$id",
        kind = PoolKind.CUSTOM,
        symbols = listOf("600519.SH"),
        strategyIds = binding,
    )

    @Test
    fun `全部自建池都参与 与是否绑定尾盘无关`() {
        val pools = listOf(
            pool("five-only", binding = listOf(ManageDefaults.STRATEGY_PICK_BREAKOUT)),
            pool("tail", binding = listOf(ManageDefaults.STRATEGY_TAIL)),
            pool("none"),
        )
        assertEquals(listOf("five-only", "tail", "none"), tailScopePools(pools).map { it.id })
    }

    @Test
    fun `只绑定五类的池不再被排除`() {
        val onlyFive = pool(
            "five",
            binding = listOf(ManageDefaults.STRATEGY_PICK_MA, ManageDefaults.STRATEGY_SCORE_FACTOR),
        )
        assertEquals(listOf("five"), tailScopePools(listOf(onlyFive)).map { it.id })
    }

    @Test
    fun `内置只读池不参与`() {
        val pools = listOf(
            StockPool(id = "pool-all-a", name = "A股", kind = PoolKind.ALL_A, builtIn = true),
            pool("mine"),
        )
        assertEquals(listOf("mine"), tailScopePools(pools).map { it.id })
    }

    @Test
    fun `没有自建池时返回空 让调用方给出新建池的引导`() {
        val szOnly = StockPool("pool-szse", "深市", PoolKind.SZ_ONLY, builtIn = true)
        assertEquals(emptyList<StockPool>(), tailScopePools(emptyList()))
        assertEquals(emptyList<StockPool>(), tailScopePools(listOf(szOnly)))
    }
}
