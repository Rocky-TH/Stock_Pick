package com.stockpick.domain.manage.model

import com.stockpick.core.model.CodePlaceholders
import com.stockpick.core.model.SourceProtocol

/** 选源模式：自动打分排序，或用户钉死一个源（失败仍可降级）。 */
enum class SourceMode { AUTO, MANUAL }

/**
 * 用户自定义数据源：URL 模板 + 报文协议。
 *
 * JSON 协议不要求用户写解析规则，改为按常见字段别名自动识别（code/symbol/f12、price/last/current…），
 * 覆盖大多数公开行情接口；识别不了的私有结构属于后续里程碑。
 */
data class CustomSourceSpec(
    val id: String,
    val displayName: String,
    val urlTemplate: String,
    val priorScore: Double = DEFAULT_PRIOR,
    val protocol: SourceProtocol = SourceProtocol.TENCENT_TEXT,
) {
    init {
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(displayName.length <= MAX_NAME_LENGTH) { "displayName too long" }
        require(urlTemplate.startsWith("https://")) { "only https endpoints are allowed" }
        require(PLACEHOLDERS.any(urlTemplate::contains)) { "urlTemplate must contain a {code} placeholder" }
        require(priorScore in PRIOR_FLOOR..PRIOR_CEIL) { "priorScore must be in 0..100" }
    }

    companion object {
        /** 腾讯风格：`sh600519,sz000001`。 */
        const val CODE_PLACEHOLDER = CodePlaceholders.TENCENT

        /** 东财风格：`1.600519,0.000001`。 */
        const val SECID_PLACEHOLDER = CodePlaceholders.SECID

        /** 雪球风格：`SH600519,SZ000001`。 */
        const val XQ_PLACEHOLDER = CodePlaceholders.XQ

        /** 模板至少要含一个占位符，否则无法按代码取数。 */
        val PLACEHOLDERS: Set<String> = CodePlaceholders.ALL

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
    /**
     * 是否把这批股票的本地数据（分时、明细）留在库里。
     *
     * 默认 true：升级后行为不变。关掉后定时同步不再为这个池抓分时，
     * 库里已有的分时也会被清掉——适合「只是拿来看看、不想占空间」的池。
     */
    val keepLocalData: Boolean = true,
    /**
     * 这个池绑定的策略 id：空表示**跟随全局**（按管理页各类的启用状态跑）。
     *
     * 绑定后该池只按这几条策略跑：同类的其他策略即使全局启用，也不参与这个池的评分与信号。
     * 这样「龙头池用放量突破 + 短线快打」「低吸池用回踩买入」可以各跑各的，互不干扰。
     */
    val strategyIds: List<String> = emptyList(),
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(name.isNotBlank()) { "name must not be blank" }
        require(name.length <= NAME_LIMIT) { "name too long" }
        require(builtIn || kind == PoolKind.CUSTOM) { "non built-in pool must declare CUSTOM kind" }
        require(strategyIds.size <= BIND_LIMIT) { "strategyIds too many" }
    }

    /** 有没有绑定策略：false 表示这个池跟随全局启用状态。 */
    val bound: Boolean get() = strategyIds.isNotEmpty()

    companion object {
        const val NAME_LIMIT = 20

        /** 单池最多绑 8 条：五类各一条已够用，再多是没想清楚要跑什么。 */
        const val BIND_LIMIT = 8
    }
}

/**
 * 策略类别：盘中五类（选股、条件筛选、打分、买入、卖出）+ 独立战法（尾盘）。
 *
 * [TAIL] 是「独立战法」而不是第六类盘中口径：它自带扫描时点（14:35 起分批买入）与
 * 次日处置窗口（9:30~10:00），参数塞进五类任何一类都会污染「每类取第一条启用项」的合并语义。
 * 所以它只在策略管理里作为一条可启用、可绑定股票池的条目出现，`StrategyRulesBuilder.from()`
 * 不读它，`hintSpecs()` 也不给它出逐条判定。
 */
enum class StrategyCategory(val label: String) {
    PICK("选股策略"),
    FILTER("条件筛选"),
    SCORE("打分策略"),
    BUY("买入策略"),
    SELL("卖出策略"),
    TAIL("尾盘战法");

    /** 是否参与盘中五类合并（选股 → 筛选 → 打分 → 买入/卖出）。 */
    val inCombined: Boolean get() = this != TAIL
}

/** 策略条目：参数用字符串键值保存，具体引擎在 M3 之后接管解释。 */
data class StrategyItem(
    val id: String,
    val category: StrategyCategory,
    val name: String,
    val enabled: Boolean = true,
    val params: Map<String, String> = emptyMap(),
    val builtIn: Boolean = false,
    /**
     * 适用股票：空表示**全局**（所有股票都用它）；非空表示只对这几只股票生效。
     *
     * 这是 M35「不同股票支持单独的策略或参数」的落点：同一类别里，
     * 某只股票若有专属策略，就只按专属的跑（参数各是各的），其他股票仍按全局跑。
     * 代码规范化为 `002281.SZ` 形式。
     */
    val symbols: List<String> = emptyList(),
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

/** 管理域全量快照：一次读、一次写，避免三个文件各写一半。持仓也放这里，卖出规则才有真实成本。 */
data class ManageSnapshot(
    val source: SourceSettings = SourceSettings(),
    val pools: List<StockPool> = emptyList(),
    val strategies: List<StrategyItem> = emptyList(),
    val holdings: List<Holding> = emptyList(),
)

