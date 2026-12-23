package com.stockpick.domain.market.paging

/**
 * 行情列表分批取数的口径。
 *
 * 报价接口一次最多 50 个代码（[com.stockpick.domain.market.router.RouterConfig.maxCodesPerRequest]），
 * 而「全部 A 股」有五千多只，一次全取会打爆通道。这里把「一批多大、先取多少、下一批取哪段」
 * 做成纯计算，界面只按结果发请求，便于单测覆盖边界。
 */
object QuotePagingPolicy {
    /** 单批上限，与路由器 maxCodesPerRequest 对齐。 */
    const val PAGE = 50

    /** 大范围（全部 A 股）首屏先铺几批，之后滚动到哪加载到哪。 */
    const val INITIAL_PAGES = 4

    /** 超过这个数量按「大范围」处理：首屏只取 [INITIAL_PAGES] 批，刷新窗口也收窄。 */
    const val BIG_THRESHOLD = 120

    /** 大范围下每轮只刷新已加载的前这么多只，避免 5 秒一次的全量请求风暴。 */
    const val BIG_REFRESH_CAP = 200

    /** 按 [size] 切批；空清单返回空列表，不补空批。 */
    fun chunks(codes: List<String>, size: Int = PAGE): List<List<String>> {
        require(size > 0) { "size must be positive" }
        return if (codes.isEmpty()) emptyList() else codes.chunked(size)
    }

    /** 是否按大范围处理（全部 A 股这种规模）。 */
    fun isBig(total: Int): Boolean = total > BIG_THRESHOLD

    /** 首屏一次取多少只：小范围全取，大范围只取 [pages] 批。 */
    fun initialCount(total: Int, page: Int = PAGE, pages: Int = INITIAL_PAGES): Int {
        require(page > 0) { "page must be positive" }
        require(pages >= 0) { "pages must not be negative" }
        val window = page * pages
        return if (total <= window) total.coerceAtLeast(0) else window
    }

    /**
     * 下一批的闭区间；已经没有可取的返回 null。
     * [loaded] 超过总数时按已取完处理，不让界面卡在「无限加载」。
     */
    fun nextWindow(loaded: Int, total: Int, page: Int = PAGE): IntRange? {
        require(page > 0) { "page must be positive" }
        val from = loaded.coerceIn(0, total.coerceAtLeast(0))
        if (from >= total) return null
        return from until minOf(from + page, total)
    }

    /** 每轮刷新覆盖多少只：大范围只刷前 [BIG_REFRESH_CAP] 只，小范围全刷。 */
    fun refreshWindow(loaded: Int, total: Int, cap: Int = BIG_REFRESH_CAP): Int =
        if (isBig(total)) loaded.coerceIn(0, cap) else loaded.coerceAtLeast(0)
}
