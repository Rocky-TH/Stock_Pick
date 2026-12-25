package com.stockpick.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.stockpick.app.backtest.PoolBacktestStore
import com.stockpick.app.backtest.PoolBacktester
import com.stockpick.app.debug.MarketStatusScreen
import com.stockpick.app.holdings.HoldingDeps
import com.stockpick.app.holdings.HoldingsScreen
import com.stockpick.app.manage.ManageTab
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.app.manage.ManagerContext
import com.stockpick.app.manage.ManagerScreen
import com.stockpick.app.manage.Messenger
import com.stockpick.app.manage.XueqiuCookieStore
import com.stockpick.app.storage.StockDatabase
import com.stockpick.app.strategy.RunHistoryStore
import com.stockpick.app.strategy.RunRecord
import com.stockpick.app.strategy.SymbolResultStore
import com.stockpick.app.strategy.SymbolSnapshot
import com.stockpick.app.strategy.StrategyMode
import com.stockpick.app.strategy.StrategyRunner
import com.stockpick.app.strategy.StrategyScreen
import com.stockpick.app.strategy.StrategyUiState
import com.stockpick.app.sync.MarketSyncService
import com.stockpick.app.sync.SyncScheduler
import com.stockpick.app.tail.TailNotifier
import com.stockpick.app.tail.TailRunner
import com.stockpick.app.tail.TailScheduler
import com.stockpick.app.tail.TailScreenModel
import com.stockpick.app.tail.TailStore
import com.stockpick.app.tail.TailUiDeps
import com.stockpick.app.update.AutoUpdateChecker
import com.stockpick.app.update.UpdateDeps
import com.stockpick.app.update.UpdateManager
import com.stockpick.app.update.UpdateScreen
import com.stockpick.app.update.UpdateSettingsStore
import com.stockpick.app.ui.BottomBar
import com.stockpick.app.ui.BottomTab
import com.stockpick.app.ui.IndexBar
import com.stockpick.app.ui.ProfileActions
import com.stockpick.app.ui.ProfileScreen
import com.stockpick.app.ui.QuoteBoard
import com.stockpick.app.ui.QuoteBoardInput
import com.stockpick.app.ui.QuoteScopeState
import com.stockpick.app.ui.QuoteDeps
import com.stockpick.app.ui.SCOPE_POOLS
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.StockPickTheme
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.IntradaySource
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.StockProfileSource
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.strategy.spi.KlineSource
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import javax.inject.Inject

private const val OUTER_DIVIDER = 0.5

/** 底部第 4 个页签「我的」：回到这一页时重读最近一次运行记录。 */
private const val PROFILE_PAGE = 3

/** 底部第 2 个页签「选股」：尾盘战法已并入这里，通知点开落在此页的尾盘模式。 */
private const val STRATEGY_PAGE = 1

