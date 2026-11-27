package com.stockpick.app.di

import android.content.Context
import com.stockpick.data.manage.store.JsonManageStore
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.manage.spi.ManageStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/** 管理配置装配：数据源 / 股票池 / 策略共用 `filesDir/manage/manage.json`。 */
@Module
@InstallIn(SingletonComponent::class)
object ManageModule {
    @Provides
    @Singleton
    fun manageStore(@ApplicationContext context: Context): ManageStore =
        JsonManageStore.create(File(File(context.filesDir, "manage"), JsonManageStore.FILE_NAME))

    @Provides
    @Singleton
    fun manageRepository(store: ManageStore): ManageRepository = ManageRepository(store)
}
