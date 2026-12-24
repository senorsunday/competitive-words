package com.competitivewords.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.core.model.MatchClockConfig
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Turns the match screen must refuse, or leave to the player on the other device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MatchTurnGuardsRobolectricTest {

    private fun viewModelInMatch(ruleset: Ruleset, mode: ConnectionMode, guestId: String): AppViewModel {
        val viewModel = AppViewModel(ApplicationProvider.getApplicationContext<Application>())
        val me = viewModel.uiState.value.profile
        viewModel.setConnectionMode(mode)
        viewModel.updateLobbySeats(
            listOf(
                PlayerSeat(0, me.publicKeyHex, "Ana", PlayerKind.HUMAN),
                PlayerSeat(1, guestId, "Ben", PlayerKind.HUMAN)
            )
        )
        viewModel.startLocalMatch(rulesetOverride = ruleset)
        return viewModel
    }

    private fun AppViewModel.match() = uiState.value.activeMatch!!

    @Test
    fun swappingMoreTilesThanTheBagHoldsIsRefused() {
        // A 5x5 board has 20 tiles, so 6 are left after both racks are dealt.
        val ruleset = Ruleset.classic().copy(id = "small", boardWidth = 5, boardHeight = 5, minBagSizeForSwap = 3)
        val viewModel = viewModelInMatch(ruleset, ConnectionMode.PASS_AND_PLAY, "guest-local")
        val before = viewModel.match()
        assertEquals(6, before.remainingBagCount)
        val rackIds = before.racks.getValue(0).map { it.id }

        viewModel.swapAllOrSelectedTiles(rackIds)
        assertEquals("The turn must not be used up", before.turnNumber, viewModel.match().turnNumber)
        assertEquals(rackIds, viewModel.match().racks.getValue(0).map { it.id })

        viewModel.swapAllOrSelectedTiles(rackIds.take(6))
        assertEquals(before.turnNumber + 1, viewModel.match().turnNumber)

        // Ben can't hand in Ana's tiles, as could happen when her clock ran out while she was choosing.
        val bensTurn = viewModel.match()
        viewModel.swapAllOrSelectedTiles(listOf(bensTurn.racks.getValue(0).first().id))
        assertEquals(bensTurn.turnNumber, viewModel.match().turnNumber)
    }

    @Test
    fun theOpponentsClockOnlyRunsOnTheirOwnDevice() {
        val ruleset = Ruleset.classic().copy(
            id = "clocked",
            matchClock = MatchClockConfig(mode = MatchClockMode.PER_TURN, perTurnSeconds = 30)
        )
        val viewModel = viewModelInMatch(ruleset, ConnectionMode.SMS_MMS_RCS, "remote-human-1")
        val clock = { seat: Int -> viewModel.match().remainingClockMillis.getValue(seat) }

        val mine = clock(0)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertEquals("My own clock must run", true, clock(0) < mine)

        viewModel.passTurn()
        val theirs = viewModel.match()
        assertEquals(1, theirs.activeSeatIndex)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(90))
        assertEquals("Their turn must still be waiting for them", theirs.turnNumber, viewModel.match().turnNumber)
        assertEquals(theirs.remainingClockMillis, viewModel.match().remainingClockMillis)
    }
}
