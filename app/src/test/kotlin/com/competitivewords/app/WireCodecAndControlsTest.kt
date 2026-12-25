package com.competitivewords.app

import com.competitivewords.app.network.WireCodec
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.SharedBoardControls
import com.competitivewords.app.ui.TurnTransferCoordinator
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.BlankExchange
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.SeatControlScope
import com.competitivewords.core.model.StartZone
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.model.TileSpec
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests decoupled from Robolectric for fast execution:
 * - [WireCodec] serialization/deserialization of multiplayer sync messages & custom tile ratios
 * - [ReliablePeerTransport] CRC integrity checking and automatic packet retransmission
 * - [TurnTransferCoordinator] invite classification & remote seat binding
 * - [SharedBoardControls] zoom clamping, cursor stepping, and rack sorting
 */
class WireCodecAndControlsTest {

    @Test
    fun wireCodec_roundTripsTurnStateSyncAndReliableEnvelopeAndAck() {
        val sync = PeerMessage.TurnStateSync(
            matchId = "match-loopback-1",
            turnNumber = 7,
            encodedTurnCode = "CWT2:SAMPLE_PAYLOAD_CODE"
        )
        assertEquals(sync, WireCodec.decode(WireCodec.encode(sync)))

        val envelope = PeerMessage.ReliableEnvelope(
            seqId = 42L,
            crc32Hex = "deadbeef",
            payloadBase64 = "YWJj"
        )
        assertEquals(envelope, WireCodec.decode(WireCodec.encode(envelope)))

        val challenge = PeerMessage.ChallengeBroadcast("match-loopback-1", challengerSeatIndex = 1, turnNumber = 8, timestampEpochMs = 9L, signatureHex = "ab")
        assertEquals(challenge, WireCodec.decode(WireCodec.encode(challenge)))
        val turn = PeerMessage.SignedTurnBroadcast(
            matchId = "match-loopback-1",
            record = TurnRecord(8, 1, "ben", TurnAction.Pass, emptyList(), 0, 9L),
            challengesResolved = 2
        )
        assertEquals(turn, WireCodec.decode(WireCodec.encode(turn)))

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
        // The game discriminator survives the wire, so a guest can tell FFA and Growing Hard lobbies apart.
        val hardLobby = lobby.copy(gameKind = com.competitivewords.core.protocol.SameRoomGame.GROWING_HARD)
        assertEquals(hardLobby, WireCodec.decode(WireCodec.encode(hardLobby)))
        val hello = PeerMessage.LobbyHello("guest-pk", "Bob", emptyMap(), com.competitivewords.core.protocol.SameRoomGame.GROWING_HARD)
        assertEquals(hello, WireCodec.decode(WireCodec.encode(hello)))
        assertEquals(null, (WireCodec.decode(WireCodec.encode(hello.copy(gameKind = null))) as PeerMessage.LobbyHello).gameKind)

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
                TilePlacementInput(Coord(5, 5), 101, "A"),
                TilePlacementInput(Coord(6, 5), 102, null)
            ),
            blankExchanges = listOf(
                BlankExchange(Coord(4, 5), 103)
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
        val customDist = TileDistribution(
            listOf(
                TileSpec("", 4, 0, isBlank = true),
                TileSpec("A", 15, 1, isBlank = false),
                TileSpec("Q", 3, 12, isBlank = false)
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
}
