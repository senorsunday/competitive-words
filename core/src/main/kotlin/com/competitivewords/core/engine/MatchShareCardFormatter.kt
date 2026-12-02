package com.competitivewords.core.engine

import com.competitivewords.core.model.Board
import com.competitivewords.core.model.MatchState

/**
 * Generates spoiler-free, social-friendly match result cards (Wordle-style emoji grid +
 * ranked scores, best word score, and Daily Challenge date header) for sharing in messages.
 */
object MatchShareCardFormatter {

    data class ShareCardInput(
        val rulesetName: String,
        val boardWidth: Int,
        val boardHeight: Int,
        val topologyLabel: String,
        val rankedScores: List<Pair<String, Int>>, // (displayName, score) descending
        val highestWordScore: Int,
        val totalTurns: Int,
        val board: Board?,
        val dailyIsoDate: String? = null
    )

    fun fromMatchState(
        state: MatchState,
        dailyIsoDate: String? = null
    ): ShareCardInput {
        val ranked = state.seats
            .map { seat -> seat.displayName to (state.scores[seat.seatIndex] ?: 0) }
            .sortedByDescending { it.second }
        val bestWordScore = state.turnHistory.flatMap { it.formedWords }.maxOfOrNull { it.score } ?: 0
        return ShareCardInput(
            rulesetName = state.ruleset.name,
            boardWidth = state.ruleset.boardWidth,
            boardHeight = state.ruleset.boardHeight,
            topologyLabel = state.ruleset.topology.label,
            rankedScores = ranked,
            highestWordScore = bestWordScore,
            totalTurns = state.turnHistory.size,
            board = state.board,
            dailyIsoDate = dailyIsoDate
        )
    }

    fun format(input: ShareCardInput): String = buildString {
        if (!input.dailyIsoDate.isNullOrBlank()) {
            append("📅 Competitive Words Daily — ").append(input.dailyIsoDate).append('\n')
        } else {
            append("🏆 Competitive Words\n")
        }
        append(input.rulesetName)
            .append(" (").append(input.boardWidth).append('×').append(input.boardHeight)
            .append(' ').append(input.topologyLabel).append(")\n")

        val topScore = input.rankedScores.firstOrNull()?.second ?: 0
        input.rankedScores.forEachIndexed { idx, (name, score) ->
            val medal = when {
                score == topScore && idx == 0 -> "🥇"
                idx == 1 -> "🥈"
                idx == 2 -> "🥉"
                else -> "•"
            }
            append(medal).append(' ').append(name).append(": ").append(score).append(" pts\n")
        }
        append("✨ Best word: ").append(input.highestWordScore)
            .append(" pts  •  ").append(input.totalTurns).append(" turns\n")

        input.board?.let { board ->
            append('\n')
            append(renderEmojiMiniGrid(board, gridSize = 5))
        }
    }.trimEnd()

    /**
     * Generates a spoiler-free share card for a finished Duplicate Mode session.
     */
    fun formatDuplicateCard(session: DuplicateMatchEngine.DuplicateSession): String = buildString {
        append("⚡ Competitive Words Duplicate\n")
        append(session.ruleset.name)
            .append(" (").append(session.ruleset.boardWidth).append('×').append(session.ruleset.boardHeight)
            .append(' ').append(session.ruleset.topology.label).append(")\n")
        append("🎯 Efficiency: ").append(session.efficiencyPercent).append("%  •  ")
            .append(session.history.size).append(" rounds\n")
        append("👤 You: ").append(session.humanTotalScore).append(" pts  vs  🤖 AI Lv.")
            .append(session.aiTier).append(": ").append(session.aiTotalScore).append(" pts\n\n")
        append(renderEmojiMiniGrid(session.board, gridSize = 5))
    }.trimEnd()

    /**
     * Downsamples any board size to a compact [gridSize]x[gridSize] spoiler-free emoji heat grid.
     */
    fun renderEmojiMiniGrid(board: Board, gridSize: Int = 5): String {
        val rows = gridSize.coerceIn(3, 7)
        val cols = gridSize.coerceIn(3, 7)
        return buildString {
            for (r in 0 until rows) {
                val y0 = (r * board.height) / rows
                val y1 = (((r + 1) * board.height) / rows).coerceAtLeast(y0 + 1).coerceAtMost(board.height)
                for (c in 0 until cols) {
                    val x0 = (c * board.width) / cols
                    val x1 = (((c + 1) * board.width) / cols).coerceAtLeast(x0 + 1).coerceAtMost(board.width)
                    var tilesInBucket = 0
                    var highPtTile = false
                    for (y in y0 until y1) {
                        for (x in x0 until x1) {
                            val pt = board.placedTiles[com.competitivewords.core.model.Coord(x, y)]
                            if (pt != null) {
                                tilesInBucket++
                                if (pt.tile.points >= 4) highPtTile = true
                            }
                        }
                    }
                    val area = ((x1 - x0) * (y1 - y0)).coerceAtLeast(1)
                    val density = tilesInBucket.toDouble() / area.toDouble()
                    val emoji = when {
                        tilesInBucket == 0 -> "⬜"
                        highPtTile || density >= 0.65 -> "🟨"
                        density >= 0.30 -> "🟩"
                        else -> "🟦"
                    }
                    append(emoji)
                }
                if (r < rows - 1) append('\n')
            }
        }
    }
}
