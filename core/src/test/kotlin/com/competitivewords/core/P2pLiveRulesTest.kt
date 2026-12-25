package com.competitivewords.core

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.P2pMatchSession
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Challenges, the catch-up blank and tile ownership in live matches: every phone must end up with the same game. */
class P2pLiveRulesTest {

    private class Bus {
        val transports = LinkedHashMap<String, BusTransport>()
        val sent = ArrayList<Triple<String, String, PeerMessage>>()

        /** Changes or drops (null) a message on its way. */
        var intercept: (from: String, to: String, msg: PeerMessage) -> PeerMessage? = { _, _, msg -> msg }

        fun deliver(from: String, to: String, msg: PeerMessage) {
            sent.add(Triple(from, to, msg))
            val arriving = intercept(from, to, msg) ?: return
            transports[to]?.listener?.invoke(from, arriving)
        }
    }

    private class BusTransport(override val localPeerId: String, private val bus: Bus) : PeerTransport {
        var listener: ((String, PeerMessage) -> Unit)? = null
        override fun sendToPeer(targetPeerId: String, message: PeerMessage) = bus.deliver(localPeerId, targetPeerId, message)
        override fun broadcast(message: PeerMessage) =
            bus.transports.keys.filter { it != localPeerId }.forEach { bus.deliver(localPeerId, it, message) }
        override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { this.listener = listener }
        override fun setConnectionListener(listener: (String, Boolean) -> Unit) {}
        override fun connectedPeerIds(): Set<String> = bus.transports.keys - localPeerId
    }

    private class Table(names: List<String>, rules: (Ruleset) -> Ruleset) {
        val bus = Bus()
        val profiles = names.map { Ed25519.createProfile(it) }
        // Every pair of letters is a word and nothing longer is, so tests can pick real and fake words at will.
        private val lexicons = profiles.map {
            val pairs = ('A'..'Z').flatMap { a -> ('A'..'Z').map { b -> "$a$b" } }
            CompositeLexicon(listOf(LexiconLoader.loadFromText("pairs", "en", "Pairs", pairs.joinToString("\n"))), splitDigraphs = true)
        }
        private val ref = lexicons.first().lexicons.first().ref
        val sessions = profiles.mapIndexed { i, prof ->
            val transport = BusTransport(prof.publicKeyHex, bus).also { bus.transports[prof.publicKeyHex] = it }
            P2pMatchSession(prof, transport, lexicons[i], mapOf(ref.id to ref.sha256))
        }

        /** What each phone last showed its player; a finished match shows only once every rack is verified. */
        val shown = arrayOfNulls<MatchState>(sessions.size).also { shown ->
            sessions.forEachIndexed { i, s -> s.addStateListener { shown[i] = it } }
        }
        val ruleset = rules(
            Ruleset(
                id = "live", name = "Live", boardWidth = 11, boardHeight = 11, lexiconRefs = listOf(ref),
                targetTileBagSize = 32, rackSize = 7, minBagSizeForSwap = 1
            )
        )
        val seats = profiles.mapIndexed { i, p -> PlayerSeat(i, p.publicKeyHex, p.displayName, PlayerKind.HUMAN) }

        fun start(): Table = apply {
            sessions.forEach { it.sendLobbyHello() }
            sessions[0].startMatchAsLobbyCreator("live-match", ruleset, seats)
            assertAgreed()
        }

        val state: MatchState get() = sessions[0].state!!
        fun rack(seat: Int): List<Tile> = sessions[seat].state!!.racks[seat].orEmpty()

