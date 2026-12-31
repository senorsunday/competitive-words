package com.competitivewords.app.ui

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.AppTestFixtures
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every button, chip and tab on the app's screens must show its whole label: on a narrow phone, in all of
 * the app's languages. [ExportDialogLabelsRobolectricTest] does the same for the export dialogs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = NARROW_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // measures text with the app's real fonts
class ButtonLabelsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    /** One screen in one state. [open] taps these first, so sections that start closed are checked too. */
    private class Shown(
        val name: String,
        val minLabels: Int,
        val open: List<String> = emptyList(),
        val content: @Composable () -> Unit
    )

    private fun settleFrames() {
        composeRule.mainClock.advanceTimeBy(500L)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out waiting for $what", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    /** At larger text sizes ([wholeWords] false) a long word may need two lines even at full width. */
    private fun assertLabelsShowInFull(screens: List<Shown>, wholeWords: Boolean = true) {
        val languages = AppLocalization.SUPPORTED_LANGUAGE_CODES
        assertEquals(14, languages.size)
        var shown by mutableStateOf(screens.first())
        var language by mutableStateOf(languages.first())
        composeRule.mainClock.autoAdvance = false // some screens animate for as long as they are open
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides AppLocalization.localizedResourcesFor(app, language)) {
                CompetitiveWordsTheme {
                    key(shown.name) { Surface { shown.content() } }
                }
            }
        }
        val problems = mutableListOf<String>()
        screens.forEach { screen ->
            composeRule.runOnUiThread { shown = screen }
            settleFrames()
            screen.open.forEach { tag ->
                composeRule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
                settleFrames()
            }
            languages.forEach { code ->
                composeRule.runOnUiThread { language = code }
                settleFrames()
                val layouts = composeRule.labelLayouts()
                if (layouts.size < screen.minLabels) problems += "${screen.name} $code: only ${layouts.size} labels"
                layouts.forEach { layout ->
                    val label = "${screen.name} $code: ${layout.layoutInput.text}"
                    if (layout.isCutOff()) problems += "cut off, $label ${layout.measures()}"
                    if (wholeWords && layout.splitsAWord()) problems += "split word, $label"
                }
            }
        }
        assertEquals("Labels that don't show in full", emptyList<String>(), problems.distinct())
    }

    @Composable
    private fun Scrolling(content: @Composable () -> Unit) {
        Column(Modifier.verticalScroll(rememberScrollState())) { content() }
    }

    private fun lobby(vm: AppViewModel, variant: LobbyGameVariant, mode: ConnectionMode, vararg open: String) =
        Shown("Lobby $variant $mode", minLabels = 12, open = open.toList()) {
            val state by vm.uiState.collectAsState()
            LobbyScreen(
                uiState = state.copy(lobbyGameVariant = variant, connectionMode = mode),
                viewModel = vm,
                onBack = {},
                onMatchStarted = {}
            )
        }

    private fun lobbies(): List<Shown> {
        val vm = AppViewModel(app)
        return listOf(
            lobby(vm, LobbyGameVariant.STANDARD, ConnectionMode.PASS_AND_PLAY, "lobby_in_dev_modes_toggle", "lobby_other_ways_section"),
            lobby(vm, LobbyGameVariant.SHIFTY, ConnectionMode.UHF_RADIO),
            lobby(vm, LobbyGameVariant.GROWING_BOARD, ConnectionMode.INTERNET_WEBRTC),
            lobby(vm, LobbyGameVariant.FREE_FOR_ALL, ConnectionMode.LAN_WIFI),
            lobby(vm, LobbyGameVariant.TERRITORY, ConnectionMode.PASS_AND_PLAY)
        )
    }

    @Test
    fun lobby_showsEveryLabelInFull() = assertLabelsShowInFull(lobbies())

    @Test
    @Config(fontScale = 2f)
    fun lobby_showsEveryLabelInFull_atDoubleTextSize() = assertLabelsShowInFull(lobbies(), wholeWords = false)

    @Test
    fun homeAndSetupScreens_showEveryLabelInFull() {
        val vm = AppViewModel(app)
        vm.completeOnboarding()
        assertLabelsShowInFull(
            listOf(
                Shown("Home", 1) {
                    val state by vm.uiState.collectAsState()
                    HomeScreen(
                        uiState = state, viewModel = vm, onStartQuickPlay = {}, onQuickPlayVsComputer = {}, onOpenLobby = {},
                        onOpenRulesetEditor = {}, onResumeMatch = {}, onOpenHistory = {}, onOpenAchievements = {}, onOpenStats = {},
                        onOpenWordLookup = {}, onOpenPractice = {}, onOpenGuide = {}, onOpenDuplicate = {},
                        onOpenFinishedMatch = {}, onOpenLexicons = {}, onOpenSettings = {}
                    )
                },
                Shown("Computer skill", 4) { NewGameSkillPicker(aiTier = 5, onSelectLevel = {}) },
                Shown("Free for All setup", 6) {
                    val state by vm.uiState.collectAsState()
                    FreeForAllScreen(viewModel = vm, uiState = state, onBack = {})
                },
                Shown("Growing Board setup", 6) {
                    val state by vm.uiState.collectAsState()
                    GrowingBoardScreen(viewModel = vm, uiState = state, onBack = {})
                },
                Shown("Item Mode setup", 4) {
                    val state by vm.uiState.collectAsState()
                    ItemModeScreen(viewModel = vm, uiState = state, onBack = {})
                },
                Shown("Shifty Mode setup", 6) {
                    val state by vm.uiState.collectAsState()
                    ShiftyModeSetupScreen(
                        uiState = state, viewModel = vm, onBack = {},
                        onStartShiftyMatch = { _, _, _, _, _, _, _ -> },
                        onOpenShiftyLobby = { _, _, _, _, _ -> }
                    )
                },
                Shown("In-development modes setup", 3) {
                    val state by vm.uiState.collectAsState()
                    SpecialModesScreen(
                        uiState = state.copy(selectedSpecialModeSetupKind = SpecialModeKind.THEME_MODE),
                        viewModel = vm,
                        onBack = {}
                    )
                },
                Shown("Rules editor", 2) {
                    val state by vm.uiState.collectAsState()
                    RulesetEditorScreen(uiState = state, viewModel = vm, onBack = {}, onProceedToLobby = {})
                }
            )
        )
    }

    @Test
    fun toolsAndSettingsScreens_showEveryLabelInFull() {
        val vm = AppViewModel(app)
        val onlySwitches = setOf(SettingsCategory.GAMEPLAY, SettingsCategory.SOUND, SettingsCategory.ABOUT)
        fun settings(category: SettingsCategory) = Shown("Settings $category", if (category in onlySwitches) 0 else 1) {
            val state by vm.uiState.collectAsState()
            ProfileAndSettingsScreen(uiState = state, viewModel = vm, onOpenLexicons = {}, initialCategory = category, onBack = {})
        }
        assertLabelsShowInFull(
            SettingsCategory.entries.map { settings(it) } + listOf(
                Shown("Achievements", 4) {
                    val state by vm.uiState.collectAsState()
                    AchievementsScreen(uiState = state, onBack = {})
                },
                Shown("Statistics", 0) {
                    val state by vm.uiState.collectAsState()
                    StatsAnalyticsScreen(uiState = state, onBack = {})
                },
                Shown("Practice", 2) {
                    val state by vm.uiState.collectAsState()
                    PracticeToolsScreen(uiState = state, viewModel = vm, onBack = {})
                },
                Shown("Word lookup", 2) {
                    val state by vm.uiState.collectAsState()
                    WordLookupScreen(uiState = state, viewModel = vm, onDrillWord = {}, onBack = {})
                }
            )
        )
    }

    private fun afterGames(): List<Shown> {
        val rules = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9)
        val freeForAll = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa-labels", baseRuleset = rules, humanPlayers = listOf("p1" to "Alice", "p2" to "Bob"),
            growingBoard = false, boardSizeOverride = 9
        ).copy(isFinished = true)
        val growing = GrowingBoardEngine.startSession(
            sessionId = "gb-labels", mode = GrowingBoardMode.COMPETITIVE, baseRuleset = Ruleset.classic(),
            seats = AppTestFixtures.twoHumanSeats("Alice", "Bob"), showAllRacks = false, hardModeDecay = false
        ).copy(isFinished = true)
        val item = ItemModeEngine.startMultiplayerSession(
            sessionId = "item-labels", baseRuleset = rules, seats = AppTestFixtures.twoHumanSeats("Alice", "Bob"),
            unlockedPool = ItemUnlockProgress().unlockedItems(), playerItemUsageCounts = emptyMap()
        ).copy(isFinished = true)
        val match = AppTestFixtures.sampleMatchState()
        return listOf(
            Shown("Free for All finished", 6) {
                Scrolling {
                    FreeForAllFinishedCard(
                        session = freeForAll, onWatchReplay = {}, onExportReplay = {}, onPlayAgain = {}, onChangeSetup = {}, onBackToLobby = {}
                    )
                }
            },
            Shown("Growing Board finished", 6) {
                Scrolling {
                    GrowingBoardFinishedCard(
                        session = growing, onWatchReplay = {}, onExportReplay = {}, onPlayAgain = {}, onChangeMode = {}, onBackToLobby = {}
                    )
                }
            },
            Shown("Item Mode finished", 6) {
                Scrolling {
                    ItemModeFinishedCard(
                        session = item, onShowScoreBreakdown = {}, onWatchReplay = {}, onExportReplay = {},
                        onPlayAgain = {}, onChangeSetup = {}, onBackToLobby = {}
                    )
                }
            },
            Shown("Match summary", 9) {
                MatchSummaryDialog(
                    match = match.copy(status = MatchStatus.FINISHED), canRematch = true, canReplaySameTiles = true, onReplaySameTiles = {},
                    onRematch = {}, onInspectBoard = {}, onShowScoreBreakdown = {}, onBackToLobby = {}, onExitToHome = {}
                )
            },
            Shown("Tile bag and history", 4) { BagAndHistoryDialog(match = match, viewerSeatIndex = 0, onDismiss = {}) }
        )
    }

    private fun sharedPanels(): List<Shown> {
        val sameRoom = FfaSameRoomState(transport = FfaSameRoomTransport.LAN_WIFI)
        fun sameRoomPanel(name: String, state: FfaSameRoomState) = Shown(name, 6) {
            Scrolling {
                FreeForAllSameRoomPanel(
                    sameRoom = state, maxPlayers = 4, onSelectMaxPlayers = {}, boardFormatSelector = {}, onSelectTransport = {},
                    onToggleWebPin = {}, onRegenerateWebPin = {}, onStartLanHost = {}, onStartLanDiscover = {},
                    onConnectLanHost = { _, _ -> }, onStartLocalWebHost = {}, onStartNearbyHost = {}, onStartNearbyDiscover = {},
                    onJoinNearbyEndpoint = {}, onStartUsbHost = {}, onConnectUsbHost = {}, onStartMatch = {}, onLeaveRoom = {}
                )
            }
        }
        val room = MultiplayerRoomDoc(
            id = "room", roomCode = "ZX99Q1", hostUid = "me", hostName = "Alice", rulesetName = "Classic", maxPlayers = 4,
            members = listOf(RoomMemberEntry("me", "p0", "Alice"), RoomMemberEntry("other", "p1", "Bob"))
        )
        return listOf(
            sameRoomPanel("Same room, home Wi-Fi", sameRoom),
            sameRoomPanel("Same room, nearby", sameRoom.copy(transport = FfaSameRoomTransport.NEARBY_OFFLINE)),
            Shown("Online room", 2) {
                Scrolling {
                    OnlineRoomSetupPanel(
                        authenticatedUid = "me", onlineRoom = room, openOnlineRooms = emptyList(), onlineStatus = null, onlineBusy = false,
                        onlineMaxPlayers = 4, onSelectOnlineMaxPlayers = {}, joinCodeInput = "", onJoinCodeChange = {}, onRequestSignIn = {},
                        onHostOnline = {}, onJoinByCode = {}, onJoinOpenRoom = {}, onStartOnlineMatch = {}, onLeaveOnlineRoom = {},
                        hostHeading = "", noOpenRoomsText = "", tagPrefix = "labels"
                    )
                }
            },
            Shown("NFC", 1) {
                NfcJoinAndHandoffDialog(
                    title = "NFC", outboundPayloadText = "CWJ2:test", outboundDeepLinkUri = "competitivewords://join?d=test",
                    onPayloadReceived = { true }, onDismiss = {}
                )
            },
            Shown("Custom theme", 4) {
                CustomThemeDictionaryDialog(initialDictionary = null, rackSize = 7, onSave = { _, _, _ -> }, onDismiss = {})
            },
            Shown("Privacy policy", 3) { PrivacyPolicyDialog(onDismiss = {}) },
            Shown("Board controls", 2) {
                BoardControlsBar(
                    scale = 2f, showZoomControls = true, isZoomedOrPanned = true, onZoomIn = {}, onZoomOut = {}, onResetZoom = {},
                    onFocusLastPlay = {}, onShuffleRack = {}, rackSortLabel = AppLocalization.rackSortLabel(LocalAppResources.current, RackSortMode.VOWELS_FIRST),
                    onCycleRackSort = {}, cursorAxis = Axis.HORIZONTAL, onToggleDirection = {}
                )
            }
        )
    }

    @Test
    fun finishedGamesAndDialogs_showEveryLabelInFull() = assertLabelsShowInFull(afterGames() + sharedPanels())

    @Test
    @Config(fontScale = 2f)
    fun finishedGamesAndDialogs_showEveryLabelInFull_atDoubleTextSize() =
        assertLabelsShowInFull(afterGames() + sharedPanels(), wholeWords = false)

    @Test
    fun gamesInProgress_showEveryLabelInFull() {
        fun newGame(start: AppViewModel.() -> Unit, ready: AppUiState.() -> Boolean): AppViewModel {
            val vm = AppViewModel(app)
            vm.start()
            waitFor("a game") { vm.uiState.value.ready() }
            return vm
        }
        val match = newGame({ startLocalMatch(Ruleset(id = "labels", name = "Labels", boardWidth = 9, boardHeight = 9)) }) { activeMatch != null }
        val freeForAll = newGame({ startFreeForAllSession(botCount = 1); setFreeForAllPaused(true) }) { freeForAllSession != null && !freeForAllBusy }
        val growing = newGame({ startGrowingBoardSession(GrowingBoardMode.SOLO, playerCount = 1) }) { growingBoardSession != null }
        val item = newGame({ startItemModeSession() }) { itemModeSession != null && !itemModeBusy }
        val coop = newGame({ startSpecialMode(SpecialModeKind.COOP_CROSSWORD) }) { specialModeSession != null && !specialModeBusy }
        val theme = newGame({ startSpecialMode(SpecialModeKind.THEME_MODE) }) { specialModeSession != null && !specialModeBusy }
        val solo = newGame({
            loadDailyPuzzle(); loadDailyBridge(); loadDailyBoardClear(); startClearBagSolitaire(); startSpeedBlitz(); startDuplicateMatch()
        }) {
            dailyPuzzle != null && dailyBridgeSession != null && boardClearSession != null && clearBagSession != null &&
                speedBlitzSession != null && duplicateSession != null
        }

        fun game(name: String, vm: AppViewModel, minLabels: Int, content: @Composable (AppUiState) -> Unit) = Shown(name, minLabels) {
            val state by vm.uiState.collectAsState()
            content(state)
        }
        assertLabelsShowInFull(
            listOf(
                game("Match", match, 1) { MatchScreen(uiState = it, viewModel = match, onExitToHome = {}) },
                game("Free for All", freeForAll, 1) { FreeForAllScreen(viewModel = freeForAll, uiState = it, onBack = {}) },
                game("Growing Board", growing, 1) { GrowingBoardScreen(viewModel = growing, uiState = it, onBack = {}) },
                game("Item Mode", item, 1) { ItemModeScreen(viewModel = item, uiState = it, onBack = {}) },
                game("Co-op Crossword", coop, 4) { SpecialModesScreen(uiState = it, viewModel = coop, onBack = {}) },
                game("Theme Mode", theme, 5) { SpecialModesScreen(uiState = it, viewModel = theme, onBack = {}) },
                game("Daily Puzzle", solo, 2) { DailyPuzzleScreen(uiState = it, viewModel = solo, onBack = {}) },
                game("Daily Bridge", solo, 3) { DailyBridgeScreen(uiState = it, viewModel = solo, onBack = {}) },
                game("Board Clear", solo, 3) { DailyBoardClearScreen(uiState = it, viewModel = solo, onBack = {}) },
                game("Clear the Bag", solo, 3) { ClearBagSolitaireScreen(uiState = it, viewModel = solo, onBack = {}) },
                game("Speed Blitz", solo, 3) { SpeedBlitzScreen(uiState = it, viewModel = solo, onBack = {}) },
                game("Duplicate", solo, 2) { DuplicateModeScreen(uiState = it, viewModel = solo, onBack = {}) }
            )
        )
    }

    /** A row asks its chips how tall they would be, and a chip with its own `leadingIcon` answers far too much. */
    @Test
    fun chipsWithIcons_stayAsLowAsTheirLabels() {
        val vm = AppViewModel(app)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                CompetitiveWordsTheme {
                    val state by vm.uiState.collectAsState()
                    LobbyScreen(uiState = state, viewModel = vm, onBack = {}, onMatchStarted = {})
                }
            }
        }
        settleFrames()
        val shifty = composeRule.onNodeWithTag("lobby_variant_shifty").getUnclippedBoundsInRoot()
        val item = composeRule.onNodeWithTag("lobby_variant_item").getUnclippedBoundsInRoot()
        assertEquals("Two short labels share a row", shifty.top, item.top)
        assertTrue("${shifty.bottom - shifty.top} for one line", shifty.bottom - shifty.top <= 60.dp)
    }

    @Test
    fun threeButtons_becomeTwoAndOne_whenTheirLabelsDontFitInOneRow() {
        composeRule.setContent {
            CompetitiveWordsTheme {
                Column(Modifier.width(300.dp)) {
                    SideBySideOrStacked {
                        listOf("Undo", "Swap", "Play").forEach { Button({}, Modifier.testTag(it)) { FullButtonLabel(it) } }
                    }
                    SideBySideOrStacked {
                        listOf("Retrieve", "Exchange", "Continue").forEach { Button({}, Modifier.testTag(it)) { FullButtonLabel(it) } }
                    }
                }
            }
        }
        fun bounds(tag: String) = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertEquals("Short labels share one row", bounds("Undo").top, bounds("Play").top)
        assertEquals("Two share the first row", bounds("Retrieve").top, bounds("Exchange").top)
        assertTrue("The third goes below", bounds("Continue").top > bounds("Retrieve").bottom)
        assertEquals("and is as wide as both", bounds("Retrieve").left, bounds("Continue").left)
        assertEquals(bounds("Exchange").right, bounds("Continue").right)
    }

    @Test
    fun mainButton_goesBelowTheOthers_whenAWordOfItDoesntFitBeside() {
        composeRule.setContent {
            CompetitiveWordsTheme {
                Column(Modifier.width(240.dp)) {
                    listOf("Play", "Zusammenfassung").forEach { label ->
                        MainButtonRow(otherButtons = { Row(Modifier.testTag("others $label").size(120.dp, 48.dp)) {} }) {
                            Button({}, Modifier.testTag(label)) { FullButtonLabel(label) }
                        }
                    }
                }
            }
        }
        fun bounds(tag: String) = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("Play").left > bounds("others Play").right)
        assertEquals(240.dp, bounds("Play").right)
        assertTrue(bounds("Zusammenfassung").top > bounds("others Zusammenfassung").bottom)
        assertEquals(0.dp, bounds("Zusammenfassung").left)
    }
}
