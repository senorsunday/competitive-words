package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiDifficulty

/**
 * Tracks persistent AI Ladder progression (Level 1 -> Level 12) and Best-of-N Series state.
 */
data class AiLadderProgress(
    val beatenLevels: Set<Int> = emptySet()
) {
    val totalLevels: Int get() = AiDifficulty.MAX_LEVEL
    val clearedCount: Int get() = beatenLevels.count { it in AiDifficulty.MIN_LEVEL..AiDifficulty.MAX_LEVEL }
    val completionFraction: Float get() = clearedCount.toFloat() / totalLevels.toFloat()
    val nextTargetLevel: Int
        get() = (AiDifficulty.MIN_LEVEL..AiDifficulty.MAX_LEVEL).firstOrNull { it !in beatenLevels }
            ?: AiDifficulty.MAX_LEVEL
    val isAllCleared: Boolean get() = clearedCount >= totalLevels

    fun withLevelBeaten(level: Int): AiLadderProgress =
        if (level in AiDifficulty.MIN_LEVEL..AiDifficulty.MAX_LEVEL) {
            copy(beatenLevels = beatenLevels + level)
        } else {
            this
        }
}

data class BestOfSeriesState(
    val opponentLabel: String,
    val aiTier: Int,
    val targetWins: Int = 2, // Best of 3 => first to 2 wins
    val humanWins: Int = 0,
    val opponentWins: Int = 0,
    val draws: Int = 0,
    val recordedMatchIds: Set<String> = emptySet(),
    /** The game of the series being played now; results of any other match don't count. */
    val currentMatchId: String? = null
) {
    val bestOfTotal: Int get() = targetWins * 2 - 1
    val gamesPlayed: Int get() = humanWins + opponentWins + draws
    val isComplete: Boolean get() = humanWins >= targetWins || opponentWins >= targetWins
    val humanWonSeries: Boolean get() = humanWins >= targetWins

    fun includes(matchId: String): Boolean = matchId == currentMatchId || matchId in recordedMatchIds

    fun recordOutcome(matchId: String, humanWon: Boolean, isDraw: Boolean): BestOfSeriesState {
        if (matchId in recordedMatchIds || isComplete) return this
        if (currentMatchId != null && matchId != currentMatchId) return this
        val effectiveHumanWin = humanWon && !isDraw
        return copy(
            humanWins = humanWins + if (effectiveHumanWin) 1 else 0,
            opponentWins = opponentWins + if (!effectiveHumanWin && !isDraw) 1 else 0,
            draws = draws + if (isDraw) 1 else 0,
            recordedMatchIds = recordedMatchIds + matchId
        )
    }
}