        /** Everything public must match on every phone, and each phone must know exactly its own rack. */
        fun assertAgreed() {
            sessions.forEach { assertNull(it.profile.displayName, it.lastError) }
            fun publicView(s: MatchState) = listOf(
                s.board.placedTiles, s.scores, s.rackCounts, s.remainingBagCount, s.activeSeatIndex, s.turnNumber,
                s.status, s.consecutiveScorelessTurns, s.nextHandicapTileId, s.pendingChallenge?.turnNumber,
                s.turnHistory.map { Triple(it.turnNumber, it.seatIndex, it.scoreDelta) }
            )
            val expected = publicView(state)
            sessions.forEach { assertEquals(it.profile.displayName, expected, publicView(it.state!!)) }
            if (state.status == MatchStatus.IN_PROGRESS) {
                sessions.forEachIndexed { i, s ->
                    val own = s.state!!
                    assertEquals("Seat $i knows its whole rack", own.rackCounts[i], own.racks[i]!!.size)
                    own.racks.filterKeys { it != i }.values.forEach { assertTrue("Other racks stay hidden", it.isEmpty()) }
                }
                val held = sessions.indices.flatMap { rack(it) } + state.board.placedTiles.values.map { it.tile }
                assertEquals("No tile exists twice", held.size, held.map { it.id }.toSet().size)
            } else {
                shown.forEach { assertEquals("Every phone shows the final score", MatchStatus.FINISHED, it!!.status) }
            }
        }

        /** A play of [count] rack tiles in one line; [real] picks one whose words are all in the dictionary. */
        fun findPlay(seat: Int, count: Int, real: Boolean, tiles: List<Tile> = rack(seat).take(count)): TurnAction.PlayWords? {
            val session = sessions[seat]
            val s = session.state!!
            for (y in 0 until s.board.height) for (x in 0 until s.board.width) for (down in listOf(false, true)) {
                val coords = (0 until count).map { if (down) Coord(x, y + it) else Coord(x + it, y) }
                if (coords.any { it.x >= s.board.width || it.y >= s.board.height || s.board.placedTiles[it] != null }) continue
                val play = TurnAction.PlayWords(
                    tiles.zip(coords).map { (t, c) -> TilePlacementInput(c, t.id, if (t.isBlank) "E" else null) }
                )
                val preview = MatchEngine.previewPlay(s, seat, play, session.lexicon)
                if (preview is MatchEngine.MovePreviewResult.Valid && preview.unverifiedWords.isEmpty() == real) return play
            }
            return null
        }
    }

    private fun double(r: Ruleset) = r.copy(challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE)

    @Test
    fun aFakeWordChallengedInALiveMatchComesOffEveryBoard() {
        val table = Table(listOf("Alice", "Bob", "Carol"), ::double).start()
        val (alice, bob, _) = table.sessions
        val results = ArrayList<P2pMatchSession.ChallengeResult>()
        table.sessions.forEach { s -> s.setChallengeListener { results.add(it) } }
        val rackBefore = table.rack(0)
        val bagBefore = table.state.remainingBagCount

        val fake = table.findPlay(0, 3, real = false)!!
        alice.submitLocalPlayWords(0, fake)
        table.assertAgreed()
        assertEquals("New tiles wait until the play is accepted", 4, table.rack(0).size)
        assertEquals(bagBefore, table.state.remainingBagCount)

        // Only the next player may challenge.
        alice.submitLocalChallenge(0)
        table.sessions[2].submitLocalChallenge(2)
        assertEquals(3, table.state.board.placedTiles.size)

        bob.submitLocalChallenge(1)
        table.assertAgreed()
        assertTrue(table.state.board.placedTiles.isEmpty())
        assertEquals(0, table.state.scores[0])
        assertEquals(rackBefore.toSet(), table.rack(0).toSet())
        assertEquals("Bob still has the turn", 1, table.state.activeSeatIndex)
        assertEquals(3, results.size)
        assertTrue(results.all { it.upheld && it.moverSeatIndex == 0 })

        // The returned tiles can be played and swapped again.
        bob.submitLocalPass(1)
        table.sessions[2].submitLocalPass(2)
        alice.submitLocalPlayWords(0, table.findPlay(0, 2, real = true)!!)
        bob.submitLocalPass(1)
        table.assertAgreed()
        assertEquals("Passing accepts the play, so Alice draws", 7, table.rack(0).size)
        table.sessions[2].submitLocalPass(2)
        val returnedTile = fake.placements.map { it.tileId }.first { id -> table.rack(0).any { it.id == id } }
        alice.submitLocalTileSwap(0, listOf(returnedTile))
        table.assertAgreed()
        assertEquals(7, table.rack(0).size)
    }

