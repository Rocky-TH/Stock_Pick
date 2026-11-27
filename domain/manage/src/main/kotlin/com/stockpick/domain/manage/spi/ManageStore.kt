package com.stockpick.domain.manage.spi

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageSnapshot

/** 管理配置持久化端口：null 表示"从未保存过"，由仓储决定是否落默认值。 */
interface ManageStore {
    suspend fun load(): ManageSnapshot?

    suspend fun save(snapshot: ManageSnapshot): Outcome<Unit>
}
