package com.stockpick.domain.market.model

/**
 * 一个股票池在同步口径下的样子：池里的代码 + 是否保留本地数据。
 *
 * 放在 domain 里是为了让「哪些池要抓分时、哪些要清」这件事能纯函数单测，
 * 而不是散在定时同步的协程里靠人眼读。
 */
data class PoolScope(
    val id: String,
    val name: String,
    val symbols: List<String>,
    val keepLocalData: Boolean,
)

/**
 * 定时同步的分时口径。
 *
 * 规则只有一条：**只有「保留本地数据」的池才抓分时**。
 * 关掉的池，其代码如果没被任何保留池覆盖，已有分时会在本轮被清掉——
 * 用户在池上关开关，库里的数据就该跟着退场。
 */
object SyncScope {
    data class Plan(
        /** 本轮要补的分时代码，按池顺序、去重、截到上限。 */
        val intradayCodes: List<String>,
        /** 本轮要清掉分时的代码（只来自已关闭的池，且不被任何保留池覆盖）。 */
        val purgeCodes: List<String>,
        /** 参与分时同步的池数。 */
        val keptPools: Int,
        /** 因开关关闭被排除的池数。 */
        val droppedPools: Int,
    )

    fun plan(pools: List<PoolScope>, maxIntraday: Int): Plan {
        val kept = pools.filter { it.keepLocalData }
        val keptCodes = kept.flatMap { it.symbols }.toSet()
        val purge = pools.filterNot { it.keepLocalData }
            .flatMap { it.symbols }
            .distinct()
            .filterNot { it in keptCodes }
        return Plan(
            intradayCodes = kept.flatMap { it.symbols }.distinct().take(maxIntraday),
            purgeCodes = purge,
            keptPools = kept.size,
            droppedPools = pools.size - kept.size,
        )
    }
}