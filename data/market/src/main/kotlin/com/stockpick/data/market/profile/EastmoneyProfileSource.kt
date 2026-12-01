package com.stockpick.data.market.profile

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.QuoteTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * 东财批量报价里的市值与行业字段：一次请求最多 100 只。
 *
 * 与报价源 [com.stockpick.data.market.adapter.eastmoney.EastmoneySource] 打的是同一个接口，
 * 但字段侧重不同：那边要开高低收量额，这边要 `f20` 总市值、`f21` 流通市值、`f100` 行业。
 */
class EastmoneyProfileSource(private val transport: QuoteTransport) : ProfileFetcher {
    override suspend fun fetch(
        codes: List<String>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Outcome<List<StockProfile>> {
        if (codes.isEmpty()) return Outcome.Failure(AppError.InvalidConfig("codes", "empty"))
        val collected = ArrayList<StockProfile>(codes.size)
        var lastError: AppError? = null
        var done = 0
        for (chunk in codes.chunked(MAX_CODES)) {
            val refs = runCatching { chunk.map(CodeCodec::parse) }.getOrElse { error ->
                return Outcome.Failure(AppError.InvalidConfig("codes", error.message.orEmpty()))
            }
            val url = BASE_URL + refs.joinToString(",") { CodeCodec.toEastmoney(it) }
            val response = transport.get(url, HEADERS)
            when (response) {
                is Outcome.Failure -> lastError = response.error
                is Outcome.Success -> {
                    val parsed = ProfileParser.parse(response.data.body)
                    if (parsed == null) {
                        lastError = AppError.DataUnavailable(null, "profile: bad json")
                    } else {
                        collected += parsed
                    }
                }
            }
            done = (done + chunk.size).coerceAtMost(codes.size)
            onProgress(done, codes.size)
        }
        if (collected.isEmpty()) {
            return Outcome.Failure(lastError ?: AppError.DataUnavailable(null, "profile: empty"))
        }
        return Outcome.Success(collected)
    }

    companion object {
        private const val MAX_CODES = 100
        private const val FIELDS = "f2,f12,f13,f14,f20,f21,f100"
        private const val BASE_URL =
            "https://push2.eastmoney.com/api/qt/ulist.np/get?fltt=2&invt=2" +
                "&fields=$FIELDS&secids="
        private val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (StockPick)")
    }
}

/** 档案报文解析：`diff[]` 每项一只，缺价格或代码的行直接跳过。 */
object ProfileParser {
    fun parse(body: String): List<StockProfile>? {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val diff = root["data"]?.jsonObject?.get("diff") as? JsonArray ?: return null
        return diff.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val code = item.text("f12") ?: return@mapNotNull null
            val price = item.number("f2") ?: return@mapNotNull null
            val market = item.text("f13")
            val symbol = when (market) {
                EASTMONEY_SH -> "$code.SH"
                else -> CodeCodec.canonicalOf(code)
            }
            StockProfile(
                symbol = symbol,
                name = item.text("f14").orEmpty(),
                price = price,
                marketCap = item.number("f20") ?: 0.0,
                floatMarketCap = item.number("f21") ?: 0.0,
                industry = item.text("f100").orEmpty(),
            )
        }
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && it != "-" }

    private fun JsonObject.number(key: String): Double? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { it > 0 }

    private const val EASTMONEY_SH = "1"
}
