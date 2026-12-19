package com.competitivewords.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.ai.CommentaryCategory
import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.engine.LetterScorePart
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.WordScoreBreakdown
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.FormedWord
import com.competitivewords.core.model.MatchClockConfig
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.StartZone
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MatchHudOverlaysAndDialogsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setAppContent(content: @Composable () -> Unit) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides ctx.resources) {
                content()
            }
        }
    }

    private fun sampleBreakdown(word: String = "CAT", totalScore: Int = 10): WordScoreBreakdown =
        WordScoreBreakdown(
            turnNumber = 1,
            seatIndex = 0,
            playerName = "Alice",
            word = word,
            axis = Axis.HORIZONTAL,
            isClosedLoop = false,
            letterParts = listOf(
                LetterScorePart(Coord(4, 4), "C", 3, 1, 3, isBlank = false, isNewlyPlaced = true, wordMultiplierOnSquare = 1, tileId = 1),
                LetterScorePart(Coord(5, 4), "A", 1, 1, 1, isBlank = false, isNewlyPlaced = true, wordMultiplierOnSquare = 2, tileId = 2),
                LetterScorePart(Coord(6, 4), "T", 1, 1, 1, isBlank = false, isNewlyPlaced = true, wordMultiplierOnSquare = 1, tileId = 3)
            ),
            letterSum = 5,
            wordMultiplier = 2,
            wordMultipliersApplied = listOf(2),
            totalWordScore = totalScore,
            turnFullRackBonus = 0,
            turnTotalScore = totalScore
        )

    private fun sampleMatch(status: MatchStatus = MatchStatus.IN_PROGRESS): MatchState {
        val ruleset = Ruleset(
            id = "test-9x9",
            name = "Test 9x9",
            boardWidth = 9,
            boardHeight = 9,
            matchClock = MatchClockConfig(mode = MatchClockMode.CHESS_CLOCK, chessTotalSeconds = 300)
        )
        val board = Board(
            width = 9,
            height = 9,
            topology = BoardTopology(),
            startZone = StartZone(4..4, 4..4),
            bonusSquares = emptyMap(),
            placedTiles = mapOf(
                Coord(4, 4) to PlacedTile(Coord(4, 4), Tile(1, "C", 3), placedOnTurn = 1),
                Coord(5, 4) to PlacedTile(Coord(5, 4), Tile(2, "A", 1), placedOnTurn = 1),
                Coord(6, 4) to PlacedTile(Coord(6, 4), Tile(3, "T", 1), placedOnTurn = 1)
            )
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "bot1", "Bot", PlayerKind.AI, aiTier = 3)
        )
        return MatchState(
            matchId = "match-hud-1",
            ruleset = ruleset,
            seats = seats,
            board = board,
            racks = mapOf(
                0 to listOf(Tile(10, "D", 2), Tile(11, "O", 1), Tile(12, "G", 2)),
                1 to listOf(Tile(13, "S", 1), Tile(14, "U", 1), Tile(15, "N", 1))
            ),
            rackCounts = mapOf(0 to 3, 1 to 3),
            scores = mapOf(0 to 42, 1 to 28),
            activeSeatIndex = 0,
            turnNumber = 2,
            remainingBagCount = 40,
            consecutiveScorelessTurns = 0,
            remainingClockMillis = mapOf(0 to 12_000L, 1 to 90_000L),
            turnHistory = listOf(
                TurnRecord(
                    turnNumber = 1,
                    seatIndex = 0,
                    playerId = "p0",
                    action = TurnAction.PlayWords(
                        listOf(
                            TilePlacementInput(Coord(4, 4), 1),
                            TilePlacementInput(Coord(5, 4), 2),
                            TilePlacementInput(Coord(6, 4), 3)
                        )
                    ),
                    formedWords = listOf(FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(4, 4), Coord(5, 4), Coord(6, 4)), 10)),
                    scoreDelta = 10,
                    timestampEpochMs = 1_700_000_000_000L
                )
            ),
            status = status
        )
    }

    @Test
    fun aiCommentaryBanner_specialPlayCelebrations_and_dragOverlays_renderAndRespond() {
        var dismissed = false
        val msg = AiCommentaryMessage(
            templateId = "t1",
            category = CommentaryCategory.OPENING_MOVE,
            speakerSeatIndex = 1,
            speakerName = "Bot",
            aiTier = 3,
            text = "Nice opening move!"
        )
        setAppContent {
            CompetitiveWordsTheme {
                Box(Modifier.fillMaxSize()) {
                    Column {
                        AiCommentaryBanner(
                            message = msg,
                            highContrast = true,
                            onDismiss = { dismissed = true }
                        )
                        SpecialPlayCelebrationBanner(ScoreCelebrationPopup(14, SpecialPlayKind.STANDARD))
                        SpecialPlayCelebrationBanner(ScoreCelebrationPopup(72, SpecialPlayKind.BINGO))
                        SpecialPlayCelebrationBanner(ScoreCelebrationPopup(28, SpecialPlayKind.BIDIRECTIONAL_DOUBLE, "STAR"))
                        SpecialPlayCelebrationBanner(ScoreCelebrationPopup(45, SpecialPlayKind.PALINDROME_TRIPLE, "RADAR"))
                    }
                    DragTilePinOverlay(
                        tile = Tile(1, "Q", 10),
                        dragHoverCoord = Coord(4, 4),
                        dragHoverValid = true,
                        rackReorderTargetTileId = null,
                        dragAimPointInRoot = Offset(120f, 180f),
                        dragPointerInRoot = Offset(120f, 180f),
                        rootOriginInRoot = Offset.Zero,
                        dragGhostDp = 52.dp,
                        dragGhostPx = 52f,
                        dropPinHeightPx = 28f,
                        rackDragLiftPx = 24f
                    )
                    DragTilePinOverlay(
                        tile = Tile(2, "?", 0, isBlank = true),
                        dragHoverCoord = null,
                        dragHoverValid = false,
                        rackReorderTargetTileId = 5,
                        dragAimPointInRoot = Offset(80f, 160f),
                        dragPointerInRoot = Offset(80f, 160f),
                        rootOriginInRoot = Offset.Zero,
                        dragGhostDp = 52.dp,
                        dragGhostPx = 52f,
                        dropPinHeightPx = 28f,
                        rackDragLiftPx = 24f
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Nice opening move!").assertIsDisplayed().performClick()
        assertTrue(dismissed)
        composeRule.onNodeWithText("↔").assertExists()
        composeRule.onNodeWithText("Q").assertExists()
        composeRule.onNodeWithText("?").assertExists()
    }

    @Test
    fun turnClarityBannersAndRecapDialog_renderAndDismiss() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(recapLanguageKey(ctx.resources).isNotBlank())

        val recap = TurnRecapInfo(
            turnNumber = 3,
            seatIndex = 1,
            actorName = "Bot",
            headline = "Bot played QUARTZ",
            detail = "+24 pts • 6 tiles",
            scoreDelta = 24
        )
        var dismissed = false
        setAppContent {
            CompetitiveWordsTheme {
                Column {
                    LastTurnClarityBanner(recap = recap)
                    BetweenTurnRecapDialog(recap = recap, onDismiss = { dismissed = true })
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("last_turn_clarity_banner").assertExists()
        composeRule.onNodeWithText("+24").assertExists()
        composeRule.onNodeWithTag("between_turn_recap_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("between_turn_recap_continue_btn").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun playedTileInspectionDialog_rendersBreakdownBookmarksAndCloses() {
        val bookmarked = mutableListOf<Pair<String, Int>>()
        var closed = false
        val inspection = PlayedTileInspection(
            coord = Coord(4, 4),
            symbol = "C",
            points = 3,
            isBlank = false,
            placedOnTurn = 1,
            placedBySeatIndex = 0,
            placedByName = "Alice",
            words = listOf(sampleBreakdown("CAT", 10)),
            tileId = 1
        )
        setAppContent {
            CompetitiveWordsTheme {
                PlayedTileInspectionDialog(
                    inspection = inspection,
                    highContrast = false,
                    isWordBookmarked = { false },
                    onBookmarkWord = { word, score -> bookmarked += word to score },
                    onDismiss = { closed = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inspect_bookmark_CAT").performClick()
        assertEquals(listOf("CAT" to 10), bookmarked)

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        composeRule.onNodeWithText(ctx.getString(R.string.action_close)).performClick()
        assertTrue(closed)
    }

    @Test
    fun draftScoreBreakdownDialog_showsMysteryNoteFullRackBonusAndCloses() {
        var closed = false
        setAppContent {
            CompetitiveWordsTheme {
                DraftScoreBreakdownDialog(
                    breakdowns = listOf(sampleBreakdown("CAT", 10)),
                    fullRackBonus = 50,
                    totalScore = 60,
                    highContrast = true,
                    mysteryBonusSquares = true,
                    onDismiss = { closed = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("draft_score_breakdown_dialog").assertExists()
        composeRule.onNodeWithTag("draft_breakdown_mystery_note").assertExists()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        composeRule.onNodeWithText(ctx.getString(R.string.action_close)).performClick()
        assertTrue(closed)
    }

    @Test
    fun bagAndHistoryDialog_switchesTabsAcrossBagHistoryAndRules() {
        val match = sampleMatch()
        setAppContent {
            CompetitiveWordsTheme {
                BagAndHistoryDialog(
                    match = match,
                    viewerSeatIndex = 0,
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bag_vcb_split_row").assertExists()
        composeRule.onNodeWithTag("match_tab_turn_history").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("CAT", substring = true).assertExists()

        composeRule.onNodeWithTag("match_tab_rules").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("active_rules_summary").assertExists()
    }

    @Test
    fun matchSummaryDialog_displaysStandingsHintsNoticeMissedPlaysAndFiresCallbacks() {
        val match = sampleMatch(status = MatchStatus.FINISHED)
        val missed = MatchCoach.MissedPlayHighlight(
            turnNumber = 1,
            actualScore = 10,
            actualWords = listOf("CAT"),
            bestWords = listOf("CATER"),
            bestScore = 26,
            pointsMissed = 16
        )
        var breakdownSeat: Int? = null
        var returnedHome = false

        setAppContent {
            CompetitiveWordsTheme {
                MatchSummaryDialog(
                    match = match,
                    canRematch = true,
                    isSoloVsAi = true,
                    missedPlay = missed,
                    missedPlays = listOf(missed),
                    coachingEvaluated = true,
                    usedHints = true,
                    canReplaySameTiles = true,
                    onReplaySameTiles = {},
                    onRematch = {},
                    onInspectBoard = {},
                    onShowScoreBreakdown = { breakdownSeat = it },
                    onExitToHome = { returnedHome = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("match_summary_dialog").assertExists()
        composeRule.onNodeWithTag("match_summary_hints_unrated_notice").assertExists()
        composeRule.onNodeWithTag("match_summary_missed_plays_card").assertExists()
        composeRule.onNodeWithTag("match_summary_score_breakdown_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, breakdownSeat)

        composeRule.onNodeWithTag("match_summary_return_home_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(returnedHome)
    }

    @Test
    fun boardControls_seatScoreCards_floatingBadge_minimap_and_canvas_work() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("A", boardColumnLabel(0))
        assertEquals("Z", boardColumnLabel(25))
        assertEquals("AA", boardColumnLabel(26))
        assertEquals("", boardColumnLabel(-1))

        val match = sampleMatch()
        var darkLight = true
        var darkDark = false
        var zoomedIn = false
        var zoomedOut = false
        var resetZoom = false
        var focusedLast = false
        var shuffled = false
        var cycledSort = false
        var toggledDir = false
        var clickedSeat = false
        var clickedBadge = false

        val validPreview = MatchEngine.MovePreviewResult.Valid(
            formedWords = listOf(FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(4, 4)), 18)),
            fullRackBonusAwarded = 0,
            totalScore = 18
        )

        setAppContent {
            darkLight = resolveDarkTheme(AccessibilitySettings(themePreference = ThemePreference.LIGHT))
            darkDark = resolveDarkTheme(AccessibilitySettings(themePreference = ThemePreference.DARK))
            CompetitiveWordsTheme {
                Column {
                    BoardControlsBar(
                        scale = 2.0f,
                        showZoomControls = true,
                        isZoomedOrPanned = true,
                        onZoomIn = { zoomedIn = true },
                        onZoomOut = { zoomedOut = true },
                        onResetZoom = { resetZoom = true },
                        onFocusLastPlay = { focusedLast = true },
                        onShuffleRack = { shuffled = true },
                        rackSortLabel = "A–Z",
                        onCycleRackSort = { cycledSort = true },
                        cursorAxis = Axis.HORIZONTAL,
                        cursorStepDir = 1,
                        highContrast = true,
                        onToggleDirection = { toggledDir = true }
                    )
                    SeatScoreCard(
                        match = match,
                        seat = match.seats[0],
                        highContrast = true,
                        compact = true,
                        onClick = { clickedSeat = true }
                    )
                    SeatScoreCard(
                        match = match,
                        seat = match.seats[1],
                        highContrast = false,
                        compact = false
                    )
                    Box(Modifier.size(220.dp)) {
                        InteractiveBoardCanvas(
                            board = match.board,
                            draftMap = mapOf(Coord(4, 5) to DraftPlacement(Coord(4, 5), Tile(20, "A", 1))),
                            selectedCursor = Coord(4, 5),
                            cursorAxis = Axis.VERTICAL,
                            isDark = false,
                            highContrast = true,
                            scale = 1f,
                            pan = Offset.Zero,
                            lastPlayTurn = 1,
                            hintCoords = setOf(Coord(3, 4)),
                            itemDropCoords = setOf(Coord(2, 2)),
                            cagedCoords = setOf(Coord(6, 6)),
                            onTransform = { _, _ -> },
                            onTapSquare = {}
                        )
                        MatchFloatingScoreBadge(
                            board = match.board,
                            boardBoundsInRoot = Rect(0f, 0f, 220f, 220f),
                            scale = 1f,
                            pan = Offset.Zero,
                            anchorCoord = Coord(4, 5),
                            livePreview = validPreview,
                            highContrast = true,
                            visible = true,
                            onClick = { clickedBadge = true }
                        )
                        BoardMinimap(
                            board = match.board,
                            draftCoords = setOf(Coord(4, 5)),
                            modifier = Modifier.size(64.dp)
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse(darkLight)
        assertTrue(darkDark)

        composeRule.onNodeWithContentDescription(ctx.getString(R.string.match_a11y_zoom_in)).performClick()
        composeRule.onNodeWithContentDescription(ctx.getString(R.string.match_a11y_zoom_out)).performClick()
        composeRule.onNodeWithContentDescription(ctx.getString(R.string.match_a11y_reset_zoom)).performClick()
        composeRule.onNodeWithContentDescription(ctx.getString(R.string.match_a11y_focus_last_play)).performClick()
        composeRule.onNodeWithContentDescription(ctx.getString(R.string.match_a11y_shuffle_rack)).performClick()
        composeRule.onNodeWithText("A–Z").performClick()
        composeRule.onNodeWithText(AppLocalization.cursorDirectionLabel(ctx.resources, Axis.HORIZONTAL, 1)).performClick()
        composeRule.onNodeWithTag("match_score_card_0").performClick()
        composeRule.onNodeWithTag("board_floating_score_badge").performClick()

        assertTrue(zoomedIn && zoomedOut && resetZoom && focusedLast && shuffled && cycledSort && toggledDir)
        assertTrue(clickedSeat && clickedBadge)
    }
}
