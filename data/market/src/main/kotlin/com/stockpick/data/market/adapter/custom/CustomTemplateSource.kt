package com.stockpick.data.market.adapter.custom

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.CodePlaceholders
import com.stockpick.core.model.Quote
import com.stockpick.core.model.SourceProtocol
import com.stockpick.data.market.adapter.tencent.TencentParser
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.data.market.codec.SymbolRef
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.QuoteTransport
import java.time.Instant

/**
 * 用户自定义源：URL 模板里的 `{code}` 会替换成腾讯风格代码列表（如 `sh600519,sz000001`）。
 *
 * 报文按 [protocol] 解析：
 * - [SourceProtocol.TENCENT_TEXT]：与 `qt.gtimg.cn` 一致的文本协议；
 * - [SourceProtocol.JSON_ALIAS]：按常见字段别名自动识别（见 [JsonAliasParser]）。
 *
 * 两种协议都要求"一次请求取多只"，因此模板里的占位符会被替换成逗号分隔的代码列表。
 */
class CustomTemplateSource(
    private val transport: QuoteTransport,
    override val descriptor: SourceDescriptor,
    private val urlTemplate: String,
    private val protocol: SourceProtocol = SourceProtocol.TENCENT_TEXT,
    private val now: () -> Instant = Instant::now,
) : MarketDataSource {

    override suspend fun snapshot(codes: List<String>): Outcome<List<Quote>> {
        val refs = try {
            codes.map(CodeCodec::parse)
        } catch (error: IllegalArgumentException) {
            return Outcome.Failure(AppError.InvalidConfig("codes", error.message.orEmpty()))
        }
        if (refs.isEmpty()) return Outcome.Failure(AppError.InvalidConfig("codes", "empty"))
        if (!CodePlaceholders.ALL.any(urlTemplate::contains)) {
            return Outcome.Failure(AppError.InvalidConfig("urlTemplate", "缺少代码占位符（{code}/{secid}/{xqcode}）"))
        }
        val url = expand(urlTemplate, refs)
        return when (val result = transport.get(url)) {
            is Outcome.Failure -> result
            is Outcome.Success -> when (protocol) {
                SourceProtocol.TENCENT_TEXT -> TencentParser.parse(result.data.body, refs, now())
                SourceProtocol.JSON_ALIAS -> JsonAliasParser.parse(result.data.body, refs, now())
            }
        }
    }

    /** 三种占位符按各自的平台编码替换，模板里可以只用其中一种。 */
    private fun expand(template: String, refs: List<SymbolRef>): String =
        CodePlaceholders.ALL.fold(template) { url, holder ->
        if (url.contains(holder)) url.replace(holder, joinCodes(refs, holder)) else url
    }

    private fun joinCodes(refs: List<SymbolRef>, holder: String): String = refs.joinToString(",") { ref ->
        when (holder) {
            CodePlaceholders.SECID -> CodeCodec.toEastmoney(ref)
            CodePlaceholders.XQ -> CodeCodec.toXueqiu(ref)
            else -> CodeCodec.toTencent(ref)
        }
    }

    companion object {
        const val PLACEHOLDER = CodePlaceholders.TENCENT

        /** 装配层用：把用户配置换成描述符，能力与限流按首版固定值。 */
        fun descriptorOf(id: String, displayName: String, priorScore: Double): SourceDescriptor = SourceDescriptor(
            id = id,
            displayName = displayName,
            capabilities = setOf(Capability.SNAPSHOT, Capability.BATCH),
            maxPerRequest = MAX_CODES,
            expectedLatencyMs = EXPECTED_LATENCY_MS,
            quotaPerMinute = QUOTA_PER_MINUTE,
            priorScore = priorScore,
        )

        private const val MAX_CODES = 50
        private const val EXPECTED_LATENCY_MS = 400
        private const val QUOTA_PER_MINUTE = 30
    }
}
