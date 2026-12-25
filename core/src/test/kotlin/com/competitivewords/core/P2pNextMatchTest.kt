package com.competitivewords.core

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.P2pMatchSession
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import org.junit.Assert.*
import org.junit.Test

/** Players who stay connected after a match can start another one without joining again. */
class P2pNextMatchTest {

    private class Room {
        val links = LinkedHashMap<String, Link>()
        private val held = ArrayDeque<Triple<String, String, PeerMessage>>()

        /** Holds back the messages it returns true for until [release]. */
        var hold: (from: String, to: String, msg: PeerMessage) -> Boolean = { _, _, _ -> false }

        /** Changes a message on its way, as another version of the app would have sent it. */
        var rewrite: (from: String, msg: PeerMessage) -> PeerMessage = { _, msg -> msg }

        fun deliver(from: String, to: String, msg: PeerMessage) {
            if (hold(from, to, msg)) held.addLast(Triple(from, to, msg))
            else links[to]?.onMessage?.invoke(from, rewrite(from, msg))
        }

        fun release() {
            hold = { _, _, _ -> false }
            while (true) {
                val (from, to, msg) = held.removeFirstOrNull() ?: return
                deliver(from, to, msg)
            }
        }

        fun join(link: Link) {
            links[link.localPeerId] = link
            links.values.filter { it !== link }.forEach {
                it.onConnection?.invoke(link.localPeerId, true)
                link.onConnection?.invoke(it.localPeerId, true)
            }
        }

        fun leave(peerId: String) {
            links.remove(peerId)
            links.values.forEach { it.onConnection?.invoke(peerId, false) }
        }
    }

    private class Link(override val localPeerId: String, private val room: Room) : PeerTransport {
        var onMessage: ((String, PeerMessage) -> Unit)? = null
        var onConnection: ((String, Boolean) -> Unit)? = null
        override fun sendToPeer(targetPeerId: String, message: PeerMessage) = room.deliver(localPeerId, targetPeerId, message)
        override fun broadcast(message: PeerMessage) =
            room.links.keys.filter { it != localPeerId }.forEach { room.deliver(localPeerId, it, message) }
        override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { onMessage = listener }
        override fun setConnectionListener(listener: (String, Boolean) -> Unit) { onConnection = listener }
        override fun connectedPeerIds(): Set<String> = room.links.keys - localPeerId
    }

