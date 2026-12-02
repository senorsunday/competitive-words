package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test

class MatchEngineTest {

    private fun testLexicon(words: List<String>): CompositeLexicon {
        val single = LexiconLoader.loadFromText("en", "en", "English", words.joinToString("\n"))
        return CompositeLexicon(listOf(single), splitDigraphs = true)
    }

    @Test
    fun classicScoringBonusSquaresUsedOnceAndFullRackBonus() {
        val lex = testLexicon(listOf("QUARTZ", "QUARTZY", "ZA", "AT"))
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        // 7-tile rack for full-rack bonus: Q(10) U(1) A(1) R(1) T(1) Z(10) Blank(0->Y)
        val rack0 = listOf(
            Tile(0, "Q", 10), Tile(1, "U", 1), Tile(2, "A", 1), Tile(3, "R", 1),
            Tile(4, "T", 1), Tile(5, "Z", 10), Tile(6, "", 0, isBlank = true)
        )
        val rack1 = listOf(Tile(7, "A", 1))
        var state = MatchEngine.createInitialState(
            matchId = "score-test",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 7, 1 to 1),
            remainingBagCount = 20
        )

        // Place QUARTZY horizontally at (5,7)..(11,7):
        // (7,7) is 2W (center), (11,7) is 2L (Blank=0 so 0*2=0). Base = 10+1+1+1+1+10+0 = 24 -> *2 = 48 + 50 Full-Rack Bonus = 98
        val play1 = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(5, 7), 0),
                TilePlacementInput(Coord(6, 7), 1),
                TilePlacementInput(Coord(7, 7), 2),
                TilePlacementInput(Coord(8, 7), 3),
                TilePlacementInput(Coord(9, 7), 4),
                TilePlacementInput(Coord(10, 7), 5),
                TilePlacementInput(Coord(11, 7), 6, assignedBlankSymbol = "Y")
            )
        )
        val preview1 = MatchEngine.previewPlay(state, 0, play1, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(50, preview1.fullRackBonusAwarded)
        assertEquals(98, preview1.totalScore)

        state = MatchEngine.applyPlayWords(state, 0, play1, lex, drawnReplacementTiles = emptyList())
        assertEquals(98, state.scores[0])

        // Next turn: Bob plays 'A' at (10,8) under Z(10,7) -> forms ZA; (10,7) already covered, (10,8) has no bonus -> 10 + 1 = 11
        val play2 = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(10, 8), 7)))
        val preview2 = MatchEngine.previewPlay(state, 1, play2, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(11, preview2.totalScore)
    }

    @Test
    fun matchClocksHandlePerTurnAutoPassAndChessClockOvertimeAndForfeit() {
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        // Per-Turn Timer auto-pass
        val perTurnRuleset = Ruleset.classic().copy(
            matchClock = MatchClockConfig(mode = MatchClockMode.PER_TURN, perTurnSeconds = 30)
        )
        var state = MatchEngine.createInitialState(
            "clk1", perTurnRuleset, seats, mapOf(0 to emptyList(), 1 to emptyList()), mapOf(0 to 7, 1 to 7), 50
        )
        state = MatchEngine.tickClock(state, 31_000L)
        assertEquals("Expired Per-Turn timer must auto-pass to seat 1", 1, state.activeSeatIndex)
        assertEquals(1, state.consecutiveScorelessTurns)

        // Chess Clock point penalty per overtime minute
        val chessPenaltyRuleset = Ruleset.classic().copy(
            matchClock = MatchClockConfig(
                mode = MatchClockMode.CHESS_CLOCK,
                chessTotalSeconds = 60,
                overtimePolicy = ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE,
                overtimePenaltyPerMinute = 10
            )
        )
        var chessState = MatchEngine.createInitialState(
            "clk2", chessPenaltyRuleset, seats, mapOf(0 to emptyList(), 1 to emptyList()), mapOf(0 to 7, 1 to 7), 50
        )
        chessState = MatchEngine.tickClock(chessState, 65_000L) // 5 seconds into overtime = 1st overtime minute = -10 pts
        assertEquals(-10, chessState.scores[0])
        assertEquals(MatchStatus.IN_PROGRESS, chessState.status)

        // Chess Clock forfeit policy
        val chessForfeitRuleset = chessPenaltyRuleset.copy(
            matchClock = chessPenaltyRuleset.matchClock.copy(overtimePolicy = ChessOvertimePolicy.FORFEIT_ON_EXPIRY)
        )
        var forfeitState = MatchEngine.createInitialState(
            "clk3", chessForfeitRuleset, seats, mapOf(0 to emptyList(), 1 to emptyList()), mapOf(0 to 7, 1 to 7), 50
        )
        forfeitState = MatchEngine.tickClock(forfeitState, 61_000L)
        assertEquals(MatchStatus.FINISHED, forfeitState.status)
    }

    @Test
    fun endGameRemainingRackScoringAndOverrideLockEnforcement() {
        val lex = testLexicon(listOf("CAT"))
        val lockedRuleset = Ruleset.classic().copy(overrideLock = true)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1))
        val rack1 = listOf(Tile(3, "Z", 10), Tile(4, "Q", 10))
        var state = MatchEngine.createInitialState(
            "end1", lockedRuleset, seats, mapOf(0 to rack0, 1 to rack1), mapOf(0 to 3, 1 to 2), remainingBagCount = 0
        )

        // Override Lock enabled -> mid-match override must throw
        var threw = false
        try {
            MatchEngine.applyApprovedWordOverride(
                state,
                MatchEngine.OverrideProposal("pr1", "ZORBLE", false, "p0", setOf("p0", "p1")),
                lex
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Override Lock must prevent mid-Match edits", threw)

        // Alice plays CAT with 0 bag remaining -> empties Rack -> triggers End-Game and takes Bob's 20 remaining rack pts!
        val play = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(6, 7), 0),
                TilePlacementInput(Coord(7, 7), 1),
                TilePlacementInput(Coord(8, 7), 2)
            )
        )
        state = MatchEngine.applyPlayWords(state, 0, play, lex, drawnReplacementTiles = emptyList())
        assertEquals(MatchStatus.FINISHED, state.status)
        assertEquals(MatchEndCode.PLAYER_EMPTIED_RACK, state.endCode)
        assertEquals("Alice", state.endActorName)
        // CAT = (3+1+1)*2 = 10 + Bob's 20 remaining rack points = 30; Bob = -20
        assertEquals(30, state.scores[0])
        assertEquals(-20, state.scores[1])
    }

    @Test
    fun honorRulesFreePlayAcceptsAnyTwoPlusWordUnlessBanned() {
        val emptyLex = testLexicon(emptyList())
        val ruleset = Ruleset.classic().copy(
            freePlayHonorRules = true,
            wordOverrides = WordOverrideList(id = "ov", name = "Test", bannedWords = setOf("XYZ"))
        )
        emptyLex.applyOverrides(ruleset.wordOverrides)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(Tile(0, "X", 8), Tile(1, "Y", 4), Tile(2, "Z", 10), Tile(3, "Q", 10))
        val state = MatchEngine.createInitialState(
            "honor1", ruleset, seats, mapOf(0 to rack0, 1 to emptyList()), mapOf(0 to 4, 1 to 0), 20
        )

        // Any invented 2+ letter word (XQ) is accepted under Honor Rules
        val freePlay = TurnAction.PlayWords(
            listOf(TilePlacementInput(Coord(7, 7), 0), TilePlacementInput(Coord(8, 7), 3))
        )
        val validPreview = MatchEngine.previewPlay(state, 0, freePlay, emptyLex)
        assertTrue("Honor Rules should accept arbitrary 2+ word XQ, got $validPreview", validPreview is MatchEngine.MovePreviewResult.Valid)

        // Banned word XYZ is still rejected with WORDS_BANNED
        val bannedPlay = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(6, 7), 0),
                TilePlacementInput(Coord(7, 7), 1),
                TilePlacementInput(Coord(8, 7), 2)
            )
        )
        val bannedPreview = MatchEngine.previewPlay(state, 0, bannedPlay, emptyLex) as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.WORDS_BANNED, bannedPreview.code)
        assertEquals(listOf("XYZ"), bannedPreview.invalidWords)
    }

    @Test
    fun structuredInvalidMoveCodesAndMatchEndCodesArePopulated() {
        val lex = testLexicon(listOf("CAT", "AT"))
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(
            Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1),
            Tile(3, "Z", 10), Tile(4, "", 0, isBlank = true)
        )
        val rack1 = listOf(Tile(5, "A", 1), Tile(6, "T", 1))
        val state = MatchEngine.createInitialState(
            "codes1",
            Ruleset.classic().copy(
                matchClock = MatchClockConfig(
                    mode = MatchClockMode.CHESS_CLOCK,
                    chessTotalSeconds = 30,
                    overtimePolicy = ChessOvertimePolicy.FORFEIT_ON_EXPIRY
                )
            ),
            seats,
            mapOf(0 to rack0, 1 to rack1),
            mapOf(0 to 5, 1 to 2),
            remainingBagCount = 20
        )

        // Wrong seat -> NOT_YOUR_TURN
        val wrongSeat = MatchEngine.previewPlay(state, 1, TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 5))), lex)
            as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.NOT_YOUR_TURN, wrongSeat.code)

        // Empty placements -> NO_TILES_PLACED
        val emptyPlay = MatchEngine.previewPlay(state, 0, TurnAction.PlayWords(emptyList()), lex)
            as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.NO_TILES_PLACED, emptyPlay.code)

        // Blank without symbol -> BLANK_NEEDS_SYMBOL
        val blankErr = MatchEngine.previewPlay(state, 0, TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 4))), lex)
            as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.BLANK_NEEDS_SYMBOL, blankErr.code)

        // Off-center opening -> FIRST_PLAY_START_ZONE
        val offCenter = MatchEngine.previewPlay(
            state, 0, TurnAction.PlayWords(listOf(TilePlacementInput(Coord(0, 0), 0), TilePlacementInput(Coord(1, 0), 1))), lex
        ) as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.FIRST_PLAY_START_ZONE, offCenter.code)

        // Single tile on start -> FIRST_PLAY_MIN_TWO
        val oneTile = MatchEngine.previewPlay(state, 0, TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 0))), lex)
            as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.FIRST_PLAY_MIN_TWO, oneTile.code)

        // Non-collinear -> NOT_SINGLE_LINE
        val diag = MatchEngine.previewPlay(
            state, 0, TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 0), TilePlacementInput(Coord(8, 8), 1))), lex
        ) as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.NOT_SINGLE_LINE, diag.code)

        // Unknown word -> WORDS_NOT_IN_DICTIONARY
        val badWord = MatchEngine.previewPlay(
            state, 0, TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 0), TilePlacementInput(Coord(8, 7), 3))), lex
        ) as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.WORDS_NOT_IN_DICTIONARY, badWord.code)
        assertEquals(listOf("CZ"), badWord.invalidWords)

        // Clock expiry -> CLOCK_EXPIRED + endActorName
        val timedOut = MatchEngine.tickClock(state, 31_000L)
        assertEquals(MatchStatus.FINISHED, timedOut.status)
        assertEquals(MatchEndCode.CLOCK_EXPIRED, timedOut.endCode)
        assertEquals("Alice", timedOut.endActorName)

        // Explicit resign -> ALL_OPPONENTS_RESIGNED + endActorName
        val resigned = MatchEngine.applyResign(state, 0)
        assertEquals(MatchStatus.FINISHED, resigned.status)
        assertEquals(MatchEndCode.ALL_OPPONENTS_RESIGNED, resigned.endCode)
        assertEquals("Alice", resigned.endActorName)

        // Consecutive scoreless turns -> CONSECUTIVE_SCORELESS_TURNS
        var scoreless = state
        var guard = 0
        while (scoreless.status == MatchStatus.IN_PROGRESS && guard < 10) {
            scoreless = MatchEngine.applyPass(scoreless, scoreless.activeSeatIndex)
            guard++
        }
        assertEquals(MatchStatus.FINISHED, scoreless.status)
        assertEquals(MatchEndCode.CONSECUTIVE_SCORELESS_TURNS, scoreless.endCode)
    }
}