    @Test
    fun aFailedChallengeCostsTheSameOnEveryPhone() {
        for (policy in listOf(ChallengePolicy.DOUBLE_CHALLENGE, ChallengePolicy.FIVE_POINT_PENALTY)) {
            val table = Table(listOf("Alice", "Bob", "Carol")) { it.copy(challengePolicy = policy) }.start()
            table.sessions[0].submitLocalPlayWords(0, table.findPlay(0, 2, real = true)!!)
            val score = table.state.scores.getValue(0)
            table.sessions[1].submitLocalChallenge(1)
            table.assertAgreed()
            assertEquals(2, table.state.board.placedTiles.size)
            assertEquals("The play stands, so Alice draws", 7, table.rack(0).size)
            if (policy == ChallengePolicy.DOUBLE_CHALLENGE) {
                assertEquals(2, table.state.activeSeatIndex)
            } else {
                assertEquals(1, table.state.activeSeatIndex)
                assertEquals(score + 5, table.state.scores[0])
            }
        }
    }

    @Test
    fun aTurnThatOvertakesItsChallengeWaitsForIt() {
        val table = Table(listOf("Alice", "Bob", "Carol"), ::double).start()
        val carol = table.profiles[2].publicKeyHex
        table.sessions[0].submitLocalPlayWords(0, table.findPlay(0, 3, real = false)!!)
        var late: Pair<String, PeerMessage>? = null
        table.bus.intercept = { from, to, msg ->
            if (to == carol && msg is PeerMessage.ChallengeBroadcast) { late = from to msg; null } else msg
        }
        table.sessions[1].submitLocalChallenge(1)
        table.sessions[1].submitLocalPlayWords(1, table.findPlay(1, 2, real = true)!!)
        assertEquals("Carol waits for the challenge", 1, table.sessions[2].state!!.activeSeatIndex)
        table.bus.transports.getValue(carol).listener!!.invoke(late!!.first, late!!.second)
        table.assertAgreed()
        assertEquals(2, table.state.activeSeatIndex)
    }

    @Test
    fun theCatchUpBlankIsTheSameTileOnEveryPhoneAndCanBePlayed() {
        val table = Table(listOf("Alice", "Bob", "Carol")) { it.copy(handicapBlankDeficit = 1) }.start()
        val pair = table.rack(0).filter { it.points > 0 }.take(1) + table.rack(0).filter { it.points > 0 }.drop(1).take(1)
        table.sessions[0].submitLocalPlayWords(0, table.findPlay(0, 2, real = true, tiles = pair)!!)
        table.assertAgreed()
        // Alice leads Bob but Carol also has nothing, and Bob trails only when everyone else is ahead.
        table.sessions[1].submitLocalPlayWords(1, table.findPlay(1, 1, real = true, tiles = table.rack(1).filter { it.points > 0 }.take(1))!!)
        table.assertAgreed()
        assertEquals("Carol trails both and gets the blank", 8, table.state.rackCounts[2])
        val blank = table.rack(2).single { it.id >= MatchState.FIRST_HANDICAP_TILE_ID }
        assertFalse(table.sessions[2].canSwapTile(2, blank.id))

        table.sessions[2].submitLocalPlayWords(2, table.findPlay(2, 1, real = true, tiles = listOf(blank))!!)
        table.assertAgreed()
        assertTrue(table.state.board.placedTiles.values.any { it.tile.id == blank.id })
        assertEquals(8, table.state.rackCounts[2])
    }

