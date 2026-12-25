package com.competitivewords.app

import com.competitivewords.app.firebase.FirestorePayloadBuilders
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.ui.BoardCoordinateMapper
import com.competitivewords.app.ui.FirebaseSessionCoordinator
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CloudAndCoordinatorTest {

    private fun sampleMatchState(): MatchState =
        AppTestFixtures.sampleMatchState("cloud-test-match-1")

    @Test
    fun resolveLocalSeatIndexMatchesSameDevicePeerAndCrossDeviceUid() {
        val state = sampleMatchState()
        val room = MultiplayerRoomDoc(
            id = "room-1",
            roomCode = "ABCDEF",
            hostUid = "uid-alice",
            hostName = "Alice",
            status = RoomStatus.IN_PROGRESS,
            memberUids = listOf("uid-alice", "uid-bob"),
            members = listOf(
                RoomMemberEntry(uid = "uid-alice", peerId = "peer-device-a", displayName = "Alice", ready = true),
                RoomMemberEntry(uid = "uid-bob", peerId = "peer-device-b", displayName = "Bob", ready = true)
            )
        )

        // Same device match by peerId
        assertEquals(
            0,
            FirebaseSessionCoordinator.resolveLocalSeatIndex(room, state, "uid-alice", "peer-device-a")
        )
        // Cross-device async resume (different local peerId, same Google UID!)
        assertEquals(
            1,
            FirebaseSessionCoordinator.resolveLocalSeatIndex(room, state, "uid-bob", "peer-tablet-new-device")
        )
        // Non-member returns null
        assertNull(
            FirebaseSessionCoordinator.resolveLocalSeatIndex(room, state, "uid-stranger", "peer-stranger")
        )
    }

    @Test
    fun startingACloudMatchDealsEveryMemberIn() {
        val room = MultiplayerRoomDoc(
            id = "room-1",
            members = listOf(
                RoomMemberEntry(uid = "uid-alice", peerId = "peer-a", displayName = "Alice"),
                RoomMemberEntry(uid = "uid-bob", peerId = "peer-b", displayName = "Bob")
            )
        )
        val snapshot = FirebaseSessionCoordinator.dealCloudMatch(room, "match-1", Ruleset.classic())

        assertEquals(listOf("peer-a", "peer-b"), snapshot.state.seats.map { it.playerId })
        assertEquals(listOf(7, 7), snapshot.state.seats.map { snapshot.state.racks[it.seatIndex]?.size })
        assertEquals(snapshot.state.remainingBagCount, snapshot.remainingBagTiles.size)
        val dealt = snapshot.state.racks.values.flatten() + snapshot.remainingBagTiles
        assertEquals(snapshot.initialBagTiles.map { it.id }.sorted(), dealt.map { it.id }.sorted())
    }

    @Test
    fun movingAMatchToTheCloudSeatsThePeopleWhoJoined() {
        val seats = listOf(
            PlayerSeat(0, "local-human-1", "Ben", PlayerKind.HUMAN),
            PlayerSeat(1, "me", "Ana", PlayerKind.HUMAN),
            PlayerSeat(2, "ai-1", "Bot", PlayerKind.AI, aiTier = 1),
            PlayerSeat(3, "cy", "Cy", PlayerKind.HUMAN)
        )
        val members = listOf("me", "ben", "cy").map { RoomMemberEntry(uid = "uid-$it", peerId = it, displayName = it) }

        val alone = FirebaseSessionCoordinator.bindSeatsToMembers(seats, 1, "me", members.take(1))
        assertEquals("Nobody else has joined yet", seats, alone)
        val seated = FirebaseSessionCoordinator.bindSeatsToMembers(seats, 1, "me", members)
        assertEquals(listOf("ben", "me", "ai-1", "cy"), seated.map { it.playerId })
        assertEquals(seats.map { it.displayName }, seated.map { it.displayName })
    }

    @Test
    fun reconstructUnseenBagTilesExcludesRacksAndMatchesRemainingCount() {
        val state = sampleMatchState()

        val reconstructed = FirebaseSessionCoordinator.reconstructUnseenBagTiles(state)
        assertEquals(state.remainingBagCount, reconstructed.size)

        val rackIds = state.racks.values.flatten().map { it.id }.toSet()
        assertTrue(reconstructed.none { it.id in rackIds })
    }

    @Test
    fun formatScoresSummaryProducesReadableCompactLine() {
        val state = sampleMatchState().copy(scores = mapOf(0 to 142, 1 to 118))
        assertEquals("Alice: 142 • Bob: 118", FirebaseSessionCoordinator.formatScoresSummary(state))
    }

    @Test
    fun firestorePayloadBuildersEnforceBoundsAndRequiredKeys() {
        val backupMap = FirestorePayloadBuilders.buildUserBackupMap(
            uid = "uid-1",
            payloadJson = """{"version":1}""",
            summaryLabel = "Alice • 12 matches",
            matchesPlayed = -5,
            wins = 10,
            customRulesetCount = 3
        )
        assertEquals("uid-1", backupMap["uid"])
        assertEquals(1, backupMap["schemaVersion"])
        assertEquals(0, backupMap["matchesPlayed"])
        assertEquals(10, backupMap["wins"])
        assertEquals(3, backupMap["customRulesetCount"])
        assertNotNull(backupMap["updatedAt"])

        val snapMap = FirestorePayloadBuilders.buildRoomSnapshotMap(
            matchId = "m-1",
            turnNumber = 4,
            activeTurnUid = "uid-2",
            activeTurnName = "Bob",
            status = "INVALID_STATUS",
            scoresSummary = "Alice: 20 • Bob: 15",
            snapshotJson = """{"matchId":"m-1"}""",
            memberUids = listOf("uid-1", "uid-2", "uid-1"),
            updatedByUid = "uid-1"
        )
        assertEquals("IN_PROGRESS", snapMap["status"])
        assertEquals(listOf("uid-1", "uid-2"), snapMap["memberUids"])
        assertEquals(4, snapMap["turnNumber"])
    }

    @Test
    fun panCenteringCoordCentersTargetSquareWhenZoomed() {
        val board = sampleMatchState().board
        val target = Coord(10, 4)
        val scale = 2.25f
        val (panX, panY) = BoardCoordinateMapper.panCenteringCoord(
            board = board,
            canvasWidth = 900f,
            canvasHeight = 900f,
            scale = scale,
            coord = target
        )
        val center = BoardCoordinateMapper.squareCenterOnCanvas(
            board = board,
            canvasWidth = 900f,
            canvasHeight = 900f,
            scale = scale,
            panX = panX,
            panY = panY,
            coord = target
        )
        assertNotNull(center)
        assertTrue(abs(center!!.first - 450f) < 1f)
        assertTrue(abs(center.second - 450f) < 1f)

        // At 1x zoom, pan is always (0, 0)
        assertEquals(0f to 0f, BoardCoordinateMapper.panCenteringCoord(board, 900f, 900f, 1f, target))
    }
}
