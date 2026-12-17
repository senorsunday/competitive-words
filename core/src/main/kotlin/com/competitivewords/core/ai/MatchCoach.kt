package com.competitivewords.core.ai

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.TurnAction
import kotlin.random.Random

/**
 * Post-game coaching analyzer for solo human-vs-AI matches (Issue #11).
 * Evaluates snapshots of human turns from a completed match using [AiPlayerEngine]
 * to highlight the single biggest missed scoring opportunity.
 */
object MatchCoach {

    data class HumanTurnSnapshot(
        val turnNumber: Int,
        val stateBeforeTurn: MatchState,
        val humanSeatIndex: Int,
        val actualScore: Int,
        val actualWords: List<String>,
        /**
         * The move the player made, so leave and defense modes can value it on the same scale as
         * the suggestion. Null compares against [actualScore] alone.
         */
        val actualAction: TurnAction? = null
    )

    data class SuggestedTilePlacement(
        val coord: com.competitivewords.core.model.Coord,
        val symbol: String,
        val points: Int,
        val isBlank: Boolean = false
    )

    data class MissedPlayHighlight(
        val turnNumber: Int,
        val actualScore: Int,
        val actualWords: List<String>,
        val bestWords: List<String>,
        val bestScore: Int,
        val pointsMissed: Int,
        val hasHouseRuleBonus: Boolean = false,
        val suggestedPlacements: List<SuggestedTilePlacement> = emptyList(),
        val leaveEquity: Double = 0.0,
        val leaveReasonCode: RackLeaveEvaluator.LeaveReasonCode? = null,
        val keptLeaveSymbols: List<String> = emptyList(),
        val coachMode: RackLeaveEvaluator.CoachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS,
        /** The mode's gain over the actual move, used both to qualify and to rank highlights. */
        val coachGain: Int = pointsMissed
    )

    /**
     * Finds the single turn with the highest missed point delta (`bestScore - actualScore >= minGain`).
     */
    fun findBestMissedPlay(
        snapshots: List<HumanTurnSnapshot>,
        lexicon: CompositeLexicon,
        activeSymbols: List<String>,
        minGain: Int = 8,
        maxTurnsToAnalyze: Int = 6,
        perTurnBudgetMs: Long = 280L,
        coachMode: RackLeaveEvaluator.CoachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS
    ): MissedPlayHighlight? = findTopMissedPlays(
        snapshots = snapshots,
        lexicon = lexicon,
        activeSymbols = activeSymbols,
        minGain = minGain,
        maxTurnsToAnalyze = maxTurnsToAnalyze,
        perTurnBudgetMs = perTurnBudgetMs,
        maxResults = 1,
        coachMode = coachMode
    ).firstOrNull()

    /**
     * Finds up to [maxResults] turns with the highest missed point or equity deltas.
     * Evaluates up to [maxTurnsToAnalyze] candidate turns within a bounded per-turn budget so
     * post-game coaching finishes quickly on mobile CPUs.
     */
    fun findTopMissedPlays(
        snapshots: List<HumanTurnSnapshot>,
        lexicon: CompositeLexicon,
        activeSymbols: List<String>,
        minGain: Int = 8,
        maxTurnsToAnalyze: Int = 6,
        perTurnBudgetMs: Long = 240L,
        maxResults: Int = 3,
        coachMode: RackLeaveEvaluator.CoachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS
    ): List<MissedPlayHighlight> {
        if (snapshots.isEmpty() || maxResults <= 0) return emptyList()
        val prioritized = snapshots
            // A one-tile endgame rack can still choose between hooks; only empty racks have nothing to coach.
            .filter { (it.stateBeforeTurn.racks[it.humanSeatIndex]?.size ?: 0) >= 1 }
            .sortedWith(
                compareBy<HumanTurnSnapshot> { it.actualScore }
                    .thenByDescending { it.stateBeforeTurn.racks[it.humanSeatIndex]?.size ?: 0 }
            )
            .take(maxTurnsToAnalyze)

        val highlights = mutableListOf<MissedPlayHighlight>()
        for (snap in prioritized) {
            val decision = AiPlayerEngine.decide(
                state = snap.stateBeforeTurn,
                seatIndex = snap.humanSeatIndex,
                lexicon = lexicon,
                tier = 11,
                activeSymbols = activeSymbols,
                budgetMs = perTurnBudgetMs,
                rng = Random(snap.turnNumber.toLong() * 31L + 7L),
                coachMode = coachMode
            )
            val chosen = decision.chosen ?: continue
            if (decision.action !is TurnAction.PlayWords) continue
            val rackBefore = snap.stateBeforeTurn.racks[snap.humanSeatIndex].orEmpty()
            val englishValues = snap.stateBeforeTurn.ruleset.languageCodes == listOf("en") &&
                activeSymbols.isNotEmpty() && activeSymbols.all { it.length == 1 && it[0] in 'A'..'Z' }
            val leaveAnalysis = RackLeaveEvaluator.analyzeLeave(rackBefore, chosen.leave, englishValues)
            if (snap.actualAction != null && isSameMove(snap.actualAction, chosen.action)) continue
            val actualLeaveEquity = snap.actualAction?.let { act ->
                RackLeaveEvaluator.analyzeLeave(rackBefore, leaveAfter(snap.stateBeforeTurn.board, rackBefore, act), englishValues).leaveEquity
            }
            val gain = when (coachMode) {
                RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE,
                RackLeaveEvaluator.CoachMode.BINGO_HUNTER ->
                    (chosen.rawScore + leaveAnalysis.leaveEquity - (snap.actualScore + (actualLeaveEquity ?: 0.0))).toInt()
                RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL -> {
                    val actualDefense = (snap.actualAction as? TurnAction.PlayWords)
                        ?.let { actualDefenseValue(snap, it, lexicon, activeSymbols) } ?: 0.0
                    val chosenValue = chosen.rawScore + 0.5 * leaveAnalysis.leaveEquity + chosen.defenseValue
                    val actualValue = snap.actualScore + 0.5 * (actualLeaveEquity ?: 0.0) + actualDefense
                    (chosenValue - actualValue).toInt()
                }
                RackLeaveEvaluator.CoachMode.MAX_POINTS ->
                    chosen.rawScore - snap.actualScore
            }
            if (gain >= minGain) {
                highlights += MissedPlayHighlight(
                    turnNumber = snap.turnNumber,
                    actualScore = snap.actualScore,
                    actualWords = snap.actualWords,
                    bestWords = chosen.displayWords,
                    bestScore = chosen.rawScore,
                    pointsMissed = (chosen.rawScore - snap.actualScore).coerceAtLeast(0),
                    hasHouseRuleBonus = chosen.hasHouseRuleBonus,
                    suggestedPlacements = chosen.placedTiles.map { pt ->
                        SuggestedTilePlacement(
                            coord = pt.coord,
                            symbol = pt.tile.effectiveSymbol,
                            points = pt.tile.points,
                            isBlank = pt.tile.isBlank
                        )
                    },
                    leaveEquity = leaveAnalysis.leaveEquity,
                    leaveReasonCode = leaveAnalysis.reasonCode,
                    keptLeaveSymbols = leaveAnalysis.keptSymbols,
                    coachMode = coachMode,
                    coachGain = gain
                )
            }
        }
        return highlights
            .sortedWith(
                compareByDescending<MissedPlayHighlight> { it.coachGain }.thenBy { it.turnNumber }
            )
            .take(maxResults)
    }

