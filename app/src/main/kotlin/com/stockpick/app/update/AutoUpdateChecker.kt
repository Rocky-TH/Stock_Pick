package com.stockpick.app.update

import android.os.Build
import com.stockpick.core.common.Outcome
import com.stockpick.domain.update.model.UpdateManifest
import com.stockpick.domain.update.policy.AutoCheckPolicy
import com.stockpick.domain.update.policy.UpdatePolicy
import com.stockpick.domain.update.policy.UpdateVerdict

/**
 * 启动时的静默检查：满足节流条件才发一次清单请求，只在「有更高版本且 minSdk 允许」时回结果。
 *
 * 三条克制原则：不下载、不弹窗、失败不报错。网络不通或清单坏了就当没这回事，
 * 具体升不升仍由用户在升级页决定；「我的」页只多一行提示。
 */
class AutoUpdateChecker(
    private val manager: UpdateManager,
    private val settings: UpdateSettingsStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun check(): UpdateManifest? {
        val url = settings.effectiveUrl()
        val gateOpen = AutoCheckPolicy.shouldCheck(
            nowMillis = clock(),
            lastCheckMillis = settings.lastCheckAt(),
            enabled = settings.autoCheckEnabled(),
            hasUrl = url.isNotBlank(),
        )
        if (!gateOpen) return null
        val manifest = when (val result = manager.fetchManifest(url)) {
            is Outcome.Success -> result.data
            is Outcome.Failure -> return null
        }
        // 只有真的取到清单才记时间：网络失败说明这一次不算数，下次启动还要再试
        settings.markChecked(clock())
        val newer = UpdatePolicy.verdict(manager.currentVersionCode, manifest) == UpdateVerdict.NEWER
        val allowed = UpdatePolicy.minSdkBlockedReason(manifest.minSdk, Build.VERSION.SDK_INT) == null
        return manifest.takeIf { newer && allowed }
    }
}
