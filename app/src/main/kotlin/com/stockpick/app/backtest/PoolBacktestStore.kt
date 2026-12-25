package com.stockpick.app.backtest

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 池级回测结果的落盘：`files/backtest/pool-backtest.json`，每个池只留最近一次。
 *
 * 只存结论不存逐笔：池页要看的是"这套绑定最近一次测得怎么样"，
 * 几百笔明细留在文件里既拖慢「我的」页，也没有第二次阅读价值。
 */
class PoolBacktestStore(private val file: File) {

    suspend fun load(): Map<String, PoolBacktestReport> = withContext(Dispatchers.IO) { read() }

    /** 写入一次结果（同池覆盖），返回全量：调用方直接拿去刷新界面。 */
    suspend fun save(report: PoolBacktestReport): Map<String, PoolBacktestReport> =
        withContext(Dispatchers.IO) {
            val merged = LinkedHashMap(read())
            merged[report.poolId] = report
            val kept = merged.entries
                .sortedByDescending { it.value.ranAt }
                .take(MAX_POOLS)
                .associateTo(LinkedHashMap()) { it.key to it.value }
            runCatching { write(kept) }
            kept
        }

    private fun read(): Map<String, PoolBacktestReport> = runCatching {
        if (!file.isFile) return@runCatching emptyMap()
        val items = JSONObject(file.readText()).optJSONArray(KEY_ITEMS) ?: return@runCatching emptyMap()
        val map = LinkedHashMap<String, PoolBacktestReport>()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val report = toReport(item)
            if (report.poolId.isNotBlank()) map[report.poolId] = report
        }
        map
    }.getOrDefault(emptyMap())

    private fun toReport(json: JSONObject): PoolBacktestReport = PoolBacktestReport(
        poolId = json.optString(KEY_POOL_ID),
        poolName = json.optString(KEY_POOL_NAME),
        ranAt = json.optLong(KEY_RAN_AT),
        bindingText = json.optString(KEY_BINDING),
        rulesText = json.optString(KEY_RULES),
        from = json.optString(KEY_FROM),
        to = json.optString(KEY_TO),
        days = json.optInt(KEY_DAYS),
        analyzed = json.optInt(KEY_ANALYZED),
        skipped = json.optInt(KEY_SKIPPED),
        trades = json.optInt(KEY_TRADES),
        winRate = json.optDouble(KEY_WIN, 0.0),
        hitFiveRate = json.optDouble(KEY_HIT_FIVE, 0.0),
        averageReturn = json.optDouble(KEY_AVG_RETURN, 0.0),
        averageDays = json.optDouble(KEY_AVG_DAYS, 0.0),
        byReason = json.optJSONObject(KEY_REASONS).toCountMap(),
        offline = json.optBoolean(KEY_OFFLINE, false),
        note = json.optString(KEY_NOTE).takeIf(String::isNotBlank),
    )

    private fun toJson(report: PoolBacktestReport): JSONObject = JSONObject().apply {
        put(KEY_POOL_ID, report.poolId)
        put(KEY_POOL_NAME, report.poolName)
        put(KEY_RAN_AT, report.ranAt)
        put(KEY_BINDING, report.bindingText)
        put(KEY_RULES, report.rulesText)
        put(KEY_FROM, report.from)
        put(KEY_TO, report.to)
        put(KEY_DAYS, report.days)
        put(KEY_ANALYZED, report.analyzed)
        put(KEY_SKIPPED, report.skipped)
        put(KEY_TRADES, report.trades)
        put(KEY_WIN, report.winRate)
        put(KEY_HIT_FIVE, report.hitFiveRate)
        put(KEY_AVG_RETURN, report.averageReturn)
        put(KEY_AVG_DAYS, report.averageDays)
        put(KEY_REASONS, JSONObject().apply { report.byReason.forEach { (label, count) -> put(label, count) } })
        put(KEY_OFFLINE, report.offline)
        report.note?.let { put(KEY_NOTE, it) }
    }

    /** org.json 的 JSONObject 取键要做一次迭代，转成「出场原因 → 笔数」。 */
    private fun JSONObject?.toCountMap(): Map<String, Int> {
        if (this == null) return emptyMap()
        val map = LinkedHashMap<String, Int>()
        keys().forEach { key -> map[key] = optInt(key) }
        return map
    }

    private fun write(reports: Map<String, PoolBacktestReport>) {
        val items = JSONArray()
        reports.values.forEach { items.put(toJson(it)) }
        val parent = file.parentFile ?: return
        parent.mkdirs()
        val tmp = File(parent, "${file.name}.tmp")
        tmp.writeText(JSONObject().apply { put(KEY_ITEMS, items) }.toString())
        moveAtomically(tmp, file)
    }

    private fun moveAtomically(source: File, target: File) {
        val options = arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        try {
            Files.move(source.toPath(), target.toPath(), *options)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val FILE_NAME = "pool-backtest.json"
        const val MAX_POOLS = 30

        private const val KEY_ITEMS = "items"
        private const val KEY_POOL_ID = "poolId"
        private const val KEY_POOL_NAME = "poolName"
        private const val KEY_RAN_AT = "ranAt"
        private const val KEY_BINDING = "binding"
        private const val KEY_RULES = "rules"
        private const val KEY_FROM = "from"
        private const val KEY_TO = "to"
        private const val KEY_DAYS = "days"
        private const val KEY_ANALYZED = "analyzed"
        private const val KEY_SKIPPED = "skipped"
        private const val KEY_TRADES = "trades"
        private const val KEY_WIN = "winRate"
        private const val KEY_HIT_FIVE = "hitFive"
        private const val KEY_AVG_RETURN = "avgReturn"
        private const val KEY_AVG_DAYS = "avgDays"
        private const val KEY_REASONS = "reasons"
        private const val KEY_OFFLINE = "offline"
        private const val KEY_NOTE = "note"
    }
}
