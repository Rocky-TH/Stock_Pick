package com.stockpick.domain.update.policy

import com.stockpick.domain.update.model.UpdateManifest

/** 清单与当前安装版本的关系；OLDRE / SAME 不该出现"去升级"按钮。 */
enum class UpdateVerdict {
    NEWER,
    SAME,
    OLDER,
}

/**
 * 升级判定：只做纯数据比较，不碰 Android。
 *
 * 覆盖安装（而不是卸载重装）要同时满足三件事：同一个 applicationId、同一个签名证书、
 * versionCode 不小于已装版本。前两条由 app 层的包信息检查负责，这里只管版本号这一条——
 * 以及把「多大包、摘要对不对」这类展示与校验逻辑集中在一处，方便单测。
 */
object UpdatePolicy {
    private const val BYTES_PER_KB = 1024L
    private const val BYTES_PER_MB = BYTES_PER_KB * BYTES_PER_KB
    private const val ONE_DECIMAL = "%.1f"
    private const val NO_DECIMAL = "%.0f"

    fun verdict(currentCode: Int, manifest: UpdateManifest): UpdateVerdict = when {
        manifest.versionCode > currentCode -> UpdateVerdict.NEWER
        manifest.versionCode == currentCode -> UpdateVerdict.SAME
        else -> UpdateVerdict.OLDER
    }

    /** 安装包大小：过 1 MB 保留一位小数，过 1 KB 取整到 KB，其余按字节。 */
    fun sizeText(bytes: Long?): String = when {
        bytes == null || bytes <= 0 -> "大小未知"
        bytes >= BYTES_PER_MB -> String.format(ONE_DECIMAL + " MB", bytes.toDouble() / BYTES_PER_MB)
        bytes >= BYTES_PER_KB -> String.format(NO_DECIMAL + " KB", bytes.toDouble() / BYTES_PER_KB)
        else -> "$bytes B"
    }

    /**
     * 摘要比对：清单没写 sha256 视为不校验（托管方自己保证完整性）；
     * 写了就必须一致，大小写不敏感。
     */
    fun shaMatches(expected: String?, actual: String?): Boolean {
        val want = expected?.trim()?.lowercase()?.ifBlank { null } ?: return true
        val got = actual?.trim()?.lowercase()?.ifBlank { null } ?: return false
        return want == got
    }

    /** 设备系统低于清单要求时给出可读原因，UI 直接展示。 */
    fun minSdkBlockedReason(minSdk: Int?, deviceSdk: Int): String? {
        if (minSdk == null || deviceSdk >= minSdk) return null
        return "该版本要求 Android API $minSdk，本机是 API $deviceSdk，装不了"
    }
}
