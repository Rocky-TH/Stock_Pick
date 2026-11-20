package com.stockpick.engine.score

import com.stockpick.algo.api.ScoringAlgorithm

/** 打分引擎骨架：只负责按注册表分发，不含具体算法逻辑（OCP）。 */
class ScoreEngine(private val algorithms: List<ScoringAlgorithm>) {

    fun availableAlgorithmIds(): List<String> = algorithms.map { it.descriptor.id }
}
