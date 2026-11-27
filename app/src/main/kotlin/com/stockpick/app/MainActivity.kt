package com.stockpick.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.stockpick.core.designsystem.StockPickTheme
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.feature.score.ScoreScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val debug = BuildConfig.DEBUG
        setContent {
            StockPickTheme {
                AppRoot(debug)
            }
        }
    }

    /** 顶层两页：行情（debug 自检 / release 评分榜占位）+ 管理中心。 */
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
        var page by remember { mutableStateOf(0) }
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = page == 0,
                    onClick = { page = 0 },
                    label = { Text(if (debug) "行情自检" else "评分榜") },
                )
                FilterChip(
                    selected = page == 1,
                    onClick = { page = 1 },
                    label = { Text("管理中心") },
                )
            }
            if (page == 0) {
                if (debug) MarketStatusScreen(sourceRouter) else ScoreScreen()
            } else {
                ManagerScreen(ctx, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

