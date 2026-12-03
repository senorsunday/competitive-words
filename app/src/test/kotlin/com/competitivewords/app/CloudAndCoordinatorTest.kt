package com.competitivewords.app

import com.competitivewords.app.firebase.FirestorePayloadBuilders
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.ui.BoardCoordinateMapper
import com.competitivewords.app.ui.FirebaseSessionCoordinator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CloudAndCoordinatorTest {

    private fun sampleMatchState(): MatchState {
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "peer-device-a", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "peer-device-b", "Bob", PlayerKind.HUMAN)
        )
        val fullBag = LanguageRegistry.resolveTileDistribution(ruleset).expandToBagTiles()
        val rack0 = fullBag.take(7)
        val rack1 = fullBag.drop(7).take(7)
        val remaining = fullBag.drop(14)
        return MatchEngine.createInitialState(
            matchId = "cloud-test-match-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = remaining.size
        )
    }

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
