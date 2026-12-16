package com.competitivewords.core

import com.competitivewords.core.board.BoardGeometry
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test

class BoardAndBonusTest {

    private fun testLexicon(words: List<String>): CompositeLexicon = CoreTestFixtures.lexicon(words)

    @Test
    fun startZoneParityAcrossOddEvenAndExtremeBoards() {
        assertEquals(listOf(Coord(7, 7)), StartZone.forDimensions(15, 15).squares())
        assertEquals(
            listOf(Coord(1, 1), Coord(2, 1), Coord(1, 2), Coord(2, 2)),
            StartZone.forDimensions(4, 4).squares()
        )
        assertEquals(listOf(Coord(1, 2), Coord(2, 2)), StartZone.forDimensions(4, 5).squares())
        assertEquals(listOf(Coord(2, 1), Coord(2, 2)), StartZone.forDimensions(5, 4).squares())
        assertEquals(
            listOf(Coord(49, 49), Coord(50, 49), Coord(49, 50), Coord(50, 50)),
            StartZone.forDimensions(100, 100).squares()
        )
    }

    @Test
    fun horizontalWrapWordCrossesEdgeSeam() {
        val ruleset = Ruleset(
            id = "wrap-4x4",
            name = "4x4 H-Wrap",
            boardWidth = 4,
            boardHeight = 4,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = false),
            rackSize = 4
        )
        val lex = testLexicon(listOf("CAT", "AT", "TO"))
        val rack = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1), Tile(3, "O", 1))
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val state = MatchEngine.createInitialState(
            matchId = "m1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack, 1 to emptyList()),
            initialRackCounts = mapOf(0 to 4, 1 to 4),
            remainingBagCount = 12
        )

        // Place C at (3,1), A at (0,1), T at (1,1) -> wraps across right-to-left seam and covers StartZone (1,1)
        val action = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(3, 1), 0),
                TilePlacementInput(Coord(0, 1), 1),
                TilePlacementInput(Coord(1, 1), 2)
            )
        )
        val preview = MatchEngine.previewPlay(state, 0, action, lex)
        assertTrue("Expected valid wrapped word, got $preview", preview is MatchEngine.MovePreviewResult.Valid)
        val valid = preview as MatchEngine.MovePreviewResult.Valid
        assertEquals(listOf("CAT"), valid.formedWords.map { it.word })
        assertFalse(valid.formedWords.first().isClosedLoop)
    }

    @Test
    fun closedLoopWrappedRowDetectsAmbiguityAndResolvesOnChoice() {
        val ruleset = Ruleset(
            id = "loop-4x4",
            name = "4x4 Loop",
            boardWidth = 4,
            boardHeight = 4,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            rackSize = 4
        )
        // Both CATS and SCAT are valid cyclic rotations of C-A-T-S on a 4-wide wrapped row!
        val lex = testLexicon(listOf("CATS", "SCAT"))
        val rack = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1), Tile(3, "S", 1))
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val state = MatchEngine.createInitialState(
            matchId = "m2",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack, 1 to emptyList()),
            initialRackCounts = mapOf(0 to 4, 1 to 4),
            remainingBagCount = 12
        )

        val placements = listOf(
            TilePlacementInput(Coord(0, 1), 0),
            TilePlacementInput(Coord(1, 1), 1),
            TilePlacementInput(Coord(2, 1), 2),
            TilePlacementInput(Coord(3, 1), 3)
        )

        val ambiguous = MatchEngine.previewPlay(state, 0, TurnAction.PlayWords(placements), lex)
        assertTrue("Expected AmbiguousCyclicLoop, got $ambiguous", ambiguous is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop)
        val loop = ambiguous as MatchEngine.MovePreviewResult.AmbiguousCyclicLoop
        assertEquals(setOf("CATS", "SCAT"), loop.validRotations.map { it.word }.toSet())

        val scatRotation = loop.validRotations.first { it.word == "SCAT" }
        val resolved = MatchEngine.previewPlay(
            state,
            0,
            TurnAction.PlayWords(placements, chosenLoopStarts = mapOf(loop.spanKey to scatRotation.rotationStart)),
            lex
        )
        assertTrue("Expected Valid after disambiguation, got $resolved", resolved is MatchEngine.MovePreviewResult.Valid)
        val valid = resolved as MatchEngine.MovePreviewResult.Valid
        assertEquals(listOf("SCAT"), valid.formedWords.map { it.word })
        assertTrue(valid.formedWords.first().isClosedLoop)
        // Full-rack bonus awarded for placing all 4 tiles on a 4-tile rack!
        assertEquals(50, valid.fullRackBonusAwarded)
    }

    @Test
    fun allFourBonusLayoutGeneratorsWorkFrom4x4To100x100() {
        // Competitive Words original 15x15 counts: 8 3W, 17 2W, 12 3L, 24 2L = 61 total bonus squares
        val classic15 = BonusLayoutGenerator.generate(15, 15, BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC))
        assertEquals(61, classic15.size)
        assertEquals(8, classic15.values.count { it == BonusSquareType.TRIPLE_WORD })
        assertEquals(17, classic15.values.count { it == BonusSquareType.DOUBLE_WORD })
        assertEquals(12, classic15.values.count { it == BonusSquareType.TRIPLE_LETTER })
        assertEquals(24, classic15.values.count { it == BonusSquareType.DOUBLE_LETTER })
        // Must be 8-fold symmetric and distinct from Scrabble (3W at 0,0) and Words With Friends (TW at 3,0)
        for ((c, bonus) in classic15) {
            assertEquals(bonus, classic15[Coord(14 - c.x, c.y)])
            assertEquals(bonus, classic15[Coord(c.x, 14 - c.y)])
            assertEquals(bonus, classic15[Coord(c.y, c.x)])
        }
        assertNotEquals(BonusSquareType.TRIPLE_WORD, classic15[Coord(0, 0)])
        assertNotEquals(BonusSquareType.TRIPLE_WORD, classic15[Coord(3, 0)])
        assertEquals(BonusSquareType.TRIPLE_WORD, classic15[Coord(0, 2)])

        // 4-Way Symmetric Random must be strictly symmetric across both X and Y axes
        val sym16 = BonusLayoutGenerator.generate(16, 12, BonusLayoutSpec(BonusLayoutKind.SYMMETRIC_RANDOM, seed = 99L))
        assertTrue(sym16.isNotEmpty())
        for ((c, bonus) in sym16) {
            assertEquals(bonus, sym16[Coord(15 - c.x, c.y)])
            assertEquals(bonus, sym16[Coord(c.x, 11 - c.y)])
            assertEquals(bonus, sym16[Coord(15 - c.x, 11 - c.y)])
        }

        // Repeating Geometric patterns & Fully Random on 100x100 board
        for (pattern in GeometricPattern.values()) {
            val geo = BonusLayoutGenerator.generate(
                100, 100,
                BonusLayoutSpec(BonusLayoutKind.REPEATING_GEOMETRIC, geometricPattern = pattern)
            )
            assertTrue("Pattern $pattern should populate bonuses on 100x100", geo.size > 100)
        }

        val rand100 = BonusLayoutGenerator.generate(
            100, 100,
            BonusLayoutSpec(BonusLayoutKind.FULLY_RANDOM, seed = 7L)
        )
        assertTrue("Fully random 100x100 should have ~2700 bonus squares", rand100.size in 2400..3000)

        // 4x4 Scaled Classic should not crash and must include Start Zone 2W
        val small4 = BonusLayoutGenerator.generate(4, 4, BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC))
        assertEquals(BonusSquareType.DOUBLE_WORD, small4[Coord(1, 1)])
    }

    @Test
    fun twoDirectionPlacementIsRejected() {
        val ruleset = Ruleset.classic()
        val lex = testLexicon(listOf("CAT", "AT", "CA"))
        val rack = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1))
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val state = MatchEngine.createInitialState(
            "m-lshape", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 3, 1 to 3), 20
        )
        // L-shaped placement: (7,7), (8,7), (7,8) spans both row 7 and col 7
        val action = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 7), 0),
                TilePlacementInput(Coord(8, 7), 1),
                TilePlacementInput(Coord(7, 8), 2)
            )
        )
        val preview = MatchEngine.previewPlay(state, 0, action, lex)
        assertTrue("Expected two-direction placement to be rejected, got $preview", preview is MatchEngine.MovePreviewResult.Invalid)
        assertEquals(
            MatchEngine.InvalidMoveCode.NOT_SINGLE_LINE,
            (preview as MatchEngine.MovePreviewResult.Invalid).code
        )
    }

    @Test
    fun rulesetNameRejectsNewlinesAndGeneratesCleanAutoName() {
        assertTrue(Ruleset.classic().isBuiltIn)
        assertEquals("My Custom Rules", Ruleset.sanitizeName("My\nCustom\r\nRules"))
        val autoName = Ruleset.autoGeneratedName(
            width = 20,
            height = 20,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            bonusKind = BonusLayoutKind.FULLY_RANDOM,
            languageCodes = listOf("en", "es")
        )
        assertFalse('\n' in autoName)
        assertEquals("20×20 Torus Random (EN+ES)", autoName)

        var rejected = false
        try {
            Ruleset(id = "bad", name = "Line1\nLine2")
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue("Ruleset constructor must reject newlines in name", rejected)
    }
}
