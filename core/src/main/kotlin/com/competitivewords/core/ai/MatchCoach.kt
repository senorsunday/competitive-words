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
        val actualWords: List<String>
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
        val coachMode: RackLeaveEvaluator.CoachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS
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
            val gain = when (coachMode) {
                RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE,
                RackLeaveEvaluator.CoachMode.BINGO_HUNTER ->
                    (chosen.rawScore + leaveAnalysis.leaveEquity - snap.actualScore).toInt()
                RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL ->
                    (chosen.rawScore + 0.5 * leaveAnalysis.leaveEquity + chosen.defenseValue - snap.actualScore).toInt()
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
                    coachMode = coachMode
                )
            }
        }
        return highlights
            .sortedWith(
                compareByDescending<MissedPlayHighlight> {
                    when (coachMode) {
                        RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE,
                        RackLeaveEvaluator.CoachMode.BINGO_HUNTER -> it.bestScore + it.leaveEquity - it.actualScore
                        RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL -> it.bestScore + 0.5 * it.leaveEquity - it.actualScore
                        RackLeaveEvaluator.CoachMode.MAX_POINTS -> it.pointsMissed.toDouble()
                    }
                }.thenBy { it.turnNumber }
            )
            .take(maxResults)
    }
}
