package com.competitivewords.app.ui

import android.app.Application
import android.os.Looper
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.JoinInviteCodec.JoinChannel
import com.competitivewords.core.util.JoinInviteCodec.JoinInvite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Invites, links and Back lead to the screen the player expects. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InvitesAndLinksRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun newViewModel() = AppViewModel(app)

    private fun AppViewModel.startGameWithFriend(): String {
        setConnectionMode(ConnectionMode.PASS_AND_PLAY)
        updateLobbySeats(
            listOf(
                PlayerSeat(0, uiState.value.profile.publicKeyHex, "Ana", PlayerKind.HUMAN),
                PlayerSeat(1, "local-human-1", "Ben", PlayerKind.HUMAN)
            )
        )
        startLocalMatch()
        return uiState.value.activeMatch!!.matchId
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out waiting for $what", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @Test
    fun anInviteJoinsTheOpenGameOnlyWhenItNamesIt() {
        val vm = newViewModel()
        val open = vm.startGameWithFriend()
        val invite = JoinInvite(channel = JoinChannel.SMS_MMS_RCS, hostName = "Sam")

        assertEquals("lobby", vm.applyJoinInvite(invite))
        assertEquals("lobby", vm.applyJoinInvite(invite.copy(sessionId = "somebody-elses-match")))
        assertEquals("The open game is untouched", open, vm.uiState.value.activeMatch?.matchId)
        assertEquals("match", vm.applyJoinInvite(invite.copy(sessionId = open)))
    }

    @Test
    fun anInviteToASavedGameOpensThatGame() {
        val vm = newViewModel()
        val first = vm.startGameWithFriend()
        val second = vm.startGameWithFriend()
        assertNotEquals(first, second)

        assertEquals("match", vm.applyJoinInvite(JoinInvite(channel = JoinChannel.SMS_MMS_RCS, sessionId = first)))
        assertEquals(first, vm.uiState.value.activeMatch?.matchId)
    }

    @Test
    fun aLobbyInviteDoesNotNameTheGameBehindIt() {
        val vm = newViewModel()
        val open = vm.startGameWithFriend()
        assertEquals("", vm.buildJoinInviteForCurrentLobby(newRoom = true).sessionId)
        assertEquals("Moving a running game does", open, vm.buildJoinInviteForCurrentLobby().sessionId)
    }

    @Test
    fun aLinkThatCannotBeOpenedSaysSo() {
        val vm = newViewModel()
        val said = mutableListOf<String>()
        assertNull(vm.importOrExplain({ said += it }) { vm.applyJoinInvitePayload("not a code") })
        assertEquals(listOf(app.getString(R.string.link_open_failed)), said)

        // An import that knows more than that gets its own words through.
        assertNull(vm.importOrExplain({ said += it }) { vm.importMessageTurnRoute("CWT1:abcdefgh12") })
        assertEquals(2, said.size)
        assertNotEquals(said[0], said[1])

        assertEquals("ok", vm.importOrExplain({ said += it }) { "ok" })
        assertEquals(2, said.size)
    }

    @Test
    fun aCloudInviteNamesItsHost() {
        val vm = newViewModel()
        val code = JoinInviteCodec.encode(JoinInvite(channel = JoinChannel.FIREBASE_CLOUD, hostName = "Sam", roomCode = "ABC123"))
        assertTrue(vm.isCloudRoomInvite(code))
        assertEquals("Sam", vm.cloudInviteHostName(code))
    }

    @Test
    fun androidBringsBackTheMatchThatWasOnScreen() {
        val before = newViewModel()
        val withFriend = before.startGameWithFriend()
        before.startQuickMatchVsAi(3)
        val onScreen = before.uiState.value.activeMatch!!.matchId
        assertNotEquals(withFriend, onScreen)

        val after = newViewModel()
        assertNotEquals(before.instanceId, after.instanceId)
        var gone = false
        after.reopenMatchAfterRestart(onScreen) { gone = true }
        waitFor("the match") { after.uiState.value.activeMatch != null }
        assertEquals(onScreen, after.uiState.value.activeMatch?.matchId)
        assertFalse(gone)

        val later = newViewModel()
        later.reopenMatchAfterRestart("deleted-match") { gone = true }
        waitFor("the answer") { gone }
    }

    @Test
    fun noScreenIsStackedTwice() {
        lateinit var controller: NavHostController
        composeRule.setContent {
            controller = rememberNavController()
            NavHost(controller, startDestination = "home") {
                for (route in listOf("home", "lobby", "match", "finished/{matchId}")) composable(route) { Text(route) }
            }
        }
        composeRule.runOnIdle {
            val nav = AppNavigator(controller)
            nav.navigate("lobby")
            nav.navigate("match")
            nav.navigate("match")
            nav.navigate("lobby")
            assertEquals("lobby", nav.currentRoute)
            nav.navigate("finished/a")
            nav.navigate("finished/b")
            assertEquals("Another game's replay takes the place of the first", "finished/b", nav.currentRoute)
            assertTrue(nav.popBackStack())
            assertEquals("lobby", nav.currentRoute)
            assertTrue(nav.popBackStack())
            assertEquals("home", nav.currentRoute)
            assertFalse("Home stays", nav.popBackStack())
            assertEquals("home", nav.currentRoute)
        }
    }

    @Test
    fun theLobbyOpensOnlyAMatchThatStartsWhileItIsOpen() {
        val vm = newViewModel()
        vm.startGameWithFriend()
        val running = vm.uiState.value.activeMatch!!
        var state by mutableStateOf(vm.uiState.value.copy(liveP2pMatchId = running.matchId))
        var opened = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                CompetitiveWordsTheme {
                    LobbyScreen(uiState = state, viewModel = vm, onBack = {}, onMatchStarted = { opened++ })
                }
            }
        }
        settleFrames()
        assertEquals("The running match stays behind the lobby", 0, opened)

        composeRule.runOnUiThread {
            state = state.copy(liveP2pMatchId = "next", activeMatch = running.copy(matchId = "next"))
        }
        settleFrames()
        assertEquals(1, opened)
    }

    private fun settleFrames() {
        composeRule.mainClock.advanceTimeBy(250L)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idle()
    }
}
