package com.stockpick.app.strategy

import com.stockpick.domain.strategy.model.StrategyResult

/**
 * 整池跑时结果上千条，每条都挂着 60 根 K 线会吃掉几十 MB 内存
 * （实机在 865/5565 处正是这样崩的）。这里只保留前 [StrategyRunner.DETAIL_BARS_KEEP] 条
 * 与全部入选股的 K 线，其余在详情页按需回缓存取。
 */
internal fun List<StrategyResult>.stripStrategyBars(): List<StrategyResult> =
    if (size <= StrategyRunner.DETAIL_BARS_MAX) {
        this
    } else {
        mapIndexed { index, result ->
            if (index < StrategyRunner.DETAIL_BARS_KEEP || result.passed) {
                result
            } else {
                result.copy(bars = emptyList())
            }
        }
    }
