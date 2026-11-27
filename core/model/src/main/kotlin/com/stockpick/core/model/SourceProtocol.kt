package com.stockpick.core.model

/**
 * 自定义数据源的报文协议。放在 core:model 是因为管理域与取数适配器都要用到，
 * 由数据层解析、配置层只负责存枚举名。
 */
enum class SourceProtocol(val label: String) {
    TENCENT_TEXT("腾讯文本"),
    JSON_ALIAS("JSON 别名"),
}
