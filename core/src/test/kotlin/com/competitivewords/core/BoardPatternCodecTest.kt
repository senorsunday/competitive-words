package com.competitivewords.core

import com.competitivewords.core.board.BoardPattern
import com.competitivewords.core.board.BoardPatternCodec
import com.competitivewords.core.board.BoardPatternTransforms
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.board.PaintSymmetryMode
import com.competitivewords.core.board.PatternFitMode
import com.competitivewords.core.model.*
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.*
import org.junit.Test

class BoardPatternCodecTest {

    @Test
    fun compactCodeRoundTripsClassic15x15AndRectangularAndBlockedSquares() {
        val classicBonuses = BonusLayoutGenerator.generate(15, 15, BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC))
        val classicPattern = BoardPattern("Classic Mirror", 15, 15, classicBonuses)
        val compact = BoardPatternCodec.encodeCompact(classicPattern)
        assertTrue(compact.startsWith(BoardPatternCodec.PREFIX_V1))
        assertTrue("15x15 classic pattern should compress tightly for QR (< 180 chars), got ${compact.length}", compact.length < 180)

        val decoded = BoardPatternCodec.decode(compact)
        assertEquals("Classic Mirror", decoded.name)
        assertEquals(15, decoded.width)
        assertEquals(15, decoded.height)
        assertEquals(classicPattern.normalizedBonuses(), decoded.bonuses)

