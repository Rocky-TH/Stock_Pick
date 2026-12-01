package com.stockpick.data.market.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** 档案缓存：落盘往返、版本不符丢弃、统计口径。 */
class ProfileCacheTest {
    @TempDir
    lateinit var dir: File

    private val file get() = File(dir, CachedProfileSource.FILE_NAME)
    private fun cache() = ProfileCache(file)

    private fun sample() = ProfileCache.Snapshot(
        fetchedAt = 1_000L,
        entries = mapOf(
            "600519.SH" to ProfileCache.Entry("贵州茅台", 1481.06, 1_851_445_855_977.0, 1_851_445_855_977.0, "白酒Ⅱ", 900L),
            "000001.SZ" to ProfileCache.Entry("平安银行", 11.51, 223_300_000_000.0, 223_300_000_000.0, "银行Ⅱ", 950L),
        ),
    )

    @Test
    fun `写入后换一个实例仍能读到`() {
        cache().save(sample())
        val loaded = cache().load()
        assertEquals(1_000L, loaded?.fetchedAt)
        assertEquals(1481.06, loaded?.entries?.get("600519.SH")?.price)
        assertEquals("银行Ⅱ", loaded?.entries?.get("000001.SZ")?.industry)
        assertEquals(2, loaded?.entries?.size)
    }

    @Test
    fun `入口折算出亿元市值`() {
        val entry = ProfileCache.Entry("贵州茅台", 1481.06, 1_851_445_855_977.0, 0.0, "白酒Ⅱ", 900L)
        assertEquals(18514.46, entry.toProfile("600519.SH").marketCapYi, 0.01)
    }

    @Test
    fun `坏文件与空目录返回空`() {
        assertNull(cache().load())
        file.writeText("{not json")
        assertNull(cache().load())
    }

    @Test
    fun `版本不符时丢弃旧档`() {
        file.writeText("{\"version\":2,\"fetchedAt\":1,\"entries\":{}}")
        assertNull(cache().load())
    }

    @Test
    fun `统计给出覆盖数与字节数`() {
        cache().save(sample())
        val stats = cache().stats()
        assertEquals(2, stats.covered)
        assertEquals(1_000L, stats.fetchedAt)
        assertTrue(stats.bytes > 0)
    }

    @Test
    fun `清空后不再有快照`() {
        cache().save(sample())
        cache().clear()
        assertNull(cache().load())
        assertEquals(0, cache().stats().covered)
    }
}
