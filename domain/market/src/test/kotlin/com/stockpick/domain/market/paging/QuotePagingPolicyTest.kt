package com.stockpick.domain.market.paging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 分批取数的边界：空清单、刚好一整批、超额、取完、超过总数。 */
class QuotePagingPolicyTest {
    @Test
    fun `chunks splits by page size and keeps order`() {
        val codes = (1..120).map { "code$it" }
        val parts = QuotePagingPolicy.chunks(codes)
        assertEquals(3, parts.size)
        assertEquals(50, parts[0].size)
        assertEquals(50, parts[1].size)
        assertEquals(20, parts[2].size)
        assertEquals(codes, parts.flatten())
    }

    @Test
    fun `chunks of empty list is empty`() {
        assertTrue(QuotePagingPolicy.chunks(emptyList()).isEmpty())
    }

    @Test
    fun `chunks with custom size`() {
        assertEquals(listOf(listOf("a", "b"), listOf("c")), QuotePagingPolicy.chunks(listOf("a", "b", "c"), 2))
    }

    @Test
    fun `initial count covers whole small list`() {
        assertEquals(10, QuotePagingPolicy.initialCount(10))
        assertEquals(200, QuotePagingPolicy.initialCount(200))
    }

    @Test
    fun `initial count caps big list to initial pages`() {
        assertEquals(200, QuotePagingPolicy.initialCount(5565))
        assertEquals(0, QuotePagingPolicy.initialCount(0))
    }

    @Test
    fun `next window walks forward and stops at end`() {
        assertEquals(0..49, QuotePagingPolicy.nextWindow(0, 120))
        assertEquals(50..99, QuotePagingPolicy.nextWindow(50, 120))
        assertEquals(100..119, QuotePagingPolicy.nextWindow(100, 120))
        assertNull(QuotePagingPolicy.nextWindow(120, 120))
        assertNull(QuotePagingPolicy.nextWindow(200, 120))
    }

    @Test
    fun `next window ignores negative loaded`() {
        assertEquals(0..9, QuotePagingPolicy.nextWindow(-5, 10))
    }

    @Test
    fun `big threshold separates pool from all A`() {
        assertFalse(QuotePagingPolicy.isBig(QuotePagingPolicy.BIG_THRESHOLD))
        assertTrue(QuotePagingPolicy.isBig(QuotePagingPolicy.BIG_THRESHOLD + 1))
        assertFalse(QuotePagingPolicy.isBig(30))
    }

    @Test
    fun `refresh window caps big list only`() {
        assertEquals(200, QuotePagingPolicy.refreshWindow(500, 5565))
        assertEquals(80, QuotePagingPolicy.refreshWindow(80, 5565))
        assertEquals(80, QuotePagingPolicy.refreshWindow(80, 100))
    }
}
