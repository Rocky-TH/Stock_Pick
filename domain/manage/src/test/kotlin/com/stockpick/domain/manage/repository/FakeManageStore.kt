package com.stockpick.domain.manage.repository

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.spi.ManageStore

/** 内存仓储桩：记录落盘次数与最后一次快照，可切换为写失败。 */
class FakeManageStore(
    var current: ManageSnapshot? = null,
    var failOnSave: Boolean = false,
) : ManageStore {
    var saveCount: Int = 0
        private set

    override suspend fun load(): ManageSnapshot? = current

    override suspend fun save(snapshot: ManageSnapshot): Outcome<Unit> {
        if (failOnSave) return Outcome.Failure(AppError.StorageFailure("disk full"))
        current = snapshot
        saveCount++
        return Outcome.Success(Unit)
    }
}
