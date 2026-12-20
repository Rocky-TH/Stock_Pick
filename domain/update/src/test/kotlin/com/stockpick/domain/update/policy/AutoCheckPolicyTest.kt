package com.stockpick.domain.update.policy

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoCheckPolicyTest {

    private val hour = 3_600_000L
    private val now = 1_766_000_000_000L

    @Test
    fun `never checked before should check`() {
        assertTrue(AutoCheckPolicy.shouldCheck(now, 0L, enabled = true, hasUrl = true))
    }

    @Test
    fun `disabled by user should not check`() {
        assertFalse(AutoCheckPolicy.shouldCheck(now, 0L, enabled = false, hasUrl = true))
    }

    @Test
    fun `blank manifest url should not check`() {
        assertFalse(AutoCheckPolicy.shouldCheck(now, 0L, enabled = true, hasUrl = false))
    }

    @Test
    fun `checked within 24 hours should not check again`() {
        assertFalse(AutoCheckPolicy.shouldCheck(now, now - 23 * hour, enabled = true, hasUrl = true))
        assertFalse(AutoCheckPolicy.shouldCheck(now, now - hour, enabled = true, hasUrl = true))
    }

    @Test
    fun `checked more than 24 hours ago should check`() {
        assertTrue(AutoCheckPolicy.shouldCheck(now, now - 24 * hour, enabled = true, hasUrl = true))
        assertTrue(AutoCheckPolicy.shouldCheck(now, now - 30 * hour, enabled = true, hasUrl = true))
    }

    @Test
    fun `clock went backwards should check rather than stay silent`() {
        assertTrue(AutoCheckPolicy.shouldCheck(now, now + 5 * hour, enabled = true, hasUrl = true))
    }

    @Test
    fun `non positive interval disables auto check`() {
        assertFalse(AutoCheckPolicy.shouldCheck(now, 0L, enabled = true, hasUrl = true, intervalHours = 0))
    }
}
