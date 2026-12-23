package com.competitivewords.app.ui

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.FormedWord
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.StartZone
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoreAppScreensRobolectricTest {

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

    private fun setAppContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                content()
            }
        }
    }

    @Test
    fun homeScreen_rendersMainHubAndFiresNavigationCallbacks() {
        val vm = createViewModel()
        vm.completeOnboarding()
        var quickPlayClicked = false
        var settingsClicked = false

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                HomeScreen(
                    uiState = state,
                    viewModel = vm,
                    onStartQuickPlay = { quickPlayClicked = true },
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
                    onOpenSettings = { settingsClicked = true }
                )
            }
        }
        composeRule.waitForIdle()

        // Play tab has one primary action: New game opens a sheet that holds skill, mode and rules
        composeRule.onNodeWithTag("home_quick_play_button").assertDoesNotExist()
        composeRule.onNodeWithTag("home_new_game_button").assertExists().performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_quick_play_button").assertExists().performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(quickPlayClicked)
        assertTrue(!settingsClicked)
        composeRule.onNodeWithTag("home_new_game_sheet").assertDoesNotExist()

        // In-Development Modes start collapsed behind Labs inside the New game sheet
        composeRule.onNodeWithTag("home_new_game_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_in_dev_modes_toggle").assertExists()
        composeRule.onNodeWithTag("home_special_card_theme_mode").assertDoesNotExist()
        composeRule.onNodeWithTag("home_in_dev_modes_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_special_card_theme_mode").assertExists()
        composeRule.onNodeWithTag("home_in_dev_modes_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_special_card_theme_mode").assertDoesNotExist()
    }

    @Test
    fun matchScreen_rendersActiveSoloMatchBoardRackAndActions() {
        val vm = createViewModel()
        vm.startLocalMatch(
            Ruleset(
                id = "solo-9x9-test",
                name = "Solo 9x9",
                boardWidth = 9,
                boardHeight = 9
            )
        )
        var exited = false

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                MatchScreen(
                    uiState = state,
                    viewModel = vm,
                    onExitToHome = { exited = true }
                )
            }
        }
        composeRule.waitForIdle()

        // MatchScreen renders MatchRackAndActionsPanel with play/swap/pass controls
        composeRule.onNodeWithTag("match_play_word_button").assertExists()
        composeRule.onNodeWithTag("match_swap_button").assertExists()
        composeRule.onNodeWithTag("match_pass_button").assertExists()
        assertTrue(vm.uiState.value.activeMatch != null)
        assertTrue(!exited)
    }

    @Test
    fun lobbyScreen_and_firebaseOnlineRoomPanel_renderAndNavigateBack() {
        val vm = createViewModel()
        var showCloudOnly by mutableStateOf(false)
        var backClicked = false
        var signInRequested = false
        var joinCode by mutableStateOf("")

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                if (!showCloudOnly) {
                    LobbyScreen(
                        uiState = state,
                        viewModel = vm,
                        onBack = { backClicked = true },
                        onMatchStarted = {},
                        onRequestSignIn = { signInRequested = true }
                    )
                } else {
                    FirebaseOnlineRoomPanel(
                        uiState = state,
                        viewModel = vm,
                        joinCodeInput = joinCode,
                        onJoinCodeChange = { joinCode = it },
                        onCopyCode = {},
                        onShareCode = {},
                        onResumeCloudMatch = {},
                        onRequestSignIn = { signInRequested = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Lobby In-Development Modes start collapsed behind an expanding toggle
        composeRule.onNodeWithTag("lobby_in_dev_modes_toggle").assertExists()
        composeRule.onNodeWithTag("lobby_variant_territory").assertDoesNotExist()
        composeRule.onNodeWithTag("lobby_in_dev_modes_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lobby_variant_territory").assertExists()

        composeRule.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        composeRule.waitForIdle()
        assertTrue(backClicked)

        showCloudOnly = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.auth_sign_in_google)).assertExists().performClick()
        composeRule.waitForIdle()
        assertTrue(signInRequested)
    }

    @Test
    fun finishedMatchBoardScreen_rendersEmptyAndPopulatedReplay() {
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
        val entry = MatchHistoryEntry(
            matchId = "fin-1",
            rulesetName = "Classic 9x9",
            boardSizeLabel = "9×9",
            topologyLabel = "Flat",
            completedEpochMs = 1_700_000_000_000L,
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bot"),
            playerIdsBySeat = mapOf(0 to "p0", 1 to "b1"),
            finalScores = mapOf(0 to 42, 1 to 28),
            highestWord = "CAT",
            highestWordScore = 10,
            totalTurns = 1,
            endReason = "Bag empty",
            finalBoard = board,
            turnSummaries = listOf("T1: Alice played CAT (+10)"),
            playTurnRecords = listOf(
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
            )
        )
        var currentEntry by mutableStateOf<MatchHistoryEntry?>(null)
        var backClicks = 0

        setAppContent {
            CompetitiveWordsTheme {
                FinishedMatchBoardScreen(
                    entry = currentEntry,
                    accessibility = AccessibilitySettings(),
                    onBack = { backClicks++ }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, backClicks)

        // Switch to populated match replay entry
        currentEntry = entry
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Classic 9x9", substring = true).assertExists()
    }

    @Test
    fun rulesetEditor_profileSettings_achievements_stats_lexicons_history_and_howToPlay_renderCleanly() {
        val vm = createViewModel()
        var route by mutableStateOf(0)
        var backCount = 0

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                when (route) {
                    0 -> RulesetEditorScreen(
                        uiState = state,
                        viewModel = vm,
                        onBack = { backCount++ },
                        onProceedToLobby = {}
                    )
                    1 -> ProfileAndSettingsScreen(
                        uiState = state,
                        viewModel = vm,
                        onOpenLexicons = {},
                        onBack = { backCount++ }
                    )
                    2 -> AchievementsScreen(
                        uiState = state,
                        onOpenPlayGamesAchievements = {},
                        onBack = { backCount++ }
                    )
                    3 -> StatsAnalyticsScreen(
                        uiState = state,
                        onOpenPlayGamesLeaderboards = {},
                        onBack = { backCount++ }
                    )
                    4 -> LexiconManagerScreen(
                        uiState = state,
                        viewModel = vm,
                        onBack = { backCount++ }
                    )
                    5 -> MatchHistoryScreen(
                        uiState = state,
                        onOpenFinishedMatch = {},
                        onBack = { backCount++ }
                    )
                    else -> HowToPlayScreen(onBack = { backCount++ })
                }
            }
        }

        val expectedBackLabel = app.getString(R.string.action_back)
        for (idx in 0..6) {
            route = idx
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription(expectedBackLabel).performClick()
            composeRule.waitForIdle()
        }
        assertEquals(7, backCount)
    }

    @Test
    fun wordLookup_practiceTools_and_coachLabTab_renderAndNavigate() {
        val vm = createViewModel()
        var route by mutableStateOf(0)
        var backCount = 0

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                when (route) {
                    0 -> WordLookupScreen(
                        uiState = state,
                        viewModel = vm,
                        onDrillWord = {},
                        onBack = { backCount++ }
                    )
                    1 -> PracticeToolsScreen(
                        uiState = state,
                        viewModel = vm,
                        onBack = { backCount++ }
                    )
                    else -> CoachLabTab(
                        uiState = state,
                        viewModel = vm,
                        selectedLexId = state.installedLexicons.firstOrNull()?.id.orEmpty()
                    )
                }
            }
        }

        val backDesc = app.getString(R.string.action_back)
        // WordLookupScreen
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(backDesc).performClick()
        composeRule.waitForIdle()

        // PracticeToolsScreen
        route = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(backDesc).performClick()
        composeRule.waitForIdle()

        // CoachLabTab
        route = 2
        composeRule.waitForIdle()
        assertEquals(2, backCount)
    }

    @Test
    fun homeScreen_and_settings_eliminateDuplicateNavigationPaths() {
        val vm = createViewModel()
        vm.completeOnboarding()
        var lobbyOpened = false
        var lexiconsOpened = false

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                HomeScreen(
                    uiState = state,
                    viewModel = vm,
                    onStartQuickPlay = {},
                    onQuickPlayVsComputer = {},
                    onOpenLobby = { lobbyOpened = true },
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
                    onOpenLexicons = { lexiconsOpened = true },
                    onOpenSettings = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Play tab keeps single Multiplayer card and removes duplicate Custom Rules tile & Featured Game Presets strip
        composeRule.onNodeWithTag("home_multiplayer_card").assertExists().performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(lobbyOpened)
        composeRule.onNodeWithText(app.getString(R.string.home_custom_rules_title)).assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(R.string.preset_gallery_title)).assertDoesNotExist()

        // Word lookup lives in the top bar on every tab; the old Tools tab is gone
        composeRule.onNodeWithTag("home_word_lookup_button").assertExists()
        composeRule.onNodeWithText(app.getString(R.string.nav_tab_tools)).assertDoesNotExist()

        // Practice tools sit in the Daily tab's Practice group, collapsed until opened
        composeRule.onNodeWithText(app.getString(R.string.nav_tab_daily)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_practice_tools_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("home_practice_section").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_practice_tools_btn").assertExists()

        // You tab links to How to play and Dictionaries
        composeRule.onNodeWithText(app.getString(R.string.nav_tab_you)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("you_guide_row").assertExists()
        composeRule.onNodeWithTag("you_dictionaries_row").assertExists().performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(lexiconsOpened)
        composeRule.onNodeWithText(app.getString(R.string.home_display_size_title)).assertDoesNotExist()
    }

    @Test
    fun matchScreen_finishedMatchOverflowMenu_hidesNfcAndQrOnlyForUhfRadio() {
        val vm = createViewModel()
        vm.startLocalMatch(
            Ruleset(
                id = "finished-overflow-9x9",
                name = "Finished Overflow 9x9",
                boardWidth = 9,
                boardHeight = 9
            )
        )
        vm.resignActiveSeat()
        assertEquals(MatchStatus.FINISHED, vm.uiState.value.activeMatch?.status)

        var modeOverride by mutableStateOf(ConnectionMode.PASS_AND_PLAY)
        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                MatchScreen(
                    uiState = state.copy(connectionMode = modeOverride),
                    viewModel = vm,
                    onExitToHome = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Non-UHF finished match exposes both NFC handoff and QR show items in overflow menu
        composeRule.onNodeWithTag("match_overflow_menu_button").assertExists().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("match_finished_nfc_menu_item").assertExists()
        composeRule.onNodeWithTag("match_finished_qr_show_menu_item").assertExists()

        // Switching to UHF_RADIO hides both NFC and QR items from the finished-match overflow menu
        composeRule.runOnIdle { modeOverride = ConnectionMode.UHF_RADIO }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("match_finished_nfc_menu_item").assertDoesNotExist()
        composeRule.onNodeWithTag("match_finished_qr_show_menu_item").assertDoesNotExist()
    }

    @Test
    fun homeScreen_catalogPresetOnlyCustomizeAssignsFreshUuidWhileCustomPreservesId() {
        val vm = createViewModel()
        vm.completeOnboarding()
        val customId = "custom-preserve-id-123"
        val customRuleset = Ruleset.classic(vm.uiState.value.installedLexicons.take(1)).copy(
            id = customId,
            name = "My Custom Board"
        )
        vm.saveRuleset(customRuleset)
        // Select Classic so the custom ruleset is not the active top card, and pin a catalog-preset-only ruleset
        val classic = vm.uiState.value.savedRulesets.first { it.isBuiltIn }
        vm.selectRuleset(classic)
        val savedIds = vm.uiState.value.savedRulesets.map { it.id }.toSet()
        val catalogOnlyPreset = RulesetPresets.allPresets(vm.uiState.value.installedLexicons)
            .first { !it.ruleset.isBuiltIn && it.ruleset.id !in savedIds }
        vm.togglePinnedRuleset(catalogOnlyPreset.ruleset.id)

        var editorOpens = 0
        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                HomeScreen(
                    uiState = state,
                    viewModel = vm,
                    onStartQuickPlay = {},
                    onQuickPlayVsComputer = {},
                    onOpenLobby = {},
                    onOpenRulesetEditor = { editorOpens++ },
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

        // Rulesets live on the You tab inside the expandable Rulesets section
        composeRule.onNodeWithText(app.getString(R.string.nav_tab_you)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_rulesets_section").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Ordered cards: [0] Classic (active, copy icon), [1] pinned catalog-preset-only (copy icon), [2] saved custom (edit icon)
        val copyDesc = app.getString(R.string.home_copy_customize)
        composeRule.onAllNodesWithContentDescription(copyDesc)[1].performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, editorOpens)
        val selectedFromCatalog = vm.uiState.value.activeRuleset
        assertNotEquals(
            "Customizing a non-built-in catalog-only preset must assign a fresh UUID",
            catalogOnlyPreset.ruleset.id,
            selectedFromCatalog.id
        )
        assertEquals(catalogOnlyPreset.ruleset.name, selectedFromCatalog.name)

        // Clicking Edit on the saved custom ruleset preserves its original ID
        val editDesc = app.getString(R.string.action_edit)
        composeRule.onNodeWithContentDescription(editDesc).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(2, editorOpens)
        assertEquals(customId, vm.uiState.value.activeRuleset.id)
    }
}
