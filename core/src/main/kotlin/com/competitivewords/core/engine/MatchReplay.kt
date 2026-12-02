package com.competitivewords.core.engine

import com.competitivewords.core.model.Board
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord

/**
 * Pure-Kotlin match replay builder and shareable text recap formatter (Issue #16).
 */
object MatchReplay {

    data class ReplayFrame(
        val stepIndex: Int,
        val turnNumber: Int,
        val board: Board,
        val scoresBySeat: Map<Int, Int>,
        val highlightedTurnNumber: Int?,
        val activeRecord: TurnRecord?
    )

    /**
     * Reconstructs turn-by-turn replay frames from a completed match's [finalBoard] and [playRecords].
     *
     * Frame 0 is the empty starting board (all scores 0).
     * Frame k (1..N) contains all tiles placed on or before `playRecords[k - 1].turnNumber`
     * with cumulative per-seat scores and `highlightedTurnNumber` set to that turn's number.
     */
    fun buildFrames(
        finalBoard: Board,
        playRecords: List<TurnRecord>,
        seatIndices: Collection<Int>
    ): List<ReplayFrame> {
        val sortedRecords = playRecords.sortedBy { it.turnNumber }
        val baseScores = LinkedHashMap<Int, Int>().apply {
            for (s in seatIndices.sorted()) put(s, 0)
            for (r in sortedRecords) putIfAbsent(r.seatIndex, 0)
        }

        val frames = ArrayList<ReplayFrame>(sortedRecords.size + 1)
        frames.add(
            ReplayFrame(
                stepIndex = 0,
                turnNumber = 0,
                board = finalBoard.copy(placedTiles = emptyMap()),
                scoresBySeat = baseScores.toMap(),
                highlightedTurnNumber = null,
                activeRecord = null
            )
        )

        val runningScores = LinkedHashMap(baseScores)
        for ((idx, rec) in sortedRecords.withIndex()) {
            runningScores[rec.seatIndex] = (runningScores[rec.seatIndex] ?: 0) + rec.scoreDelta
            val tilesUpToTurn = finalBoard.placedTiles.filterValues { it.placedOnTurn <= rec.turnNumber }
            frames.add(
                ReplayFrame(
                    stepIndex = idx + 1,
                    turnNumber = rec.turnNumber,
                    board = finalBoard.copy(placedTiles = tilesUpToTurn),
                    scoresBySeat = runningScores.toMap(),
                    highlightedTurnNumber = rec.turnNumber,
                    activeRecord = rec
                )
            )
        }
        return frames
    }

    /**
     * Formats a clean plain-text match summary suitable for sharing via Android's share sheet or clipboard.
     */
    fun formatShareSummary(
        rulesetName: String,
        boardSizeLabel: String,
        topologyLabel: String,
        playerNamesBySeat: Map<Int, String>,
        finalScores: Map<Int, Int>,
        highestWord: String,
        highestWordScore: Int,
        totalTurns: Int,
        endReason: String,
        playRecords: List<TurnRecord> = emptyList()
    ): String = buildString {
        appendLine("Competitive Words — $rulesetName ($boardSizeLabel $topologyLabel)")
        val ranked = playerNamesBySeat.entries.sortedByDescending { finalScores[it.key] ?: 0 }
        val topScore = ranked.firstOrNull()?.let { finalScores[it.key] ?: 0 } ?: 0
        for ((idx, entry) in ranked.withIndex()) {
            val sc = finalScores[entry.key] ?: 0
            val medal = if (sc == topScore) "🏆 " else ""
            appendLine("#${idx + 1} $medal${entry.value}: $sc pts")
        }
        if (highestWord.isNotBlank() && highestWordScore > 0) {
            appendLine("Best Word: $highestWord (+$highestWordScore pts)")
        }
        appendLine("Turns: $totalTurns — $endReason")
        if (playRecords.isNotEmpty()) {
            appendLine()
            appendLine("Plays:")
            for (rec in playRecords.sortedBy { it.turnNumber }) {
                val actor = playerNamesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"
                when (val a = rec.action) {
                    is TurnAction.PlayWords -> {
                        val words = rec.formedWords.joinToString(" + ") { it.word }
                        appendLine("  #${rec.turnNumber} $actor: $words (+${rec.scoreDelta})")
                    }
                    is TurnAction.TileSwap -> appendLine("  #${rec.turnNumber} $actor: swapped ${a.tileIds.size}")
                    is TurnAction.Pass -> appendLine("  #${rec.turnNumber} $actor: passed")
                    is TurnAction.Resign -> appendLine("  #${rec.turnNumber} $actor: resigned")
                }
            }
        }
    }.trimEnd()
}
