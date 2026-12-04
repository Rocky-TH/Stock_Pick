package com.stockpick.data.market.intraday

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.model.IntradayPoint
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.spi.IntradaySource
import com.stockpick.domain.market.spi.QuoteTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * 东财分时：`stock/trends2/get` 一次返回最近一个交易日的全部分钟点（约 241 个）。
 *
 * `fields2=f51..f58` 依次为 时间、开、收、高、低、成交量(手)、成交额(元)、均价。
 * 这里只保留「分钟 + 收 + 均价 + 量 + 额」，足够画分时线和量柱。
 */
class EastmoneyIntradaySource(private val transport: QuoteTransport) : IntradaySource {
    override suspend fun series(symbol: String, force: Boolean): Outcome<IntradaySeries> {
        val ref = runCatching { CodeCodec.parse(symbol) }.getOrElse { error ->
            return Outcome.Failure(AppError.InvalidConfig("symbol", error.message.orEmpty()))
        }
        val url = BASE_URL + CodeCodec.toEastmoney(ref)
        return when (val response = transport.get(url, HEADERS)) {
            is Outcome.Failure -> response
            is Outcome.Success -> {
                val series = IntradayParser.parse(response.data.body, symbol)
                if (series == null) {
                    Outcome.Failure(AppError.DataUnavailable(symbol, "intraday: bad json or empty"))
                } else {
                    Outcome.Success(series)
                }
            }
        }
    }

    companion object {
        private const val BASE_URL =
            "https://push2his.eastmoney.com/api/qt/stock/trends2/get?" +
                "fields1=f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,f13" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57,f58&ndays=1&iscr=0&secid="
        private val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (StockPick)")
    }
}

/** 分时报文解析：`data.trends[]` 每项是逗号分隔的字符串。 */
object IntradayParser {
    /** trends 一行至少要有 8 段才含均价（时间,开,收,高,低,量,额,均价）。 */
    private const val MIN_CELLS = 8
    private const val IDX_TIME = 0
    private const val IDX_PRICE = 2
    private const val IDX_VOLUME = 5
    private const val IDX_AMOUNT = 6
    private const val IDX_AVG = 7
    private const val MINUTE_LENGTH = 5

    fun parse(body: String, symbol: String): IntradaySeries? {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val data = root["data"] as? JsonObject ?: return null
        val trends = data["trends"] as? JsonArray ?: return null
        val points = trends.mapNotNull { element ->
            val text = (element as? JsonPrimitive)?.content ?: return@mapNotNull null
            parsePoint(text)
        }.sortedBy { it.minute }
        if (points.isEmpty()) return null
        val date = trends.firstOrNull()
            ?.let { (it as? JsonPrimitive)?.content }
            ?.substringBefore(' ')
            .orEmpty()
        return IntradaySeries(
            symbol = symbol,
            tradeDate = date,
            prevClose = (data["preClose"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0,
            points = points,
            fetchedAt = System.currentTimeMillis(),
        )
    }

    private fun parsePoint(text: String): IntradayPoint? {
        val cells = text.split(',')
        if (cells.size < MIN_CELLS) return null
        val minute = cells[IDX_TIME].substringAfter(' ', "").takeIf { it.length == MINUTE_LENGTH } ?: return null
        val price = cells[IDX_PRICE].toDoubleOrNull() ?: return null
        if (price <= 0.0) return null
        return IntradayPoint(
            minute = minute,
            price = price,
            avgPrice = cells[IDX_AVG].toDoubleOrNull() ?: price,
            volumeLots = cells[IDX_VOLUME].toDoubleOrNull()?.toLong() ?: 0L,
            amount = cells[IDX_AMOUNT].toDoubleOrNull() ?: 0.0,
        )
    }
}