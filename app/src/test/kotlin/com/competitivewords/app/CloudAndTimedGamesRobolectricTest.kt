package com.competitivewords.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.data.ActiveMatchSnapshot
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.firebase.GrowingBoardSessionCodec
import com.competitivewords.app.firebase.ItemModeSessionCodec
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.ui.AppUiState
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.model.BlankExchange
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.ChessOvertimePolicy
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchClockConfig
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.protocol.PeerMessage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Clocks in cloud and solo games, and games that end with a move made on another phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudAndTimedGamesRobolectricTest {

    private val storage get() = LocalStorageRepository(ApplicationProvider.getApplicationContext<Application>())

    private fun newViewModel() = AppViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun AppViewModel.match() = uiState.value.activeMatch!!

    private fun AppViewModel.twoSeats() = listOf(
        PlayerSeat(0, uiState.value.profile.publicKeyHex, "Ana", PlayerKind.HUMAN),
        PlayerSeat(1, "remote-human-1", "Ben", PlayerKind.HUMAN)
    )

    private fun AppViewModel.editState(change: (AppUiState) -> AppUiState) {
        val field = AppViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(this) as MutableStateFlow<AppUiState>
        flow.value = change(flow.value)
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out waiting for $what", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    private fun idleFor(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun roomOf(match: MatchState) = MultiplayerRoomDoc(
        id = "room-1",
        roomCode = "ABC123",
        status = RoomStatus.IN_PROGRESS,
        matchId = match.matchId,
        members = match.seats.map { RoomMemberEntry(uid = "uid-${it.seatIndex}", peerId = it.playerId, displayName = it.displayName) }
    )

    private fun timedMatch(viewModel: AppViewModel): MatchState {
        viewModel.setConnectionMode(ConnectionMode.SMS_MMS_RCS)
        viewModel.updateLobbySeats(viewModel.twoSeats())
        viewModel.startLocalMatch(
            rulesetOverride = Ruleset.classic().copy(
                id = "clocked",
                matchClock = MatchClockConfig(mode = MatchClockMode.PER_TURN, perTurnSeconds = 30)
            )
        )
        return viewModel.match()
    }

    @Test
    fun aTimedCloudGameIsNotAlsoKeptOnThisPhone() {
        val viewModel = newViewModel()
        val match = timedMatch(viewModel)
        assertTrue(storage.deleteInProgressMatch(match.matchId))
        viewModel.editState { it.copy(connectionMode = ConnectionMode.FIREBASE_CLOUD, activeFirebaseRoom = roomOf(match)) }

        idleFor(12)
        assertEquals(0, viewModel.match().activeSeatIndex)
        assertNull("While the clock runs", storage.loadInProgressMatch(match.matchId))
        idleFor(25)
        assertEquals("My time is up", 1, viewModel.match().activeSeatIndex)
        assertNull("After my time ran out", storage.loadInProgressMatch(match.matchId))
    }

    @Test
    fun openingATimedCloudGameStartsMyClockAndDropsAnOldCopy() {
        val dealt = timedMatch(newViewModel())
        assertNotNull(storage.loadInProgressMatch(dealt.matchId))

        val viewModel = newViewModel()
        viewModel.editState { it.copy(activeMatch = null) }
        idleFor(2)
        AppViewModel::class.java.getDeclaredMethod(
            "applyAsyncCloudRoomAndSnapshot", MultiplayerRoomDoc::class.java, ActiveMatchSnapshot::class.java
        ).apply { isAccessible = true }.invoke(
            viewModel, roomOf(dealt), ActiveMatchSnapshot(state = dealt, remainingBagTiles = emptyList())
        )
        assertNull(storage.loadInProgressMatch(dealt.matchId))
        idleFor(5)
        assertTrue(viewModel.match().remainingClockMillis.getValue(0) < dealt.remainingClockMillis.getValue(0))
    }

    @Test
    fun runningOutOfTimeAloneStillCountsTheScore() {
        val viewModel = newViewModel()
        viewModel.startQuickMatchVsAi(1)
        val dealt = viewModel.match()
        val clock = MatchClockConfig(
            mode = MatchClockMode.CHESS_CLOCK,
            chessTotalSeconds = 60,
            overtimePolicy = ChessOvertimePolicy.FORFEIT_ON_EXPIRY
        )
        val alone = dealt.copy(
            matchId = "alone",
            ruleset = dealt.ruleset.copy(matchClock = clock),
            seats = dealt.seats.take(1),
            racks = mapOf(0 to dealt.racks.getValue(0)),
            rackCounts = mapOf(0 to dealt.rackCounts.getValue(0)),
            scores = mapOf(0 to 123),
            activeSeatIndex = 0,
            remainingClockMillis = mapOf(0 to 3_000L)
        )
        storage.saveActiveMatch(alone, remainingBagTiles = emptyList())
        assertTrue(viewModel.resumeSavedMatch("alone"))
        idleFor(6)
        assertEquals(MatchStatus.FINISHED, viewModel.match().status)
        assertEquals(123, storage.loadDailyProgress().solitaireBestScore)
    }

    @Test
    fun anItemModeGameTheOpponentEndsIsInMyHistory() {
        val sender = newViewModel()
        sender.setConnectionMode(ConnectionMode.SMS_MMS_RCS)
        sender.updateLobbySeats(sender.twoSeats())
        sender.startLobbyItemModeMatch()
        waitFor("the game") { sender.uiState.value.itemModeSession != null && !sender.uiState.value.itemModeBusy }
        val finished = ItemModeEngine.finishSession(sender.uiState.value.itemModeSession!!, "No more tiles")
        val playedBefore = sender.uiState.value.itemModeProgress.matchesPlayed

        val viewModel = newViewModel()
        val code = ItemModeSessionCodec.encodeCompactTurnCode(finished)
        assertTrue(viewModel.importItemModeTurnCode(code))
        assertEquals(1, storage.loadHistory().count { it.matchId == finished.sessionId })
        assertTrue(viewModel.uiState.value.matchHistory.any { it.matchId == finished.sessionId })
        assertEquals(playedBefore + 1, viewModel.uiState.value.itemModeProgress.matchesPlayed)
    }

    @Test
    fun aGrowingBoardGameTheOpponentEndsIsInMyHistoryAndMyOwnSavedGameStays() {
        val viewModel = newViewModel()
        viewModel.startGrowingBoardSession(GrowingBoardEngine.GrowingBoardMode.COMPETITIVE, playerCount = 2, humanCount = 1)
        waitFor("the game") { viewModel.uiState.value.growingBoardSession != null && !viewModel.uiState.value.growingBoardBusy }
        val mine = viewModel.uiState.value.growingBoardSession!!
        assertEquals(listOf(mine.sessionId), viewModel.uiState.value.savedGrowingBoardSlots.map { it.sessionId })

        val finished = mine.copy(
            sessionId = "with-ben",
            seats = viewModel.twoSeats(),
            slots = mine.slots.mapValues { it.value.copy(isFinished = true) },
            isFinished = true
        )
        val other = newViewModel()
        assertTrue(other.importGrowingBoardTurnCode(GrowingBoardSessionCodec.encodeCompactTurnCode(finished)))
        assertEquals(1, storage.loadHistory().count { it.matchId == "with-ben" })
        other.resumeGrowingBoardSlot(mine.slotKey)
        waitFor("the saved game") { other.uiState.value.growingBoardSession?.sessionId != "with-ben" }
        assertEquals("My game against the computer", mine.sessionId, other.uiState.value.growingBoardSession?.sessionId)
    }

    // VAV with a blank for its first V. The guest swaps their own V for the blank, then adds it as the S of VAVS.
    private val guestsV = Tile(904, "V", 4)

    private fun withStealableBlank(board: Board): Pair<Board, Coord> {
        val first = Coord(board.width / 2 - 2, board.height / 2)
        val letters = listOf(Tile(901, "", 0, isBlank = true, assignedBlankSymbol = "V"), Tile(902, "A", 1), Tile(903, "V", 4))
        val placed = letters.mapIndexed { i, tile -> PlacedTile(Coord(first.x + i, first.y), tile, placedOnTurn = 1) }
        return board.copy(placedTiles = placed.associateBy { it.coord }) to first
    }

    private fun AppViewModel.guestPlaysTheBlank(handler: String, sessionId: String, boardWidth: Int, first: Coord) {
        val request = PeerMessage.FfaActionRequest(
            sessionId = sessionId,
            requestId = "r1",
            expectedBoardWidth = boardWidth,
            actionKind = "PLAY",
            placements = listOf(TilePlacementInput(Coord(first.x + 3, first.y), 901, "S")),
            blankExchanges = listOf(BlankExchange(first, guestsV.id))
        )
        AppViewModel::class.java.getDeclaredMethod(handler, String::class.java, PeerMessage.FfaActionRequest::class.java)
            .apply { isAccessible = true }.invoke(this, "guest", request)
    }

    @Test
    fun aGuestCanTakeABlankOffTheHostsGrowingBoard() {
        val viewModel = newViewModel()
        viewModel.startGrowingBoardSession(GrowingBoardEngine.GrowingBoardMode.COMPETITIVE, playerCount = 2, humanCount = 1)
        waitFor("the game") { viewModel.uiState.value.growingBoardSession != null && !viewModel.uiState.value.growingBoardBusy }
        val dealt = viewModel.uiState.value.growingBoardSession!!
        val (board, first) = withStealableBlank(dealt.sharedSlot().board)
        val session = dealt.copy(
            seats = listOf(viewModel.twoSeats()[0], PlayerSeat(1, "guest", "Ben", PlayerKind.HUMAN)),
            slots = dealt.slots.mapValues { it.value.copy(board = board) },
            racks = dealt.racks + (1 to listOf(guestsV) + dealt.racks.getValue(0).drop(1)),
            activeSeatIndex = 1
        )
        viewModel.editState { it.copy(growingBoardSession = session) }

        viewModel.guestPlaysTheBlank("handleHostGrowingHardSameRoomActionRequest", session.sessionId, board.width, first)
        waitFor("the guest's play") { viewModel.uiState.value.growingBoardSession!!.sharedSlot().turnHistory.isNotEmpty() }
        val record = viewModel.uiState.value.growingBoardSession!!.sharedSlot().turnHistory.first()
        assertEquals(listOf("VAVS"), record.formedWords.map { it.word })
    }

    @Test
    fun aGuestCanTakeABlankOffTheHostsFreeForAllBoard() {
        val viewModel = newViewModel()
        val ruleset = FreeForAllEngine.buildBalancedRuleset(
            multiplayer = true, lexiconRefs = viewModel.uiState.value.activeRuleset.lexiconRefs
        )
        val dealt = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa",
            baseRuleset = ruleset,
            humanPlayers = listOf(viewModel.uiState.value.profile.publicKeyHex to "Ana", "guest" to "Ben"),
            growingBoard = false
        )
        val (board, first) = withStealableBlank(dealt.board)
        val session = dealt.copy(board = board, racks = dealt.racks + (1 to listOf(guestsV) + dealt.racks.getValue(1).drop(1)))
        viewModel.editState { it.copy(freeForAllSession = session) }

        viewModel.guestPlaysTheBlank("handleSameRoomHostActionRequest", "ffa", board.width, first)
        waitFor("the guest's play") { viewModel.uiState.value.freeForAllSession!!.turnHistory.isNotEmpty() }
        assertEquals(listOf("VAVS"), viewModel.uiState.value.freeForAllSession!!.turnHistory.first().formedWords.map { it.word })
    }
}
