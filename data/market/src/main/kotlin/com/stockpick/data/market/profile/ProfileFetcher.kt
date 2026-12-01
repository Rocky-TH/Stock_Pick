package com.stockpick.data.market.profile

import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.model.StockProfile

/** 档案的联网来源，抽成接口便于单测替换成假抓取器。 */
interface ProfileFetcher {
    suspend fun fetch(
        codes: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Outcome<List<StockProfile>>
}
