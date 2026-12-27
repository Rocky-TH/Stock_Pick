package com.stockpick.domain.manage.model

/**
 * 尾盘定时扫描的池口径：**全部自建池**。
 *
 * M27 起，「所有股票池」就是字面意思 —— 用户建了几个池，尾盘就扫几个池的并集。
 * 之前的实现是「绑了尾盘战法（`strategyIds` 含 `stg-tail`）的池 + 一条策略都没绑的池」，
 * 结果是只绑了盘中五类的池被静默排除：用户明明有 2 个池，报告里却写「参与 1/2 个池」。
 *
 * 现在绑定尾盘战法只表示「这个池也想按尾盘口径看」，不再收窄扫描范围；
 * 要只扫某一个池，就在卡片的定时范围 chip 里选那个池（`TailConfig.poolId` 记单池 id）。
 *
 * 内置只读池（`PoolKind` 非 `CUSTOM`）不参与：M7 之后已无内置池，这里保留判定以防回退。
 */
fun tailScopePools(pools: List<StockPool>): List<StockPool> = pools.filter { it.kind == PoolKind.CUSTOM }
