package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.engine.MatchShareCardFormatter
import com.competitivewords.core.engine.MatchStandings
import com.competitivewords.core.engine.PlayerAnalyticsEngine
import com.competitivewords.core.engine.PlayerAnalyticsEngine.CompletedMatchRecord
import com.competitivewords.core.engine.PlayerAnalyticsEngine.OpponentSummary
import com.competitivewords.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A player who resigned or ran out of time has lost, however many points they had. */
class MatchStandingsTest {

    @Test
    fun aResignedLeaderIsRankedLast() {
        val scores = mapOf(0 to 300, 1 to 120, 2 to 150)
        assertEquals(setOf(2), MatchStandings.winningSeats(scores, setOf(0)))
        assertEquals(listOf(2, 1, 0), MatchStandings.rankedSeats(scores.keys, scores, setOf(0)))
        assertEquals(listOf(1, 2, 3), MatchStandings.ranks(listOf(2, 1, 0), scores, setOf(0)))
        assertEquals(setOf(0), MatchStandings.winningSeats(scores, emptySet()))
    }

    @Test
    fun tiedPlayersShareFirstPlace() {
        val scores = mapOf(0 to 200, 1 to 200, 2 to 90)
        assertEquals(setOf(0, 1), MatchStandings.winningSeats(scores, emptySet()))
        assertEquals(listOf(1, 1, 3), MatchStandings.ranks(listOf(0, 1, 2), scores, emptySet()))
    }

    @Test
    fun sharedResultsNameTheOpponentOfWhoeverRanOutOfTime() {
        val seats = listOf(PlayerSeat(0, "a", "Alice", PlayerKind.HUMAN), PlayerSeat(1, "b", "Bob", PlayerKind.HUMAN))
        val state = MatchEngine.createInitialState("m", Ruleset.classic(), seats, emptyMap(), mapOf(0 to 7, 1 to 7), 40)
            .copy(scores = mapOf(0 to 200, 1 to 100))
        val finished = MatchEngine.applyResign(state, 0, dueToClockExpiry = true)

        val card = MatchShareCardFormatter.format(MatchShareCardFormatter.fromMatchState(finished))
        assertTrue(card, card.contains("Winner: Bob\n"))
        assertTrue(card, card.contains("🥇 Bob: 100 pts"))

        val report = MatchReplay.formatShareSummary(
            "Standard", "15×15", "Flat", mapOf(0 to "Alice", 1 to "Bob"), finished.scores, "—", 0, 1,
            finished.endReason.orEmpty(), resignedSeats = finished.resignedSeats
        )
        assertTrue(report, report.contains("Winner: Bob\n"))
        assertFalse(report, report.contains("🏆 Alice"))
    }

    private fun record(id: String, myScore: Int, resigned: Boolean, vararg opponents: OpponentSummary) = CompletedMatchRecord(
        matchId = id, completedEpochMs = 1L, topologyLabel = "Flat", boardSizeLabel = "15×15", myScore = myScore,
        topOpponentScore = opponents.mapNotNull { it.score }.maxOrNull(), opponents = opponents.toList(),
        highestWord = "—", highestWordScore = 0, resigned = resigned
    )

    @Test
    fun ratingAndStreakFollowTheRealResult() {
        val bot = OpponentSummary("ai-tier-5", "Bot", aiTier = 5, score = 100)
        val lost = PlayerAnalyticsEngine.compute(listOf(record("lost", 200, resigned = true, bot)))
        assertEquals(1, lost.losses)
        assertEquals(0, lost.wins)
        assertTrue(lost.currentElo < PlayerAnalyticsEngine.INITIAL_ELO)
        assertEquals(1, lost.headToHead.single().losses)

        val won = PlayerAnalyticsEngine.compute(listOf(record("won", 50, resigned = false, bot.copy(resigned = true))))
        assertEquals(1, won.wins)
        assertEquals(1, won.aiTierBreakdown.single().wins)

        // Behind the player who left, ahead of the one who stayed.
        val stayed = OpponentSummary("c", "Cal", score = 80)
        val left = OpponentSummary("d", "Dee", score = 300, resigned = true)
        assertEquals(1, PlayerAnalyticsEngine.compute(listOf(record("three", 90, resigned = false, stayed, left))).wins)
    }
}
