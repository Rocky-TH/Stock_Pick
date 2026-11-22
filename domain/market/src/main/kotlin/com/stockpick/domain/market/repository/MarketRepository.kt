package com.stockpick.domain.market.repository

import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import kotlinx.coroutines.flow.Flow

/** 一次取数的结果，带上真实提供数据的源，便于 UI 标注"当前数据源"。 */
data class QuoteBatch(
    val requestedCodes: List<String>,
    val quotes: List<Quote>,
    val sourceId: String,
    val latencyMs: Long,
    val attempts: Int,
)

/** 选源切换事件。任何切换都必须发事件，禁止静默降级。 */
data class SourceChangeEvent(
    val sourceId: String,
    val previousSourceId: String?,
    val reason: ChangeReason,
    val atEpochMs: Long,
)

enum class ChangeReason { BOOTSTRAP, FAILOVER, RECOVERED, SCORE_REORDER }

/**
 * 行情上层唯一入口。UI / 评分引擎只依赖本接口，不感知具体平台。
 */
interface MarketRepository {
    val sourceEvents: Flow<SourceChangeEvent>

    suspend fun quotes(codes: List<String>): Outcome<QuoteBatch>

    fun currentSourceId(): String?
}