        // Rectangular 19x11 with blocked walls and all bonus types (Start Zone (9,5) cannot be blocked)
        val rectMap = mapOf(
            Coord(0, 0) to BonusSquareType.TRIPLE_WORD,
            Coord(18, 10) to BonusSquareType.DOUBLE_WORD,
            Coord(3, 4) to BonusSquareType.TRIPLE_LETTER,
            Coord(12, 7) to BonusSquareType.DOUBLE_LETTER,
            Coord(2, 2) to BonusSquareType.BLOCKED,
            Coord(9, 5) to BonusSquareType.BLOCKED // Start Zone -> must be stripped!
        )
        val rectPattern = BoardPattern("Fortress 19x11", 19, 11, rectMap)
        val decodedRect = BoardPatternCodec.decode(BoardPatternCodec.encodeCompact(rectPattern))
        assertEquals(19, decodedRect.width)
        assertEquals(11, decodedRect.height)
        assertEquals(BonusSquareType.BLOCKED, decodedRect.bonuses[Coord(2, 2)])
        assertNull("Start Zone must never be blocked", decodedRect.bonuses[Coord(9, 5)])
        assertEquals(rectPattern.normalizedBonuses(), decodedRect.bonuses)
    }

    @Test
    fun jsonAndAsciiFormatsRoundTripAndAutoDetect() {
        val bonuses = mapOf(
            Coord(0, 0) to BonusSquareType.TRIPLE_WORD,
            Coord(4, 0) to BonusSquareType.TRIPLE_WORD,
            Coord(1, 1) to BonusSquareType.DOUBLE_LETTER,
            Coord(3, 1) to BonusSquareType.TRIPLE_LETTER,
            Coord(2, 2) to BonusSquareType.DOUBLE_WORD,
            Coord(0, 2) to BonusSquareType.BLOCKED,
            Coord(4, 2) to BonusSquareType.BLOCKED
        )
        val original = BoardPattern("Arena \"Alpha\" \\ 1", 5, 5, bonuses)

        // JSON round-trip
        val json = BoardPatternCodec.encodeJson(original)
        assertTrue(json.contains(BoardPatternCodec.JSON_FORMAT_ID))
        val fromJson = BoardPatternCodec.decode(json)
        assertEquals(original.name, fromJson.name)
        assertEquals(5, fromJson.width)
        assertEquals(5, fromJson.height)
        assertEquals(original.normalizedBonuses(), fromJson.bonuses)

        // ASCII compact grid round-trip
        val ascii = BoardPatternCodec.encodeAsciiGrid(original, includeHeader = true)
        val fromAscii = BoardPatternCodec.decode(ascii)
        assertEquals(original.name, fromAscii.name)
        assertEquals(original.normalizedBonuses(), fromAscii.bonuses)

        // Token-separated ASCII grid parsing
        val tokenGrid = """
            # Name: Token Grid
            3W .  .  .  3W
            .  2L .  3L .
            #  .  2W .  #
            .  .  .  .  .
            .  .  .  .  .
        """.trimIndent()
        val fromTokens = BoardPatternCodec.decode(tokenGrid)
        assertEquals("Token Grid", fromTokens.name)
        assertEquals(original.normalizedBonuses(), fromTokens.bonuses)
    }

    @Test
    fun decodeExtractsBoardPatternFromFullRulesetShareCode() {
        val customMap = mapOf(
            Coord(0, 0) to BonusSquareType.TRIPLE_WORD,
            Coord(6, 6) to BonusSquareType.TRIPLE_WORD,
            Coord(3, 3) to BonusSquareType.DOUBLE_WORD,
            Coord(1, 3) to BonusSquareType.BLOCKED
        )
        val ruleset = Ruleset.classic().copy(
            id = "custom-7",
            name = "Mini Maze",
            boardWidth = 7,
            boardHeight = 7,
            bonusLayout = BonusLayoutSpec(
                kind = BonusLayoutKind.CUSTOM,
                customOverrides = customMap
            )
        )
        val code = RulesetCodec.encode(ruleset)
        val extracted = BoardPatternCodec.decode(code)
        assertEquals("Mini Maze", extracted.name)
        assertEquals(7, extracted.width)
        assertEquals(7, extracted.height)
        assertEquals(customMap, extracted.bonuses)
    }

    @Test
    fun symmetryOrbitsAndGeometricTransformsWorkCorrectly() {
        // 8-way on square 15x15
        val eight = BoardPatternTransforms.symmetryTargets(Coord(1, 3), 15, 15, PaintSymmetryMode.EIGHT_WAY)
        assertEquals(8, eight.size)
        assertTrue(Coord(3, 1) in eight)
        assertTrue(Coord(13, 11) in eight)

        // 8-way gracefully reduces to 4-way on non-square 15x11
        val rectFour = BoardPatternTransforms.symmetryTargets(Coord(1, 3), 15, 11, PaintSymmetryMode.EIGHT_WAY)
        assertEquals(4, rectFour.size)

        // 180-degree rotational symmetry
        val rot180 = BoardPatternTransforms.symmetryTargets(Coord(1, 2), 9, 9, PaintSymmetryMode.ROTATIONAL_180)
        assertEquals(setOf(Coord(1, 2), Coord(7, 6)), rot180.toSet())

        // Rotate 90 clockwise on rectangular 6x4 -> 4x6
        val rectBonuses = mapOf(Coord(0, 0) to BonusSquareType.TRIPLE_WORD)
        val (rotated, newW, newH) = BoardPatternTransforms.rotateClockwise90(rectBonuses, 6, 4)
        assertEquals(4, newW)
        assertEquals(6, newH)
        assertEquals(BonusSquareType.TRIPLE_WORD, rotated[Coord(3, 0)])

        // Flip H and Flip V
        val flipH = BoardPatternTransforms.flipHorizontal(mapOf(Coord(1, 0) to BonusSquareType.DOUBLE_WORD), 7, 7)
        assertEquals(BonusSquareType.DOUBLE_WORD, flipH[Coord(5, 0)])
        val flipV = BoardPatternTransforms.flipVertical(mapOf(Coord(1, 0) to BonusSquareType.DOUBLE_WORD), 7, 7)
        assertEquals(BonusSquareType.DOUBLE_WORD, flipV[Coord(1, 6)])
    }

    @Test
    fun fitOntoDimensionsSupportsResizeCenterAndScale() {
        val pattern = BoardPattern(
            name = "Small 5x5",
            width = 5,
            height = 5,
            bonuses = mapOf(
                Coord(0, 0) to BonusSquareType.TRIPLE_WORD,
                Coord(2, 2) to BonusSquareType.DOUBLE_WORD,
                Coord(4, 4) to BonusSquareType.TRIPLE_WORD
            )
        )

        val resized = BoardPatternTransforms.fitOntoDimensions(pattern, 15, 15, PatternFitMode.RESIZE_TO_PATTERN)
        assertEquals(5, resized.width)
        assertEquals(5, resized.height)

        val centered = BoardPatternTransforms.fitOntoDimensions(pattern, 15, 15, PatternFitMode.CENTER_ON_BOARD)
        assertEquals(15, centered.width)
        assertEquals(BonusSquareType.DOUBLE_WORD, centered.bonuses[Coord(7, 7)])
        assertEquals(BonusSquareType.TRIPLE_WORD, centered.bonuses[Coord(5, 5)])

        val scaled = BoardPatternTransforms.fitOntoDimensions(pattern, 15, 15, PatternFitMode.SCALE_TO_FIT)
        assertEquals(15, scaled.width)
        assertEquals(BonusSquareType.TRIPLE_WORD, scaled.bonuses[Coord(0, 0)])
        assertEquals(BonusSquareType.TRIPLE_WORD, scaled.bonuses[Coord(14, 14)])
        assertEquals(BonusSquareType.DOUBLE_WORD, scaled.bonuses[Coord(7, 7)])
    }

    @Test
    fun rulesetCodecPreservesCustomBonusDensityConfig() {
        val customDensity = BonusDensityConfig(
            doubleLetterRatio = 0.20,
            tripleLetterRatio = 0.10,
            doubleWordRatio = 0.12,
            tripleWordRatio = 0.05
        )
        val ruleset = Ruleset.classic().copy(
            id = "dense-rand",
            name = "High Bonus Random",
            bonusLayout = BonusLayoutSpec(
                kind = BonusLayoutKind.SYMMETRIC_RANDOM,
                density = customDensity,
                seed = 777L
            )
        )
        val decoded = RulesetCodec.decode(RulesetCodec.encode(ruleset))
        assertEquals(0.20, decoded.bonusLayout.density.doubleLetterRatio, 0.002)
        assertEquals(0.10, decoded.bonusLayout.density.tripleLetterRatio, 0.002)
        assertEquals(0.12, decoded.bonusLayout.density.doubleWordRatio, 0.002)
        assertEquals(0.05, decoded.bonusLayout.density.tripleWordRatio, 0.002)
        assertEquals(777L, decoded.bonusLayout.seed)
    }
}
