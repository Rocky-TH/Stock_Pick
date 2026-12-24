package com.stockpick.app.strategy

import com.stockpick.domain.strategy.model.StrategyResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_SIGNALS = 6
private const val MAX_HINTS = 6
private const val SNAP_TIME_PATTERN = "MM-dd HH:mm"

/**
 * 一只票上次运行的结果快照：只留页面回显要用的字段。
 *
 * 为什么不直接存整个 [StrategyResult]：它带着 60 根日线与十几个指标，
 * 几千只票落盘就是几兆，而页面默认只想显示"什么时候跑的、得分多少、有没有入选、命中了哪条信号"。
 * 想看完整评分构成时，本次刚跑完的直接用内存里的结果；只有快照的走轻量明细弹窗。
 */
data class SymbolSnapshot(
    val code: String,
    val name: String,
    val ranAt: Long,
    val poolId: String,
    val poolName: String,
    val score: Double,
    val passed: Boolean,
    val last: Double,
    val changePct: Double,
    val signals: List<String>,
    val filterNote: String?,
    val hints: List<String>,
    val costPrice: Double?,
    val pnlPct: Double?,
) {
    /** 信号列文案：命中的标签优先，其次是筛选说明。 */
    val signalText: String get() = signals.joinToString("·").ifBlank { filterNote.orEmpty() }

    /** 运行时间（月-日 时:分）。 */
    val timeText: String get() = snapshotTimeText(ranAt)
}

/** 快照里的时间统一走这一个格式，列表与弹窗显示一致。 */
fun snapshotTimeText(ranAt: Long): String =
    SimpleDateFormat(SNAP_TIME_PATTERN, Locale.CHINA).format(Date(ranAt))

/** 一次运行要写入的那批逐票结果：代码 → 快照的转换与落盘都用这一份归属信息。 */
data class SymbolRunBatch(
    val results: List<StrategyResult>,
    val ranAt: Long,
    val poolId: String,
    val poolName: String,
)

/**
 * 逐票结果存档：`files/strategy/symbol-results.json`，一只票一份最近快照。
 *
 * 与 [RunHistoryStore] 分开存：那边是按池的摘要（几十条），这边是逐票明细（最多 [MAX_SYMBOLS] 条），
 * 写读频率与体积都不同，混在一起会让「我的」页每次都要解析大文件。
 * 沿用同一套写法：org.json + 临时文件原子替换，坏文件按"没有历史"处理。
 */
class SymbolResultStore(private val file: File) {

    /** 全量读出来；页面启动时读一次，之后在内存里增删。 */
    suspend fun load(): Map<String, SymbolSnapshot> = withContext(Dispatchers.IO) { read() }

    /**
     * 写入本次运行的全部逐票结果（同代码覆盖旧快照），返回合并后的全量快照。
     *
     * 落盘按 ranAt 倒序只留最近 [MAX_SYMBOLS] 只：跑过全市场也不会让文件无限长。
     */
    suspend fun merge(existing: Map<String, SymbolSnapshot>, batch: SymbolRunBatch): Map<String, SymbolSnapshot> =
        withContext(Dispatchers.IO) {
            if (batch.results.isEmpty()) return@withContext existing
            val merged = LinkedHashMap(existing)
            batch.results.forEach { result -> merged[result.code] = toSnapshot(result, batch) }
            val kept = merged.entries
                .sortedByDescending { it.value.ranAt }
                .take(MAX_SYMBOLS)
                .associateTo(LinkedHashMap()) { it.key to it.value }
            runCatching { write(kept) }
            kept
        }

