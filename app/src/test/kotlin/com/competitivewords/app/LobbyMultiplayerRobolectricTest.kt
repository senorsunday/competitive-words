package com.competitivewords.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.seatsForNextLiveGame
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.ChallengePolicy
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.WordOverrideList
import com.competitivewords.core.protocol.P2pMatchSession
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.ReliablePeerTransport
import com.competitivewords.core.util.MessageTurnCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Matches between devices: starting one from the lobby, and finishing one on the other device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LobbyMultiplayerRobolectricTest {

    private class Phone(override val localPeerId: String) : PeerTransport {
        lateinit var other: Phone
        private var onMessage: (String, PeerMessage) -> Unit = { _, _ -> }
        private var onConnection: (String, Boolean) -> Unit = { _, _ -> }
        var connected = false
            private set

        override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
            if (connected && targetPeerId == other.localPeerId) other.onMessage(localPeerId, message)
        }

        override fun broadcast(message: PeerMessage) = sendToPeer(other.localPeerId, message)
        override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { onMessage = listener }
        override fun setConnectionListener(listener: (String, Boolean) -> Unit) { onConnection = listener }
        override fun connectedPeerIds(): Set<String> = if (connected) setOf(other.localPeerId) else emptySet()

        fun connect() {
            connected = true
            other.connected = true
            onConnection(other.localPeerId, true)
            other.onConnection(localPeerId, true)
        }

        fun disconnect() {
            connected = false
            other.connected = false
            onConnection(other.localPeerId, false)
            other.onConnection(localPeerId, false)
        }
    }

    private val application get() = ApplicationProvider.getApplicationContext<Application>()

    private fun AppViewModel.seats(guest: PlayerSeat) =
        listOf(PlayerSeat(0, uiState.value.profile.publicKeyHex, "Ana", PlayerKind.HUMAN), guest)

    private fun AppViewModel.startSoloGame(): String {
        setConnectionMode(ConnectionMode.PASS_AND_PLAY)
        updateLobbySeats(seats(PlayerSeat(1, "local-human-1", "Ben", PlayerKind.HUMAN)))
        startLocalMatch()
        assertTrue("Sharing a phone never counts for Elo", isUnratedMatch(uiState.value.activeMatch!!))
        return uiState.value.activeMatch!!.matchId
    }

    private fun AppViewModel.attach(transport: PeerTransport) {
        AppViewModel::class.java
            .getDeclaredMethod("attachP2pSession", PeerTransport::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(this, transport, false)
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out waiting for $what", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
    }

    @Test
    fun startingALanLobbyDealsTheMatchToTheConnectedPhone() {
        val viewModel = AppViewModel(application)
        val soloMatchId = viewModel.startSoloGame()
        val guestProfile = Ed25519.createProfile("Ben")
        val host = Phone(viewModel.uiState.value.profile.publicKeyHex)
        val guest = Phone(guestProfile.publicKeyHex)
        host.other = guest
        guest.other = host

        viewModel.setConnectionMode(ConnectionMode.LAN_WIFI)
        viewModel.updateLobbySeats(viewModel.seats(PlayerSeat(1, "nearby-human-1", "Player 2", PlayerKind.HUMAN)))
        viewModel.attach(host)
        val lexicons = LexiconPackRepository(application)
        val guestSession = P2pMatchSession(
            profile = guestProfile,
            transport = ReliablePeerTransport(
                guest,
                com.competitivewords.app.network.WireCodec::encode,
                com.competitivewords.app.network.WireCodec::decode
            ),
            lexicon = lexicons.buildCompositeLexicon(emptyList(), false, WordOverrideList("none", "None")),
            localLexiconChecksums = lexicons.installedChecksums()
        )

        assertFalse(viewModel.startLobbyMatch())
        assertEquals("Nobody is connected yet", soloMatchId, viewModel.uiState.value.activeMatch?.matchId)
        assertNotNull(viewModel.uiState.value.statusMessage)

        host.connect()
        assertEquals("Connecting must not disturb the solo game", soloMatchId, viewModel.uiState.value.activeMatch?.matchId)
        assertFalse(viewModel.startLobbyMatch())
        waitFor("both phones to be dealt in") {
            guestSession.state?.racks?.get(1)?.size == 7 &&
                viewModel.uiState.value.activeMatch?.let { it.matchId != soloMatchId && it.racks[0]?.size == 7 } == true
        }

        val match = viewModel.uiState.value.activeMatch!!
        assertEquals(guestSession.state?.matchId, match.matchId)
        assertEquals("The lobby opens the match from this id", match.matchId, viewModel.uiState.value.liveP2pMatchId)
        assertEquals(guestProfile.publicKeyHex, match.seats[1].playerId)
        assertEquals("Ben", match.seats[1].displayName)

        assertFalse("A live match counts for Elo", viewModel.isUnratedMatch(match))
        guestSession.submitLocalResign(1)
        waitFor("the finished match to be recorded") {
            LocalStorageRepository(application).loadHistory().any { it.matchId == match.matchId && it.isFairForElo }
        }
    }

    @Test
    fun playersStayTogetherAfterALiveMatch() {
        val viewModel = AppViewModel(application)
        val myId = viewModel.uiState.value.profile.publicKeyHex
        val guestProfile = Ed25519.createProfile("Ben")
        val host = Phone(myId)
        val guest = Phone(guestProfile.publicKeyHex)
        host.other = guest
        guest.other = host
        viewModel.setConnectionMode(ConnectionMode.LAN_WIFI)
        viewModel.updateLobbySeats(viewModel.seats(PlayerSeat(1, "nearby-human-1", "Player 2", PlayerKind.HUMAN)))
        viewModel.attach(host)
        val lexicons = LexiconPackRepository(application)
        val guestSession = P2pMatchSession(
            profile = guestProfile,
            transport = ReliablePeerTransport(
                guest,
                com.competitivewords.app.network.WireCodec::encode,
                com.competitivewords.app.network.WireCodec::decode
            ),
            lexicon = lexicons.buildCompositeLexicon(emptyList(), false, WordOverrideList("none", "None")),
            localLexiconChecksums = lexicons.installedChecksums()
        )
        val state = { viewModel.uiState.value }
        fun waitOnMain(what: String, condition: () -> Boolean) = waitFor(what) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
        fun waitForNewMatch(after: String?): String {
            waitOnMain("both phones to be dealt in") {
                val dealt = guestSession.state
                dealt != null && dealt.matchId != after && dealt.racks[1]?.size == 7 &&
                    state().activeMatch?.let { it.matchId == dealt.matchId && it.racks[0]?.size == 7 } == true
            }
            return state().activeMatch!!.matchId
        }
        fun finishMatch() {
            guestSession.submitLocalResign(1)
            waitOnMain("the match to end on both phones") {
                state().activeMatch?.status == MatchStatus.FINISHED && guestSession.isMatchOver
            }
        }

        host.connect()
        waitOnMain("Ben's name") { state().liveLobbyPeers == mapOf(guestProfile.publicKeyHex to "Ben") }
        viewModel.startLobbyMatch()
        val first = waitForNewMatch(after = null)
        assertFalse("Not while it's being played", viewModel.canRematch(state().activeMatch!!))
        assertFalse(viewModel.canReturnToLobby(state().activeMatch!!))

        // A rematch over the same connection.
        finishMatch()
        assertTrue(viewModel.canRematch(state().activeMatch!!))
        assertTrue(viewModel.canReturnToLobby(state().activeMatch!!))
        viewModel.rematchCurrentMatch()
        val second = waitForNewMatch(after = first)
        assertEquals("The lobby opens the match from this id", second, state().liveP2pMatchId)

        // Back to the lobby, and a different game from there.
        finishMatch()
        viewModel.returnToLobby()
        assertEquals(listOf(myId, guestProfile.publicKeyHex), state().lobbySeats.map { it.playerId })
        viewModel.setLobbyGameVariant(com.competitivewords.app.ui.LobbyGameVariant.SHIFTY)
        viewModel.startLobbyMatch()
        waitForNewMatch(after = second)
        assertTrue(state().activeMatch!!.ruleset.shiftyIntervalTurns > 0)

        // Ben leaves: nobody is left to play, and his seat goes. When he returns, he is seated again.
        finishMatch()
        host.disconnect()
        waitOnMain("Ben to be gone") { state().liveLobbyPeers.isEmpty() }
        assertFalse(viewModel.canRematch(state().activeMatch!!))
        assertEquals(listOf(myId), state().lobbySeats.map { it.playerId })
        host.connect()
        waitOnMain("Ben to be back") { state().lobbySeats.size == 2 }
        assertTrue(viewModel.canRematch(state().activeMatch!!))

        // Starting a game of my own takes me out of the group.
        val soloMatchId = viewModel.startSoloGame()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(state().liveLobbyPeers.isEmpty())
        assertEquals(soloMatchId, state().activeMatch?.matchId)
        assertFalse(viewModel.canReturnToLobby(ConnectionMode.LAN_WIFI))
    }

    @Test
    fun seatsForTheNextLiveGameFollowWhoIsStillHere() {
        val me = PlayerSeat(1, "me", "Ana", PlayerKind.HUMAN)
        val ben = PlayerSeat(0, "ben", "Ben", PlayerKind.HUMAN)
        val gone = PlayerSeat(2, "cy", "Cy", PlayerKind.HUMAN)
        val bot = PlayerSeat(3, "ai-3", "Bot", PlayerKind.AI, aiTier = 4, aiRunnerPeerId = "cy")

        assertEquals(
            listOf(
                ben, me,
                PlayerSeat(2, "dee", "Dee", PlayerKind.HUMAN),
                bot.copy(aiRunnerPeerId = "me")
            ),
            seatsForNextLiveGame(listOf(ben, me, gone, bot), "me", "Ana", mapOf("dee" to "Dee", "ben" to ""))
        )
        assertEquals(
            "Everyone left",
            listOf(me.copy(seatIndex = 0)),
            seatsForNextLiveGame(listOf(ben, me, gone), "me", "Ana", emptyMap())
        )
        assertEquals(
            "People come before computers",
            listOf("me", "a", "b", "c"),
            seatsForNextLiveGame(listOf(me, bot), "me", "Ana", mapOf("c" to "C", "b" to "B", "a" to "A")).map { it.playerId }
        )
    }

    @Test
    fun theWebHostTakesItsBrowserPlayersBackToTheLobby() {
        val viewModel = AppViewModel(application)
        val bridge = AppViewModel::class.java.getDeclaredMethod("createWebHostBridge")
            .apply { isAccessible = true }
            .invoke(viewModel) as WebHostBridge
        viewModel.setConnectionMode(ConnectionMode.LOCAL_WEB_HOST)
        viewModel.updateLobbySeats(viewModel.seats(PlayerSeat(1, "web-1", "Ben", PlayerKind.HUMAN)))
        viewModel.startLocalMatch()
        viewModel.resignActiveSeat()
        assertEquals(MatchStatus.FINISHED, bridge.currentMatchState()?.status)

        viewModel.returnToLobby()
        assertNull("Browsers show the lobby again", bridge.currentMatchState())
        assertEquals(listOf("Ana", "Ben"), bridge.currentLobbySnapshot().seats.map { it.displayName })
    }

    /** Drafts a word on the center row that the dictionary doesn't know. */
    private fun AppViewModel.draftFakeWord(lexicon: CompositeLexicon) {
        val match = uiState.value.activeMatch!!
        val rack = match.racks.getValue(match.activeSeatIndex).filterNot { it.isBlank }
        val word = generateSequence { rack.shuffled().take(4) }.first { !lexicon.isValidWord(it.joinToString("") { t -> t.symbol }) }
        val center = match.board.startZone.squares().first()
        word.forEachIndexed { i, tile -> placeRackTileAtCoord(tile, Coord(center.x + i, center.y), advanceCursor = false) }
        assertEquals(4, uiState.value.draftPlacements.size)
    }

    @Test
    fun challengesInALiveMatchReachBothPhones() {
        val viewModel = AppViewModel(application)
        val guestProfile = Ed25519.createProfile("Ben")
        val host = Phone(viewModel.uiState.value.profile.publicKeyHex)
        val guest = Phone(guestProfile.publicKeyHex)
        host.other = guest
        guest.other = host
        viewModel.selectRuleset(
            Ruleset.classic().copy(id = "live", challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE, handicapBlankDeficit = 40)
        )
        viewModel.setConnectionMode(ConnectionMode.LAN_WIFI)
        viewModel.updateLobbySeats(viewModel.seats(PlayerSeat(1, "nearby-human-1", "Player 2", PlayerKind.HUMAN)))
        viewModel.attach(host)
        val lexicons = LexiconPackRepository(application)
        val lexicon = lexicons.buildCompositeLexicon(emptyList(), false, WordOverrideList("none", "None"))
        val guestSession = P2pMatchSession(
            profile = guestProfile,
            transport = ReliablePeerTransport(
                guest,
                com.competitivewords.app.network.WireCodec::encode,
                com.competitivewords.app.network.WireCodec::decode
            ),
            lexicon = lexicon,
            localLexiconChecksums = lexicons.installedChecksums()
        )
        host.connect()
        assertFalse(viewModel.startLobbyMatch())
        waitFor("both phones to be dealt in") {
            guestSession.state?.racks?.get(1)?.size == 7 && viewModel.uiState.value.activeMatch?.racks?.get(0)?.size == 7
        }
        assertEquals("The catch-up blank stays on", 40, guestSession.ruleset?.handicapBlankDeficit)

        // Ben takes my fake word off both boards.
        viewModel.draftFakeWord(lexicon)
        viewModel.submitDraftPlay()
        waitFor("Ben to see the word") { guestSession.state?.board?.placedTiles?.size == 4 }
        guestSession.submitLocalChallenge(1)
        waitFor("the word to come off my board") { viewModel.uiState.value.activeMatch!!.board.placedTiles.isEmpty() }
        assertEquals(7, viewModel.uiState.value.activeMatch!!.racks.getValue(0).size)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(viewModel.uiState.value.statusMessage.orEmpty().startsWith("Challenge upheld"))

        // And I take his off with the match screen's Challenge button.
        val his = guestSession.state!!
        val center = his.board.startZone.squares().first()
        val word = generateSequence { his.racks.getValue(1).filterNot { it.isBlank }.shuffled().take(4) }
            .first { !lexicon.isValidWord(it.joinToString("") { t -> t.symbol }) }
        guestSession.submitLocalPlayWords(
            1, TurnAction.PlayWords(word.mapIndexed { i, t -> TilePlacementInput(Coord(center.x + i, center.y), t.id) })
        )
        waitFor("his word to reach me") { viewModel.uiState.value.activeMatch!!.board.placedTiles.size == 4 }
        viewModel.challengeLastPlay()
        waitFor("his word to come off his board") { guestSession.state!!.board.placedTiles.isEmpty() }
        assertEquals(0, guestSession.state!!.scores[1])
    }

    @Test
    fun theComputerChallengesAFakeWordAndThenTakesItsTurn() {
        val viewModel = AppViewModel(application)
        viewModel.setConnectionMode(ConnectionMode.PASS_AND_PLAY)
        viewModel.updateLobbySeats(viewModel.seats(PlayerSeat(1, "ai-1", "Bot", PlayerKind.AI, aiTier = 1)))
        viewModel.startLocalMatch(
            rulesetOverride = Ruleset.classic().copy(id = "tournament", challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE)
        )
        val lexicon = LexiconPackRepository(application).buildCompositeLexicon(emptyList(), false, WordOverrideList("none", "None"))
        val before = viewModel.uiState.value.activeMatch!!
        viewModel.draftFakeWord(lexicon)
        val drafted = viewModel.uiState.value.draftPlacements.map { it.tile.id }
        viewModel.submitDraftPlay()
        assertTrue(viewModel.uiState.value.activeMatch!!.scores.getValue(0) > 0)

        waitFor("the computer to challenge and play") {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            viewModel.uiState.value.activeMatch!!.let { it.turnHistory.lastOrNull()?.seatIndex == 1 }
        }
        val after = viewModel.uiState.value.activeMatch!!
        assertEquals("My fake word scores nothing", 0, after.scores[0])
        assertTrue(after.board.placedTiles.values.none { it.tile.id in drafted })
        assertEquals(before.racks.getValue(0).toSet(), after.racks.getValue(0).toSet())
    }

    @Test
    fun onlyPeopleOnTheirOwnConnectedPhonesCanJoinALiveMatch() {
        val me = PlayerSeat(0, "me", "Ana", PlayerKind.HUMAN)
        val placeholder = PlayerSeat(1, "nearby-human-1", "Player 2", PlayerKind.HUMAN)
        val seat = { seats: List<PlayerSeat>, phones: Map<String, String> ->
            AppViewModel.seatConnectedPhones(seats, "me", phones)
        }

        assertEquals(listOf(me, PlayerSeat(1, "ben", "Ben", PlayerKind.HUMAN)), seat(listOf(me, placeholder), mapOf("ben" to "Ben")))
        val cy = PlayerSeat(1, "cy", "Cy", PlayerKind.HUMAN)
        assertEquals(
            "Someone who already has a seat keeps it",
            listOf(me, cy, PlayerSeat(2, "ben", "Ben", PlayerKind.HUMAN)),
            seat(listOf(me, cy, placeholder.copy(seatIndex = 2)), mapOf("ben" to "Ben", "cy" to "Cy"))
        )
        assertNull("Nobody connected", seat(listOf(me, placeholder), emptyMap()))
        assertNull("One phone too many", seat(listOf(me, placeholder), mapOf("ben" to "Ben", "cy" to "Cy")))
        assertNull(
            "A computer player",
            seat(listOf(me, PlayerSeat(1, "ai-1", "Bot", PlayerKind.AI, aiTier = 1)), mapOf("ben" to "Ben"))
        )
        assertNull(
            "Someone sharing this phone",
            seat(listOf(me, PlayerSeat(1, "local-human-1", "Cy", PlayerKind.HUMAN)), mapOf("ben" to "Ben"))
        )
    }

    @Test
    fun browsersReachTheLobbyWhileTheHostHasAnUnfinishedGame() {
        val viewModel = AppViewModel(application)
        val bridge = AppViewModel::class.java.getDeclaredMethod("createWebHostBridge")
            .apply { isAccessible = true }
            .invoke(viewModel) as WebHostBridge
        viewModel.startSoloGame()
        assertNull(bridge.currentMatchState())

        viewModel.setConnectionMode(ConnectionMode.LOCAL_WEB_HOST)
        viewModel.updateLobbySeats(viewModel.seats(PlayerSeat(1, "web-1", "Ben", PlayerKind.HUMAN)))
        viewModel.startLocalMatch()
        assertEquals(viewModel.uiState.value.activeMatch?.matchId, bridge.currentMatchState()?.matchId)
    }

    @Test
    fun aMatchTheOtherPlayerFinishesIsRecordedOnce() {
        val viewModel = AppViewModel(application)
        viewModel.setConnectionMode(ConnectionMode.SMS_MMS_RCS)
        viewModel.updateLobbySeats(viewModel.seats(PlayerSeat(1, "remote-human-1", "Ben", PlayerKind.HUMAN)))
        viewModel.startLocalMatch()
        val started = viewModel.uiState.value.activeMatch!!
        val finished = started.copy(turnNumber = started.turnNumber + 1, status = MatchStatus.FINISHED)
        val code = MessageTurnCodec.encode(finished, emptyList())

        assertTrue(viewModel.importMessageTurn(code))
        viewModel.importMessageTurn(code)

        val storage = LocalStorageRepository(application)
        assertEquals(1, storage.loadHistory().count { it.matchId == started.matchId })
        assertNull("A finished match is not resumable", storage.loadInProgressMatch(started.matchId))
    }

    @Test
    fun aCloudRoomDoesNotReplaceAGameStartedAfterItsLastUpdate() {
        val viewModel = AppViewModel(application)
        val call = { name: String ->
            AppViewModel::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(viewModel)
        }
        viewModel.startSoloGame()
        AppViewModel::class.java.getDeclaredField("gamesWhenRoomAttached")
            .apply { isAccessible = true }
            .set(viewModel, call("gamesOnScreen"))
        assertEquals(false, call("hasMovedOnFromCloudRoom"))

        viewModel.startSoloGame()
        assertEquals(true, call("hasMovedOnFromCloudRoom"))
    }
}