    @Test
    fun wholeMatchesWithChallengesSwapsAndCatchUpBlanksStayInStep() {
        var upheld = 0
        var failed = 0
        var goingOutAnswers = 0
        var catchUpBlanks = 0
        for (seed in 1..8) {
            val rng = Random(seed)
            val table = Table(if (seed % 2 == 0) listOf("Alice", "Bob") else listOf("Alice", "Bob", "Carol")) {
                it.copy(
                    challengePolicy = if (seed % 3 == 0) ChallengePolicy.FIVE_POINT_PENALTY else ChallengePolicy.DOUBLE_CHALLENGE,
                    handicapBlankDeficit = if (seed % 4 == 1) 0 else 5,
                    scorelessTurnsMultiplier = 3
                )
            }.start()
            table.sessions[0].setChallengeListener { if (it.upheld) upheld++ else failed++ }
            var steps = 0
            while (table.state.status == MatchStatus.IN_PROGRESS && steps++ < 120) {
                val seat = table.state.activeSeatIndex
                val session = table.sessions[seat]
                if (MatchEngine.isGoingOutChallengePending(table.state)) goingOutAnswers++
                if (table.state.pendingChallenge != null && rng.nextInt(100) < 45) {
                    session.submitLocalChallenge(seat)
                    table.assertAgreed()
                    if (table.state.status != MatchStatus.IN_PROGRESS || table.state.activeSeatIndex != seat) continue
                }
                val rack = table.rack(seat).shuffled(rng)
                val count = rng.nextInt(1, 5).coerceAtMost(rack.size)
                val play = if (rng.nextInt(100) < 80) {
                    table.findPlay(seat, count, real = rng.nextInt(100) < 50, tiles = rack.take(count))
                        ?: table.findPlay(seat, 1, real = true, tiles = rack.take(1))
                } else {
                    null
                }
                val swappable = rack.filter { session.canSwapTile(seat, it.id) }.take(2)
                when {
                    play != null -> session.submitLocalPlayWords(seat, play)
                    swappable.isNotEmpty() && table.state.remainingBagCount >= 8 -> session.submitLocalTileSwap(seat, swappable.map { it.id })
                    else -> session.submitLocalPass(seat)
                }
                table.assertAgreed()
            }
            assertEquals("Match $seed finished", MatchStatus.FINISHED, table.state.status)
            catchUpBlanks += table.state.nextHandicapTileId - MatchState.FIRST_HANDICAP_TILE_ID
        }
        for ((what, times) in listOf("voided" to upheld, "upheld plays" to failed, "going out" to goingOutAnswers, "blanks" to catchUpBlanks)) {
            assertTrue("These matches never covered: $what", times > 0)
        }
    }

    // ---- A modified app ----

    /** Bob's own key share for a slot dealt to Alice, which he released to her when she drew it. */
    private fun Table.bobsShares(): Map<Int, String> = bus.sent
        .filter { it.first == profiles[1].publicKeyHex }
        .mapNotNull { it.third as? PeerMessage.DrawKeyShares }
        .filter { it.targetSeatIndex == 0 }
        .flatMap { it.slotKeysHex.entries }
        .associate { it.key to it.value }

