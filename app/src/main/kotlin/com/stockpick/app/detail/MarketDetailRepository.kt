package com.stockpick.app.detail

import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.IntradaySource
import com.stockpick.domain.market.spi.NorthboundSource
import com.stockpick.domain.market.spi.StockProfileSource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import javax.inject.Inject
import javax.inject.Singleton

/** 个股详情里除 K 线之外的补充数据：档案明细、当天分时、北向持股。 */
data class DetailExtras(
    val profile: StockProfile? = null,
    val intraday: IntradaySeries? = null,
    val northbound: NorthboundHolding? = null,
)

/**
 * 详情页取数：三条线各自「先库后网」，并行加载，谁失败都不影响其他两块。
 *
 * 档案与北向在库里通常已存在（同步任务会补），分时在盘中才会真正联网。
 */
@Singleton
class MarketDetailRepository @Inject constructor(
    private val profiles: StockProfileSource,
    private val intraday: IntradaySource,
    private val northbound: NorthboundSource,
) {
    suspend fun load(code: String): DetailExtras = coroutineScope {
        val profile = async {
            when (val result = profiles.snapshot(codes = listOf(code))) {
                is Outcome.Success -> result.data.profiles.firstOrNull()
                is Outcome.Failure -> null
            }
        }
        val series = async {
            when (val result = intraday.series(code)) {
                is Outcome.Success -> result.data
                is Outcome.Failure -> null
            }
        }
        val holding = async {
            when (val result = northbound.holdings(listOf(code))) {
                is Outcome.Success -> result.data.holdings.firstOrNull()
                is Outcome.Failure -> null
            }
        }
        DetailExtras(profile.await(), series.await(), holding.await())
    }
}