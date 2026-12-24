package com.stockpick.app.tail

import com.stockpick.domain.strategy.tail.TailRules
import com.stockpick.domain.strategy.tail.TailParams

/**
 * 尾盘战法的本地配置：开关、范围与三段参数。
 *
 * 与五类策略分开存（`files/tail/tail-config.json`），原因是尾盘战法是**一套独立的战法**：
 * 它有自己的扫描时点、买入窗口与次日处置窗口，混进「选股/买入/卖出」五类里会让
 * 盘中策略的合并口径（每类取第一条启用项）被尾盘参数污染。
 */
data class TailConfig(
    /** 定时自动扫描的总开关：关掉后不再排程，也不发通知，但页面仍可手动扫描。 */
    val autoScan: Boolean = true,
    /** 扫描范围：`all-pools`（所有自建池合并）或某个池 id。 */
    val poolId: String = ALL_POOLS,
    /** 定时扫描时点，默认 14:30。 */
    val scanTime: String = "14:30",
    /** 三个参数组的原始键值，解析交给 [TailParams]。 */
    val pickParams: Map<String, String> = TailParams.texts(TailRules()).filterKeys { it in PICK_KEYS },
    val scoreParams: Map<String, String> = TailParams.texts(TailRules()).filterKeys { it in SCORE_KEYS },
    val buyParams: Map<String, String> = TailParams.texts(TailRules()).filterKeys { it in BUY_KEYS },
    val sellParams: Map<String, String> = TailParams.texts(TailRules()).filterKeys { it in SELL_KEYS },
) {
    /** 当前配置对应的规则对象，页面与运行器都从这里取，避免两处各解析一遍。 */
    fun rules(): TailRules = TailParams.rules(pickParams, scoreParams, buyParams, sellParams)

    /** 参数全量文本：保存时把编辑框内容合并回来用。 */
    fun allParams(): Map<String, String> = pickParams + scoreParams + buyParams + sellParams

    /** 用一批编辑后的键值重建配置：按键归组，未识别的键丢弃。 */
    fun withParams(params: Map<String, String>): TailConfig = copy(
        pickParams = pickParams.keys.associateWith { params[it] ?: pickParams.getValue(it) },
        scoreParams = scoreParams.keys.associateWith { params[it] ?: scoreParams.getValue(it) },
        buyParams = buyParams.keys.associateWith { params[it] ?: buyParams.getValue(it) },
        sellParams = sellParams.keys.associateWith { params[it] ?: sellParams.getValue(it) },
    )

    companion object {
        const val ALL_POOLS = "all-pools"

        /** 参数分组：界面按组展开，落盘按组存放，顺序固定便于 diff。 */
        val PICK_KEYS = listOf(
            "涨幅下限", "涨幅上限", "换手下限", "换手上限", "量比下限",
            "市值下限", "市值上限", "涨停窗口", "均线上方占比", "回撤上限", "成交额下限",
        )
        val SCORE_KEYS = listOf("分时强度权重", "量能权重", "动量权重", "市值权重", "可买分数")
        val BUY_KEYS = listOf("买入开始", "买入结束", "分批笔数", "追高上限", "成交额复核")
        val SELL_KEYS = listOf(
            "卖出开始", "卖出结束", "次日止盈", "次日止损", "高开离场", "低开离场",
        )
    }
}
