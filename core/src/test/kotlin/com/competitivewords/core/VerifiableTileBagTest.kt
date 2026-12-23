package com.competitivewords.core

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.P2pMatchSession
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/**
 * Every Mental Poker bag step is broadcast with a proof and checked by every peer, so a peer that
 * duplicates, drops or swaps in a tile while shuffling or locking is caught before any tile is dealt.
 */
class VerifiableTileBagTest {

    /** In-memory bus whose [tamper] hook can rewrite a message as it leaves its sender. */
    private class Bus {
        val transports = LinkedHashMap<String, T>()
        var tamper: (from: String, msg: PeerMessage) -> PeerMessage = { _, m -> m }
        /** Messages held back and delivered later, to check out-of-order steps are buffered. */
        var hold: (from: String, msg: PeerMessage) -> Boolean = { _, _ -> false }
        val held = ArrayList<Triple<String, String, PeerMessage>>()

        fun register(id: String) = T(id, this).also { transports[id] = it }

        fun send(from: String, to: String, msg: PeerMessage) {
            val out = tamper(from, msg)
            if (hold(from, out)) held.add(Triple(from, to, out)) else transports[to]?.listener?.invoke(from, out)
        }

        fun releaseHeld() {
            val pending = held.toList()
            held.clear()
            hold = { _, _ -> false }
            for ((from, to, msg) in pending) transports[to]?.listener?.invoke(from, msg)
        }

        class T(override val localPeerId: String, private val bus: Bus) : PeerTransport {
            var listener: ((String, PeerMessage) -> Unit)? = null
            override fun sendToPeer(targetPeerId: String, message: PeerMessage) = bus.send(localPeerId, targetPeerId, message)
            override fun broadcast(message: PeerMessage) {
                for (id in bus.transports.keys) if (id != localPeerId) bus.send(localPeerId, id, message)
            }
            override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { this.listener = listener }
            override fun setConnectionListener(listener: (String, Boolean) -> Unit) {}
            override fun connectedPeerIds(): Set<String> = bus.transports.keys - localPeerId
        }
    }

    private fun lexicon(): Pair<CompositeLexicon, Map<String, String>> {
        val pairs = ('A'..'Z').flatMap { a -> ('A'..'Z').map { b -> "$a$b" } }
        val lex = LexiconLoader.loadFromText("en-open", "en", "Open English", pairs.joinToString("\n"))
        return CompositeLexicon(listOf(lex), splitDigraphs = true) to mapOf(lex.ref.id to lex.ref.sha256)
    }

    private class Table(val bus: Bus, val sessions: List<P2pMatchSession>, val ruleset: Ruleset, val seats: List<PlayerSeat>) {
        val violations = ArrayList<Pair<Int, String>>()
    }

    private fun table(players: Int = 3): Table {
        val bus = Bus()
        val profiles = (0 until players).map { Ed25519.createProfile("P$it") }
        val lexicons = profiles.map { lexicon() }
        val sessions = profiles.mapIndexed { i, prof ->
            P2pMatchSession(prof, bus.register(prof.publicKeyHex), lexicons[i].first, lexicons[i].second, SecureRandom())
        }
        val rackSize = if (players >= 4) 4 else 5
        val ruleset = Ruleset(
            id = "verifiable-bag",
            name = "Verifiable bag",
            boardWidth = 11,
            boardHeight = 11,
            lexiconRefs = listOf(lexicons.first().first.lexicons.first().ref),
            targetTileBagSize = 20,
            rackSize = rackSize,
            minBagSizeForSwap = 3,
            overrideLock = false
        )
        val seats = profiles.mapIndexed { i, prof -> PlayerSeat(i, prof.publicKeyHex, prof.displayName, PlayerKind.HUMAN) }
        sessions.forEach { it.sendLobbyHello() }
        return Table(bus, sessions, ruleset, seats).also { t ->
            sessions.forEachIndexed { i, s -> s.setTileBagViolationListener { peer -> t.violations.add(i to peer) } }
        }
    }

    private fun duplicateFirstTile(deck: List<String>) = deck.toMutableList().also { it[1] = it[0] }

    @Test
    fun aPeerThatDuplicatesATileWhileShufflingStopsTheSetup() {
        val t = table()
        val bob = t.seats[1].playerId
        t.bus.tamper = { from, msg ->
            if (from == bob && msg is PeerMessage.ShuffleDeckStep) msg.copy(encryptedDeckHex = duplicateFirstTile(msg.encryptedDeckHex)) else msg
        }
        t.sessions[0].startMatchAsLobbyCreator("m-dup-shuffle", t.ruleset, t.seats)
        assertNull("Alice must not start on a tampered bag", t.sessions[0].state)
        assertNull("Carol must not start on a tampered bag", t.sessions[2].state)
        assertTrue(t.violations.any { it.first == 0 && it.second == bob })
        assertTrue(t.violations.any { it.first == 2 && it.second == bob })
        assertNotNull(t.sessions[0].lastError)
    }

