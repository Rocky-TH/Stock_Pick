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
 * 东财批量报价：一次请求最多 100 只。
 *
 * 一个请求同时拿全「筛选 + 详情」要用的字段：
 * `f2` 现价、`f3` 涨跌幅、`f5` 成交量、`f6` 成交额、`f7` 振幅、`f8` 换手率、
 * `f9` 市盈率、`f10` 量比、`f15~f18` 高/低/开/昨收、`f20/f21` 总/流通市值、
 * `f23` 市净率、`f100` 二级行业。多拿字段不增加请求数。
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
        private const val FIELDS = "f2,f3,f5,f6,f7,f8,f9,f10,f12,f13,f14,f15,f16,f17,f18,f20,f21,f23,f100"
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
            val price = item.positive("f2") ?: return@mapNotNull null
            val market = item.text("f13")
            val symbol = when (market) {
                EASTMONEY_SH -> "$code.SH"
                else -> CodeCodec.canonicalOf(code)
            }
            StockProfile(
                symbol = symbol,
                name = item.text("f14").orEmpty(),
                price = price,
                marketCap = item.positive("f20") ?: 0.0,
                floatMarketCap = item.positive("f21") ?: 0.0,
                industry = item.text("f100").orEmpty(),
                prevClose = item.positive("f18") ?: 0.0,
                open = item.positive("f17") ?: 0.0,
                high = item.positive("f15") ?: 0.0,
                low = item.positive("f16") ?: 0.0,
                changePct = item.signed("f3") ?: 0.0,
                volumeLots = item.long("f5") ?: 0L,
                amount = item.positive("f6") ?: 0.0,
                turnoverRate = item.signed("f8") ?: 0.0,
                amplitude = item.signed("f7") ?: 0.0,
                pe = item.signed("f9") ?: 0.0,
                pb = item.signed("f23") ?: 0.0,
                volumeRatio = item.signed("f10") ?: 0.0,
            )
        }
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && it != "-" }

    /** 价格/市值这类必须为正的字段：0 视为缺失。 */
    private fun JsonObject.positive(key: String): Double? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { it > 0 }

    /** 涨跌幅、PE、量比等可正可负也可为 0 的字段。 */
    private fun JsonObject.signed(key: String): Double? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()

    private const val EASTMONEY_SH = "1"
}