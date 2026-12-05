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

    data class MomentumPoint(
        val stepIndex: Int,
        val turnNumber: Int,
        val lead: Int,
        val seatIndex: Int,
        val scoreDelta: Int,
        val primaryWord: String
    )

    data class ReplayAnalytics(
        val momentumPoints: List<MomentumPoint>,
        val biggestSwingPoint: MomentumPoint?,
        val squareScoreHeatmap: Map<com.competitivewords.core.model.Coord, Int>,
        val maxSquareScore: Int
    )

    fun computeAnalytics(
        frames: List<ReplayFrame>,
        focusSeatIndex: Int = 0
    ): ReplayAnalytics {
        if (frames.isEmpty()) {
            return ReplayAnalytics(emptyList(), null, emptyMap(), 0)
        }
        val points = ArrayList<MomentumPoint>(frames.size)
        val heatmap = HashMap<com.competitivewords.core.model.Coord, Int>()
        var biggestSwing: MomentumPoint? = null
        var bestSwingMag = -1

        for (frame in frames) {
            val myScore = frame.scoresBySeat[focusSeatIndex] ?: 0
            val oppBest = frame.scoresBySeat.entries
                .filter { it.key != focusSeatIndex }
                .maxOfOrNull { it.value } ?: 0
            val lead = if (frame.scoresBySeat.size <= 1) myScore else myScore - oppBest
            val rec = frame.activeRecord
            val primaryWord = rec?.formedWords?.firstOrNull()?.word.orEmpty()
            val pt = MomentumPoint(
                stepIndex = frame.stepIndex,
                turnNumber = frame.turnNumber,
                lead = lead,
                seatIndex = rec?.seatIndex ?: focusSeatIndex,
                scoreDelta = rec?.scoreDelta ?: 0,
                primaryWord = primaryWord
            )
            points += pt
            if (rec != null) {
                val mag = kotlin.math.abs(rec.scoreDelta)
                if (mag > bestSwingMag) {
                    bestSwingMag = mag
                    biggestSwing = pt
                }
                for (fw in rec.formedWords) {
                    for (c in fw.coords) {
                        heatmap[c] = (heatmap[c] ?: 0) + fw.score
                    }
                }
            }
        }
        val maxHeat = heatmap.values.maxOrNull() ?: 0
        return ReplayAnalytics(
            momentumPoints = points,
            biggestSwingPoint = biggestSwing,
            squareScoreHeatmap = heatmap,
            maxSquareScore = maxHeat
        )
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
