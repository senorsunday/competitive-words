package com.competitivewords.core

import com.competitivewords.core.board.BoardPatternCodec
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.ui.BoardPaletteTokens
import com.competitivewords.core.util.MessageTurnCodec
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.ReplayHtmlExporter
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for PR #3 batch 2 core fixes:
 * - BoardPatternCodec '◎' center-target token parsing
 * - GrowingBoardEngine.chaseStartZone excluding interior void coordinates
 * - ThemeModeEngine supplementary Unicode code-point trimming
 * - BoardPaletteTokens Midnight Obsidian grid-line contrast >= 3.0:1
 * - ReplayHtmlExporter preserving both start-zone class and bonus label
 * - Legacy share/replay/turn code detection helpers
 */
class Pr3Batch2FixesTest {

    @Test
    fun boardPatternCodecParsesCenterTargetTokenAsDoubleWord() {
        val text = """
            . . . . .
            . . . . .
            . . ◎ . .
            . . . . .
            . . . . .
        """.trimIndent()
        val parsed = BoardPatternCodec.decodeAsciiGrid(text)
        assertEquals(5, parsed.width)
        assertEquals(5, parsed.height)
        assertEquals(BonusSquareType.DOUBLE_WORD, parsed.bonuses[Coord(2, 2)])
    }

    @Test
    fun chaseStartZoneExcludesInteriorVoidSquares() {
        val zone = GrowingBoardEngine.chaseStartZone(boardSize = 7, decayedCenterRadius = 1)
        // Center (3,3) is decayed void -> must NOT be part of startZone
        assertFalse(zone.contains(Coord(3, 3)))
        assertFalse(zone.squares().contains(Coord(3, 3)))
        // Ring around center (2,2)..(4,4) excluding (3,3) has 8 squares
        assertEquals(8, zone.squares().size)
        assertTrue(zone.contains(Coord(2, 2)))
        assertTrue(zone.contains(Coord(4, 3)))
    }

    @Test
    fun themeModeEngineTrimsSupplementaryUnicodePunctuationWithoutCorruptingSurrogates() {
        // U+1F34E (🍎, non-letter/digit emoji) and U+1D7D9 (𝟙, mathematical bold digit 1)
        val parsed = ThemeModeEngine.parseCustomWordInput("🍎APPLE🍎, ✦BANANA✦, 𝟙CHERRY𝟙")
        assertTrue(parsed.words.contains("APPLE"))
        assertTrue(parsed.words.contains("BANANA"))
        // U+1D7D9 is a supplementary digit, so trimming must not corrupt surrogate pairs
        assertFalse(parsed.words.any { it.contains('\uFFFD') })
    }

    @Test
    fun midnightObsidianGridLinesMeetNonTextContrastRatio() {
        val palette = BoardPaletteTokens.boardThemeSpec(BoardPaletteTokens.BOARD_THEME_MIDNIGHT_OBSIDIAN)
        val darkRatio = BoardPaletteTokens.wcagContrastRatio(palette.gridLineDark, palette.emptyCellDark)
        val lightRatio = BoardPaletteTokens.wcagContrastRatio(palette.gridLineLight, palette.emptyCellLight)
        assertTrue("Midnight Obsidian dark grid contrast was $darkRatio, expected >= 3.0", darkRatio >= 3.0)
        assertTrue("Midnight Obsidian light grid contrast was $lightRatio, expected >= 3.0", lightRatio >= 3.0)
    }

    @Test
    fun replayHtmlExporterPreservesStartZoneAndBonusClass() {
        val replay = ReplayCodec.PortableReplay(
            rulesetName = "Standard 5x5",
            boardWidth = 5,
            boardHeight = 5,
            topology = BoardTopology(),
            bonusSquares = mapOf(Coord(2, 2) to BonusSquareType.DOUBLE_WORD),
            placedTiles = emptyList(),
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob"),
            finalScores = mapOf(0 to 0, 1 to 0),
            highestWord = "",
            highestWordScore = 0,
            totalTurns = 0,
            endReason = "Finished",
            playTurnRecords = emptyList()
        )
        val html = ReplayHtmlExporter.exportHtml(replay)
        assertTrue(
            "Start square with bonus should keep b-S class and ◎ 2W label",
            html.contains("b-S b-DW") && html.contains("◎ 2W")
        )
    }

    @Test
    fun legacyCodecFormatDetectionHelpersRecognizeLegacyPrefixes() {
        assertTrue(RulesetCodec.isLegacyCode("CW1:abc123"))
        assertFalse(RulesetCodec.isLegacyCode("CW2:abc123"))
        assertTrue(ReplayCodec.isLegacyCode("CWR1:abc123"))
        assertFalse(ReplayCodec.isLegacyCode("CWR2:abc123"))
        assertTrue(MessageTurnCodec.isLegacyCode("CWT1:abc123"))
        assertFalse(MessageTurnCodec.isLegacyCode("CWT2:abc123"))

        val legacyRulesetErr = runCatching { RulesetCodec.decode("CW1:abc123") }.exceptionOrNull()
        assertTrue(legacyRulesetErr?.message?.contains("CW1", ignoreCase = true) == true)
    }
}
