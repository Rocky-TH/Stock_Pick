package com.stockpick.data.market.kline

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.spi.KlineSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * 新浪历史日线：`money.finance.sina.com.cn/quotes_service/api/json_v2.php/CN_MarketData.getKLineData`。
 *
 * 报文是一个 JSON 数组，每项 `{day, open, high, low, close, volume}`：
 * 没有名称、没有成交额，成交量按「股」报（不是手），所以统一折算成「手」，
 * 成交额沿用 [parseRow] 的「收盘 × 手数 × 100」估算，供成交额条件使用。
 *
 * 它作为源链的第三环存在：腾讯被 WAF 拦、东财限流时，这条通道仍能取到日线。
 */
class SinaKlineSource(private val transport: QuoteTransport) : KlineSource {
    override suspend fun daily(code: String, limit: Int, refresh: Boolean): Outcome<KlineSeries> {
        val ref = runCatching { CodeCodec.parse(code) }.getOrElse {
            return Outcome.Failure(AppError.InvalidConfig("code", "非法代码：$code"))
        }
        val symbol = CodeCodec.toTencent(ref)
        val url = "$BASE_URL?symbol=$symbol&scale=$SCALE_DAY&ma=no&datalen=$limit"
        return when (val response = transport.get(url, HEADERS)) {
            is Outcome.Failure -> response
            is Outcome.Success -> KlineParser.parse(code, response.data.body) { body -> parseSina(body) }
        }
    }

    companion object {
        private const val BASE_URL =
            "https://money.finance.sina.com.cn/quotes_service/api/json_v2.php/CN_MarketData.getKLineData"

        /** `scale=240` 即日线。 */
        private const val SCALE_DAY = 240
        private val HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (StockPick)",
            "Referer" to "https://finance.sina.com.cn",
        )

        private const val MIN_FIELDS = 6
        private const val F_OPEN = 1
        private const val F_CLOSE = 2
        private const val F_HIGH = 3
        private const val F_LOW = 4
        private const val F_VOLUME = 5

        /** 新浪列序：日期、开、收、高、低、量（股）；无成交额，用成交量列占位以便估算。 */
        internal val COLUMNS = KlineColumns(
            minFields = MIN_FIELDS,
            open = F_OPEN,
            close = F_CLOSE,
            high = F_HIGH,
            low = F_LOW,
            volume = F_VOLUME,
            amount = F_VOLUME,
            volumeInShares = true,
        )

        /** 数组元素转成通用 CSV 行，交给 [parseRow] 统一解析。 */
        internal fun parseSina(body: String): ParsedKlines? {
            val rows = runCatching {
                Json.parseToJsonElement(body) as? JsonArray ?: return@runCatching null
            }.getOrNull() ?: return null
            val lines = rows.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                fun field(key: String): String? = (obj[key] as? JsonPrimitive)?.content
                val day = field("day") ?: return@mapNotNull null
                val open = field("open") ?: return@mapNotNull null
                val high = field("high") ?: return@mapNotNull null
                val low = field("low") ?: return@mapNotNull null
                val close = field("close") ?: return@mapNotNull null
                val volume = field("volume") ?: return@mapNotNull null
                "$day,$open,$close,$high,$low,$volume"
            }
            return ParsedKlines(null, lines) { line -> parseRow(line, COLUMNS) }
        }
    }
}