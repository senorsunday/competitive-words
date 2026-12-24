package com.competitivewords.core

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.P2pMatchSession
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/**
 * Three peers where everything Alice sends Carol is delayed, so Carol gets Bob's message before the
 * turn it follows. The transport has already acknowledged it, so Carol must keep it, not drop it.
 */
class P2pEarlyTurnTest {

    private class Bus {
        val transports = LinkedHashMap<String, Transport>()
        val delayed = ArrayList<Triple<String, String, PeerMessage>>()
        var delay: (from: String, to: String) -> Boolean = { _, _ -> false }

        fun send(from: String, to: String, message: PeerMessage) {
            if (delay(from, to)) delayed += Triple(from, to, message)
            else transports[to]?.onMessage?.invoke(from, message)
        }

        fun deliverDelayed() {
            delay = { _, _ -> false }
            val batch = delayed.toList()
            delayed.clear()
            for ((from, to, message) in batch) send(from, to, message)
        }
    }

    private class Transport(override val localPeerId: String, private val bus: Bus) : PeerTransport {
        var onMessage: ((String, PeerMessage) -> Unit)? = null
        var onConnection: ((String, Boolean) -> Unit)? = null

        init { bus.transports[localPeerId] = this }

        override fun sendToPeer(targetPeerId: String, message: PeerMessage) = bus.send(localPeerId, targetPeerId, message)
        override fun broadcast(message: PeerMessage) = connectedPeerIds().forEach { bus.send(localPeerId, it, message) }
        override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { onMessage = listener }
        override fun setConnectionListener(listener: (String, Boolean) -> Unit) { onConnection = listener }
        override fun connectedPeerIds(): Set<String> = bus.transports.keys - localPeerId
    }

    private val bus = Bus()
    private val profiles = listOf("Alice", "Bob", "Carol").map { Ed25519.createProfile(it) }
    private val ids = profiles.map { it.publicKeyHex }
    // Every two-letter pair is a word, so any rack has a legal play.
    private val lexicons = profiles.map {
        val pairs = ('A'..'Z').flatMap { a -> ('A'..'Z').map { b -> "$a$b" } }
        CompositeLexicon(listOf(LexiconLoader.loadFromText("en-open", "en", "Pairs", pairs.joinToString("\n"))), splitDigraphs = true)
    }
    private val sessions = profiles.mapIndexed { i, profile ->
        val ref = lexicons[i].lexicons.first().ref
        P2pMatchSession(profile, Transport(profile.publicKeyHex, bus), lexicons[i], mapOf(ref.id to ref.sha256), SecureRandom())
    }
    private val alice = sessions[0]
    private val bob = sessions[1]
    private val carol = sessions[2]

    private fun start() {
        sessions.forEach { it.sendLobbyHello() }
        val ruleset = Ruleset(
            id = "early-turn", name = "Early turn", boardWidth = 11, boardHeight = 11,
            lexiconRefs = listOf(lexicons[0].lexicons.first().ref),
            targetTileBagSize = 40, rackSize = 7, minBagSizeForSwap = 3
        )
        alice.startMatchAsLobbyCreator(
            "match-early", ruleset,
            profiles.mapIndexed { i, p -> PlayerSeat(i, p.publicKeyHex, p.displayName, PlayerKind.HUMAN) }
        )
        sessions.forEach { assertEquals(1, it.state!!.turnNumber) }
    }

    private fun play(seat: Int) {
        val move = AiPlayerEngine.chooseTurn(
            sessions[seat].state!!, seat, lexicons[seat], tier = 5,
            activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols, budgetMs = 1_000L
        )
        if (move is TurnAction.PlayWords) sessions[seat].submitLocalPlayWords(seat, move) else sessions[seat].submitLocalPass(seat)
    }

    private fun delayAliceToCarol() { bus.delay = { from, to -> from == ids[0] && to == ids[2] } }

    private fun assertInStep() {
        for (peer in listOf(bob, carol)) {
            assertEquals(alice.state!!.turnNumber, peer.state!!.turnNumber)
            assertEquals(alice.state!!.activeSeatIndex, peer.state!!.activeSeatIndex)
            assertEquals(alice.state!!.scores, peer.state!!.scores)
            assertEquals(alice.state!!.remainingBagCount, peer.state!!.remainingBagCount)
        }
        sessions.forEach { assertNull(it.lastError) }
    }

    @Test
    fun aLaterPlayersTurnWaitsForTheEarlierOne() {
        start()
        delayAliceToCarol()
        play(0)
        play(1)
        assertEquals("Carol is still waiting for Alice's turn", 1, carol.state!!.turnNumber)
        bus.deliverDelayed()
        assertEquals(3, carol.state!!.turnNumber)
        assertInStep()
        play(2)
        assertInStep()
    }

    @Test
    fun aTileSwapAnnouncedEarlyWaitsForTheEarlierTurn() {
        start()
        delayAliceToCarol()
        play(0)
        bob.submitLocalTileSwap(1, bob.state!!.racks[1]!!.map { it.id }.take(2))
        bus.deliverDelayed()
        assertEquals(3, bob.state!!.turnNumber)
        assertEquals(7, bob.state!!.racks[1]!!.size)
        assertInStep()
        play(2)
        assertInStep()
    }

    @Test
    fun aResignationThatArrivesEarlyWaitsForTheEarlierTurn() {
        start()
        delayAliceToCarol()
        play(0)
        bob.submitLocalResign(1)
        assertTrue("Carol must not resign Bob on Alice's turn", 1 !in carol.state!!.resignedSeats)
        bus.deliverDelayed()
        assertTrue(1 in carol.state!!.resignedSeats)
        assertInStep()
        play(2)
        assertInStep()
    }

    @Test
    fun aTurnThatArrivesWhileThisPeerIsPausedIsAppliedOnReconnect() {
        start()
        val connection = bus.transports.getValue(ids[2]).onConnection!!
        connection(ids[1], false)
        assertEquals(MatchStatus.PAUSED_DISCONNECTED, carol.state!!.status)
        play(0)
        assertEquals(1, carol.state!!.turnNumber)
        connection(ids[1], true)
        assertInStep()
        play(1)
        assertInStep()
    }

    @Test
    fun aTurnForAnotherPlayersSeatIsNotHeld() {
        start()
        delayAliceToCarol()
        play(0)
        // Alice relays Bob's future turn as her own message: Carol must not keep it for Bob's seat.
        val forged = PeerMessage.SignedTurnBroadcast(
            "match-early",
            TurnRecord(2, 1, ids[1], TurnAction.Pass, emptyList(), 0, 0L)
        )
        bus.transports.getValue(ids[2]).onMessage!!.invoke(ids[0], forged)
        play(1)
        bus.deliverDelayed()
        assertEquals(alice.state!!.turnNumber, carol.state!!.turnNumber)
        assertEquals(alice.state!!.scores, carol.state!!.scores)
    }
}
