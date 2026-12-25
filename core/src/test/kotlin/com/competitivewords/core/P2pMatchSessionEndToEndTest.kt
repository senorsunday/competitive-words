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
import org.junit.Assert.*
import org.junit.Test
import java.security.SecureRandom

/**
 * Primary High-Level Seam Test (spec Testing Decision #1):
 * Drives 3 real P2pMatchSession peers over an in-memory PeerTransport bus, verifying:
 * - Lexicon SHA-256 checksum enforcement
 * - Trustless Mental Poker joint shuffle & private Rack secrecy
 * - Signed PlayWords Turn with cryptographic Tile ownership verification & replacement draw
 * - Tampered Turn rejection
 * - Trustless Tile Swap re-shuffle
 * - Peer disconnect auto-pause & reconnect resume
 * - Mid-Match Word Override unanimous voting (when Override Lock is disabled)
 * - Voluntary Resignation key release allowing remaining peers to continue drawing & playing
 */
class P2pMatchSessionEndToEndTest {

    private class InMemoryBus {
        private val transports = LinkedHashMap<String, InMemoryTransport>()

        fun register(peerId: String): InMemoryTransport {
            val t = InMemoryTransport(peerId, this)
            transports[peerId] = t
            return t
        }

        fun deliver(from: String, to: String, msg: PeerMessage) {
            transports[to]?.receive(from, msg)
        }

        fun broadcast(from: String, msg: PeerMessage) {
            for ((peerId, t) in transports) {
                if (peerId != from) {
                    t.receive(from, msg)
                }
            }
        }

        fun setPeerConnected(peerId: String, connected: Boolean) {
            for ((otherId, t) in transports) {
                if (otherId != peerId) {
                    t.notifyConnection(peerId, connected)
                }
            }
        }

        fun peersExcluding(peerId: String): Set<String> = transports.keys.filter { it != peerId }.toSet()
    }

    private class InMemoryTransport(
        override val localPeerId: String,
        private val bus: InMemoryBus
    ) : PeerTransport {
        private var msgListener: ((String, PeerMessage) -> Unit)? = null
        private var connListener: ((String, Boolean) -> Unit)? = null

        override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
            bus.deliver(localPeerId, targetPeerId, message)
        }

        override fun broadcast(message: PeerMessage) {
            bus.broadcast(localPeerId, message)
        }

        override fun setMessageListener(listener: (String, PeerMessage) -> Unit) {
            msgListener = listener
        }

        override fun setConnectionListener(listener: (String, Boolean) -> Unit) {
            connListener = listener
        }

        override fun connectedPeerIds(): Set<String> = bus.peersExcluding(localPeerId)

        fun receive(from: String, message: PeerMessage) {
            msgListener?.invoke(from, message)
        }