    /** Same tiles on the same squares (with the same blank letters): nothing was missed. */
    private fun isSameMove(actual: TurnAction, suggested: TurnAction.PlayWords): Boolean {
        val play = actual as? TurnAction.PlayWords ?: return false
        fun key(p: com.competitivewords.core.model.TilePlacementInput) =
            Triple(p.coord, p.tileId, p.assignedBlankSymbol?.uppercase())
        return play.placements.map(::key).toSet() == suggested.placements.map(::key).toSet() &&
            play.chosenLoopStarts == suggested.chosenLoopStarts &&
            play.blankExchanges.toSet() == suggested.blankExchanges.toSet()
    }

    /** The rack the player kept after [action]. */
    private fun leaveAfter(
        board: com.competitivewords.core.model.Board,
        rack: List<com.competitivewords.core.model.Tile>,
        action: TurnAction
    ): List<com.competitivewords.core.model.Tile> = when (action) {
        is TurnAction.PlayWords -> {
            // A Steal the Blank exchange trades a rack tile for a board blank before the play,
            // so the leave is what remains of the exchanged rack.
            val exchangedRack = if (action.blankExchanges.isEmpty()) rack else {
                com.competitivewords.core.engine.MatchEngine
                    .applyBlankExchanges(board, rack, action.blankExchanges)
                    ?.second ?: rack
            }
            val used = action.placements.map { it.tileId }.toSet()
            exchangedRack.filterNot { it.id in used }
        }
        is TurnAction.TileSwap -> rack.filterNot { it.id in action.tileIds.toSet() }
        else -> rack
    }

    /** Board defense of the player's own play, valued the same way the suggestion's was. */
    private fun actualDefenseValue(
        snap: HumanTurnSnapshot,
        play: TurnAction.PlayWords,
        lexicon: CompositeLexicon,
        activeSymbols: List<String>
    ): Double {
        val state = snap.stateBeforeTurn
        val preview = com.competitivewords.core.engine.MatchEngine.previewPlay(state, snap.humanSeatIndex, play, lexicon)
            as? com.competitivewords.core.engine.MatchEngine.MovePreviewResult.Valid ?: return 0.0
        // Rebuild the play on the board and rack as they stand after any Steal the Blank exchange,
        // so a reclaimed blank is found in the rack and the rest is judged against the new board.
        val (boardAfterExchange, rackAfterExchange) = com.competitivewords.core.engine.MatchEngine
            .applyBlankExchanges(state.board, state.racks[snap.humanSeatIndex].orEmpty(), play.blankExchanges)
            ?: return 0.0
        val rackById = rackAfterExchange.associateBy { it.id }
        val placed = play.placements.mapNotNull { p ->
            val tile = rackById[p.tileId] ?: return@mapNotNull null
            val assigned = p.assignedBlankSymbol?.takeIf { tile.isBlank }
            com.competitivewords.core.model.PlacedTile(
                p.coord,
                if (assigned != null) tile.copy(assignedBlankSymbol = assigned.uppercase()) else tile,
                placedOnTurn = state.turnNumber
            )
        }
        val imminentShift = state.pendingBoardShift?.takeIf {
            state.ruleset.isShiftyMode && (it.triggerAfterTurnNumber - state.turnNumber + 1) <= 1
        }
        return BoardDefense.evaluate(
            before = boardAfterExchange,
            placed = placed,
            formedWords = preview.formedWords,
            lexicon = lexicon,
            hookSymbols = activeSymbols,
            hookFactor = 1.5,
            imminentShift = imminentShift,
            shiftTurnNumber = state.turnNumber
        )
    }
}
