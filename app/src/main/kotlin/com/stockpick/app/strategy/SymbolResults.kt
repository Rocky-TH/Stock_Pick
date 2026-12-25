package com.stockpick.app.strategy

import com.stockpick.domain.strategy.model.HintKind
import com.stockpick.domain.strategy.model.StrategyHint
import com.stockpick.domain.strategy.model.StrategyMetrics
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
private const val MAX_HINTS = 12
private const val SNAP_TIME_PATTERN = "MM-dd HH:mm"

/**
 * 快照里的评分构成与关键指标：只留数值，排版交给页面。
 *
 * 之前快照只存"得分 + 信号标签"，用户切回行情页只剩一句「18 分」，
 * 看不到量比/回撤/均线这些判定依据；现在一并落盘，离线也能复盘。
 */
data class SnapshotMetrics(
    val ma5: Double,
    val ma20: Double,
    val ma60: Double,
    val volRatio: Double,
    val position: Double,
    val momentum5: Double,
    val trend: Double,
    val amount: Double,
    val drawdownPct: Double,
    val priorHigh: Double,
    val avgVolume20: Double,
    val closePos: Double,
    val close: Double,
) {
    fun toMetrics(): StrategyMetrics = StrategyMetrics(
        ma5 = ma5,
        ma20 = ma20,
        ma60 = ma60,
        volRatio = volRatio,
        position = position,
        momentum5 = momentum5,
        trend = trend,
        amount = amount,
        drawdownPct = drawdownPct,
        priorHigh = priorHigh,
        avgVolume20 = avgVolume20,
        closePos = closePos,
        close = close,
    )

    companion object {
        fun of(metrics: StrategyMetrics): SnapshotMetrics = SnapshotMetrics(
            ma5 = metrics.ma5,
            ma20 = metrics.ma20,
            ma60 = metrics.ma60,
            volRatio = metrics.volRatio,
            position = metrics.position,
            momentum5 = metrics.momentum5,
            trend = metrics.trend,
            amount = metrics.amount,
            drawdownPct = metrics.drawdownPct,
            priorHigh = metrics.priorHigh,
            avgVolume20 = metrics.avgVolume20,
            closePos = metrics.closePos,
            close = metrics.close,
        )
    }
}

/** 一条「按生效策略逐条判定」的落盘形态：命中与否都存，页面才能把没满足的条件也列出来。 */
data class SnapshotHint(
    val kind: HintKind,
    val name: String,
    val verdict: String,
    val hit: Boolean,
    val detail: String? = null,
) {
    /** 一行文案：有结论就「名称：结论」，只有名称时直接用名称。 */
    val text: String get() = if (verdict.isBlank()) name else "$name：$verdict"

    fun toHint(): StrategyHint = StrategyHint(
        id = "snap-$name",
        name = name,
        kind = kind,
        verdict = verdict,
        detail = detail,
        hit = hit,
    )
}

