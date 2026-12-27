package com.stockpick.app.tail

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockpick.core.common.Outcome
import com.stockpick.domain.strategy.tail.TailBatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 尾盘页的状态与动作。
 *
 * 把这些从 Composable 里搬出来有两个实际好处：
 * 一是 `TailScreen` 不会因为「状态 + 回调 + 布局」挤在一起而超出行数门禁；
 * 二是扫描/保存这类挂起动作只有一处实现，界面重建时不会各写一遍。
 */
@Stable
internal class TailScreenModel(
    private val deps: TailUiDeps,
    private val scope: CoroutineScope,
    val context: Context,
) {
    var config by mutableStateOf(TailConfig())
        private set
    var editing by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var batch by mutableStateOf<TailBatch?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    var progress by mutableStateOf(0 to 0)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var openGroup by mutableStateOf<String?>(null)
        private set
    var notifyAllowed by mutableStateOf(TailNotifier.enabled(context))

    /** 首次进入：读配置与上次批次，编辑框用配置里的当前值初始化。 */
    suspend fun load() {
        config = deps.store.loadConfig()
        editing = config.allParams()
        batch = deps.store.loadBatch()
        notifyAllowed = TailNotifier.enabled(context)
    }

    fun setScope(poolId: String) {
        save(config.copy(poolId = poolId))
    }

    fun setAuto(auto: Boolean) {
        save(config.copy(autoScan = auto))
    }

    fun edit(key: String, value: String) {
        editing = editing + (key to value)
    }

    fun toggleGroup(title: String) {
        openGroup = if (openGroup == title) null else title
    }

    fun saveParams() {
        save(config.withParams(editing))
    }

    /** 跑一次扫描；[offline] 为 true 时只读本地缓存，不发行情请求。用配置里的范围。 */
    fun scan(offline: Boolean) = scanIn(config.poolId, offline)

    /**
     * 按指定范围跑一次。范围来自配置（定时范围 chip），「所有股票池」会按股票池绑定过滤：
     * 绑了尾盘战法或没绑定任何策略的池才参与，只绑了盘中五类的池不会被顺手带上。
     */
    fun scanIn(poolId: String, offline: Boolean) {
        if (running) return
        running = true
        message = null
        scope.launch {
            val outcome = deps.runner.scan(poolId, config.rules(), offline = offline) { done, total ->
                progress = done to total
            }
            running = false
            message = when (outcome) {
                is Outcome.Success -> {
                    deps.store.saveBatch(outcome.data)
                    batch = outcome.data
                    "扫描完成：可买 ${outcome.data.picked} 只，观察 ${outcome.data.watched} 只"
                }
                is Outcome.Failure -> "扫描失败：${outcome.error}"
            }
        }
    }

    /** 保存并按总开关重排/撤销定时，回执写进页脚一行提示。 */
    private fun save(next: TailConfig) {
        config = next
        scope.launch {
            deps.store.saveConfig(next)
            if (next.autoScan) {
                deps.scheduler.scheduleScan(next.scanTime)
                deps.scheduler.scheduleExit(next.sellStart())
                message = "已保存，定时生效"
            } else {
                deps.scheduler.cancelAll()
                message = "已保存，定时已关闭"
            }
        }
    }

    fun state(): TailUiState =
        TailUiState(config, editing, batch, running, progress, message, openGroup, notifyAllowed)
}

/** 页面状态的只读快照：Composable 只接这一个参数，避免参数表越传越长。 */
internal data class TailUiState(
    val config: TailConfig,
    val editing: Map<String, String>,
    val batch: TailBatch?,
    val running: Boolean,
    val progress: Pair<Int, Int>,
    val message: String?,
    val openGroup: String?,
    val notifyAllowed: Boolean,
)

/** 卖出窗口起点：配置里没填就按 09:30。 */
internal fun TailConfig.sellStart(): String = sellParams["卖出开始"].orEmpty().ifBlank { "09:30" }
