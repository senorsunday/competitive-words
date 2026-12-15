package com.competitivewords.app

import androidx.compose.ui.text.font.FontWeight
import com.competitivewords.app.ui.DraftPlacement
import com.competitivewords.app.ui.applySoloDecaySeconds
import com.competitivewords.app.ui.applySoloTimerMultiplier
import com.competitivewords.app.ui.describeBoardSquare
import com.competitivewords.app.ui.describeBoardSummary
import com.competitivewords.app.ui.describeBonusType
import com.competitivewords.app.ui.describeRack
import com.competitivewords.app.ui.findNextAnchorSquare
import com.competitivewords.app.ui.squareCoordinateLabel
import com.competitivewords.app.ui.stepBoardCursor
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.ReadingFont
import com.competitivewords.app.ui.theme.resolveEffectiveAccessibility
import com.competitivewords.app.ui.theme.typographyForReadingFont
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchClockConfig
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.Tile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class AccessibilityWave2Test {

    @Test
    fun resolveEffectiveAccessibilityRespectsSystemRemoveAnimationsAndBoldText() {
        val base = AccessibilitySettings(reduceMotion = false, respectSystemAccessibility = true)
        val (synced, boldOn) = resolveEffectiveAccessibility(
            settings = base,
            systemReduceMotion = true,
            systemBoldText = true
        )
        assertTrue(synced.reduceMotion)
        assertTrue(boldOn)

        val (ignored, boldOff) = resolveEffectiveAccessibility(
            settings = base.copy(respectSystemAccessibility = false),
            systemReduceMotion = true,
            systemBoldText = true
        )
        assertFalse(ignored.reduceMotion)
        assertFalse(boldOff)

        val (explicitOnly, explicitBold) = resolveEffectiveAccessibility(
            settings = base.copy(reduceMotion = true, respectSystemAccessibility = false),
            systemReduceMotion = false,
            systemBoldText = false
        )
        assertTrue(explicitOnly.reduceMotion)
        assertFalse(explicitBold)
    }

    @Test
    fun typographyForReadingFontBumpsFontWeightsWhenSystemBoldTextEnabled() {
        for (font in ReadingFont.entries) {
            val normal = typographyForReadingFont(font, forceBoldText = false)
            val bold = typographyForReadingFont(font, forceBoldText = true)
            val normalWeight = normal.bodyLarge.fontWeight ?: FontWeight.Normal
            val boldWeight = bold.bodyLarge.fontWeight ?: FontWeight.Normal
            assertTrue(
                "Expected forceBoldText to raise bodyLarge weight for $font ($normalWeight -> $boldWeight)",
                boldWeight.weight > normalWeight.weight
            )
            val normalLabelWeight = normal.labelLarge.fontWeight ?: FontWeight.Medium
            val boldLabelWeight = bold.labelLarge.fontWeight ?: FontWeight.Medium
            assertTrue(
                "Expected forceBoldText to raise labelLarge weight for $font",
                boldLabelWeight.weight >= boldWeight.weight && boldLabelWeight.weight > normalLabelWeight.weight
            )
        }
    }

    @Test
    fun squareCoordinateLabelAndDescribeBonusTypeFormatAccurately() {
        assertEquals("A1", squareCoordinateLabel(Coord(0, 0)))
        assertEquals("H8", squareCoordinateLabel(Coord(7, 7)))
        assertEquals("O15", squareCoordinateLabel(Coord(14, 14)))
        assertEquals("AA1", squareCoordinateLabel(Coord(26, 0)))

        assertEquals("Triple Word", describeBonusType(BonusSquareType.TRIPLE_WORD))
        assertEquals("Double Word", describeBonusType(BonusSquareType.DOUBLE_WORD))
        assertEquals("Quadruple Letter", describeBonusType(BonusSquareType.QUADRUPLE_LETTER))
        assertEquals("Triple Letter", describeBonusType(BonusSquareType.TRIPLE_LETTER))
        assertEquals("Double Letter", describeBonusType(BonusSquareType.DOUBLE_LETTER))
        assertEquals("Blocked square", describeBonusType(BonusSquareType.BLOCKED))
        assertEquals("", describeBonusType(BonusSquareType.NONE))
        assertEquals("Mystery Bonus", describeBonusType(BonusSquareType.TRIPLE_WORD, mystery = true))
        assertEquals("Blocked square", describeBonusType(BonusSquareType.BLOCKED, mystery = true))
        assertEquals("", describeBonusType(BonusSquareType.NONE, mystery = true))
    }

    @Test
    fun describeBoardSquareCoversEmptyStartBonusMysteryDraftPlacedLastMoveAndBlocked() {
        val baseBoard = AppTestFixtures.sampleMatchState().board
        val center = Coord(7, 7)
        val startDesc = describeBoardSquare(baseBoard, emptyMap(), center)
        assertTrue(startDesc.contains("H8"))
        assertTrue(startDesc.contains("Double Word"))
        assertTrue(startDesc.contains("Start square"))
        assertTrue(startDesc.contains("empty"))

        val mysteryCorner = describeBoardSquare(baseBoard, emptyMap(), Coord(0, 0), mysteryBonusSquares = true)
        assertTrue(mysteryCorner.contains("A1"))
        assertTrue(mysteryCorner.contains("Mystery Bonus"))

        val draftTile = Tile(id = 1, symbol = "?", points = 0, isBlank = true)
        val draftMap = mapOf(center to DraftPlacement(center, draftTile, assignedBlankSymbol = "Q"))
        val draftDesc = describeBoardSquare(baseBoard, draftMap, center)
        assertTrue(draftDesc.contains("Draft tile Q (blank)"))
        assertTrue(draftDesc.contains("0 points"))

        val lockedTile = Tile(id = 2, symbol = "Z", points = 10, isBlank = false)
        val boardWithTile = baseBoard.withPlacements(listOf(PlacedTile(center, lockedTile, placedOnTurn = 1)))
        val placedDesc = describeBoardSquare(boardWithTile, emptyMap(), center, isLastMove = true)
        assertTrue(placedDesc.contains("Tile Z"))
        assertTrue(placedDesc.contains("10 points"))
        assertTrue(placedDesc.contains("last play"))

        val blockedBoard = baseBoard.copy(bonusSquares = baseBoard.bonusSquares + (Coord(1, 1) to BonusSquareType.BLOCKED))
        assertEquals("B2, Blocked square", describeBoardSquare(blockedBoard, emptyMap(), Coord(1, 1)))
    }

    @Test
    fun describeRackAndDescribeBoardSummaryProduceReadableSpokenSummaries() {
        assertEquals("Your rack is empty.", describeRack(emptyList()))
        val rackText = describeRack(
            listOf(
                Tile(id = 1, symbol = "A", points = 1, isBlank = false),
                Tile(id = 2, symbol = "?", points = 0, isBlank = true)
            )
        )
        assertTrue(rackText.contains("2 tiles"))
        assertTrue(rackText.contains("A, 1"))
        assertTrue(rackText.contains("Blank, 0 points"))

        val match = AppTestFixtures.sampleMatchState("m-a11y")
        val summary = describeBoardSummary(match, seatIndex = 0)
        assertTrue(summary.contains("Turn ${match.turnNumber}"))
        assertTrue(summary.contains("Alice to play"))
        assertTrue(summary.contains("You 0"))
        assertTrue(summary.contains("Bob 0"))
        assertTrue(summary.contains("in bag"))
    }

    @Test
    fun stepBoardCursorClampsOnFlatBoardAndWrapsOnTorusBoard() {
        val flat = AppTestFixtures.sampleMatchState().board
        assertEquals(Coord(0, 0), stepBoardCursor(flat, Coord(0, 0), -1, -1))
        assertEquals(Coord(14, 14), stepBoardCursor(flat, Coord(14, 14), 1, 1))
        assertEquals(Coord(8, 7), stepBoardCursor(flat, null, 1, 0))

        val torus = flat.copy(topology = BoardTopology(wrapHorizontal = true, wrapVertical = true))
        assertEquals(Coord(14, 14), stepBoardCursor(torus, Coord(0, 0), -1, -1))
        assertEquals(Coord(0, 0), stepBoardCursor(torus, Coord(14, 14), 1, 1))
    }

    @Test
    fun findNextAnchorSquareFindsStartOnEmptyBoardAndCyclesAdjacentAnchorsOnPopulatedBoard() {
        val emptyBoard = AppTestFixtures.sampleMatchState().board
        assertEquals(Coord(7, 7), findNextAnchorSquare(emptyBoard, null))

        val populated = emptyBoard.withPlacements(
            listOf(
                PlacedTile(Coord(7, 7), Tile(1, "A", 1, false), placedOnTurn = 1)
            )
        )
        // Row-major orthogonal neighbors around (7,7): (7,6), (6,7), (8,7), (7,8)
        val first = findNextAnchorSquare(populated, null)
        assertEquals(Coord(7, 6), first)
        val second = findNextAnchorSquare(populated, first)
        assertEquals(Coord(6, 7), second)
        val third = findNextAnchorSquare(populated, second)
        assertEquals(Coord(8, 7), third)
        val fourth = findNextAnchorSquare(populated, third)
        assertEquals(Coord(7, 8), fourth)
        // Wraps back around to first anchor
        assertEquals(Coord(7, 6), findNextAnchorSquare(populated, fourth))
    }

    @Test
    fun soloTimerMultiplierAndDecaySecondsScaleCorrectlyAndSupportUntimed() {
        val perTurn = MatchClockConfig(mode = MatchClockMode.PER_TURN, perTurnSeconds = 60, chessTotalSeconds = 600)
        assertEquals(perTurn, applySoloTimerMultiplier(perTurn, 1.0f))

        val relaxed = applySoloTimerMultiplier(perTurn, 1.5f)
        assertEquals(MatchClockMode.PER_TURN, relaxed.mode)
        assertEquals(90, relaxed.perTurnSeconds)
        assertEquals(900, relaxed.chessTotalSeconds)

        val extended = applySoloTimerMultiplier(perTurn, 2.0f)
        assertEquals(120, extended.perTurnSeconds)
        assertEquals(1200, extended.chessTotalSeconds)

        val untimed = applySoloTimerMultiplier(perTurn, 0f)
        assertEquals(MatchClockMode.NONE, untimed.mode)

        val alreadyNone = MatchClockConfig(mode = MatchClockMode.NONE, perTurnSeconds = 60, chessTotalSeconds = 600)
        assertEquals(alreadyNone, applySoloTimerMultiplier(alreadyNone, 2.0f))

        assertEquals(0, applySoloDecaySeconds(0, 1.5f))
        assertEquals(0, applySoloDecaySeconds(30, 0f))
        assertEquals(30, applySoloDecaySeconds(30, 1.0f))
        assertEquals(45, applySoloDecaySeconds(30, 1.5f))
        assertEquals(60, applySoloDecaySeconds(30, 2.0f))
    }

    @Test
    fun localStorageRoundTripAndBackupPreserveAllWave2AccessibilitySettings() {
        val src = AppTestFixtures.tempStorageRepo()
        val configured = AccessibilitySettings(
            showAccessibleNavigator = true,
            largeTouchTargets = true,
            tapTileFirstMode = true,
            distractionFreeHud = true,
            visualAudioCues = true,
            soloTimerMultiplier = 1.5f,
            respectSystemAccessibility = false
        )
        src.saveAccessibilitySettings(configured)
        val reloaded = src.loadAccessibilitySettings()
        assertEquals(configured, reloaded)

        // Verify backup export/import also preserves all 7 new fields
        val backupJson = src.exportBackupJson()
        val dst = AppTestFixtures.tempStorageRepo()
        val importResult = dst.importBackupJson(backupJson)
        assertTrue(importResult.isSuccess)
        assertEquals(configured, dst.loadAccessibilitySettings())

        // Verify Easy-Read preset enables largeTouchTargets and reset restores defaults
        val easy = AccessibilitySettings().withEasyReadEnabled(true)
        assertTrue(easy.largeTouchTargets)
        val reset = configured.withAccessibilityDefaultsReset()
        assertFalse(reset.showAccessibleNavigator)
        assertFalse(reset.largeTouchTargets)
        assertFalse(reset.tapTileFirstMode)
        assertFalse(reset.distractionFreeHud)
        assertFalse(reset.visualAudioCues)
        assertEquals(1.0f, reset.soloTimerMultiplier, 0.001f)
        assertTrue(reset.respectSystemAccessibility)
    }

    @Test
    fun webClientIncludesAccessibilityParityStylesSettingsAndControls() {
        val content = String(AppTestFixtures.webClientHtmlBytes, StandardCharsets.UTF_8)
        val expectedTokens = listOf(
            "font-hyperlegible",
            "font-dyslexia",
            "palette-rg",
            "palette-by",
            "palette-mono",
            "bonus-patterns",
            "show-coords",
            "reduce-motion",
            "left-handed",
            "confirmPlay",
            "webBoardColLabel",
            "aria-label"
        )
        for (token in expectedTokens) {
            assertTrue("Expected web client index.html to contain '$token'", content.contains(token))
        }
    }
}
