package com.competitivewords.app

import com.competitivewords.app.ui.theme.BoardPalette
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated WCAG 2.1 AA (>= 4.5:1) and AAA (>= 7.0:1) contrast verification for BoardPalette
 * and core theme colors so regressions are caught immediately in CI.
 */
class WcagContrastTest {

    private val white = 0xFFFFFFFFL
    private val black = 0xFF000000L

    @Test
    fun standardBonusSquaresAndTilesMeetWcagAaaContrast() {
        val pairs = listOf(
            "3W vs white" to (BoardPalette.TRIPLE_WORD_HEX to white),
            "2W vs white" to (BoardPalette.DOUBLE_WORD_HEX to white),
            "3L vs white" to (BoardPalette.TRIPLE_LETTER_HEX to white),
            "2L vs white" to (BoardPalette.DOUBLE_LETTER_HEX to white),
            "Tile ivory vs ink" to (BoardPalette.TILE_FACE_LIGHT_HEX to BoardPalette.TILE_TEXT_HEX),
            "Draft tile gold vs ink" to (BoardPalette.TILE_FACE_DRAFT_HEX to BoardPalette.TILE_TEXT_HEX),
            "Last-move tile sky ivory vs ink" to (BoardPalette.TILE_FACE_LAST_MOVE_HEX to BoardPalette.TILE_TEXT_HEX),
            "Selected square spotlight yellow vs black halo" to (BoardPalette.CURSOR_INNER_RING_HEX to BoardPalette.CURSOR_OUTER_RING_HEX),
            "Selected square direction badge yellow vs black" to (BoardPalette.CURSOR_BADGE_FG_HEX to BoardPalette.CURSOR_BADGE_BG_HEX)
        )
        for ((label, pair) in pairs) {
            val ratio = BoardPalette.wcagContrastRatio(pair.first, pair.second)
            assertTrue("$label contrast ratio $ratio must meet WCAG AAA (>= 7.0)", ratio >= 7.0)
        }
    }

    @Test
    fun highContrastBonusSquaresExceedWcagAaaWithMargin() {
        val pairs = listOf(
            "HC 3W vs white" to (BoardPalette.HC_TRIPLE_WORD_HEX to white),
            "HC 2W vs white" to (BoardPalette.HC_DOUBLE_WORD_HEX to white),
            "HC 3L vs white" to (BoardPalette.HC_TRIPLE_LETTER_HEX to white),
            "HC 2L vs white" to (BoardPalette.HC_DOUBLE_LETTER_HEX to white)
        )
        for ((label, pair) in pairs) {
            val ratio = BoardPalette.wcagContrastRatio(pair.first, pair.second)
            assertTrue("$label contrast ratio $ratio must exceed 9.0:1", ratio >= 9.0)
        }
    }

    @Test
    fun coreThemeAccentColorsMeetWcagAaaContrast() {
        val pairs = listOf(
            "Light primary vs white" to (0xFF00527AL to white),
            "Light secondary vs white" to (0xFF1B5E20L to white),
            "Light error vs white" to (0xFFB00020L to white),
            "Dark primary vs dark bg" to (0xFF8CD3FFL to 0xFF121519L),
            "Dark secondary vs dark bg" to (0xFF9CE3A0L to 0xFF121519L),
            "HC light primary vs white" to (0xFF003355L to white),
            "HC dark primary vs black" to (0xFFB3E5FFL to black)
        )
        for ((label, pair) in pairs) {
            val ratio = BoardPalette.wcagContrastRatio(pair.first, pair.second)
            assertTrue("$label contrast ratio $ratio must meet WCAG AAA (>= 7.0)", ratio >= 7.0)
        }
    }

    @Test
    fun allTileThemesMeetWcagAaaContrast() {
        for (theme in com.competitivewords.app.ui.theme.TileTheme.entries) {
            val ratio = BoardPalette.wcagContrastRatio(
                BoardPalette.tileFaceHex(theme),
                BoardPalette.tileTextHex(theme)
            )
            assertTrue("TileTheme.$theme contrast ratio $ratio must meet WCAG AAA (>= 7.0)", ratio >= 7.0)
        }
    }

    @Test
    fun allColorVisionPalettesMeetWcagAaaContrastAcrossEveryBonusSquare() {
        val bonusTypes = listOf(
            com.competitivewords.core.model.BonusSquareType.TRIPLE_WORD,
            com.competitivewords.core.model.BonusSquareType.DOUBLE_WORD,
            com.competitivewords.core.model.BonusSquareType.QUADRUPLE_LETTER,
            com.competitivewords.core.model.BonusSquareType.TRIPLE_LETTER,
            com.competitivewords.core.model.BonusSquareType.DOUBLE_LETTER,
            com.competitivewords.core.model.BonusSquareType.BLOCKED
        )
        for (palette in com.competitivewords.app.ui.theme.ColorVisionPalette.entries) {
            for (hc in listOf(false, true)) {
                for (bonus in bonusTypes) {
                    val hex = BoardPalette.bonusHex(bonus, highContrast = hc, palette = palette)
                    val ratio = BoardPalette.wcagContrastRatio(hex, white)
                    assertTrue(
                        "$palette hc=$hc $bonus contrast ratio $ratio must meet WCAG AAA (>= 7.0)",
                        ratio >= 7.0
                    )
                }
            }
        }
    }

    @Test
    fun readingFontsAndBoardColumnLabelsProduceExpectedAccessibleOutputs() {
        val defaultTypo = com.competitivewords.app.ui.theme.typographyForReadingFont(
            com.competitivewords.app.ui.theme.ReadingFont.DEFAULT
        )
        val hyperTypo = com.competitivewords.app.ui.theme.typographyForReadingFont(
            com.competitivewords.app.ui.theme.ReadingFont.HYPERLEGIBLE
        )
        val dyslexiaTypo = com.competitivewords.app.ui.theme.typographyForReadingFont(
            com.competitivewords.app.ui.theme.ReadingFont.DYSLEXIA_FRIENDLY
        )
        org.junit.Assert.assertNotEquals(defaultTypo.bodyLarge.fontFamily, hyperTypo.bodyLarge.fontFamily)
        org.junit.Assert.assertNotEquals(hyperTypo.bodyLarge.fontFamily, dyslexiaTypo.bodyLarge.fontFamily)
        assertTrue(dyslexiaTypo.bodyLarge.letterSpacing.value > hyperTypo.bodyLarge.letterSpacing.value)

        org.junit.Assert.assertEquals("", com.competitivewords.app.ui.boardColumnLabel(-1))
        org.junit.Assert.assertEquals("A", com.competitivewords.app.ui.boardColumnLabel(0))
        org.junit.Assert.assertEquals("H", com.competitivewords.app.ui.boardColumnLabel(7))
        org.junit.Assert.assertEquals("Z", com.competitivewords.app.ui.boardColumnLabel(25))
        org.junit.Assert.assertEquals("AA", com.competitivewords.app.ui.boardColumnLabel(26))
        org.junit.Assert.assertEquals("AZ", com.competitivewords.app.ui.boardColumnLabel(51))
        org.junit.Assert.assertEquals("CV", com.competitivewords.app.ui.boardColumnLabel(99))
    }
}
