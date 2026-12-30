package com.stockpick.domain.strategy.model

/**
 * 大盘环境：用指数日线判「追涨类策略今天该不该做」。
 *
 * M34 在全市场近半年（2026-07~12，沪深300 约 -16%）与 29 个月长样本上各跑了一遍：
 * 同一套「放量突破」在指数站上 MA20 的时段胜率 73.1%、平均 +1.70%，
 * 跌破 MA20 的时段胜率 61.3%、平均 +0.30%；换成更宽松的选股口径差距更大
 * （+0.12% 对 -0.95%）。也就是说决定成败的第一因素是环境，不是参数。
 *
 * 因此这里只做「判定 + 说明」，不替用户决定买卖：跌破 MA20 时照样跑策略，
 * 只是把「此环境历史期望为负」的事实摆在结果页第一行。
 *
 * @param name 指数名，如「沪深300」
 * @param date 最后一根日线的日期（结果页用来标「截至哪天」）
 * @param close 最新收盘
 * @param ma 均线值（默认 MA20）
 * @param maDays 均线天数
 * @param changePct 近 [maDays] 个交易日涨跌幅（%）
 */
data class MarketRegime(
    val name: String,
    val date: java.time.LocalDate?,
    val close: Double,
    val ma: Double,
    val maDays: Int,
    val changePct: Double,
    /** 指数当日涨跌幅（%）：个股模式的「大盘当日」条件用它。 */
    val lastChangePct: Double = 0.0,
) {
    /** 收盘距均线的幅度（%）：个股模式的「环境档」条件用它（如「沪深300 距MA20 > 2.33%」）。 */
    val ma20DistPct: Double get() = if (ma > 0.0) (close / ma - 1.0) * PERCENT else 0.0

    /** 交给选股引擎的大盘快照。 */
    fun indexFacts(): IndexFacts = IndexFacts(name = name, changePct = lastChangePct, ma20DistPct = ma20DistPct)

    /** 收盘站上均线＝可参与；跌破＝历史期望为负。 */
    val riskOn: Boolean get() = close >= ma

    /** 结果页那行话：环境状态 + 该环境下的历史战绩口径。 */
    fun summary(): String {
        val state = if (riskOn) "站上" else "跌破"
        val advice = if (riskOn) "追涨类策略可参与" else "追涨类策略在此环境历史期望为负，建议降低仓位"
        return "$name ${fmt(close)} $state MA$maDays ${fmt(ma)} · 近$maDays 日 ${fmtSigned(changePct)} · $advice"
    }

    companion object {
        /** 沪深300：全市场口径的代表指数，也是本轮所有环境分组的基准。 */
        const val DEFAULT_INDEX = "000300.SH"
        const val DEFAULT_NAME = "沪深300"
        const val DEFAULT_MA_DAYS = 20

        /** 比例转百分数。 */
        private const val PERCENT = 100.0

        /**
         * 用最近 [maDays] + 1 根日线算环境；根数不够返回 null（页面就不显示这一行，
         * 而不是拿半截数据瞎判）。
         */
        fun of(
            bars: List<DailyBar>,
            name: String = DEFAULT_NAME,
            maDays: Int = DEFAULT_MA_DAYS,
        ): MarketRegime? {
            if (maDays <= 0 || bars.size < maDays + 1) return null
            val last = bars.last()
            val window = bars.takeLast(maDays)
            val ma = window.sumOf { it.close } / maDays
            if (ma <= 0.0) return null
            val base = bars[bars.size - 1 - maDays].close
            val change = if (base > 0.0) (last.close / base - 1.0) * PERCENT else 0.0
            val prev = bars[bars.size - 2].close
            val lastChange = if (prev > 0.0) (last.close / prev - 1.0) * PERCENT else 0.0
            return MarketRegime(
                name = name,
                date = last.date,
                close = last.close,
                ma = ma,
                maDays = maDays,
                changePct = change,
                lastChangePct = lastChange,
            )
        }

        private fun fmt(value: Double): String = String.format("%.2f", value)

        private fun fmtSigned(value: Double): String {
            val sign = if (value >= 0.0) "+" else ""
            return "$sign${String.format("%.2f", value)}%"
        }
    }
}