    private class Player(val profile: PlayerProfile, val room: Room) {
        val lexicon = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("pairs", "en", "Pairs", ('A'..'Z').flatMap { a -> ('A'..'Z').map { "$a$it" } }.joinToString("\n"))),
            splitDigraphs = true
        )
        val ref = lexicon.lexicons.first().ref
        val shown = ArrayList<MatchState>()
        val rosters = ArrayList<Set<String>>()
        lateinit var session: P2pMatchSession
        val id: String get() = profile.publicKeyHex

        /** Joins with a new link and session, as the app does each time it enters a room. */
        fun join(): Player = apply {
            val link = Link(id, room)
            session = P2pMatchSession(profile, link, lexicon, mapOf(ref.id to ref.sha256))
            session.addStateListener { shown += it }
            session.setPeersListener { rosters += it.values.toSet() }
            room.join(link)
            session.sendLobbyHello()
        }
    }

    private val room = Room()
    // Sorted, so the first player has the lowest peer ID.
    private val everyone = (1..4).map { Ed25519.createProfile("p$it") }.sortedBy { it.publicKeyHex }
        .mapIndexed { i, p -> Player(p.copy(displayName = listOf("Alice", "Bob", "Carol", "Dave")[i]), room) }

    private fun rules(size: Int = 11) = Ruleset(
        id = "live$size", name = "Live $size", boardWidth = size, boardHeight = size,
        lexiconRefs = listOf(everyone[0].ref), targetTileBagSize = 32, rackSize = 7, minBagSizeForSwap = 1,
        scorelessTurnsMultiplier = 1
    )

    private fun seats(players: List<Player>) =
        players.mapIndexed { i, p -> PlayerSeat(i, p.id, p.profile.displayName, PlayerKind.HUMAN) }

    private fun startMatch(id: String, players: List<Player>, by: Player = players[0], size: Int = 11) =
        by.session.startMatchAsLobbyCreator(id, rules(size), seats(players))

    /** Everyone passes until the match ends, which is scored from the racks left in hand. */
    private fun passToTheEnd(players: List<Player>) {
        var turns = 0
        while (players[0].session.state!!.status == MatchStatus.IN_PROGRESS && turns++ < 40) {
            val seat = players[0].session.state!!.activeSeatIndex
            players[seat].session.submitLocalPass(seat)
        }
    }

    private fun assertPlaying(id: String, players: List<Player>) {
        for (p in players) {
            val state = p.session.state
            assertNotNull("${p.profile.displayName} is in a match", state)
            assertNull(p.session.lastError)
            assertEquals(id, state!!.matchId)
            assertEquals(MatchStatus.IN_PROGRESS, state.status)
            assertEquals(1, state.turnNumber)
            assertTrue("The new board is empty", state.board.placedTiles.isEmpty())
            val seat = players.indexOf(p)
            assertEquals("${p.profile.displayName} knows a whole new rack", 7, state.racks[seat]!!.size)
            assertEquals("The screen shows the new match", id, p.shown.last().matchId)
        }
        val dealt = players.flatMapIndexed { seat, p -> p.session.state!!.racks[seat]!!.map { it.id } }
        assertEquals("No tile is dealt twice", dealt.size, dealt.toSet().size)
    }

    private fun assertOver(id: String, players: List<Player>) = players.forEach {
        assertTrue(it.session.isMatchOver)
        assertEquals(id, it.session.state!!.matchId)
        assertEquals("Everyone has the same score", players[0].session.state!!.scores, it.session.state!!.scores)
    }

    @Test
    fun theSamePlayersPlayMatchAfterMatchOnOneConnection() {
        val players = everyone.take(3).onEach { it.join() }
        for ((round, size) in listOf(11, 9, 13).withIndex()) {
            // Anyone may start the next one, with other rules.
            startMatch("m$round", players, by = players[round], size = size)
            assertPlaying("m$round", players)
            players.forEach { assertEquals(size, it.session.state!!.board.width) }
            passToTheEnd(players)
            assertOver("m$round", players)
        }
    }

    @Test
    fun aMatchInProgressCannotBeReplacedByAnotherPlayer() {
        val players = everyone.take(2).onEach { it.join() }
        startMatch("m0", players)
        assertThrows(IllegalArgumentException::class.java) { startMatch("other", players, by = players[1]) }
        // A changed app that sends it anyway.
        room.deliver(players[1].id, players[0].id, PeerMessage.RulesetSync("forged", rules(), seats(players), liveRules = true))
        assertPlaying("m0", players)
    }

    @Test
    fun thoseWhoStayedCanPlayOnWithoutAPlayerWhoLeft() {
        val players = everyone.take(3).onEach { it.join() }
        startMatch("m0", players)
        passToTheEnd(players)
        // The player who started the first match is the one who goes.
        room.leave(players[0].id)
        val stayed = players.drop(1)
        assertEquals(setOf("Carol"), stayed[0].rosters.last())
        startMatch("m1", stayed)
        assertPlaying("m1", stayed)
        passToTheEnd(stayed)
        assertOver("m1", stayed)
    }

    @Test
    fun aDroppedPlayerAndANewOneCanJoinTheLobbyAfterTheMatch() {
        val players = everyone.take(2).onEach { it.join() }
        startMatch("m0", players)
        passToTheEnd(players)
        room.leave(players[1].id)
        players[1].join()
        everyone[2].join()
        assertEquals(setOf("Bob", "Carol"), players[0].rosters.last())
        val trio = everyone.take(3)
        startMatch("m1", trio)
        assertPlaying("m1", trio)
    }

    @Test
    fun twoPlayersStartingAtOnceEndUpInOneMatch() {
        val players = everyone.take(3).onEach { it.join() }
        startMatch("m0", players)
        passToTheEnd(players)
        room.hold = { _, _, _ -> true }
        startMatch("bobs", players, by = players[1])
        startMatch("alices", players, by = players[0])
        room.release()
        assertPlaying("alices", players)
        passToTheEnd(players)
        assertOver("alices", players)
    }

    @Test
    fun aNextMatchAnnouncedBeforeTheLastScoreArrivesStillStarts() {
        val players = everyone.take(3).onEach { it.join() }
        startMatch("m0", players)
        // Bob's rack reaches Carol late, so Alice sees the final score, and starts again, before Carol does.
        room.hold = { from, to, msg ->
            from == players[1].id && to == players[2].id && msg is PeerMessage.EndGameRackReveal
        }
        passToTheEnd(players)
        assertTrue(players[0].session.isMatchOver)
        assertFalse(players[2].session.isMatchOver)
        startMatch("m1", players)
        room.release()
        assertPlaying("m1", players)
        assertTrue(
            "Carol still saw the first match end",
            players[2].shown.any { it.matchId == "m0" && it.status == MatchStatus.FINISHED }
        )
    }

    @Test
    fun anOlderAppHasToReconnectBeforeTheNextMatch() {
        val players = everyone.take(2)
        room.rewrite = { from, msg ->
            if (from == players[1].id && msg is PeerMessage.LobbyHello) {
                msg.copy(capabilities = msg.capabilities - P2pMatchSession.CAP_NEXT_MATCH)
            } else {
                msg
            }
        }
        players.forEach { it.join() }
        startMatch("m0", players)
        passToTheEnd(players)
        assertEquals(listOf(players[1].id), players[0].session.peersNeedingReconnect(players.map { it.id }))
        assertThrows(IllegalArgumentException::class.java) { startMatch("m1", players) }
        assertTrue("The finished match stays on screen", players[0].session.isMatchOver)

        room.leave(players[1].id)
        players[1].join()
        assertTrue(players[0].session.peersNeedingReconnect(players.map { it.id }).isEmpty())
        startMatch("m1", players)
        assertPlaying("m1", players)
    }

    @Test
    fun aMatchThatDoesNotSeatThisPlayerLeavesTheirsAlone() {
        val players = everyone.take(3).onEach { it.join() }
        startMatch("m0", players)
        passToTheEnd(players)
        startMatch("m1", players.take(2))
        assertPlaying("m1", players.take(2))
        assertEquals("m0", players[2].session.state!!.matchId)
        assertTrue(players[2].session.isMatchOver)
    }
}
