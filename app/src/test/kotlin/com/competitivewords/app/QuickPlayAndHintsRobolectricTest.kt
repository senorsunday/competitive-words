package com.competitivewords.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.ui.AppUiState
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.LobbyGameVariant
import com.competitivewords.core.model.BlankExchange
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TurnAction
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Quick Play plays the game it shows, a hint can be played as shown, and the computer moves in its own game. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QuickPlayAndHintsRobolectricTest {

    private fun newViewModel() = AppViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun AppViewModel.match() = uiState.value.activeMatch!!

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

    private fun tiles(letters: String, firstId: Int) = letters.mapIndexed { i, c -> Tile(firstId + i, c.toString(), 1) }

    @Test
    fun quickPlayIgnoresTheModePickedInTheLobby() {
        val viewModel = newViewModel()
        val chosen = viewModel.resolveQuickPlayRuleset()
        for (variant in listOf(LobbyGameVariant.SHIFTY, LobbyGameVariant.ITEM_MODE)) {
            viewModel.setLobbyGameVariant(variant)
            viewModel.startCustomizedQuickPlay()
            val match = viewModel.match()
            assertEquals("$variant", 0, match.ruleset.shiftyIntervalTurns)
            assertEquals("$variant", chosen.boardWidth, match.ruleset.boardWidth)
            assertFalse("$variant", viewModel.uiState.value.itemModeBusy)
            assertNull("$variant", viewModel.uiState.value.itemModeSession)
            viewModel.editState { it.copy(activeMatch = null) }
        }
    }

    @Test
    fun anItemModeGameThatArrivesIsAlsoTheModeTheLobbyShows() {
        val sender = newViewModel()
        sender.setConnectionMode(ConnectionMode.SMS_MMS_RCS)
        sender.updateLobbySeats(
            listOf(
                PlayerSeat(0, "remote-human-1", "Ben", PlayerKind.HUMAN),
                PlayerSeat(1, sender.uiState.value.profile.publicKeyHex, "Ana", PlayerKind.HUMAN)
            )
        )
        sender.startLobbyItemModeMatch()
        waitFor("the game") { sender.uiState.value.itemModeSession != null && !sender.uiState.value.itemModeBusy }
        val code = sender.exportActiveItemModeMessageTurn()!!.first

        val receiver = newViewModel()
        assertEquals(LobbyGameVariant.STANDARD, receiver.uiState.value.lobbyGameVariant)
        assertTrue(receiver.importItemModeTurnCode(code))
        assertTrue(receiver.uiState.value.lobbyItemModeEnabled)
        assertEquals(LobbyGameVariant.ITEM_MODE, receiver.uiState.value.lobbyGameVariant)
    }

    @Test
    fun aHintThatTakesABlankOffTheBoardCanBePlayed() {
        val viewModel = newViewModel()
        viewModel.setConnectionMode(ConnectionMode.PASS_AND_PLAY)
        viewModel.updateLobbySeats(
            listOf(
                PlayerSeat(0, viewModel.uiState.value.profile.publicKeyHex, "Ana", PlayerKind.HUMAN),
                PlayerSeat(1, "local-human-1", "Ben", PlayerKind.HUMAN)
            )
        )
        viewModel.startLocalMatch(rulesetOverride = Ruleset.classic().copy(id = "steal", allowStealBlank = true))
        // VAV with a blank for its first V. No word takes Ana's V as it is, so she must swap it for the blank.
        val blank = Tile(901, "", 0, isBlank = true, assignedBlankSymbol = "V")
        val onBoard = listOf(blank, Tile(902, "A", 1), Tile(903, "V", 4))
            .mapIndexed { i, tile -> PlacedTile(Coord(6 + i, 7), tile, placedOnTurn = 1) }
            .associateBy { it.coord }
        viewModel.editState { ui ->
            val match = ui.activeMatch!!
            ui.copy(
                activeMatch = match.copy(
                    board = match.board.copy(placedTiles = onBoard),
                    racks = match.racks + (0 to listOf(Tile(904, "V", 4))),
                    rackCounts = match.rackCounts + (0 to 1)
                )
            )
        }

        viewModel.requestSoloHint()
        waitFor("the hint") { !viewModel.uiState.value.hintLoading }
        val hint = viewModel.uiState.value.activeHint!!
        assertEquals(listOf(BlankExchange(Coord(6, 7), 904)), hint.blankExchanges)
        viewModel.applySoloHintToDraft()
        assertEquals(hint.placements.size, viewModel.uiState.value.draftPlacements.size)
        viewModel.submitDraftPlay()

        val after = viewModel.match()
        assertEquals("The play counts", hint.score, after.scores[0])
        assertEquals(904, after.board.tileAt(Coord(6, 7))!!.tile.id)
        assertEquals(1, after.activeSeatIndex)
    }

    @Test
    fun theComputersMoveStaysInTheGameItThoughtAbout() {
        val viewModel = newViewModel()
        fun computersTurn(rack: String, matchId: String): MatchState {
            viewModel.startQuickMatchVsAi(3)
            val match = viewModel.match()
            return match.copy(
                matchId = matchId,
                activeSeatIndex = 1,
                racks = match.racks + (1 to tiles(rack, 800)),
                rackCounts = match.rackCounts + (1 to rack.length),
                remainingBagCount = 0
            )
        }
        // With VVVV and no tiles left to swap, the computer can only pass.
        val stuck = computersTurn("VVVV", "stuck")
        val playable = computersTurn("CATERS", "playable")
        val storage = com.competitivewords.app.data.LocalStorageRepository(ApplicationProvider.getApplicationContext<Application>())
        storage.saveActiveMatch(stuck, remainingBagTiles = emptyList())
        storage.saveActiveMatch(playable, remainingBagTiles = emptyList())

        assertTrue(viewModel.resumeSavedMatch("stuck"))
        assertTrue(viewModel.resumeSavedMatch("playable"))
        waitFor("the computer's move") { viewModel.match().turnHistory.isNotEmpty() }
        assertEquals("playable", viewModel.match().matchId)
        assertTrue("${viewModel.match().turnHistory}", viewModel.match().turnHistory.single().action is TurnAction.PlayWords)
    }
}
