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

/** 选源结果：首选 + 降级链 + 剔除原因，全部可解释。 */
data class ElectionResult(
    val primary: SourceScore?,
    val fallbacks: List<SourceScore>,
    val excluded: List<ExcludedSource>,
    val required: Set<Capability>,
    val degradedStart: Boolean,
    val atEpochMs: Long,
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
    fun elect(
        scores: List<SourceScore>,
        required: Set<Capability>,
        nowMs: Long,
    ): ElectionResult {
        val excluded = mutableListOf<ExcludedSource>()
        val eligible = scores.filter { score ->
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

        val usable = eligible.filter { it.total >= config.hardFloorScore }
        val dropped = eligible - usable
        dropped.forEach { excluded += ExcludedSource(it.sourceId, "score below hard floor: ${it.total}") }

        val primary = usable.firstOrNull()
        val fallbacks = usable.drop(1)
            .filter { it.total >= config.minFallbackScore }
            .take(config.maxFallbacks)

        return ElectionResult(
            primary = primary,
            fallbacks = fallbacks,
            excluded = excluded,
            required = required,
            degradedStart = primary != null && primary.total < config.minSelectableScore,
            atEpochMs = nowMs,
        )
    }

    private companion object {
        val ORDER: Comparator<SourceScore> = compareByDescending<SourceScore> { it.total }
            .thenBy { it.descriptor.expectedLatencyMs }
            .thenBy { it.sourceId }
    }
}
