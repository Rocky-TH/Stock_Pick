package com.stockpick.app.strategy

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 一次运行的轻量记录：只留摘要与入选代码，用于下次运行做"新增/掉出"对比。 */
data class RunRecord(
    val ranAt: Long,
    val poolName: String,
    val analyzed: Int,
    val picked: Int,
    val elapsedMs: Long,
    val rulesText: String,
    val codes: List<String>,
    /** 归属股票池：选股页选中某个池时据此找回"这个池上次跑的结果"。老存档没有此字段，按空串处理。 */
    val poolId: String = "",
)

/** 与上次运行相比的入选变化。 */
data class RunDiff(val added: List<String>, val dropped: List<String>) {
    val changed: Boolean get() = added.isNotEmpty() || dropped.isNotEmpty()
}

/**
 * 运行存档：`files/strategy/last-run.json`（最近一次，给「我的」页）+
 * `files/strategy/pool-runs.json`（按池各留一份，给选股页的池预览）。
 *
 * 为什么拆两个文件：最近一次是全局口径，按池是分池口径，混在一个文件里
 * 每次都要整表解析；分开后「我的」页只读几十字节的小文件。
 *
 * 用系统自带的 org.json，避免为一个摘要给 App 模块再加一套序列化依赖；
 * 坏文件按"无历史"处理，不影响跑策略。
 */
class RunHistoryStore(private val file: File) {
    private val poolFile = File(file.parentFile, POOL_FILE_NAME)

    suspend fun load(): RunRecord? = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.isFile) return@runCatching null
            toRecord(JSONObject(file.readText()))
        }.getOrNull()
    }

    /** 某个池上次跑的结果；没跑过返回 null。 */
    suspend fun loadFor(poolId: String): RunRecord? = withContext(Dispatchers.IO) {
        if (poolId.isBlank()) return@withContext null
        runCatching {
            if (!poolFile.isFile) return@runCatching null
            val all = JSONObject(poolFile.readText())
            all.optJSONObject(poolId)?.let(::toRecord)
        }.getOrNull()
    }

    /** 一次写入两份：最近一次 + 该池的记录（按时间保留最近 [MAX_POOLS] 个池）。 */
    suspend fun save(record: RunRecord) = withContext(Dispatchers.IO) {
        runCatching {
            write(file, toJson(record).toString())
            val all = readPoolMap()
            if (record.poolId.isNotBlank()) all.put(record.poolId, toJson(record))
            write(poolFile, prune(all).toString())
        }
    }

    private fun readPoolMap(): JSONObject = runCatching {
        if (poolFile.isFile) JSONObject(poolFile.readText()) else JSONObject()
    }.getOrDefault(JSONObject())

    /** 池记录按运行时间倒序只留前 [MAX_POOLS] 个，避免长期使用后文件无限长。 */
    private fun prune(all: JSONObject): JSONObject {
        val keys = all.keys().asSequence().toList()
        if (keys.size <= MAX_POOLS) return all
        val kept = keys.sortedByDescending { all.optJSONObject(it)?.optLong("ranAt") ?: 0L }.take(MAX_POOLS)
        return JSONObject().apply { kept.forEach { key -> all.optJSONObject(key)?.let { put(key, it) } } }
    }

    private fun write(target: File, text: String) {
        val parent = target.parentFile ?: return
        parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeText(text)
        moveAtomically(tmp, target)
    }

    private fun toRecord(json: JSONObject): RunRecord = RunRecord(
        ranAt = json.optLong("ranAt"),
        poolName = json.optString("poolName"),
        analyzed = json.optInt("analyzed"),
        picked = json.optInt("picked"),
        elapsedMs = json.optLong("elapsedMs"),
        rulesText = json.optString("rulesText"),
        codes = json.optJSONArray("codes").toStringList(),
        poolId = json.optString("poolId"),
    )

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }
    }

    private fun toJson(record: RunRecord): JSONObject = JSONObject().apply {
        put("ranAt", record.ranAt)
        put("poolName", record.poolName)
        put("analyzed", record.analyzed)
        put("picked", record.picked)
        put("elapsedMs", record.elapsedMs)
        put("rulesText", record.rulesText)
        put("codes", JSONArray(record.codes))
        put("poolId", record.poolId)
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
        const val FILE_NAME = "last-run.json"
        const val POOL_FILE_NAME = "pool-runs.json"
        const val DIR = "strategy"
        const val MAX_POOLS = 20

        fun diff(previous: RunRecord?, current: List<String>): RunDiff? {
            if (previous == null) return null
            return RunDiff(
                added = current.filterNot { it in previous.codes },
                dropped = previous.codes.filterNot { it in current },
            )
        }
    }
}
