package com.stockpick.app.tail

import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.strategy.tail.TailFacts

/**
 * 档案 → 判定快照的唯一映射点。
 *
 * 扫描（[TailRunner]）和次日处置（`TailExitWorker`）都要把同一份 [StockProfile] 转成 [TailFacts]，
 * 两边各写一份字段搬运，迟早会漏掉新加的字段（今开就是这样才补进来的）。所以这里只留一处。
 */
internal fun factsOf(profile: StockProfile?, ratio: Double? = null): TailFacts {
    if (profile == null) return TailFacts(aboveAvgRatio = ratio)
    return TailFacts(
        last = profile.price,
        prevClose = profile.prevClose,
        changePct = profile.changePct,
        turnoverRate = profile.turnoverRate,
        volRatio = profile.volumeRatio,
        floatCapYi = profile.floatMarketCap / YI,
        amountYi = profile.amountYi,
        high = profile.high,
        low = profile.low,
        aboveAvgRatio = ratio,
        open = profile.open,
    )
}

private const val YI = 100_000_000.0
