package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test

class MatchEngineTest {

    private fun testLexicon(words: List<String>): CompositeLexicon =
        CoreTestFixtures.lexicon(words, splitDigraphs = true, id = "en")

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
        // (7,7) is 2W (Start Zone), (10,7) is 2L (Z=10 -> 20). Base = 10+1+1+1+1+20+0 = 34 -> *2 = 68 + 50 Full-Rack Bonus = 118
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
        assertEquals(118, preview1.totalScore)

        state = MatchEngine.applyPlayWords(state, 0, play1, lex, drawnReplacementTiles = emptyList())
        assertEquals(118, state.scores[0])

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
        // The penalty is kept with its turn, so replays can show it on the right frame.
        assertEquals(
            listOf(ScoreAdjustmentRecord(turnNumber = chessState.turnNumber, seatIndex = 0, delta = -10)),
            chessState.scoreAdjustments
        )
        // A replay frame at that turn includes the penalty; the frame before it doesn't.
        val board = MatchEngine.createBoard(chessPenaltyRuleset)
        val playTurn = TurnRecord(
            turnNumber = chessState.turnNumber, seatIndex = 0, playerId = "p0",
            action = TurnAction.PlayWords(emptyList()), formedWords = emptyList(), scoreDelta = 25, timestampEpochMs = 1L
        )
        val laterTurn = playTurn.copy(turnNumber = chessState.turnNumber + 1, seatIndex = 1, playerId = "p1", scoreDelta = 7)
        val frames = MatchReplay.buildFrames(
            finalBoard = board,
            playRecords = listOf(playTurn, laterTurn),
            seatIndices = listOf(0, 1),
            scoreAdjustments = chessState.scoreAdjustments
        )
        assertEquals(mapOf(0 to 0, 1 to 0), frames[0].scoresBySeat)
        assertEquals(mapOf(0 to 15, 1 to 0), frames[1].scoresBySeat)
        assertEquals(mapOf(0 to 15, 1 to 7), frames[2].scoresBySeat)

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

