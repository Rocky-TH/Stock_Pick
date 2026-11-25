package com.stockpick.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.stockpick.app.debug.MarketStatusScreen
import com.stockpick.core.designsystem.StockPickTheme
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.feature.score.ScoreScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var sourceRouter: SourceRouter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val showMarketDebug = BuildConfig.DEBUG
        setContent {
            StockPickTheme {
                if (showMarketDebug) {
                    MarketStatusScreen(sourceRouter)
                } else {
                    ScoreScreen()
                }
            }
        }
    }
}