    @Test
    fun aModifiedAppCannotPlayTilesDealtToSomeoneElse() {
        val table = Table(listOf("Alice", "Bob")) { it }.start()
        table.sessions[0].submitLocalPass(0)
        val before = table.state
        val shares = table.bobsShares()
        val victim = table.rack(0).first { !it.isBlank }
        val partner = table.rack(0).first { !it.isBlank && it.id != victim.id }
        val s = table.sessions[1].state!!
        val center = s.board.startZone.squares().first()
        val action = TurnAction.PlayWords(
            listOf(TilePlacementInput(center, victim.id), TilePlacementInput(Coord(center.x + 1, center.y), partner.id))
        )
        val preview = MatchEngine.previewPlay(s, 1, action, table.sessions[1].lexicon, mapOf(victim.id to victim, partner.id to partner))
            as MatchEngine.MovePreviewResult.Valid
        val record = MatchEngine.signTurnRecord(
            s.matchId,
            TurnRecord(s.turnNumber, 1, s.seats[1].playerId, action, preview.formedWords, preview.totalScore, 1L),
            table.profiles[1].privateKeyHex
        )
        // Bob can't see which slot holds which tile, but he may guess: try every pairing.
        val aliceIn = table.bus.transports.getValue(table.profiles[0].publicKeyHex).listener!!
        for (a in shares.keys) for (b in shares.keys) {
            if (a == b) continue
            aliceIn(
                table.profiles[1].publicKeyHex,
                PeerMessage.SignedTurnBroadcast(
                    s.matchId, record, mapOf(a to shares.getValue(a), b to shares.getValue(b)),
                    mapOf(victim.id to a, partner.id to b), drawnCount = 2
                )
            )
            assertTrue(table.sessions[0].lastError!!, table.sessions[0].lastError!!.contains("was not dealt to seat 1"))
        }
        assertEquals(before.board.placedTiles, table.sessions[0].state!!.board.placedTiles)
        assertEquals(7, table.rack(0).size)
    }

    @Test
    fun aModifiedAppCannotSwapAwaySomeoneElsesTiles() {
        val table = Table(listOf("Alice", "Bob")) { it }.start()
        table.sessions[0].submitLocalPass(0)
        val aliceId = table.profiles[0].publicKeyHex
        val aliceSlots = table.bobsShares().keys.toList()
        // Bob announces a swap of Alice's slots instead of his own, with their real (public) contents.
        val locked = table.bus.sent.mapNotNull { it.third as? PeerMessage.LockSlotsStep }.maxBy { it.stepIndex }
        val contents = locked.slotIds.zip(locked.lockedDeckHex).toMap()
        table.bus.intercept = { from, to, msg ->
            if (to == aliceId && from != aliceId && msg is PeerMessage.SwapRemaskStep && msg.stepIndex == -1) {
                val stolen = aliceSlots.take(msg.returnedSlotIds.size)
                msg.copy(
                    returnedSlotIds = stolen,
                    poolSlotIds = stolen + msg.poolSlotIds.drop(stolen.size),
                    remaskedHex = stolen.map { contents.getValue(it) } + msg.remaskedHex.drop(stolen.size)
                )
            } else {
                msg
            }
        }
        table.sessions[1].submitLocalTileSwap(1, table.rack(1).take(2).map { it.id })
        assertTrue(
            "Alice must not help reshuffle her own tiles into the bag",
            table.bus.sent.none { (from, _, msg) -> from == aliceId && msg is PeerMessage.SwapRemaskStep }
        )
        val alice = table.sessions[0].state!!
        assertEquals("The turn hasn't moved on", 1, alice.activeSeatIndex)
        assertEquals(7, alice.racks[0]!!.size)
        assertEquals(7, alice.rackCounts[1])
    }

    @Test
    fun aSwapTurnNeedsARealSwap() {
        val table = Table(listOf("Alice", "Bob")) { it }.start()
        val s = table.state
        val fake = MatchEngine.signTurnRecord(
            s.matchId,
            TurnRecord(1, 0, s.seats[0].playerId, TurnAction.TileSwap(listOf(1, 2)), emptyList(), 0, 1L),
            table.profiles[0].privateKeyHex
        )
        table.bus.transports.getValue(table.profiles[1].publicKeyHex).listener!!
            .invoke(table.profiles[0].publicKeyHex, PeerMessage.SignedTurnBroadcast(s.matchId, fake))
        assertEquals(0, table.sessions[1].state!!.activeSeatIndex)
        assertTrue(table.sessions[1].lastError!!.contains("no matching Tile Swap"))
    }

