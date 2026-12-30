package com.stockpick.domain.manage.repository

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.codec.SymbolRules
import com.stockpick.domain.manage.model.CustomSourceSpec
import com.stockpick.domain.manage.model.Holding
import com.stockpick.domain.manage.model.ManageDefaults
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.manage.spi.ManageStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * 管理域统一入口：数据源配置、股票池、策略三块共用一份快照，一次落盘。
 *
 * 写操作一律"先改内存副本 → 落盘成功 → 才替换对外状态"，
 * 避免磁盘失败时 UI 显示已生效、重启后又回滚。
 */
@Suppress("TooManyFunctions") // 三块管理能力集中在一个仓储，拆开反而要共享同一把锁与同一份快照
class ManageRepository(
    private val store: ManageStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var snapshot: ManageSnapshot = ManageDefaults.ordered(ManageDefaults.snapshot())
    private val mutableState = MutableStateFlow(snapshot)

    val state: StateFlow<ManageSnapshot> = mutableState.asStateFlow()

    suspend fun load(): Outcome<ManageSnapshot> = mutex.withLock {
        val loaded = runCatching { store.load() }.getOrNull()
        val merged = ManageDefaults.ordered(ManageDefaults.merge(loaded ?: ManageDefaults.snapshot()))
        snapshot = merged
        mutableState.value = merged
        Outcome.Success(merged)
    }

    suspend fun setSourceMode(mode: SourceMode, pinnedSourceId: String?): Outcome<ManageSnapshot> = commit { current ->
        val pinned = pinnedSourceId?.trim()?.ifBlank { null }
        if (mode == SourceMode.MANUAL) {
            if (pinned == null) return@commit invalid("mode", "手动模式必须指定一个数据源")
            if (pinned in current.source.disabledSourceIds) {
                return@commit invalid("pinnedSourceId", "$pinned 已被禁用，不能钉选")
            }
        }
        val next = current.copy(source = current.source.copy(mode = mode, pinnedSourceId = pinned))
        Outcome.Success(next)
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean): Outcome<ManageSnapshot> = commit { current ->
        val disabled = current.source.disabledSourceIds.toMutableSet()
        if (enabled) disabled.remove(sourceId) else disabled.add(sourceId)
        val totalSources = BUILTIN_SOURCE_IDS.size + current.source.customSources.size
        if (disabled.size >= totalSources) {
            return@commit invalid("disabledSourceIds", "至少要保留一个可用数据源")
        }
        val pinned = current.source.pinnedSourceId?.takeIf { it !in disabled }
        val settings = current.source.copy(disabledSourceIds = disabled, pinnedSourceId = pinned)
        Outcome.Success(current.copy(source = settings))
    }

    suspend fun addCustomSource(spec: CustomSourceSpec): Outcome<ManageSnapshot> = commit { current ->
        if (spec.id in RESERVED_SOURCE_IDS) {
            return@commit invalid("id", "${spec.id} 与内置源冲突")
        }
        if (current.source.customSources.any { it.id == spec.id }) {
            return@commit invalid("id", "数据源 ${spec.id} 已存在")
        }
        val next = current.copy(source = current.source.copy(customSources = current.source.customSources + spec))
        Outcome.Success(next)
    }

    suspend fun removeCustomSource(sourceId: String): Outcome<ManageSnapshot> = commit { current ->
        val remain = current.source.customSources.filterNot { it.id == sourceId }
        val disabled = current.source.disabledSourceIds - sourceId
        val pinned = current.source.pinnedSourceId?.takeIf { it != sourceId }
        val manualWithoutPin = pinned == null && current.source.mode == SourceMode.MANUAL
        val mode = if (manualWithoutPin) SourceMode.AUTO else current.source.mode
        Outcome.Success(
            current.copy(
                source = current.source.copy(
                    customSources = remain,
                    disabledSourceIds = disabled,
                    pinnedSourceId = pinned,
                    mode = mode,
                ),
            ),
        )
    }

    suspend fun createPool(name: String, kind: PoolKind, symbols: String): Outcome<ManageSnapshot> = commit { current ->
        val cleanName = checkedName(name) ?: return@commit invalid("name", "股票池名称需为 1~${StockPool.NAME_LIMIT} 字")
        // 自选池允许先建空池，建完再用「搜索添加」挑票；范围池已取消，kind 只接受 CUSTOM
        val codes = if (kind == PoolKind.CUSTOM && symbols.isBlank()) {
            emptyList()
        } else {
            resolveSymbols(kind, symbols) ?: return@commit invalid("symbols", "股票代码无法解析")
        }
        if (current.pools.any { it.name == cleanName }) return@commit invalid("name", "股票池名称重复")
        val pool = StockPool(id = newId("pool"), name = cleanName, kind = kind, symbols = codes)
        Outcome.Success(current.copy(pools = current.pools + pool))
    }

    suspend fun renamePool(poolId: String, name: String): Outcome<ManageSnapshot> = commit { current ->
        val cleanName = checkedName(name) ?: return@commit invalid("name", "股票池名称需为 1~${StockPool.NAME_LIMIT} 字")
        val target = current.pools.firstOrNull { it.id == poolId } ?: return@commit missing(poolId)
        if (target.builtIn) return@commit invalid("poolId", "内置股票池名称固定，可改自选池")
        if (current.pools.any { it.name == cleanName && it.id != poolId }) {
            return@commit invalid("name", "股票池名称重复")
        }
        val renamed = current.pools.map { if (it.id == poolId) target.copy(name = cleanName) else it }
        Outcome.Success(current.copy(pools = renamed))
    }

    suspend fun deletePool(poolId: String): Outcome<ManageSnapshot> = commit { current ->
        val target = current.pools.firstOrNull { it.id == poolId } ?: return@commit missing(poolId)
        if (target.builtIn) return@commit invalid("poolId", "内置股票池不可删除")
        Outcome.Success(current.copy(pools = current.pools.filterNot { it.id == poolId }))
    }

    suspend fun setPoolSymbols(poolId: String, symbols: String): Outcome<ManageSnapshot> = commit { current ->
        val target = current.pools.firstOrNull { it.id == poolId } ?: return@commit missing(poolId)
        if (target.kind != PoolKind.CUSTOM) {
            return@commit invalid("symbols", "内置范围池由交易所范围决定，不支持手工编辑代码")
        }
        val codes = resolveSymbols(target.kind, symbols) ?: return@commit invalid("symbols", "股票代码无法解析")
        val updated = current.pools.map { if (it.id == poolId) target.copy(symbols = codes) else it }
        Outcome.Success(current.copy(pools = updated))
    }

    /** 股票池「保留本地数据」开关：关掉后定时同步不再为该池抓分时，并清理库里已有的分时。 */
    suspend fun setPoolLocalData(poolId: String, keep: Boolean): Outcome<ManageSnapshot> = commit { current ->
        val target = current.pools.firstOrNull { it.id == poolId } ?: return@commit missing(poolId)
        if (target.keepLocalData == keep) return@commit Outcome.Success(current)
        val updated = current.pools.map { if (it.id == poolId) target.copy(keepLocalData = keep) else it }
        Outcome.Success(current.copy(pools = updated))
    }

    /**
     * 股票池绑定策略：传空列表表示恢复「跟随全局」。
     *
     * 只保留当前存在的策略 id（策略被删掉后绑定要跟着失效，不能留一个指向空气的 id），
     * 去重后按管理页的顺序排，最多 [StockPool.BIND_LIMIT] 条。
     */
    suspend fun setPoolStrategies(
        poolId: String,
        strategyIds: List<String>,
    ): Outcome<ManageSnapshot> = commit { current ->
        val target = current.pools.firstOrNull { it.id == poolId } ?: return@commit missing(poolId)
        val known = current.strategies.map { it.id }.toSet()
        val wanted = strategyIds.toSet()
        // 以管理页的顺序为准：绑定顺序不影响引擎「每类取第一条」，只影响展示
        val picked = current.strategies.map { it.id }.filter { it in wanted && it in known }
        if (picked.size > StockPool.BIND_LIMIT) {
            return@commit invalid("strategyIds", "单个股票池最多绑定 ${StockPool.BIND_LIMIT} 条策略")
        }
        if (picked == target.strategyIds) return@commit Outcome.Success(current)
        val updated = current.pools.map { if (it.id == poolId) target.copy(strategyIds = picked) else it }
        Outcome.Success(current.copy(pools = updated))
    }

    /**
     * 追加成分股（股票池「搜索添加」用）：保留原有成分，按输入顺序去重。
     * 与 [setPoolSymbols] 的区别是只做增量，不覆盖用户已有代码。
     *
     * 认不出的代码（如 ETF 的 5/1 开头）会被跳过；调用方要报「跳过了几只」，
     * 就用 [SymbolRules.normalize] 预先筛一遍再传进来。
     */
    suspend fun addPoolSymbols(poolId: String, symbols: List<String>): Outcome<ManageSnapshot> = commit { current ->
        val target = current.pools.firstOrNull { it.id == poolId } ?: return@commit missing(poolId)
        if (target.kind != PoolKind.CUSTOM) {
            return@commit invalid("symbols", "只有自建股票池可以添加成分股")
        }
        val codes = symbols.mapNotNull { SymbolRules.normalize(it) }.distinct()
        if (codes.isEmpty()) return@commit invalid("symbols", "没有可添加的股票代码")
        val merged = (target.symbols + codes).distinct()
        if (merged.size > POOL_SYMBOL_LIMIT) {
            return@commit invalid(
                "symbols",
                "单个股票池最多 $POOL_SYMBOL_LIMIT 只，当前 ${target.symbols.size} 只，本次待加 ${codes.size} 只",
            )
        }
        val updated = current.pools.map { if (it.id == poolId) target.copy(symbols = merged) else it }
        Outcome.Success(current.copy(pools = updated))
    }

    /**
     * 从自选池里移除单只成分股（池内页的「移除」按钮）。
     *
     * 与 [setPoolSymbols] 的区别是只删一只、其余原样保留：池内页一次点一行，
     * 不该要求调用方把整个列表再拼一遍，也避免并发编辑时把别人刚加的票覆盖掉。
     */
    suspend fun removePoolSymbol(poolId: String, symbol: String): Outcome<ManageSnapshot> = commit { current ->
        val target = current.pools.firstOrNull { it.id == poolId } ?: return@commit missing(poolId)
        if (target.kind != PoolKind.CUSTOM) {
            return@commit invalid("symbols", "只有自建股票池可以移除成分股")
        }
        val code = SymbolRules.normalize(symbol) ?: return@commit invalid("symbol", "股票代码无法解析：$symbol")
        if (code !in target.symbols) return@commit Outcome.Success(current)
        val updated = current.pools.map { if (it.id == poolId) target.copy(symbols = target.symbols - code) else it }
        Outcome.Success(current.copy(pools = updated))
    }

    /** 新建策略。[symbols] 为适用股票代码（空＝对所有股票生效）。 */
    @Suppress("LongParameterList") // 类别、名称、参数、适用范围四件事各自独立，压缩成一个对象反而要多定义一个类
    suspend fun createStrategy(
        category: StrategyCategory,
        name: String,
        params: Map<String, String>,
        symbols: List<String> = emptyList(),
    ): Outcome<ManageSnapshot> = commit { current ->
        val cleanName = checkedName(name) ?: return@commit invalid("name", "策略名称需为 1~${StrategyItem.NAME_LIMIT} 字")
        if (current.strategies.any { it.category == category && it.name == cleanName }) {
            return@commit invalid("name", "同类策略名称重复")
        }
        val item = StrategyItem(
            id = newId("stg"),
            category = category,
            name = cleanName,
            params = cleanParams(params),
            symbols = cleanSymbols(symbols),
        )
        Outcome.Success(current.copy(strategies = current.strategies + item))
    }

    @Suppress("LongParameterList") // id + 名称 + 参数 + 适用范围：与 createStrategy 对称的四件事
    suspend fun updateStrategy(
        strategyId: String,
        name: String,
        params: Map<String, String>,
        symbols: List<String> = emptyList(),
    ): Outcome<ManageSnapshot> = commit { current ->
        val target = current.strategies.firstOrNull { it.id == strategyId } ?: return@commit missing(strategyId)
        val cleanName = checkedName(name) ?: return@commit invalid("name", "策略名称需为 1~${StrategyItem.NAME_LIMIT} 字")
        val updated = target.copy(
            name = cleanName,
            params = cleanParams(params),
            symbols = cleanSymbols(symbols),
        )
        Outcome.Success(current.copy(strategies = current.strategies.map { if (it.id == strategyId) updated else it }))
    }

    /**
     * 适用股票规范化：去空白、去重、统一 `600000.SH` 形式，最多 [MAX_SCOPE] 只。
     *
     * 只做形状校验（6 位数字 + 交易所后缀）：股票池里的代码本来就是这个形状，
     * 用户手填时最常见的错是漏了后缀或多打了空格，纠正比拒绝更好用。
     */
    private fun cleanSymbols(symbols: List<String>): List<String> = symbols
        .map { it.trim().uppercase() }
        .filter { SYMBOL_PATTERN.matches(it) }
        .distinct()
        .take(MAX_SCOPE)

    suspend fun setStrategyEnabled(strategyId: String, enabled: Boolean): Outcome<ManageSnapshot> = commit { current ->
        val target = current.strategies.firstOrNull { it.id == strategyId } ?: return@commit missing(strategyId)
        Outcome.Success(current.copy(strategies = current.strategies.map {
            if (it.id == strategyId) target.copy(enabled = enabled) else it
        }))
    }

    suspend fun deleteStrategy(strategyId: String): Outcome<ManageSnapshot> = commit { current ->
        val target = current.strategies.firstOrNull { it.id == strategyId } ?: return@commit missing(strategyId)
        if (target.builtIn) return@commit invalid("strategyId", "内置策略不可删除，可停用")
        Outcome.Success(current.copy(strategies = current.strategies.filterNot { it.id == strategyId }))
    }

    /**
     * 建仓/改成本。已存在同代码持仓时保留原建仓日，只更新成本，
     * 避免用户只是想修正成本，却把"持仓天数"重置掉。
     */
    suspend fun upsertHolding(
        symbol: String,
        costText: String,
        openedAt: Long,
    ): Outcome<ManageSnapshot> = commit { current ->
        val code = SymbolRules.normalize(symbol) ?: return@commit invalid("symbol", "股票代码无法解析")
        val cost = costText.trim().toDoubleOrNull()
        if (cost == null || cost <= 0.0 || cost > Holding.COST_LIMIT) {
            return@commit invalid("costPrice", "成本价需为 0~${Holding.COST_LIMIT.toInt()} 的正数")
        }
        val previous = current.holdings.firstOrNull { it.symbol == code }
        val holding = Holding(symbol = code, costPrice = cost, openedAt = previous?.openedAt ?: openedAt)
        val others = current.holdings.filterNot { it.symbol == code }
        Outcome.Success(current.copy(holdings = others + holding))
    }

    suspend fun removeHolding(symbol: String): Outcome<ManageSnapshot> = commit { current ->
        val code = SymbolRules.normalize(symbol) ?: return@commit missing(symbol)
        if (current.holdings.none { it.symbol == code }) return@commit missing(code)
        Outcome.Success(current.copy(holdings = current.holdings.filterNot { it.symbol == code }))
    }

    private suspend fun commit(block: (ManageSnapshot) -> Outcome<ManageSnapshot>): Outcome<ManageSnapshot> =
        mutex.withLock {
            when (val next = block(snapshot)) {
                is Outcome.Failure -> next
                is Outcome.Success -> {
                    val saved = store.save(ManageDefaults.ordered(next.data))
                    when (saved) {
                        is Outcome.Failure -> saved
                        is Outcome.Success -> {
                            snapshot = ManageDefaults.ordered(next.data)
                            mutableState.value = snapshot
                            Outcome.Success(snapshot)
                        }
                    }
                }
            }
        }

    private fun resolveSymbols(kind: PoolKind, raw: String): List<String>? {
        if (kind != PoolKind.CUSTOM) return emptyList()
        val codes = SymbolRules.normalizeAll(raw)
        return codes.takeIf { it.isNotEmpty() }
    }

    private fun checkedName(raw: String): String? {
        val name = raw.trim()
        return name.takeIf { it.isNotEmpty() && it.length <= StockPool.NAME_LIMIT }
    }

    private fun cleanParams(params: Map<String, String>): Map<String, String> = params
        .map { (key, value) -> key.trim() to value.trim() }
        .filter { (key, value) -> key.isNotEmpty() && value.isNotEmpty() }
        .toMap()

    private fun newId(prefix: String): String = "$prefix-${UUID.randomUUID().toString().take(ID_TAIL)}"

    private fun invalid(field: String, reason: String): Outcome<ManageSnapshot> =
        Outcome.Failure(AppError.InvalidConfig(field, reason))

    private fun missing(id: String): Outcome<ManageSnapshot> =
        Outcome.Failure(AppError.InvalidConfig("id", "找不到对象：$id"))

    private companion object {
        const val ID_TAIL = 8

        /** 全 A 约 5565 只，留一倍余量；防止误操作把几万条代码写进 manage.json。 */
        const val POOL_SYMBOL_LIMIT = 12_000

        /** 一条策略最多圈几只票：个股模式策略本来就是「一两只」，200 只已经很宽松。 */
        const val MAX_SCOPE = 200

        /** 适用股票的形状：6 位数字 + 沪深京交易所后缀。 */
        val SYMBOL_PATTERN = Regex("^\\d{6}\\.(SH|SZ|BJ)$")
        val BUILTIN_SOURCE_IDS = setOf("tencent", "eastmoney", "sina", "xueqiu")
        val RESERVED_SOURCE_IDS: Set<String> = BUILTIN_SOURCE_IDS
    }
}



