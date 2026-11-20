package com.stockpick.algo.api

import com.stockpick.core.common.Outcome
import com.stockpick.core.model.SymbolInfo

enum class AlgorithmCategory { TREND, VALUE, QUALITY, RISK, VOLUME, COMPOSITE, CUSTOM }

enum class AlgorithmKind {
    SINGLE_FACTOR,
    WEIGHTED_COMPOSITE,
    THRESHOLD_RULE,
    RANK_BASED,
    CUSTOM_MODEL,
}

data class AlgorithmDescriptor(
    val id: String,
    val displayName: String,
    val category: AlgorithmCategory,
    val kind: AlgorithmKind,
    val version: String,
    val minHistoryBars: Int,
)

data class ScoreInput(val universe: List<SymbolInfo>)

data class ScoredSymbol(
    val code: String,
    val raw: Double,
    val normalized: Double,
)

data class ScoreResult(
    val algorithmId: String,
    val scores: List<ScoredSymbol>,
)

/**
 * 评分算法 SPI。score 必须是纯函数：不得 IO、不得随机、不得读系统时间。
 */
interface ScoringAlgorithm {
    val descriptor: AlgorithmDescriptor

    fun score(input: ScoreInput): Outcome<ScoreResult>
}
