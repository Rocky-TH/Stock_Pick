package com.stockpick.app.tail

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.IntradaySource
import com.stockpick.domain.market.spi.StockProfileSource
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.strategy.spi.KlineSource
import com.stockpick.domain.strategy.tail.TailDecision
import com.stockpick.domain.strategy.tail.TailEvaluator
import com.stockpick.domain.strategy.tail.TailSellRules
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.Locale

/** Worker 输入参数键：目前只有处置窗口（`09:30|10:00`）需要传给 Worker 做文案。 */
object TailWorkInput {
    const val WINDOW = "window"
}

/**
 * 尾盘扫描的 Worker：14:30 由 [TailScheduler] 唤醒，跑一遍尾盘选股并落盘 + 发通知。
 *
 * 用的是 `CoroutineWorker`：取数全是挂起函数（档案批量、分时、日线），用阻塞 `Worker`
 * 得自己开线程池。取数依赖通过 [TailEntryPoint] 拿——Worker 由 WorkManager 反射创建，拿不到构造注入。
 *
 * 跑完一定排下一次（除非用户关了总开关）：排程「自续期」，App 不需要常驻。
 */
class TailScanWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = runCatching { execute() }.getOrElse { Result.retry() }

    private suspend fun execute(): Result {
        val context = applicationContext
        val store = TailStore(File(context.filesDir, TailStore.DIR))
        val config = store.loadConfig()
        if (!config.autoScan) {
            TailScheduler(context).cancelAll()
            return Result.success()
        }
        val entry = EntryPointAccessors.fromApplication(context, TailEntryPoint::class.java)
        val repository = entry.manage()
        val runner = TailRunner(
            repository = repository,
            universe = entry.universe(),
            klines = entry.klines(),
            profiles = entry.profiles(),
            intraday = entry.intraday(),
        )
        // 策略管理里停用了尾盘战法：不扫、不发通知，只排下一轮，等用户重新启用
        if (!runner.tailEnabled(repository.state.value)) {
            reschedule(context, config)
            return Result.success()
        }
        return when (val outcome = runner.scan(config.poolId, config.rules())) {
            is Outcome.Success -> {
                store.saveBatch(outcome.data)
                TailNotifier.notifyScan(context, outcome.data)
                reschedule(context, config)
                Result.success()
            }
            is Outcome.Failure -> {
                TailNotifier.notifyError(context, "尾盘扫描没跑成", outcome.error.text())
                reschedule(context, config)
                Result.success()
            }
        }
    }

    companion object {
        const val NAME = "tail-scan"
    }
}

/**
 * 次日处置的 Worker：09:30 由 [TailScheduler] 唤醒，检查上一次扫描入选的票现在该走还是持有。
 *
 * 不需要重新选股：只看 [TailStore.loadBatch] 里 `passed` 的票，按当日快照判高开/止盈/止损/缩量涨停。
 * 没跑过扫描（批次为空）就只排下一次，不发通知，免得每天早上来一条空提醒。
 */
class TailExitWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = runCatching { execute() }.getOrElse { Result.retry() }

    private suspend fun execute(): Result {
        val context = applicationContext
        val store = TailStore(File(context.filesDir, TailStore.DIR))
        val config = store.loadConfig()
        if (!config.autoScan) {
            TailScheduler(context).cancelAll()
            return Result.success()
        }
        val batch = store.loadBatch()
        val picks = batch?.decisions?.filter { it.passed }.orEmpty()
        if (batch == null || picks.isEmpty()) {
            reschedule(context, config)
            return Result.success()
        }
        val fresh = freshProfiles(context, picks.map { it.code })
        val lines = adviceLines(picks, fresh, config.rules().sell)
        val summary = String.format(
            Locale.CHINA,
            "%s · %d 只按昨日扫描价处置",
            batch.poolName.ifBlank { "股票池" },
            picks.size,
        )
        TailNotifier.notifyExit(context, summary, lines)
        reschedule(context, config)
        return Result.success()
    }

    /** 当日快照：2 分钟内更新过的行直接用，其余按需补抓；失败回落本地库。 */
    private suspend fun freshProfiles(context: Context, codes: List<String>): Map<String, StockProfile> {
        val profiles = EntryPointAccessors.fromApplication(context, TailEntryPoint::class.java).profiles()
        return when (val outcome = profiles.snapshot(codes, force = false, freshWithinMs = FRESH_MS)) {
            is Outcome.Success -> outcome.data.profiles.associateBy { it.symbol }
            is Outcome.Failure -> profiles.cached(codes)
        }
    }

    /** 逐票一行「名称 成本 → 现价 · 动作」，通知展开就能照着做。 */
    private fun adviceLines(
        picks: List<TailDecision>,
        fresh: Map<String, StockProfile>,
        rules: TailSellRules,
    ): List<String> = picks.map { decision ->
        val profile = fresh[decision.code]
        val advice = if (profile == null) {
            "取不到现价，开盘人工看一眼"
        } else {
            TailEvaluator.exitAdvice(decision.code, decision.facts.last, factsOf(profile), rules)
        }
        String.format(
            Locale.CHINA,
            "%s %.2f → %.2f · %s",
            decision.name,
            decision.facts.last,
            profile?.price ?: 0.0,
            advice,
        )
    }

    companion object {
        const val NAME = "tail-exit"
        private const val FRESH_MS = 120_000L
    }
}

/** 两条 Worker 共用：按当前配置排下一轮的扫描与处置。 */
private fun reschedule(context: Context, config: TailConfig) {
    val scheduler = TailScheduler(context)
    scheduler.scheduleScan(config.scanTime)
    scheduler.scheduleExit(config.sellParams["卖出开始"].orEmpty().ifBlank { "09:30" })
}

/** 错误转一句能读的中文：通知里不放异常类名。 */
private fun AppError.text(): String = when (this) {
    is AppError.Network -> "网络不可用：$reason"
    is AppError.DataUnavailable -> "${symbol ?: "行情"} 数据缺失：$reason"
    is AppError.InvalidConfig -> reason
    is AppError.AlgorithmFailure -> "算法失败：$reason"
    is AppError.StorageFailure -> "本地存储失败：$reason"
    AppError.Unauthorized -> "未授权，先登录数据源"
    AppError.Cancelled -> "已取消"
}

/** Worker 由 WorkManager 反射创建，拿不到 Hilt 注入，只能通过 EntryPoint 取依赖。 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TailEntryPoint {
    fun manage(): ManageRepository
    fun universe(): StockUniverse
    fun klines(): KlineSource
    fun profiles(): StockProfileSource
    fun intraday(): IntradaySource
}
