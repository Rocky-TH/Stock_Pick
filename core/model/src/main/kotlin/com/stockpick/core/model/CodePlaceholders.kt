package com.stockpick.core.model

/**
 * URL 模板里的代码占位符。三种平台编码共用一种模板语法：
 * - [TENCENT] → `sh600519,sz000001`
 * - [SECID] → `1.600519,0.000001`
 * - [XQ] → `SH600519,SZ000001`
 */
object CodePlaceholders {
    const val TENCENT = "{code}"
    const val SECID = "{secid}"
    const val XQ = "{xqcode}"
    val ALL: Set<String> = setOf(TENCENT, SECID, XQ)
}
