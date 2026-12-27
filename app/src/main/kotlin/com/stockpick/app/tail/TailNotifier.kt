package com.stockpick.app.tail

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.stockpick.app.MainActivity
import com.stockpick.app.R
import com.stockpick.domain.strategy.tail.TailBatch
import java.util.Locale

/**
 * 尾盘战法的消息提示：扫描完成与次日处置各一条通知。
 *
 * 点通知直达「尾盘扫描结果」弹窗：`MainActivity` 读 [EXTRA_OPEN_TAIL] 切到管理中心策略页，
 * 再按 [EXTRA_OPEN_TAIL_RESULT] 直接弹逐票结论——不用先落到页面上再点「查看结果」。
 * 通道用 IMPORTANCE_HIGH，锁屏也能看到；Android 13 起第一次需要用户授予通知权限，
 * 没授予时 [NotificationManagerCompat.areNotificationsEnabled] 为 false，这里安静跳过，
 * 页面上的「上次扫描」仍然是最新的——结果不会因为通知被关掉而丢。
 */
object TailNotifier {
    const val CHANNEL_ID = "tail-signal"
    private const val CHANNEL_NAME = "尾盘战法提示"
    private const val CHANNEL_DESC = "尾盘扫描结果与次日处置提醒"
    private const val NOTIFY_SCAN = 4101
    private const val NOTIFY_EXIT = 4102
    private const val BIG_TEXT_LINES = 6

    /** 建通道：重复调用无副作用，API 26+ 必须。 */
    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
            description = CHANNEL_DESC
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    /** 扫描结果：标题写入选只数，正文列前几只与得分，展开看分批买点。 */
    fun notifyScan(context: Context, batch: TailBatch) {
        val picks = batch.decisions.filter { it.passed }
        val title = if (picks.isEmpty()) {
            "尾盘扫描：没有可买的票"
        } else {
            String.format(Locale.CHINA, "尾盘扫描：入选 %d 只", picks.size)
        }
        val summary = String.format(
            Locale.CHINA,
            "%s · %d 只中入选 %d、观察 %d、淘汰 %d",
            batch.poolName.ifBlank { "股票池" },
            batch.analyzed,
            batch.picked,
            batch.watched,
            batch.decisions.size - batch.picked - batch.watched,
        )
        val lines = picks.take(BIG_TEXT_LINES).map { decision ->
            val plan = decision.plan
            val tranches = plan?.tranches?.joinToString(" / ") {
                String.format(Locale.CHINA, "%s %.0f%%", it.time, it.weightPct)
            }.orEmpty()
            String.format(Locale.CHINA, "%s %.1f 分 · %s", decision.name, decision.score, tranches)
        }
        val detail = if (lines.isEmpty()) {
            "点开看淘汰原因与参数；下一个交易日 14:30 再扫一次"
        } else {
            lines.joinToString("\n")
        }
        post(context, NOTIFY_SCAN, title, summary, detail)
    }

    /** 次日处置：每条一行「名称 建议动作」。 */
    fun notifyExit(context: Context, summary: String, lines: List<String>) {
        val title = if (lines.isEmpty()) "尾盘处置：今天没有待处理的票" else "尾盘处置：${lines.size} 只待处理"
        val detail = lines.take(BIG_TEXT_LINES).joinToString("\n").ifBlank { summary }
        post(context, NOTIFY_EXIT, title, summary, detail)
    }

    /** 扫描失败也要说一声：否则用户以为定时任务没生效。 */
    fun notifyError(context: Context, title: String, text: String) {
        post(context, NOTIFY_SCAN, title, text, text + "\n可在「管理中心 → 策略 → 尾盘战法」点「立即扫描」重试")
    }

    @Suppress("LongParameterList") // 通知 id / 标题 / 摘要 / 展开正文，四个字段就是一条通知的最小集合
    private fun post(context: Context, id: Int, title: String, text: String, big: String) {
        ensureChannel(context)
        // 权限检查必须写在本方法内：抽成 canPost() 后 lint 的 MissingPermission 数据流就断了
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled() || channelBlocked(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tail_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openTail(context))
            .build()
        runCatching { manager.notify(id, notification) }
    }

    /**
     * 点通知进「管理中心 → 策略」并**直接弹**尾盘结果弹窗：
     * 用 singleTop 复用实例，避免每次点通知都压一个新 Activity。
     */
    private fun openTail(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_TAIL, true)
            putExtra(EXTRA_OPEN_TAIL_RESULT, true)
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** 通知点开的附加参数，`MainActivity` 用它切到「管理中心 → 策略」。 */
    const val EXTRA_OPEN_TAIL = "open_tail"

    /** 通知点开的附加参数，`MainActivity` 用它让策略页直接弹尾盘结果。 */
    const val EXTRA_OPEN_TAIL_RESULT = "open_tail_result"

    /** 供界面「通知是否可用」提示用。 */
    fun enabled(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** 通道重要性：用户把通道关掉时界面要能提示。 */
    fun channelBlocked(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
        return channel.importance == NotificationManager.IMPORTANCE_NONE
    }
}
