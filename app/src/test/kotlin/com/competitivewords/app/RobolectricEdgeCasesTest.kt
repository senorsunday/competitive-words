package com.competitivewords.app

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.firebase.CloudTurnNotificationManager
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.ui.GifExportOptionsDialog
import com.competitivewords.app.ui.LocalAppResources
import com.competitivewords.app.ui.ReplayGifExporter
import com.competitivewords.app.ui.ReplayGifExporter.GifExportOptions
import com.competitivewords.app.ui.ReplayGifExporter.GifHeatmapMode
import com.competitivewords.app.ui.ReplayGifExporter.GifHighlightMode
import com.competitivewords.app.ui.ReplayGifExporter.GifSizePreset
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Robolectric Android-runtime edge-case tests for full Bitmap/Canvas GIF rendering,
 * GIF Studio Compose dialog boundaries, and cloud turn notification edge cases.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RobolectricEdgeCasesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    @Test
    fun replayGifExporter_handlesNullBoardFastDelayPlayOnceHeatmapsAndUnsafeMatchId() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Null finalBoard returns null cleanly
        val noBoard = AppTestFixtures.sampleMatchHistoryEntry(matchId = "no-board", withFinalBoard = false)
        assertNull(ReplayGifExporter.generateReplayGifFile(context, noBoard))

        // Fast 300ms delay (previously crashed coerceIn(40, 30)) + loopForever=false (play once) + unsafe matchId
        val entry = AppTestFixtures.sampleMatchHistoryEntry(matchId = "../evil/match?id*", withFinalBoard = true)
        val fastPlayOnceFile = ReplayGifExporter.generateReplayGifFile(
            context = context,
            entry = entry,
            options = GifExportOptions(
                sizePreset = GifSizePreset.COMPACT,
                frameDelayMs = 300,
                endHoldMs = 800,
                heatmapMode = GifHeatmapMode.SCORING_HEAT,
                highlightMode = GifHighlightMode.FOCUS_PLAYER,
                focusSeatIndex = 99, // non-existent seat must not crash
                showOwnerBars = false,
                showScoreboard = false,
                showWordBanner = false,
                loopForever = false
            )
        )
        assertNotNull("300ms play-once compact heatmap GIF must render cleanly", fastPlayOnceFile)
        val file = fastPlayOnceFile!!
        assertTrue(file.exists())
        val expectedDir = File(context.cacheDir, "replays").canonicalFile
        assertTrue(
            "Sanitized output file must remain inside cacheDir/replays",
            file.canonicalPath.startsWith(expectedDir.path + File.separator)
        )
        assertTrue(file.name.endsWith("_heat.gif"))
        val bytes = file.readBytes()
        assertEquals("GIF89a", String(bytes.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), bytes.last())
        assertFalse(
            "loopForever=false must omit NETSCAPE2.0 so GIF plays once",
            containsSubarray(bytes, "NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        )

        // Activity recency wave + inverted clip range + looping enabled
        val waveFile = ReplayGifExporter.generateReplayGifFile(
            context = context,
            entry = AppTestFixtures.sampleMatchHistoryEntry(matchId = "wave-clip"),
            options = GifExportOptions(
                sizePreset = GifSizePreset.COMPACT,
                frameDelayMs = 1000,
                startPlayIndex = 10, // > maxIdx clamps cleanly
                endPlayIndex = 0,    // < start clamps to start
                heatmapMode = GifHeatmapMode.ACTIVITY_RECENCY,
                highlightMode = GifHighlightMode.ACTIVE_TURN_ONLY,
                loopForever = true
            )
        )
        assertNotNull(waveFile)
        assertTrue(waveFile!!.name.endsWith("_wave.gif"))
        val waveBytes = waveFile.readBytes()
        assertEquals("GIF89a", String(waveBytes.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), waveBytes.last())
    }

    @Test
    fun gifExportOptionsDialog_rendersZeroPlayEntryAndTogglesStudioControls() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val emptyPlaysEntry = AppTestFixtures.sampleMatchHistoryEntry(matchId = "zero-plays").copy(
            playTurnRecords = emptyList()
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    GifExportOptionsDialog(
                        entry = emptyPlaysEntry,
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Studio controls render without crashing on 0 play records and respond to taps
        composeRule.onNodeWithTag("gif_heatmap_scoring_heat").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("gif_highlight_focus_player").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("gif_size_compact").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("gif_studio_save_btn").assertExists()
        composeRule.onNodeWithTag("gif_studio_share_btn").assertExists()
        composeRule.waitForIdle()
    }

    @Test
    fun cloudTurnNotificationManager_handlesDisabledFlagActiveMatchAndFinishedRooms() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mgr = CloudTurnNotificationManager(context)
        mgr.reset()

        val activeRoom = MultiplayerRoomDoc(
            id = "room-edge-1",
            roomCode = "EDG001",
            hostUid = "uid-host",
            rulesetName = "Classic",
            status = RoomStatus.IN_PROGRESS,
            matchId = "match-edge-1",
            activeTurnUid = "uid-me",
            turnNumber = 2,
            members = listOf(
                RoomMemberEntry(uid = "uid-host", peerId = "p0", displayName = "Host"),
                RoomMemberEntry(uid = "uid-me", peerId = "p1", displayName = "Me")
            )
        )
        val finishedRoom = activeRoom.copy(id = "room-edge-fin", status = RoomStatus.FINISHED, turnNumber = 9)
        val opponentTurnRoom = activeRoom.copy(id = "room-edge-opp", activeTurnUid = "uid-host", turnNumber = 5)

        // Viewing active match advances watermark silently without crashing
        mgr.onMyRoomsUpdated(
            rooms = listOf(activeRoom, finishedRoom, opponentTurnRoom),
            myUid = "uid-me",
            activeViewingMatchId = "match-edge-1",
            notificationsEnabled = true
        )
        val prefs = context.getSharedPreferences("cloud_turn_notif_watermarks", Context.MODE_PRIVATE)
        assertEquals(2, prefs.getInt("turn_room-edge-1:match-edge-1", -1))

        // Notifications disabled still tracks newer turn watermark cleanly
        mgr.onMyRoomsUpdated(
            rooms = listOf(activeRoom.copy(turnNumber = 3)),
            myUid = "uid-me",
            activeViewingMatchId = null,
            notificationsEnabled = false
        )
        assertEquals(3, prefs.getInt("turn_room-edge-1:match-edge-1", -1))

        // Background poll with empty room list is a safe no-op
        mgr.onBackgroundRoomsFetched(emptyList(), myUid = "uid-me", notificationsEnabled = true)
        assertEquals(3, prefs.getInt("turn_room-edge-1:match-edge-1", -1))
    }
}
