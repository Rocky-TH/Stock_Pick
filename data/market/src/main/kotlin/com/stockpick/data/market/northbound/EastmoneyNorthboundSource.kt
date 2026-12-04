package com.stockpick.data.market.northbound

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.NorthboundSnapshot
import com.stockpick.domain.market.spi.NorthboundSource
import com.stockpick.domain.market.spi.QuoteTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * 北向（沪深港通）个股持股：东财数据中心 `RPT_MUTUAL_HOLDSTOCKNORTH_STA`。
 *
 * **口径**：交易所 2024-08 起停止披露北向实时净买入与每日个股持股，
 * 公开可得的个股数据为季度报告期持股（如 2026-09-30），
 * 所以实现方按「报告期」缓存，同一报告期内不重复请求。
 *
 * 非沪深港通标的会返回「返回数据为空」，这里落一条空标记（reportDate 为空串），
 * 避免每次同步都去问一遍；界面按空串过滤，不当成有效持股。
 */
class EastmoneyNorthboundSource(private val transport: QuoteTransport) : NorthboundSource {
    override suspend fun holdings(codes: List<String>, force: Boolean): Outcome<NorthboundSnapshot> =
        withContext(Dispatchers.IO) {
            if (codes.isEmpty()) return@withContext Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0))
            val rows = ArrayList<NorthboundHolding>(codes.size)
            var failures = 0
            for (code in codes) {
                val symbol = runCatching { CodeCodec.parse(code).canonical }.getOrNull() ?: continue
                val parsed = query(symbol)
                if (parsed == null) failures++ else rows += parsed
            }
            if (rows.isEmpty() && failures > 0) {
                return@withContext Outcome.Failure(AppError.DataUnavailable(null, "northbound: empty"))
            }
            Outcome.Success(NorthboundSnapshot(holdings = rows, fromCache = 0, fetched = rows.size))
        }

    /** 单只查询；没有记录返回空标记，网络/解析失败返回 null。 */
    private suspend fun query(symbol: String): NorthboundHolding? {
        val code = CodeCodec.parse(symbol).code
        val response = transport.get(urlOf(code), HEADERS)
        if (response is Outcome.Failure) return null
        val body = (response as Outcome.Success).data.body
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val success = (root["success"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
        val list = (root["result"] as? JsonObject)?.get("data") as? JsonArray
        if (!success || list == null) {
            return NorthboundHolding(symbol, "", 0L, 0.0, 0.0, System.currentTimeMillis())
        }
        val item = list.firstOrNull() as? JsonObject ?: return null
        return NorthboundHolding(
            symbol = symbol,
            reportDate = (item["TRADE_DATE"] as? JsonPrimitive)?.content?.substringBefore(' ').orEmpty(),
            shares = (item["HOLD_SHARES"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong() ?: 0L,
            ratio = (item["HOLD_SHARES_RATIO"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0,
            marketCap = (item["HOLD_MARKET_CAP"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0,
            fetchedAt = System.currentTimeMillis(),
        )
    }

    companion object {
        private const val BASE_URL =
            "https://datacenter-web.eastmoney.com/api/data/v1/get?" +
                "reportName=RPT_MUTUAL_HOLDSTOCKNORTH_STA&columns=ALL&pageNumber=1&pageSize=1" +
                "&sortColumns=TRADE_DATE&sortTypes=-1&source=WEB&client=WEB&filter=(SECURITY_CODE%3D%22"

        private val HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (StockPick)",
            "Referer" to "https://data.eastmoney.com/",
        )

        /** 拼完整 URL：`filter=(SECURITY_CODE="600519")`。 */
        fun urlOf(code: String): String = BASE_URL + code + "%22)"
    }
}