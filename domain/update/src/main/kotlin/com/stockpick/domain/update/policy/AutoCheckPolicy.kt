package com.stockpick.domain.update.policy

/**
 * 启动时静默检查的节流规则：开关开着、有清单地址、且距上次检查超过间隔。
 *
 * 抽成纯函数是为了让「什么时候该查」可以单测——真机上这条路径只在冷启动跑一次，
 * 靠手点很难覆盖「刚查过不重查」「时钟回拨」这些分支。
 */
object AutoCheckPolicy {
    /** 默认 24 小时查一次：发版节奏远慢于这个频率，再密只是白耗流量。 */
    const val DEFAULT_INTERVAL_HOURS = 24

    private const val MILLIS_PER_HOUR = 3_600_000L

    /**
     * @param nowMillis 当前时间
     * @param lastCheckMillis 上次检查时间，0 表示从未查过
     * @param enabled 用户是否允许启动时自动检查
     * @param hasUrl 是否配置了可用的清单地址
     * @param intervalHours 间隔小时数，<=0 视为不启用
     */
    @Suppress("LongParameterList") // 四个判断条件 + 间隔，全是原始值，打包成类反而更难读
    fun shouldCheck(
        nowMillis: Long,
        lastCheckMillis: Long,
        enabled: Boolean,
        hasUrl: Boolean,
        intervalHours: Int = DEFAULT_INTERVAL_HOURS,
    ): Boolean {
        if (!enabled || !hasUrl || intervalHours <= 0) return false
        if (lastCheckMillis <= 0L) return true
        val elapsed = nowMillis - lastCheckMillis
        // 时钟回拨（elapsed 为负）按「已过期」处理：宁可多查一次，也别因为时间倒退永久不查
        return elapsed < 0L || elapsed >= intervalHours * MILLIS_PER_HOUR
    }
}
