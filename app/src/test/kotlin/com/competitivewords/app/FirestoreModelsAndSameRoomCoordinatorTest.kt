package com.competitivewords.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.firebase.FirestorePayloadBuilders
import com.competitivewords.app.firebase.FirestoreWirePayloadCodec
import com.competitivewords.app.firebase.QuickReactionId
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.ui.FfaSameRoomCoordinator
import com.competitivewords.app.ui.FfaSameRoomState
import com.competitivewords.app.ui.FfaSameRoomTransport
import com.competitivewords.app.ui.GrowingHardSameRoomCoordinator
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.model.BlankExchange
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.protocol.PeerMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests for previously uncovered Firestore model/codec builders and Same-Room multiplayer coordinators:
 * - [FirestoreWirePayloadCodec] round-trip & DoS depth/node limits
 * - [FirestorePayloadBuilders] bounds clamping, defaults, and deduplication
 * - [RoomMemberEntry] & [QuickReactionId] serialization and fault-tolerant parsing
 * - [FfaSameRoomCoordinator] & [GrowingHardSameRoomCoordinator] transport, PIN, admission, and teardown state machines
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirestoreModelsAndSameRoomCoordinatorTest {

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun firestoreWirePayloadCodec_roundTripsPeerMessagesAndRejectsExcessiveNestingOrNodes() {
        val messages = listOf<PeerMessage>(
            PeerMessage.LobbyHello(
                peerId = "peer-alice",
                displayName = "Alice",
                lexiconChecksums = mapOf("en-starter" to "abc123"),
                gameKind = "FFA"
            ),
            PeerMessage.FfaActionRequest(
                sessionId = "ffa-1",
                requestId = "req-9",
                expectedBoardWidth = 11,
                actionKind = "PLAY",
                placements = listOf(TilePlacementInput(Coord(5, 5), 42, "E")),
                blankExchanges = listOf(BlankExchange(Coord(5, 6), 19)),
                swapTileIds = listOf(3, 4)
            ),
            PeerMessage.FfaActionResponse(
                sessionId = "ffa-1",
                requestId = "req-9",
                accepted = false,
                collision = true,
                errorMessage = "Square already taken",
                boardVersion = 12
            )
        )

        for (original in messages) {
            val (type, map) = FirestoreWirePayloadCodec.encodeToPayload(original)
            assertTrue(type.isNotBlank())
            val decoded = FirestoreWirePayloadCodec.decodeFromPayload(map)
            assertEquals("Round-trip mismatch for $type", original, decoded)
        }

        // Depth > 16 must throw IllegalArgumentException (DoS protection)
        var deeplyNested: Map<String, Any> = mapOf("leaf" to "v")
        repeat(20) {
            deeplyNested = mapOf("nested" to deeplyNested)
        }
        var threwDepth = false
        try {
            FirestoreWirePayloadCodec.decodeFromPayload(deeplyNested)
        } catch (_: IllegalArgumentException) {
            threwDepth = true
        }
        assertTrue("Excessive nesting depth must be rejected", threwDepth)

        // Node count > 4096 must throw IllegalArgumentException (DoS protection)
        val hugeList = List(4200) { "x" }
        var threwNodes = false
        try {
            FirestoreWirePayloadCodec.decodeFromPayload(mapOf("t" to "blob", "items" to hugeList))
        } catch (_: IllegalArgumentException) {
            threwNodes = true
        }
        assertTrue("Excessive element count must be rejected", threwNodes)
    }

    @Test
    fun firestorePayloadBuilders_clampFieldsNormalizeDefaultsAndParseMemberEntries() {
        // RoomMemberEntry round-trip and malformed map resilience
        val member = RoomMemberEntry(uid = "u1", peerId = "p1", displayName = "Alice", ready = false)
        assertEquals(member, RoomMemberEntry.fromMap(member.toMap()))
        val fallbackMember = RoomMemberEntry.fromMap(mapOf("uid" to 123, "ready" to "not-bool"))
        assertEquals("", fallbackMember.uid)
        assertTrue(fallbackMember.ready)

        // QuickReactionId wire parsing
        for (id in QuickReactionId.entries) {
            assertEquals(id, QuickReactionId.fromWire(id.name))
        }
        assertNull(QuickReactionId.fromWire(null))
        assertNull(QuickReactionId.fromWire("UNKNOWN_REACTION"))

        // User create/update maps clamp long names and replace blanks with "Player"
        val userCreate = FirestorePayloadBuilders.buildUserCreateMap(
            uid = "uid-1",
            displayName = "   ",
            peerId = "p".repeat(200),
            avatarColorHex = 0xFF00AAFFL
        )
        assertEquals("Player", userCreate["displayName"])
        assertEquals(128, (userCreate["peerId"] as String).length)

        val userUpdate = FirestorePayloadBuilders.buildUserUpdateMap(
            displayName = "A".repeat(80),
            peerId = "peer-short",
            avatarColorHex = 0xFF123456L
        )
        assertEquals(40, (userUpdate["displayName"] as String).length)

        // Room create clamps players, board dimensions, blank ruleset/host, and uppercases roomCode
        val roomCreate = FirestorePayloadBuilders.buildRoomCreateMap(
            roomCode = "ab12cd",
            hostUid = "uid-host",
            hostName = "  ",
            hostPeerId = "peer-host",
            maxPlayers = 99,
            rulesetName = " ",
            boardWidth = 2,
            boardHeight = 500,
            languageCode = ""
        )
        assertEquals("AB12CD", roomCreate["roomCode"])
        assertEquals("Host", roomCreate["hostName"])
        assertEquals(RoomStatus.WAITING, roomCreate["status"])
        assertEquals(4, roomCreate["maxPlayers"])
        assertEquals("Standard", roomCreate["rulesetName"])
        assertEquals(4, roomCreate["boardWidth"])
        assertEquals(100, roomCreate["boardHeight"])
        assertEquals("en", roomCreate["languageCode"])

        // Room message map clamps clientSeq >= 1 and deduplicates/caps memberUids at 4
        val msgMap = FirestorePayloadBuilders.buildRoomMessageCreateMap(
            senderUid = "u1",
            senderPeerId = "p1",
            targetPeerId = "p2",
            messageType = "reaction",
            clientSeq = -10L,
            memberUids = listOf("u1", "u2", "u1", "u3", "u4", "u5"),
            payload = mapOf("k" to "v")
        )
        assertEquals(1L, msgMap["clientSeq"])
        assertEquals(listOf("u1", "u2", "u3", "u4"), msgMap["memberUids"])

        // Snapshot map clamps huge turn revisions and rejects invalid status
        val snapMap = FirestorePayloadBuilders.buildRoomSnapshotMap(
            matchId = "m1",
            turnNumber = Int.MAX_VALUE,
            activeTurnUid = "u1",
            activeTurnName = "Alice",
            status = "BOGUS",
            scoresSummary = "Alice: 10",
            snapshotJson = "{}",
            memberUids = listOf("u1", "u2"),
            updatedByUid = "u1"
        )
        assertEquals(FirestorePayloadBuilders.MAX_TURN_REVISION, snapMap["turnNumber"])
        assertEquals("IN_PROGRESS", snapMap["status"])
    }

    @Test
    fun ffaSameRoomCoordinator_managesTransportPinAdmissionAndStopAllCleanly() {
        val observedStates = mutableListOf<FfaSameRoomState>()
        val coordinator = FfaSameRoomCoordinator(
            application = app,
            localPeerIdProvider = { "peer-host-1" },
            localPrivateKeyProvider = { null },
            displayNameProvider = { "HostAlice" },
            activeRulesetProvider = { Ruleset.classic() },
            activeLangCodeProvider = { "en" },
            boardThemeNameProvider = { "CLASSIC" },
            tileThemeNameProvider = { "IVORY" },
            activeLexiconProvider = { null },
            currentSessionProvider = { null },
            stopClassicWebHost = {},
            onStateChanged = { observedStates += it },
            onIncomingSession = {},
            onHostActionRequest = { _, _ -> },
            onGuestActionResponse = {},
            onBrowserPlay = { _, _, _ -> WebActionResult(ok = false, error = "stub") },
            onBrowserSwap = { _, _ -> WebActionResult(ok = false, error = "stub") }
        )

        assertEquals(FfaSameRoomTransport.LAN_WIFI, coordinator.currentState().transport)
        assertFalse(coordinator.currentState().isGuest())

        // Selecting transport updates state
        coordinator.selectTransport(FfaSameRoomTransport.LOCAL_WEB_HOST)
        assertEquals(FfaSameRoomTransport.LOCAL_WEB_HOST, coordinator.currentState().transport)

        // Enabling PIN generates a 4-digit numeric PIN; regenerate produces a valid PIN; disabling keeps flag false
        coordinator.setWebHostRequirePin(true)
        val firstPin = coordinator.currentState().webHostJoinPin
        assertTrue(coordinator.currentState().webHostRequirePin)
        assertEquals(4, firstPin.length)
        assertTrue(firstPin.all { it.isDigit() })

        // Regenerate multiple times to verify valid format and eventual change
        var changed = false
        repeat(8) {
            coordinator.regenerateWebHostPin()
            val nextPin = coordinator.currentState().webHostJoinPin
            assertEquals(4, nextPin.length)
            assertTrue(nextPin.all { it.isDigit() })
            if (nextPin != firstPin) changed = true
        }
        assertTrue("Regenerating Web PIN should produce a new 4-digit code", changed)

        coordinator.setWebHostRequirePin(false)
        assertFalse(coordinator.currentState().webHostRequirePin)

        // Admission capture & reopen works safely on empty roster
        assertTrue(coordinator.captureRosterAndCloseAdmission().isEmpty())
        coordinator.reopenAdmission()

        // Guest action request without active transport returns false cleanly
        assertFalse(
            coordinator.sendGuestActionRequest(
                PeerMessage.FfaActionRequest("s1", "r1", 11, "PASS")
            )
        )

        // stopAll(preserveTransport = true) preserves selected transport while clearing active state
        coordinator.stopAll(preserveTransport = true)
        assertEquals(FfaSameRoomTransport.LOCAL_WEB_HOST, coordinator.currentState().transport)
        assertFalse(coordinator.currentState().isActive)
        assertTrue(observedStates.isNotEmpty())
    }

    @Test
    fun growingHardSameRoomCoordinator_managesTransportModePinAndStopAllCleanly() {
        val coordinator = GrowingHardSameRoomCoordinator(
            application = app,
            localPeerIdProvider = { "peer-gb-host" },
            localPrivateKeyProvider = { null },
            displayNameProvider = { "HostBob" },
            activeRulesetProvider = { Ruleset.classic() },
            activeLangCodeProvider = { "en" },
            boardThemeNameProvider = { "CLASSIC" },
            tileThemeNameProvider = { "IVORY" },
            installedLexiconsProvider = { emptyList() },
            currentSessionProvider = { null },
            previewProvider = { _, _, _, _ ->
                com.competitivewords.core.engine.MatchEngine.MovePreviewResult.Invalid("stub")
            },
            stopClassicWebHost = {},
            onStateChanged = {},
            onIncomingSession = {},
            onHostActionRequest = { _, _ -> },
            onGuestActionResponse = {},
            onBrowserPlay = { _, _, _ -> WebActionResult(ok = false, error = "stub") },
            onBrowserSwap = { _, _ -> WebActionResult(ok = false, error = "stub") }
        )

        assertEquals(GrowingBoardEngine.GrowingBoardMode.COMPETITIVE, coordinator.resolvedMode())
        assertEquals(FfaSameRoomTransport.LAN_WIFI, coordinator.currentState().transport)

        coordinator.selectTransport(FfaSameRoomTransport.USB_DIRECT)
        assertEquals(FfaSameRoomTransport.USB_DIRECT, coordinator.currentState().transport)

        coordinator.setWebHostRequirePin(true)
        val pin = coordinator.currentState().webHostJoinPin
        assertEquals(4, pin.length)
        assertTrue(pin.all { it.isDigit() })

        // Verify FfaSameRoomState.isGuest() semantics directly
        val guestState = FfaSameRoomState(isActive = true, isHost = false)
        val hostState = FfaSameRoomState(isActive = true, isHost = true)
        assertTrue(guestState.isGuest())
        assertFalse(hostState.isGuest())

        // stopAll(preserveTransport = false) resets to default transport and clears state
        coordinator.stopAll(preserveTransport = false)
        assertFalse(coordinator.currentState().isActive)
        assertNotEquals(true, coordinator.currentState().isHost)
    }
}
