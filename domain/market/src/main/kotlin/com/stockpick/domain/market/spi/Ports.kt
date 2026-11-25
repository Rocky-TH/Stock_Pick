package com.stockpick.domain.market.spi

import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.model.SourceHealth

/** 数据源 SPI：适配器只负责"取数 + 归一"，不参与选源决策。 */
interface MarketDataSource {
    val descriptor: SourceDescriptor

    /**
     * 凭证/配置是否就绪。默认 true；需要登录态的源（如雪球）返回 false 时
     * 路由器直接剔除，不参与打分，避免把"未配置"记成"平台故障"。
     */
    val isReady: Boolean get() = true

    suspend fun snapshot(codes: List<String>): Outcome<List<Quote>>
}

/** HTTP 响应原文：延迟由传输层测量，避免适配器自己算错。 */
data class RawResponse(
    val body: String,
    val httpStatus: Int,
    val elapsedMs: Long,
)

/**
 * 传输层抽象。适配器只依赖它，测试可替换为固定报文桩，
 * 从而做到接口级 UT 完全不联网。
 */
interface QuoteTransport {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): Outcome<RawResponse>
}

/** 健康数据持久化端口，实现放 data 层。 */
interface SourceHealthStore {
    suspend fun load(): List<SourceHealth>

    suspend fun save(health: Collection<SourceHealth>): Outcome<Unit>
}