    @Test
    fun reverseReadingDirectionsSupportLeftAndUpWords() {
        val lex = testLexicon(listOf("CAT", "DOG", "TO", "GO"))
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1))
        val rack1 = listOf(Tile(3, "D", 2), Tile(4, "O", 1), Tile(5, "G", 2))

        // Playing T-A-C left-to-right (reads "CAT" going Left) fails by default
        val classicState = MatchEngine.createInitialState(
            "rev-classic", Ruleset.classic(), seats, mapOf(0 to rack0, 1 to rack1), mapOf(0 to 3, 1 to 3), 20
        )
        val leftCat = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(6, 7), 2), // T
                TilePlacementInput(Coord(7, 7), 1), // A
                TilePlacementInput(Coord(8, 7), 0)  // C
            )
        )
        val classicPreview = MatchEngine.previewPlay(classicState, 0, leftCat, lex)
        assertTrue("Default ruleset should reject right-to-left CAT, got $classicPreview", classicPreview is MatchEngine.MovePreviewResult.Invalid)

        // Enabling allowReverseHorizontal accepts T-A-C as "CAT"
        val revRuleset = Ruleset.classic().copy(allowReverseHorizontal = true, allowReverseVertical = true)
        var state = MatchEngine.createInitialState(
            "rev-both", revRuleset, seats, mapOf(0 to rack0, 1 to rack1), mapOf(0 to 3, 1 to 3), 20
        )
        val leftPreview = MatchEngine.previewPlay(state, 0, leftCat, lex)
        assertTrue("allowReverseHorizontal should accept right-to-left CAT, got $leftPreview", leftPreview is MatchEngine.MovePreviewResult.Valid)
        val validLeft = leftPreview as MatchEngine.MovePreviewResult.Valid
        assertEquals(listOf("CAT"), validLeft.formedWords.map { it.word })
        assertEquals(listOf(true), validLeft.formedWords.map { it.isReversed })
        assertEquals(listOf("CAT ←"), validLeft.formedWords.map { it.displayLabel() })
        assertEquals(10, validLeft.totalScore) // (3+1+1)*2 center star

        // Commit turn 1, then Bob plays O(6,6) above T(6,7) -> reads "TO" going Up!
        state = MatchEngine.applyPlayWords(state, 0, leftCat, lex, drawnReplacementTiles = emptyList())
        val upTo = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(6, 6), 4))) // O above T(6,7) -> bottom-to-top "TO"
        val upPreview = MatchEngine.previewPlay(state, 1, upTo, lex)
        assertTrue("allowReverseVertical should accept bottom-to-top TO, got $upPreview", upPreview is MatchEngine.MovePreviewResult.Valid)
        val validUp = upPreview as MatchEngine.MovePreviewResult.Valid
        assertEquals(listOf("TO"), validUp.formedWords.map { it.word })
        assertEquals(listOf(true), validUp.formedWords.map { it.isReversed })
        assertEquals(listOf("TO ↑"), validUp.formedWords.map { it.displayLabel() })

        // Verify allowReverseHorizontal alone still rejects bottom-to-top TO
        val leftOnlyState = state.copy(ruleset = revRuleset.copy(allowReverseVertical = false))
        val rejectedUp = MatchEngine.previewPlay(leftOnlyState, 1, upTo, lex)
        assertTrue("allowReverseVertical=false must reject bottom-to-top TO, got $rejectedUp", rejectedUp is MatchEngine.MovePreviewResult.Invalid)
    }

    @Test
    fun bidirectionalDoubleAndPalindromeTripleHouseRulesRequireOppositeDirectionsOnAxis() {
        val lex = testLexicon(listOf("STAR", "RATS", "RADAR", "CAT"))
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val starRack = listOf(Tile(0, "S", 1), Tile(1, "T", 1), Tile(2, "A", 1), Tile(3, "R", 1))
        val radarRack = listOf(Tile(10, "R", 1), Tile(11, "A", 1), Tile(12, "D", 2), Tile(13, "A", 1), Tile(14, "R", 1))
        val catRack = listOf(Tile(20, "C", 3), Tile(21, "A", 1), Tile(22, "T", 1))

        val horizStar = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(6, 7), 0),
                TilePlacementInput(Coord(7, 7), 1),
                TilePlacementInput(Coord(8, 7), 2),
                TilePlacementInput(Coord(9, 7), 3)
            )
        )
        val vertStar = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 6), 0),
                TilePlacementInput(Coord(7, 7), 1),
                TilePlacementInput(Coord(7, 8), 2),
                TilePlacementInput(Coord(7, 9), 3)
            )
        )
        val horizRadar = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(5, 7), 10),
                TilePlacementInput(Coord(6, 7), 11),
                TilePlacementInput(Coord(7, 7), 12),
                TilePlacementInput(Coord(8, 7), 13),
                TilePlacementInput(Coord(9, 7), 14)
            )
        )
        val vertRadar = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 5), 10),
                TilePlacementInput(Coord(7, 6), 11),
                TilePlacementInput(Coord(7, 7), 12),
                TilePlacementInput(Coord(7, 8), 13),
                TilePlacementInput(Coord(7, 9), 14)
            )
        )

        // 1. Both house rules enabled, but NO opposite directions enabled -> NO multiplier applies
        val noOppositeRules = Ruleset.classic().copy(
            allowReverseHorizontal = false,
            allowReverseVertical = false,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )
        val noOppStarState = MatchEngine.createInitialState(
            "no-opp-star", noOppositeRules, seats, mapOf(0 to starRack, 1 to catRack), mapOf(0 to 4, 1 to 3), 20
        )
        val noOppStarPreview = MatchEngine.previewPlay(noOppStarState, 0, horizStar, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(8, noOppStarPreview.totalScore) // (1+1+1+1)*2 center star = 8 (no x2)
        assertEquals(BidirectionalWordBonus.NONE, noOppStarPreview.formedWords.single().bidirectionalBonus)

        val noOppRadarState = MatchEngine.createInitialState(
            "no-opp-radar", noOppositeRules, seats, mapOf(0 to radarRack, 1 to catRack), mapOf(0 to 5, 1 to 3), 20
        )
        val noOppRadarPreview = MatchEngine.previewPlay(noOppRadarState, 0, horizRadar, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(12, noOppRadarPreview.totalScore) // (1+1+2+1+1)*2 center star = 12 (no x3)
        assertEquals(BidirectionalWordBonus.NONE, noOppRadarPreview.formedWords.single().bidirectionalBonus)

        // 2. Horizontal opposite directions ONLY (Read Left ON, Read Up OFF) + both house rules ON
        val horizOnlyRules = Ruleset.classic().copy(
            allowReverseHorizontal = true,
            allowReverseVertical = false,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )
        // Horizontal STAR/RATS gets x2
        val hStarState = MatchEngine.createInitialState(
            "h-star", horizOnlyRules, seats, mapOf(0 to starRack, 1 to catRack), mapOf(0 to 4, 1 to 3), 20
        )
        val hStarPreview = MatchEngine.previewPlay(hStarState, 0, horizStar, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(16, hStarPreview.totalScore) // 8 * 2 = 16
        assertEquals(BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE, hStarPreview.formedWords.single().bidirectionalBonus)
        assertEquals("STAR/RATS ×2", hStarPreview.formedWords.single().displayLabel())

        // Vertical STAR does NOT get x2 because Read Up is OFF
        val vStarPreview = MatchEngine.previewPlay(hStarState, 0, vertStar, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(8, vStarPreview.totalScore)
        assertEquals(BidirectionalWordBonus.NONE, vStarPreview.formedWords.single().bidirectionalBonus)

        // Horizontal RADAR gets x3 (palindrome triple, does NOT stack with x2 to x6)
        val hRadarState = MatchEngine.createInitialState(
            "h-radar", horizOnlyRules, seats, mapOf(0 to radarRack, 1 to catRack), mapOf(0 to 5, 1 to 3), 20
        )
        val hRadarPreview = MatchEngine.previewPlay(hRadarState, 0, horizRadar, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(36, hRadarPreview.totalScore) // 12 * 3 = 36
        assertEquals(BidirectionalWordBonus.PALINDROME_TRIPLE, hRadarPreview.formedWords.single().bidirectionalBonus)
        assertEquals("RADAR ×3", hRadarPreview.formedWords.single().displayLabel())

        // Vertical RADAR does NOT get x3 because Read Up is OFF
        val vRadarPreview = MatchEngine.previewPlay(hRadarState, 0, vertRadar, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(12, vRadarPreview.totalScore)
        assertEquals(BidirectionalWordBonus.NONE, vRadarPreview.formedWords.single().bidirectionalBonus)

        // 3. Double bidirectional ONLY (triple palindrome OFF): RADAR still valid both ways -> counts x2
        val doubleOnlyRules = horizOnlyRules.copy(triplePalindromeWords = false)
        val doubleOnlyRadarState = hRadarState.copy(ruleset = doubleOnlyRules)
        val doubleOnlyRadarPreview = MatchEngine.previewPlay(doubleOnlyRadarState, 0, horizRadar, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(24, doubleOnlyRadarPreview.totalScore) // 12 * 2 = 24
        assertEquals(BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE, doubleOnlyRadarPreview.formedWords.single().bidirectionalBonus)
        assertEquals("RADAR ×2", doubleOnlyRadarPreview.formedWords.single().displayLabel())

        // 4. Non-bidirectional word CAT (TAC not in lexicon) gets normal x1
        val catState = MatchEngine.createInitialState(
            "h-cat", horizOnlyRules, seats, mapOf(0 to catRack, 1 to starRack), mapOf(0 to 3, 1 to 4), 20
        )
        val horizCat = TurnAction.PlayWords(
            listOf(TilePlacementInput(Coord(6, 7), 20), TilePlacementInput(Coord(7, 7), 21), TilePlacementInput(Coord(8, 7), 22))
        )
        val catPreview = MatchEngine.previewPlay(catState, 0, horizCat, lex) as MatchEngine.MovePreviewResult.Valid
        assertEquals(10, catPreview.totalScore) // (3+1+1)*2 = 10
        assertEquals(BidirectionalWordBonus.NONE, catPreview.formedWords.single().bidirectionalBonus)

        // 5. RulesetCodec preserves flags when opposite directions are enabled and strips them otherwise
        val encoded = com.competitivewords.core.util.RulesetCodec.encode(horizOnlyRules)
        val decoded = com.competitivewords.core.util.RulesetCodec.decode(encoded)
        assertTrue(decoded.doubleBidirectionalWords)
        assertTrue(decoded.triplePalindromeWords)

        val strippedDecoded = com.competitivewords.core.util.RulesetCodec.decode(
            com.competitivewords.core.util.RulesetCodec.encode(noOppositeRules)
        )
        assertFalse(strippedDecoded.doubleBidirectionalWords)
        assertFalse(strippedDecoded.triplePalindromeWords)
    }

    @Test
    fun boardBeforeTurnLeavesOutAShiftTriggeredByALaterPass() {
        val ruleset = Ruleset.classic()
        val cat = listOf(
            TilePlacementInput(Coord(7, 7), 1), TilePlacementInput(Coord(8, 7), 2), TilePlacementInput(Coord(9, 7), 3)
        )
        val play = TurnRecord(
            2, 0, "p0", TurnAction.PlayWords(cat),
            listOf(FormedWord("CAT", Axis.HORIZONTAL, cat.map { it.coord }, 5)), 5, 1L
        )
        // Turn 3 was a pass that triggered a row-7 shift one square right.
        val shift = ExecutedBoardShift(Axis.HORIZONTAL, 7, ShiftDirection.RIGHT, 3, setOf(Coord(7, 7), Coord(8, 7), Coord(9, 7)))
        val finalBoard = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(
                PlacedTile(Coord(8, 7), Tile(1, "C", 3), 2),
                PlacedTile(Coord(9, 7), Tile(2, "A", 1), 2),
                PlacedTile(Coord(10, 7), Tile(3, "T", 1), 2)
            )
        )
        val frames = com.competitivewords.core.engine.MatchReplay.buildFrames(finalBoard, listOf(play), listOf(0, 1), listOf(shift))
        assertEquals("The last frame includes the trailing shift", setOf(Coord(8, 7), Coord(9, 7), Coord(10, 7)), frames.last().board.placedTiles.keys)
        val before = com.competitivewords.core.engine.MatchReplay.boardBeforeTurn(finalBoard, listOf(play), 3, listOf(shift))
        assertEquals(setOf(Coord(7, 7), Coord(8, 7), Coord(9, 7)), before.placedTiles.keys)
        assertEquals("C", before.placedTiles.getValue(Coord(7, 7)).tile.symbol)
        val afterShift = com.competitivewords.core.engine.MatchReplay.boardBeforeTurn(finalBoard, listOf(play), 4, listOf(shift))
        assertEquals(frames.last().board.placedTiles.keys, afterShift.placedTiles.keys)
        assertTrue(com.competitivewords.core.engine.MatchReplay.boardBeforeTurn(finalBoard, listOf(play), 2, listOf(shift)).placedTiles.isEmpty())
    }

    @Test
    fun blankStandsForOneTileSymbolOnly() {
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(Tile(0, "R", 1), Tile(1, "", 0, isBlank = true), Tile(2, "E", 1))
        val rack1 = listOf(Tile(3, "A", 1))
        fun stateFor(ruleset: Ruleset) = MatchEngine.createInitialState(
            "blank-symbol",
            ruleset,
            seats,
            mapOf(0 to rack0, 1 to rack1),
            mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = 20
        )
        fun play(blank: String, vararg rest: TilePlacementInput) = TurnAction.PlayWords(
            listOf(TilePlacementInput(Coord(7, 7), 0), TilePlacementInput(Coord(8, 7), 1, assignedBlankSymbol = blank)) + rest
        )

        // "ING" on one blank would turn two tiles into RING: refused, though RING is a word.
        val english = stateFor(Ruleset.classic())
        val lex = CoreTestFixtures.lexicon(listOf("RING", "RE"), splitDigraphs = false)
        val multi = MatchEngine.previewPlay(english, 0, play("ING"), lex) as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.BLANK_NEEDS_SYMBOL, multi.code)
        assertFalse(MatchEngine.previewPlay(english, 0, play("ing"), lex) is MatchEngine.MovePreviewResult.Valid)

        // One letter, in either case, is still fine.
        assertTrue(MatchEngine.previewPlay(english, 0, play("e"), lex) is MatchEngine.MovePreviewResult.Valid)

        // A digraph tile that the ruleset deals (Spanish CH) is one tile, so a blank may stand for it.
        val spanish = stateFor(Ruleset.classic().copy(languageCodes = listOf("es")))
        val esLex = CoreTestFixtures.lexicon(listOf("RCH", "RCHE"), splitDigraphs = false)
        assertTrue(MatchEngine.previewPlay(spanish, 0, play("CH"), esLex) is MatchEngine.MovePreviewResult.Valid)
        // English deals no CH tile.
        val noDigraph = MatchEngine.previewPlay(english, 0, play("CH"), esLex) as MatchEngine.MovePreviewResult.Invalid
        assertEquals(MatchEngine.InvalidMoveCode.BLANK_NEEDS_SYMBOL, noDigraph.code)
    }

    @Test
    fun tileSwapRejectsARepeatedTileId() {
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(Tile(0, "Q", 10), Tile(1, "U", 1), Tile(2, "A", 1))
        val state = MatchEngine.createInitialState(
            "swap-dupes",
            Ruleset.classic(),
            seats,
            mapOf(0 to rack0, 1 to listOf(Tile(3, "A", 1))),
            mapOf(0 to rack0.size, 1 to 1),
            remainingBagCount = 50
        )
        // [0, 0] would return one tile and hand back two replacements, growing the rack.
        val repeated = runCatching {
            MatchEngine.applyTileSwap(state, 0, listOf(0, 0), listOf(Tile(10, "E", 1), Tile(11, "E", 1)))
        }
        assertTrue(repeated.exceptionOrNull() is IllegalArgumentException)

        val swapped = MatchEngine.applyTileSwap(state, 0, listOf(0), listOf(Tile(10, "E", 1)))
        assertEquals(listOf(1, 2, 10), swapped.racks[0].orEmpty().map { it.id })
    }
}
