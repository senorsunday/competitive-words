package com.competitivewords.app

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.ui.DraftPlacement
import com.competitivewords.app.ui.describeBoardSquare
import com.competitivewords.app.ui.describeBoardSummary
import com.competitivewords.app.ui.describeBonusType
import com.competitivewords.app.ui.describeRack
import com.competitivewords.app.ui.ttsLocaleForAppLanguage
import com.competitivewords.app.ui.theme.AccessibilityPreset
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.ReadingFont
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.Tile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccessibilityWave3Test {

    @Test
    fun accessibilityPresetsConfigureExpectedFlagsAndPreserveCosmeticSettings() {
        val base = AccessibilitySettings(
            themePreference = ThemePreference.DARK,
            boardTheme = BoardTheme.MIDNIGHT_OBSIDIAN,
            tileTheme = TileTheme.OCEAN_PORCELAIN,
            appLanguageCode = "es"
        )

        val lowVision = base.applyPreset(AccessibilityPreset.LOW_VISION)
        assertTrue(lowVision.highContrast)
        assertTrue(lowVision.fontScaleMultiplier >= 1.5f)
        assertEquals(ReadingFont.HYPERLEGIBLE, lowVision.readingFont)
        assertTrue(lowVision.simplifiedTileFaces)
        assertTrue(lowVision.thickBoardGridlines)
        assertTrue(lowVision.autoZoomToCursor)
        assertTrue(lowVision.largeTouchTargets)
        assertTrue(lowVision.showBonusPatterns)
        assertTrue(lowVision.showBoardCoordinates)
        assertEquals(base.boardTheme, lowVision.boardTheme)
        assertEquals(base.tileTheme, lowVision.tileTheme)
        assertEquals(base.appLanguageCode, lowVision.appLanguageCode)
        assertEquals(base.themePreference, lowVision.themePreference)

        val screenReader = base.applyPreset(AccessibilityPreset.SCREEN_READER)
        assertTrue(screenReader.announceTurnsAloud)
        assertTrue(screenReader.showAccessibleNavigator)
        assertTrue(screenReader.showBoardCoordinates)
        assertTrue(screenReader.tapTileFirstMode)
        assertTrue(screenReader.confirmBeforePlay)
        assertTrue(screenReader.confirmPassAndSwap)
        assertTrue(screenReader.reduceMotion)
        assertEquals(base.appLanguageCode, screenReader.appLanguageCode)

        val motor = base.applyPreset(AccessibilityPreset.MOTOR_ONE_HANDED)
        assertTrue(motor.largeTouchTargets)
        assertTrue(motor.tapTileFirstMode)
        assertFalse(motor.enableDragAndDrop)
        assertTrue(motor.confirmBeforePlay)
        assertTrue(motor.confirmPassAndSwap)
        assertTrue(motor.autoZoomToCursor)
        assertEquals(1.5f, motor.soloTimerMultiplier, 0.001f)

        val deafHoh = base.applyPreset(AccessibilityPreset.DEAF_HOH)
        assertTrue(deafHoh.visualAudioCues)
        assertFalse(deafHoh.enableSoundEffects)
        assertTrue(deafHoh.enableHaptics)

        val focusCalm = base.applyPreset(AccessibilityPreset.FOCUS_CALM)
        assertTrue(focusCalm.distractionFreeHud)
        assertTrue(focusCalm.reduceMotion)
        assertFalse(focusCalm.enableAiMessages)
        assertEquals(ReadingFont.DYSLEXIA_FRIENDLY, focusCalm.readingFont)
        assertEquals(0f, focusCalm.soloTimerMultiplier, 0.001f)
    }

    @Test
    fun localStorageRoundTripAndBackupPreserveAllWave3AccessibilitySettings() {
        val src = AppTestFixtures.tempStorageRepo()
        val configured = AccessibilitySettings(
            simplifiedTileFaces = true,
            autoZoomToCursor = true,
            thickBoardGridlines = true,
            confirmPassAndSwap = true
        )
        src.saveAccessibilitySettings(configured)
        assertEquals(configured, src.loadAccessibilitySettings())

        val backupJson = src.exportBackupJson()
        val dst = AppTestFixtures.tempStorageRepo()
        val importRes = dst.importBackupJson(backupJson)
        assertTrue(importRes.isSuccess)
        assertEquals(configured, dst.loadAccessibilitySettings())

        val easy = AccessibilitySettings().withEasyReadEnabled(true)
        assertTrue(easy.simplifiedTileFaces)
        assertTrue(easy.thickBoardGridlines)

        val reset = configured.withAccessibilityDefaultsReset()
        assertFalse(reset.simplifiedTileFaces)
        assertFalse(reset.autoZoomToCursor)
        assertFalse(reset.thickBoardGridlines)
        assertFalse(reset.confirmPassAndSwap)
    }

    @Test
    fun ttsLocaleForAppLanguageMapsAllSupportedCodes() {
        val fallback = Locale.US
        assertEquals(fallback, ttsLocaleForAppLanguage("", fallback))
        assertEquals(Locale.SIMPLIFIED_CHINESE, ttsLocaleForAppLanguage("zh", fallback))
        assertEquals("yue", ttsLocaleForAppLanguage("yue", fallback).language)
        assertEquals("es", ttsLocaleForAppLanguage("es", fallback).language)
        assertEquals("fr", ttsLocaleForAppLanguage("fr", fallback).language)
        assertEquals("uk", ttsLocaleForAppLanguage("uk", fallback).language)
        assertEquals("el", ttsLocaleForAppLanguage("el", fallback).language)
    }

    @Test
    fun localizedSpokenReadoutsRespectTargetLocaleResources() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val esConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("es"))
        }
        val esRes = baseContext.createConfigurationContext(esConfig).resources

        assertEquals("Triple palabra", describeBonusType(esRes, BonusSquareType.TRIPLE_WORD))
        assertEquals("Casilla misteriosa", describeBonusType(esRes, BonusSquareType.TRIPLE_WORD, mystery = true))

        val board = AppTestFixtures.sampleMatchState().board
        val center = Coord(7, 7)
        val emptyDesc = describeBoardSquare(esRes, board, emptyMap(), center)
        assertTrue(emptyDesc.contains("H8"))
        assertTrue(emptyDesc.contains("Doble palabra"))
        assertTrue(emptyDesc.contains("Casilla de inicio"))
        assertTrue(emptyDesc.contains("vacía"))

        val draftBlank = DraftPlacement(center, Tile(1, "?", 0, isBlank = true), assignedBlankSymbol = "A")
        val draftDesc = describeBoardSquare(esRes, board, mapOf(center to draftBlank), center)
        assertTrue(draftDesc.contains("Comodín"))
        assertTrue(draftDesc.contains("A"))

        val withTile = board.withPlacements(listOf(PlacedTile(center, Tile(2, "Z", 10, false), placedOnTurn = 1)))
        val placedDesc = describeBoardSquare(esRes, withTile, emptyMap(), center, isLastMove = true)
        assertTrue(placedDesc.contains("Ficha Z"))
        assertTrue(placedDesc.contains("última jugada"))

        val rackDesc = describeRack(
            esRes,
            listOf(
                Tile(1, "E", 1, false),
                Tile(2, "?", 0, true)
            )
        )
        assertTrue(rackDesc.contains("Tu atril tiene 2 fichas"))
        assertTrue(rackDesc.contains("Comodín"))

        val summary = describeBoardSummary(esRes, AppTestFixtures.sampleMatchState("m-es"), seatIndex = 0)
        assertTrue(summary.contains("Turno"))
        assertTrue(summary.contains("Tú 0"))
    }

    @Test
    fun webClientIncludesWave3InteractiveAccessibilityParity() {
        val content = String(AppTestFixtures.webClientHtmlBytes, StandardCharsets.UTF_8)
        val expectedTokens = listOf(
            "large-targets",
            "simplified-tiles",
            "thick-grid",
            "blank-tile",
            "tapTileFirst",
            "confirmPassSwap",
            "visualCues",
            "showNavigator",
            "speechSynthesis",
            "applyWebPreset",
            "openKeyboardShortcutsModal",
            "undoLastDraft",
            "webJumpNextAnchor",
            "webJumpLastPlay",
            "webReadRack",
            "webReadBoardSummary"
        )
        for (token in expectedTokens) {
            assertTrue("Expected web client index.html to contain '$token'", content.contains(token))
        }
    }
}
