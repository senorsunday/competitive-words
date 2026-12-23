package com.competitivewords.app.ui

import android.app.Application
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.engine.AchievementDifficulty
import com.competitivewords.core.engine.BadgeTier
import com.competitivewords.core.engine.DailyPuzzleEngine
import com.competitivewords.core.engine.GridlockEngine
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccessibilityAuditRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun createViewModel(): AppViewModel = AppViewModel(
        application = app,
        authenticatedUid = "",
        authenticatedDisplayName = "Alice",
        authenticatedEmail = null
    )

    private fun setAppContent(
        accessibilitySettings: AccessibilitySettings = AccessibilitySettings(),
        content: @Composable () -> Unit
    ) {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalAppResources provides app.resources,
                LocalAccessibilitySettings provides accessibilitySettings
            ) {
                content()
            }
        }
    }

    private fun wcagContrast(foreground: Color, background: Color): Double {
        val l1 = foreground.luminance().toDouble()
        val l2 = background.luminance().toDouble()
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    @Test
    fun achievementsVisuals_meetWcagAaaContrastInBothLightAndDarkThemes() {
        val results = mutableListOf<Pair<String, Double>>()

        composeRule.setContent {
            for ((themeName, scheme) in listOf("Light" to lightColorScheme(), "Dark" to darkColorScheme())) {
                androidx.compose.material3.MaterialTheme(colorScheme = scheme) {
                    for (tier in BadgeTier.entries) {
                        val v = badgeTierVisuals(tier)
                        results += "$themeName BadgeTier.${tier.name}" to wcagContrast(v.onContainer, v.container)
                    }
                    for (diff in AchievementDifficulty.entries) {
                        val v = difficultyVisuals(diff)
                        results += "$themeName Difficulty.${diff.name}" to wcagContrast(v.onContainer, v.container)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue("Expected contrast measurements for all badge tiers & difficulties", results.size >= 16)
        for ((label, ratio) in results) {
            assertTrue(
                "$label contrast ratio ${"%.2f".format(ratio)} must meet WCAG AAA (>= 7.0:1)",
                ratio >= 7.0
            )
        }
    }

    @Test
    fun uhfMatchTransceiverBar_enforces48dpMinimumTouchTargets() {
        setAppContent {
            CompetitiveWordsTheme {
                UhfMatchTransceiverBar(
                    activePlayerName = "Alice",
                    selectedBand = UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC,
                    onToggleBand = {},
                    onExportTurnBytes = { byteArrayOf(1, 2, 3) },
                    onImportTurnBytes = { true },
                    onOpenNfcHandoff = {},
                    onOpenQrTurn = {}
                )
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf(
            "match_uhf_band_toggle_btn",
            "match_uhf_tx_btn",
            "match_uhf_rx_btn"
        )) {
            composeRule.onNodeWithTag(tag)
                .assertExists()
                .assertHeightIsAtLeast(48.dp)
        }
        val density = app.resources.displayMetrics.density
        for (tag in listOf(
            "match_uhf_band_toggle_btn",
            "match_uhf_tx_btn",
            "match_uhf_rx_btn",
            "match_uhf_nfc_btn",
            "match_uhf_qr_btn"
        )) {
            val touchBounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
            val touchHeightDp = touchBounds.height / density
            val touchWidthDp = touchBounds.width / density
            assertTrue("$tag touch height ${touchHeightDp}dp must be >= 48dp", touchHeightDp >= 47.5f)
            assertTrue("$tag touch width ${touchWidthDp}dp must be >= 48dp", touchWidthDp >= 47.5f)
        }
    }

    @Test
    fun homeScreen_exposesToggleStateDescriptionAndAccessibleAiRadioButtons() {
        val vm = createViewModel()
        vm.completeOnboarding()

        setAppContent(AccessibilitySettings(reduceMotion = true)) {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme(accessibility = AccessibilitySettings(reduceMotion = true)) {
                HomeScreen(
                    uiState = state,
                    viewModel = vm,
                    onStartQuickPlay = {},
                    onQuickPlayVsComputer = {},
                    onOpenLobby = {},
                    onOpenRulesetEditor = {},
                    onResumeMatch = {},
                    onOpenHistory = {},
                    onOpenAchievements = {},
                    onOpenStats = {},
                    onOpenWordLookup = {},
                    onOpenPractice = {},
                    onOpenGuide = {},
                    onOpenDuplicate = {},
                    onOpenFinishedMatch = {},
                    onOpenLexicons = {},
                    onOpenSettings = {}
                )
            }
        }
        composeRule.waitForIdle()

        val collapsedLabel = app.getString(R.string.section_state_collapsed)
        val expandedLabel = app.getString(R.string.section_state_expanded)

        // Open the New game sheet where the Labs toggle and 4-band computer skill picker live
        composeRule.onNodeWithTag("home_new_game_button")
            .assertHeightIsAtLeast(48.dp)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_new_game_sheet").assertExists()

        // In-development modes toggle exposes Collapsed/Expanded stateDescription and >= 48dp height
        composeRule.onNodeWithTag("home_in_dev_modes_toggle")
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_in_dev_modes_toggle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))

        // 4-band AI difficulty segmented buttons expose RadioButton role, Selected state, and >= 48dp height
        val hardBand = composeRule.onNodeWithTag("new_game_skill_hard")
        hardBand.performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("new_game_skill_hard")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        composeRule.onNodeWithTag("new_game_skill_easy")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test
    fun rulesetEditorScreen_accordionsExposeExpandedCollapsedStateDescription() {
        val vm = createViewModel()

        setAppContent(AccessibilitySettings(reduceMotion = true)) {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme(accessibility = AccessibilitySettings(reduceMotion = true)) {
                RulesetEditorScreen(
                    uiState = state,
                    viewModel = vm,
                    onBack = {},
                    onProceedToLobby = {}
                )
            }
        }
        composeRule.waitForIdle()

        val collapsedLabel = app.getString(R.string.a11y_state_collapsed)
        val expandedLabel = app.getString(R.string.a11y_state_expanded)
        val bonusLayoutTitle = app.getString(R.string.ruleset_bonus_layout)

        // Bonus Layout accordion starts collapsed and toggles to expanded
        val accordionNode = composeRule.onNodeWithText(bonusLayoutTitle, substring = true)
        accordionNode.performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(bonusLayoutTitle, substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
    }

    @Test
    fun gridlockResultCard_exposesPoliteLiveRegionAndMergedStarRating() {
        val vm = createViewModel()
        val sampleCells = List(5) { y ->
            List(5) { x -> GridlockEngine.GridCell(id = y * 5 + x + 1, symbol = "A", points = 1) }
        }
        val emptyEval = GridlockEngine.BoardEvaluation(
            words = emptyList(),
            horizontalWordCells = emptySet(),
            verticalWordCells = emptySet(),
            intersectionCells = emptySet(),
            wordScoreSum = 0,
            intersectionBonus = 0,
            totalScore = 0
        )
        val scoredEval = emptyEval.copy(wordScoreSum = 42, totalScore = 42)
        val sampleGridlock = GridlockEngine.GridlockSession(
            isoDate = "2026-05-01",
            languageCode = "en",
            initialGrid = sampleCells,
            currentGrid = sampleCells,
            initialEvaluation = emptyEval,
            currentEvaluation = scoredEval,
            moveHistory = emptyList(),
            maxShifts = 10,
            oneStarThreshold = 20,
            twoStarThreshold = 35,
            threeStarThreshold = 50,
            isSubmitted = true,
            gridSizePreset = GridlockEngine.GridSizePreset.SMALL
        )

        setAppContent {
            val baseState by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                GridlockScreen(
                    uiState = baseState.copy(gridlockSession = sampleGridlock),
                    viewModel = vm,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gridlock_result_card")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val glStarNodes = composeRule.onAllNodesWithContentDescription("2 of 3 stars").fetchSemanticsNodes()
        assertTrue("Expected merged Gridlock star rating description", glStarNodes.isNotEmpty())
    }

    @Test
    fun dailyPuzzleResultCard_exposesPoliteLiveRegionMergedStarRatingAnd48dpButtons() {
        val vm = createViewModel()
        val sampleDaily = DailyPuzzleEngine.DailyPuzzleSpec(
            isoDate = "2026-05-01",
            languageCode = "en",
            theme = DailyPuzzleEngine.PuzzleTheme.CLASSIC_CROSSWORD,
            ruleset = Ruleset.classic(),
            board = com.competitivewords.core.model.Board(
                width = 11,
                height = 11,
                topology = com.competitivewords.core.model.BoardTopology(),
                startZone = com.competitivewords.core.model.StartZone.forDimensions(11, 11),
                bonusSquares = emptyMap()
            ),
            rack = emptyList(),
            optimalPlacements = emptyList(),
            optimalGhostTiles = emptyMap(),
            optimalDisplayWords = listOf("CATS"),
            optimalScore = 40,
            oneStarThreshold = 15,
            twoStarThreshold = 28,
            threeStarThreshold = 38
        )
        val sampleAttempt = DailyPuzzleEngine.AttemptResult(
            isValid = true,
            score = 30,
            displayWords = listOf("CAT"),
            starsEarned = 2,
            percentOfOptimal = 75
        )

        composeRule.mainClock.autoAdvance = false
        setAppContent {
            val baseState by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                DailyPuzzleScreen(
                    uiState = baseState.copy(
                        dailyPuzzle = sampleDaily,
                        dailyPuzzleAttempt = sampleAttempt
                    ),
                    viewModel = vm,
                    onBack = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(250L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.mainClock.advanceTimeByFrame()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        composeRule.onNodeWithTag("daily_puzzle_result_card")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val dpStarNodes = composeRule.onAllNodesWithContentDescription("2 of 3 stars").fetchSemanticsNodes()
        assertTrue("Expected merged Daily Puzzle star rating description", dpStarNodes.isNotEmpty())
        composeRule.onNodeWithTag("daily_puzzle_optimal_toggle").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("daily_puzzle_retry_btn").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("daily_puzzle_share_png_btn").assertHeightIsAtLeast(48.dp)
    }
}
