package com.stockpick.data.market.adapter.custom

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.data.market.adapter.tencent.TencentParser
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.data.market.codec.SymbolRef
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.QuoteTransport
import java.time.Instant

/**
 * 用户自定义源：URL 模板里的 `{code}` 会替换成腾讯风格代码列表（如 `sh600519,sz000001`），
 * 响应必须是与 `qt.gtimg.cn` 一致的文本协议。
 *
 * 首版只支持这一种协议：自定义源的价值是"换通道/加代理"，不是"支持任意 JSON 结构"，
 * 后者需要给用户配解析规则，属于后续里程碑。
 */
class CustomTemplateSource(
    private val transport: QuoteTransport,
    override val descriptor: SourceDescriptor,
    private val urlTemplate: String,
    private val now: () -> Instant = Instant::now,
) : MarketDataSource {

    override suspend fun snapshot(codes: List<String>): Outcome<List<Quote>> {
        val refs = try {
            codes.map(CodeCodec::parse)
        } catch (error: IllegalArgumentException) {
            return Outcome.Failure(AppError.InvalidConfig("codes", error.message.orEmpty()))
        }
        if (refs.isEmpty()) return Outcome.Failure(AppError.InvalidConfig("codes", "empty"))
        if (!urlTemplate.contains(PLACEHOLDER)) {
            return Outcome.Failure(AppError.InvalidConfig("urlTemplate", "缺少 $PLACEHOLDER 占位符"))
        }
        val url = urlTemplate.replace(PLACEHOLDER, joinCodes(refs))
        return when (val result = transport.get(url)) {
            is Outcome.Failure -> result
            is Outcome.Success -> TencentParser.parse(result.data.body, refs, now())
        }
    }

    private fun joinCodes(refs: List<SymbolRef>): String = refs.joinToString(",") { CodeCodec.toTencent(it) }

    companion object {
        const val PLACEHOLDER = "{code}"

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
