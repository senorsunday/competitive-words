package com.competitivewords.core

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.hexToBytes
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord
import com.competitivewords.core.protocol.P2pMatchSession
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.ReliablePeerTransport
import com.competitivewords.core.util.CompactCompression
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64

class CoreSecurityHardeningTest {

    @Test
    fun ed25519RejectsSmallOrderAndIdentityPublicKeys() {
        val profile = Ed25519.createProfile("Verifier")
        val message = "CW-TURN-PAYLOAD".toByteArray(Charsets.UTF_8)
        val validSig = Ed25519.sign(message, profile.privateKeyHex.hexToBytes())
        assertTrue(Ed25519.verify(message, validSig, profile.publicKeyHex.hexToBytes()))

        // Known Ed25519 low-order torsion points (order 1, 2, 4, 8)
        val identityPointHex = "01" + "00".repeat(31) // (0, 1) neutral element
        val order2PointHex = "ec" + "ff".repeat(30) + "7f" // (0, -1) order 2
        val order4PointHex = "00".repeat(32) // (sqrt(-1), 0) order 4
        val forgedSig = (identityPointHex + "00".repeat(32)).hexToBytes()

        assertFalse(
            "Identity point public key must be rejected",
            Ed25519.verify(message, forgedSig, identityPointHex.hexToBytes())
        )
        assertFalse(
            "Order-2 torsion public key must be rejected",
            Ed25519.verify(message, forgedSig, order2PointHex.hexToBytes())
        )
        assertFalse(
            "Order-4 torsion public key must be rejected",
            Ed25519.verify(message, forgedSig, order4PointHex.hexToBytes())
        )
    }