/** 底部第 3 个页签「持仓」。 */
private const val HOLDINGS_PAGE = 2

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var sourceRouter: SourceRouter

    @Inject
    lateinit var manageRepository: ManageRepository

    @Inject
    lateinit var quoteTransport: QuoteTransport

    @Inject
    lateinit var stockUniverse: StockUniverse

    @Inject
    lateinit var cookieStore: XueqiuCookieStore

    @Inject
    lateinit var klineSource: KlineSource

    @Inject
    lateinit var stockProfiles: StockProfileSource

    @Inject
    lateinit var database: StockDatabase

    @Inject
    lateinit var syncService: MarketSyncService

    @Inject
    lateinit var syncScheduler: SyncScheduler

    @Inject
    lateinit var details: MarketDetailRepository

    @Inject
    lateinit var intradaySource: IntradaySource

    @Inject
    lateinit var tailScheduler: TailScheduler

    /** 通知点开尾盘页的标记：onCreate 与 onNewIntent 都会置位，Compose 里消费后清零。 */
    private val openTail = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openTail.value = intent?.getBooleanExtra(TailNotifier.EXTRA_OPEN_TAIL, false) == true
        val debug = BuildConfig.DEBUG
        setContent {
            StockPickTheme {
                AppRoot(debug)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(TailNotifier.EXTRA_OPEN_TAIL, false)) openTail.value = true
    }

    /** 同花顺式外壳：顶部指数条 + 内容区 + 底部 tab；管理页与自检页作为整页覆盖弹出。 */
    @Suppress("LongMethod")
    @Composable
    private fun AppRoot(debug: Boolean) {
        // 池列表要先拿到：管理页的尾盘卡片与选股页的尾盘范围都跟着它变
        val manageState by manageRepository.state.collectAsState()
        // 尾盘战法：运行器 + 落盘 + 排程；配置改在「策略管理」，运行仍在选股页
        val tailRunner = remember {
            TailRunner(manageRepository, stockUniverse, klineSource, stockProfiles, intradaySource)
        }
        val tailStore = remember { TailStore(File(applicationContext.filesDir, TailStore.DIR)) }
        val tailUi = remember(tailRunner, manageState.pools) {
            TailUiDeps(tailRunner, tailStore, tailScheduler, manageState.pools)
        }
        val ctx = remember(tailUi) {
            ManagerContext(
                repository = manageRepository,
                router = sourceRouter,
                transport = quoteTransport,
                universe = stockUniverse,
                profiles = stockProfiles,
                credentials = cookieStore,
                klines = klineSource,
                database = database,
                sync = syncService,
                scheduler = syncScheduler,
                messenger = Messenger({}, {}),
                backtester = PoolBacktester(klineSource),
                backtests = PoolBacktestStore(File(applicationContext.filesDir, PoolBacktestStore.FILE_NAME)),
                tail = tailUi,
            )
        }
        val history = remember {
            RunHistoryStore(File(applicationContext.filesDir, "${RunHistoryStore.DIR}/${RunHistoryStore.FILE_NAME}"))
        }
        // 逐票快照与运行摘要分文件存：两侧页面都要读，切页时重读一次即可
        val symbolDir = "${RunHistoryStore.DIR}/${SymbolResultStore.FILE_NAME}"
        val symbolStore = remember {
            SymbolResultStore(File(applicationContext.filesDir, symbolDir))
        }
        var symbolSnaps by remember { mutableStateOf<Map<String, SymbolSnapshot>>(emptyMap()) }
        val runner = remember { StrategyRunner(manageRepository, stockUniverse, klineSource, stockProfiles) }
        val holdingDeps = remember { HoldingDeps(manageRepository, sourceRouter, stockUniverse, klineSource, details) }
        val holdings = remember(manageState.holdings) {
            manageState.holdings.associate { it.symbol to it.costPrice }
        }
        var page by remember { mutableStateOf(0) }
        // 行情页看哪个范围：所有股票池 / 某个股票池；切 tab 回来保持不变
        var quoteScope by rememberSaveable { mutableStateOf(SCOPE_POOLS) }
        var managerTab by remember { mutableStateOf<ManageTab?>(null) }
        var inspecting by remember { mutableStateOf(false) }
        var updating by remember { mutableStateOf(false) }
        val updateDeps = remember {
            UpdateDeps(UpdateManager(applicationContext), UpdateSettingsStore(applicationContext))
        }
        // 启动时静默查一次清单：只在「有更高版本」时回结果，「我的」页据此多一行提示
        val autoChecker = remember { AutoUpdateChecker(updateDeps.manager, updateDeps.settings) }
        var updateBadge by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(autoChecker) {
            updateBadge = autoChecker.check()?.let { "${it.versionName} (${it.versionCode})" }
        }
        var lastRun by remember { mutableStateOf<RunRecord?>(null) }
        val deps = remember { QuoteDeps(sourceRouter, stockUniverse, klineSource, details) }
        // 尾盘战法不再是独立页面：状态挂在选股页，运行/落盘/排程仍由这里构造
        val appScope = rememberCoroutineScope()
        val tailModel = remember(tailUi) { TailScreenModel(tailUi, appScope, applicationContext) }
        // 选股页状态提到这里：切到行情页/持仓页再切回来，本次运行的逐票结论仍在，不用重跑
        val strategyUi = remember(runner, history, sourceRouter, symbolStore, tailModel) {
            StrategyUiState(runner, history, sourceRouter, System::currentTimeMillis, symbolStore, tailModel)
        }
        LaunchedEffect(strategyUi) { strategyUi.load() }
        // 通知点开：尾盘已入策略页，这里统一切到选股页的尾盘战法模式
        LaunchedEffect(openTail.value) {
            if (openTail.value) {
                page = STRATEGY_PAGE
                strategyUi.selectMode(StrategyMode.TAIL)
                openTail.value = false
            }
        }
        val tabs = remember {
            listOf(BottomTab("行情"), BottomTab("选股"), BottomTab("持仓"), BottomTab("我的"))
        }
        // 每次切换页面重读一次逐票快照：选股页刚跑完，切到行情页就能看到每只票上次的得分
        LaunchedEffect(page) {
            symbolSnaps = runCatching { symbolStore.load() }.getOrDefault(emptyMap())
            if (page == PROFILE_PAGE) lastRun = history.load()
        }

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().background(StockColors.Background)) {
            IndexBar(sourceRouter)
            Box(modifier = Modifier.weight(1f)) {
                when {
                    managerTab != null -> ManagerScreen(
                        route = com.stockpick.app.manage.ManagerRoute(
                            ctx = ctx,
                            initialTab = managerTab ?: ManageTab.SOURCE,
                            onBack = { managerTab = null },
                            // 管理页里配完尾盘，直接落到选股页的尾盘模式跑一次
                            onOpenTail = {
                                managerTab = null
                                page = STRATEGY_PAGE
                                strategyUi.selectMode(StrategyMode.TAIL)
                            },
                        ),
                        modifier = Modifier.fillMaxSize(),
                    )
                    inspecting -> InspectPage(onBack = { inspecting = false })
                    updating -> UpdateScreen(deps = updateDeps, onBack = { updating = false })
                    page == 0 -> QuoteBoard(
                        input = QuoteBoardInput(deps, manageState.pools, symbolSnaps),
                        scope = QuoteScopeState(quoteScope) { quoteScope = it },
                        holdings = holdings,
                    )
                    page == STRATEGY_PAGE -> StrategyScreen(
                        state = strategyUi,
                        modifier = Modifier.fillMaxSize(),
                        details = details,
                        pools = manageState.pools,
                    )
                    page == HOLDINGS_PAGE -> HoldingsScreen(holdingDeps, Modifier.fillMaxSize())
                    else -> ProfileScreen(
                        snapshot = manageState,
                        lastRun = lastRun,
                        options = com.stockpick.app.ui.ProfileOptions(
                            debug = debug,
                            actions = ProfileActions(
                                onHoldings = { page = HOLDINGS_PAGE },
                                onManager = { tab -> managerTab = tab },
                                onInspect = { inspecting = true },
                                onUpdate = { updating = true },
                            ),
                            updateBadge = updateBadge,
                        ),
                    )
                }
            }
            HorizontalDivider(color = StockColors.Divider, thickness = OUTER_DIVIDER.dp)
            BottomBar(
                tabs = tabs,
                selected = page,
                onSelect = {
                    page = it
                    managerTab = null
                    inspecting = false
                    updating = false
                },
            )
        }
    }

    /** 自检页带返回条，从「我的」进入，不再占一个底部 tab。 */
    @Composable
    private fun InspectPage(onBack: () -> Unit) {
        Column(modifier = Modifier.fillMaxSize().background(StockColors.Background)) {
            com.stockpick.app.ui.BackBar(title = "行情自检", onBack = onBack)
            MarketStatusScreen(sourceRouter)
        }
    }
}
