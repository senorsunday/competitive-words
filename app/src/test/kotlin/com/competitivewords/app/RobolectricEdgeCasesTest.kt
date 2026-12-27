package com.competitivewords.app

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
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
        // 300 ms steps are 30 cs per frame; the last frame holds for the 800 ms end hold.
        val fast = parseGifStructure(bytes)
        assertFalse(fast.loops)
        assertTrue("Replay should have several frames, got ${fast.frameCount}", fast.frameCount >= 2)
        assertEquals(fast.frameCount, fast.delaysCs.size)
        assertTrue("Step frames must use the requested 300 ms delay: ${fast.delaysCs}", fast.delaysCs.dropLast(1).all { it == 30 })
        assertEquals(80, fast.delaysCs.last())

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
        val wave = parseGifStructure(waveBytes)
        assertEquals("An inverted clip range collapses to the final frame only", 1, wave.frameCount)
        // A single frame has nothing to loop, so the encoder leaves out the loop extension.
        assertFalse(wave.loops)

        // A multi-frame export with looping on must carry the NETSCAPE2.0 loop extension.
        val loopFile = ReplayGifExporter.generateReplayGifFile(
            context = context,
            entry = AppTestFixtures.sampleMatchHistoryEntry(matchId = "loop-all"),
            options = GifExportOptions(
                sizePreset = GifSizePreset.COMPACT,
                frameDelayMs = 300,
                loopForever = true
            )
        )
        assertNotNull(loopFile)
        val looping = parseGifStructure(loopFile!!.readBytes())
        assertTrue("Replay should have several frames, got ${looping.frameCount}", looping.frameCount >= 2)
        assertTrue("loopForever=true must include the NETSCAPE2.0 loop extension", looping.loops)
    }

    /** Walks GIF blocks: image frame count, per-frame delays (centiseconds), and whether NETSCAPE2.0 looping is present. */
    private data class GifStructure(val frameCount: Int, val delaysCs: List<Int>, val loops: Boolean)

    private fun parseGifStructure(b: ByteArray): GifStructure {
        fun u8(at: Int) = b[at].toInt() and 0xFF
        var i = 6 + 7 // header + logical screen descriptor
        val screenPacked = u8(10)
        if (screenPacked and 0x80 != 0) i += 3 * (1 shl ((screenPacked and 7) + 1))
        var frames = 0
        val delays = mutableListOf<Int>()
        var loops = false
        fun skipSubBlocks() {
            while (true) {
                val n = u8(i)
                i++
                if (n == 0) return
                i += n
            }
        }
        while (i < b.size) {
            when (u8(i)) {
                0x21 -> {
                    val label = u8(i + 1)
                    i += 2
                    when (label) {
                        0xF9 -> {
                            delays += u8(i + 2) or (u8(i + 3) shl 8)
                            i += 1 + u8(i)
                            skipSubBlocks()
                        }
                        0xFF -> {
                            val size = u8(i)
                            if (String(b, i + 1, minOf(size, 11), Charsets.US_ASCII) == "NETSCAPE2.0") loops = true
                            i += 1 + size
                            skipSubBlocks()
                        }
                        else -> skipSubBlocks()
                    }
                }
                0x2C -> {
                    frames++
                    val packed = u8(i + 9)
                    i += 10
                    if (packed and 0x80 != 0) i += 3 * (1 shl ((packed and 7) + 1))
                    i++ // LZW minimum code size
                    skipSubBlocks()
                }
                0x3B -> return GifStructure(frames, delays, loops)
                else -> throw AssertionError("Unexpected GIF block 0x${u8(i).toString(16)} at $i")
            }
        }
        throw AssertionError("GIF has no trailer")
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
        composeRule.onNodeWithTag("gif_heatmap_scoring_heat").assertIsSelected()
        composeRule.onNodeWithTag("gif_heatmap_off").assertIsNotSelected()
        composeRule.onNodeWithTag("gif_highlight_focus_player").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("gif_highlight_focus_player").assertIsSelected()
        composeRule.onNodeWithTag("gif_highlight_all_players").assertIsNotSelected()
        composeRule.onNodeWithTag("gif_size_hd").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("gif_size_hd").assertIsSelected()
        composeRule.onNodeWithTag("gif_size_compact").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("gif_size_compact").assertIsSelected()
        composeRule.onNodeWithTag("gif_size_hd").assertIsNotSelected()
        composeRule.waitForIdle()

        // Save and Share are checked separately for the zero-play entry.
        composeRule.onNodeWithTag("gif_studio_save_btn").assertExists()
        composeRule.onNodeWithTag("gif_studio_share_btn").assertExists()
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
        // Distinct match IDs, so the viewed-match guard can't be what keeps these two quiet.
        val finishedRoom = activeRoom.copy(
            id = "room-edge-fin", matchId = "match-edge-fin", status = RoomStatus.FINISHED, turnNumber = 9
        )
        val opponentTurnRoom = activeRoom.copy(
            id = "room-edge-opp", matchId = "match-edge-opp", activeTurnUid = "uid-host", turnNumber = 5
        )

        // Viewing active match advances watermark silently without crashing
        mgr.onMyRoomsUpdated(
            rooms = listOf(activeRoom, finishedRoom, opponentTurnRoom),
            myUid = "uid-me",
            viewedMatchIds = setOf("match-edge-1"),
            notificationsEnabled = true
        )
        val prefs = context.getSharedPreferences("cloud_turn_notif_watermarks", Context.MODE_PRIVATE)
        assertEquals(2, prefs.getInt("turn_room-edge-1:match-edge-1", -1))

        // Notifications disabled still tracks newer turn watermark cleanly
        mgr.onMyRoomsUpdated(
            rooms = listOf(activeRoom.copy(turnNumber = 3)),
            myUid = "uid-me",
            viewedMatchIds = emptySet(),
            notificationsEnabled = false
        )
        assertEquals(3, prefs.getInt("turn_room-edge-1:match-edge-1", -1))

        // Background poll with empty room list is a safe no-op
        mgr.onBackgroundRoomsFetched(emptyList(), myUid = "uid-me", notificationsEnabled = true)
        assertEquals(3, prefs.getInt("turn_room-edge-1:match-edge-1", -1))

        // With permission granted and the manager primed, newer turns in the viewed match, a finished
        // room, and a room where it is the opponent's turn must not post a turn notification.
        org.robolectric.Shadows.shadowOf(context.applicationContext as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val shadowNm = org.robolectric.Shadows.shadowOf(
            context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        )
        mgr.onMyRoomsUpdated(
            rooms = listOf(activeRoom.copy(turnNumber = 4)),
            myUid = "uid-me",
            viewedMatchIds = setOf("match-edge-1"),
            notificationsEnabled = true
        )
        assertEquals("Viewed match must not notify", 0, shadowNm.allNotifications.size)
        // Nothing is open on screen here, so only the status and whose-turn guards can suppress these.
        mgr.onMyRoomsUpdated(
            rooms = listOf(finishedRoom.copy(turnNumber = 10)),
            myUid = "uid-me",
            viewedMatchIds = emptySet(),
            notificationsEnabled = true
        )
        assertEquals("Finished room must not notify", 0, shadowNm.allNotifications.size)
        mgr.onMyRoomsUpdated(
            rooms = listOf(opponentTurnRoom.copy(turnNumber = 6)),
            myUid = "uid-me",
            viewedMatchIds = emptySet(),
            notificationsEnabled = true
        )
        assertEquals("Opponent's turn must not notify", 0, shadowNm.allNotifications.size)

        // Control: the same active room, no longer open on screen, does notify on its next turn.
        mgr.onMyRoomsUpdated(
            rooms = listOf(activeRoom.copy(turnNumber = 5)),
            myUid = "uid-me",
            viewedMatchIds = emptySet(),
            notificationsEnabled = true
        )
        assertEquals(1, shadowNm.allNotifications.size)
    }
}
