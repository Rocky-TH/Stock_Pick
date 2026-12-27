package com.stockpick.domain.update.policy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VersionLabelTest {

    @Test
    fun `发布版第三段归零只显示前两段`() {
        assertEquals("V1.0", VersionLabel.of("1.0.0"))
        assertEquals("V1.1", VersionLabel.of("1.1.0"))
        assertEquals("V2.0", VersionLabel.of("2.0.0"))
    }

    @Test
    fun `beta 版第三段即 Beta 序号`() {
        assertEquals("V1.0 Beta1", VersionLabel.of("1.0.1-Beta"))
        assertEquals("V1.0 Beta3", VersionLabel.of("1.0.3-Beta"))
        assertEquals("V1.1 Beta2", VersionLabel.of("1.1.2-Beta"))
        assertEquals("V2.0 Beta11", VersionLabel.of("2.0.11-Beta"))
    }

    @Test
    fun `带其他后缀也按第三段判定`() {
        assertEquals("V1.0 Beta2", VersionLabel.of("1.0.2-beta"))
        assertEquals("V1.0 Beta2", VersionLabel.of("1.0.2-Beta2"))
        assertEquals("V1.0 Beta2", VersionLabel.of("1.0.2+build9"))
    }

    @Test
    fun `前后空白被忽略`() {
        assertEquals("V1.0", VersionLabel.of("  1.0.0  "))
    }

    @Test
    fun `非三段号原样返回`() {
        assertEquals("1.0", VersionLabel.of("1.0"))
        assertEquals("1.0.0.0", VersionLabel.of("1.0.0.0"))
        assertEquals("v1.0.x", VersionLabel.of("v1.0.x"))
        assertEquals("", VersionLabel.of("   "))
    }
}
