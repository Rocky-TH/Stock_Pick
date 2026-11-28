package com.stockpick.app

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.stockpick.app.debug.MarketStatusScreen
import com.stockpick.app.manage.ManagerContext
import com.stockpick.app.manage.ManagerScreen
import com.stockpick.app.manage.Messenger
import com.stockpick.app.manage.XueqiuCookieStore
import com.stockpick.app.strategy.StrategyRunner
import com.stockpick.app.strategy.StrategyScreen
import com.stockpick.app.ui.BottomBar
import com.stockpick.app.ui.BottomTab
import com.stockpick.app.ui.DEFAULT_WATCHLIST
import com.stockpick.app.ui.IndexBar
import com.stockpick.app.ui.QuoteBoard
import com.stockpick.app.ui.QuoteDeps
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.StockPickTheme
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.strategy.spi.KlineSource
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

private const val OUTER_DIVIDER = 0.5

@AndroidEntryPoint
class MainActivity : ComponentActivity() {    @Inject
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val debug = BuildConfig.DEBUG
        setContent {
            StockPickTheme {
                AppRoot(debug)
            }
        }
    }

    /** 同花顺式外壳：顶部指数条 + 内容区 + 底部 tab（debug 多一个「自检」）。 */
    @Suppress("LongMethod")
    @Composable
    private fun AppRoot(debug: Boolean) {
        val ctx = remember {
            ManagerContext(
                repository = manageRepository,
                router = sourceRouter,
                transport = quoteTransport,
                universe = stockUniverse,
                credentials = cookieStore,
                messenger = Messenger({}, {}),
            )
        }
        val runner = remember { StrategyRunner(manageRepository, stockUniverse, klineSource) }
        val manageState by manageRepository.state.collectAsState()
        val watchlist = remember(manageState.pools) {
            manageState.pools.firstOrNull { it.kind == PoolKind.CUSTOM && it.symbols.isNotEmpty() }
                ?.symbols
                ?: DEFAULT_WATCHLIST
        }
        var page by remember { mutableStateOf(0) }
        val deps = remember { QuoteDeps(sourceRouter, stockUniverse, klineSource) }
        val tabs = remember(debug) {
            listOf(BottomTab("行情"), BottomTab("选股")).let {
                if (debug) it + BottomTab("自检") + BottomTab("我的") else it + BottomTab("我的")
            }
        }

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().background(StockColors.Background)) {
            IndexBar(sourceRouter)
            Box(modifier = Modifier.weight(1f)) {
                when (page) {
                    0 -> QuoteBoard(deps, watchlist)
                    1 -> StrategyScreen(runner, Modifier.fillMaxSize())
                    else -> if (debug && page == 2) {
                        MarketStatusScreen(sourceRouter)
                    } else {
                        ManagerScreen(ctx, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            HorizontalDivider(color = StockColors.Divider, thickness = OUTER_DIVIDER.dp)
            BottomBar(tabs = tabs, selected = page, onSelect = { page = it })
        }
    }
}
