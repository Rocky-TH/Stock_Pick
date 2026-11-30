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
)

/** 与上次运行相比的入选变化。 */
data class RunDiff(val added: List<String>, val dropped: List<String>) {
    val changed: Boolean get() = added.isNotEmpty() || dropped.isNotEmpty()
}

/**
 * 最近一次运行存档：`files/strategy/last-run.json`。
 *
 * 用系统自带的 org.json，避免为一个几十字节的摘要给 App 模块再加一套序列化依赖；
 * 坏文件按"无历史"处理，不影响跑策略。
 */
class RunHistoryStore(private val file: File) {
    suspend fun load(): RunRecord? = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.isFile) return@runCatching null
            toRecord(JSONObject(file.readText()))
        }.getOrNull()
    }

    suspend fun save(record: RunRecord) = withContext(Dispatchers.IO) {
        runCatching {
            val parent = file.parentFile ?: return@runCatching
            parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(toJson(record).toString())
            moveAtomically(tmp, file)
        }
    }

    private fun toRecord(json: JSONObject): RunRecord = RunRecord(
        ranAt = json.optLong("ranAt"),
        poolName = json.optString("poolName"),
        analyzed = json.optInt("analyzed"),
        picked = json.optInt("picked"),
        elapsedMs = json.optLong("elapsedMs"),
        rulesText = json.optString("rulesText"),
        codes = json.optJSONArray("codes").toStringList(),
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
        const val DIR = "strategy"

        fun diff(previous: RunRecord?, current: List<String>): RunDiff? {
            if (previous == null) return null
            return RunDiff(
                added = current.filterNot { it in previous.codes },
                dropped = previous.codes.filterNot { it in current },
            )
        }
    }
}
