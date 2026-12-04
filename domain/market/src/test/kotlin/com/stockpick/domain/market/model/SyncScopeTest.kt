package com.stockpick.domain.market.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 分时同步范围：只有「保留本地数据」的池进分时，关掉的池的分时要被清。 */
class SyncScopeTest {

    private fun pool(id: String, keep: Boolean, vararg codes: String) =
        PoolScope(id = id, name = id, symbols = codes.toList(), keepLocalData = keep)

    @Test
    fun `只同步保留本地数据的池`() {
        val plan = SyncScope.plan(
            listOf(
                pool("a", true, "600519.SH", "000001.SZ"),
                pool("b", false, "300750.SZ"),
            ),
            maxIntraday = 80,
        )

        assertEquals(listOf("600519.SH", "000001.SZ"), plan.intradayCodes)
        assertEquals(listOf("300750.SZ"), plan.purgeCodes)
        assertEquals(1, plan.keptPools)
        assertEquals(1, plan.droppedPools)
    }

    @Test
    fun `同时出现在保留池里的代码不清理`() {
        val plan = SyncScope.plan(
            listOf(
                pool("keep", true, "600519.SH"),
                pool("drop", false, "600519.SH", "000001.SZ"),
            ),
            maxIntraday = 80,
        )

        assertEquals(listOf("000001.SZ"), plan.purgeCodes)
    }

    @Test
    fun `按上限截断且保持池内顺序`() {
        val plan = SyncScope.plan(
            listOf(pool("a", true, "1.SH", "2.SH", "3.SH"), pool("b", true, "4.SH")),
            maxIntraday = 2,
        )

        assertEquals(listOf("1.SH", "2.SH"), plan.intradayCodes)
        assertTrue(plan.purgeCodes.isEmpty())
    }

    @Test
    fun `全部关闭时不同步分时 全部清理`() {
        val plan = SyncScope.plan(listOf(pool("a", false, "600519.SH")), maxIntraday = 80)

        assertTrue(plan.intradayCodes.isEmpty())
        assertEquals(listOf("600519.SH"), plan.purgeCodes)
        assertEquals(0, plan.keptPools)
        assertEquals(1, plan.droppedPools)
    }

    @Test
    fun `没有股票池时两条清单都为空`() {
        val plan = SyncScope.plan(emptyList(), maxIntraday = 80)

        assertTrue(plan.intradayCodes.isEmpty())
        assertTrue(plan.purgeCodes.isEmpty())
        assertEquals(0, plan.keptPools)
    }
}