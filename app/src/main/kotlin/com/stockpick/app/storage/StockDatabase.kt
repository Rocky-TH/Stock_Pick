package com.stockpick.app.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.stockpick.data.market.profile.ProfileCache
import com.stockpick.data.market.store.IntradayStore
import com.stockpick.data.market.store.NorthboundStore
import com.stockpick.data.market.store.ProfileStore
import com.stockpick.data.market.store.StoredProfile
import com.stockpick.data.market.store.SyncStateStore
import com.stockpick.data.market.store.UniverseRow
import com.stockpick.data.market.store.UniverseStore
import com.stockpick.data.market.universe.UniverseCache
import com.stockpick.domain.market.model.IntradayPoint
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.ProfileStats
import com.stockpick.domain.market.model.StockDbStats
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import java.io.File

/**
 * 股票数据的本地库：`databases/stockpick.db`（SQLite，单文件、可长期驻留）。
 *
 * 四张表：
 * - `profiles`：代码 → 名称、价格、开高低收、涨跌幅、成交量/额、换手率、振幅、PE/PB、量比、市值、行业 + 写入时间；
 * - `universe`：全 A 清单（代码 + 名称 + 写入时间），深市按 `.SZ` 现筛；
 * - `intraday`：代码 + 交易日 + 分钟 → 现价/均价/量/额（每股只留最近几天）；
 * - `northbound`：代码 → 北向季度持股（报告期、股数、占比、市值）。
 *
 * 外加 `meta` 存「最近一次同步时间」。
 *
 * 为什么不用 JSON 文件：档案 5000+ 条、每次筛选都要按代码查一批，
 * 文件方案只能整包反序列化再全表扫描；SQLite 是「按代码点查 + 单条更新」，
 * 而且崩溃/断电不会像整包重写那样把历史数据一起带走。
 *
 * 首次使用会把 M7 遗留的 `profiles.json` / `universe.json` 导入一次并改名归档；
 * 清单表为空时还会灌入随包出厂的代码种子，保证「第一次打开就有东西可搜」。
 */