    @Test
    fun aPeerThatCopiesASlotWhileLockingStopsTheSetup() {
        val t = table()
        val carol = t.seats[2].playerId
        t.bus.tamper = { from, msg ->
            if (from == carol && msg is PeerMessage.LockSlotsStep) msg.copy(lockedDeckHex = duplicateFirstTile(msg.lockedDeckHex)) else msg
        }
        t.sessions[0].startMatchAsLobbyCreator("m-dup-lock", t.ruleset, t.seats)
        assertNull(t.sessions[0].state)
        assertNull(t.sessions[1].state)
        assertEquals(setOf(0 to carol, 1 to carol), t.violations.toSet())
    }

    @Test
    fun aStepWithoutAProofIsRejected() {
        val t = table()
        val bob = t.seats[1].playerId
        t.bus.tamper = { from, msg ->
            if (from == bob && msg is PeerMessage.ShuffleDeckStep) msg.copy(proof = null) else msg
        }
        t.sessions[0].startMatchAsLobbyCreator("m-no-proof", t.ruleset, t.seats)
        assertNull(t.sessions[0].state)
        assertTrue(t.violations.isNotEmpty())
    }

    @Test
    fun stepsThatArriveOutOfOrderAreAppliedInOrder() {
        val t = table(players = 4)
        val alice = t.seats[0].playerId
        val dave = t.seats[3].playerId
        // Dave gets Alice's first shuffle step only after every later step has reached him.
        t.bus.hold = { from, msg -> from == alice && msg is PeerMessage.ShuffleDeckStep }
        val heldForDave = { t.bus.held.filter { it.second == dave } }
        t.sessions[0].startMatchAsLobbyCreator("m-reorder", t.ruleset, t.seats)
        // Without step 0 nobody else could continue either; deliver it to the others first.
        val forOthers = t.bus.held.filter { it.second != dave }
        t.bus.held.removeAll(forOthers)
        t.bus.hold = { _, _ -> false }
        for ((from, to, msg) in forOthers) t.bus.transports[to]!!.listener!!.invoke(from, msg)
        assertNull("Dave can't act before he has verified step 0", t.sessions[3].state)
        assertEquals(1, heldForDave().size)
        t.bus.releaseHeld()
        t.sessions.forEach { s -> assertNotNull(s.state) }
        assertEquals(t.sessions[0].state!!.remainingBagCount, t.sessions[3].state!!.remainingBagCount)
        assertTrue(t.violations.isEmpty())
    }

    @Test
    fun anHonestSwapVerifiesButATamperedSwapIsRejected() {
        val t = table()
        val (alice, bob, carol) = t.sessions
        alice.startMatchAsLobbyCreator("m-swap", t.ruleset, t.seats)
        assertNotNull(alice.state)
        assertTrue(t.violations.isEmpty())

        // Honest swap by Alice (seat 0).
        val before = alice.state!!.remainingBagCount
        alice.submitLocalTileSwap(0, alice.state!!.racks[0]!!.map { it.id }.take(2))
        assertEquals(t.ruleset.rackSize, alice.state!!.racks[0]!!.size)
        assertEquals(before, bob.state!!.remainingBagCount)
        assertEquals(1, carol.state!!.activeSeatIndex)
        assertTrue(t.violations.isEmpty())
        assertNull(alice.lastError)

        // Bob swaps; Carol cheats in the shuffle pass by copying one slot over another.
        val carolId = t.seats[2].playerId
        t.bus.tamper = { from, msg ->
            if (from == carolId && msg is PeerMessage.SwapShuffleStep) msg.copy(shuffledHex = duplicateFirstTile(msg.shuffledHex)) else msg
        }
        val bobBag = bob.state!!.remainingBagCount
        bob.submitLocalTileSwap(1, bob.state!!.racks[1]!!.map { it.id }.take(3))
        assertEquals("Bob's swap must not complete", 1, bob.state!!.activeSeatIndex)
        assertEquals(bobBag, alice.state!!.remainingBagCount)
        assertTrue(t.violations.any { it.first == 0 && it.second == carolId })
        assertTrue(t.violations.any { it.first == 1 && it.second == carolId })
    }
}
