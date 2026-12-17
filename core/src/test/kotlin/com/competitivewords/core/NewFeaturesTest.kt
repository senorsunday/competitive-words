package com.competitivewords.core

import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.engine.WordBankEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewFeaturesTest {

    private fun testLexicon(words: List<String>): CompositeLexicon =
        CoreTestFixtures.lexicon(words, splitDigraphs = true, id = "en")

    @Test
    fun mysteryBonusesPresetRoundTripsViaCodec() {
        val preset = RulesetPresets.allPresets().first { it.id == RulesetPresets.PresetId.MYSTERY_BONUSES }.ruleset
        assertTrue(preset.mysteryBonusSquares)
        val encoded = RulesetCodec.encode(preset)
        val decoded = RulesetCodec.decode(encoded, newId = preset.id)
        assertTrue(decoded.mysteryBonusSquares)
        assertEquals(preset.id, decoded.id)
    }

    @Test
    fun crosswordIslandsPresetHasBlockedSquaresAndEngineRejectsPlacement() {
        val preset = RulesetPresets.allPresets().first { it.id == RulesetPresets.PresetId.CROSSWORD_ISLANDS }.ruleset
        assertTrue(preset.bonusLayout.customOverrides.values.any { it == BonusSquareType.BLOCKED })

        val blockedCoord = preset.bonusLayout.customOverrides.entries.first { it.value == BonusSquareType.BLOCKED }.key
        val tile = Tile(id = 1, symbol = "A", points = 1, isBlank = false)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val state = MatchEngine.createInitialState(
            matchId = "test-blocked",
            ruleset = preset,
            seats = seats,
            initialRacks = mapOf(0 to listOf(tile), 1 to emptyList()),
            initialRackCounts = mapOf(0 to 1, 1 to 0),
            remainingBagCount = 50
        )
        assertTrue(state.board.isBlocked(blockedCoord))

        val lex = testLexicon(listOf("AT", "QI", "CAT"))
        val preview = MatchEngine.previewPlay(
            state = state,
            seatIndex = 0,
            action = TurnAction.PlayWords(listOf(TilePlacementInput(blockedCoord, tile.id))),
            lexicon = lex
        )
        assertTrue(preview is MatchEngine.MovePreviewResult.Invalid)
        assertEquals(
            MatchEngine.InvalidMoveCode.SQUARE_BLOCKED,
            (preview as MatchEngine.MovePreviewResult.Invalid).code
        )
    }

    @Test
    fun rackLeaveEvaluatorAnalyzesBlankAndSAndHeavyDump() {
        val blankTile = Tile(1, "?", 0, isBlank = true)
        val sTile = Tile(2, "S", 1, isBlank = false)
        val qTile = Tile(3, "Q", 10, isBlank = false)
        val eTile = Tile(4, "E", 1, isBlank = false)
        val rTile = Tile(5, "R", 1, isBlank = false)

        val keepBlank = RackLeaveEvaluator.analyzeLeave(
            rackBefore = listOf(blankTile, eTile, rTile),
            leave = listOf(blankTile, eTile),
            englishValues = true
        )
        assertEquals(RackLeaveEvaluator.LeaveReasonCode.KEEPS_BLANK, keepBlank.reasonCode)
        assertTrue(keepBlank.leaveEquity > 0.0)

        val keepS = RackLeaveEvaluator.analyzeLeave(
            rackBefore = listOf(sTile, eTile, rTile),
            leave = listOf(sTile, eTile),
            englishValues = true
        )
        assertEquals(RackLeaveEvaluator.LeaveReasonCode.KEEPS_S, keepS.reasonCode)

        val dumpHeavy = RackLeaveEvaluator.analyzeLeave(
            rackBefore = listOf(qTile, eTile, rTile),
            leave = listOf(eTile, rTile),
            englishValues = true
        )
        assertEquals(RackLeaveEvaluator.LeaveReasonCode.DUMPS_HEAVY, dumpHeavy.reasonCode)
    }

    @Test
    fun wordBankSpacedRepetitionAdvancesAndResetsMastery() {
        val now = 1_700_000_000_000L
        var bank = WordBankEngine.addOrUpdate(emptyList(), "QI", "en", 11, nowEpochMs = now)
        assertEquals(1, WordBankEngine.dueForReview(bank, now).size)

        bank = WordBankEngine.recordReview(bank, "QI", remembered = true, nowEpochMs = now)
        assertEquals(1, bank.first().masteryLevel)
        assertEquals(1, bank.first().reviewCount)
        assertTrue(bank.first().nextReviewEpochMs > now)
        assertTrue(WordBankEngine.dueForReview(bank, now + 60_000L).isEmpty())

        bank = WordBankEngine.recordReview(bank, "QI", remembered = false, nowEpochMs = now + 100_000L)
        assertEquals(0, bank.first().masteryLevel)
        assertEquals(2, bank.first().reviewCount)
    }

    @Test
    fun curatedStudyDecksExtractTwoLetterAndQWithoutUWords() {
        val lex = testLexicon(listOf("QI", "ZA", "XI", "QAT", "QADI", "QUEEN", "QUARTZ", "CAT"))
        val twoLetter = RackPracticeEngine.buildCuratedDeck(lex, RackPracticeEngine.CuratedDeckKind.TWO_LETTER)
        assertTrue(twoLetter.containsAll(listOf("QI", "ZA", "XI")))
        assertFalse(twoLetter.contains("CAT"))

        val qNoU = RackPracticeEngine.buildCuratedDeck(lex, RackPracticeEngine.CuratedDeckKind.Q_WITHOUT_U)
        assertTrue(qNoU.containsAll(listOf("QI", "QAT", "QADI")))
        assertFalse(qNoU.contains("QUEEN"))
        assertFalse(qNoU.contains("QUARTZ"))
    }

    @Test
    fun matchReplayComputesMomentumAndHeatmapAnalytics() {
        val lex = testLexicon(listOf("CAT", "AT", "TEA", "EAT"))
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        var state = MatchEngine.createInitialState(
            matchId = "analytics-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(
                0 to listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1)),
                1 to listOf(Tile(4, "E", 1), Tile(5, "A", 1))
            ),
            initialRackCounts = mapOf(0 to 3, 1 to 2),
            remainingBagCount = 50
        )

        state = MatchEngine.applyPlayWords(
            state = state,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 2),
                    TilePlacementInput(Coord(9, 7), 3)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        state = MatchEngine.applyPlayWords(
            state = state,
            seatIndex = 1,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(9, 8), 4),
                    TilePlacementInput(Coord(9, 9), 5)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )

        val playRecords = state.turnHistory.filter { it.action is TurnAction.PlayWords }
        val frames = MatchReplay.buildFrames(state.board, playRecords, listOf(0, 1))
        val analytics = MatchReplay.computeAnalytics(frames, focusSeatIndex = 0)

        assertEquals(3, analytics.momentumPoints.size)
        assertEquals(0, analytics.momentumPoints[0].lead)
        assertEquals(10, analytics.momentumPoints[1].lead)
        val catScore = playRecords[0].formedWords.single { it.word == "CAT" }.score
        val teaScore = playRecords[1].formedWords.single { it.word == "TEA" }.score
        assertEquals(10, catScore)
        assertTrue("Fixture expects CAT to out-score TEA", teaScore in 1 until catScore)
        assertEquals(catScore - teaScore, analytics.momentumPoints[2].lead)
        val swing = analytics.biggestSwingPoint!!
        assertEquals("CAT", swing.primaryWord)
        assertEquals(playRecords[0].turnNumber, swing.turnNumber)
        assertEquals(0, swing.seatIndex)
        // Shared square (9, 7) participated in both CAT and TEA, and is the hottest square.
        assertEquals(catScore + teaScore, analytics.squareScoreHeatmap[Coord(9, 7)])
        assertEquals(catScore + teaScore, analytics.maxSquareScore)
    }
}
