package com.stockpick.app.manage

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.PoolCandidate
import com.stockpick.domain.market.spi.QuoteTransport
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 在线代码检索：本地全市场清单没命中时补一刀，避免"库里缺这只票就永远搜不到"。
 *
 * 走东财 suggest 接口（返回代码、名称与拼音首字母），所以还能按拼音首字母搜，
 * 例如 `gxkj` → 光迅科技。只做检索，不落库；勾选后照常写进股票池。
 */
internal class SymbolLookup(private val transport: QuoteTransport) {

    suspend fun search(keyword: String): List<PoolCandidate> {
        val text = keyword.trim()
        if (text.isEmpty()) return emptyList()
        val body = when (val outcome = runCatching { transport.get(buildUrl(text), HEADERS) }.getOrNull()) {
            is Outcome.Success -> outcome.data.body
            else -> return emptyList()
        }
        return parse(body)
    }

    private fun buildUrl(keyword: String): String =
        "$ENDPOINT?input=${URLEncoder.encode(keyword, "UTF-8").replace("+", "%20")}" +
            "&type=$TYPE&token=$TOKEN&count=$COUNT"

    /** 只收 A 股：`Classify` 为 `AStock` 且代码是 6 位数字。 */
    private fun parse(body: String): List<PoolCandidate> {
        val data = runCatching {
            JSONObject(body).optJSONObject(TABLE)?.optJSONArray("Data")
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<PoolCandidate>(data.length())
        for (index in 0 until data.length()) {
            val node = data.optJSONObject(index) ?: continue
            toCandidate(node)?.let(out::add)
        }
        return out
    }

    private fun toCandidate(node: JSONObject): PoolCandidate? {
        val code = node.optString("Code").trim()
        if (code.length != CODE_LENGTH || !code.all(Char::isDigit)) return null
        if (node.optString("Classify") != A_STOCK) return null
        val name = node.optString("Name").trim()
        if (name.isEmpty()) return null
        val symbol = if (node.optString("MktNum") == MARKET_SH) "$code.SH" else "$code.SZ"
        return PoolCandidate(symbol = symbol, name = name, remote = true)
    }

    private companion object {
        const val ENDPOINT = "https://searchapi.eastmoney.com/api/suggest/get"
        const val TABLE = "QuotationCodeTable"
        const val A_STOCK = "AStock"
        const val MARKET_SH = "1"
        const val CODE_LENGTH = 6
        const val TYPE = "14"
        const val COUNT = "20"
        const val TOKEN = "D43BF722C8E33BDC906FB84D85E326E8"
        val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (StockPick)")
    }
}
