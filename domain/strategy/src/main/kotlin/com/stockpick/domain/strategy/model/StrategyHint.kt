package com.stockpick.domain.strategy.model

/**
 * 提示来自哪一类策略；[label] 直接用于界面，不再让 UI 自己 switch。
 */
enum class HintKind(val label: String) {
    PICK("选股"),
    FILTER("筛选"),
    SCORE("打分"),
    BUY("买入"),
    SELL("卖出"),
}

/**
 * 一条「生效策略」对某只票的独立判定。
 *
 * 引擎合并规则只取每类第一条启用策略，给不出「哪条策略说了什么」；
 * 这里把每条启用策略各判一次，[verdict] 是一句话结论，[detail] 是未命中理由或执行口径。
 */
data class StrategyHint(
    val id: String,
    val name: String,
    val kind: HintKind,
    val verdict: String,
    val detail: String? = null,
    /** 是否算「正向命中」：选股/筛选/买入通过、卖出触发、打分有分都算。 */
    val hit: Boolean = false,
)

/**
 * 引擎需要的「一条策略」：类别 + 参数。
 *
 * 刻意不用 manage 域的 StrategyItem，领域层不认识管理页的实体，
 * 也方便单测直接构造。
 */
data class RuleSpec(
    val id: String,
    val name: String,
    val kind: HintKind,
    val params: Map<String, String>,
    val enabled: Boolean = true,
)