@file:Suppress("LongParameterList")

package com.stockpick.core.model

import java.time.Instant
import java.time.LocalDate

enum class Exchange { SSE, SZSE, BSE }

enum class Board { MAIN, GEM, STAR, BSE }

/** 评分等级，展示层只用这个枚举，不自己算阈值。 */
enum class ScoreGrade { A, B, C, D, E }

data class SymbolInfo(
    val code: String,
    val name: String,
    val exchange: Exchange,
    val board: Board,
    val listedAt: LocalDate,
    val industry: String? = null,
    val isSt: Boolean = false,
    val isSuspended: Boolean = false,
)

data class Quote(
    val code: String,
    val last: Double,
    val open: Double,
    val high: Double,
    val low: Double,
    val prevClose: Double,
    val volume: Long,
    val turnover: Double,
    val timestamp: Instant,
    val seq: Long? = null,
)
