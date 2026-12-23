package com.competitivewords.core

import com.competitivewords.core.engine.GameCatalog
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.ui.BoardPaletteTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameCatalogTest {

    @Test
    fun `canonical mode normalization trims, uppercases, and defaults blank to STANDARD without CLASSIC alias`() {
        assertEquals(GameCatalog.MODE_ID_STANDARD, GameCatalog.normalizeModeId("STANDARD"))
        assertEquals(GameCatalog.MODE_ID_STANDARD, GameCatalog.normalizeModeId(" standard "))
        assertEquals(GameCatalog.MODE_ID_STANDARD, GameCatalog.normalizeModeId(null))
        assertEquals(GameCatalog.MODE_ID_STANDARD, GameCatalog.normalizeModeId(""))
        assertEquals("ITEM_MODE", GameCatalog.normalizeModeId("item_mode"))
        assertEquals(null, GameCatalog.modeById("CLASSIC"))
        assertNotNull(GameCatalog.modeById("STANDARD"))
    }

    @Test
    fun `no user-facing Classic wording appears in unified GameCatalog`() {
        val allVisibleCopy = buildList {
            GameCatalog.modeCategories.forEach { add(it.title) }
            GameCatalog.modes.forEach {
                add(it.title)
                add(it.shortTitle)
                add(it.description)
                add(it.welcomeMessage)
            }
            RulesetPresets.PresetId.entries.forEach { add(GameCatalog.presetTitle(it)) }
            GameCatalog.gridlockSizes.forEach { add(it.label); add(it.summary) }
            GameCatalog.boardSizeOptions.forEach { add(it.label) }
            GameCatalog.aiStyles.forEach { add(it.label); add(it.summary) }
            GameCatalog.rackSortModes.forEach { add(it.label) }
            GameCatalog.allItemsMetadata.forEach { add(it.name); add(it.description) }
        }
        val offending = allVisibleCopy.filter { it.contains("classic", ignoreCase = true) }
        assertTrue("Unexpected 'Classic' copy in GameCatalog: $offending", offending.isEmpty())
    }

    @Test
    fun `GameCatalog exhaustively covers every ItemType, PresetId, AiStyle, SortMode, Theme, Practice and Deck`() {
        assertEquals(ItemType.entries.size, GameCatalog.allItemsMetadata.size)
        for (item in ItemType.entries) {
            val meta = GameCatalog.itemMetadata(item)
            assertTrue(meta.name.isNotBlank())
            assertTrue(meta.description.isNotBlank())
        }
        assertEquals(AiStyle.entries.size, GameCatalog.aiStyles.size)
        assertEquals(RackSortMode.entries.size, GameCatalog.rackSortModes.size)
        for (preset in RulesetPresets.PresetId.entries) {
            assertTrue(GameCatalog.presetTitle(preset).isNotBlank())
        }
        for (theme in ThemeModeEngine.ThemeCategory.entries) {
            assertTrue(GameCatalog.themeCategoryLabel(theme).isNotBlank())
        }
        for (pm in RackPracticeEngine.PracticeMode.entries) {
            assertTrue(GameCatalog.practiceModeLabel(pm).isNotBlank())
        }
        for (dk in RackPracticeEngine.CuratedDeckKind.entries) {
            assertTrue(GameCatalog.curatedDeckLabel(dk).isNotBlank())
        }
        assertEquals(16, GameCatalog.bundledLexiconFiles.size)
        assertTrue(GameCatalog.multiplayerModes.any { it.id == GameCatalog.MODE_ID_STANDARD })
        assertTrue(
            "Shifty Mode must be available in multiplayerModes",
            GameCatalog.multiplayerModes.any { it.id == GameCatalog.MODE_ID_SHIFTY && !it.isInDevelopment }
        )
        assertFalse(
            "FFA_GROWING must not mix Free-for-All and Growing Board in multiplayerModes",
            GameCatalog.multiplayerModes.any { it.id == "FFA_GROWING" }
        )
        assertFalse(GameCatalog.multiplayerModes.any { it.isSoloOnly })
    }

    @Test
    fun `BoardPaletteTokens satisfy WCAG AAA contrast thresholds and CSS formatting`() {
        val white = 0xFFFFFFFFL
        for (bonus in listOf(
            BonusSquareType.TRIPLE_WORD,
            BonusSquareType.DOUBLE_WORD,
            BonusSquareType.TRIPLE_LETTER,
            BonusSquareType.QUADRUPLE_LETTER,
            BonusSquareType.DOUBLE_LETTER,
            BonusSquareType.BLOCKED
        )) {
            val ratio = BoardPaletteTokens.wcagContrastRatio(BoardPaletteTokens.standardBonusHex(bonus), white)
            assertTrue("$bonus contrast $ratio should be >= 7.0 (WCAG AAA)", ratio >= 7.0)
        }
        val tileRatio = BoardPaletteTokens.wcagContrastRatio(
            BoardPaletteTokens.TILE_FACE_LIGHT_HEX,
            BoardPaletteTokens.TILE_TEXT_HEX
        )
        assertTrue("Tile contrast $tileRatio should be >= 7.0", tileRatio >= 7.0)
        assertEquals("#9a2b00", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TRIPLE_WORD_HEX))
        assertEquals("#fff8e7", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TILE_FACE_LIGHT_HEX))

        // Verify all 4 color-vision palettes x standard & high-contrast meet WCAG AAA (>= 7.0) vs white
        assertEquals(4, BoardPaletteTokens.COLOR_VISION_PALETTES.size)
        for (palette in BoardPaletteTokens.COLOR_VISION_PALETTES) {
            for (hc in listOf(false, true)) {
                for (bonus in listOf(
                    BonusSquareType.TRIPLE_WORD,
                    BonusSquareType.DOUBLE_WORD,
                    BonusSquareType.TRIPLE_LETTER,
                    BonusSquareType.QUADRUPLE_LETTER,
                    BonusSquareType.DOUBLE_LETTER,
                    BonusSquareType.BLOCKED
                )) {
                    val ratio = BoardPaletteTokens.wcagContrastRatio(
                        BoardPaletteTokens.bonusHex(bonus, hc, palette.id),
                        white
                    )
                    assertTrue(
                        "${palette.id} hc=$hc $bonus contrast $ratio should be >= 7.0 (WCAG AAA)",
                        ratio >= 7.0
                    )
                }
            }
        }

        // Verify all 5 tile themes meet WCAG AAA (>= 7.0) and have no user-facing "Classic" label
        assertEquals(5, BoardPaletteTokens.TILE_THEMES.size)
        for (tt in BoardPaletteTokens.TILE_THEMES) {
            val ratio = BoardPaletteTokens.wcagContrastRatio(tt.faceHex, tt.textHex)
            assertTrue("Tile theme ${tt.id} contrast $ratio should be >= 7.0", ratio >= 7.0)
            assertFalse("Tile theme label must not say Classic: ${tt.label}", tt.label.contains("classic", ignoreCase = true))
        }

        // Verify all 6 board themes, 4 M3 schemes, and 3 reading fonts exist with clean labels and WCAG 1.4.11 grid-line contrast
        assertEquals(6, BoardPaletteTokens.BOARD_THEMES.size)
        for (bt in BoardPaletteTokens.BOARD_THEMES) {
            assertFalse("Board theme label must not say Classic: ${bt.label}", bt.label.contains("classic", ignoreCase = true))
            val lightGridRatio = BoardPaletteTokens.wcagContrastRatio(bt.gridLineLight, bt.emptyCellLight)
            val darkGridRatio = BoardPaletteTokens.wcagContrastRatio(bt.gridLineDark, bt.emptyCellDark)
            assertTrue(
                "Board theme ${bt.id} light grid-line contrast $lightGridRatio should be >= 3.0 (WCAG 1.4.11)",
                lightGridRatio >= 3.0
            )
            assertTrue(
                "Board theme ${bt.id} dark grid-line contrast $darkGridRatio should be >= 3.0 (WCAG 1.4.11)",
                darkGridRatio >= 3.0
            )
        }
        val qlLightGridRatio = BoardPaletteTokens.wcagContrastRatio(
            BoardPaletteTokens.LIGHT_GRID_LINE_HEX,
            BoardPaletteTokens.QUADRUPLE_LETTER_HEX
        )
        assertTrue(
            "Default light grid line contrast $qlLightGridRatio against 4L bonus should be >= 3.0 (WCAG 1.4.11)",
            qlLightGridRatio >= 3.0
        )
        assertEquals(4, BoardPaletteTokens.ALL_SCHEMES.size)
        assertEquals(3, BoardPaletteTokens.READING_FONTS.size)
    }
}
