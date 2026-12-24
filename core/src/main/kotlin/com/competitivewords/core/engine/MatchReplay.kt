package com.competitivewords.core.engine

import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.RemovedTileRecord
import com.competitivewords.core.model.ExecutedBoardShift
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.ScheduledBoardShift
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.ScoreAdjustmentRecord
import com.competitivewords.core.model.TurnRecord
import com.competitivewords.core.platform.CorePlatform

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
     *
     * When [shiftHistory] is non-empty (Shifty Mode), frames are reconstructed forward turn-by-turn
     * by placing each turn's tiles at their original coordinates and replaying each historical shift
     * after its trigger turn so earlier turns show tiles in their true pre-shift positions.
     */
    /**
     * The board as it stood when turn [turnNumber] began: plays, blasts and shifts from earlier
     * turns only. Unlike the last replay frame, a shift triggered by a later pass or swap is not applied.
     */
    fun boardBeforeTurn(
        finalBoard: Board,
        playRecords: List<TurnRecord>,
        turnNumber: Int,
        shiftHistory: List<ExecutedBoardShift> = emptyList(),
        removedTiles: List<RemovedTileRecord> = emptyList()
    ): Board {
        val earlierPlays = playRecords.filter { it.turnNumber < turnNumber }
        val earlierShifts = shiftHistory.filter { it.executedAfterTurnNumber < turnNumber }
        val earlierRemovals = removedTiles.filter { it.removedOnTurn < turnNumber }
        // Tiles placed from this turn on aren't on the board yet; blasts from this turn on haven't happened.
        val laterRemovals = removedTiles.filter { it.removedOnTurn >= turnNumber && it.placed.placedOnTurn < turnNumber }
        val frames = buildFrames(
            finalBoard = finalBoard.copy(placedTiles = finalBoard.placedTiles + laterRemovals.associate { it.placed.coord to it.placed }),
            playRecords = earlierPlays,
            seatIndices = earlierPlays.map { it.seatIndex }.distinct(),
            shiftHistory = earlierShifts,
            removedTiles = earlierRemovals,
            // Final positions include every shift and every later blank exchange (which keeps the
            // square's original turn), so rebuild from placements whenever there were any.
            forceForwardReconstruction = shiftHistory.isNotEmpty() || playRecords.any {
                (it.action as? TurnAction.PlayWords)?.blankExchanges?.isNotEmpty() == true
            }
        )
        return frames.last().board
    }

    fun buildFrames(
        finalBoard: Board,
        playRecords: List<TurnRecord>,
        seatIndices: Collection<Int>,
        shiftHistory: List<ExecutedBoardShift> = emptyList(),
        /** Score changes outside turn records (clock penalties), applied from the turn they happened. */
        scoreAdjustments: List<ScoreAdjustmentRecord> = emptyList(),
        /** Tiles removed mid-match (bomb blasts); shown on frames before the turn that removed them. */
        removedTiles: List<RemovedTileRecord> = emptyList(),
        forceForwardReconstruction: Boolean = false,
        /** Passes, swaps and resignations: they get no frame, but their score changes (a bomb
         *  penalty on a pass) count from their turn, like [scoreAdjustments]. */
        nonPlayRecords: List<TurnRecord> = emptyList()
    ): List<ReplayFrame> {
        val sortedRecords = playRecords.sortedBy { it.turnNumber }
        val nonPlayAdjustments = nonPlayRecords
            .filter { it.action !is TurnAction.PlayWords && it.scoreDelta != 0 }
            .map { ScoreAdjustmentRecord(turnNumber = it.turnNumber, seatIndex = it.seatIndex, delta = it.scoreDelta) }
        val sortedAdjustments = (scoreAdjustments + nonPlayAdjustments).sortedBy { it.turnNumber }
        var adjustmentCursor = 0
        val baseScores = LinkedHashMap<Int, Int>().apply {
            for (s in seatIndices.sorted()) put(s, 0)
            for (r in sortedRecords) if (r.seatIndex !in this) put(r.seatIndex, 0)
        }

        val frames = ArrayList<ReplayFrame>(sortedRecords.size + 1)
        val emptyBoard = finalBoard.copy(placedTiles = emptyMap())
        frames.add(
            ReplayFrame(
                stepIndex = 0,
                turnNumber = 0,
                board = emptyBoard,
                scoresBySeat = baseScores.toMap(),
                highlightedTurnNumber = null,
                activeRecord = null
            )
        )

        val runningScores = LinkedHashMap(baseScores)
        // A penalty during turn N belongs to turn N's frame (or the next play's, if turn N wasn't a play).
        fun applyAdjustmentsUpTo(turnNumber: Int) {
            while (adjustmentCursor < sortedAdjustments.size && sortedAdjustments[adjustmentCursor].turnNumber <= turnNumber) {
                val adj = sortedAdjustments[adjustmentCursor++]
                runningScores[adj.seatIndex] = (runningScores[adj.seatIndex] ?: 0) + adj.delta
            }
        }
        val hasBlankExchanges = sortedRecords.any {
            (it.action as? TurnAction.PlayWords)?.blankExchanges?.isNotEmpty() == true
        }
        if (shiftHistory.isEmpty() && !hasBlankExchanges && !forceForwardReconstruction) {
            for ((idx, rec) in sortedRecords.withIndex()) {
                applyAdjustmentsUpTo(rec.turnNumber)
                runningScores[rec.seatIndex] = (runningScores[rec.seatIndex] ?: 0) + rec.scoreDelta
                val tilesUpToTurn = LinkedHashMap<Coord, PlacedTile>()
                for (r in removedTiles) {
                    if (r.placed.placedOnTurn <= rec.turnNumber && r.removedOnTurn > rec.turnNumber) {
                        tilesUpToTurn[r.placed.coord] = r.placed
                    }
                }
                for ((c, t) in finalBoard.placedTiles) if (t.placedOnTurn <= rec.turnNumber) tilesUpToTurn[c] = t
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
            // Tiles blasted after the last play (on a pass or swap): end on the board as it finished.
            val lastTurn = sortedRecords.lastOrNull()?.turnNumber
            if (lastTurn != null && removedTiles.any { it.removedOnTurn > lastTurn && it.placed.placedOnTurn <= lastTurn }) {
                applyAdjustmentsUpTo(Int.MAX_VALUE)
                frames.add(
                    ReplayFrame(
                        stepIndex = frames.size,
                        turnNumber = removedTiles.maxOf { it.removedOnTurn },
                        board = finalBoard,
                        scoresBySeat = runningScores.toMap(),
                        highlightedTurnNumber = null,
                        activeRecord = null
                    )
                )
            }
            return frames
        }

        // Forward reconstruction for Shifty matches: apply historical placements and shifts in order.
        val sortedShifts = shiftHistory.sortedBy { it.executedAfterTurnNumber }
        val finalTilesById = removedTiles.map { it.placed }.associateBy { it.tile.id } +
            finalBoard.placedTiles.values.associateBy { it.tile.id }
        var currentBoard = emptyBoard
        val sortedRemovals = removedTiles.sortedBy { it.removedOnTurn }
        var removalCursor = 0
        fun applyRemovalsUpTo(turnNumber: Int) {
            val coords = HashSet<Coord>()
            while (removalCursor < sortedRemovals.size && sortedRemovals[removalCursor].removedOnTurn <= turnNumber) {
                coords.add(sortedRemovals[removalCursor++].placed.coord)
            }
            if (coords.isNotEmpty()) currentBoard = currentBoard.withoutPlacements(coords)
        }
        var shiftCursor = 0

        fun applyShiftsUpTo(maxExecutedAfterTurn: Int) {
            while (shiftCursor < sortedShifts.size &&
                sortedShifts[shiftCursor].executedAfterTurnNumber <= maxExecutedAfterTurn
            ) {
                val ex = sortedShifts[shiftCursor++]
                val scheduled = ScheduledBoardShift(
                    axis = ex.axis,
                    index = ex.index,
                    direction = ex.direction,
                    triggerAfterTurnNumber = ex.executedAfterTurnNumber,
                    kind = ex.kind,
                    ringMinX = ex.ringMinX,
                    ringMinY = ex.ringMinY,
                    ringSize = ex.ringSize
                )
                currentBoard = ShiftyBoardEngine.applyShift(
                    board = currentBoard,
                    shift = scheduled,
                    executedAfterTurnNumber = ex.executedAfterTurnNumber
                ).first
            }
        }

        for ((idx, rec) in sortedRecords.withIndex()) {
            // Apply any shifts triggered after non-play turns strictly before this turn.
            applyShiftsUpTo(rec.turnNumber - 1)
            applyRemovalsUpTo(rec.turnNumber - 1)
            applyAdjustmentsUpTo(rec.turnNumber)
            runningScores[rec.seatIndex] = (runningScores[rec.seatIndex] ?: 0) + rec.scoreDelta

            val play = rec.action as? TurnAction.PlayWords
            if (play != null) {
                // Handle blank exchanges before placing tiles
                if (play.blankExchanges.isNotEmpty()) {
                    val updatedTiles = LinkedHashMap(currentBoard.placedTiles)
                    for (ex in play.blankExchanges) {
                        val existing = updatedTiles[ex.boardCoord]
                        val replacement = finalTilesById[ex.rackTileId]?.tile
                        if (existing != null && replacement != null) {
                            updatedTiles[ex.boardCoord] = existing.copy(tile = replacement)
                        }
                    }
                    currentBoard = currentBoard.copy(placedTiles = updatedTiles)
                }

                val snapshotByCoord = rec.formedWords
                    .flatMap { it.tileSnapshots }
                    .associateBy { it.coord }
                val placedForTurn = play.placements.mapNotNull { inp ->
                    val baseTile = finalTilesById[inp.tileId]?.tile
                    val resolvedTile = when {
                        baseTile != null -> {
                            val turnAssigned = inp.assignedBlankSymbol?.takeIf { it.isNotBlank() }?.uppercase()
                            if (baseTile.isBlank && turnAssigned != null) {
                                baseTile.copy(assignedBlankSymbol = turnAssigned)
                            } else {
                                baseTile
                            }
                        }
                        snapshotByCoord[inp.coord] != null -> {
                            val snap = snapshotByCoord.getValue(inp.coord)
                            Tile(
                                id = inp.tileId,
                                symbol = if (snap.isBlank) "?" else snap.symbol,
                                points = snap.points,
                                isBlank = snap.isBlank,
                                assignedBlankSymbol = inp.assignedBlankSymbol ?: if (snap.isBlank) snap.symbol else null
                            )
                        }
                        else -> null
                    }
                    resolvedTile?.let { PlacedTile(inp.coord, it, placedOnTurn = rec.turnNumber) }
                }
                if (placedForTurn.isNotEmpty()) {
                    currentBoard = currentBoard.withPlacements(placedForTurn)
                }
            }

            applyRemovalsUpTo(rec.turnNumber)
            // Apply any shift that fired at the end of this turn.
            applyShiftsUpTo(rec.turnNumber)
            val isLast = idx == sortedRecords.lastIndex
            var hadTrailingRemovals = false
            if (isLast) {
                // Shifts and blasts after the last play happen in turn order; trailing shifts stay on
                // this frame, while blasts get a final frame of their own below.
                while (removalCursor < sortedRemovals.size || shiftCursor < sortedShifts.size) {
                    val nextRemoval = sortedRemovals.getOrNull(removalCursor)?.removedOnTurn ?: Int.MAX_VALUE
                    val nextShift = sortedShifts.getOrNull(shiftCursor)?.executedAfterTurnNumber ?: Int.MAX_VALUE
                    val turn = minOf(nextRemoval, nextShift)
                    if (nextRemoval == turn) hadTrailingRemovals = true
                    if (hadTrailingRemovals) break
                    applyShiftsUpTo(turn)
                }
            }

            frames.add(
                ReplayFrame(
                    stepIndex = idx + 1,
                    turnNumber = rec.turnNumber,
                    board = currentBoard,
                    scoresBySeat = runningScores.toMap(),
                    highlightedTurnNumber = rec.turnNumber,
                    activeRecord = rec
                )
            )
            if (isLast && hadTrailingRemovals) {
                var lastEventTurn = rec.turnNumber
                while (removalCursor < sortedRemovals.size || shiftCursor < sortedShifts.size) {
                    val nextRemoval = sortedRemovals.getOrNull(removalCursor)?.removedOnTurn ?: Int.MAX_VALUE
                    val nextShift = sortedShifts.getOrNull(shiftCursor)?.executedAfterTurnNumber ?: Int.MAX_VALUE
                    val turn = minOf(nextRemoval, nextShift)
                    applyRemovalsUpTo(turn)
                    applyShiftsUpTo(turn)
                    lastEventTurn = turn
                }
                applyAdjustmentsUpTo(Int.MAX_VALUE)
                frames.add(
                    ReplayFrame(
                        stepIndex = frames.size,
                        turnNumber = lastEventTurn,
                        board = currentBoard,
                        scoresBySeat = runningScores.toMap(),
                        highlightedTurnNumber = null,
                        activeRecord = null
                    )
                )
            }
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
     * Formats a detailed, readable plain-text match report suitable for sharing, copying, or saving as `.txt`.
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
        playRecords: List<TurnRecord> = emptyList(),
        finalBoard: Board? = null,
        rackSize: Int = 7,
        fullRackBonus: Int = 50,
        resignedSeats: Set<Int> = emptySet()
    ): String = buildString {
        appendLine("🏆 Competitive Words — $rulesetName ($boardSizeLabel $topologyLabel)")
        val ranked = MatchStandings.rankedSeats(playerNamesBySeat.keys, finalScores, resignedSeats)
            .mapNotNull { seat -> playerNamesBySeat.entries.firstOrNull { it.key == seat } }
        val topScore = ranked.firstOrNull()?.let { finalScores[it.key] ?: 0 } ?: 0
        val winners = MatchStandings.winningSeats(playerNamesBySeat.keys.associateWith { finalScores[it] ?: 0 }, resignedSeats)
        if (ranked.size >= 2) {
            val margin = (finalScores[ranked[0].key] ?: 0) - (finalScores[ranked[1].key] ?: 0)
            if (ranked[1].key in resignedSeats) {
                appendLine("Winner: ${ranked[0].value}")
            } else if (margin == 0) {
                appendLine("Result: Draw at $topScore pts")
            } else {
                appendLine("Winner: ${ranked[0].value} (+$margin pts margin)")
            }
        }
        val playsBySeat = playRecords.filter { it.action is TurnAction.PlayWords }.groupBy { it.seatIndex }
        for ((idx, entry) in ranked.withIndex()) {
            val sc = finalScores[entry.key] ?: 0
            val medal = if (entry.key in winners) "🏆 " else ""
            val seatPlays = playsBySeat[entry.key].orEmpty()
            val statsSuffix = if (seatPlays.isNotEmpty()) {
                val avg = seatPlays.sumOf { it.scoreDelta }.toDouble() / seatPlays.size.toDouble()
                val avgStr = CorePlatform.formatOneDecimal(avg)
                " (${seatPlays.size} plays, avg $avgStr)"
            } else ""
            appendLine("#${idx + 1} $medal${entry.value}: $sc pts$statsSuffix")
        }

        val allWords = playRecords.flatMap { rec ->
            val actor = playerNamesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"
            rec.formedWords.map { fw -> fw to actor }
        }
        val longestWord = allWords.maxByOrNull { it.first.word.length }?.first?.word
        // Same rule as the live match: a full rack, and only when the full-rack bonus is on.
        val bingos = if (fullRackBonus <= 0) 0 else playRecords.count {
            (it.action as? TurnAction.PlayWords)?.placements?.size?.let { n -> n >= rackSize } == true
        }

        if (highestWord.isNotBlank() && highestWordScore > 0) {
            appendLine("Best Word: $highestWord (+$highestWordScore pts)")
        }
        val highlightBits = buildList {
            if (allWords.isNotEmpty()) add("${allWords.size} words played")
            if (!longestWord.isNullOrBlank()) add("Longest: $longestWord (${longestWord.length})")
            if (bingos > 0) add("$bingos ${if (bingos == 1) "Bingo" else "Bingos"}")
        }
        if (highlightBits.isNotEmpty()) {
            appendLine("Stats: ${highlightBits.joinToString(" • ")}")
        }
        appendLine("Turns: $totalTurns — $endReason")

        if (finalBoard != null && finalBoard.placedTiles.isNotEmpty()) {
            appendLine()
            appendLine("Final Board:")
            appendLine(MatchShareCardFormatter.renderAsciiBoard(finalBoard))
        }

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

    /**
     * Exports a spreadsheet-ready RFC-4180 CSV turn-by-turn log of the match.
     */
    fun exportTurnLogCsv(
        rulesetName: String,
        playerNamesBySeat: Map<Int, String>,
        playRecords: List<TurnRecord>,
        /** False when only word plays were saved; the log then says so instead of implying it's complete. */
        completeLog: Boolean = true
    ): String = buildString {
        fun csvCell(raw: String): String {
            val needsQuote = raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
            return if (needsQuote) "\"${raw.replace("\"", "\"\"")}\"" else raw
        }
        if (!completeLog) appendLine("# Word plays only: passes, swaps and resignations were not saved for this match")
        appendLine("Turn,Ruleset,Seat,Player,Action,Words,TilesPlaced,ScoreDelta,CumulativeScore")
        val running = HashMap<Int, Int>()
        for (rec in playRecords.sortedBy { it.turnNumber }) {
            val actor = playerNamesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"
            val nextScore = (running[rec.seatIndex] ?: 0) + rec.scoreDelta
            running[rec.seatIndex] = nextScore
            val (actionType, words, tilesCount) = when (val a = rec.action) {
                is TurnAction.PlayWords -> Triple(
                    "PLAY",
                    rec.formedWords.joinToString(" + ") { it.word },
                    a.placements.size
                )
                is TurnAction.TileSwap -> Triple("SWAP", "", a.tileIds.size)
                is TurnAction.Pass -> Triple("PASS", "", 0)
                is TurnAction.Resign -> Triple("RESIGN", "", 0)
            }
            append(rec.turnNumber).append(',')
                .append(csvCell(rulesetName)).append(',')
                .append(rec.seatIndex + 1).append(',')
                .append(csvCell(actor)).append(',')
                .append(actionType).append(',')
                .append(csvCell(words)).append(',')
                .append(tilesCount).append(',')
                .append(rec.scoreDelta).append(',')
                .append(nextScore)
                .appendLine()
        }
    }

    /**
     * Exports a clean, portable JSON match archive containing scoreboard, board cells, and full turn log.
     */
    fun exportMatchJson(
        matchId: String,
        rulesetName: String,
        boardSizeLabel: String,
        topologyLabel: String,
        playerNamesBySeat: Map<Int, String>,
        finalScores: Map<Int, Int>,
        highestWord: String,
        highestWordScore: Int,
        totalTurns: Int,
        endReason: String,
        playRecords: List<TurnRecord>,
        finalBoard: Board? = null,
        /** False when only word plays were saved; recorded as "turnLog": "playsOnly". */
        completeLog: Boolean = true
    ): String {
        fun esc(s: String): String = buildString(s.length + 2) {
            append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append("\\u").append(ch.code.toString(16).padStart(4, '0')) else append(ch)
                }
            }
            append('"')
        }
        return buildString {
            appendLine("{")
            appendLine("  \"matchId\": ${esc(matchId)},")
            appendLine("  \"ruleset\": ${esc(rulesetName)},")
            appendLine("  \"boardSize\": ${esc(boardSizeLabel)},")
            appendLine("  \"topology\": ${esc(topologyLabel)},")
            appendLine("  \"totalTurns\": $totalTurns,")
            appendLine("  \"turnLog\": ${esc(if (completeLog) "complete" else "playsOnly")},")
            appendLine("  \"endReason\": ${esc(endReason)},")
            appendLine("  \"highestWord\": ${esc(highestWord)},")
            appendLine("  \"highestWordScore\": $highestWordScore,")
            appendLine("  \"players\": [")
            val seats = playerNamesBySeat.entries.sortedByDescending { finalScores[it.key] ?: 0 }
            seats.forEachIndexed { idx, (seat, name) ->
                val comma = if (idx < seats.lastIndex) "," else ""
                appendLine("    {\"seat\": $seat, \"name\": ${esc(name)}, \"score\": ${finalScores[seat] ?: 0}}$comma")
            }
            appendLine("  ],")
            appendLine("  \"turns\": [")
            val sortedTurns = playRecords.sortedBy { it.turnNumber }
            sortedTurns.forEachIndexed { idx, rec ->
                val comma = if (idx < sortedTurns.lastIndex) "," else ""
                val actor = playerNamesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"
                val actionName = when (rec.action) {
                    is TurnAction.PlayWords -> "PLAY"
                    is TurnAction.TileSwap -> "SWAP"
                    is TurnAction.Pass -> "PASS"
                    is TurnAction.Resign -> "RESIGN"
                }
                val wordsJson = rec.formedWords.joinToString(", ") { esc(it.word) }
                appendLine(
                    "    {\"turn\": ${rec.turnNumber}, \"seat\": ${rec.seatIndex}, \"player\": ${esc(actor)}, " +
                        "\"action\": ${esc(actionName)}, \"words\": [$wordsJson], \"scoreDelta\": ${rec.scoreDelta}}$comma"
                )
            }
            appendLine("  ],")
            if (finalBoard != null) {
                appendLine("  \"board\": {")
                appendLine("    \"width\": ${finalBoard.width},")
                appendLine("    \"height\": ${finalBoard.height},")
                appendLine("    \"tiles\": [")
                val tiles = finalBoard.placedTiles.entries.sortedWith(compareBy({ it.key.y }, { it.key.x }))
                tiles.forEachIndexed { idx, (coord, pt) ->
                    val comma = if (idx < tiles.lastIndex) "," else ""
                    appendLine(
                        "      {\"x\": ${coord.x}, \"y\": ${coord.y}, \"letter\": ${esc(pt.tile.effectiveSymbol)}, " +
                            "\"points\": ${pt.tile.points}, \"blank\": ${pt.tile.isBlank}, \"turn\": ${pt.placedOnTurn}}$comma"
                    )
                }
                appendLine("    ]")
                appendLine("  }")
            } else {
                appendLine("  \"board\": null")
            }
            appendLine("}")
        }
    }
}
