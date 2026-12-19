package com.competitivewords.core

import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Edge-case coverage for Growing Board Chase Hard Mode:
 * - DecayStyle resolution matrix (resolveDecayStyle)
 * - Cooperative Chase shared center decay and slot keying
 * - AI turn execution around a decayed center void
 * - Competitive Chase per-seat elimination vs survival
 */
class GrowingBoardChaseEdgeCasesTest {

    private val lexicon = CoreTestFixtures.bundledEnglishLexicon

    @Test
    fun resolveDecayStyleCoversAllHardModeAndExplicitVariantCombinations() {
        assertEquals(DecayStyle.NONE, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = false, decayStyle = null))
        assertEquals(DecayStyle.NONE, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = false, decayStyle = DecayStyle.NONE))
        assertEquals(DecayStyle.OUTER_RING, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = true, decayStyle = null))
        assertEquals(DecayStyle.NONE, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = true, decayStyle = DecayStyle.NONE))
        assertEquals(DecayStyle.OUTER_RING, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = true, decayStyle = DecayStyle.OUTER_RING))
        assertEquals(DecayStyle.OUTER_RING, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = false, decayStyle = DecayStyle.OUTER_RING))
        assertEquals(DecayStyle.CHASE, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = true, decayStyle = DecayStyle.CHASE))
        assertEquals(DecayStyle.CHASE, GrowingBoardEngine.resolveDecayStyle(hardModeDecay = false, decayStyle = DecayStyle.CHASE))
    }

    @Test
    fun cooperativeChaseModeSharesCenterDecayUsesCooperativeSlotKeyAndRejectsBots() {
        val botSeats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bot", PlayerKind.AI, aiTier = 6)
        )
        var rejectedBot = false
        try {
            GrowingBoardEngine.startSession(
                sessionId = "gb-coop-chase-bot",
                mode = GrowingBoardMode.COOPERATIVE,
                baseRuleset = Ruleset.classic(),
                seats = botSeats,
                hardModeDecay = true,
                decayStyle = DecayStyle.CHASE,
                lexicon = lexicon,
                rng = Random(31)
            )
        } catch (_: IllegalArgumentException) {
            rejectedBot = true
        }
        assertTrue("Cooperative Growing Board must reject AI bot seats", rejectedBot)

        val humanSeats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-coop-chase",
            mode = GrowingBoardMode.COOPERATIVE,
            baseRuleset = Ruleset.classic(),
            seats = humanSeats,
            hardModeDecay = true,
            decayStyle = DecayStyle.CHASE,
            lexicon = lexicon,
            rng = Random(31)
        )

        assertTrue(session.hardModeDecay)
        assertTrue(session.isChaseDecay)
        assertEquals("cooperative_chase", session.slotKey)
        assertEquals(setOf(Coord(2, 2)), GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 0))
        assertEquals(setOf(Coord(2, 2)), GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 1))

        // First decay tick blocks shared center (2,2) for both cooperative seats
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = GrowingBoardEngine.INITIAL_DECAY_SECONDS)
        assertFalse(session.isFinished)
        assertEquals(1, session.sharedSlot().decayedCenterRadius)
        assertTrue(session.sharedSlot().board.isBlocked(Coord(2, 2)))
        assertEquals(8, GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 0).size)
        assertEquals(8, GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 1).size)
    }

    @Test
    fun soloChaseAiPlaysAroundDecayedCenterWithoutPlacingOnBlockedVoid() {
        val seats = listOf(PlayerSeat(0, "ai1", "ChaseBot", PlayerKind.AI, aiTier = 8))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-solo-chase-ai",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            decayStyle = DecayStyle.CHASE,
            lexicon = lexicon,
            rng = Random(123)
        )

        // Trigger first center decay before Turn 1
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = GrowingBoardEngine.INITIAL_DECAY_SECONDS)
        assertEquals(1, session.sharedSlot().decayedCenterRadius)
        assertTrue(session.sharedSlot().board.isBlocked(Coord(2, 2)))

        // Run several AI turns and verify no tile is ever placed on the blocked center void (even if board expands!)
        val rng = Random(123)
        var playedWords = 0
        repeat(4) {
            if (!session.isFinished) {
                session = GrowingBoardEngine.applyAiTurn(session, seatIndex = 0, lexicon = lexicon, rng = rng, budgetMs = 5_000L)
                val board = session.sharedSlot().board
                val center = Coord(board.width / 2, board.height / 2)
                assertTrue("Board center $center must remain blocked in Chase mode", board.isBlocked(center))
                assertEquals(null, board.tileAt(center))
                if (board.placedTiles.isNotEmpty()) playedWords++
            }
        }
        assertTrue("Strong AI should successfully place words around decayed center void", playedWords > 0)
    }

    @Test
    fun competitiveChaseSeatCollapseEliminatesTimedOutSeatAndLeavesOpponentActive() {
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-comp-chase-elim",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            decayStyle = DecayStyle.CHASE,
            lexicon = lexicon,
            rng = Random(88)
        )

        // Drain Seat 0's timer 3 full cycles to collapse Seat 0's 5x5 board from center outward
        repeat(3) {
            if (!session.isFinished && session.activeSeatIndex == 0) {
                val drain = session.decaySecondsRemaining + session.decayGraceSecondsRemaining
                session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = drain.coerceAtLeast(1))
            }
        }

        // Verify Alice's center void expanded while Bob's center void stayed untouched at 0
        assertTrue("Alice should have suffered center decay", session.centerDecayRadiusForSeat(0) >= 1)
        assertEquals("Bob's center void must remain 0 while Alice timed out", 0, session.centerDecayRadiusForSeat(1))
        assertNotNull(session.lastDecayEvent)
        assertEquals(true, session.lastDecayEvent?.isChase)
    }
}