/**
 * 一只票上次运行的结果快照：页面回显要用的字段。
 *
 * 不带 60 根日线与原始报表明细（体积太大），但**评分构成、关键指标、逐条判定**都在，
 * 所以行情页/选股页在重新点「运行」之前也能把上次的依据讲清楚。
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
    val hints: List<SnapshotHint>,
    val metrics: SnapshotMetrics? = null,
    val costPrice: Double? = null,
    val pnlPct: Double? = null,
) {
    /** 信号列文案：命中的标签优先，其次是筛选说明。 */
    val signalText: String get() = signals.joinToString("·").ifBlank { filterNote.orEmpty() }

    /** 运行时间（月-日 时:分）。 */
    val timeText: String get() = snapshotTimeText(ranAt)

    /** 一行「量比0.9 · 距高4.6%」：行情页副标题第三行用它，只放两段以免被列宽截断。 */
    val metricText: String
        get() = metrics?.let {
            String.format(
                Locale.CHINA,
                "量比%.1f · 距高%.1f%%",
                it.volRatio,
                kotlin.math.abs(it.drawdownPct),
            )
        }.orEmpty()

    /** 逐条判定里没满足的条件条数，用于「还有 N 条不满足」的提示。 */
    val missedHintCount: Int get() = hints.count { !it.hit }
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
@Suppress("TooManyFunctions") // 读写 + 每个字段的编解码都收在仓储里，拆开就把 JSON 键散到多处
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
            hints = result.hints.take(MAX_HINTS).map { hint ->
                SnapshotHint(
                    kind = hint.kind,
                    name = hint.name,
                    verdict = hint.verdict,
                    hit = hint.hit,
                    detail = hint.detail,
                )
            },
            metrics = SnapshotMetrics.of(result.metrics),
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
        hints = json.optJSONArray(KEY_HINTS).toHintList(),
        metrics = json.optJSONObject(KEY_METRICS)?.toSnapshotMetrics(),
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
        put(KEY_HINTS, JSONArray().apply { snap.hints.forEach { put(it.toJson()) } })
        snap.metrics?.let { put(KEY_METRICS, it.toJson()) }
        snap.costPrice?.let { put(KEY_COST, it) }
        snap.pnlPct?.let { put(KEY_PNL, it) }
    }

    private fun SnapshotHint.toJson(): JSONObject = JSONObject().apply {
        put(KEY_HINT_KIND, kind.name)
        put(KEY_HINT_NAME, name)
        put(KEY_HINT_VERDICT, verdict)
        put(KEY_HINT_HIT, hit)
        detail?.let { put(KEY_HINT_DETAIL, it) }
    }

    private fun SnapshotMetrics.toJson(): JSONObject = JSONObject().apply {
        put(KEY_M_MA5, ma5)
        put(KEY_M_MA20, ma20)
        put(KEY_M_MA60, ma60)
        put(KEY_M_VOL_RATIO, volRatio)
        put(KEY_M_POSITION, position)
        put(KEY_M_MOMENTUM5, momentum5)
        put(KEY_M_TREND, trend)
        put(KEY_M_AMOUNT, amount)
        put(KEY_M_DRAWDOWN, drawdownPct)
        put(KEY_M_PRIOR_HIGH, priorHigh)
        put(KEY_M_AVG_VOLUME, avgVolume20)
        put(KEY_M_CLOSE_POS, closePos)
        put(KEY_M_CLOSE, close)
    }

    private fun JSONObject.toSnapshotMetrics(): SnapshotMetrics = SnapshotMetrics(
        ma5 = optDouble(KEY_M_MA5, 0.0),
        ma20 = optDouble(KEY_M_MA20, 0.0),
        ma60 = optDouble(KEY_M_MA60, 0.0),
        volRatio = optDouble(KEY_M_VOL_RATIO, 0.0),
        position = optDouble(KEY_M_POSITION, 0.0),
        momentum5 = optDouble(KEY_M_MOMENTUM5, 0.0),
        trend = optDouble(KEY_M_TREND, 0.0),
        amount = optDouble(KEY_M_AMOUNT, 0.0),
        drawdownPct = optDouble(KEY_M_DRAWDOWN, 0.0),
        priorHigh = optDouble(KEY_M_PRIOR_HIGH, 0.0),
        avgVolume20 = optDouble(KEY_M_AVG_VOLUME, 0.0),
        closePos = optDouble(KEY_M_CLOSE_POS, 0.0),
        close = optDouble(KEY_M_CLOSE, 0.0),
    )

    /** 判定条件：新格式是对象数组；旧文件里是字符串数组，按「已命中」降级读出来。 */
    private fun JSONArray?.toHintList(): List<SnapshotHint> {
        if (this == null) return emptyList()
        val list = ArrayList<SnapshotHint>(length())
        for (index in 0 until length()) {
            val item = optJSONObject(index)
            if (item == null) {
                optString(index).takeIf(String::isNotBlank)?.let {
                    list.add(SnapshotHint(kind = HintKind.FILTER, name = it, verdict = "", hit = true))
                }
                continue
            }
            val kindName = item.optString(KEY_HINT_KIND)
            val kind = HintKind.values().firstOrNull { it.name == kindName } ?: HintKind.FILTER
            list.add(
                SnapshotHint(
                    kind = kind,
                    name = item.optString(KEY_HINT_NAME),
                    verdict = item.optString(KEY_HINT_VERDICT),
                    hit = item.optBoolean(KEY_HINT_HIT, false),
                    detail = item.optString(KEY_HINT_DETAIL).takeIf(String::isNotBlank),
                ),
            )
        }
        return list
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
        private const val KEY_METRICS = "metrics"
        private const val KEY_COST = "costPrice"
        private const val KEY_PNL = "pnlPct"

        private const val KEY_HINT_KIND = "k"
        private const val KEY_HINT_NAME = "n"
        private const val KEY_HINT_VERDICT = "v"
        private const val KEY_HINT_HIT = "h"
        private const val KEY_HINT_DETAIL = "d"

        private const val KEY_M_MA5 = "ma5"
        private const val KEY_M_MA20 = "ma20"
        private const val KEY_M_MA60 = "ma60"
        private const val KEY_M_VOL_RATIO = "vr"
        private const val KEY_M_POSITION = "pos"
        private const val KEY_M_MOMENTUM5 = "mm5"
        private const val KEY_M_TREND = "trend"
        private const val KEY_M_AMOUNT = "amt"
        private const val KEY_M_DRAWDOWN = "dd"
        private const val KEY_M_PRIOR_HIGH = "ph"
        private const val KEY_M_AVG_VOLUME = "av20"
        private const val KEY_M_CLOSE_POS = "cpos"
        private const val KEY_M_CLOSE = "close"
    }
}
