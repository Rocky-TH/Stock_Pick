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
     * 取档案。[codes] 通常是一次全市场清单；[force] 忽略本地库强制全量重抓。
     * [freshWithinMs] 只对非强制调用生效：库内 `updatedAt` 在窗口内的行视为新鲜、不联网，
     * 定时同步用它做「已有数据不反复请求」；默认 `Long.MAX_VALUE` 表示库里有的都算新鲜。
     * [onProgress] 回传 (已处理, 总数)，供 UI 显示进度。
     */
    @Suppress("LongParameterList") // 四个参数分别控范围、是否强制、新鲜窗口与进度回调，合并没有语义收益
    suspend fun snapshot(
        codes: List<String>,
        force: Boolean = false,
        freshWithinMs: Long = Long.MAX_VALUE,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Outcome<ProfileSnapshot>

    suspend fun stats(): ProfileStats

    /**
     * 只读本地库：按代码点查档案，**不联网、不补抓**。
     *
     * 条件筛选要用换手率 / PE / PB，但这些字段不在日线里；策略跑批时不能因为缺几行档案
     * 就顺手发几百个请求，所以单独开一个纯读接口，缺失的代码不出现在返回里。
     */
    suspend fun cached(codes: List<String>): Map<String, com.stockpick.domain.market.model.StockProfile> =
        emptyMap()

    suspend fun clear()
}
