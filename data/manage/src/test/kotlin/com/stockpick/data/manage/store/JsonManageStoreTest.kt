package com.stockpick.data.manage.store

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.CustomSourceSpec
import com.stockpick.domain.manage.model.Holding
import com.stockpick.domain.manage.model.ManageDefaults
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.SourceSettings
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@Suppress("TooManyFunctions") // 往返、兼容、坏档、迁移各占一条用例，拆类反而看不出一个文件的全貌
class JsonManageStoreTest {
    @TempDir
    lateinit var dir: File

    private fun store(file: File = File(dir, JsonManageStore.FILE_NAME)) = JsonManageStore.create(file)

    private fun sample() = ManageSnapshot(
        source = SourceSettings(
            mode = SourceMode.MANUAL,
            pinnedSourceId = "tencent",
            disabledSourceIds = setOf("xueqiu"),
            customSources = listOf(
                CustomSourceSpec(
                    id = "custom-proxy1",
                    displayName = "自建代理",
                    urlTemplate = "https://example.com/q={code}",
                    priorScore = 48.0,
                ),
            ),
        ),
        pools = ManageDefaults.pools() + StockPool(
            id = "pool-abc12345",
            name = "核心持仓",
            kind = PoolKind.CUSTOM,
            symbols = listOf("600519.SH", "000001.SZ"),
        ),
        strategies = ManageDefaults.strategies() + StrategyItem(
            id = "stg-abc12345",
            category = StrategyCategory.BUY,
            name = "分批建仓",
            params = mapOf("档位" to "3"),
        ),
        holdings = listOf(Holding(symbol = "600519.SH", costPrice = 1580.0, openedAt = 1_700_000_000_000L)),
    )

    @Test
    fun `文件不存在时返回 null`() = runTest {
        assertNull(store().load())
    }

    @Test
    fun `完整快照可往返`() = runTest {
        val store = store()
        val snapshot = sample()
        assertTrue(store.save(snapshot) is Outcome.Success)
        assertEquals(snapshot, store.load())
    }

    @Test
    fun `自定义源与参数未被序列化细节丢失`() = runTest {
        val store = store()
        store.save(sample())
        val loaded = store.load()!!
        assertEquals("https://example.com/q={code}", loaded.source.customSources[0].urlTemplate)
        assertEquals(48.0, loaded.source.customSources[0].priorScore)
        assertEquals("3", loaded.strategies.first { it.name == "分批建仓" }.params["档位"])
    }

    @Test
    fun `个股专属策略的适用范围能往返`() = runTest {
        val store = store()
        val scoped = StrategyItem(
            id = "stg-scope01",
            category = StrategyCategory.PICK,
            name = "两只票专属",
            symbols = listOf("002281.SZ", "600498.SH"),
        )
        val snapshot = sample().let { it.copy(strategies = it.strategies + scoped) }
        store.save(snapshot)
        val loaded = store.load()!!
        assertEquals(listOf("002281.SZ", "600498.SH"), loaded.strategies.first { it.id == "stg-scope01" }.symbols)
        // 出厂自带的个股模式策略同样要带得上适用范围，否则重启后它们会变成「对所有股票生效」
        assertEquals(
            listOf("002281.SZ"),
            loaded.strategies.first { it.id == ManageDefaults.STRATEGY_PICK_MODE_GX }.symbols,
        )
        // 全局策略没有范围，不能凭空多出一个空列表之外的东西
        val global = loaded.strategies.first { it.id == ManageDefaults.STRATEGY_PICK_BREAKOUT }
        assertEquals(emptyList<String>(), global.symbols)
    }

    @Test
    fun `坏文件与版本不符都回退为 null 而不是抛出`() = runTest {
        val file = File(dir, JsonManageStore.FILE_NAME)
        file.writeText("{ not json")
        assertNull(store(file).load())
        file.writeText("""{"version":99,"pools":[]}""")
        assertNull(store(file).load())
    }

    @Test
    fun `旧版 v1 文件可读入且持仓为空`() = runTest {
        val file = File(dir, JsonManageStore.FILE_NAME)
        file.writeText("""{"version":1,"source":{"mode":"AUTO"},"pools":[],"strategies":[]}""")
        val loaded = store(file).load()
        assertTrue(loaded != null)
        assertTrue(loaded!!.holdings.isEmpty())
    }

    @Test
    fun `落盘后不留 tmp 文件`() = runTest {
        val file = File(dir, JsonManageStore.FILE_NAME)
        store(file).save(sample())
        assertTrue(file.isFile)
        assertFalse(File(dir, "${file.name}.tmp").exists())
    }

    @Test
    fun `老文件没有保留本地数据键时按保留处理`() = runTest {
        val file = File(dir, JsonManageStore.FILE_NAME)
        file.writeText(
            """{"version":2,"pools":[{"id":"pool-old","name":"旧池","kind":"CUSTOM",""" +
                """"symbols":["600519.SH"],"builtIn":false,"createdAt":1700000000000}]}""",
        )
        val loaded = store(file).load()!!
        assertTrue(loaded.pools.first().keepLocalData)
    }

    @Test
    fun `关掉的池落盘后仍是关掉`() = runTest {
        val file = File(dir, JsonManageStore.FILE_NAME)
        val snapshot = sample()
        val target = snapshot.pools.first()
        store(file).save(snapshot.copy(pools = snapshot.pools.map { it.copy(keepLocalData = false) }))
        assertFalse(store(file).load()!!.pools.first { it.id == target.id }.keepLocalData)
    }

    @Test
    fun `池绑定的策略 id 可往返`() = runTest {
        val file = File(dir, JsonManageStore.FILE_NAME)
        val snapshot = sample()
        val target = snapshot.pools.first()
        val bound = snapshot.pools.map { it.copy(strategyIds = listOf("stg-pick-1", "stg-sell-2")) }
        store(file).save(snapshot.copy(pools = bound))
        assertEquals(
            listOf("stg-pick-1", "stg-sell-2"),
            store(file).load()!!.pools.first { it.id == target.id }.strategyIds,
        )
    }

    @Test
    fun `老文件没有 strategies 键时按跟随全局读入`() = runTest {
        val file = File(dir, JsonManageStore.FILE_NAME)
        file.writeText(
            """{"version":2,"pools":[{"id":"pool-old","name":"旧池","kind":"CUSTOM",""" +
                """"symbols":["600519.SH"],"builtIn":false,"createdAt":1700000000000}]}""",
        )
        val loaded = store(file).load()!!.pools.first()
        assertTrue(loaded.strategyIds.isEmpty())
        assertFalse(loaded.bound)
    }
}
