package com.stockpick.domain.market.selection

import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.ScoreState
import com.stockpick.domain.market.model.SourceScore

/** 选源参数。阈值集中在这里，避免散落在逻辑里。 */
data class ElectionConfig(
    val minSelectableScore: Double = 40.0,
    val minFallbackScore: Double = 25.0,
    val hardFloorScore: Double = 10.0,
    val maxFallbacks: Int = 2,
) {
    init {
        require(minSelectableScore in SCORE_FLOOR..SCORE_CEIL) { "minSelectableScore must be in 0..100" }
        require(minFallbackScore in 0.0..minSelectableScore) { "minFallbackScore must be <= minSelectableScore" }
        require(hardFloorScore in 0.0..minFallbackScore) { "hardFloorScore must be <= minFallbackScore" }
        require(maxFallbacks >= 0) { "maxFallbacks must be non-negative" }
    }

    companion object {
        const val SCORE_FLOOR = 0.0
        const val SCORE_CEIL = 100.0
    }
}

data class ExcludedSource(val sourceId: String, val reason: String)

/** 一次选源请求：分数、所需能力、时刻，以及管理页可选的钉选源。 */
data class ElectionRequest(
    val scores: List<SourceScore>,
    val required: Set<Capability>,
    val nowMs: Long,
    val pinnedId: String? = null,
)

/** 选源结果：首选 + 降级链 + 剔除原因，全部可解释。`manual` 表示本次由用户钉选决定。 */
data class ElectionResult(
    val primary: SourceScore?,
    val fallbacks: List<SourceScore>,
    val excluded: List<ExcludedSource>,
    val required: Set<Capability>,
    val degradedStart: Boolean,
    val atEpochMs: Long,
    val manual: Boolean = false,
) {
    val chain: List<SourceScore> get() = listOfNotNull(primary) + fallbacks
}

/**
 * 启动选源策略：能力硬过滤 → 分数排序 → 首选 + 备选链。
 *
 * 规则：
 * 1. `capabilities` 不覆盖所需能力的一律剔除（不做"降级凑合"）
 * 2. `DISABLED` 状态剔除
 * 3. 最高分源即使低于 `minSelectableScore` 仍作为首选，但标记 degradedStart
 * 4. 低于 `hardFloorScore` 视为不可用，宁可无源也不返回确定会失败的源
 */
class SourceElectionPolicy(
    private val config: ElectionConfig = ElectionConfig(),
) {
    /** 兼容自动选源的最小入口。 */
    fun elect(scores: List<SourceScore>, required: Set<Capability>, nowMs: Long): ElectionResult =
        elect(ElectionRequest(scores, required, nowMs))

    fun elect(request: ElectionRequest): ElectionResult {
        val excluded = mutableListOf<ExcludedSource>()
        val eligible = filterEligible(request.scores, request.required, excluded)
        val usable = filterUsable(eligible, excluded)
        val pin = resolve(request, usable, excluded)
        val primary = pin ?: usable.firstOrNull()
        val fallbacks = usable.filterNot { it.sourceId == primary?.sourceId }
            .filter { it.total >= config.minFallbackScore }
            .take(config.maxFallbacks)

        return ElectionResult(
            primary = primary,
            fallbacks = fallbacks,
            excluded = excluded,
            required = request.required,
            degradedStart = primary != null && primary.total < config.minSelectableScore,
            atEpochMs = request.nowMs,
            manual = pin != null,
        )
    }

    /** 钉选解析：可用则作为手动首选；不可用记原因并回落自动排序。 */
    private fun resolve(
        request: ElectionRequest,
        usable: List<SourceScore>,
        excluded: MutableList<ExcludedSource>,
    ): SourceScore? {
        val pinnedId = request.pinnedId ?: return null
        val matched = usable.firstOrNull { it.sourceId == pinnedId }
        if (matched == null) {
            val known = request.scores.any { it.sourceId == pinnedId }
            val reason = if (known) "pinned source not usable" else "pinned source unknown"
            excluded += ExcludedSource(pinnedId, reason)
        }
        return matched
    }

    private fun filterEligible(
        scores: List<SourceScore>,
        required: Set<Capability>,
        excluded: MutableList<ExcludedSource>,
    ): List<SourceScore> = scores.filter { score ->
        val missing = required - score.descriptor.capabilities
        when {
            score.state == ScoreState.DISABLED -> {
                excluded += ExcludedSource(score.sourceId, "disabled")
                false
            }
            missing.isNotEmpty() -> {
                excluded += ExcludedSource(score.sourceId, "missing capabilities: ${missing.joinToString()}")
                false
            }
            else -> true
        }
    }.sortedWith(ORDER)

    private fun filterUsable(
        eligible: List<SourceScore>,
        excluded: MutableList<ExcludedSource>,
    ): List<SourceScore> {
        val usable = eligible.filter { it.total >= config.hardFloorScore }
        (eligible - usable).forEach { excluded += ExcludedSource(it.sourceId, "score below hard floor: ${it.total}") }
        return usable
    }

    private companion object {
        val ORDER: Comparator<SourceScore> = compareByDescending<SourceScore> { it.total }
            .thenBy { it.descriptor.expectedLatencyMs }
            .thenBy { it.sourceId }
    }
}



