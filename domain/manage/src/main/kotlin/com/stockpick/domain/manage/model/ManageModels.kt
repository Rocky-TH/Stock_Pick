package com.stockpick.domain.manage.model

/** 选源模式：自动打分排序，或用户钉死一个源（失败仍可降级）。 */
enum class SourceMode { AUTO, MANUAL }

/**
 * 用户自定义数据源：只有 URL 模板可配，报文格式固定按腾讯文本协议解析。
 * 这样"添加数据源"不会把解析器复杂度转嫁给用户，也避免任意 JSON 结构带来的维护成本。
 */
data class CustomSourceSpec(
    val id: String,
    val displayName: String,
    val urlTemplate: String,
    val priorScore: Double = DEFAULT_PRIOR,
) {
    init {
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(displayName.length <= MAX_NAME_LENGTH) { "displayName too long" }
        require(urlTemplate.startsWith("https://")) { "only https endpoints are allowed" }
        require(urlTemplate.contains(CODE_PLACEHOLDER)) { "urlTemplate must contain $CODE_PLACEHOLDER" }
        require(priorScore in PRIOR_FLOOR..PRIOR_CEIL) { "priorScore must be in 0..100" }
    }

    companion object {
        const val CODE_PLACEHOLDER = "{code}"
        const val DEFAULT_PRIOR = 50.0
        const val MAX_NAME_LENGTH = 20
        private const val PRIOR_FLOOR = 0.0
        private const val PRIOR_CEIL = 100.0

        /** 自定义源 ID 前缀，防止与内置源 ID 撞车。 */
        const val ID_PREFIX = "custom-"
    }
}

/** 数据源管理的当前配置：模式 + 钉选 + 禁用集合 + 自定义源。 */
data class SourceSettings(
    val mode: SourceMode = SourceMode.AUTO,
    val pinnedSourceId: String? = null,
    val disabledSourceIds: Set<String> = emptySet(),
    val customSources: List<CustomSourceSpec> = emptyList(),
)

/** 股票池类型：两个内置范围池 + 自选池。 */
enum class PoolKind {
    ALL_A,
    SZ_ONLY,
    CUSTOM,
}

/** 股票池。内置范围池不带代码，自选池带代码列表（规范化为 `600519.SH` 形式）。 */
data class StockPool(
    val id: String,
    val name: String,
    val kind: PoolKind,
    val symbols: List<String> = emptyList(),
    val builtIn: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(name.isNotBlank()) { "name must not be blank" }
        require(name.length <= NAME_LIMIT) { "name too long" }
        require(builtIn || kind == PoolKind.CUSTOM) { "non built-in pool must declare CUSTOM kind" }
    }

    companion object {
        const val NAME_LIMIT = 20
    }
}

/** 策略四大类：选股、打分、买入、卖出。 */
enum class StrategyCategory(val label: String) {
    PICK("选股策略"),
    SCORE("打分策略"),
    BUY("买入策略"),
    SELL("卖出策略"),
}

/** 策略条目：参数用字符串键值保存，具体引擎在 M3 之后接管解释。 */
data class StrategyItem(
    val id: String,
    val category: StrategyCategory,
    val name: String,
    val enabled: Boolean = true,
    val params: Map<String, String> = emptyMap(),
    val builtIn: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(name.isNotBlank()) { "name must not be blank" }
        require(name.length <= NAME_LIMIT) { "name too long" }
    }

    companion object {
        const val NAME_LIMIT = 20
    }
}

/** 管理域全量快照：一次读、一次写，避免三个文件各写一半。 */
data class ManageSnapshot(
    val source: SourceSettings = SourceSettings(),
    val pools: List<StockPool> = emptyList(),
    val strategies: List<StrategyItem> = emptyList(),
)

