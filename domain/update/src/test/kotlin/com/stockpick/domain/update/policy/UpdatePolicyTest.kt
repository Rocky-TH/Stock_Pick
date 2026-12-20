package com.stockpick.domain.update.policy

import com.stockpick.domain.update.model.UpdateManifest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UpdatePolicyTest {

    @Suppress("LongParameterList") // 用例构造器：四个字段都带默认值，只写关心的那一个
    private fun manifest(code: Int, size: Long? = null, sha: String? = null, minSdk: Int? = null) =
        UpdateManifest(
            versionCode = code,
            versionName = "v$code",
            apkUrl = "https://a.com/x.apk",
            sizeBytes = size,
            sha256 = sha,
            minSdk = minSdk,
        )

    @Test
    fun `版本号更大_判为有新版本`() {
        assertEquals(UpdateVerdict.NEWER, UpdatePolicy.verdict(2, manifest(3)))
    }

    @Test
    fun `版本号相同_判为已是最新`() {
        assertEquals(UpdateVerdict.SAME, UpdatePolicy.verdict(3, manifest(3)))
    }

    @Test
    fun `版本号更小_判为降级`() {
        assertEquals(UpdateVerdict.OLDER, UpdatePolicy.verdict(5, manifest(4)))
    }

    @Test
    fun `大小文案_按量级换单位`() {
        assertEquals("大小未知", UpdatePolicy.sizeText(null))
        assertEquals("大小未知", UpdatePolicy.sizeText(0))
        assertEquals("512 B", UpdatePolicy.sizeText(512))
        assertEquals("2 KB", UpdatePolicy.sizeText(2048))
        assertEquals("7.8 MB", UpdatePolicy.sizeText(8_211_411))
    }

    @Test
    fun `摘要比对_大小写不敏感且未填视为不校验`() {
        val expected = "8ffae6e3af46576ff372491f21bc9bb757978a1287ff5c5c2f2079935c25e17b"
        assertTrue(UpdatePolicy.shaMatches(null, "anything"))
        assertTrue(UpdatePolicy.shaMatches(expected, expected.uppercase()))
        assertFalse(UpdatePolicy.shaMatches(expected, "deadbeef"))
        assertFalse(UpdatePolicy.shaMatches(expected, null))
    }

    @Test
    fun `系统版本不够_给出可读原因`() {
        assertNull(UpdatePolicy.minSdkBlockedReason(null, 35))
        assertNull(UpdatePolicy.minSdkBlockedReason(26, 35))
        val reason = UpdatePolicy.minSdkBlockedReason(36, 35)
        assertTrue(reason != null && reason.contains("API 36"))
    }
}
