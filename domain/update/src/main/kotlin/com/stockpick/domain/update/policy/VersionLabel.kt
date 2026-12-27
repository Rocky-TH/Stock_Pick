package com.stockpick.domain.update.policy

/**
 * 版本号的三段式展示：前两段是正式版本号，第三段是 Beta 序号。
 *
 * 约定（与 README「版本演进规则」一致）：
 * - 发布版第三段归 0：`1.0.0` → `V1.0`、`1.1.0` → `V1.1`、`2.0.0` → `V2.0`
 * - Beta 版第三段从 1 累加：`1.0.3-Beta` → `V1.0 Beta3`（正式号不变，Beta 序号即第三段）
 *
 * 解析失败（不是三段数字、或第三段不是整数）时原样返回入参，避免展示层崩在奇怪的自定义版本名上。
 */
object VersionLabel {
    /** 第三段为 0 表示这是发布版，不是 Beta。 */
    private const val RELEASE_PATCH = 0
    private const val BETA_PREFIX = " Beta"

    private val PATTERN =
        Regex("""^(?<major>\d+)\.(?<minor>\d+)\.(?<patch>\d+)(?:[-_+ ].*)?$""")

    fun of(versionName: String): String {
        val raw = versionName.trim()
        val groups = PATTERN.matchEntire(raw)?.groups ?: return raw
        val patch = groups["patch"]?.value?.toIntOrNull() ?: return raw
        val base = "V${groups["major"]?.value}.${groups["minor"]?.value}"
        return if (patch == RELEASE_PATCH) base else base + BETA_PREFIX + patch
    }
}
