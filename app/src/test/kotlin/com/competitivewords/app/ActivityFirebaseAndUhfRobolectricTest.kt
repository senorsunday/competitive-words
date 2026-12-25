package com.competitivewords.app

import android.Manifest
import android.app.Application
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.firebase.AuthDeleteOutcome
import com.competitivewords.app.firebase.AuthSignInOutcome
import com.competitivewords.app.firebase.CloudTurnCheckWorker
import com.competitivewords.app.firebase.FirebasePeerTransport
import com.competitivewords.app.firebase.FirestoreMultiplayerRepository
import com.competitivewords.app.firebase.FirestoreWirePayloadCodec
import com.competitivewords.app.firebase.GoogleAuthManager
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.QuickReactionId
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomMessageDoc
import com.competitivewords.app.firebase.RoomMessageType
import com.competitivewords.app.firebase.RoomTransportBackend
import com.competitivewords.app.network.UhfTransceiver
import com.competitivewords.app.network.UhfTransceiverStatus
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.util.ShareLinkFormat
import com.competitivewords.core.util.UhfAcousticModem
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ActivityFirebaseAndUhfRobolectricTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        if (FirebaseApp.getApps(app).isEmpty()) {
            FirebaseApp.initializeApp(
                app,
                FirebaseOptions.Builder()
                    .setApiKey("test-api-key")
                    .setApplicationId("1:123456789012:android:testappid000001")
                    .setProjectId("test-project-id")
                    .build()
            )
        }
    }

    private suspend fun waitUntil(
        timeoutMs: Long = 2_000L,
        pollMs: Long = 10L,
        idleMainLooper: Boolean = false,
        condition: () -> Boolean
    ) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (idleMainLooper) {
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            if (condition()) return
            delay(pollMs)
        }
        if (idleMainLooper) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertTrue("Condition not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun mainActivity_extractsAllDeepLinkFormatsAndRejectsInvalidOrOversizedPayloads() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.get()

        // Custom scheme query, fragment, and path-style links
        val customQuery = Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://join?data=CWJ_QUERY_1"))
        assertEquals("CWJ_QUERY_1", activity.extractDeepLinkData(customQuery, "join"))

        val customFrag = Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://ruleset#data=CWR_FRAG_2"))
        assertEquals("CWR_FRAG_2", activity.extractDeepLinkData(customFrag, "ruleset"))

        val customPath = Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://turn/CWT3:PATH_3"))
        assertEquals("CWT3:PATH_3", activity.extractDeepLinkData(customPath, "turn"))

        // GitHub Pages HTTPS links: query, fragment, path-style, and index.html rejection
        val ghBase = "https://${ShareLinkFormat.GITHUB_PAGES_HOST}${ShareLinkFormat.GITHUB_PAGES_BASE_PATH}"
        val ghQuery = Intent(Intent.ACTION_VIEW, Uri.parse("$ghBase/replay/?data=CWREP_4"))
        assertEquals("CWREP_4", activity.extractDeepLinkData(ghQuery, "replay"))

        val ghPath = Intent(Intent.ACTION_VIEW, Uri.parse("$ghBase/turn/CWT3:GH_5"))
        assertEquals("CWT3:GH_5", activity.extractDeepLinkData(ghPath, "turn"))

        val ghIndex = Intent(Intent.ACTION_VIEW, Uri.parse("$ghBase/turn/index.html"))
        assertNull(activity.extractDeepLinkData(ghIndex, "turn"))

        // Wrong route, foreign host, and oversized payload (> MAX_INCOMING_PAYLOAD_CHARS)
        assertNull(activity.extractDeepLinkData(customQuery, "replay"))
        val foreignHost = Intent(Intent.ACTION_VIEW, Uri.parse("https://evil.example.com/competitive-words/join?data=BAD"))
        assertNull(activity.extractDeepLinkData(foreignHost, "join"))

        val oversized = "A".repeat(MainActivity.MAX_INCOMING_PAYLOAD_CHARS + 1)
        val tooBig = Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://join?data=$oversized"))
        assertNull(activity.extractDeepLinkData(tooBig, "join"))
    }

    @Test
    fun mainActivity_handlesIncomingIntentsNfcShareTextAndConsumedDedup() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()

        // Join link via ACTION_VIEW
        val launchIntent = Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://join?data=INVITE_ABC"))
        activity.extractIncomingDeepLinks(launchIntent)
        assertEquals("INVITE_ABC", activity.currentPendingJoinDeepLink)
        assertNull(activity.currentPendingRulesetDeepLink)
        assertFalse(activity.currentPendingUsbHostConfirm)

        // Ruleset, replay, itemturn, gbturn links
        activity.extractIncomingDeepLinks(Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://ruleset?data=RULE_1")))
        assertEquals("RULE_1", activity.currentPendingRulesetDeepLink)

        activity.extractIncomingDeepLinks(Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://replay?data=REPLAY_1")))
        assertEquals("REPLAY_1", activity.currentPendingReplayDeepLink)

        activity.extractIncomingDeepLinks(Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://itemturn?data=ITEM_TURN_1")))
        assertEquals("ITEM_TURN_1", activity.currentPendingTurnDeepLink)

        activity.extractIncomingDeepLinks(Intent(Intent.ACTION_VIEW, Uri.parse("competitivewords://gbturn?data=GB_TURN_2")))
        assertEquals("GB_TURN_2", activity.currentPendingTurnDeepLink)

        // ACTION_SEND text/plain
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "  SHARED_JOIN_PAYLOAD  ")
        }
        activity.extractIncomingDeepLinks(shareIntent)
        assertEquals("SHARED_JOIN_PAYLOAD", activity.currentPendingJoinDeepLink)

        // ACTION_PROCESS_TEXT and consumed-intent idempotency
        val nextShare = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            putExtra(Intent.EXTRA_PROCESS_TEXT, "PROCESS_TEXT_PAYLOAD")
        }
        activity.extractIncomingDeepLinks(nextShare)
        assertEquals("PROCESS_TEXT_PAYLOAD", activity.currentPendingJoinDeepLink)
        // Re-delivering already-consumed shareIntent must be ignored
        activity.extractIncomingDeepLinks(shareIntent)
        assertEquals("PROCESS_TEXT_PAYLOAD", activity.currentPendingJoinDeepLink)

        // NFC NDEF intent with Competitive Words URI record
        val nfcRecord = NdefRecord.createUri("competitivewords://join?data=NFC_JOIN_99")
        val nfcIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(NdefMessage(arrayOf(nfcRecord))))
        }
        activity.extractIncomingDeepLinks(nfcIntent)
        assertEquals("competitivewords://join?data=NFC_JOIN_99", activity.currentPendingJoinDeepLink)

        // A "your turn" notification names its Cloud room; anything that isn't a room id is ignored
        activity.extractIncomingDeepLinks(Intent().putExtra(MainActivity.EXTRA_CLOUD_ROOM_ID, "../users/someone"))
        assertNull(activity.currentPendingCloudRoomId)
        activity.extractIncomingDeepLinks(Intent().putExtra(MainActivity.EXTRA_CLOUD_ROOM_ID, "room_42"))
        assertEquals("room_42", activity.currentPendingCloudRoomId)

        // Unverified USB accessory intent does not set pendingUsbHostConfirm
        activity.extractIncomingDeepLinks(Intent(UsbManager.ACTION_USB_ACCESSORY_ATTACHED))
        assertFalse(activity.currentPendingUsbHostConfirm)
    }

    @Test
    fun firebasePeerTransport_enforcesAuthFilteringDeduplicationBacklogSendsAndDisconnects() = runBlocking {
        val backend = FakeRoomTransportBackend()
        val roomUpdates = CopyOnWriteArrayList<MultiplayerRoomDoc?>()
        val transportErrors = CopyOnWriteArrayList<String>()
        val connectionEvents = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val received = CopyOnWriteArrayList<Pair<String, PeerMessage>>()

        val transport = FirebasePeerTransport(
            repo = backend,
            roomId = "room-1",
            localUid = "uid-alice",
            localPeerId = "peer-alice",
            initialMemberUids = listOf("uid-alice", "uid-bob"),
            initialUidToPeerId = mapOf("uid-alice" to "peer-alice", "uid-bob" to "peer-bob"),
            onRoomUpdated = { roomUpdates += it },
            onTransportError = { transportErrors += it }
        )
        transport.setConnectionListener { peer, connected -> connectionEvents += (peer to connected) }

        // Wait for observers to attach before emitting room updates
        waitUntil { backend.lastOnListenerLost != null }

        // Room update adds peer-bob and peer-carol
        val roomWithThree = MultiplayerRoomDoc(
            id = "room-1",
            memberUids = listOf("uid-alice", "uid-bob", "uid-carol"),
            members = listOf(
                RoomMemberEntry(uid = "uid-alice", peerId = "peer-alice", displayName = "Alice"),
                RoomMemberEntry(uid = "uid-bob", peerId = "peer-bob", displayName = "Bob"),
                RoomMemberEntry(uid = "uid-carol", peerId = "peer-carol", displayName = "Carol")
            )
        )
        backend.roomFlow.emit(roomWithThree)
        waitUntil {
            transport.connectedPeerIds() == setOf("peer-bob", "peer-carol") &&
                roomUpdates.size == 1
        }

        assertEquals(setOf("peer-bob", "peer-carol"), transport.connectedPeerIds())
        assertTrue(connectionEvents.contains("peer-bob" to true))
        assertTrue(connectionEvents.contains("peer-carol" to true))
        assertEquals(1, roomUpdates.size)

        // Deliver messages BEFORE setMessageListener -> buffered in backlog
        val msg1 = PeerMessage.LobbyHello("peer-bob", "Bob", mapOf("en" to "hash1"))
        val (type1, payload1) = FirestoreWirePayloadCodec.encodeToPayload(msg1)
        val msg2 = PeerMessage.LobbyHello("peer-carol", "Carol", mapOf("en" to "hash2"))
        val (type2, payload2) = FirestoreWirePayloadCodec.encodeToPayload(msg2)

        val validDoc1 = RoomMessageDoc(
            id = "m1",
            senderUid = "uid-bob",
            senderPeerId = "peer-bob",
            targetPeerId = "",
            messageType = type1,
            payload = payload1
        )
        val spoofedDoc = RoomMessageDoc(
            id = "m-spoof",
            senderUid = "uid-carol",
            senderPeerId = "peer-bob", // spoofed! carol claiming to be bob
            targetPeerId = "",
            messageType = type1,
            payload = payload1
        )
        val reactionDoc = RoomMessageDoc(
            id = "m-react",
            senderUid = "uid-bob",
            senderPeerId = "peer-bob",
            messageType = RoomMessageType.REACTION,
            payload = mapOf("reactionId" to "NICE_WORD", "senderName" to "Bob")
        )
        val selfDoc = RoomMessageDoc(
            id = "m-self",
            senderUid = "uid-alice",
            senderPeerId = "peer-alice",
            messageType = type1,
            payload = payload1
        )
        val otherTargetDoc = RoomMessageDoc(
            id = "m-other-target",
            senderUid = "uid-bob",
            senderPeerId = "peer-bob",
            targetPeerId = "peer-carol",
            messageType = type1,
            payload = payload1
        )
        val directToAlice = RoomMessageDoc(
            id = "m2",
            senderUid = "uid-carol",
            senderPeerId = "peer-carol",
            targetPeerId = "peer-alice",
            messageType = type2,
            payload = payload2
        )

        backend.messagesFlow.emit(listOf(validDoc1, spoofedDoc, reactionDoc, selfDoc, otherTargetDoc, directToAlice))
        // Attach listener -> pending backlog flushes in order
        transport.setMessageListener { from, msg -> received += (from to msg) }
        waitUntil { received.size == 2 }

        assertEquals(2, received.size)
        assertEquals("peer-bob", received[0].first)
        assertEquals(msg1, received[0].second)
        assertEquals("peer-carol", received[1].first)
        assertEquals(msg2, received[1].second)

        // Replaying the same docs must NOT redeliver duplicates
        backend.messagesFlow.emit(listOf(validDoc1, directToAlice))
        delay(50)
        assertEquals(2, received.size)

        // Outgoing sendToPeer & broadcast use monotonic clientSeq and propagate failures deterministically
        backend.sendResultProvider = { pkt ->
            if (pkt.clientSeq == 2L) Result.failure(IllegalStateException("relay down")) else Result.success(Unit)
        }
        transport.sendToPeer("peer-bob", PeerMessage.LobbyHello("peer-alice", "Alice", emptyMap()))
        transport.broadcast(PeerMessage.LobbyHello("peer-alice", "Alice", emptyMap()))
        waitUntil { backend.sentPackets.size == 2 && transportErrors.any { it.contains("relay down") } }

        val sortedSent = backend.sentPackets.sortedBy { it.clientSeq }
        assertEquals(2, sortedSent.size)
        assertEquals("peer-bob", sortedSent[0].targetPeerId)
        assertEquals(1L, sortedSent[0].clientSeq)
        assertEquals("", sortedSent[1].targetPeerId)
        assertEquals(2L, sortedSent[1].clientSeq)
        assertTrue(transportErrors.any { it.contains("relay down") })

        // Peer leaves room -> connectionListener notified
        backend.roomFlow.emit(
            roomWithThree.copy(
                memberUids = listOf("uid-alice", "uid-bob"),
                members = roomWithThree.members.filter { it.uid != "uid-carol" }
            )
        )
        waitUntil { transport.connectedPeerIds() == setOf("peer-bob") && connectionEvents.contains("peer-carol" to false) }
        assertEquals(setOf("peer-bob"), transport.connectedPeerIds())
        assertTrue(connectionEvents.contains("peer-carol" to false))

        // Listener loss disconnects remaining peers and reports error
        backend.lastOnListenerLost?.invoke()
        waitUntil {
            transport.connectedPeerIds().isEmpty() &&
                connectionEvents.contains("peer-bob" to false) &&
                transportErrors.any { it.contains("Lost the connection") }
        }
        assertTrue(transport.connectedPeerIds().isEmpty())
        assertTrue(connectionEvents.contains("peer-bob" to false))
        assertTrue(transportErrors.any { it.contains("Lost the connection") })

        transport.close()
    }

    @Test
    fun firestoreRepository_cloudWorker_and_googleAuthManager_handleUnauthenticatedGuardsCleanly() = runBlocking {
        val repo = FirestoreMultiplayerRepository(app)

        // All authenticated write/read helpers fail cleanly when signed out
        assertTrue(repo.syncUserProfile("Alice", "peer-a", 0xFF123456L).isFailure)
        assertTrue(repo.saveUserCloudBackup("{}", "summary", 1, 1, 0).isFailure)
        assertTrue(repo.loadUserCloudBackup().isFailure)
        assertTrue(repo.deleteAllUserCloudData().isFailure)
        assertTrue(repo.joinRoomByCode("INVALID", "Alice", "peer-a").isFailure)
        assertTrue(repo.sendRoomMessage("room-1", listOf("u1"), "p1", "", PeerMessage.LobbyHello("p1", "Alice", emptyMap()), 1L).isFailure)
        assertTrue(repo.sendRoomReaction("room-1", listOf("u1"), "p1", "Alice", QuickReactionId.NICE_PLAY).isFailure)

        // Blank-ID flows safely emit empty/null without throwing
        assertTrue(repo.observeMyRooms("").first().isEmpty())
        assertNull(repo.observeRoom("").first())
        assertNull(repo.observeRoomSnapshot("").first())
        assertTrue(repo.observeRoomMessages("", "").first().isEmpty())
        assertNull(repo.observeRoomReactions("", "").first())

        // CloudTurnCheckWorker: permission denied -> success
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(ListenableWorker.Result.success(), CloudTurnCheckWorker.runTurnCheck(app))

        // CloudTurnCheckWorker: permission granted, notifications disabled in settings -> success
        shadowApp.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val storage = LocalStorageRepository(app)
        storage.saveAccessibilitySettings(AccessibilitySettings(enableTurnNotifications = false))
        assertEquals(ListenableWorker.Result.success(), CloudTurnCheckWorker.runTurnCheck(app))

        // CloudTurnCheckWorker: notifications enabled, user signed out -> success
        storage.saveAccessibilitySettings(AccessibilitySettings(enableTurnNotifications = true))
        assertEquals(ListenableWorker.Result.success(), CloudTurnCheckWorker.runTurnCheck(app))

        // GoogleAuthManager: missing client ID context wrapper avoids Robolectric's non-responding CredentialManager binder
        val noClientIdContext = object : android.content.ContextWrapper(app) {
            override fun getPackageName(): String = "com.competitivewords.test.missingclientid"
        }
        assertFalse(GoogleAuthManager.attemptAutoSignIn(noClientIdContext))
        val signInOutcome = GoogleAuthManager.signInWithGoogle(noClientIdContext)
        assertTrue(signInOutcome is AuthSignInOutcome.Error)

        val deleteOutcome = GoogleAuthManager.deleteAccount(noClientIdContext) { Result.success(Unit) }
        assertTrue(deleteOutcome is AuthDeleteOutcome.Error)
    }

    @Test
    fun uhfTransceiver_handlesPermissionGuardsPayloadLimitAndResetCleanly() = runBlocking {
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.denyPermissions(Manifest.permission.RECORD_AUDIO)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val transceiver = UhfTransceiver(app, scope)
            assertFalse(transceiver.hasRecordAudioPermission())
            assertEquals(UhfTransceiverStatus(), transceiver.status.value)

            // startListening without permission reports RECORD_AUDIO_REQUIRED
            transceiver.startListening(UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK) {}
            assertFalse(transceiver.status.value.isListening)
            assertEquals("RECORD_AUDIO_REQUIRED", transceiver.status.value.lastError)

            // Oversized payload is rejected before attempting audio playback
            val txDone = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
            transceiver.transmitPacket(
                type = UhfAcousticModem.PacketType.JOIN_INVITE,
                payload = ByteArray(100_000),
                band = UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK,
                onComplete = { txDone.set(it) }
            )
            waitUntil(idleMainLooper = true) { txDone.get() != null && !transceiver.status.value.isTransmitting }
            assertEquals(false, txDone.get())
            assertFalse(transceiver.status.value.isTransmitting)
            assertEquals("PAYLOAD_TOO_LARGE", transceiver.status.value.lastError)

            // stopListening & stopAll reset status cleanly
            transceiver.stopListening()
            assertFalse(transceiver.status.value.isListening)
            transceiver.stopAll()
            assertEquals(UhfTransceiverStatus(), transceiver.status.value)

            // Permission check reflects granted permission
            shadowApp.grantPermissions(Manifest.permission.RECORD_AUDIO)
            assertTrue(transceiver.hasRecordAudioPermission())
            assertNotNull(transceiver.status)
        } finally {
            scope.cancel()
        }
    }

    private class FakeRoomTransportBackend : RoomTransportBackend {
        data class SentPacket(
            val roomId: String,
            val memberUids: List<String>,
            val senderPeerId: String,
            val targetPeerId: String,
            val message: PeerMessage,
            val clientSeq: Long
        )

        val roomFlow = MutableSharedFlow<MultiplayerRoomDoc?>(replay = 1)
        val messagesFlow = MutableSharedFlow<List<RoomMessageDoc>>(replay = 1)
        val sentPackets = CopyOnWriteArrayList<SentPacket>()
        @Volatile var sendResultProvider: (SentPacket) -> Result<Unit> = { Result.success(Unit) }
        @Volatile var lastOnListenerLost: (() -> Unit)? = null

        override suspend fun sendRoomMessage(
            roomId: String,
            memberUids: List<String>,
            senderPeerId: String,
            targetPeerId: String,
            message: PeerMessage,
            clientSeq: Long
        ): Result<Unit> {
            val packet = SentPacket(roomId, memberUids, senderPeerId, targetPeerId, message, clientSeq)
            sentPackets += packet
            return sendResultProvider(packet)
        }

        override fun observeRoom(roomId: String, onListenerLost: () -> Unit): Flow<MultiplayerRoomDoc?> {
            lastOnListenerLost = onListenerLost
            return roomFlow
        }

        override fun observeRoomMessages(roomId: String, uid: String): Flow<List<RoomMessageDoc>> = messagesFlow
    }
}
