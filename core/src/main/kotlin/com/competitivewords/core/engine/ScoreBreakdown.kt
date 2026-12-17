package com.competitivewords.core.engine

import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord

/**
 * Category of a single scoring line item in a player's complete score breakdown.
 */
enum class ScoreEntryKind {
    WORD_PLAY,
    STOLEN_WORD_GAIN,
    STOLEN_WORD_LOSS,
    ITEM_BONUS,
    DROP_BONUS,
    ENDGAME_GO_OUT_BONUS,
    ENDGAME_RACK_PENALTY,
    ADJUSTMENT
}

/**
 * One component contributing to a [ScoreBreakdownEntry] (for example, each formed word,
 * full-rack bonus, or 2× Golden Word bonus).
 */
data class ScorePart(
    val label: String,
    val points: Int
)

/**
 * Complete, auditable record of one scoring event for a specific player.
 * Summing [totalDelta] across all entries for a seat equals that player's current match score.
 */
data class ScoreBreakdownEntry(
    val turnNumber: Int,
    val seatIndex: Int,
    val kind: ScoreEntryKind,
    val title: String,
    val totalDelta: Int,
    val parts: List<ScorePart> = emptyList(),
    val note: String? = null
)

/**
 * Builds complete per-player [ScoreBreakdownEntry] lists across all game modes
 * so players can inspect exactly how every point was earned (or deducted).
 */
object ScoreBreakdownBuilder {

    fun fromItemSession(
        session: ItemModeEngine.ItemModeSession,
        seatIndex: Int
    ): List<ScoreBreakdownEntry> {
        val recorded = session.scoreEntries.filter { it.seatIndex == seatIndex }
        val recordedSum = recorded.sumOf { it.totalDelta }
        val actualScore = session.scores[seatIndex] ?: 0
        if (recordedSum == actualScore) return recorded
        val diff = actualScore - recordedSum
        return recorded + ScoreBreakdownEntry(
            turnNumber = session.turnNumber,
            seatIndex = seatIndex,
            kind = ScoreEntryKind.ADJUSTMENT,
            title = "Score Adjustment",
            totalDelta = diff
        )
    }

    fun fromMatchState(
        match: MatchState,
        seatIndex: Int
    ): List<ScoreBreakdownEntry> {
        val entries = mutableListOf<ScoreBreakdownEntry>()
        for (rec in match.turnHistory) {
            if (rec.seatIndex != seatIndex) continue
            if (rec.action is TurnAction.PlayWords) {
                entries.add(entryFromTurnRecord(rec, fullRackBonusLabel = "Full-Rack Bonus"))
            }
        }
        val currentSum = entries.sumOf { it.totalDelta }
        val actualScore = match.scores[seatIndex] ?: 0
        val diff = actualScore - currentSum
        if (diff != 0) {
            // Rack adjustments only happen when the game ends by going out or by scoreless turns;
            // after a resignation or clock expiry the residual is a clock/challenge adjustment.
            val rackSettled = match.status == com.competitivewords.core.model.MatchStatus.FINISHED &&
                (match.endCode == com.competitivewords.core.model.MatchEndCode.PLAYER_EMPTIED_RACK ||
                    match.endCode == com.competitivewords.core.model.MatchEndCode.CONSECUTIVE_SCORELESS_TURNS)
            val kind = when {
                rackSettled && diff > 0 -> ScoreEntryKind.ENDGAME_GO_OUT_BONUS
                rackSettled && diff < 0 -> ScoreEntryKind.ENDGAME_RACK_PENALTY
                else -> ScoreEntryKind.ADJUSTMENT
            }
            val title = when (kind) {
                ScoreEntryKind.ENDGAME_GO_OUT_BONUS -> "Endgame Rack Bonus"
                ScoreEntryKind.ENDGAME_RACK_PENALTY -> "Unplayed Tiles Penalty"
                else -> "Challenge / Clock Adjustment"
            }
            entries.add(
                ScoreBreakdownEntry(
                    turnNumber = match.turnNumber,
                    seatIndex = seatIndex,
                    kind = kind,
                    title = title,
                    totalDelta = diff
                )
            )
        }
        return entries
    }

    fun fromFreeForAllSession(
        session: FreeForAllEngine.FreeForAllSession,
        seatIndex: Int
    ): List<ScoreBreakdownEntry> {
        val entries = mutableListOf<ScoreBreakdownEntry>()
        for (rec in session.turnHistory) {
            if (rec.seatIndex != seatIndex) continue
            if (rec.action is TurnAction.PlayWords) {
                entries.add(entryFromTurnRecord(rec, fullRackBonusLabel = "Full-Rack Bonus"))
            }
        }
        val currentSum = entries.sumOf { it.totalDelta }
        val actualScore = session.scores[seatIndex] ?: 0
        val diff = actualScore - currentSum
        if (diff != 0) {
            entries.add(
                ScoreBreakdownEntry(
                    turnNumber = session.turnHistory.size,
                    seatIndex = seatIndex,
                    kind = if (diff < 0) ScoreEntryKind.ENDGAME_RACK_PENALTY else ScoreEntryKind.ENDGAME_GO_OUT_BONUS,
                    title = if (diff < 0) "Unplayed Tiles Penalty" else "Endgame Bonus",
                    totalDelta = diff
                )
            )
        }
        return entries
    }

    fun fromGrowingBoardSession(
        session: GrowingBoardEngine.GrowingBoardSession,
        seatIndex: Int
    ): List<ScoreBreakdownEntry> {
        val entries = mutableListOf<ScoreBreakdownEntry>()
        val history = session.sharedSlot().turnHistory
        for (rec in history) {
            if (rec.seatIndex != seatIndex) continue
            if (rec.action is TurnAction.PlayWords) {
                entries.add(entryFromTurnRecord(rec, fullRackBonusLabel = "Play / Stage Bonus"))
            }
        }
        val currentSum = entries.sumOf { it.totalDelta }
        val actualScore = session.scores[seatIndex] ?: 0
        val diff = actualScore - currentSum
        if (diff != 0) {
            entries.add(
                ScoreBreakdownEntry(
                    turnNumber = session.turnNumber,
                    seatIndex = seatIndex,
                    kind = if (diff < 0) ScoreEntryKind.ENDGAME_RACK_PENALTY else ScoreEntryKind.ENDGAME_GO_OUT_BONUS,
                    title = if (diff < 0) "Unplayed Tiles Penalty" else "Endgame Bonus",
                    totalDelta = diff
                )
            )
        }
        return entries
    }

    private fun entryFromTurnRecord(
        rec: TurnRecord,
        fullRackBonusLabel: String
    ): ScoreBreakdownEntry {
        val parts = mutableListOf<ScorePart>()
        var wordsSum = 0
        for (fw in rec.formedWords) {
            parts.add(ScorePart(label = fw.displayLabel(), points = fw.score))
            wordsSum += fw.score
        }
        val extra = rec.scoreDelta - wordsSum
        if (extra > 0) {
            parts.add(ScorePart(label = fullRackBonusLabel, points = extra))
        }
        val title = rec.formedWords.joinToString(" + ") { it.displayLabel() }.ifEmpty { "Word Play" }
        return ScoreBreakdownEntry(
            turnNumber = rec.turnNumber,
            seatIndex = rec.seatIndex,
            kind = ScoreEntryKind.WORD_PLAY,
            title = title,
            totalDelta = rec.scoreDelta,
            parts = parts
        )
    }
}
