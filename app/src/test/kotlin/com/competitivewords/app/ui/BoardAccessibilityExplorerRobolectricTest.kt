package com.competitivewords.app.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.AppTestFixtures
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BoardAccessibilityExplorerRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun makeBoard(
        width: Int = 9,
        height: Int = 9,
        topology: BoardTopology = BoardTopology(),
        bonuses: Map<Coord, BonusSquareType> = emptyMap()
    ): Board = Board(
        width = width,
        height = height,
        topology = topology,
        startZone = StartZone.forDimensions(width, height),
        bonusSquares = bonuses
    )

    // -------------------------------------------------------------------------
    // 1. Coordinate, Bonus, Square, Rack, and Board Summary Descriptions
    // -------------------------------------------------------------------------

    @Test
    fun describeBonusAndBoardSquare_coversBlockedDraftPlacedMysteryAndLocalizedOverloads() {
        assertEquals("A1", squareCoordinateLabel(Coord(0, 0)))
        assertEquals("H8", squareCoordinateLabel(Coord(7, 7)))

        // Raw English bonus descriptions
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

        // Localized Resources overload
        val res = context.resources
        assertTrue(describeBonusType(res, BonusSquareType.DOUBLE_WORD).isNotBlank())
        assertTrue(describeBonusType(res, BonusSquareType.TRIPLE_LETTER, mystery = true).isNotBlank())
        assertEquals("", describeBonusType(res, BonusSquareType.NONE))

        // Build board with blocked, empty start square, placed tile, and draft blank tile
        val emptyBoard = makeBoard(
            bonuses = mapOf(
                Coord(0, 0) to BonusSquareType.BLOCKED,
                Coord(4, 4) to BonusSquareType.DOUBLE_WORD,
                Coord(2, 2) to BonusSquareType.TRIPLE_WORD
            )
        )
        val blockedDesc = describeBoardSquare(emptyBoard, emptyMap(), Coord(0, 0))
        assertTrue(blockedDesc.contains("A1"))
        assertTrue(blockedDesc.contains("Blocked square"))
        assertTrue(describeBoardSquare(res, emptyBoard, emptyMap(), Coord(0, 0)).contains("A1"))

        val startDesc = describeBoardSquare(emptyBoard, emptyMap(), Coord(4, 4))
        assertTrue(startDesc.contains("E5"))
        assertTrue(startDesc.contains("Double Word"))
        assertTrue(startDesc.contains("Start square"))
        assertTrue(startDesc.contains("empty"))

        val mysteryDesc = describeBoardSquare(emptyBoard, emptyMap(), Coord(2, 2), mysteryBonusSquares = true)
        assertTrue(mysteryDesc.contains("Mystery Bonus"))

        val draftBlank = DraftPlacement(
            coord = Coord(4, 4),
            tile = Tile(id = 1, symbol = "", points = 0, isBlank = true),
            assignedBlankSymbol = "Q"
        )
        val draftDesc = describeBoardSquare(emptyBoard, mapOf(Coord(4, 4) to draftBlank), Coord(4, 4))
        assertTrue(draftDesc.contains("Draft tile Q (blank)"))
        assertTrue(describeBoardSquare(res, emptyBoard, mapOf(Coord(4, 4) to draftBlank), Coord(4, 4)).contains("Q"))

        val placedBoard = emptyBoard.withPlacements(
            listOf(PlacedTile(Coord(4, 4), Tile(id = 2, symbol = "A", points = 1), placedOnTurn = 1))
        )
        val placedDesc = describeBoardSquare(placedBoard, emptyMap(), Coord(4, 4), isLastMove = true)
        assertTrue(placedDesc.contains("Tile A, 1 point"))
        assertTrue(placedDesc.contains("last play"))
        assertTrue(describeBoardSquare(res, placedBoard, emptyMap(), Coord(4, 4), isLastMove = true).contains("A"))
    }

    @Test
    fun describeRackAndBoardSummary_coverEmptySingularPluralAndAllLastTurnActions() {
        val res = context.resources
        assertEquals("Your rack is empty.", describeRack(emptyList()))
        assertTrue(describeRack(res, emptyList()).isNotBlank())

        val single = listOf(Tile(id = 1, symbol = "Z", points = 10))
        assertTrue(describeRack(single).contains("1 tile: Z, 10"))

        val mixed = listOf(
            Tile(id = 1, symbol = "A", points = 1),
            Tile(id = 2, symbol = "", points = 0, isBlank = true)
        )
        val rackText = describeRack(mixed)
        assertTrue(rackText.contains("2 tiles"))
        assertTrue(rackText.contains("Blank, 0 points"))
        assertTrue(describeRack(res, mixed).contains("A"))

        val ruleset = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9)
        val seats = AppTestFixtures.twoHumanSeats("Alice", "Bob")
        val baseState = MatchState(
            matchId = "sum-1",
            ruleset = ruleset,
            board = makeBoard(),
            seats = seats,
            activeSeatIndex = 1,
            turnNumber = 3,
            racks = emptyMap(),
            rackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = 44,
            scores = mapOf(0 to 25, 1 to 18),
            consecutiveScorelessTurns = 0
        )

        val playTurn = TurnRecord(
            turnNumber = 2,
            seatIndex = 0,
            playerId = seats[0].playerId,
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(4, 4), 1))),
            formedWords = listOf(FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(4, 4)), 14)),
            scoreDelta = 14,
            timestampEpochMs = 1_000L
        )
        val withPlay = baseState.copy(turnHistory = listOf(playTurn))
        val playSummary = describeBoardSummary(withPlay, seatIndex = 0)
        assertTrue(playSummary.contains("Turn 3"))
        assertTrue(playSummary.contains("You 25"))
        assertTrue(playSummary.contains("Alice played CAT at E5 for 14 points"))
        assertTrue(describeBoardSummary(res, withPlay, seatIndex = 0).contains("CAT"))

        val withPass = baseState.copy(
            turnHistory = listOf(TurnRecord(2, 0, seats[0].playerId, TurnAction.Pass, emptyList(), 0, 1_000L))
        )
        assertTrue(describeBoardSummary(withPass, 0).contains("Last turn was a pass"))
        assertTrue(describeBoardSummary(res, withPass, 0).isNotBlank())

        val withSwap = baseState.copy(
            turnHistory = listOf(TurnRecord(2, 0, seats[0].playerId, TurnAction.TileSwap(listOf(1, 2, 3)), emptyList(), 0, 1_000L))
        )
        assertTrue(describeBoardSummary(withSwap, 0).contains("swapped 3 tiles"))
        assertTrue(describeBoardSummary(res, withSwap, 0).isNotBlank())
    }

    // -------------------------------------------------------------------------
    // 2. Cursor Stepping, Anchor Finding, Solo Timer Multipliers & TTS Locale
    // -------------------------------------------------------------------------

    @Test
    fun stepBoardCursorAndFindNextAnchorSquare_respectTopologyBlockedAndRowMajorOrder() {
        val flatBoard = makeBoard(width = 5, height = 5, topology = BoardTopology(false, false))
        // Null current starts at center (2,2)
        assertEquals(Coord(3, 2), stepBoardCursor(flatBoard, null, 1, 0))
        // Clamps on flat board
        assertEquals(Coord(0, 0), stepBoardCursor(flatBoard, Coord(0, 0), -1, -1))
        assertEquals(Coord(4, 4), stepBoardCursor(flatBoard, Coord(4, 4), 1, 1))

        // Torus board wraps horizontally and vertically
        val torusBoard = makeBoard(width = 5, height = 5, topology = BoardTopology(wrapHorizontal = true, wrapVertical = true))
        assertEquals(Coord(4, 4), stepBoardCursor(torusBoard, Coord(0, 0), -1, -1))
        assertEquals(Coord(0, 0), stepBoardCursor(torusBoard, Coord(4, 4), 1, 1))

        // Empty board anchor returns center start square
        assertEquals(Coord(2, 2), findNextAnchorSquare(flatBoard, null))

        // Populated board cycles row-major anchors, skipping blocked square (2,1)
        val populated = flatBoard.copy(
            bonusSquares = mapOf(Coord(2, 1) to BonusSquareType.BLOCKED)
        ).withPlacements(
            listOf(PlacedTile(Coord(2, 2), Tile(1, "A", 1), placedOnTurn = 1))
        )
        // Orthogonal neighbors of (2,2) are (2,1)[blocked], (1,2), (3,2), (2,3) -> row-major: (1,2), (3,2), (2,3)
        val first = findNextAnchorSquare(populated, null)
        assertEquals(Coord(1, 2), first)
        val second = findNextAnchorSquare(populated, first)
        assertEquals(Coord(3, 2), second)
        val third = findNextAnchorSquare(populated, second)
        assertEquals(Coord(2, 3), third)
        // Wraps around back to first anchor
        val wrapped = findNextAnchorSquare(populated, third)
        assertEquals(Coord(1, 2), wrapped)
    }

    @Test
    fun soloTimerMultipliersAndTtsLocaleResolution_handleBoundariesCorrectly() {
        val untimed = MatchClockConfig(mode = MatchClockMode.NONE, perTurnSeconds = 60, chessTotalSeconds = 600)
        assertEquals(untimed, applySoloTimerMultiplier(untimed, 2.0f))

        val perTurn = MatchClockConfig(mode = MatchClockMode.PER_TURN, perTurnSeconds = 60, chessTotalSeconds = 600)
        assertEquals(MatchClockMode.NONE, applySoloTimerMultiplier(perTurn, 0f).mode)
        assertEquals(perTurn, applySoloTimerMultiplier(perTurn, 1.0f))
        val scaled = applySoloTimerMultiplier(perTurn, 1.5f)
        assertEquals(90, scaled.perTurnSeconds)
        assertEquals(900, scaled.chessTotalSeconds)
        // Clamped at 3.0f max
        val clamped = applySoloTimerMultiplier(perTurn, 10.0f)
        assertEquals(180, clamped.perTurnSeconds)
        assertEquals(1800, clamped.chessTotalSeconds)

        assertEquals(0, applySoloDecaySeconds(0, 2.0f))
        assertEquals(0, applySoloDecaySeconds(30, 0f))
        assertEquals(45, applySoloDecaySeconds(30, 1.5f))
        assertEquals(90, applySoloDecaySeconds(30, 5.0f))

        // TTS locale resolution
        assertEquals(Locale.CANADA, ttsLocaleForAppLanguage("", fallback = Locale.CANADA))
        assertEquals(Locale.SIMPLIFIED_CHINESE, ttsLocaleForAppLanguage("zh"))
        assertEquals(Locale.forLanguageTag("yue-HK"), ttsLocaleForAppLanguage("yue"))
        assertEquals(Locale.forLanguageTag("es"), ttsLocaleForAppLanguage("ES"))
    }

    // -------------------------------------------------------------------------
    // 3. VisualAudioCueBanner, AccessibleBoardNavigatorPanel & KeyboardShortcutsDialog
    // -------------------------------------------------------------------------

    @Test
    fun visualAudioCueBanner_andKeyboardShortcutsDialog_renderAllVariants() {
        val dismissed = AtomicBoolean(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    VisualAudioCueBanner(
                        cueText = "Your turn to play",
                        kind = VisualCueKind.LOW_CLOCK,
                        highContrast = true
                    )
                    KeyboardShortcutsDialog(onDismiss = { dismissed.set(true) })
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("visual_audio_cue_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("keyboard_shortcuts_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("keyboard_shortcuts_close_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed.get())
    }

    @Test
    fun accessibleBoardNavigatorPanel_firesDirectionAnchorLastPlayAndSpeechCallbacks() {
        val lastStep = AtomicReference<Pair<Int, Int>?>(null)
        val toggledDir = AtomicBoolean(false)
        val jumpedAnchor = AtomicBoolean(false)
        val jumpedLast = AtomicBoolean(false)
        val readSquare = AtomicBoolean(false)
        val readRack = AtomicBoolean(false)
        val readBoard = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    AccessibleBoardNavigatorPanel(
                        squareDescription = "H8, Double Word, Start square, empty",
                        directionLabel = "Across →",
                        hasLastMove = true,
                        largeTouchTargets = true,
                        highContrast = true,
                        onStep = { dx, dy -> lastStep.set(dx to dy) },
                        onToggleDirection = { toggledDir.set(true) },
                        onJumpNextAnchor = { jumpedAnchor.set(true) },
                        onJumpLastPlay = { jumpedLast.set(true) },
                        onReadSquare = { readSquare.set(true) },
                        onReadRack = { readRack.set(true) },
                        onReadBoardSummary = { readBoard.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("accessible_board_navigator").assertIsDisplayed()
        composeRule.onNodeWithTag("navigator_square_readout").assertIsDisplayed()

        composeRule.onNodeWithTag("navigator_left_btn").performClick()
        assertEquals(-1 to 0, lastStep.get())
        composeRule.onNodeWithTag("navigator_up_btn").performClick()
        assertEquals(0 to -1, lastStep.get())
        composeRule.onNodeWithTag("navigator_down_btn").performClick()
        assertEquals(0 to 1, lastStep.get())
        composeRule.onNodeWithTag("navigator_right_btn").performClick()
        assertEquals(1 to 0, lastStep.get())

        composeRule.onNodeWithTag("navigator_direction_btn").performClick()
        composeRule.onNodeWithTag("navigator_next_anchor_btn").performClick()
        composeRule.onNodeWithTag("navigator_last_play_btn").performClick()
        composeRule.onNodeWithTag("navigator_read_rack_btn").performClick()
        composeRule.onNodeWithTag("navigator_read_board_btn").performClick()
        composeRule.onNodeWithTag("navigator_read_square_btn").performClick()
        composeRule.waitForIdle()

        assertTrue(toggledDir.get())
        assertTrue(jumpedAnchor.get())
        assertTrue(jumpedLast.get())
        assertTrue(readRack.get())
        assertTrue(readBoard.get())
        assertTrue(readSquare.get())
    }
}
