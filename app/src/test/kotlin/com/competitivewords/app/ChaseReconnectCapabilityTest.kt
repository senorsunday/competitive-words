package com.competitivewords.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.ui.FfaSameRoomState
import com.competitivewords.app.ui.GrowingHardSameRoomCoordinator
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.SameRoomGame
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * A Chase host sends match snapshots only to a connection whose own hello announced Chase, including
 * when a guest reconnects and the old connection's disconnect callback arrives after the new one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChaseReconnectCapabilityTest {

    private class FakeTransport : PeerTransport {
        override val localPeerId = "host"
        val connected = mutableSetOf<String>()
        val sent = mutableListOf<Pair<String, PeerMessage>>()
        lateinit var onMessage: (String, PeerMessage) -> Unit
        lateinit var onConnection: (String, Boolean) -> Unit
        override fun sendToPeer(targetPeerId: String, message: PeerMessage) { sent += targetPeerId to message }
        override fun broadcast(message: PeerMessage) { connected.forEach { sent += it to message } }
        override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) { onMessage = listener }
        override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) { onConnection = listener }
        override fun connectedPeerIds(): Set<String> = connected.toSet()
        fun snapshotsTo(peerId: String) = sent.count { it.first == peerId && it.second is PeerMessage.FfaSnapshotSync }
    }

    private fun hello(caps: Set<String>) = PeerMessage.LobbyHello(
        peerId = "guest",
        displayName = "Guest",
        lexiconChecksums = emptyMap(),
        gameKind = SameRoomGame.GROWING_HARD,
        capabilities = caps
    )

    @Test
    fun reconnectMustAnnounceChaseAgainAndALateDisconnectKeepsTheNewRecord() {
        val session = GrowingBoardEngine.startSession(
            sessionId = "gb-chase-reconnect",
            mode = GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = listOf(
                PlayerSeat(0, "host", "Host", PlayerKind.HUMAN),
                PlayerSeat(1, "guest", "Guest", PlayerKind.HUMAN)
            ),
            hardModeDecay = true,
            lexicon = CompositeLexicon(emptyList(), splitDigraphs = false),
            rng = Random(3),
            decayStyle = GrowingBoardEngine.DecayStyle.CHASE
        )
        val coordinator = GrowingHardSameRoomCoordinator(
            application = ApplicationProvider.getApplicationContext<Application>(),
            localPeerIdProvider = { "host" },
            localPrivateKeyProvider = { null },
            displayNameProvider = { "Host" },
            activeRulesetProvider = { Ruleset.classic() },
            activeLangCodeProvider = { "en" },
            boardThemeNameProvider = { "CLASSIC" },
            tileThemeNameProvider = { "IVORY" },
            installedLexiconsProvider = { emptyList() },
            currentSessionProvider = { session },
            previewProvider = { _, _, _, _ ->
                com.competitivewords.core.engine.MatchEngine.MovePreviewResult.Invalid("stub")
            },
            stopClassicWebHost = {},
            onStateChanged = {},
            onIncomingSession = {},
            onHostActionRequest = { _, _ -> },
            onGuestActionResponse = {},
            onBrowserPlay = { _, _, _ -> WebActionResult(ok = false, error = "stub") },
            onBrowserSwap = { _, _ -> WebActionResult(ok = false, error = "stub") }
        )
        val transport = FakeTransport()
        val cls = GrowingHardSameRoomCoordinator::class.java
        cls.getDeclaredField("state").apply { isAccessible = true }.set(
            coordinator,
            FfaSameRoomState(isActive = true, isHost = true, hostPeerId = "host", growingBoard = true, boardSizeOverride = 2)
        )
        cls.getDeclaredField("activePeerTransport").apply { isAccessible = true }.set(coordinator, transport)
        cls.getDeclaredMethod("attachPeerCallbacks", PeerTransport::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(coordinator, transport, true)
        assertEquals(GrowingBoardEngine.DecayStyle.CHASE, coordinator.resolvedDecayStyle())

        // First connection: nothing until its hello announces Chase.
        transport.connected += "guest"
        transport.onConnection("guest", true)
        assertEquals(0, transport.snapshotsTo("guest"))
        transport.onMessage("guest", hello(setOf(SameRoomGame.CAP_CHASE)))
        assertEquals(1, transport.snapshotsTo("guest"))

        // The transport replaces the session before the old disconnect callback runs. The new connection
        // gets nothing on connect, even though the old one had announced Chase.
        transport.onConnection("guest", true)
        transport.onConnection("guest", false) // late callback for the old connection
        coordinator.broadcastSession(session)
        assertEquals(1, transport.snapshotsTo("guest"))

        // An older build on the new connection stays without match data.
        transport.onMessage("guest", hello(emptySet()))
        coordinator.broadcastSession(session)
        assertEquals(1, transport.snapshotsTo("guest"))

        // Once the new connection announces Chase it is served, and a late disconnect doesn't undo that.
        transport.onMessage("guest", hello(setOf(SameRoomGame.CAP_CHASE)))
        assertEquals(2, transport.snapshotsTo("guest"))
        transport.onConnection("guest", false)
        coordinator.broadcastSession(session)
        assertEquals(3, transport.snapshotsTo("guest"))
    }
}
