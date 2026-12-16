package com.competitivewords.app

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.firebase.CloudTurnNotificationManager
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.ui.AdaptiveScreenContainer
import com.competitivewords.app.ui.AdaptiveWidthClass
import com.competitivewords.app.ui.AppUiState
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.GrowingBoardFinishedCard
import com.competitivewords.app.ui.LocalAppResources
import com.competitivewords.app.ui.MatchSyncStatusPill
import com.competitivewords.app.ui.classifyWidth
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerProfile
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Robolectric Compose UI and notification watermark tests covering critical multiplayer,
 * adaptive layout, and Growing Board user journeys.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UiCriticalJourneysRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testUiState(
        connectionMode: ConnectionMode = ConnectionMode.FIREBASE_CLOUD,
        roomCode: String? = "ABCD12",
        activeLanHostDisplay: String = ""
    ): AppUiState {
        val ruleset = Ruleset.classic()
        return AppUiState(
            profile = PlayerProfile(
                displayName = "Tester",
                avatarColorHex = 0xFF1565C0L,
                publicKeyHex = "pk-test-local",
                privateKeyHex = "sk-test-local"
            ),
            savedRulesets = listOf(ruleset),
            activeRuleset = ruleset,
            installedLexicons = emptyList(),
            connectionMode = connectionMode,
            roomCode = roomCode,
            activeFirebaseRoom = if (connectionMode == ConnectionMode.FIREBASE_CLOUD && roomCode != null) {
                MultiplayerRoomDoc(id = "room-1", roomCode = roomCode, hostUid = "uid-1")
            } else null,
            activeLanHostDisplay = activeLanHostDisplay
        )
    }

    @Test
    fun matchSyncStatusPill_displaysModeAndTriggersChangeSyncCallback() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val switchClicked = AtomicBoolean(false)
        val uiState = testUiState(connectionMode = ConnectionMode.FIREBASE_CLOUD, roomCode = "CLOUD9")

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    MatchSyncStatusPill(
                        uiState = uiState,
                        isDisconnected = false,
                        onChangeSyncClick = { switchClicked.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("match_sync_status_pill").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, context.getString(R.string.sync_status_connected)))
        // The pill shows the cloud mode and its room code, not another mode's label.
        composeRule.onNodeWithTag("match_sync_status_text")
            .assertTextContains(context.getString(R.string.conn_firebase_online), substring = true)
            .assertTextContains("CLOUD9", substring = true)
        composeRule.onNodeWithTag("match_sync_status_switch_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Clicking Change Sync button in status pill must fire callback", switchClicked.get())
    }

    @Test
    fun matchSyncStatusPill_disconnectedLanStateShowsHostAddress() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uiState = testUiState(
            connectionMode = ConnectionMode.LAN_WIFI,
            roomCode = null,
            activeLanHostDisplay = "192.168.1.42:41927"
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    MatchSyncStatusPill(
                        uiState = uiState,
                        isDisconnected = true,
                        onChangeSyncClick = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("match_sync_status_pill").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, context.getString(R.string.sync_status_disconnected)))
        composeRule.onNodeWithTag("match_sync_status_text").assertTextContains("192.168.1.42:41927", substring = true)
        composeRule.onNodeWithTag("match_sync_status_switch_btn").assertIsDisplayed()
    }

    @Test
    fun adaptiveScreenContainer_switchesBetweenCompactAndTwoPaneMetrics() {
        assertEquals(AdaptiveWidthClass.COMPACT, classifyWidth(360.dp))
        assertEquals(AdaptiveWidthClass.MEDIUM, classifyWidth(700.dp))
        assertEquals(AdaptiveWidthClass.EXPANDED, classifyWidth(1024.dp))

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.requiredSize(width = 900.dp, height = 600.dp)) {
                    AdaptiveScreenContainer { metrics ->
                        Text(
                            text = if (metrics.useTwoPaneLayout) "TWO_PANE:${metrics.widthClass.name}" else "SINGLE",
                            modifier = Modifier.testTag("adaptive_probe")
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("adaptive_probe")
            .assertExists()
            .assertTextContains("TWO_PANE:EXPANDED")
    }

    @Test
    fun growingBoardFinishedCard_rendersAndInvokesReplayAndPlayAgainActions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val replayClicked = AtomicBoolean(false)
        val exportClicked = AtomicBoolean(false)
        val playAgainClicked = AtomicBoolean(false)

        val session = GrowingBoardEngine.startSession(
            sessionId = "gb-test-1",
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN)),
            showAllRacks = false,
            hardModeDecay = false
        ).copy(isFinished = true, scores = mapOf(0 to 145))

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    GrowingBoardFinishedCard(
                        session = session,
                        onWatchReplay = { replayClicked.set(true) },
                        onExportReplay = { exportClicked.set(true) },
                        onPlayAgain = { playAgainClicked.set(true) },
                        onChangeMode = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gb_finished_card").assertIsDisplayed()
        composeRule.onNodeWithTag("gb_watch_replay_btn").performClick()
        composeRule.onNodeWithTag("gb_export_replay_btn").performClick()
        composeRule.onNodeWithTag("gb_play_again_btn").performClick()
        composeRule.waitForIdle()

        assertTrue(replayClicked.get())
        assertTrue(exportClicked.get())
        assertTrue(playAgainClicked.get())
    }

    @Test
    fun cloudTurnNotificationManager_persistsWatermarksAcrossForegroundAndBackgroundPolls() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mgr1 = CloudTurnNotificationManager(context)
        mgr1.reset()

        val roomTurn3 = MultiplayerRoomDoc(
            id = "room-wm-1",
            roomCode = "WM9901",
            hostUid = "uid-host",
            rulesetName = "Classic",
            status = RoomStatus.IN_PROGRESS,
            matchId = "match-wm-1",
            activeTurnUid = "uid-me",
            turnNumber = 3,
            members = listOf(
                RoomMemberEntry(uid = "uid-host", peerId = "peer-host", displayName = "Host"),
                RoomMemberEntry(uid = "uid-me", peerId = "peer-me", displayName = "Me")
            )
        )

        // Foreground initial snapshot records watermark = 3 in SharedPreferences
        mgr1.onMyRoomsUpdated(
            rooms = listOf(roomTurn3),
            myUid = "uid-me",
            activeViewingMatchId = null,
            notificationsEnabled = true
        )

        val prefs = context.getSharedPreferences("cloud_turn_notif_watermarks", Context.MODE_PRIVATE)
        assertEquals(3, prefs.getInt("turn_room-wm-1:match-wm-1", -1))

        // Background WorkManager instance reads the same watermark: replaying turn 3 posts nothing,
        // and only the newer turn 4 posts a notification.
        org.robolectric.Shadows.shadowOf(context.applicationContext as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val shadowNm = org.robolectric.Shadows.shadowOf(
            context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        )
        val mgr2 = CloudTurnNotificationManager(context)
        mgr2.onBackgroundRoomsFetched(
            rooms = listOf(roomTurn3),
            myUid = "uid-me",
            notificationsEnabled = true
        )
        assertEquals("A turn already recorded must not notify again", 0, shadowNm.allNotifications.size)
        mgr2.onBackgroundRoomsFetched(
            rooms = listOf(roomTurn3.copy(turnNumber = 4)),
            myUid = "uid-me",
            notificationsEnabled = true
        )
        assertEquals(1, shadowNm.allNotifications.size)
        assertEquals(4, prefs.getInt("turn_room-wm-1:match-wm-1", -1))

        // Reset clears persisted watermarks cleanly on sign-out
        mgr2.reset()
        assertFalse(prefs.contains("turn_room-wm-1:match-wm-1"))
    }
}
