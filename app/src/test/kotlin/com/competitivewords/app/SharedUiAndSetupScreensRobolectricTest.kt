package com.competitivewords.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.ui.AppIcons
import com.competitivewords.app.ui.AppScreenTopBar
import com.competitivewords.app.ui.BackupExportPassphraseDialog
import com.competitivewords.app.ui.BackupRestorePassphraseDialog
import com.competitivewords.app.ui.BlankTilePickerDialog
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.DailyChallengeActionButton
import com.competitivewords.app.ui.FfaSameRoomState
import com.competitivewords.app.ui.FfaSameRoomTransport
import com.competitivewords.app.ui.FreeForAllSameRoomPanel
import com.competitivewords.app.ui.LocalAppResources
import com.competitivewords.app.ui.ModeSetupChipOption
import com.competitivewords.app.ui.ModeSetupChipRow
import com.competitivewords.app.ui.ModeSetupHeroCard
import com.competitivewords.app.ui.ModeSetupLocalMultiplayerTabs
import com.competitivewords.app.ui.ModeSetupSelectableOptionCard
import com.competitivewords.app.ui.MultiplayerMatchSyncBar
import com.competitivewords.app.ui.OnlineRoomSetupPanel
import com.competitivewords.app.ui.PassAndPlayHandoffOverlay
import com.competitivewords.app.ui.ThemeModeSetupPanel
import com.competitivewords.app.ui.formatStarRating
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Robolectric Compose UI tests covering the unified shared UI chrome, mode setup kit,
 * online/same-room multiplayer panels, passphrase backup dialogs, and Theme Mode setup invariants.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SharedUiAndSetupScreensRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun appScreenTopBar_and_passAndPlayHandoffOverlay_renderAndFireCallbacks() {
        val backClicked = AtomicBoolean(false)
        val readyClicked = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    Column {
                        AppScreenTopBar(
                            title = "Shifty Mode",
                            subtitle = "11x11 · Every 2 turns",
                            onBack = { backClicked.set(true) },
                            backTestTag = "test_top_bar_back"
                        )
                        PassAndPlayHandoffOverlay(
                            title = "Pass to Bob",
                            subtitle = "Tap ready to reveal your rack.",
                            readyButtonText = "I am Bob — Reveal Rack",
                            onReady = { readyClicked.set(true) },
                            badgeText = "Timer Paused: 42s",
                            coverTestTag = "test_handoff_cover",
                            readyButtonTestTag = "test_handoff_ready"
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Shifty Mode").assertIsDisplayed()
        composeRule.onNodeWithText("11x11 · Every 2 turns").assertIsDisplayed()
        composeRule.onNodeWithTag("test_top_bar_back").performClick()
        assertTrue(backClicked.get())

        composeRule.onNodeWithTag("test_handoff_cover").assertIsDisplayed()
        composeRule.onNodeWithText("Pass to Bob").assertIsDisplayed()
        composeRule.onNodeWithText("Timer Paused: 42s").assertIsDisplayed()
        composeRule.onNodeWithTag("test_handoff_ready").performClick()
        composeRule.waitForIdle()
        assertTrue(readyClicked.get())
    }

    @Test
    fun blankTilePickerDialog_selectsSymbolAndCancelsCleanly() {
        val chosen = AtomicReference<String?>(null)
        val dismissed = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    BlankTilePickerDialog(
                        symbols = listOf("A", "E", "Q", "Z"),
                        onSelect = { chosen.set(it) },
                        onDismiss = { dismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Q").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("Q", chosen.get())

        composeRule.onNodeWithText(context.getString(R.string.action_cancel)).performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed.get())
    }

    @Test
    fun multiplayerMatchSyncBar_showsSmsTransferActionsAndFiresCallbacks() {
        val importOpened = AtomicBoolean(false)
        val qrOpened = AtomicBoolean(false)
        val nfcOpened = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    MultiplayerMatchSyncBar(
                        connectionMode = ConnectionMode.SMS_MMS_RCS,
                        activeSeatName = "Alice",
                        isLocalTurn = true,
                        detailLabel = "Turn 5",
                        uhfBand = UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC,
                        onSetUhfBand = {},
                        onExportUhfBytes = { null },
                        onImportUhfBytes = { false },
                        onExportMessageTurn = { null },
                        onOpenImportDialog = { importOpened.set(true) },
                        onOpenQrDialog = { qrOpened.set(true) },
                        onOpenNfcDialog = { nfcOpened.set(true) },
                        tagPrefix = "gb"
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gb_mp_sync_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("gb_mp_share_turn_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("gb_mp_import_turn_btn").performClick()
        composeRule.onNodeWithTag("gb_mp_qr_btn").performClick()
        composeRule.onNodeWithTag("gb_mp_nfc_btn").performClick()
        composeRule.waitForIdle()

        assertTrue(importOpened.get())
        assertTrue(qrOpened.get())
        assertTrue(nfcOpened.get())
    }

    @Test
    fun modeSetupKit_switchesTabsSelectsOptionCardsAndUpdatesChips() {
        val selectedOption = AtomicReference("alpha")
        val isMultiplayerRef = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    var isMp by remember { mutableStateOf(false) }
                    var chipChoice by remember { mutableIntStateOf(1) }
                    var optionChoice by remember { mutableStateOf("alpha") }

                    Column {
                        ModeSetupHeroCard(
                            icon = AppIcons.SwapHoriz,
                            title = "Unified Mode",
                            subtitle = "Shared hero banner",
                            pillBadgeText = "BETA",
                            metaText = "2026-12-17"
                        )
                        ModeSetupLocalMultiplayerTabs(
                            isMultiplayer = isMp,
                            onSelectMultiplayer = {
                                isMp = it
                                isMultiplayerRef.set(it)
                            },
                            localTestTag = "kit_tab_local",
                            multiplayerTestTag = "kit_tab_mp",
                            rowTestTag = "kit_tab_row"
                        )
                        ModeSetupChipRow(
                            options = listOf(
                                ModeSetupChipOption(1, "One", "kit_chip_1"),
                                ModeSetupChipOption(2, "Two", "kit_chip_2")
                            ),
                            selected = chipChoice,
                            onSelect = { chipChoice = it }
                        )
                        ModeSetupSelectableOptionCard(
                            title = "Alpha Option",
                            description = "First mode option",
                            selected = optionChoice == "alpha",
                            onClick = {
                                optionChoice = "alpha"
                                selectedOption.set("alpha")
                            },
                            leadingIcon = Icons.Default.Star,
                            testTag = "kit_opt_alpha"
                        )
                        ModeSetupSelectableOptionCard(
                            title = "Beta Option",
                            description = "Second mode option",
                            selected = optionChoice == "beta",
                            onClick = {
                                optionChoice = "beta"
                                selectedOption.set("beta")
                            },
                            testTag = "kit_opt_beta"
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Unified Mode").assertIsDisplayed()
        composeRule.onNodeWithText("BETA").assertIsDisplayed()
        composeRule.onNodeWithText("2026-12-17").assertIsDisplayed()

        composeRule.onNodeWithTag("kit_tab_mp").performClick()
        composeRule.onNodeWithTag("kit_chip_2").performClick()
        composeRule.onNodeWithTag("kit_opt_beta").performClick()
        composeRule.waitForIdle()

        assertTrue(isMultiplayerRef.get())
        assertEquals("beta", selectedOption.get())
        composeRule.onNodeWithTag("kit_opt_beta").assertIsSelected()
    }

    @Test
    fun onlineRoomSetupPanel_handlesSignInHostJoinAndWaitingRoomStates() {
        val signInClicked = AtomicBoolean(false)
        val hostClicked = AtomicBoolean(false)
        val joinCodeClicked = AtomicBoolean(false)
        val joinOpenRoomId = AtomicReference<String?>(null)
        val startClicked = AtomicBoolean(false)
        val leaveClicked = AtomicBoolean(false)

        var authUid by mutableStateOf("")
        var activeRoom by mutableStateOf<MultiplayerRoomDoc?>(null)
        var joinCode by mutableStateOf("ABC")

        val openRoom = MultiplayerRoomDoc(
            id = "open-room-42",
            roomCode = "ZX99Q1",
            hostUid = "uid-other",
            hostName = "Dana",
            rulesetName = "Classic",
            maxPlayers = 4,
            members = listOf(RoomMemberEntry(uid = "uid-other", peerId = "p0", displayName = "Dana"))
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        OnlineRoomSetupPanel(
                            authenticatedUid = authUid,
                            onlineRoom = activeRoom,
                            openOnlineRooms = listOf(openRoom),
                            onlineStatus = "Sync ready",
                            onlineBusy = false,
                            onlineMaxPlayers = 3,
                            onSelectOnlineMaxPlayers = {},
                            joinCodeInput = joinCode,
                            onJoinCodeChange = { joinCode = it },
                            onRequestSignIn = { signInClicked.set(true) },
                            onHostOnline = { hostClicked.set(true) },
                            onJoinByCode = { joinCodeClicked.set(true) },
                            onJoinOpenRoom = { joinOpenRoomId.set(it) },
                            onStartOnlineMatch = { startClicked.set(true) },
                            onLeaveOnlineRoom = { leaveClicked.set(true) },
                            hostHeading = "Host Online Room",
                            noOpenRoomsText = "No open rooms",
                            tagPrefix = "ffa"
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Signed-out state: shows sign-in button & status banner
        composeRule.onNodeWithText("Sync ready").assertIsDisplayed()
        composeRule.onNodeWithTag("ffa_online_signin_btn").assertIsDisplayed().performClick()
        assertTrue(signInClicked.get())

        // 2. Signed-in lobby state: host, join-by-code (disabled until 6 chars), and open room list
        composeRule.runOnIdle { authUid = "uid-host" }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("ffa_join_code_btn").assertIsNotEnabled()
        composeRule.runOnIdle { joinCode = "ABCDEF" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ffa_join_code_btn").assertIsEnabled().performClick()
        assertTrue(joinCodeClicked.get())

        composeRule.onNodeWithTag("ffa_host_online_btn").performClick()
        assertTrue(hostClicked.get())

        composeRule.onNodeWithText("Dana · ZX99Q1").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText(context.getString(R.string.ffa_online_join_btn))[1].performClick()
        assertEquals("open-room-42", joinOpenRoomId.get())

        // 3. Waiting room as host: 1 member disables Start Match; 2 members enables Start Match
        val soloRoom = MultiplayerRoomDoc(
            id = "room-1",
            roomCode = "WXYZ12",
            hostUid = "uid-host",
            hostName = "Alice",
            rulesetName = "Free-for-All",
            maxPlayers = 4,
            members = listOf(RoomMemberEntry(uid = "uid-host", peerId = "p0", displayName = "Alice"))
        )
        composeRule.runOnIdle { activeRoom = soloRoom }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("ffa_online_waiting_card").assertIsDisplayed()
        composeRule.onNodeWithTag("ffa_start_online_btn").assertIsNotEnabled()

        composeRule.runOnIdle {
            activeRoom = soloRoom.copy(
                members = soloRoom.members + RoomMemberEntry(uid = "uid-bob", peerId = "p1", displayName = "Bob")
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("ffa_start_online_btn").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("ffa_leave_room_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(startClicked.get())
        assertTrue(leaveClicked.get())
    }

    @Test
    fun freeForAllSameRoomPanel_switchesTransportsAndRendersWaitingRoom() {
        val selectedTransport = AtomicReference(FfaSameRoomTransport.LAN_WIFI)
        var sameRoom by mutableStateOf(FfaSameRoomState(transport = FfaSameRoomTransport.LAN_WIFI))

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        FreeForAllSameRoomPanel(
                            sameRoom = sameRoom,
                            maxPlayers = 4,
                            onSelectMaxPlayers = {},
                            boardFormatSelector = { Text("Board Format Slot") },
                            onSelectTransport = {
                                selectedTransport.set(it)
                                sameRoom = sameRoom.copy(transport = it)
                            },
                            onToggleWebPin = {},
                            onRegenerateWebPin = {},
                            onStartLanHost = {},
                            onStartLanDiscover = {},
                            onConnectLanHost = { _, _ -> },
                            onStartLocalWebHost = {},
                            onStartNearbyHost = {},
                            onStartNearbyDiscover = {},
                            onJoinNearbyEndpoint = {},
                            onStartUsbHost = {},
                            onConnectUsbHost = {},
                            onStartMatch = {},
                            onLeaveRoom = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("ffa_sameroom_opt_local_web_host").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(FfaSameRoomTransport.LOCAL_WEB_HOST, selectedTransport.get())

        composeRule.onNodeWithTag("ffa_sameroom_opt_usb_direct").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(FfaSameRoomTransport.USB_DIRECT, selectedTransport.get())

        // Active waiting room shows waiting card, leave button, and disabled Start button with 1 player
        composeRule.runOnIdle {
            sameRoom = sameRoom.copy(
                isActive = true,
                isHost = true,
                hostAddressDisplay = "192.168.1.10:41927"
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ffa_sameroom_waiting_card").assertIsDisplayed()
        composeRule.onNodeWithTag("ffa_sameroom_leave_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("ffa_sameroom_start_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun dailyChallengeActionButton_and_formatStarRating_behaveCorrectly() {
        assertEquals("☆☆☆", formatStarRating(-2))
        assertEquals("☆☆☆", formatStarRating(0))
        assertEquals("★★☆", formatStarRating(2))
        assertEquals("★★★", formatStarRating(3))
        assertEquals("★★★", formatStarRating(9))

        val clicked = AtomicBoolean(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    DailyChallengeActionButton(
                        icon = Icons.Default.Star,
                        label = "Daily Puzzle ★★☆",
                        testTag = "test_daily_btn",
                        onClick = { clicked.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_daily_btn").assertIsDisplayed().performClick()
        assertTrue(clicked.get())
    }

    @Test
    fun backupPassphraseDialogs_validateConfirmationAndRestoreInput() {
        val exportedPassphrase = AtomicReference<String?>("UNSET")
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    BackupExportPassphraseDialog(
                        onContinue = { chars -> exportedPassphrase.set(chars?.concatToString()) },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val continueLabel = context.getString(R.string.backup_passphrase_continue)
        val optionalLabel = context.getString(R.string.backup_passphrase_optional_label)
        val confirmLabel = context.getString(R.string.backup_passphrase_confirm_label)

        // Blank passphrase allowed -> returns null
        composeRule.onNodeWithText(continueLabel).assertIsEnabled().performClick()
        assertNull(exportedPassphrase.get())

        // Non-blank passphrase without matching confirm disables Continue
        composeRule.onNodeWithText(optionalLabel).performTextInput("secret123")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(continueLabel).assertIsNotEnabled()

        // Mismatched confirm shows error and stays disabled
        composeRule.onNodeWithText(confirmLabel).performTextInput("wrong")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.backup_passphrase_mismatch)).assertIsDisplayed()
        composeRule.onNodeWithText(continueLabel).assertIsNotEnabled()
    }

    @Test
    fun backupRestorePassphraseDialog_disablesWhenBlankAndShowsWrongPassphraseError() {
        val restored = AtomicReference<String?>(null)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    BackupRestorePassphraseDialog(
                        wrongPassphrase = true,
                        onRestore = { restored.set(it.concatToString()) },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val importLabel = context.getString(R.string.backup_import_btn)
        composeRule.onNodeWithText(context.getString(R.string.backup_passphrase_wrong)).assertIsDisplayed()
        composeRule.onNodeWithText(importLabel).assertIsNotEnabled()

        composeRule.onNodeWithText(context.getString(R.string.backup_passphrase_label)).performTextInput("open-sesame")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(importLabel).assertIsEnabled().performClick()
        assertEquals("open-sesame", restored.get())
    }

    @Test
    fun themeModeSetupPanel_doesNotDuplicateModeDescription() {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ThemeModeSetupPanel(
                            selectedCategory = ThemeModeEngine.ThemeCategory.ANIMALS,
                            customThemes = emptyList(),
                            selectedCustomThemeId = null,
                            selectedRackSize = 7,
                            onSelectCategory = {},
                            onSelectCustomTheme = {},
                            onSaveCustomTheme = { _, _, _ -> },
                            onDeleteCustomTheme = {},
                            onSelectRackSize = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Category heading is displayed, and the mode description is NOT duplicated inside the panel
        composeRule.onNodeWithText(context.getString(R.string.theme_category_heading)).assertIsDisplayed()
        val repeatedDescNodes = composeRule
            .onAllNodesWithText(context.getString(R.string.special_mode_theme_desc))
            .fetchSemanticsNodes()
        assertEquals(
            "ThemeModeSetupPanel must not repeat special_mode_theme_desc (shown in parent hero/lobby)",
            0,
            repeatedDescNodes.size
        )
    }
}
