package com.stockpick.app.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.stockpick.data.market.profile.ProfileCache
import com.stockpick.data.market.store.ProfileStore
import com.stockpick.data.market.store.StoredProfile
import com.stockpick.data.market.store.UniverseRow
import com.stockpick.data.market.store.UniverseStore
import com.stockpick.data.market.universe.UniverseCache
import com.stockpick.domain.market.model.ProfileStats
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import java.io.File

/**
 * 股票数据的本地库：`databases/stockpick.db`（SQLite，单文件、可长期驻留）。
 *
 * 两张表：
 * - `profiles`：代码 → 名称、价格、总/流通市值、二级行业 + 该行写入时间；
 * - `universe`：全 A 清单（代码 + 名称 + 写入时间），深市按 `.SZ` 现筛。
 *
 * 为什么不用 JSON 文件：档案 5000+ 条、每次筛选都要按代码查一批，
 * 文件方案只能整包反序列化再全表扫描；SQLite 是「按代码点查 + 单条更新」，
 * 而且崩溃/断电不会像整包重写那样把历史数据一起带走。
 *
 * 首次使用会把 M7 遗留的 `profiles.json` / `universe.json` 导入一次并改名归档；
 * 清单表为空时还会灌入随包出厂的代码种子，保证「第一次打开就有东西可搜」。
 */
