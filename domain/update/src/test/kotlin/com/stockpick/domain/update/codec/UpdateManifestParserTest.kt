package com.stockpick.domain.update.codec

import com.stockpick.core.common.Outcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UpdateManifestParserTest {

    private fun parsed(text: String) = UpdateManifestParser.parse(text)

    @Test
    fun `完整清单_字段全部落地`() {
        val text = """
            {
              "versionCode": 3,
              "versionName": "1.1.0",
              "apkUrl": "https://example.com/StockPick-1.1.0.apk",
              "sizeBytes": 8211411,
              "sha256": "8FFAE6E3AF46576FF372491F21BC9BB757978A1287FF5C5C2F2079935C25E17B",
              "notes": "股票池改版\n修复多选添加",
              "minSdk": 26
            }
        """.trimIndent()
        val manifest = (parsed(text) as Outcome.Success).data
        assertEquals(3, manifest.versionCode)
        assertEquals("1.1.0", manifest.versionName)
        assertEquals("https://example.com/StockPick-1.1.0.apk", manifest.apkUrl)
        assertEquals(8_211_411L, manifest.sizeBytes)
        assertEquals("8ffae6e3af46576ff372491f21bc9bb757978a1287ff5c5c2f2079935c25e17b", manifest.normalizedSha256)
        assertTrue(manifest.notes.contains("股票池改版"))
        assertEquals(26, manifest.minSdk)
    }

    @Test
    fun `缺 versionCode_报清单错误`() {
        val outcome = parsed("""{"versionName":"1.1.0","apkUrl":"https://a.com/x.apk"}""")
        assertTrue(outcome is Outcome.Failure)
    }

    @Test
    fun `apkUrl 支持 url 别名`() {
        val manifest = (parsed("""{"versionCode":4,"url":"http://10.0.2.2:8000/x.apk"}""") as Outcome.Success).data
        assertEquals("http://10.0.2.2:8000/x.apk", manifest.apkUrl)
        assertEquals("v4", manifest.versionName)
    }

    @Test
    fun `非 http 地址_拒绝`() {
        val outcome = parsed("""{"versionCode":4,"apkUrl":"file:///sdcard/x.apk"}""")
        assertTrue(outcome is Outcome.Failure)
    }

    @Test
    fun `sha256 长度不对_拒绝`() {
        val outcome = parsed("""{"versionCode":4,"apkUrl":"https://a.com/x.apk","sha256":"abcd"}""")
        assertTrue(outcome is Outcome.Failure)
    }

    @Test
    fun `嵌套对象被跳过_不影响顶层字段`() {
        val text = """{"extra":{"a":1,"b":[1,2,3]},"versionCode":7,"apkUrl":"https://a.com/x.apk"}"""
        val manifest = (parsed(text) as Outcome.Success).data
        assertEquals(7, manifest.versionCode)
        assertNull(manifest.sizeBytes)
        assertNull(manifest.sha256)
    }

    @Test
    fun `版本号为零或负数_拒绝`() {
        assertTrue(parsed("""{"versionCode":0,"apkUrl":"https://a.com/x.apk"}""") is Outcome.Failure)
        assertTrue(parsed("""{"versionCode":-3,"apkUrl":"https://a.com/x.apk"}""") is Outcome.Failure)
    }

    @Test
    fun `字符串里的转义引号不破坏解析`() {
        val text = """{"versionCode":5,"apkUrl":"https://a.com/x.apk","notes":"他说\"先别升级\""}"""
        val manifest = (parsed(text) as Outcome.Success).data
        assertEquals("他说\"先别升级\"", manifest.notes)
    }
}
