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
    }
}
