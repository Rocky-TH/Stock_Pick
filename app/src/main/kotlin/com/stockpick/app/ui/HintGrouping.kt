package com.stockpick.app.ui

import com.stockpick.domain.strategy.model.HintKind

/**
 * 详情页「按策略逐条说明」的分组口径。
 *
 * 引擎合并规则是**每类只取第一条启用策略**，所以同一类下开了两条时，用户看到合并结论会疑惑
 * 「我开的那条到底算不算数」。这里按类别把每条启用策略的判定摆在一起，并标出该类真正被采用的那条，
 * 界面上两处（个股面板、快照弹窗）共用这一套分组，不各写一遍。
 */

/** 一条判定的最小形态：实时结果与落盘快照都先转成它，渲染代码只有一份。 */
internal data class HintLine(
    val name: String,
    val verdict: String,
    val hit: Boolean,
    val detail: String? = null,
)

/** 同一类别下的一组判定：[lines] 保持引擎顺序，第一条即被采用的那条。 */
internal data class HintGroup(val kind: HintKind, val lines: List<HintLine>) {
    val adopted: HintLine? get() = lines.firstOrNull()
    val hitCount: Int get() = lines.count { it.hit }

    /** 组标题：「选股 · 2 条启用 · 采用「放量突破」」；只有一条时不必再说采用谁。 */
    val title: String
        get() = buildString {
            append(kind.label)
            append(" · ")
            append(lines.size)
            append(" 条启用")
            if (lines.size > 1) adopted?.let { append(" · 采用「${it.name}」") }
        }
}

/** 按五类固定顺序分组，空类别不出现：顺序稳定，不随策略被开关而变化。 */
internal fun groupHints(pairs: List<Pair<HintKind, HintLine>>): List<HintGroup> =
    HintKind.entries.mapNotNull { kind ->
        val lines = pairs.filter { it.first == kind }.map { it.second }
        if (lines.isEmpty()) null else HintGroup(kind, lines)
    }