@Suppress("TooManyFunctions") // 两张表的读写都收在一个仓储里，拆开反而让调用方多绕一层
class StockDatabase(
    private val context: Context,
    private val legacyProfiles: File,
    private val legacyUniverse: File,
    private val seed: List<UniverseEntry>,
) : SQLiteOpenHelper(context, DATABASE_NAME, null, VERSION), ProfileStore, UniverseStore {

    @Volatile
    private var initializing = false

    @Volatile
    private var initialized = false

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_PROFILES)
        db.execSQL(CREATE_UNIVERSE)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 档案与清单都是可重抓的派生数据，升级直接重建，不做逐版本迁移
        db.execSQL("DROP TABLE IF EXISTS profiles")
        db.execSQL("DROP TABLE IF EXISTS universe")
        onCreate(db)
    }

    // ---- 档案 ----

    override fun read(codes: Collection<String>): Map<String, StoredProfile> {
        ensureInitialized()
        if (codes.isEmpty()) return emptyMap()
        val found = HashMap<String, StoredProfile>(codes.size)
        codes.toList().chunked(QUERY_CHUNK).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery("$SELECT_PROFILE WHERE symbol IN ($placeholders)", chunk.toTypedArray())
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        val stored = cursor.toStoredProfile()
                        found[stored.profile.symbol] = stored
                    }
                }
        }
        return found
    }

    override fun write(profiles: Collection<StockProfile>, at: Long) {
        ensureInitialized()
        insertProfiles(profiles.map { StoredProfile(it, at) })
    }

    override fun stats(): ProfileStats {
        ensureInitialized()
        var covered = 0
        var latest = 0L
        readableDatabase.rawQuery("SELECT COUNT(*), IFNULL(MAX(updated_at), 0) FROM $TABLE_PROFILES", null)
            .use { cursor ->
                if (cursor.moveToFirst()) {
                    covered = cursor.getInt(0)
                    latest = cursor.getLong(1)
                }
            }
        return ProfileStats(covered = covered, fetchedAt = latest, bytes = dbFile().length())
    }

    override fun clear() {
        ensureInitialized()
        writableDatabase.delete(TABLE_PROFILES, null, null)
    }

    // ---- 全 A 清单 ----

    override fun readAll(): List<UniverseRow> {
        ensureInitialized()
        val rows = ArrayList<UniverseRow>(MAX_LIST_ROWS)
        readableDatabase.rawQuery("SELECT symbol, name, updated_at FROM $TABLE_UNIVERSE", null).use { cursor ->
            while (cursor.moveToNext()) {
                rows += UniverseRow(cursor.getString(0), cursor.getString(1), cursor.getLong(2))
            }
        }
        return rows
    }

    override fun replaceAll(entries: Collection<UniverseEntry>, at: Long) {
        ensureInitialized()
        replaceUniverse(entries, at)
    }

    override fun covered(): Int {
        ensureInitialized()
        return readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_UNIVERSE", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    override fun latestAt(): Long {
        ensureInitialized()
        return readableDatabase.rawQuery(
            "SELECT IFNULL(MAX(updated_at), 0) FROM $TABLE_UNIVERSE",
            null,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
    }

    // ---- 初始化：旧文件迁移 + 出厂种子 ----

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized || initializing) return
            initializing = true
            try {
                readableDatabase
                if (count(TABLE_PROFILES) == 0) importLegacyProfiles()
                if (count(TABLE_UNIVERSE) == 0) importLegacyUniverse()
            } finally {
                initializing = false
                initialized = true
            }
        }
    }

    private fun importLegacyProfiles() {
        if (!legacyProfiles.isFile) return
        val entries = ProfileCache(legacyProfiles).load()?.entries ?: return
        insertProfiles(
            entries.map { (symbol, entry) ->
                StoredProfile(
                    StockProfile(
                        symbol = symbol,
                        name = entry.name,
                        price = entry.price,
                        marketCap = entry.marketCap,
                        floatMarketCap = entry.floatMarketCap,
                        industry = entry.industry,
                    ),
                    entry.fetchedAt,
                )
            },
        )
        archive(legacyProfiles)
    }

    private fun importLegacyUniverse() {
        if (legacyUniverse.isFile) {
            UniverseCache(legacyUniverse).load(UniverseScope.ALL_A)?.let { cached ->
                if (cached.entries.isNotEmpty()) {
                    replaceUniverse(cached.entries, cached.fetchedAt)
                    archive(legacyUniverse)
                    return
                }
            }
        }
        if (seed.isNotEmpty()) replaceUniverse(seed, System.currentTimeMillis())
    }

    private fun insertProfiles(rows: List<StoredProfile>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            rows.forEach { row ->
                val values = ContentValues().apply {
                    put("symbol", row.profile.symbol)
                    put("name", row.profile.name)
                    put("price", row.profile.price)
                    put("market_cap", row.profile.marketCap)
                    put("float_market_cap", row.profile.floatMarketCap)
                    put("industry", row.profile.industry)
                    put("updated_at", row.updatedAt)
                }
                db.insertWithOnConflict(TABLE_PROFILES, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun replaceUniverse(entries: Collection<UniverseEntry>, at: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_UNIVERSE, null, null)
            entries.forEach { entry ->
                val values = ContentValues().apply {
                    put("symbol", entry.symbol)
                    put("name", entry.name)
                    put("updated_at", at)
                }
                db.insertWithOnConflict(TABLE_UNIVERSE, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun count(table: String): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null)
        .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    private fun dbFile(): File = context.getDatabasePath(DATABASE_NAME)

    /** 迁移完把旧文件改名，避免用户清库后又把老数据「复活」回来。 */
    private fun archive(file: File) {
        runCatching {
            val target = File(file.parentFile, "${file.name}.migrated")
            if (target.exists()) target.delete()
            file.renameTo(target)
        }
    }

    private fun android.database.Cursor.toStoredProfile(): StoredProfile = StoredProfile(
        profile = StockProfile(
            symbol = getString(COL_SYMBOL),
            name = getString(COL_NAME),
            price = getDouble(COL_PRICE),
            marketCap = getDouble(COL_MARKET_CAP),
            floatMarketCap = getDouble(COL_FLOAT_CAP),
            industry = getString(COL_INDUSTRY),
        ),
        updatedAt = getLong(COL_UPDATED_AT),
    )

    companion object {
        const val DATABASE_NAME = "stockpick.db"
        private const val VERSION = 1

        private const val TABLE_PROFILES = "profiles"
        private const val TABLE_UNIVERSE = "universe"

        private const val CREATE_PROFILES = "CREATE TABLE IF NOT EXISTS profiles (" +
            "symbol TEXT PRIMARY KEY, name TEXT NOT NULL DEFAULT '', " +
            "price REAL NOT NULL, market_cap REAL NOT NULL, float_market_cap REAL NOT NULL, " +
            "industry TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL)"

        private const val CREATE_UNIVERSE = "CREATE TABLE IF NOT EXISTS universe (" +
            "symbol TEXT PRIMARY KEY, name TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL)"

        private const val SELECT_PROFILE =
            "SELECT symbol, name, price, market_cap, float_market_cap, industry, updated_at FROM profiles"

        /** SQLite 一条语句最多 999 个绑定参数，按 500 分批查更稳。 */
        private const val QUERY_CHUNK = 500
        private const val MAX_LIST_ROWS = 6_000

        /** `SELECT ... FROM profiles` 的列序，与 [toStoredProfile] 一一对应。 */
        private const val COL_SYMBOL = 0
        private const val COL_NAME = 1
        private const val COL_PRICE = 2
        private const val COL_MARKET_CAP = 3
        private const val COL_FLOAT_CAP = 4
        private const val COL_INDUSTRY = 5
        private const val COL_UPDATED_AT = 6
    }
}