@Suppress("TooManyFunctions") // 四张表的读写都收在一个仓储里，拆开反而让调用方多绕一层
class StockDatabase(
    private val context: Context,
    private val legacyProfiles: File,
    private val legacyUniverse: File,
    private val seed: List<UniverseEntry>,
) : SQLiteOpenHelper(context, DATABASE_NAME, null, VERSION),
    ProfileStore,
    UniverseStore,
    IntradayStore,
    NorthboundStore,
    SyncStateStore {

    @Volatile
    private var initializing = false

    @Volatile
    private var initialized = false

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_PROFILES)
        db.execSQL(CREATE_UNIVERSE)
        db.execSQL(CREATE_INTRADAY)
        db.execSQL(CREATE_NORTHBOUND)
        db.execSQL(CREATE_META)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // v1 → v2：老档案保留，只补列；分时/北向/元信息是新增表
            PROFILE_ADDED_COLUMNS.forEach { clause ->
                runCatching { db.execSQL("ALTER TABLE profiles ADD COLUMN $clause") }
            }
            db.execSQL(CREATE_INTRADAY)
            db.execSQL(CREATE_NORTHBOUND)
            db.execSQL(CREATE_META)
            return
        }
        // 更高版本目前只有派生数据，直接重建，不做逐版本迁移
        listOf(TABLE_PROFILES, TABLE_UNIVERSE, TABLE_INTRADAY, TABLE_NORTHBOUND, TABLE_META)
            .forEach { db.execSQL("DROP TABLE IF EXISTS $it") }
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

    // ---- 分时 ----

    // cursor 列号与上面 SELECT 的字段顺序一一对应，抽成常量反而要来回跳
    @Suppress("MagicNumber")
    override fun readSeries(symbol: String): IntradaySeries? {
        ensureInitialized()
        var tradeDate = ""
        var prevClose = 0.0
        var fetchedAt = 0L
        readableDatabase.rawQuery(
            "SELECT trade_date, prev_close, fetched_at FROM $TABLE_INTRADAY " +
                "WHERE symbol = ? ORDER BY trade_date DESC LIMIT 1",
            arrayOf(symbol),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            tradeDate = cursor.getString(COL_INTRA_DAY)
            prevClose = cursor.getDouble(COL_INTRA_PREV)
            fetchedAt = cursor.getLong(COL_INTRA_FETCHED)
        }
        val points = ArrayList<IntradayPoint>(INTRADAY_POINTS)
        readableDatabase.rawQuery(
            "SELECT minute, price, avg_price, volume_lots, amount FROM $TABLE_INTRADAY " +
                "WHERE symbol = ? AND trade_date = ? ORDER BY minute",
            arrayOf(symbol, tradeDate),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                points += IntradayPoint(
                    minute = cursor.getString(0),
                    price = cursor.getDouble(1),
                    avgPrice = cursor.getDouble(2),
                    volumeLots = cursor.getLong(3),
                    amount = cursor.getDouble(4),
                )
            }
        }
        if (points.isEmpty()) return null
        return IntradaySeries(symbol, tradeDate, prevClose, points, fetchedAt, fromCache = true)
    }

    override fun writeSeries(series: IntradaySeries) {
        ensureInitialized()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(
                TABLE_INTRADAY,
                "symbol = ? AND trade_date = ?",
                arrayOf(series.symbol, series.tradeDate),
            )
            series.points.forEach { point ->
                val values = ContentValues().apply {
                    put("symbol", series.symbol)
                    put("trade_date", series.tradeDate)
                    put("minute", point.minute)
                    put("price", point.price)
                    put("avg_price", point.avgPrice)
                    put("volume_lots", point.volumeLots)
                    put("amount", point.amount)
                    put("prev_close", series.prevClose)
                    put("fetched_at", series.fetchedAt)
                }
                db.insertWithOnConflict(TABLE_INTRADAY, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun intradayCovered(): Int {
        ensureInitialized()
        return readableDatabase.rawQuery("SELECT COUNT(DISTINCT symbol) FROM $TABLE_INTRADAY", null)
            .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
    }

    override fun pruneIntraday(beforeDate: String) {
        ensureInitialized()
        writableDatabase.delete(TABLE_INTRADAY, "trade_date < ?", arrayOf(beforeDate))
    }

    override fun deleteSeries(codes: Collection<String>) {
        ensureInitialized()
        if (codes.isEmpty()) return
        val db = writableDatabase
        codes.toList().chunked(QUERY_CHUNK).forEach { chunk ->
            db.delete(TABLE_INTRADAY, "symbol IN (${chunk.joinToString(",") { "?" }})", chunk.toTypedArray())
        }
    }

    override fun clearIntraday() {
        ensureInitialized()
        writableDatabase.delete(TABLE_INTRADAY, null, null)
    }

    // ---- 北向持股 ----

    // 同上：列号与 SELECT 顺序绑定
    @Suppress("MagicNumber")
    override fun readHoldings(codes: Collection<String>): Map<String, NorthboundHolding> {
        ensureInitialized()
        if (codes.isEmpty()) return emptyMap()
        val found = HashMap<String, NorthboundHolding>(codes.size)
        codes.toList().chunked(QUERY_CHUNK).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery(
                "SELECT symbol, report_date, shares, ratio, market_cap, fetched_at FROM $TABLE_NORTHBOUND " +
                    "WHERE symbol IN ($placeholders)",
                chunk.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val row = NorthboundHolding(
                        symbol = cursor.getString(0),
                        reportDate = cursor.getString(1),
                        shares = cursor.getLong(2),
                        ratio = cursor.getDouble(3),
                        marketCap = cursor.getDouble(4),
                        fetchedAt = cursor.getLong(5),
                    )
                    found[row.symbol] = row
                }
            }
        }
        return found
    }

    override fun writeHoldings(holdings: Collection<NorthboundHolding>) {
        ensureInitialized()
        val db = writableDatabase
        db.beginTransaction()
        try {
            holdings.forEach { item ->
                val values = ContentValues().apply {
                    put("symbol", item.symbol)
                    put("report_date", item.reportDate)
                    put("shares", item.shares)
                    put("ratio", item.ratio)
                    put("market_cap", item.marketCap)
                    put("fetched_at", item.fetchedAt)
                }
                db.insertWithOnConflict(TABLE_NORTHBOUND, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun holdingsCovered(): Int {
        ensureInitialized()
        return readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_NORTHBOUND WHERE report_date <> ''",
            null,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
    }

    override fun clearHoldings() {
        ensureInitialized()
        writableDatabase.delete(TABLE_NORTHBOUND, null, null)
    }

    // ---- 同步状态 ----

    override fun lastSyncAt(): Long {
        ensureInitialized()
        return readableDatabase.rawQuery("SELECT value FROM $TABLE_META WHERE key = ?", arrayOf(KEY_LAST_SYNC))
            .use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
    }

    override fun markSync(at: Long) {
        ensureInitialized()
        putMeta(KEY_LAST_SYNC, at)
    }

    override fun northboundRefreshDay(): Long {
        ensureInitialized()
        return readableDatabase.rawQuery(
            "SELECT value FROM $TABLE_META WHERE key = ?",
            arrayOf(KEY_NORTHBOUND_DAY),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
    }

    override fun markNorthboundRefreshDay(epochDay: Long) {
        ensureInitialized()
        putMeta(KEY_NORTHBOUND_DAY, epochDay)
    }

    /** meta 是一张 key/value 表，两张状态共用同一条写入语句。 */
    private fun putMeta(key: String, value: Long) {
        val values = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        writableDatabase.insertWithOnConflict(TABLE_META, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- 统计 ----

    /** 缓存页用：四张表的规模 + 文件体积 + 最近同步时间。 */
    fun dbStats(): StockDbStats = StockDbStats(
        profiles = count(TABLE_PROFILES),
        universe = count(TABLE_UNIVERSE),
        intradaySymbols = intradayCovered(),
        northbound = holdingsCovered(),
        bytes = dbFile().length(),
        lastSyncAt = lastSyncAt(),
    )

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
                    put("prev_close", row.profile.prevClose)
                    put("open_price", row.profile.open)
                    put("high_price", row.profile.high)
                    put("low_price", row.profile.low)
                    put("change_pct", row.profile.changePct)
                    put("volume_lots", row.profile.volumeLots)
                    put("amount", row.profile.amount)
                    put("turnover_rate", row.profile.turnoverRate)
                    put("amplitude", row.profile.amplitude)
                    put("pe", row.profile.pe)
                    put("pb", row.profile.pb)
                    put("volume_ratio", row.profile.volumeRatio)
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
            prevClose = getDouble(COL_PREV_CLOSE),
            open = getDouble(COL_OPEN),
            high = getDouble(COL_HIGH),
            low = getDouble(COL_LOW),
            changePct = getDouble(COL_CHANGE_PCT),
            volumeLots = getLong(COL_VOLUME_LOTS),
            amount = getDouble(COL_AMOUNT),
            turnoverRate = getDouble(COL_TURNOVER),
            amplitude = getDouble(COL_AMPLITUDE),
            pe = getDouble(COL_PE),
            pb = getDouble(COL_PB),
            volumeRatio = getDouble(COL_VOLUME_RATIO),
        ),
        updatedAt = getLong(COL_UPDATED_AT),
    )

    companion object {
        const val DATABASE_NAME = "stockpick.db"
        private const val VERSION = 2

        private const val TABLE_PROFILES = "profiles"
        private const val TABLE_UNIVERSE = "universe"
        private const val TABLE_INTRADAY = "intraday"
        private const val TABLE_NORTHBOUND = "northbound"
        private const val TABLE_META = "meta"

        private const val KEY_LAST_SYNC = "last_sync_at"

        /** 北向当日刷新的日期（LocalDate.toEpochDay，便于按天比较）。 */
        private const val KEY_NORTHBOUND_DAY = "northbound_day"

        private const val CREATE_PROFILES = "CREATE TABLE IF NOT EXISTS profiles (" +
            "symbol TEXT PRIMARY KEY, name TEXT NOT NULL DEFAULT '', " +
            "price REAL NOT NULL, market_cap REAL NOT NULL, float_market_cap REAL NOT NULL, " +
            "industry TEXT NOT NULL DEFAULT '', " +
            "prev_close REAL NOT NULL DEFAULT 0, open_price REAL NOT NULL DEFAULT 0, " +
            "high_price REAL NOT NULL DEFAULT 0, low_price REAL NOT NULL DEFAULT 0, " +
            "change_pct REAL NOT NULL DEFAULT 0, volume_lots INTEGER NOT NULL DEFAULT 0, " +
            "amount REAL NOT NULL DEFAULT 0, turnover_rate REAL NOT NULL DEFAULT 0, " +
            "amplitude REAL NOT NULL DEFAULT 0, pe REAL NOT NULL DEFAULT 0, " +
            "pb REAL NOT NULL DEFAULT 0, volume_ratio REAL NOT NULL DEFAULT 0, " +
            "updated_at INTEGER NOT NULL)"

        /** v1 → v2 补列，逐条 ALTER，重复执行会失败但被忽略。 */
        private val PROFILE_ADDED_COLUMNS = listOf(
            "prev_close REAL NOT NULL DEFAULT 0",
            "open_price REAL NOT NULL DEFAULT 0",
            "high_price REAL NOT NULL DEFAULT 0",
            "low_price REAL NOT NULL DEFAULT 0",
            "change_pct REAL NOT NULL DEFAULT 0",
            "volume_lots INTEGER NOT NULL DEFAULT 0",
            "amount REAL NOT NULL DEFAULT 0",
            "turnover_rate REAL NOT NULL DEFAULT 0",
            "amplitude REAL NOT NULL DEFAULT 0",
            "pe REAL NOT NULL DEFAULT 0",
            "pb REAL NOT NULL DEFAULT 0",
            "volume_ratio REAL NOT NULL DEFAULT 0",
        )

        private const val CREATE_UNIVERSE = "CREATE TABLE IF NOT EXISTS universe (" +
            "symbol TEXT PRIMARY KEY, name TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL)"

        private const val CREATE_INTRADAY = "CREATE TABLE IF NOT EXISTS intraday (" +
            "symbol TEXT NOT NULL, trade_date TEXT NOT NULL, minute TEXT NOT NULL, " +
            "price REAL NOT NULL, avg_price REAL NOT NULL, volume_lots INTEGER NOT NULL, " +
            "amount REAL NOT NULL, prev_close REAL NOT NULL DEFAULT 0, fetched_at INTEGER NOT NULL, " +
            "PRIMARY KEY (symbol, trade_date, minute))"

        private const val CREATE_NORTHBOUND = "CREATE TABLE IF NOT EXISTS northbound (" +
            "symbol TEXT PRIMARY KEY, report_date TEXT NOT NULL DEFAULT '', " +
            "shares INTEGER NOT NULL DEFAULT 0, ratio REAL NOT NULL DEFAULT 0, " +
            "market_cap REAL NOT NULL DEFAULT 0, fetched_at INTEGER NOT NULL)"

        private const val CREATE_META = "CREATE TABLE IF NOT EXISTS meta (" +
            "key TEXT PRIMARY KEY, value INTEGER NOT NULL)"

        private const val SELECT_PROFILE =
            "SELECT symbol, name, price, market_cap, float_market_cap, industry, " +
                "prev_close, open_price, high_price, low_price, change_pct, volume_lots, amount, " +
                "turnover_rate, amplitude, pe, pb, volume_ratio, updated_at FROM profiles"

        /** SQLite 一条语句最多 999 个绑定参数，按 500 分批查更稳。 */
        private const val QUERY_CHUNK = 500
        private const val MAX_LIST_ROWS = 6_000
        private const val INTRADAY_POINTS = 260

        /** `SELECT ... FROM profiles` 的列序，与 [toStoredProfile] 一一对应。 */
        private const val COL_SYMBOL = 0
        private const val COL_NAME = 1
        private const val COL_PRICE = 2
        private const val COL_MARKET_CAP = 3
        private const val COL_FLOAT_CAP = 4
        private const val COL_INDUSTRY = 5
        private const val COL_PREV_CLOSE = 6
        private const val COL_OPEN = 7
        private const val COL_HIGH = 8
        private const val COL_LOW = 9
        private const val COL_CHANGE_PCT = 10
        private const val COL_VOLUME_LOTS = 11
        private const val COL_AMOUNT = 12
        private const val COL_TURNOVER = 13
        private const val COL_AMPLITUDE = 14
        private const val COL_PE = 15
        private const val COL_PB = 16
        private const val COL_VOLUME_RATIO = 17
        private const val COL_UPDATED_AT = 18

        /** 分时首行查询的列序。 */
        private const val COL_INTRA_DAY = 0
        private const val COL_INTRA_PREV = 1
        private const val COL_INTRA_FETCHED = 2
    }
}