package com.stockpick.app.tail

import com.stockpick.domain.strategy.tail.TailBatch
import com.stockpick.domain.strategy.tail.TailDecision
import com.stockpick.domain.strategy.tail.TailFacts
import com.stockpick.domain.strategy.tail.TailPlan
import com.stockpick.domain.strategy.tail.TailScorePart
import com.stockpick.domain.strategy.tail.TailTranche
import com.stockpick.domain.strategy.tail.TailVerdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 尾盘战法的本地落盘：配置 `tail-config.json` + 最近一次扫描 `tail-picks.json`。
 *
 * 与 `RunHistoryStore` / `SymbolResultStore` 同一套做法：临时文件 + `ATOMIC_MOVE`，
 * 坏文件当作「没有历史」，绝不让一次写坏让整页打不开。
 */
@Suppress("TooManyFunctions") // 读/写 × 配置/批次 + 每段的字段搬运，拆开反而要来回对照字段名
class TailStore(private val dir: File) {
    private val configFile = File(dir, CONFIG_NAME)
    private val batchFile = File(dir, BATCH_NAME)

    suspend fun loadConfig(): TailConfig = withContext(Dispatchers.IO) {
        val defaults = TailConfig()
        val raw = runCatching { configFile.takeIf { it.isFile }?.readText() }.getOrNull()
            ?: return@withContext defaults
        runCatching {
            val json = JSONObject(raw)
            defaults.copy(
                autoScan = json.optBoolean("autoScan", defaults.autoScan),
                poolId = json.optString("poolId").ifBlank { defaults.poolId },
                scanTime = json.optString("scanTime").ifBlank { defaults.scanTime },
                pickParams = defaults.pickParams + readParams(json.optJSONObject("pick")),
                scoreParams = defaults.scoreParams + readParams(json.optJSONObject("score")),
                buyParams = defaults.buyParams + readParams(json.optJSONObject("buy")),
                sellParams = defaults.sellParams + readParams(json.optJSONObject("sell")),
            )
        }.getOrDefault(defaults)
    }