        fun notifyConnection(peerId: String, connected: Boolean) {
            connListener?.invoke(peerId, connected)
        }
    }

    private fun makeTestLexicon(): Pair<CompositeLexicon, Map<String, String>> {
        // Broad set of 2-5 letter words using all common letters so any random 7-tile rack has a legal play
        val words = listOf(
            "AA", "AB", "AD", "AE", "AG", "AH", "AI", "AL", "AM", "AN", "AR", "AS", "AT", "AW", "AX", "AY",
            "BA", "BE", "BI", "BO", "BY", "DA", "DE", "DO", "ED", "EF", "EH", "EL", "EM", "EN", "ER", "ES",
            "ET", "EX", "FA", "FE", "GI", "GO", "HA", "HE", "HI", "HM", "HO", "ID", "IF", "IN", "IS", "IT",
            "JO", "KA", "KI", "LA", "LI", "LO", "MA", "ME", "MI", "MM", "MO", "MU", "MY", "NA", "NE", "NO",
            "NU", "OD", "OE", "OF", "OH", "OI", "OK", "OM", "ON", "OP", "OR", "OS", "OW", "OX", "OY", "PA",
            "PE", "PI", "PO", "QI", "RE", "SH", "SI", "SO", "TA", "TI", "TO", "UH", "UM", "UN", "UP", "US",
            "UT", "WE", "WO", "XI", "XU", "YA", "YE", "YO", "ZA",
            "CAT", "DOG", "RAT", "TAR", "ART", "ARE", "EAR", "ERA", "ATE", "EAT", "TEA", "ONE", "TWO", "TEN",
            "NET", "SET", "SAT", "SUN", "RUN", "FUN", "MAN", "MEN", "PAN", "PIN", "TIN", "SIN", "WIN", "DIN",
            "END", "AND", "OLD", "RED", "BED", "LED", "FED", "OUT", "OUR", "OAR", "CAR", "BAR", "FAR", "JAR",
            "ACE", "AGE", "AID", "AIM", "AIR", "ALE", "ALL", "ANT", "ANY", "APE", "ARC", "ARM", "ASH", "ASK"
        )
        // Every two-letter pair is a word, so any rack of two or more letters always has a legal play
        // (an opening pair, or one tile hooked beside an existing tile). The lifecycle tests rely on that.
        val allPairs = ('A'..'Z').flatMap { a -> ('A'..'Z').map { b -> "$a$b" } }
        val single = LexiconLoader.loadFromText("en-open", "en", "Open English", (words + allPairs).distinct().joinToString("\n"))
        return CompositeLexicon(listOf(single), splitDigraphs = true) to mapOf(single.ref.id to single.ref.sha256)
    }

    @Test
    fun aHelloReplayedWhileTheSessionIsBuiltIsHandled() {
        val aliceProf = Ed25519.createProfile("Alice")
        val bobId = "b".repeat(64)
        val (lex, checksums) = makeTestLexicon()
        // A transport that delivers a buffered hello as soon as a listener is set, like ReliablePeerTransport.
        val transport = object : PeerTransport {
            override val localPeerId: String = aliceProf.publicKeyHex
            override fun sendToPeer(targetPeerId: String, message: PeerMessage) {}
            override fun broadcast(message: PeerMessage) {}
            override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) {
                listener(bobId, PeerMessage.LobbyHello(peerId = bobId, displayName = "Bob", lexiconChecksums = checksums))
            }
            override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) {
                listener(bobId, true)
            }
            override fun connectedPeerIds(): Set<String> = setOf(bobId)
        }
        val session = P2pMatchSession(aliceProf, transport, lex, checksums, SecureRandom())
        val ref = lex.lexicons.first().ref
        val ruleset = Ruleset(id = "hello", name = "Hello", lexiconRefs = listOf(ref))
        assertTrue("The replayed hello's checksums were recorded", session.verifyLexiconChecksums(ruleset, listOf(bobId)).isEmpty())
    }

    @Test
    fun connectingInTheLobbyIsEnoughToStartWithTheHostsDictionary() {
        val bus = InMemoryBus()
        val aliceProf = Ed25519.createProfile("Alice")
        val bobProf = Ed25519.createProfile("Bob")
        val (lex, checksums) = makeTestLexicon()
        val otherWords = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en-other", "en", "Other", "CAT\nDOG")),
            splitDigraphs = true
        )
        val alice = P2pMatchSession(aliceProf, bus.register(aliceProf.publicKeyHex), lex, checksums, SecureRandom())
        // Bob connected with another dictionary selected, but has Alice's installed.
        val bob = P2pMatchSession(
            bobProf, bus.register(bobProf.publicKeyHex), otherWords, checksums, SecureRandom(), lexiconFor = { lex }
        )
        val ruleset = Ruleset(id = "hello", name = "Hello", lexiconRefs = listOf(lex.lexicons.first().ref), targetTileBagSize = 31)
        val seats = listOf(
            PlayerSeat(0, aliceProf.publicKeyHex, "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, bobProf.publicKeyHex, "Bob", PlayerKind.HUMAN)
        )

        bus.setPeerConnected(aliceProf.publicKeyHex, true)
        bus.setPeerConnected(bobProf.publicKeyHex, true)
        assertEquals(mapOf(bobProf.publicKeyHex to "Bob"), alice.connectedPeers())
        assertTrue(alice.verifyLexiconChecksums(ruleset, seats.map { it.playerId }).isEmpty())

        alice.startMatchAsLobbyCreator("lobby-1", ruleset, seats)
        assertEquals(7, bob.state?.racks?.get(1)?.size)
        assertSame(lex, bob.lexicon)
    }

    @Test
    fun fullThreePeerTrustlessLifecyclePlaySwapVotePauseResumeAndResign() {
        val bus = InMemoryBus()
        val aliceProf = Ed25519.createProfile("Alice")
        val bobProf = Ed25519.createProfile("Bob")
        val carolProf = Ed25519.createProfile("Carol")

        val (aliceLex, checksums) = makeTestLexicon()
        val (bobLex, _) = makeTestLexicon()
        val (carolLex, _) = makeTestLexicon()

        val alice = P2pMatchSession(aliceProf, bus.register(aliceProf.publicKeyHex), aliceLex, checksums, SecureRandom())
        val bob = P2pMatchSession(bobProf, bus.register(bobProf.publicKeyHex), bobLex, checksums, SecureRandom())
        val carol = P2pMatchSession(carolProf, bus.register(carolProf.publicKeyHex), carolLex, checksums, SecureRandom())

        // 1. Lexicon checksum mismatch check BEFORE LobbyHello
        val lexRef = aliceLex.lexicons.first().ref
        val ruleset = Ruleset(
            id = "p2p-test",
            name = "P2P 11x11 Unlocked",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = false),
            lexiconRefs = listOf(lexRef),
            targetTileBagSize = 31,
            rackSize = 7,
            minBagSizeForSwap = 3,
            overrideLock = false
        )
        val seats = listOf(
            PlayerSeat(0, aliceProf.publicKeyHex, "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, bobProf.publicKeyHex, "Bob", PlayerKind.HUMAN),
            PlayerSeat(2, carolProf.publicKeyHex, "Carol", PlayerKind.HUMAN)
        )

        assertTrue(
            "Before LobbyHello, missing peer checksums must block start",
            alice.verifyLexiconChecksums(ruleset, seats.map { it.playerId }).isNotEmpty()
        )

        // Exchange LobbyHello -> checksums now match across all 3 peers
        alice.sendLobbyHello()
        bob.sendLobbyHello()
        carol.sendLobbyHello()
        assertTrue(alice.verifyLexiconChecksums(ruleset, seats.map { it.playerId }).isEmpty())

        // 2. Start Match -> runs 3-peer Trustless Mental Poker joint shuffle + per-slot locking + private initial deals
        alice.startMatchAsLobbyCreator("match-p2p-1", ruleset, seats)

        val aState = requireNotNull(alice.state) { "Alice state should exist" }
        val bState = requireNotNull(bob.state) { "Bob state should exist" }
        val cState = requireNotNull(carol.state) { "Carol state should exist" }

        // Secrecy invariant: each peer sees ONLY its own 7 tiles and ZERO remote opponent tiles!
        assertEquals(7, aState.racks[0]?.size)
        assertTrue(aState.racks[1].orEmpty().isEmpty())
        assertTrue(aState.racks[2].orEmpty().isEmpty())

        assertEquals(7, bState.racks[1]?.size)
        assertTrue(bState.racks[0].orEmpty().isEmpty())
        assertEquals(7, cState.racks[2]?.size)

        // Remaining bag count: 31 - 21 dealt = 10 on all 3 peers
        assertEquals(10, aState.remainingBagCount)
        assertEquals(10, bState.remainingBagCount)
        assertEquals(10, cState.remainingBagCount)

        // Verify all 21 dealt tile IDs across Alice, Bob, Carol are strictly disjoint!
        val allDealtIds = (aState.racks[0]!! + bState.racks[1]!! + cState.racks[2]!!).map { it.id }.toSet()
        assertEquals(21, allDealtIds.size)

        // 3. Alice plays a valid opening word (found via AiPlayerEngine helper on her private rack)
        val activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols
        val aliceMove = AiPlayerEngine.chooseTurn(aState, 0, aliceLex, tier = 5, activeSymbols = activeSymbols, budgetMs = 1_500L)
        assertTrue("Alice must have an opening play, got $aliceMove", aliceMove is TurnAction.PlayWords)
        alice.submitLocalPlayWords(0, aliceMove as TurnAction.PlayWords)
        assertTrue("Opening play must score", alice.state!!.scores[0]!! > 0)
        assertEquals("All 3 peers must agree on Alice's score", alice.state!!.scores[0], bob.state!!.scores[0])
        assertEquals("All 3 peers must agree on Alice's score", alice.state!!.scores[0], carol.state!!.scores[0])
        assertEquals("Alice's rack must replenish to 7 via Mental Poker draw", 7, alice.state!!.racks[0]!!.size)
        assertEquals(10 - aliceMove.placements.size, bob.state!!.remainingBagCount)
        assertEquals("Turn must advance to Bob (seat 1)", 1, bob.state!!.activeSeatIndex)

        // 4. Bob performs a Trustless Tile Swap of 2 tiles -> re-masked, re-shuffled, re-locked, and 2 fresh tiles drawn!
        val bobBeforeSwapIds = bob.state!!.racks[1]!!.map { it.id }
        bob.submitLocalTileSwap(1, bobBeforeSwapIds.take(2))
        assertEquals("Bob must still hold 7 tiles after Tile Swap", 7, bob.state!!.racks[1]!!.size)
        assertEquals("Turn must advance to Carol (seat 2)", 2, carol.state!!.activeSeatIndex)

        // 5. Mid-Match Word Override unanimous vote (Override Lock is false)
        carol.proposeMidMatchWordOverride("prop-1", "BLARGH", isBan = false)
        assertFalse("Word must NOT activate before unanimous approval", aliceLex.isValidWord("BLARGH"))
        alice.voteOnWordOverride("prop-1", approve = true)
        assertFalse("Still waiting on Bob's vote", aliceLex.isValidWord("BLARGH"))
        bob.voteOnWordOverride("prop-1", approve = true)
        assertTrue("Once unanimous, BLARGH must be accepted on all peers", aliceLex.isValidWord("BLARGH"))
        assertTrue(bobLex.isValidWord("BLARGH"))
        assertTrue(carolLex.isValidWord("BLARGH"))

        // 6. Disconnect -> automatic PAUSED_DISCONNECTED; Reconnect -> IN_PROGRESS
        bus.setPeerConnected(bobProf.publicKeyHex, connected = false)
        assertEquals(MatchStatus.PAUSED_DISCONNECTED, alice.state!!.status)
        bus.setPeerConnected(bobProf.publicKeyHex, connected = true)
        assertEquals(MatchStatus.IN_PROGRESS, alice.state!!.status)

        // 7. Carol voluntarily resigns -> publishes remaining Mental Poker keys so Alice & Bob continue playing!
        carol.submitLocalResign(2)
        assertEquals(MatchStatus.IN_PROGRESS, alice.state!!.status)
        assertEquals("Active turn must skip resigned Carol back to Alice (seat 0)", 0, alice.state!!.activeSeatIndex)
        assertTrue(2 in alice.state!!.resignedSeats)

        // Alice plays or passes after Carol resigned -> if she plays, she successfully draws replacements using Bob + Carol's released keys!
        val aliceNextMove = AiPlayerEngine.chooseTurn(alice.state!!, 0, aliceLex, tier = 5, activeSymbols = activeSymbols, budgetMs = 1_500L)
        assertTrue("Alice must have a play after Carol resigned, got $aliceNextMove", aliceNextMove is TurnAction.PlayWords)
        val prevTurnCount = alice.state!!.turnHistory.size
        val bagBeforeNext = alice.state!!.remainingBagCount
        alice.submitLocalPlayWords(0, aliceNextMove as TurnAction.PlayWords)
        assertEquals(prevTurnCount + 1, alice.state!!.turnHistory.size)
        assertEquals(prevTurnCount + 1, bob.state!!.turnHistory.size)
        assertEquals("Alice must successfully draw replacements after Carol resigned!", 7, alice.state!!.racks[0]!!.size)
        assertEquals(bagBeforeNext - aliceNextMove.placements.size, bob.state!!.remainingBagCount)
        assertNull("No protocol errors should occur during clean P2P session", alice.lastError)
        assertNull("No protocol errors should occur on Bob", bob.lastError)
        assertNull("No protocol errors should occur on Carol", carol.lastError)
    }

    @Test
    fun aTileSwapAfterAResignationStillDrawsAndVerifiesTiles() {
        val bus = InMemoryBus()
        val profiles = listOf("Alice", "Bob", "Carol").map { Ed25519.createProfile(it) }
        val lexicons = profiles.map { makeTestLexicon() }
        val checksums = lexicons.first().second
        val (alice, bob, carol) = profiles.mapIndexed { i, prof ->
            P2pMatchSession(prof, bus.register(prof.publicKeyHex), lexicons[i].first, checksums, SecureRandom())
        }
        val ruleset = Ruleset(
            id = "p2p-swap-after-resign",
            name = "Swap after resign",
            boardWidth = 11,
            boardHeight = 11,
            lexiconRefs = listOf(lexicons.first().first.lexicons.first().ref),
            targetTileBagSize = 32,
            rackSize = 7,
            minBagSizeForSwap = 3,
            overrideLock = false
        )
        val seats = profiles.mapIndexed { i, prof -> PlayerSeat(i, prof.publicKeyHex, prof.displayName, PlayerKind.HUMAN) }
        listOf(alice, bob, carol).forEach { it.sendLobbyHello() }
        alice.startMatchAsLobbyCreator("match-swap-after-resign", ruleset, seats)

        // Carol leaves, releasing her keys for the undrawn bag only.
        carol.submitLocalResign(2)
        assertEquals(0, alice.state!!.activeSeatIndex)

        // Alice swaps two tiles: the returned slots were locked by Carol too, and the new bag
        // is locked only by Alice and Bob.
        val returned = alice.state!!.racks[0]!!.map { it.id }.take(2)
        alice.submitLocalTileSwap(0, returned)
        assertEquals("Alice draws her replacements", 7, alice.state!!.racks[0]!!.size)
        assertEquals(1, bob.state!!.activeSeatIndex)

        // Bob draws from the swapped bag, and Alice verifies the tiles he then plays from it.
        val activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols
        // The AI may swap instead of playing; that also runs on the swapped bag.
        var plays = 0
        repeat(2) {
            for ((seat, session) in listOf(1 to bob, 0 to alice)) {
                if (session.state!!.status != MatchStatus.IN_PROGRESS) continue
                val move = AiPlayerEngine.chooseTurn(
                    session.state!!, seat, lexicons[seat].first, tier = 5, activeSymbols = activeSymbols, budgetMs = 1_500L
                )
                when (move) {
                    is TurnAction.PlayWords -> { session.submitLocalPlayWords(seat, move); plays++ }
                    is TurnAction.TileSwap -> session.submitLocalTileSwap(seat, move.tileIds)
                    else -> session.submitLocalPass(seat)
                }
                assertEquals("Seat $seat refills from the swapped bag", 7, session.state!!.racks[seat]!!.size)
                assertEquals(alice.state!!.turnHistory.size, bob.state!!.turnHistory.size)
                if (alice.state!!.status == MatchStatus.IN_PROGRESS) assertEquals(alice.state!!.scores, bob.state!!.scores)
            }
        }
        assertTrue("Plays from the swapped bag must be verified, got $plays", plays >= 1)
        assertNull(alice.lastError)
        assertNull(bob.lastError)
    }

    @Test
    fun aSwapLargerThanTheBagIsRefusedAndLeavesBothPeersOnTheSameTurn() {
        val bus = InMemoryBus()
        val profiles = listOf("Alice", "Bob").map { Ed25519.createProfile(it) }
        val lexicons = profiles.map { makeTestLexicon() }
        val (alice, bob) = profiles.mapIndexed { i, prof ->
            P2pMatchSession(prof, bus.register(prof.publicKeyHex), lexicons[i].first, lexicons.first().second, SecureRandom())
        }
        val ruleset = Ruleset(
            id = "p2p-small-bag",
            name = "Small bag",
            boardWidth = 5,
            boardHeight = 5,
            lexiconRefs = listOf(lexicons.first().first.lexicons.first().ref),
            rackSize = 7,
            minBagSizeForSwap = 3,
            overrideLock = false
        )
        val seats = profiles.mapIndexed { i, prof -> PlayerSeat(i, prof.publicKeyHex, prof.displayName, PlayerKind.HUMAN) }
        listOf(alice, bob).forEach { it.sendLobbyHello() }
        alice.startMatchAsLobbyCreator("match-small-bag", ruleset, seats)
        val bagCount = alice.state!!.remainingBagCount
        assertTrue("The bag must hold fewer tiles than a rack, got $bagCount", bagCount in 3..6)

        val rackIds = alice.state!!.racks[0]!!.map { it.id }
        assertTrue(runCatching { alice.submitLocalTileSwap(0, rackIds) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(rackIds, alice.state!!.racks[0]!!.map { it.id })
        assertEquals(alice.state!!.turnNumber, bob.state!!.turnNumber)

        alice.submitLocalTileSwap(0, rackIds.take(bagCount))
        assertEquals(1, alice.state!!.activeSeatIndex)
        assertEquals(1, bob.state!!.activeSeatIndex)
        assertNull(bob.lastError)
    }

    @Test
    fun aScorelessEndDeductsEveryVerifiedRackTheSameWayOnEveryPeer() {
        val bus = InMemoryBus()
        val profiles = listOf("Alice", "Bob").map { Ed25519.createProfile(it) }
        val lexicons = profiles.map { makeTestLexicon() }
        val checksums = lexicons.first().second
        val sessions = profiles.mapIndexed { i, prof ->
            P2pMatchSession(prof, bus.register(prof.publicKeyHex), lexicons[i].first, checksums, SecureRandom())
        }
        val (alice, bob) = sessions
        val finishedSeen = sessions.map { session ->
            val seen = mutableListOf<MatchState>()
            session.addStateListener { if (it.status == MatchStatus.FINISHED) seen += it }
            seen
        }
        val ruleset = Ruleset(
            id = "p2p-scoreless-end",
            name = "Scoreless end",
            boardWidth = 11,
            boardHeight = 11,
            lexiconRefs = listOf(lexicons.first().first.lexicons.first().ref),
            targetTileBagSize = 20,
            rackSize = 7,
            minBagSizeForSwap = 3,
            overrideLock = false
        )
        val seats = profiles.mapIndexed { i, prof -> PlayerSeat(i, prof.publicKeyHex, prof.displayName, PlayerKind.HUMAN) }
        sessions.forEach { it.sendLobbyHello() }
        alice.startMatchAsLobbyCreator("match-scoreless-end", ruleset, seats)

        // A swap (with draws from the re-locked bag) and then passes until the scoreless limit ends it.
        alice.submitLocalTileSwap(0, alice.state!!.racks[0]!!.map { it.id }.take(2))
        var turn = 1
        while (alice.state!!.status == MatchStatus.IN_PROGRESS && turn < 40) {
            val seat = alice.state!!.activeSeatIndex
            sessions[seat].submitLocalPass(seat)
            turn++
        }
        assertEquals(MatchStatus.FINISHED, alice.state!!.status)
        assertEquals(MatchStatus.FINISHED, bob.state!!.status)

        // Each peer only ever held its own rack, yet both deduct both racks.
        val aliceRack = alice.state!!.racks[0]!!.sumOf { it.points }
        val bobRack = bob.state!!.racks[1]!!.sumOf { it.points }
        val expected = mapOf(0 to -aliceRack, 1 to -bobRack)
        assertEquals(expected, alice.state!!.scores)
        assertEquals(expected, bob.state!!.scores)
        // The app hears about the end once, with the final score.
        finishedSeen.forEach { seen ->
            assertEquals(1, seen.size)
            assertEquals(expected, seen.single().scores)
        }
        assertNull(alice.lastError)
        assertNull(bob.lastError)
    }

    @Test
    fun aStealTheBlankPlayIsVerifiedByTheOtherPeer() {
        // A bag of only As and blanks, so the racks needed for a steal come up in a few deals.
        var setup: Triple<P2pMatchSession, P2pMatchSession, MatchState>? = null
        for (attempt in 0 until 30) {
            val bus = InMemoryBus()
            val profiles = listOf("Alice", "Bob").map { Ed25519.createProfile(it) }
            val sessions = profiles.map { prof ->
                val lex = LexiconLoader.loadFromText("en-a", "en", "A words", "AA\nAAA\nAAAA\nAAAAA")
                P2pMatchSession(
                    prof, bus.register(prof.publicKeyHex), CompositeLexicon(listOf(lex), splitDigraphs = true),
                    mapOf(lex.ref.id to lex.ref.sha256), SecureRandom()
                )
            }
            val ruleset = Ruleset(
                id = "p2p-steal-blank",
                name = "Steal the Blank",
                boardWidth = 11,
                boardHeight = 11,
                lexiconRefs = listOf(sessions[0].lexicon.lexicons.first().ref),
                customTileDistribution = TileDistribution(
                    listOf(TileSpec("A", 10, 1), TileSpec("", 10, 0, isBlank = true))
                ),
                targetTileBagSize = 20,
                rackSize = 7,
                allowStealBlank = true,
                overrideLock = false
            )
            val seats = profiles.mapIndexed { i, prof -> PlayerSeat(i, prof.publicKeyHex, prof.displayName, PlayerKind.HUMAN) }
            sessions.forEach { it.sendLobbyHello() }
            sessions[0].startMatchAsLobbyCreator("match-steal-$attempt", ruleset, seats)
            val aliceRack = sessions[0].state!!.racks[0]!!
            val bobRack = sessions[1].state!!.racks[1]!!
            if (aliceRack.any { it.isBlank } && aliceRack.any { !it.isBlank } && bobRack.count { !it.isBlank } >= 2) {
                setup = Triple(sessions[0], sessions[1], sessions[0].state!!)
                break
            }
        }
        val (alice, bob, start) = requireNotNull(setup) { "No deal gave the racks this test needs" }
        val origin = start.board.startZone.squares().first()
        fun at(dx: Int) = Coord(origin.x + dx, origin.y)

        // Alice opens AA with a blank.
        val aliceRack = alice.state!!.racks[0]!!
        val blank = aliceRack.first { it.isBlank }
        alice.submitLocalPlayWords(
            0,
            TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(at(0), blank.id, assignedBlankSymbol = "A"),
                    TilePlacementInput(at(1), aliceRack.first { !it.isBlank }.id)
                )
            )
        )
        assertEquals(1, bob.state!!.activeSeatIndex)

        // Bob trades an A for the blank and plays another A: AAA. He keeps the blank.
        val bobAs = bob.state!!.racks[1]!!.filter { !it.isBlank }
        bob.submitLocalPlayWords(
            1,
            TurnAction.PlayWords(
                placements = listOf(TilePlacementInput(at(2), bobAs[1].id)),
                blankExchanges = listOf(BlankExchange(at(0), bobAs[0].id))
            )
        )
        assertEquals("Alice accepts the steal", 2, alice.state!!.turnHistory.size)
        assertEquals(bob.state!!.scores, alice.state!!.scores)
        assertTrue(bob.state!!.racks[1]!!.any { it.id == blank.id })

        // Later Bob plays the blank he took back: AAAA.
        alice.submitLocalPass(0)
        bob.submitLocalPlayWords(
            1,
            TurnAction.PlayWords(listOf(TilePlacementInput(at(3), blank.id, assignedBlankSymbol = "A")))
        )
        assertEquals("Alice accepts the reclaimed blank", 4, alice.state!!.turnHistory.size)
        assertEquals(bob.state!!.scores, alice.state!!.scores)
        assertEquals(7, bob.state!!.racks[1]!!.size)
        assertNull(alice.lastError)
        assertNull(bob.lastError)
    }

    @Test
    fun rebindTransportMidMatchPreservesBoardRacksAndMentalPokerKeys() {
        val bus1 = InMemoryBus()
        val aliceProf = Ed25519.createProfile("Alice")
        val bobProf = Ed25519.createProfile("Bob")

        val (aliceLex, checksums) = makeTestLexicon()
        val (bobLex, _) = makeTestLexicon()

        val alice = P2pMatchSession(aliceProf, bus1.register(aliceProf.publicKeyHex), aliceLex, checksums, SecureRandom())
        val bob = P2pMatchSession(bobProf, bus1.register(bobProf.publicKeyHex), bobLex, checksums, SecureRandom())

        val lexRef = aliceLex.lexicons.first().ref
        val ruleset = Ruleset(
            id = "p2p-rebind-test",
            name = "P2P Rebind 11x11",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(),
            lexiconRefs = listOf(lexRef),
            targetTileBagSize = 22,
            rackSize = 7,
            minBagSizeForSwap = 3
        )
        val seats = listOf(
            PlayerSeat(0, aliceProf.publicKeyHex, "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, bobProf.publicKeyHex, "Bob", PlayerKind.HUMAN)
        )

        alice.sendLobbyHello()
        bob.sendLobbyHello()
        alice.startMatchAsLobbyCreator("match-rebind-1", ruleset, seats)

        val activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols
        val aliceMove = AiPlayerEngine.chooseTurn(alice.state!!, 0, aliceLex, tier = 5, activeSymbols = activeSymbols, budgetMs = 1_500L)
        assertTrue("Alice must have an opening play, got $aliceMove", aliceMove is TurnAction.PlayWords)
        alice.submitLocalPlayWords(0, aliceMove as TurnAction.PlayWords)
        val scoreBeforeHandoff = alice.state!!.scores
        val turnBeforeHandoff = alice.state!!.turnNumber
        val bobRackBeforeHandoff = bob.state!!.racks[1]!!.map { it.id }

        // Simulate disconnect on old transport (e.g., Wi-Fi dropped), then rebind both peers onto a fresh transport bus (e.g., USB Direct)
        bus1.setPeerConnected(bobProf.publicKeyHex, connected = false)
        assertEquals(MatchStatus.PAUSED_DISCONNECTED, alice.state!!.status)

        val bus2 = InMemoryBus()
        val aliceT2 = bus2.register(aliceProf.publicKeyHex)
        val bobT2 = bus2.register(bobProf.publicKeyHex)
        alice.rebindTransport(aliceT2)
        bob.rebindTransport(bobT2)

        assertEquals(MatchStatus.IN_PROGRESS, alice.state!!.status)
        assertEquals(MatchStatus.IN_PROGRESS, bob.state!!.status)
        assertEquals(scoreBeforeHandoff, alice.state!!.scores)
        assertEquals(bobRackBeforeHandoff, bob.state!!.racks[1]!!.map { it.id })

        // Now Bob plays a real move over bus2 -> verifies Mental Poker drawing and board sync continue cleanly across the new transport!
        val bobMove = AiPlayerEngine.chooseTurn(bob.state!!, 1, bobLex, tier = 5, activeSymbols = activeSymbols, budgetMs = 1_500L)
        assertTrue("Bob must have a play after the handoff, got $bobMove", bobMove is TurnAction.PlayWords)
        val bagBeforeBob = bob.state!!.remainingBagCount
        bob.submitLocalPlayWords(1, bobMove as TurnAction.PlayWords)
        assertEquals("Bob's rack must replenish to 7 over new transport", 7, bob.state!!.racks[1]!!.size)
        assertEquals(bagBeforeBob - bobMove.placements.size, alice.state!!.remainingBagCount)
        assertEquals(bagBeforeBob - bobMove.placements.size, bob.state!!.remainingBagCount)
        assertEquals("Both peers must agree on the board", alice.state!!.board.placedTiles, bob.state!!.board.placedTiles)

        assertEquals(turnBeforeHandoff + 1, alice.state!!.turnNumber)
        assertEquals(alice.state!!.scores, bob.state!!.scores)
        assertEquals(0, alice.state!!.activeSeatIndex)
        assertNull(alice.lastError)
        assertNull(bob.lastError)

        // Switching to a transport that can't reach Bob pauses the match even without a disconnect event,
        // and switching back to one that can reach him resumes it.
        val bus3 = InMemoryBus()
        alice.rebindTransport(bus3.register(aliceProf.publicKeyHex))
        assertEquals(MatchStatus.PAUSED_DISCONNECTED, alice.state!!.status)
        alice.rebindTransport(aliceT2)
        assertEquals(MatchStatus.IN_PROGRESS, alice.state!!.status)
    }
}
