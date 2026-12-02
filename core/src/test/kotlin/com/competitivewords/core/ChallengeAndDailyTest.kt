package com.competitivewords.core

import com.competitivewords.core.engine.DailyChallengeGenerator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test

class ChallengeAndDailyTest {

    private fun smallLexicon(): CompositeLexicon = CompositeLexicon(
        listOf(LexiconLoader.loadFromText("en", "en", "English", "CAT\nAT\nTEA\nEAT\nCAR")),
        splitDigraphs = true
    )

    @Test
    fun doubleChallengeRetractsBluffAndPenalizesUnsuccessfulChallenger() {
        val lex = smallLexicon()
        val ruleset = Ruleset.classic().copy(challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val aliceRack = listOf(Tile(1, "Z", 10), Tile(2, "X", 8), Tile(3, "Q", 10))
        val bobRack = listOf(Tile(4, "C", 3), Tile(5, "A", 1), Tile(6, "T", 1))
        val drawnForAlice = listOf(Tile(10, "E", 1), Tile(11, "R", 1))

        val initial = MatchEngine.createInitialState(
            matchId = "chal-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to aliceRack, 1 to bobRack),
            initialRackCounts = mapOf(0 to 3, 1 to 3),
            remainingBagCount = 50
        )

        // 1. Alice bluffs "ZX" (not in dictionary) — provisionally accepted in Challenge Mode!
        val bluffAction = TurnAction.PlayWords(
            listOf(TilePlacementInput(Coord(7, 7), 1), TilePlacementInput(Coord(8, 7), 2))
        )
        val preview = MatchEngine.previewPlay(initial, 0, bluffAction, lex)
        assertTrue("Bluff must be provisionally valid in Challenge Mode", preview is MatchEngine.MovePreviewResult.Valid)
        assertEquals(listOf("ZX"), (preview as MatchEngine.MovePreviewResult.Valid).unverifiedWords)

        val afterBluff = MatchEngine.applyPlayWords(initial, 0, bluffAction, lex, drawnForAlice)
        assertNotNull(afterBluff.pendingChallenge)
        assertEquals(1, afterBluff.activeSeatIndex)
        assertTrue(afterBluff.scores[0]!! > 0)

        // 2. Bob challenges Alice's bluff -> upheld! Board & Alice's rack/score revert, drawn tiles returned, Bob keeps turn
        val upheld = MatchEngine.applyChallenge(afterBluff, 1, lex)
        assertTrue("Challenge of ZX must be upheld", upheld.upheld)
        assertEquals(listOf("ZX"), upheld.invalidWords)
        assertEquals(drawnForAlice, upheld.returnedDrawnTilesToBag)
        assertTrue("Board should be empty after retraction", upheld.newState.board.isEmpty())
        assertEquals(0, upheld.newState.scores[0])
        assertEquals(1, upheld.newState.activeSeatIndex)
        assertEquals(50, upheld.newState.remainingBagCount)
        assertEquals(setOf(1, 2, 3), upheld.newState.racks[0]!!.map { it.id }.toSet())

        // 3. Now Bob plays real word "CAT"; Alice unsuccessfully challenges under DOUBLE_CHALLENGE -> Alice loses turn!
        val validAction = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 7), 4),
                TilePlacementInput(Coord(8, 7), 5),
                TilePlacementInput(Coord(9, 7), 6)
            )
        )
        val afterBob = MatchEngine.applyPlayWords(upheld.newState, 1, validAction, lex, emptyList())
        assertEquals(0, afterBob.activeSeatIndex)
        val failed = MatchEngine.applyChallenge(afterBob, 0, lex)
        assertFalse("Challenge of valid word CAT must fail", failed.upheld)
        assertNull(failed.newState.pendingChallenge)
        assertEquals("Under DOUBLE_CHALLENGE, Alice loses turn so play returns to Bob", 1, failed.newState.activeSeatIndex)
    }

    @Test
    fun fivePointPenaltyChallengeAwardsFivePointsAndKeepsChallengersTurn() {
        val lex = smallLexicon()
        val ruleset = Ruleset.classic().copy(challengePolicy = ChallengePolicy.FIVE_POINT_PENALTY)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val aliceRack = listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1))
        val initial = MatchEngine.createInitialState(
            matchId = "chal-5pt",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to aliceRack, 1 to emptyList()),
            initialRackCounts = mapOf(0 to 3, 1 to 0),
            remainingBagCount = 50
        )
        val afterAlice = MatchEngine.applyPlayWords(
            initial,
            0,
            TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 2),
                    TilePlacementInput(Coord(9, 7), 3)
                )
            ),
            lex,
            emptyList()
        )
        val scoreBeforeChallenge = afterAlice.scores[0]!!
        val failed = MatchEngine.applyChallenge(afterAlice, 1, lex)
        assertFalse(failed.upheld)
        assertEquals("Alice should gain +5 penalty pts", scoreBeforeChallenge + 5, failed.newState.scores[0])
        assertEquals("Bob keeps his turn under FIVE_POINT_PENALTY", 1, failed.newState.activeSeatIndex)
    }

    @Test
    fun solitaireSinglePlayerMatchAndDailyChallengeAreDeterministic() {
        val lex = smallLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(PlayerSeat(0, "solo", "Solo Player", PlayerKind.HUMAN))
        val rack = listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1))
        val state = MatchEngine.createInitialState(
            matchId = "solitaire-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack),
            initialRackCounts = mapOf(0 to 3),
            remainingBagCount = 0
        )
        val finished = MatchEngine.applyPlayWords(
            state,
            0,
            TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 2),
                    TilePlacementInput(Coord(9, 7), 3)
                )
            ),
            lex,
            emptyList()
        )
        assertEquals(MatchStatus.FINISHED, finished.status)
        assertEquals(10, finished.scores[0])
        assertEquals(MatchEndCode.PLAYER_EMPTIED_RACK, finished.endCode)

        // Daily Challenge determinism
        val specA = DailyChallengeGenerator.buildDailySpec("2026-11-27", "en")
        val specB = DailyChallengeGenerator.buildDailySpec("2026-11-27", "en")
        val specNext = DailyChallengeGenerator.buildDailySpec("2026-11-28", "en")
        assertEquals(specA.seed, specB.seed)
        assertEquals(specA.shuffledBag.map { it.id }, specB.shuffledBag.map { it.id })
        assertEquals(specA.aiTier, specB.aiTier)
        assertEquals(specA.aiStyle, specB.aiStyle)
        assertNotEquals(specA.seed, specNext.seed)
    }
}