    @Test
    fun compactCompressionRejectsTruncatedDeflateStreamsAndEnforcesCap() {
        val sample = "COMPETITIVE WORDS SECURITY TEST ".repeat(20).toByteArray(Charsets.UTF_8)
        val compressed = CompactCompression.deflateRaw(sample)
        assertArrayEquals(sample, CompactCompression.inflateRaw(compressed, maxOutputBytes = sample.size + 64))

        // Truncated deflate stream must fail instead of silently returning partial bytes
        val truncated = compressed.copyOf(maxOf(1, compressed.size / 2))
        try {
            CompactCompression.inflateRaw(truncated, maxOutputBytes = sample.size + 64)
            fail("Expected truncated deflate stream to throw")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // Oversized payload exceeding maxOutputBytes must be rejected
        try {
            CompactCompression.inflateRaw(compressed, maxOutputBytes = 16)
            fail("Expected decompressed payload exceeding maxOutputBytes to throw")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun p2pMatchSessionRejectsSpoofedOverridesResignsAndMidMatchRulesetReset() {
        val alice = Ed25519.createProfile("Alice")
        val bob = Ed25519.createProfile("Bob")
        val mallory = Ed25519.createProfile("Mallory")
        val single = LexiconLoader.loadFromText("en-test", "en", "Test EN", "CAT\nDOG\nTREE\nWORD\nPLAY")
        val lexicon = CompositeLexicon(listOf(single), splitDigraphs = true)
        val checksums = mapOf(single.ref.id to single.ref.sha256)

        val transports = LinkedHashMap<String, TestPeerTransport>()
        fun register(peerId: String): TestPeerTransport {
            val t = TestPeerTransport(peerId, transports)
            transports[peerId] = t
            return t
        }
        val tAlice = register(alice.publicKeyHex)
        val tBob = register(bob.publicKeyHex)

        val sAlice = P2pMatchSession(alice, tAlice, lexicon, checksums, SecureRandom(byteArrayOf(1)))
        val sBob = P2pMatchSession(bob, tBob, lexicon, checksums, SecureRandom(byteArrayOf(2)))
        sAlice.sendLobbyHello()
        sBob.sendLobbyHello()

        val ruleset = Ruleset(
            id = "sec-test",
            name = "Sec Test",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
            lexiconRefs = listOf(single.ref),
            targetTileBagSize = 40,
            rackSize = 7,
            minBagSizeForSwap = 3,
            overrideLock = false
        )
        val seats = listOf(
            PlayerSeat(0, alice.publicKeyHex, alice.displayName, PlayerKind.HUMAN),
            PlayerSeat(1, bob.publicKeyHex, bob.displayName, PlayerKind.HUMAN)
        )
        sAlice.startMatchAsLobbyCreator("match-sec-1", ruleset, seats)
        val originalMatchId = sBob.matchId
        assertEquals("match-sec-1", originalMatchId)
        assertNotNull(sBob.state)

        // 1. Mid-match RulesetSync from Mallory must be ignored and not reset the active match
        tBob.inject(
            fromPeer = mallory.publicKeyHex,
            msg = PeerMessage.RulesetSync(
                matchId = "forged-match-id",
                ruleset = ruleset,
                seats = seats
            )
        )
        assertEquals(originalMatchId, sBob.matchId)

        // 2. Spoofed WordOverrideProposed claiming Alice as proposer but sent by Mallory must be rejected
        tBob.inject(
            fromPeer = mallory.publicKeyHex,
            msg = PeerMessage.WordOverrideProposed(
                matchId = originalMatchId!!,
                proposalId = "spoof-prop-1",
                word = "ZZZZ",
                isBan = false,
                proposedByPlayerId = alice.publicKeyHex
            )
        )
        assertTrue("Spoofed override proposal must be rejected", sBob.activeOverrideProposals.isEmpty())

        // 3. Spoofed ResignKeyRelease claiming Alice resigned but sent by Mallory with invalid signature must be rejected
        val forgedRecord = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = alice.publicKeyHex,
            action = TurnAction.Resign,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 1_700_000_000_000L,
            signatureHex = "00".repeat(64)
        )
        tBob.inject(
            fromPeer = mallory.publicKeyHex,
            msg = PeerMessage.ResignKeyRelease(
                matchId = originalMatchId,
                seatIndex = 0,
                record = forgedRecord,
                releasedUndrawnKeysHex = emptyMap()
            )
        )
        assertFalse("Spoofed resignation must not mark Alice resigned", 0 in sBob.state!!.resignedSeats)
    }

    @Test
    fun reliablePeerTransportEnforcesMonotonicReplayFloorAndSizeCap() {
        val rawTransport = TestPeerTransport("local-peer", emptyMap())
        val delivered = mutableListOf<PeerMessage>()
        val integrityErrors = mutableListOf<String>()
        val reliable = ReliablePeerTransport(
            delegate = rawTransport,
            encodePayload = { "ok".toByteArray(Charsets.UTF_8) },
            decodePayload = { PeerMessage.AckFrame(seqId = 1L, ok = true) },
            onIntegrityError = { _, reason -> integrityErrors.add(reason) }
        )
        try {
            reliable.setMessageListener { _, msg -> delivered.add(msg) }
            val payload = "hello".toByteArray(Charsets.UTF_8)
            val crc = ReliablePeerTransport.computeCrc32Hex(payload)
            val b64 = Base64.getEncoder().encodeToString(payload)

            // Reject non-positive seqId
            rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(0L, crc, b64))
            assertEquals(0, delivered.size)

            // Deliver 514 distinct envelopes to advance the monotonic replay floor past seq=1
            for (seq in 1L..514L) {
                rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(seq, crc, b64))
            }
            assertEquals(514, delivered.size)

            // Replaying seq=1 after window eviction MUST still be rejected by monotonic floor
            rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(1L, crc, b64))
            assertEquals(514, delivered.size)

            // Oversized base64 envelope must be rejected before decode
            val hugeB64 = "A".repeat(3 * 1024 * 1024)
            rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(600L, crc, hugeB64))
            assertEquals(514, delivered.size)
            assertTrue(integrityErrors.any { it.contains("Oversized") })
        } finally {
            reliable.shutdown()
        }
    }

    @Test
    fun uhfStreamDemodulatorClampsLengthPreBoundsMemoryAndExpiresStaleTransfers() {
        val demod = UhfAcousticModem.StreamDemodulator(UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK)

        // 1. Passing an out-of-bounds length must clamp safely without throwing or allocating huge arrays
        demod.feed(ShortArray(64), length = Int.MAX_VALUE)
        assertEquals(0 to 0, demod.chunkProgress)

        // 2. Feed only chunk 0 of a 2-chunk transfer (packetId = 7)
        val stalePayload = "STALE-PARTIAL-PAYLOAD-".repeat(4).toByteArray(Charsets.UTF_8) // > 48 bytes -> 2 chunks
        val staleBursts = UhfAcousticModem.modulatePacket(
            type = UhfAcousticModem.PacketType.TURN_STATE,
            payload = stalePayload,
            band = UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK,
            packetId = 7
        )
        assertEquals(2, staleBursts.size)
        val decodedPackets = mutableListOf<UhfAcousticModem.DecodedPacket>()
        demod.feed(staleBursts[0], onPacket = { decodedPackets.add(it) })
        demod.feed(ShortArray(UhfAcousticModem.SYMBOL_SAMPLES * 2), onPacket = { decodedPackets.add(it) })
        assertEquals(1 to 2, demod.chunkProgress)
        assertTrue(decodedPackets.isEmpty())

        // 3. Feed >30 seconds of silence -> stale partial transfer must expire
        val oneSecondSilence = ShortArray(UhfAcousticModem.SAMPLE_RATE)
        repeat(31) {
            demod.feed(oneSecondSilence, onPacket = { decodedPackets.add(it) })
        }
        assertEquals(0 to 0, demod.chunkProgress)

        // 4. Reusing packetId = 7 for a fresh 2-chunk transfer must assemble cleanly without stale chunk 0 collision
        val freshPayload = "FRESH-REPLACEMENT-MSG-".repeat(4).toByteArray(Charsets.UTF_8)
        val freshBursts = UhfAcousticModem.modulatePacket(
            type = UhfAcousticModem.PacketType.TURN_STATE,
            payload = freshPayload,
            band = UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK,
            packetId = 7
        )
        for (burst in freshBursts) {
            demod.feed(burst, onPacket = { decodedPackets.add(it) })
        }
        demod.feed(ShortArray(UhfAcousticModem.SYMBOL_SAMPLES * 2), onPacket = { decodedPackets.add(it) })
        assertEquals(1, decodedPackets.size)
        assertArrayEquals(freshPayload, decodedPackets.single().payload)
    }

    @Test
    fun hexCodecAndMentalPokerRejectInvalidGroupElementsAndOversizedHex() {
        // 1. HexCodec rejects negative, non-hex, empty, and oversized strings
        for (bad in listOf("", "-1a", "+ff", "xyz", "a".repeat(513))) {
            var threw = false
            try {
                com.competitivewords.core.protocol.HexCodec.hexToBigInt(bad)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected HexCodec.hexToBigInt to reject '$bad'", threw)
        }

        // 2. MentalPokerGroup rejects 0, 1, P-1, >= P, and non-quadratic residues (order 2 or 2Q)
        val p = com.competitivewords.core.crypto.MentalPokerGroup.P
        val q = com.competitivewords.core.crypto.MentalPokerGroup.Q
        // P - 1 has order 2 (not in prime-order subgroup QR_p of odd order Q)
        val badElements = listOf(
            java.math.BigInteger.ZERO,
            java.math.BigInteger.ONE,
            p.subtract(java.math.BigInteger.ONE),
            p,
            p.add(java.math.BigInteger.TEN)
        )
        for (elem in badElements) {
            var threw = false
            try {
                com.competitivewords.core.crypto.MentalPokerGroup.requireValidGroupElement(elem)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected MentalPokerGroup to reject invalid element $elem", threw)
        }

        // 3. MentalPokerGroup rejects 0, negative, and >= Q exponents
        for (exp in listOf(java.math.BigInteger.ZERO, java.math.BigInteger.valueOf(-1), q, q.add(java.math.BigInteger.ONE))) {
            var threw = false
            try {
                com.competitivewords.core.crypto.MentalPokerGroup.requireValidExponent(exp)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected MentalPokerGroup to reject invalid exponent $exp", threw)
        }
    }

    @Test
    fun p2pMatchSessionBlocksTurnReplayMidMatchLockResetSwapHijackAndBagDrain() {
        val alice = Ed25519.createProfile("Alice")
        val bob = Ed25519.createProfile("Bob")
        val single = LexiconLoader.loadFromText("en-test", "en", "Test EN", "CAT\nDOG\nAT\nTO\nON\nIN\nAN")
        val lexicon = CompositeLexicon(listOf(single), splitDigraphs = true)
        val checksums = mapOf(single.ref.id to single.ref.sha256)

        val transports = LinkedHashMap<String, TestPeerTransport>()
        fun register(peerId: String): TestPeerTransport {
            val t = TestPeerTransport(peerId, transports)
            transports[peerId] = t
            return t
        }
        val tAlice = register(alice.publicKeyHex)
        val tBob = register(bob.publicKeyHex)

        val sAlice = P2pMatchSession(alice, tAlice, lexicon, checksums, SecureRandom(byteArrayOf(11)))
        val sBob = P2pMatchSession(bob, tBob, lexicon, checksums, SecureRandom(byteArrayOf(22)))
        sAlice.sendLobbyHello()
        sBob.sendLobbyHello()

        val ruleset = Ruleset(
            id = "sec-p3",
            name = "Sec P3",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(),
            lexiconRefs = listOf(single.ref),
            targetTileBagSize = 40,
            rackSize = 7,
            minBagSizeForSwap = 3
        )
        val seats = listOf(
            PlayerSeat(0, alice.publicKeyHex, alice.displayName, PlayerKind.HUMAN),
            PlayerSeat(1, bob.publicKeyHex, bob.displayName, PlayerKind.HUMAN)
        )
        sAlice.startMatchAsLobbyCreator("match-p3-1", ruleset, seats)

        // Turn 1: Alice legitimately passes
        sAlice.submitLocalPass(0)
        val aliceTurn1Record = sBob.state!!.turnHistory.first()
        assertEquals(2, sBob.state!!.turnNumber)
        assertEquals(1, sBob.state!!.activeSeatIndex)

        // Turn 2: Bob legitimately passes -> now Turn 3, Alice's turn again
        sBob.submitLocalPass(1)
        assertEquals(3, sBob.state!!.turnNumber)
        assertEquals(0, sBob.state!!.activeSeatIndex)

        // 1. Replay attack: re-injecting Alice's validly signed Turn 1 Pass on Turn 3 MUST be rejected
        tBob.inject(
            fromPeer = alice.publicKeyHex,
            msg = PeerMessage.SignedTurnBroadcast("match-p3-1", aliceTurn1Record)
        )
        assertEquals("Replayed Turn 1 must not advance Turn 3", 3, sBob.state!!.turnNumber)
        assertEquals("Active seat must remain Alice (0)", 0, sBob.state!!.activeSeatIndex)

        // 2. Mid-match LockSlotsStep reset attempt MUST be ignored
        val bagBefore = sBob.state!!.remainingBagCount
        val validElemHex = com.competitivewords.core.protocol.HexCodec.bigIntToHex(
            com.competitivewords.core.crypto.MentalPokerGroup.mapTileIdToGroupElement("match-p3-1", 0)
        )
        tBob.inject(
            fromPeer = bob.publicKeyHex,
            msg = PeerMessage.LockSlotsStep(
                matchId = "match-p3-1",
                stepIndex = 1,
                slotIds = (0 until 40).toList(),
                lockedDeckHex = List(40) { validElemHex }
            )
        )
        assertEquals("Mid-match LockSlotsStep must not reset turnNumber", 3, sBob.state!!.turnNumber)
        assertEquals("Mid-match LockSlotsStep must not reset bag count", bagBefore, sBob.state!!.remainingBagCount)

        // 3. Out-of-turn SwapLockStep hijack attempt by Bob (seat 1) while it is Alice's turn (seat 0) MUST be ignored
        tAlice.inject(
            fromPeer = bob.publicKeyHex,
            msg = PeerMessage.SwapLockStep(
                matchId = "match-p3-1",
                swapperSeatIndex = 1,
                newSlotIds = (100 until 100 + bagBefore + 2).toList(),
                stepIndex = 2,
                lockedHex = List(bagBefore + 2) { validElemHex }
            )
        )
        assertEquals("Out-of-turn SwapLockStep must not alter bag count", bagBefore, sAlice.state!!.remainingBagCount)

        // 4. Inflated drawnCount bag-drain attempt on PlayWords MUST be rejected
        val aliceRackTile = sAlice.state!!.racks[0]!!.first()
        val forgedPlay = TurnRecord(
            turnNumber = 3,
            seatIndex = 0,
            playerId = alice.publicKeyHex,
            action = TurnAction.PlayWords(
                listOf(
                    com.competitivewords.core.model.TilePlacementInput(
                        coord = com.competitivewords.core.model.Coord(5, 5),
                        tileId = aliceRackTile.id
                    )
                )
            ),
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = System.currentTimeMillis()
        )
        val signedForgedPlay = com.competitivewords.core.engine.MatchEngine.signTurnRecord(
            "match-p3-1",
            forgedPlay,
            alice.privateKeyHex
        )
        tBob.inject(
            fromPeer = alice.publicKeyHex,
            msg = PeerMessage.SignedTurnBroadcast(
                matchId = "match-p3-1",
                record = signedForgedPlay,
                playedSlotRevealKeysHex = emptyMap(),
                playedTileSlots = emptyMap(),
                drawnCount = 25
            )
        )
        assertEquals("Bag-drain PlayWords with inflated drawnCount must be rejected", 3, sBob.state!!.turnNumber)
        assertEquals("Bag count must remain untouched", bagBefore, sBob.state!!.remainingBagCount)
    }

    private class TestPeerTransport(
        override val localPeerId: String,
        private val registry: Map<String, TestPeerTransport>
    ) : PeerTransport {
        private var messageListener: ((String, PeerMessage) -> Unit)? = null
        private var connectionListener: ((String, Boolean) -> Unit)? = null

        override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
            registry[targetPeerId]?.messageListener?.invoke(localPeerId, message)
        }

        override fun broadcast(message: PeerMessage) {
            for ((peerId, t) in registry) {
                if (peerId != localPeerId) {
                    t.messageListener?.invoke(localPeerId, message)
                }
            }
        }

        override fun setMessageListener(listener: (String, PeerMessage) -> Unit) {
            messageListener = listener
        }

        override fun setConnectionListener(listener: (String, Boolean) -> Unit) {
            connectionListener = listener
        }

        override fun connectedPeerIds(): Set<String> = registry.keys.filter { it != localPeerId }.toSet()

        fun inject(fromPeer: String, msg: PeerMessage) {
            messageListener?.invoke(fromPeer, msg)
        }
    }
}
