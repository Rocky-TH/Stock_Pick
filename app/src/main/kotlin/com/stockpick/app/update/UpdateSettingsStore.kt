package com.stockpick.app.update

import android.content.Context
import com.stockpick.app.BuildConfig

/**
 * 升级偏好：清单地址、是否启动时自动检查、上次检查时间。
 *
 * 用 SharedPreferences 而不是塞进 manage.json：升级配置与本机安装来源有关，
 * 不该跟着股票池、策略一起备份/迁移；坏了也只影响升级页，不牵连交易数据。
 *
 * 地址分两层：用户填过的优先；没填过就用构建期内置的默认地址（`-Pstockpick.updateManifestUrl=`
 * 传给 Gradle，缺省为空字符串）。这样发布包不带内网地址，而自建分发时能开箱可用。
 */
class UpdateSettingsStore(context: Context, private val builtInUrl: String = BuildConfig.DEFAULT_MANIFEST_URL) {
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** 用户填写的地址，没填过是空串。 */
    fun manifestUrl(): String = prefs.getString(KEY_MANIFEST_URL, "").orEmpty().trim()

    /** 实际要用的地址：用户填的优先，否则回退到构建期内置默认值。 */
    fun effectiveUrl(): String = manifestUrl().ifBlank { defaultUrl() }

    /** 构建期内置的默认地址，没有就是空串。 */
    fun defaultUrl(): String = builtInUrl.trim()

    fun hasDefaultUrl(): Boolean = defaultUrl().isNotBlank()

    fun saveManifestUrl(url: String) {
        prefs.edit().putString(KEY_MANIFEST_URL, url.trim()).apply()
    }

    /** 清掉用户填的地址，下次自动回到默认地址。 */
    fun resetManifestUrl() {
        prefs.edit().remove(KEY_MANIFEST_URL).apply()
    }

    fun autoCheckEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_CHECK, true)

    fun setAutoCheckEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun lastCheckAt(): Long = prefs.getLong(KEY_LAST_CHECK_AT, 0L)

    fun markChecked(atMillis: Long) {
        prefs.edit().putLong(KEY_LAST_CHECK_AT, atMillis).apply()
    }

    private companion object {
        const val PREF_NAME = "stockpick_update"
        const val KEY_MANIFEST_URL = "manifest_url"
        const val KEY_AUTO_CHECK = "auto_check"
        const val KEY_LAST_CHECK_AT = "last_check_at"
    }
}
