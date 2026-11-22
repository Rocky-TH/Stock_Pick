package com.stockpick.app

import android.app.Application
import android.util.Log
import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.router.SourceRouter
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class StockPickApplication : Application() {
    @Inject
    lateinit var sourceRouter: SourceRouter

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            val result = sourceRouter.bootstrap()
            when (result) {
                is Outcome.Success -> Log.i(TAG, "market source elected: ${result.data.primary?.sourceId}")
                is Outcome.Failure -> Log.w(TAG, "market bootstrap failed: ${result.error}")
            }
        }
    }

    private companion object {
        const val TAG = "StockPick"
    }
}