    suspend fun saveConfig(config: TailConfig) = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("autoScan", config.autoScan)
            put("poolId", config.poolId)
            put("scanTime", config.scanTime)
            put("pick", JSONObject(config.pickParams as Map<*, *>))
            put("score", JSONObject(config.scoreParams as Map<*, *>))
            put("buy", JSONObject(config.buyParams as Map<*, *>))
            put("sell", JSONObject(config.sellParams as Map<*, *>))
        }
        write(configFile, json.toString())
    }

    suspend fun loadBatch(): TailBatch? = withContext(Dispatchers.IO) {
        val raw = runCatching { batchFile.takeIf { it.isFile }?.readText() }.getOrNull() ?: return@withContext null
        runCatching { readBatch(JSONObject(raw)) }.getOrNull()
    }

    suspend fun saveBatch(batch: TailBatch) = withContext(Dispatchers.IO) {
        write(batchFile, writeBatch(batch).toString())
    }

    private fun write(target: File, text: String) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(text)
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }
    }

    private fun readParams(json: JSONObject?): Map<String, String> {
        if (json == null) return emptyMap()
        val out = linkedMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out[key] = json.optString(key)
        }
        return out
    }

    private fun writeBatch(batch: TailBatch): JSONObject = JSONObject().apply {
        put("scannedAt", batch.scannedAt)
        put("poolId", batch.poolId)
        put("poolName", batch.poolName)
        put("analyzed", batch.analyzed)
        put("failed", batch.failed)
        put("elapsedMs", batch.elapsedMs)
        put("rulesText", batch.rulesText)
        put("offline", batch.offline)
        put("decisions", JSONArray().apply { batch.decisions.forEach { put(writeDecision(it)) } })
    }

    private fun writeDecision(decision: TailDecision): JSONObject = JSONObject().apply {
        put("code", decision.code)
        put("name", decision.name)
        put("scannedAt", decision.scannedAt)
        put("score", decision.score)
        put("verdict", decision.verdict.name)
        put("limitUpDays", decision.limitUpDays)
        put("rejectReason", decision.rejectReason ?: JSONObject.NULL)
        put("facts", writeFacts(decision.facts))
        put("scoreParts", JSONArray().apply {
            decision.scoreParts.forEach { part ->
                put(JSONObject().put("label", part.label).put("score", part.score).put("note", part.note))
            }
        })
        put("reasons", JSONArray(decision.reasons))
        decision.plan?.let { put("plan", writePlan(it)) }
    }

    private fun writeFacts(facts: TailFacts): JSONObject = JSONObject().apply {
        put("last", facts.last)
        put("prevClose", facts.prevClose)
        put("changePct", facts.changePct)
        put("turnoverRate", facts.turnoverRate)
        put("volRatio", facts.volRatio)
        put("floatCapYi", facts.floatCapYi)
        put("amountYi", facts.amountYi)
        put("high", facts.high)
        put("low", facts.low)
        put("aboveAvgRatio", facts.aboveAvgRatio ?: JSONObject.NULL)
        put("open", facts.open)
    }

    private fun writePlan(plan: TailPlan): JSONObject = JSONObject().apply {
        put("buyLimit", plan.buyLimit)
        put("tranches", JSONArray().apply {
            plan.tranches.forEach { tranche ->
                put(
                    JSONObject().put("time", tranche.time)
                        .put("weightPct", tranche.weightPct)
                        .put("condition", tranche.condition),
                )
            }
        })
        put("sellLines", JSONArray(plan.sellLines))
    }

    private fun readBatch(json: JSONObject): TailBatch = TailBatch(
        decisions = json.optJSONArray("decisions").decisionsOf().sortedByDescending { it.score },
        scannedAt = json.optLong("scannedAt"),
        poolId = json.optString("poolId"),
        poolName = json.optString("poolName"),
        analyzed = json.optInt("analyzed"),
        failed = json.optInt("failed"),
        elapsedMs = json.optLong("elapsedMs"),
        rulesText = json.optString("rulesText"),
        offline = json.optBoolean("offline"),
    )

    private fun readDecision(json: JSONObject): TailDecision = TailDecision(
        code = json.optString("code"),
        name = json.optString("name"),
        scannedAt = json.optLong("scannedAt"),
        facts = json.optJSONObject("facts")?.let(::readFacts) ?: TailFacts(),
        score = json.optDouble("score"),
        verdict = runCatching { TailVerdict.valueOf(json.optString("verdict")) }.getOrDefault(TailVerdict.DROP),
        scoreParts = json.optJSONArray("scoreParts").partsOf(),
        reasons = json.optJSONArray("reasons").strings(),
        rejectReason = json.optString("rejectReason").takeIf { it.isNotBlank() && it != "null" },
        limitUpDays = json.optInt("limitUpDays"),
        plan = json.optJSONObject("plan")?.let(::readPlan),
    )

    private fun readFacts(json: JSONObject): TailFacts = TailFacts(
        last = json.optDouble("last"),
        prevClose = json.optDouble("prevClose"),
        changePct = json.optDouble("changePct"),
        turnoverRate = json.optDouble("turnoverRate"),
        volRatio = json.optDouble("volRatio"),
        floatCapYi = json.optDouble("floatCapYi"),
        amountYi = json.optDouble("amountYi"),
        high = json.optDouble("high"),
        low = json.optDouble("low"),
        aboveAvgRatio = if (json.isNull("aboveAvgRatio")) null else json.optDouble("aboveAvgRatio"),
        open = json.optDouble("open"),
    )

    private fun readScorePart(json: JSONObject): TailScorePart = TailScorePart(
        label = json.optString("label"),
        score = json.optDouble("score"),
        note = json.optString("note"),
    )

    private fun readPlan(json: JSONObject): TailPlan = TailPlan(
        buyLimit = json.optDouble("buyLimit"),
        tranches = json.optJSONArray("tranches").tranchesOf(),
        sellLines = json.optJSONArray("sellLines").strings(),
    )

    private fun readTranche(json: JSONObject): TailTranche = TailTranche(
        time = json.optString("time"),
        weightPct = json.optDouble("weightPct"),
        condition = json.optString("condition"),
    )

    private fun JSONArray?.decisionsOf(): List<TailDecision> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index -> optJSONObject(index)?.let(::readDecision) }
    }

    private fun JSONArray?.partsOf(): List<TailScorePart> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index -> optJSONObject(index)?.let(::readScorePart) }
    }

    private fun JSONArray?.tranchesOf(): List<TailTranche> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index -> optJSONObject(index)?.let(::readTranche) }
    }

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).map { optString(it) }.filter { it.isNotBlank() }
    }

    companion object {
        const val DIR = "tail"
        const val CONFIG_NAME = "tail-config.json"
        const val BATCH_NAME = "tail-picks.json"
    }
}