    private fun read(): Map<String, SymbolSnapshot> = runCatching {
        if (!file.isFile) return@runCatching emptyMap()
        val items = JSONObject(file.readText()).optJSONArray(KEY_ITEMS) ?: return@runCatching emptyMap()
        val map = LinkedHashMap<String, SymbolSnapshot>()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val snap = toSnapshot(item)
            if (snap.code.isNotBlank()) map[snap.code] = snap
        }
        map
    }.getOrDefault(emptyMap())

    private fun toSnapshot(result: StrategyResult, batch: SymbolRunBatch): SymbolSnapshot =
        SymbolSnapshot(
            code = result.code,
            name = result.name,
            ranAt = batch.ranAt,
            poolId = batch.poolId,
            poolName = batch.poolName,
            score = result.score,
            passed = result.passed,
            last = result.last,
            changePct = result.changePct,
            signals = result.signals.map { it.label }.take(MAX_SIGNALS),
            filterNote = result.filterNote,
            hints = result.hints.filter { it.hit }
                .map { "${it.kind.label}·${it.name}：${it.verdict}" }
                .take(MAX_HINTS),
            costPrice = result.costPrice,
            pnlPct = result.pnlPct,
        )

    private fun toSnapshot(json: JSONObject): SymbolSnapshot = SymbolSnapshot(
        code = json.optString(KEY_CODE),
        name = json.optString(KEY_NAME),
        ranAt = json.optLong(KEY_RAN_AT),
        poolId = json.optString(KEY_POOL_ID),
        poolName = json.optString(KEY_POOL_NAME),
        score = json.optDouble(KEY_SCORE, 0.0),
        passed = json.optBoolean(KEY_PASSED, false),
        last = json.optDouble(KEY_LAST, 0.0),
        changePct = json.optDouble(KEY_CHANGE, 0.0),
        signals = json.optJSONArray(KEY_SIGNALS).toStringList(),
        filterNote = json.optString(KEY_FILTER_NOTE).takeIf(String::isNotBlank),
        hints = json.optJSONArray(KEY_HINTS).toStringList(),
        costPrice = json.optDouble(KEY_COST, Double.NaN).takeIf { !it.isNaN() },
        pnlPct = json.optDouble(KEY_PNL, Double.NaN).takeIf { !it.isNaN() },
    )

    private fun toJson(snap: SymbolSnapshot): JSONObject = JSONObject().apply {
        put(KEY_CODE, snap.code)
        put(KEY_NAME, snap.name)
        put(KEY_RAN_AT, snap.ranAt)
        put(KEY_POOL_ID, snap.poolId)
        put(KEY_POOL_NAME, snap.poolName)
        put(KEY_SCORE, snap.score)
        put(KEY_PASSED, snap.passed)
        put(KEY_LAST, snap.last)
        put(KEY_CHANGE, snap.changePct)
        put(KEY_SIGNALS, JSONArray(snap.signals))
        put(KEY_FILTER_NOTE, snap.filterNote.orEmpty())
        put(KEY_HINTS, JSONArray(snap.hints))
        snap.costPrice?.let { put(KEY_COST, it) }
        snap.pnlPct?.let { put(KEY_PNL, it) }
    }

    /** org.json 的 JSONArray 没有 Kotlin 的集合扩展，只能按下标取。 */
    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val list = ArrayList<String>(length())
        for (index in 0 until length()) {
            optString(index).takeIf(String::isNotBlank)?.let(list::add)
        }
        return list
    }

    private fun write(snaps: Map<String, SymbolSnapshot>) {
        val items = JSONArray()
        snaps.values.forEach { items.put(toJson(it)) }
        val root = JSONObject().apply { put(KEY_ITEMS, items) }
        val parent = file.parentFile ?: return
        parent.mkdirs()
        val tmp = File(parent, "${file.name}.tmp")
        tmp.writeText(root.toString())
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
        const val FILE_NAME = "symbol-results.json"
        const val MAX_SYMBOLS = 2000

        private const val KEY_ITEMS = "items"
        private const val KEY_CODE = "code"
        private const val KEY_NAME = "name"
        private const val KEY_RAN_AT = "ranAt"
        private const val KEY_POOL_ID = "poolId"
        private const val KEY_POOL_NAME = "poolName"
        private const val KEY_SCORE = "score"
        private const val KEY_PASSED = "passed"
        private const val KEY_LAST = "last"
        private const val KEY_CHANGE = "changePct"
        private const val KEY_SIGNALS = "signals"
        private const val KEY_FILTER_NOTE = "filterNote"
        private const val KEY_HINTS = "hints"
        private const val KEY_COST = "costPrice"
        private const val KEY_PNL = "pnlPct"
    }
}