    @Test
    fun aModifiedAppCannotSwapAndThenMoveInTheSameTurn() {
        val table = Table(listOf("Alice", "Bob")) { it }.start()
        val s = table.state
        val pass = MatchEngine.signTurnRecord(
            s.matchId, TurnRecord(1, 0, s.seats[0].playerId, TurnAction.Pass, emptyList(), 0, 1L), table.profiles[0].privateKeyHex
        )
        table.bus.intercept = { _, _, msg ->
            if (msg is PeerMessage.SignedTurnBroadcast) PeerMessage.SignedTurnBroadcast(s.matchId, pass) else msg
        }
        table.sessions[0].submitLocalTileSwap(0, table.rack(0).take(2).map { it.id })
        assertEquals(0, table.sessions[1].state!!.activeSeatIndex)
        assertTrue(table.sessions[1].lastError!!.contains("already took this turn"))
    }

    @Test
    fun aModifiedAppCannotRevealSomeoneElsesRackAtTheEnd() {
        val table = Table(listOf("Alice", "Bob")) { it.copy(scorelessTurnsMultiplier = 1) }.start()
        val (aliceId, bobId) = table.profiles.map { it.publicKeyHex }
        var aliceReveal: PeerMessage.EndGameRackReveal? = null
        var bobsReveal: PeerMessage.EndGameRackReveal? = null
        table.bus.intercept = { from, _, msg ->
            when {
                msg !is PeerMessage.EndGameRackReveal -> msg
                from == aliceId -> { aliceReveal = msg; null }
                else -> { bobsReveal = msg; null }
            }
        }
        table.sessions[0].submitLocalPass(0)
        table.sessions[1].submitLocalPass(1)
        val shares = table.bobsShares()
        val copied = aliceReveal!!.copy(
            seatIndex = 1,
            rackSlotRevealKeysHex = aliceReveal!!.rackTileSlots.values.associateWith { shares.getValue(it) }
        )
        val aliceIn = table.bus.transports.getValue(aliceId).listener!!
        aliceIn(bobId, copied)
        assertEquals("Alice doesn't take her own rack as Bob's", MatchStatus.IN_PROGRESS, table.shown[0]!!.status)
        aliceIn(bobId, bobsReveal!!)
        assertEquals(MatchStatus.FINISHED, table.shown[0]!!.status)
        assertEquals(-table.rack(1).sumOf { it.points }, table.shown[0]!!.scores[1])
    }

    // ---- Older versions ----

    @Test
    fun aPhoneOnAnOlderVersionIsKeptOutOfRulesItCannotPlay() {
        val table = Table(listOf("Alice", "Bob"), ::double)
        val (aliceId, bobId) = table.profiles.map { it.publicKeyHex }
        table.bus.intercept = { from, _, msg ->
            if (from == bobId && msg is PeerMessage.LobbyHello) msg.copy(capabilities = emptySet()) else msg
        }
        table.sessions.forEach { it.sendLobbyHello() }
        val alice = table.sessions[0]
        assertEquals(listOf(bobId), alice.peersTooOldFor(table.ruleset, listOf(aliceId, bobId)))
        assertThrows(IllegalArgumentException::class.java) { alice.startMatchAsLobbyCreator("m", table.ruleset, table.seats) }
        // The plain rules still work with it.
        val plain = table.ruleset.copy(challengePolicy = ChallengePolicy.NONE)
        assertTrue(alice.peersTooOldFor(plain, listOf(aliceId, bobId)).isEmpty())
        alice.startMatchAsLobbyCreator("m", plain, table.seats)
        table.assertAgreed()
    }

    @Test
    fun aMatchFromAnOlderVersionWithThoseRulesIsRefused() {
        val table = Table(listOf("Alice", "Bob"), ::double)
        var outdated: String? = null
        table.sessions[1].setOutdatedPeerListener { outdated = it }
        table.bus.intercept = { _, _, msg -> if (msg is PeerMessage.RulesetSync) msg.copy(liveRules = false) else msg }
        table.sessions.forEach { it.sendLobbyHello() }
        table.sessions[0].startMatchAsLobbyCreator("m", table.ruleset, table.seats)
        assertEquals(table.profiles[0].publicKeyHex, outdated)
        assertNull(table.sessions[1].state)
    }
}
