package com.competitivewords.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.data.QuickPlaySettings
import com.competitivewords.app.ui.AppUiState
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.model.BlankExchange
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchClockConfig
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Leaving, resuming, rematching and sharing a phone in the middle of a game. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SavedAndSharedGamesRobolectricTest {

    private fun newViewModel() = AppViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun AppViewModel.seats(vararg otherIds: String): List<PlayerSeat> =
        listOf(PlayerSeat(0, uiState.value.profile.publicKeyHex, "Ana", PlayerKind.HUMAN)) +
            otherIds.mapIndexed { i, id -> PlayerSeat(i + 1, id, "Guest ${i + 1}", PlayerKind.HUMAN) }

    private fun AppViewModel.match() = uiState.value.activeMatch!!

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out waiting for $what", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @Test
    fun leavingAGrowingBoardGameWhileTheComputerThinksKeepsItClosed() {
        val viewModel = newViewModel()
        viewModel.startGrowingBoardSession(GrowingBoardEngine.GrowingBoardMode.COMPETITIVE, playerCount = 2, humanCount = 1)
        waitFor("the game") { viewModel.uiState.value.growingBoardSession != null && !viewModel.uiState.value.growingBoardBusy }
        val session = viewModel.uiState.value.growingBoardSession!!
        val computersTurn = session.copy(activeSeatIndex = session.seats.first { it.kind == PlayerKind.AI }.seatIndex)
        viewModel.editState { it.copy(growingBoardSession = computersTurn) }

        viewModel.stepGrowingBoardAiTurn()
        assertTrue(viewModel.uiState.value.growingBoardBusy)
        viewModel.clearGrowingBoardSession()
        Thread.sleep(4_000)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(viewModel.uiState.value.growingBoardSession)

        viewModel.editState { it.copy(growingBoardSession = computersTurn) }
        viewModel.stepGrowingBoardAiTurn()
        waitFor("the computer's move") { !viewModel.uiState.value.growingBoardBusy }
        assertNotEquals("Staying in the game still lets it move", computersTurn, viewModel.uiState.value.growingBoardSession)
    }

    @Test
    fun twoPlayersOnOnePhoneBothGetTheirGrowingBoardTurn() {
        val viewModel = newViewModel()
        viewModel.setConnectionMode(ConnectionMode.LAN_WIFI)
        viewModel.setLobbyGrowingBoardMode(GrowingBoardEngine.GrowingBoardMode.COMPETITIVE)
        viewModel.updateLobbySeats(viewModel.seats("local-human-1", "nearby-human-2"))
        viewModel.startLobbyGrowingBoardMatch()
        waitFor("the game") { viewModel.uiState.value.growingBoardSession != null && !viewModel.uiState.value.growingBoardBusy }
        val session = viewModel.uiState.value.growingBoardSession!!
        assertEquals(setOf(0, 1), viewModel.seatsSharingThisPhone(session.seats))
        for (seat in 0..2) {
            val turn = session.copy(activeSeatIndex = seat)
            assertEquals("Seat $seat", seat != 2, viewModel.isLocalGrowingBoardPlayersTurn(turn))
            if (seat != 2) assertEquals(seat, viewModel.resolveGrowingBoardViewingSeat(turn))
        }
        assertEquals("On the other phone only their own seat counts", emptySet<Int>(),
            newViewModelWithOtherProfile(viewModel).seatsSharingThisPhone(session.seats))
    }

    private fun newViewModelWithOtherProfile(viewModel: AppViewModel): AppViewModel {
        viewModel.editState { it.copy(profile = it.profile.copy(publicKeyHex = "f".repeat(64))) }
        return viewModel
    }

    @Test
    fun twoPlayersOnOnePhoneBothGetTheirItemModeTurnBehindACover() {
        val viewModel = newViewModel()
        viewModel.setConnectionMode(ConnectionMode.LAN_WIFI)
        viewModel.updateLobbySeats(viewModel.seats("local-human-1", "nearby-human-2"))
        viewModel.startLobbyItemModeMatch()
        waitFor("the game") { viewModel.uiState.value.itemModeSession != null && !viewModel.uiState.value.itemModeBusy }
        assertNull("Ana started it, so nothing is hidden", viewModel.uiState.value.itemModeHandoffSeatName)

        viewModel.passItemModeTurn()
        waitFor("the next turn") { viewModel.uiState.value.itemModeSession!!.activeSeatIndex == 1 }
        val session = viewModel.uiState.value.itemModeSession!!
        assertTrue(viewModel.isLocalItemModePlayersTurn(session))
        assertEquals(1, viewModel.resolveItemModeViewingSeat(session))
        assertEquals("Progress still belongs to Ana", 0, viewModel.resolveItemModeProgressSeat(session))
        assertEquals("Guest 1", viewModel.uiState.value.itemModeHandoffSeatName)

        viewModel.dismissItemModeHandoff()
        viewModel.passItemModeTurn()
        waitFor("the other phone's turn") { viewModel.uiState.value.itemModeSession!!.activeSeatIndex == 2 }
        assertFalse(viewModel.isLocalItemModePlayersTurn(viewModel.uiState.value.itemModeSession!!))
        assertNull(viewModel.uiState.value.itemModeHandoffSeatName)
    }

    @Test
    fun aRematchOfAMessageGameIsSentByMessageToo() {
        val viewModel = newViewModel()
        viewModel.setConnectionMode(ConnectionMode.SMS_MMS_RCS)
        viewModel.updateLobbySeats(viewModel.seats("remote-human-1"))
        viewModel.startLocalMatch()
        val first = viewModel.match()
        viewModel.resignActiveSeat()
        assertEquals(MatchStatus.FINISHED, viewModel.match().status)

        viewModel.rematchCurrentMatch()
        val rematch = viewModel.match()
        assertNotEquals(first.matchId, rematch.matchId)
        assertEquals(ConnectionMode.SMS_MMS_RCS, viewModel.uiState.value.connectionMode)
        assertNotNull(rematch.bagSeed)
        assertTrue(viewModel.isLocalHumansTurn(rematch))
        viewModel.passTurn()
        assertEquals(1, viewModel.match().activeSeatIndex)
        assertFalse("Their turn is played on their phone", viewModel.isLocalHumansTurn(viewModel.match()))
        assertNotNull(viewModel.exportActiveMatchMessageTurn())
    }

    @Test
    fun replayingAMessageGameFromHistoryLetsThisPhonePlayEverySeat() {
        val viewModel = newViewModel()
        viewModel.setConnectionMode(ConnectionMode.SMS_MMS_RCS)
        viewModel.updateLobbySeats(viewModel.seats("remote-human-1"))
        viewModel.startLocalMatch()
        viewModel.resignActiveSeat()
        val entry = viewModel.uiState.value.matchHistory.first()

        assertTrue(viewModel.replayHistoryMatchWithSameTiles(entry))
        viewModel.passTurn()
        assertEquals(1, viewModel.match().activeSeatIndex)
        assertTrue(viewModel.isLocalHumansTurn(viewModel.match()))
    }

    @Test
    fun runningOutOfTimeForgetsTheBlankYouWereAboutToTake() {
        val viewModel = newViewModel()
        viewModel.setConnectionMode(ConnectionMode.PASS_AND_PLAY)
        viewModel.updateLobbySeats(viewModel.seats("local-human-1"))
        viewModel.startLocalMatch(
            Ruleset.classic().copy(
                id = "steal",
                allowStealBlank = true,
                matchClock = MatchClockConfig(mode = MatchClockMode.PER_TURN, perTurnSeconds = 30)
            )
        )
        viewModel.editState { it.copy(draftBlankExchanges = listOf(BlankExchange(Coord(7, 7), 1))) }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(35))
        assertEquals(1, viewModel.match().activeSeatIndex)
        assertEquals(emptyList<BlankExchange>(), viewModel.uiState.value.draftBlankExchanges)
    }

    @Test
    fun aSeriesIgnoresMatchesStartedForSomethingElse() {
        val viewModel = newViewModel()
        viewModel.startBestOf3Series(3)
        val seriesGame = viewModel.match().matchId
        assertTrue(viewModel.uiState.value.activeSeries!!.includes(seriesGame))

        viewModel.updateLobbySeats(viewModel.seats("local-human-1"))
        viewModel.startLocalMatch()
        viewModel.resignActiveSeat()
        assertEquals(0, viewModel.uiState.value.activeSeries!!.gamesPlayed)

        assertTrue(viewModel.resumeSavedMatch(seriesGame))
        viewModel.resignActiveSeat()
        assertEquals(1, viewModel.uiState.value.activeSeries!!.opponentWins)
        viewModel.rematchCurrentMatch()
        assertTrue(viewModel.uiState.value.activeSeries!!.includes(viewModel.match().matchId))
        viewModel.resignActiveSeat()
        assertTrue(viewModel.uiState.value.activeSeries!!.isComplete)
    }

    @Test
    fun resumingAPassAndPlayGameCoversTheRackFirst() {
        val viewModel = newViewModel()
        viewModel.setConnectionMode(ConnectionMode.PASS_AND_PLAY)
        viewModel.updateLobbySeats(viewModel.seats("local-human-1"))
        viewModel.startLocalMatch()
        viewModel.passTurn()
        viewModel.dismissHandoffScreen()
        val matchId = viewModel.match().matchId

        val reopened = newViewModel()
        assertTrue(reopened.resumeSavedMatch(matchId))
        assertEquals("Guest 1", reopened.uiState.value.handoffSeatName)

        reopened.startQuickMatchVsAi(3)
        val solo = reopened.match().matchId
        assertTrue(reopened.resumeSavedMatch(solo))
        assertNull("Nobody else is playing", reopened.uiState.value.handoffSeatName)
    }

    @Test
    fun quickPlayInAnotherLanguageUsesThatLanguagesTiles() {
        val viewModel = newViewModel()
        val english = Ruleset.classic().copy(id = "mine", customTileDistribution = LanguageRegistry.ENGLISH.distribution)
        viewModel.editState { it.copy(savedRulesets = listOf(english)) }
        val spanish = viewModel.resolveQuickPlayRuleset(QuickPlaySettings(rulesetId = "mine", languageCode = "es"))
        assertEquals(listOf("es"), spanish.languageCodes)
        assertNull(spanish.customTileDistribution)
        val same = viewModel.resolveQuickPlayRuleset(QuickPlaySettings(rulesetId = "mine", languageCode = "en"))
        assertNotNull(same.customTileDistribution)
    }

    private fun AppViewModel.editState(change: (AppUiState) -> AppUiState) {
        val field = AppViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(this) as MutableStateFlow<AppUiState>
        flow.value = change(flow.value)
    }
}
