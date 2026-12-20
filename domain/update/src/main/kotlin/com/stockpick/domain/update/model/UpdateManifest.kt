package com.stockpick.domain.update.model

/**
 * 升级清单：托管在任意静态地址上的一个 JSON 文件，字段名与常见更新服务（如自建 OSS）保持一致。
 *
 * 只描述"有没有新版本、从哪下、下多大的包、包该长什么样"，不描述怎么装——
 * 安装是 Android 平台能力，留在 app 层。
 */
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sizeBytes: Long? = null,
    val sha256: String? = null,
    val notes: String = "",
    val minSdk: Int? = null,
) {
    init {
        require(versionCode > 0) { "versionCode must be positive" }
        require(versionName.isNotBlank()) { "versionName must not be blank" }
        require(apkUrl.isNotBlank()) { "apkUrl must not be blank" }
    }

    /** 摘要统一小写，便于和下载后算出的十六进制串直接比较。 */
    val normalizedSha256: String? get() = sha256?.trim()?.lowercase()?.ifBlank { null }
}
