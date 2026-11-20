package com.stockpick.core.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OutcomeTest {

    @Test
    fun `成功结果_携带数据`() {
        val outcome: Outcome<Int> = Outcome.Success(42)
        assertEquals(42, (outcome as Outcome.Success).data)
    }

    @Test
    fun `失败结果_携带错误类型`() {
        val outcome: Outcome<Int> = Outcome.Failure(
            AppError.DataUnavailable("600519.SH", "无当日行情")
        )
        val error = (outcome as Outcome.Failure).error
        assertEquals("600519.SH", (error as AppError.DataUnavailable).symbol)
    }

    @Test
    fun `非法配置_字段名为空时拒绝构造`() {
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            AppError.InvalidConfig("", "字段缺失")
        }
        assertTrue(thrown.message!!.contains("field"))
    }
}
