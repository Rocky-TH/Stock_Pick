package com.stockpick.domain.manage.model

/**
 * 一个可编辑参数：界面标签就用 [key]（引擎认的规范键名），[unit] 只用于显示，
 * [hint] 是灰色说明，[default] 是出厂值，[aliases] 是同义的旧键名。
 *
 * 别名是为兼容「参数还是自由文本时」的历史数据：用户当年可能写 `turnover`、`peMax`，
 * 引擎两套都认，但输入框只能有一个，所以读的时候要认得别名、存的时候统一落规范键。
 */
data class ParamField(
    val key: String,
    val unit: String = "",
    val hint: String = "",
    val default: String = "",
    val aliases: List<String> = emptyList(),
) {
    /** 本字段在草稿里实际用到的键：优先规范键，其次任一非空别名。 */
    fun resolve(params: Map<String, String>): String? {
        params[key]?.takeIf { it.isNotBlank() }?.let { return it }
        return aliases.firstNotNullOfOrNull { alias -> params[alias]?.takeIf { it.isNotBlank() } }
    }

    /** 该键（含别名）是否属于本字段。 */
    fun owns(key: String): Boolean = key == this.key || key in aliases

    /**
     * 输入框左侧的标签。
     *
     * 有的规范键本身已经带单位（`成交额下限(亿)`，历史数据就是这么写的、引擎也认这个键），
     * 再拼一次单位会变成「(亿)(亿)」，所以键里已有就不重复加。
     */
    val label: String
        get() = if (unit.isBlank() || key.contains("($unit)")) key else "$key($unit)"
}

/**
 * 五类策略的参数清单——参数编辑弹窗的数据源。
 *
 * 键名必须与 `RuleParams` 的别名表对得上，否则界面上改了引擎读不到；
 * 默认值直接取出厂常量，避免「界面默认」与「出厂默认」两套数字漂移。
 * 顺序即界面上输入框的顺序：先常改的，再可选的。
 */
object StrategyParamSchema {
    fun fields(category: StrategyCategory): List<ParamField> = when (category) {
        StrategyCategory.PICK -> PICK_FIELDS
        StrategyCategory.FILTER -> FILTER_FIELDS
        StrategyCategory.SCORE -> SCORE_FIELDS
        StrategyCategory.BUY -> BUY_FIELDS
        StrategyCategory.SELL -> SELL_FIELDS
        // 尾盘战法的参数是四组（选股/买入/卖出/风控），由尾盘自己的设置弹窗维护，不走这张表
        StrategyCategory.TAIL -> TAIL_FIELDS
    }

    /**
     * 草稿 → 输入框初值。
     *
     * 先按 schema 的固定顺序（每次打开布局一致），值按「规范键 → 别名 → 出厂默认」取；
     * 再把 schema 完全不认识的键追加在后面，避免编辑一次就把自定义参数弄丢。
     * 同一参数的别名不会单独成行，否则界面上会出现两个看起来一样的输入框。
     */
    fun rows(category: StrategyCategory, params: Map<String, String>): List<Pair<ParamField, String>> {
        val fields = fields(category)
        val known = fields.map { field -> field to (field.resolve(params) ?: field.default) }
        val extras = params.filterKeys { key -> fields.none { it.owns(key) } }
            .map { (key, value) -> ParamField(key, hint = CUSTOM_HINT) to value }
        return known + extras
    }

    /** 新建策略的初值：只有带出厂默认的键会出现在保存结果里，留空的键不落库。 */
    fun defaults(category: StrategyCategory): Map<String, String> =
        fields(category)
            .filter { it.default.isNotBlank() }
            .associate { it.key to it.default }

    /**
     * 展示用：把别名键换回规范键，其余键原样保留（顺序不变）。
     *
     * 卡片摘要和详情都直接拼 `键=值`，如果放任 `turnover=5` 露在外面，用户会以为是另一个条件。
     */
    fun canonicalNames(category: StrategyCategory, params: Map<String, String>): Map<String, String> {
        val fields = fields(category)
        return params.entries.associate { (key, value) ->
            (fields.firstOrNull { it.owns(key) }?.key ?: key) to value
        }
    }

    /**
     * 输入框 → 参数：空值不落库（引擎把「没有这个键」当作不启用该条件）。
     *
     * 统一写规范键，别名键在保存时被规范化掉——引擎两套都认，但库里只该留一套，
     * 否则下次打开又会出现「同一个参数两条记录」。
     */
    fun collect(rows: List<Pair<ParamField, String>>, values: Map<String, String>): Map<String, String> =
        rows.mapNotNull { (field, _) ->
            values[field.key]?.trim()?.takeIf { it.isNotEmpty() }?.let { field.key to it }
        }.toMap()

    /** 一个输入框除去键名之外的展示信息。默认值统一从出厂常量取，这里不重复写数字。 */
    private class Spec(val unit: String = "", val hint: String = "", val aliases: List<String> = emptyList())

    private fun build(defaults: Map<String, String>, specs: List<Pair<String, Spec>>): List<ParamField> =
        specs.map { (key, spec) ->
            ParamField(key, spec.unit, spec.hint, defaults[key].orEmpty(), spec.aliases)
        }

    private fun pickSpec(unit: String, hint: String, vararg aliases: String) = Spec(unit, hint, aliases.toList())

    private fun filterSpec(unit: String, vararg aliases: String) = Spec(unit, FILTER_HINT, aliases.toList())

    private fun scoreSpec(vararg aliases: String) = Spec("分", SCORE_HINT, aliases.toList())

    private fun sellSpec(unit: String, hint: String, vararg aliases: String) = Spec(unit, hint, aliases.toList())

