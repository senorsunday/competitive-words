package com.competitivewords.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.network.LanSocketTransport
import com.competitivewords.app.network.PeerChannelCrypto
import com.competitivewords.app.network.UsbDirectTransport
import com.competitivewords.app.network.WireCodec
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.SharedBoardControls
import com.competitivewords.app.ui.TurnTransferCoordinator
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.StartZone
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.SeatControlScope
import com.competitivewords.core.model.Tile
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.ReliablePeerTransport
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * End-to-end integration tests for:
 * - [WireCodec] serialization/deserialization of multiplayer sync messages
 * - Live localhost TCP loopback over [LanSocketTransport] wrapped with [ReliablePeerTransport]
 * - CRC integrity checking and automatic packet retransmission on drop/corruption
 * - [TurnTransferCoordinator] and [SharedBoardControls]
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TransportAndWireCodecLoopbackTest {

    @Test
    fun wireCodec_roundTripsTurnStateSyncAndReliableEnvelopeAndAck() {
        val sync = PeerMessage.TurnStateSync(
            matchId = "match-loopback-1",
            turnNumber = 7,
            encodedTurnCode = "CWT2:SAMPLE_PAYLOAD_CODE"
        )
        val decodedSync = WireCodec.decode(WireCodec.encode(sync))
        assertEquals(sync, decodedSync)

        val envelope = PeerMessage.ReliableEnvelope(
            seqId = 42L,
            crc32Hex = "deadbeef",
            payloadBase64 = "YWJj"
        )
        assertEquals(envelope, WireCodec.decode(WireCodec.encode(envelope)))

        val ack = PeerMessage.AckFrame(seqId = 42L, ok = false)
        assertEquals(ack, WireCodec.decode(WireCodec.encode(ack)))

        val seatVote = PeerMessage.SeatScopeChangeProposed(
            matchId = "match-loopback-1",
            proposalId = "prop-9",
            targetSeatIndex = 1,
            newScope = SeatControlScope.REMOTE,
            proposerSeatIndex = 0
        )
        assertEquals(seatVote, WireCodec.decode(WireCodec.encode(seatVote)))
    }

    @Test
    fun wireCodec_roundTripsFreeForAllSameRoomMessages() {
        val lobby = PeerMessage.FfaLobbySync(
            roomId = "ffa-room-7",
            hostPeerId = "host-pk",
            hostName = "Alice",
            growingBoard = true,
            boardSizeOverride = null,
            maxPlayers = 4,
            players = listOf("host-pk" to "Alice", "guest-pk" to "Bob"),
            started = false
        )
        assertEquals(lobby, WireCodec.decode(WireCodec.encode(lobby)))

        val snap = PeerMessage.FfaSnapshotSync(
            sessionId = "ffa-sess-9",
            boardVersion = 14,
            snapshotJson = "{\"sessionId\":\"ffa-sess-9\",\"rev\":14}"
        )
        assertEquals(snap, WireCodec.decode(WireCodec.encode(snap)))

        val req = PeerMessage.FfaActionRequest(
            sessionId = "ffa-sess-9",
            requestId = "req-42",
            expectedBoardWidth = 11,
            actionKind = "PLAY",
            placements = listOf(
                com.competitivewords.core.model.TilePlacementInput(Coord(5, 5), 101, "A"),
                com.competitivewords.core.model.TilePlacementInput(Coord(6, 5), 102, null)
            ),
            blankExchanges = listOf(
                com.competitivewords.core.model.BlankExchange(Coord(4, 5), 103)
            ),
            swapTileIds = listOf(201, 202)
        )
        assertEquals(req, WireCodec.decode(WireCodec.encode(req)))

        val res = PeerMessage.FfaActionResponse(
            sessionId = "ffa-sess-9",
            requestId = "req-42",
            accepted = false,
            collision = true,
            errorMessage = "Square already occupied",
            boardVersion = 15
        )
        assertEquals(res, WireCodec.decode(WireCodec.encode(res)))
    }

    @Test
    fun wireCodec_roundTripsCustomTileDistributionInRuleset() {
        val customDist = com.competitivewords.core.model.TileDistribution(
            listOf(
                com.competitivewords.core.model.TileSpec("", 4, 0, isBlank = true),
                com.competitivewords.core.model.TileSpec("A", 15, 1, isBlank = false),
                com.competitivewords.core.model.TileSpec("Q", 3, 12, isBlank = false)
            )
        )
        val ruleset = Ruleset.classic().copy(
            id = "custom-ratios-wire",
            name = "Custom Ratios Wire",
            targetTileBagSize = 60,
            customTileDistribution = customDist
        )
        val decoded = WireCodec.decodeRuleset(WireCodec.encodeRuleset(ruleset))
        assertEquals(customDist, decoded.customTileDistribution)
        assertEquals(60, decoded.targetTileBagSize)
        assertEquals("Custom Ratios Wire", decoded.name)
    }

    @Test
    fun lanSocketTransport_localhostTcpLoopback_deliversReliableTurnStateSync() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hostLan = LanSocketTransport(context, localPeerId = "host-peer", displayName = "Host")
        val guestLan = LanSocketTransport(context, localPeerId = "guest-peer", displayName = "Guest")

        val hostReliable = ReliablePeerTransport(
            delegate = hostLan,
            encodePayload = WireCodec::encode,
            decodePayload = WireCodec::decode,
            maxRetries = 3,
            initialRetryDelayMs = 150L
        )
        val guestReliable = ReliablePeerTransport(
            delegate = guestLan,
            encodePayload = WireCodec::encode,
            decodePayload = WireCodec::decode,
            maxRetries = 3,
            initialRetryDelayMs = 150L
        )

        val portRef = AtomicInteger(0)
        val hostReady = CountDownLatch(1)
        val helloReceivedOnHost = CountDownLatch(1)
        val turnSyncReceivedOnGuest = CountDownLatch(1)
        val receivedOnGuest = AtomicReference<PeerMessage?>()

        hostReliable.setMessageListener { _, msg ->
            if (msg is PeerMessage.LobbyHello && msg.peerId == "guest-peer") {
                helloReceivedOnHost.countDown()
            }
        }
        guestReliable.setMessageListener { _, msg ->
            if (msg is PeerMessage.TurnStateSync) {
                receivedOnGuest.set(msg)
                turnSyncReceivedOnGuest.countDown()
            }
        }

        try {
            hostLan.startHosting(
                onStarted = { port ->
                    portRef.set(port)
                    hostReady.countDown()
                }
            )
            assertTrue("LAN host should bind an ephemeral localhost port", hostReady.await(5, TimeUnit.SECONDS))
            val port = portRef.get()
            assertTrue("Bound port must be > 0", port > 0)

            guestLan.connectToHost("127.0.0.1", port)
            // Wait briefly for socket accept + registration on guest side
            val deadline = System.currentTimeMillis() + 3_000L
            while (guestLan.connectedPeerIds().isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(25L)
            }
            assertTrue("Guest should connect to localhost host socket", guestLan.connectedPeerIds().isNotEmpty())

            // Identify guest peer via unwrapped LobbyHello so LanSocketTransport binds "guest-peer"
            guestLan.broadcast(
                PeerMessage.LobbyHello(
                    peerId = "guest-peer",
                    displayName = "Guest",
                    lexiconChecksums = mapOf("en" to "abc123")
                )
            )
            assertTrue("Host should receive guest LobbyHello", helloReceivedOnHost.await(5, TimeUnit.SECONDS))

            val expectedSync = PeerMessage.TurnStateSync(
                matchId = "m-tcp-42",
                turnNumber = 12,
                encodedTurnCode = "CWT2:LOOPBACK_TEST_TURN"
            )
            hostReliable.sendToPeer("guest-peer", expectedSync)

            assertTrue("Guest should receive reliable TurnStateSync over localhost TCP", turnSyncReceivedOnGuest.await(5, TimeUnit.SECONDS))
            assertEquals(expectedSync, receivedOnGuest.get())
        } finally {
            hostReliable.shutdown()
            guestReliable.shutdown()
            hostLan.stopAll()
            guestLan.stopAll()
        }
    }

    @Test
    fun usbDirectTransport_encryptedEd25519Loopback_authenticatesAndRejectsDowngrade() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hostProfile = Ed25519.createProfile("UsbHost")
        val guestProfile = Ed25519.createProfile("UsbGuest")
        val hostPubHex = hostProfile.publicKeyHex
        val hostPrivHex = hostProfile.privateKeyHex
        val guestPubHex = guestProfile.publicKeyHex
        val guestPrivHex = guestProfile.privateKeyHex

        val hostUsb = UsbDirectTransport(
            context = context,
            localPeerId = hostPubHex,
            displayName = "UsbHost",
            localPrivateKeyHex = hostPrivHex
        )
        val guestUsb = UsbDirectTransport(
            context = context,
            localPeerId = guestPubHex,
            displayName = "UsbGuest",
            localPrivateKeyHex = guestPrivHex
        )

        val receivedLatch = CountDownLatch(1)
        val receivedMsg = AtomicReference<PeerMessage?>()
        guestUsb.setMessageListener { _, msg ->
            if (msg is PeerMessage.FfaSnapshotSync) {
                receivedMsg.set(msg)
                receivedLatch.countDown()
            }
        }

        try {
            val port = hostUsb.startHost(port = 0, bindAddress = java.net.InetAddress.getLoopbackAddress())
            assertTrue("USB host should bind ephemeral localhost port", port > 0)

            // 1. Rogue peer attempting unsigned downgrade using a valid Ed25519 peerId must be rejected
            val roguePubHex = Ed25519.createProfile("Rogue").publicKeyHex
            java.net.Socket("127.0.0.1", port).use { rogueSock ->
                rogueSock.soTimeout = 2_000
                val dis = java.io.DataInputStream(rogueSock.getInputStream())
                val dos = java.io.DataOutputStream(rogueSock.getOutputStream())
                val hostKxLen = dis.readInt()
                val hostKx = ByteArray(hostKxLen)
                dis.readFully(hostKx)
                val fakeKp = PeerChannelCrypto.generateEphemeralKeyPair()
                val fakeKx = org.json.JSONObject().apply {
                    put("v", 2)
                    put("peerId", roguePubHex)
                    put("pub", PeerChannelCrypto.encodePublicKey(fakeKp))
                }.toString().toByteArray(Charsets.UTF_8)
                dos.writeInt(fakeKx.size)
                dos.write(fakeKx)
                dos.flush()
                Thread.sleep(150L)
            }
            assertTrue(
                "Unsigned Ed25519 downgrade peer must not be registered",
                !hostUsb.connectedPeerIds().contains(roguePubHex)
            )

            // 2. Legitimate Ed25519 guest connects, completes authenticated ECDH + AES-GCM channel, and receives encrypted payload
            guestUsb.connectToHost("127.0.0.1", port)
            val deadline = System.currentTimeMillis() + 3_000L
            while ((!hostUsb.connectedPeerIds().contains(guestPubHex) || !guestUsb.connectedPeerIds().contains(hostPubHex)) &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(25L)
            }
            assertTrue("Host should authenticate Ed25519 USB guest", hostUsb.isPeerAuthenticated(guestPubHex))
            assertTrue("Guest should authenticate Ed25519 USB host", guestUsb.isPeerAuthenticated(hostPubHex))
            assertEquals(
                "Both peers should derive identical 6-digit SAS safety code",
                hostUsb.peerSafetyCode(guestPubHex),
                guestUsb.peerSafetyCode(hostPubHex)
            )

            val expected = PeerMessage.FfaSnapshotSync("ffa-usb-1", 4, "{\"fmt\":\"cw_ffa_v1\"}")
            hostUsb.sendToPeer(guestPubHex, expected)
            assertTrue("Guest should decrypt encrypted USB message", receivedLatch.await(5, TimeUnit.SECONDS))
            assertEquals(expected, receivedMsg.get())
        } finally {
            hostUsb.stop()
            guestUsb.stop()
        }
    }

    @Test
    fun reliablePeerTransport_retriesDroppedPacketAndRecoversCorruptCrc() {
        val dropFirstPacket = AtomicInteger(0)
        val corruptSecondPacket = AtomicInteger(0)
        val integrityErrors = CopyOnWriteArrayList<String>()
        val delivered = CopyOnWriteArrayList<PeerMessage>()
        val latch = CountDownLatch(1)

        lateinit var peerATransport: InMemoryFlakyTransport
        lateinit var peerBTransport: InMemoryFlakyTransport

        peerATransport = InMemoryFlakyTransport("peer-a") { msg ->
            // 1st attempt: silently dropped; 2nd attempt: corrupted CRC; 3rd attempt: clean delivery!
            if (msg is PeerMessage.ReliableEnvelope) {
                val attempt = dropFirstPacket.incrementAndGet()
                if (attempt == 1) return@InMemoryFlakyTransport // dropped!
                if (attempt == 2 && corruptSecondPacket.incrementAndGet() == 1) {
                    peerBTransport.deliver("peer-a", msg.copy(crc32Hex = "00000000"))
                    return@InMemoryFlakyTransport
                }
            }
            peerBTransport.deliver("peer-a", msg)
        }
        peerBTransport = InMemoryFlakyTransport("peer-b") { msg ->
            peerATransport.deliver("peer-b", msg)
        }
        peerATransport.peers.add("peer-b")
        peerBTransport.peers.add("peer-a")

        val reliableA = ReliablePeerTransport(
            delegate = peerATransport,
            encodePayload = WireCodec::encode,
            decodePayload = WireCodec::decode,
            maxRetries = 4,
            initialRetryDelayMs = 80L
        )
        val reliableB = ReliablePeerTransport(
            delegate = peerBTransport,
            encodePayload = WireCodec::encode,
            decodePayload = WireCodec::decode,
            maxRetries = 4,
            initialRetryDelayMs = 80L,
            onIntegrityError = { _, reason -> integrityErrors.add(reason) }
        )

        try {
            reliableB.setMessageListener { _, msg ->
                delivered.add(msg)
                latch.countDown()
            }
            val payload = PeerMessage.TurnStateSync("m-retry", 3, "CWT2:RETRY_OK")
            reliableA.sendToPeer("peer-b", payload)

            assertTrue("Message should be delivered after drop + CRC NACK retry", latch.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(payload), delivered)
            assertTrue("Integrity error callback should fire on corrupt CRC", integrityErrors.isNotEmpty())
        } finally {
            reliableA.shutdown()
            reliableB.shutdown()
        }
    }

    @Test
    fun turnTransferCoordinator_encodesAndClassifiesInvitesAndTurns() {
        val coordinator = TurnTransferCoordinator()
        val ruleset = Ruleset.classic()
        val invite = coordinator.buildJoinInvite(
            connectionMode = ConnectionMode.FIREBASE_CLOUD,
            hostDisplayName = "Alex",
            activeRuleset = ruleset,
            activeFirebaseRoomCode = "ZX94K2",
            webrtcRoomCode = null,
            webHostUrl = null,
            usbDirectIp = "",
            detectedUsbIp = null,
            activeLanHostPort = 0,
            uhfBand = UhfAcousticModem.UhfBand.NARROWBAND_VOICE,
            activeMatchId = "match-99"
        )
        assertEquals(JoinInviteCodec.JoinChannel.FIREBASE_CLOUD, invite.channel)
        assertEquals("ZX94K2", invite.roomCode)
        assertEquals(UhfAcousticModem.UhfBand.NARROWBAND_VOICE.ordinal, invite.uhfBandOrdinal)

        val encodedInvite = JoinInviteCodec.encode(invite)
        val parsed = coordinator.classifyIncomingPayload(encodedInvite)
        assertTrue(parsed is TurnTransferCoordinator.ParsedTransferPayload.JoinInvitePacket)
        assertEquals("ZX94K2", (parsed as TurnTransferCoordinator.ParsedTransferPayload.JoinInvitePacket).invite.roomCode)

        // Remote seat binding preserves existing seat and never leaks opponent rack
        val state = MatchState(
            matchId = "m-remote",
            ruleset = ruleset,
            board = Board(
                width = ruleset.boardWidth,
                height = ruleset.boardHeight,
                topology = BoardTopology(),
                startZone = StartZone(ruleset.boardWidth / 2..ruleset.boardWidth / 2, ruleset.boardHeight / 2..ruleset.boardHeight / 2),
                bonusSquares = emptyMap()
            ),
            seats = listOf(
                PlayerSeat(0, "pk-alice", "Alice", PlayerKind.HUMAN, controlScope = SeatControlScope.THIS_DEVICE),
                PlayerSeat(1, "pk-bob", "Bob", PlayerKind.HUMAN, controlScope = SeatControlScope.REMOTE)
            ),
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(0 to emptyList(), 1 to emptyList()),
            rackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 80,
            activeSeatIndex = 1,
            turnNumber = 2,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )
        val boundSeat = coordinator.resolveLocalRemoteSeatIndex(
            state = state,
            existingBoundSeat = null,
            localPublicKeyHex = "pk-alice",
            matchesLocalPlayerId = { a, b -> a == b }
        )
        assertEquals(0, boundSeat)
    }

    @Test
    fun sharedBoardControls_clampsZoomAndStepsCursorAndSortsRack() {
        val zIn = SharedBoardControls.zoomIn(1f, androidx.compose.ui.geometry.Offset.Zero)
        assertTrue(zIn.scale > 1f)
        val zMax = SharedBoardControls.applyPinchTransform(
            currentScale = 7f,
            currentPan = androidx.compose.ui.geometry.Offset(10f, 10f),
            zoomFactor = 3f,
            panDelta = androidx.compose.ui.geometry.Offset(5f, 5f)
        )
        assertEquals(SharedBoardControls.MAX_ZOOM, zMax.scale, 0.001f)
        val zOut = SharedBoardControls.zoomOut(1.1f, androidx.compose.ui.geometry.Offset(20f, 20f))
        assertEquals(1f, zOut.scale, 0.001f)
        assertEquals(androidx.compose.ui.geometry.Offset.Zero, zOut.pan)

        val board = Board(
            width = 5,
            height = 5,
            topology = BoardTopology(),
            startZone = StartZone(2..2, 2..2),
            bonusSquares = emptyMap()
        )
        val next = SharedBoardControls.findNextPlaceableCoord(
            board = board,
            draftCoords = setOf(Coord(2, 2)),
            from = Coord(2, 2),
            axis = Axis.HORIZONTAL,
            stepDir = 1
        )
        assertEquals(Coord(3, 2), next)

        val rack = listOf(
            Tile(1, "Z", 10, false),
            Tile(2, "A", 1, false),
            Tile(3, "E", 1, false)
        )
        val alpha = SharedBoardControls.sortRackTiles(rack, RackSortMode.ALPHABETICAL)
        assertEquals(listOf("A", "E", "Z"), alpha.map { it.symbol })
        val reordered = SharedBoardControls.applyRackOrder(rack, listOf(3, 1))
        assertEquals(listOf(3, 1, 2), reordered.map { it.id })
        val rackWithNewTile = rack + Tile(4, "B", 3, false)
        assertEquals(
            listOf("A", "B", "E", "Z"),
            SharedBoardControls.applyRackOrder(rackWithNewTile, listOf(3, 1), RackSortMode.ALPHABETICAL).map { it.symbol }
        )
        assertEquals(
            listOf("Z", "B", "A", "E"),
            SharedBoardControls.applyRackOrder(rackWithNewTile, emptyList(), RackSortMode.HIGH_POINTS).map { it.symbol }
        )
        assertEquals(
            listOf("A", "E", "B", "Z"),
            SharedBoardControls.applyRackOrder(rackWithNewTile, listOf(1, 2, 3), RackSortMode.VOWELS_FIRST).map { it.symbol }
        )
        assertNotNull(SharedBoardControls.advanceCursorPast(board, emptySet(), Coord(0, 0), Axis.VERTICAL, 1))
    }

    private class InMemoryFlakyTransport(
        override val localPeerId: String,
        private val onWireSend: (PeerMessage) -> Unit
    ) : PeerTransport {
        val peers = mutableSetOf<String>()
        @Volatile private var listener: ((String, PeerMessage) -> Unit)? = null

        fun deliver(fromPeerId: String, msg: PeerMessage) {
            listener?.invoke(fromPeerId, msg)
        }

        override fun sendToPeer(targetPeerId: String, message: PeerMessage) = onWireSend(message)
        override fun broadcast(message: PeerMessage) = onWireSend(message)
        override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) {
            this.listener = listener
        }
        override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) = Unit
        override fun connectedPeerIds(): Set<String> = peers.toSet()
    }
}
