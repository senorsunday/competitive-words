package com.competitivewords.app.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemRarity
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.StartZone
import com.competitivewords.core.model.Tile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DialogsAndSharedPanelsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    private fun setAppContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                content()
            }
        }
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun createViewModel(): AppViewModel = AppViewModel(
        application = app,
        authenticatedUid = "",
        authenticatedDisplayName = "Tester",
        authenticatedEmail = null
    )

    private fun sampleItemSession() = ItemModeEngine.startSession(
        sessionId = "item-dialog-test",
        baseRuleset = Ruleset(id = "en-item", name = "Item 9x9", boardWidth = 9, boardHeight = 9),
        humanName = "Alice",
        botCount = 1,
        aiTier = 3,
        boardSize = 9,
        unlockedPool = ItemType.entries,
        rng = Random(42)
    )

    private fun sampleMatch(): MatchState {
        val ruleset = Ruleset(id = "sms-9x9", name = "SMS Test", boardWidth = 9, boardHeight = 9)
        return MatchState(
            matchId = "sms-1",
            ruleset = ruleset,
            seats = listOf(
                PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
                PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
            ),
            board = Board(9, 9, BoardTopology(), StartZone(4..4, 4..4), emptyMap()),
            racks = mapOf(0 to listOf(Tile(1, "A", 1)), 1 to listOf(Tile(2, "B", 3))),
            rackCounts = mapOf(0 to 1, 1 to 1),
            scores = mapOf(0 to 12, 1 to 8),
            activeSeatIndex = 0,
            turnNumber = 1,
            remainingBagCount = 50,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )
    }

    @Test
    fun quickPlayCustomizeDialog_and_summaryText_persistSelectionAndDismiss() {
        val vm = createViewModel()
        var summary = ""
        var dismissed = false

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                summary = quickPlaySummaryText(uiState = state, viewModel = vm)
                QuickPlayCustomizeDialog(
                    uiState = state,
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(summary.isNotBlank())
        composeRule.onNodeWithText(app.getString(R.string.quick_play_bots_count, 2)).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.quick_play_save_btn)).performClick()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertEquals(2, vm.uiState.value.quickPlaySettings.opponentCount)
    }

    @Test
    fun itemModeDialogs_menuTargetSplashAndRevealedBag_work() {
        val baseSession = sampleItemSession()
        val session = baseSession.copy(bagRevealedTurnsLeft = 2)
        val oppItem = ItemInstance(101, ItemType.WORD_STEALER)
        val selfItem = ItemInstance(102, ItemType.REVEAL_BAG)
        var step by mutableStateOf(0)
        var pickedItem: ItemInstance? = null
        var pickedTarget: ItemModeEngine.ItemTarget? = null
        var splashDismissed = false
        var bagClosed = false
        var raritiesChecked = false

        setAppContent {
            CompetitiveWordsTheme {
                if (!raritiesChecked) {
                    ItemRarity.entries.forEach { assertTrue(itemRarityLabel(it).isNotBlank()) }
                    ItemType.entries.forEach {
                        assertTrue(itemTypeDisplayName(it).isNotBlank())
                        assertTrue(itemTypeDescription(it).isNotBlank())
                    }
                    raritiesChecked = true
                }
                when (step) {
                    0 -> ItemMenuDialog(
                        items = listOf(oppItem, selfItem),
                        session = session,
                        canInteract = true,
                        onSelectItem = {
                            pickedItem = it
                            step = 1
                        },
                        onDismiss = {}
                    )
                    1 -> ItemTargetPickerDialog(
                        instance = oppItem,
                        session = session,
                        onConfirm = {
                            pickedTarget = it
                            step = 2
                        },
                        onDismiss = {}
                    )
                    2 -> ItemUsedSplashDialog(
                        event = ItemModeEngine.ItemEvent(
                            sequenceNumber = 1,
                            seatIndex = 0,
                            actorName = "Alice",
                            message = "Alice cursed Bot!",
                            itemType = ItemType.WORD_STEALER,
                            isItemActivation = true
                        ),
                        onDismiss = {
                            splashDismissed = true
                            step = 3
                        }
                    )
                    else -> RevealedTileBagDialog(
                        session = session,
                        onDismiss = { bagClosed = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Step 0: ItemMenuDialog
        composeRule.onNodeWithTag("item_menu_use_${ItemType.WORD_STEALER.id}").performClick()
        composeRule.waitForIdle()
        assertEquals(oppItem, pickedItem)

        // Step 1: ItemTargetPickerDialog picks opponent seat
        val oppName = session.seats.first { it.seatIndex != 0 }.displayName
        composeRule.onNodeWithText(oppName, substring = true).performClick()
        composeRule.waitForIdle()
        assertEquals(ItemModeEngine.ItemTarget.Seat(1), pickedTarget)

        // Step 2: ItemUsedSplashDialog manual dismiss
        composeRule.onNodeWithTag("item_used_splash_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("item_splash_dismiss_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(splashDismissed)

        // Step 3: RevealedTileBagDialog closes
        composeRule.onNodeWithText(app.getString(R.string.action_close)).performClick()
        composeRule.waitForIdle()
        assertTrue(bagClosed)
    }

    @Test
    fun messageTurnSendAndImportDialogs_copyAndValidateInput() {
        val match = sampleMatch()
        var showImport by mutableStateOf(false)
        var sentCount = 0
        var importedPayload: String? = null
        var importClosed = false

        setAppContent {
            CompetitiveWordsTheme {
                if (!showImport) {
                    MessageTurnSendDialog(
                        match = match,
                        turnCode = "",
                        smsBody = "CWT3:TEST_BODY",
                        boardTheme = BoardTheme.CLASSIC_IVORY,
                        tileTheme = TileTheme.CLASSIC_IVORY,
                        onDismiss = { showImport = true },
                        onSent = { sentCount++ }
                    )
                } else {
                    MessageTurnImportDialog(
                        onImport = { payload ->
                            if (payload.startsWith("CWT3:")) {
                                importedPayload = payload
                                true
                            } else {
                                false
                            }
                        },
                        onDismiss = { importClosed = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Copy button triggers onSent and dismisses Send dialog -> switches to Import dialog
        composeRule.onNodeWithTag("sms_turn_copy_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, sentCount)
        assertTrue(showImport)

        // Invalid input keeps dialog open and shows error
        composeRule.onNodeWithTag("sms_turn_import_input").performTextInput("INVALID")
        composeRule.onNodeWithTag("sms_turn_import_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertFalse(importClosed)
        composeRule.onNodeWithText(app.getString(R.string.sms_turn_import_error)).assertExists()

        // Valid input succeeds and closes dialog
        composeRule.onNodeWithTag("sms_turn_import_input").performTextReplacement("CWT3:VALID_PAYLOAD")
        composeRule.onNodeWithTag("sms_turn_import_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("CWT3:VALID_PAYLOAD", importedPayload)
        assertTrue(importClosed)
    }

    @Test
    fun firstTimeOnboardingDialog_stepsThroughAllThreePagesAndFinishes() {
        val vm = createViewModel()
        var dismissed = false

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                FirstTimeOnboardingDialog(
                    uiState = state,
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }
        composeRule.waitForIdle()

        // Step 0 -> Step 1
        composeRule.onNodeWithText(app.getString(R.string.onboarding_step1_title)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.onboarding_next_btn)).performClick()
        composeRule.waitForIdle()

        // Step 1 -> Step 2
        composeRule.onNodeWithText(app.getString(R.string.onboarding_step2_title)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.onboarding_next_btn)).performClick()
        composeRule.waitForIdle()

        // Step 2 -> Start Playing
        composeRule.onNodeWithText(app.getString(R.string.onboarding_step3_title)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.onboarding_start_btn)).performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun qrCodeCard_and_qrCodeDisplayDialog_renderValidAndOversizedPayloads() {
        var oversized by mutableStateOf(false)
        var scanClicked = false

        setAppContent {
            CompetitiveWordsTheme {
                Column {
                    QrCodeCard(
                        url = "https://192.168.1.50:8443/join",
                        caption = "Scan to join"
                    )
                    QrCodeDisplayDialog(
                        title = "Join QR",
                        subtitle = "Point camera here",
                        payload = if (oversized) "X".repeat(5000) else "CWJ2:SMALL_TEST",
                        onScanAnother = { scanClicked = true },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Scan to join").assertExists()
        composeRule.onNodeWithTag("qr_display_canvas").assertExists()

        // Switch to oversized payload -> shows error fallback
        oversized = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.qr_payload_too_large)).assertExists()
        assertFalse(scanClicked)
    }

    @Test
    fun shiftyShiftOptionsPanel_and_shiftyModeSetupScreen_enforceAtLeastOneModeAndLaunch() {
        val vm = createViewModel()
        var started = false
        var lastLine = true
        var lastRing = false
        var lastCenter = false

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                ShiftyModeSetupScreen(
                    uiState = state,
                    viewModel = vm,
                    onBack = {},
                    onStartShiftyMatch = { _, _, _, _, lines, rings, center ->
                        started = true
                        lastLine = lines
                        lastRing = rings
                        lastCenter = center
                    },
                    onOpenShiftyLobby = { _, _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        // Toggle rings on, then turn lines off -> rings stays on, center-only selectable
        composeRule.onNodeWithTag("shifty_setup_rings_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shifty_setup_ring_center").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shifty_setup_lines_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shifty_setup_start_btn").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(started)
        assertFalse(lastLine)
        assertTrue(lastRing)
        assertTrue(lastCenter)
    }

    @Test
    fun homeComponents_banners_modeLauncher_and_roomComponents_renderAndRespond() {
        var actionClicked = false
        var signInClicked = false
        var launcherClicked = false

        setAppContent {
            CompetitiveWordsTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HomeHeroBannerHeader(
                        displayName = "Alice",
                        activeRulesetName = "Classic 15×15",
                        tileTheme = TileTheme.CLASSIC_IVORY
                    )
                    HomeActionTile(
                        icon = Icons.Default.PlayArrow,
                        title = "Quick Match",
                        subtitle = "Play right now",
                        highContrast = true,
                        onClick = { actionClicked = true }
                    )
                    StatMetricTile(label = "Wins", value = "17")
                    HomeTipRow(icon = Icons.Default.PlayArrow, text = "Tap a tile to inspect")
                    GuestDisabledFeaturesCard(
                        onRequestSignIn = { signInClicked = true },
                        testTagPrefix = "test_guest"
                    )
                    EmptyStateBoardIllustration(
                        message = "No Matches Yet",
                        tileTheme = TileTheme.CLASSIC_IVORY
                    )
                    OnlineRoomErrorBanner(message = "Room temporarily unavailable")
                    OnlineRoomMemberRow(displayName = "Alice", isHost = true)
                    OnlineRoomMemberRow(displayName = "Bob", isHost = false)
                    ModeLauncherCard(
                        icon = Icons.Default.PlayArrow,
                        title = "Shifty Board",
                        subtitle = "Shifting rows and rings",
                        accentColor = MaterialTheme.colorScheme.primary,
                        onAccentColor = MaterialTheme.colorScheme.onPrimary,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        highContrast = false,
                        testTag = "test_mode_launcher",
                        onClick = { launcherClicked = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Quick Match").performScrollTo().performClick()
        composeRule.onNodeWithTag("test_guest_sign_in_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("test_mode_launcher").performScrollTo().performClick()
        composeRule.onNodeWithText("Room temporarily unavailable").assertExists()
        composeRule.onNodeWithText("No Matches Yet").assertExists()
        composeRule.onNodeWithText("17").assertExists()

        assertTrue(actionClicked)
        assertTrue(signInClicked)
        assertTrue(launcherClicked)
    }
}
