package com.stockpick.domain.market.spi

import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.model.ProfileSnapshot
import com.stockpick.domain.market.model.ProfileStats

/**
 * 个股行情档案来源：给定代码清单，返回价格、总/流通市值与行业。
 *
 * 股票池添加股票时的「价格 / 市值 / 行业」条件都靠它；
 * 实现放在 `:data:*`（东财批量报价 + 本地缓存），管理域只依赖这个接口。
 */
interface StockProfileSource {
    /**
     * 取档案。[codes] 通常是一次全市场清单；[force] 忽略缓存强制重抓。
     * [onProgress] 回传 (已处理, 总数)，供 UI 显示进度。
     */
    suspend fun snapshot(
        codes: List<String>,
        force: Boolean = false,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Outcome<ProfileSnapshot>

    suspend fun stats(): ProfileStats

    suspend fun clear()
}
