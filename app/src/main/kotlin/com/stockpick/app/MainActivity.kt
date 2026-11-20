package com.stockpick.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.stockpick.core.designsystem.StockPickTheme
import com.stockpick.feature.score.ScoreScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            StockPickTheme {
                ScoreScreen()
            }
        }
    }
}
