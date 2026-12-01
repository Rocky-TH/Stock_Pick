package com.stockpick.domain.strategy.model

/** 交易数据缓存统计：页面与运行摘要都用它，避免 UI 自己去数文件。 */
data class CacheStats(
    val entries: Int = 0,
    val lastDate: String? = null,
    val bytes: Long = 0,
    val hits: Int = 0,
    val misses: Int = 0,
)
