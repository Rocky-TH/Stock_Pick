package com.stockpick.app.update

import android.content.Context

/**
 * 升级偏好：目前只有一个「清单地址」。
 *
 * 用 SharedPreferences 而不是塞进 manage.json：升级配置与本机安装来源有关，
 * 不该跟着股票池、策略一起备份/迁移；坏了也只影响升级页，不牵连交易数据。
 */
class UpdateSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun manifestUrl(): String = prefs.getString(KEY_MANIFEST_URL, "").orEmpty()

    fun saveManifestUrl(url: String) {
        prefs.edit().putString(KEY_MANIFEST_URL, url.trim()).apply()
    }

    private companion object {
        const val PREF_NAME = "stockpick_update"
        const val KEY_MANIFEST_URL = "manifest_url"
    }
}