    private const val CUSTOM_HINT = "自定义参数"
    private const val FILTER_HINT = "0 或不填 = 不启用"
    private const val SCORE_HINT = "权重，0 = 不参与"

    /** 放量突破：新高口径 + 量能区间 + 涨幅区间 + 收盘分位 + 距 MA20 窗口 + 连涨/振幅上限。 */
    private val PICK_FIELDS = build(
        ManageDefaults.BREAKOUT_PICK_PARAMS,
        listOf(
            "突破天数" to pickSpec("日", "创新高回看天数", "新高天数", "lookback"),
            "突破幅度" to pickSpec("%", "超过新高多少才算突破", "breakout"),
            "量能倍数" to pickSpec("倍", "相对 20 日均量", "放量倍数", "volMultiple"),
            "量能上限" to pickSpec("倍", "超过算出货，不追", "量能上限倍数", "volMax"),
            "涨幅下限" to pickSpec("%", "当日最小涨幅", "changeMin"),
            "涨幅上限" to pickSpec("%", "避开涨停追高", "changeMax"),
            "收盘分位" to pickSpec("", "0.5 = 收在上半区", "closePos"),
            "距MA20下限" to pickSpec("%", "太低说明没启动", "距20日线下限", "dist20Min"),
            "距MA20上限" to pickSpec("%", "太高说明已追高", "距20日线上限", "dist20Max"),
            "连涨上限" to pickSpec("日", "连涨太多不接最后一棒", "连涨天数", "upStreak"),
            "振幅上限" to pickSpec("%", "留空 = 不限", "振幅", "rangeMax"),
            "5日涨幅下限" to pickSpec("%", "个股模式用，留空 = 不限", "五日涨幅下限", "change5Min"),
            "5日涨幅上限" to pickSpec("%", "留空 = 不限", "五日涨幅上限", "change5Max"),
            "大盘距MA20下限" to pickSpec("%", "沪深300 距 MA20 需大于", "指数距MA20下限", "indexDist20Min"),
            "大盘涨幅下限" to pickSpec("%", "沪深300 当日涨幅需不小于", "指数涨幅下限", "indexChangeMin"),
            "周期" to pickSpec("日", "均线突破用，可留空", "均线周期", "period"),
        ),
    )

    /** 条件筛选：金额按亿、比例按 %，0 或不填即关闭该条件。 */
    private val FILTER_FIELDS = build(
        ManageDefaults.FILTER_PARAMS,
        listOf(
            "成交额下限(亿)" to filterSpec("亿", "成交额下限", "成交额", "amount"),
            "成交额上限(亿)" to filterSpec("亿", "成交额上限", "amountMax"),
            "涨幅下限" to filterSpec("%", "changeMin"),
            "涨幅上限" to filterSpec("%", "changeMax"),
            "量比下限" to filterSpec("倍", "量比", "volRatio"),
            "回撤上限" to filterSpec("%", "drawdown"),
            "换手率下限" to filterSpec("%", "换手率", "turnover"),
            "换手率上限" to filterSpec("%", "turnoverMax"),
            "PE下限" to filterSpec("倍", "市盈率下限", "peMin"),
            "PE上限" to filterSpec("倍", "市盈率上限", "peMax"),
            "PB下限" to filterSpec("倍", "市净率下限", "pbMin"),
            "PB上限" to filterSpec("倍", "市净率上限", "pbMax"),
            "均线多头" to filterSpec("", "多头", "bull"),
        ),
    )

    /** 打分：四因子 + 突破 + 量能爆发，权重为 0 的维度不参与。 */
    private val SCORE_FIELDS = build(
        ManageDefaults.BREAKOUT_SCORE_PARAMS,
        listOf(
            "趋势" to scoreSpec("trend"),
            "动量" to scoreSpec("momentum"),
            "量能" to scoreSpec("volume"),
            "位置" to scoreSpec("position"),
            "突破" to scoreSpec("突破强度", "breakout"),
            "量能爆发" to scoreSpec("surge"),
        ),
    )

    /** 买入：方式决定走「次日开盘」还是「回踩均线」，两种口径各有自己的参数。 */
    private val BUY_FIELDS = build(
        ManageDefaults.BREAKOUT_BUY_PARAMS,
        listOf(
            "方式" to pickSpec("", "填「次日开盘」或「回踩」", "买入方式", "mode"),
            "最大高开" to pickSpec("%", "高开超过就放弃", "高开上限", "maxGap"),
            "低开幅度" to pickSpec("%", "次日要低开这么多才买", "最小低开", "minGap"),
            "回踩幅度" to pickSpec("%", "回踩口径：跌到 5 日线下多少", "回撤", "pullback"),
            "单笔仓位" to pickSpec("%", "仅记录，不参与判定"),
        ),
    )

    /** 卖出：止盈/止损/最长持有 + 可选的跌破均线离场。 */
    private val SELL_FIELDS = build(
        ManageDefaults.QUICK_SELL_PARAMS,
        listOf(
            "止盈" to sellSpec("%", "涨到就卖", "止盈幅度", "take"),
            "止损" to sellSpec("%", "跌到就卖", "止损幅度", "stop"),
            "持仓天数" to sellSpec("日", "到期强平", "holding"),
            "跌破均线" to sellSpec("日", "0 = 不启用", "破线天数", "breakMa"),
        ),
    )

    /** 尾盘战法没有表单参数：四组阈值由尾盘设置弹窗按组编辑，条目本身只留启用与绑定。 */
    private val TAIL_FIELDS: List<ParamField> = emptyList()
}
