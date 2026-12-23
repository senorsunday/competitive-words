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
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.ProtoWire
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.ReplayHtmlExporter
import com.competitivewords.core.util.SeededTurnCodec
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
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
            targetTileBagSize = 20,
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

        // Each check is isolated: every rejected message fails exactly one condition, and a control
        // that passes all of them is accepted.

        // 1a. Mid-match RulesetSync from Alice, a seated member: only the active-match guard applies.
        tBob.inject(
            fromPeer = alice.publicKeyHex,
            msg = PeerMessage.RulesetSync(matchId = "reset-by-member", ruleset = ruleset, seats = seats)
        )
        assertEquals("A member can't reset an active match", originalMatchId, sBob.matchId)
        // 1b. Same from Mallory, who also isn't a member: still ignored.
        tBob.inject(
            fromPeer = mallory.publicKeyHex,
            msg = PeerMessage.RulesetSync(matchId = "forged-match-id", ruleset = ruleset, seats = seats)
        )
        assertEquals(originalMatchId, sBob.matchId)

        // 2a. Sent by Alice but claiming Bob (also seated) as proposer: only the identity check fails.
        tBob.inject(
            fromPeer = alice.publicKeyHex,
            msg = PeerMessage.WordOverrideProposed(
                matchId = originalMatchId!!, proposalId = "claims-bob", word = "ZZZZ", isBan = false,
                proposedByPlayerId = bob.publicKeyHex
            )
        )
        assertFalse("Proposer must be the sender", "claims-bob" in sBob.activeOverrideProposals)
        // 2b. Mallory proposing as herself: identity matches, but she holds no seat.
        tBob.inject(
            fromPeer = mallory.publicKeyHex,
            msg = PeerMessage.WordOverrideProposed(
                matchId = originalMatchId, proposalId = "unseated", word = "ZZZZ", isBan = false,
                proposedByPlayerId = mallory.publicKeyHex
            )
        )
        assertFalse("Proposer must hold a seat", "unseated" in sBob.activeOverrideProposals)
        // 2c. Control: Alice proposing as herself is accepted.
        tBob.inject(
            fromPeer = alice.publicKeyHex,
            msg = PeerMessage.WordOverrideProposed(
                matchId = originalMatchId, proposalId = "genuine", word = "ZZZZ", isBan = false,
                proposedByPlayerId = alice.publicKeyHex
            )
        )
        assertTrue("A seated sender proposing as herself is accepted", "genuine" in sBob.activeOverrideProposals)

        // 3. Resignations: sender and signature are checked separately.
        val unsignedRecord = TurnRecord(
            turnNumber = sBob.state!!.turnNumber,
            seatIndex = 0,
            playerId = alice.publicKeyHex,
            action = TurnAction.Resign,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 1_700_000_000_000L,
            signatureHex = "00".repeat(64)
        )
        val signedRecord = com.competitivewords.core.engine.MatchEngine.signTurnRecord(originalMatchId, unsignedRecord, alice.privateKeyHex)
        fun resign(from: String, record: TurnRecord) = tBob.inject(
            fromPeer = from,
            msg = PeerMessage.ResignKeyRelease(
                matchId = originalMatchId, seatIndex = 0, record = record, releasedUndrawnKeysHex = emptyMap()
            )
        )
        // 3a. Validly signed by Alice but relayed by Mallory: only the sender check fails.
        resign(mallory.publicKeyHex, signedRecord)
        assertFalse("Only Alice's peer may deliver her resignation", 0 in sBob.state!!.resignedSeats)
        // 3b. From Alice's peer with a bad signature: only the signature check fails.
        resign(alice.publicKeyHex, unsignedRecord)
        assertFalse("An unsigned resignation must be rejected", 0 in sBob.state!!.resignedSeats)
        // 3c. Control: Alice's peer with her valid signature is accepted.
        resign(alice.publicKeyHex, signedRecord)
        assertTrue("A signed resignation from Alice's peer is accepted", 0 in sBob.state!!.resignedSeats)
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
            assertTrue("seq=0 must be reported as invalid: $integrityErrors", integrityErrors.any { it == "Invalid seq=0" })
            assertTrue(
                "seq=0 must not receive any ACK: ${rawTransport.sent}",
                rawTransport.sent.none { (_, m) -> m is PeerMessage.AckFrame && m.seqId == 0L }
            )

            // Deliver 514 distinct envelopes to advance the monotonic replay floor past seq=1
            for (seq in 1L..514L) {
                rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(seq, crc, b64))
            }
            assertEquals(514, delivered.size)

            // Replaying seq=1 after window eviction MUST still be rejected by monotonic floor
            rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(1L, crc, b64))
            assertEquals(514, delivered.size)

            // Oversized base64 envelope must be rejected before decode
            val hugeB64 = "A".repeat(5 * 1024 * 1024)
            rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(600L, crc, hugeB64))
            assertEquals(514, delivered.size)
            assertTrue(integrityErrors.any { it.contains("Oversized") })
        } finally {
            reliable.shutdown()
        }
    }

    @Test
    fun reliablePeerTransportKeepsAckedMessagesUntilUpstreamListenerIsSet() {
        val rawTransport = TestPeerTransport("local-peer", emptyMap())
        val reliable = ReliablePeerTransport(
            delegate = rawTransport,
            encodePayload = { "ok".toByteArray(Charsets.UTF_8) },
            decodePayload = { PeerMessage.AckFrame(seqId = 99L, ok = true) }
        )
        try {
            val payload = "hello".toByteArray(Charsets.UTF_8)
            val crc = ReliablePeerTransport.computeCrc32Hex(payload)
            val b64 = Base64.getEncoder().encodeToString(payload)
            // Arrives (and is ACKed) before anyone listens upstream.
            rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(1L, crc, b64))
            val delivered = mutableListOf<Pair<String, PeerMessage>>()
            reliable.setMessageListener { from, msg -> delivered.add(from to msg) }
            assertEquals(1, delivered.size)
            assertEquals("remote-a", delivered[0].first)
            // Later messages go straight through, and the backlog is not replayed twice.
            rawTransport.inject("remote-a", PeerMessage.ReliableEnvelope(2L, crc, b64))
            assertEquals(2, delivered.size)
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
            targetTileBagSize = 20,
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
        val bobSentBeforeLock = tBob.sent.size
        val aliceSentBeforeLock = tAlice.sent.size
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
        assertEquals("Rejected LockSlotsStep must not trigger a follow-up step", bobSentBeforeLock, tBob.sent.size)
        assertEquals(aliceSentBeforeLock, tAlice.sent.size)

        // 3. Out-of-turn SwapLockStep hijack attempt by Bob (seat 1) while it is Alice's turn (seat 0) MUST be ignored
        val aliceSentBeforeSwap = tAlice.sent.size
        val aliceTurnBeforeSwap = sAlice.state!!.turnNumber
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
        assertEquals("Out-of-turn SwapLockStep must not be re-locked or forwarded", aliceSentBeforeSwap, tAlice.sent.size)
        assertEquals(aliceTurnBeforeSwap, sAlice.state!!.turnNumber)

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
        assertTrue(
            "Rejection must come from the draw-count check, got: ${sBob.lastError}",
            sBob.lastError?.contains("drawnCount 25 does not match expected 1") == true
        )
    }

    @Test
    fun lexiconLoaderRejectsInflatedBinaryCountInvalidPrefixAndOversizedWords() {
        // 1. Crafted 20-byte .cwlx claiming 0x40000000 words must fail cleanly instead of causing OOM
        val bombBytes = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { dos ->
                dos.writeInt(0x43574C58) // "CWLX"
                dos.writeShort(1)
                dos.writeUTF("en")
                dos.writeInt(0x40000000)
            }
        }.toByteArray()
        try {
            LexiconLoader.loadFromStream("bomb", "en", "Bomb", bombBytes.inputStream())
            fail("Expected inflated binary lexicon count to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // 2. Crafted .cwlx with prefixLen > prev.length must fail cleanly with IllegalArgumentException
        val badPrefixBytes = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { dos ->
                dos.writeInt(0x43574C58)
                dos.writeShort(1)
                dos.writeUTF("en")
                dos.writeInt(1)
                dos.writeByte(50) // prev is "" (len 0)
                dos.writeUTF("CAT")
                dos.writeInt(1)
            }
        }.toByteArray()
        try {
            LexiconLoader.loadFromStream("badprefix", "en", "BadPrefix", badPrefixBytes.inputStream())
            fail("Expected invalid binary lexicon prefixLen to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // 3. Plaintext loader ignores oversized lines/words cleanly while loading valid entries
        val longWord = "A".repeat(200)
        val loaded = LexiconLoader.loadFromText("clean", "en", "Clean", "$longWord\nCAT\nDOG\n")
        assertTrue(loaded.contains("CAT"))
        assertTrue(loaded.contains("DOG"))
        assertFalse(loaded.contains(longWord))
    }

    @Test
    fun seededTurnCodecRejectsUnboundedOverridesTurnFloodAndIntOverflow() {
        fun wrapRaw(raw: ByteArray): ByteArray = byteArrayOf(CompactCompression.ALGO_RAW) + raw

        // 1. Crafted CWT3 with FLAG_HAS_OVERRIDES and addCount = 10_000_000
        val overrideFlood = ByteArrayOutputStream().apply {
            write(6) // FORMAT_VERSION
            write((1 shl 0) or (1 shl 2)) // PRESET_RULESET | HAS_OVERRIDES
            write(1) // bagSeed = 1
            write(1); write('m'.code) // matchId = "m"
            write(0) // preset 0
            write(2) // seatCount = 2
            repeat(2) {
                write(0) // human seat
                write(1); write(('a'.code + it)) // playerId
                write(1); write(('A'.code + it)) // name
            }
            // varint for 10_000_000 (0x989680 -> 0x80 0xAD 0xE2 0x04)
            write(0x80); write(0xAD); write(0xE2); write(0x04)
        }.toByteArray()
        // Assert the specific limit, so a later bounds error cannot satisfy the check.
        val overrideFloodError = assertThrows(IllegalArgumentException::class.java) {
            SeededTurnCodec.decodeCompressedBytes(wrapRaw(overrideFlood))
        }
        assertTrue(overrideFloodError.message.orEmpty(), overrideFloodError.message.orEmpty().contains("Invalid CWT3 added override count"))

        // 2. Crafted CWT3 claiming 50_000 turns (exceeds MAX_TURNS = 2_000)
        val turnFlood = ByteArrayOutputStream().apply {
            write(6)
            write(1 shl 0) // PRESET_RULESET
            write(1) // bagSeed
            write(1); write('m'.code) // matchId
            write(0) // preset 0
            write(2) // seatCount = 2
            repeat(2) {
                write(0)
                write(1); write(('a'.code + it))
                write(1); write(('A'.code + it))
            }
            // varint for 50_000 (0xC350 -> 0xD0 0x86 0x03)
            write(0xD0); write(0x86); write(0x03)
            write(ByteArray(16))
        }.toByteArray()
        // Assert the specific limit, so a later bounds error cannot satisfy the check.
        val turnFloodError = assertThrows(IllegalArgumentException::class.java) {
            SeededTurnCodec.decodeCompressedBytes(wrapRaw(turnFlood))
        }
        assertTrue(turnFloodError.message.orEmpty(), turnFloodError.message.orEmpty().contains("Invalid CWT3 turn count"))

        // 3. Crafted CWT3 with custom ruleset length = Int.MAX_VALUE (integer overflow guard)
        val rulesetOverflow = ByteArrayOutputStream().apply {
            write(6)
            write(0) // custom ruleset
            write(1) // bagSeed
            write(1); write('m'.code) // matchId
            // varint for Int.MAX_VALUE (0x7FFFFFFF -> 0xFF 0xFF 0xFF 0xFF 0x07)
            write(0xFF); write(0xFF); write(0xFF); write(0xFF); write(0x07)
        }.toByteArray()
        // Assert the specific limit, so a later bounds error cannot satisfy the check.
        val rulesetOverflowError = assertThrows(IllegalArgumentException::class.java) {
            SeededTurnCodec.decodeCompressedBytes(wrapRaw(rulesetOverflow))
        }
        assertTrue(rulesetOverflowError.message.orEmpty(), rulesetOverflowError.message.orEmpty().contains("Invalid CWT3 ruleset size"))
    }

    @Test
    fun protoWireRejectsLengthOverflow64BitTruncationAndDeepNesting() {
        // 1. 64-bit length varint 0x1_0000_0001L must not truncate to 1 byte
        val truncatedLenPayload = ProtoWire.encode {
            writeTag(1, ProtoWire.WIRE_LENGTH_DELIMITED)
            writeRawVarint64(0x1_0000_0001L)
            writeBool(2, true)
        }
        val r1 = ProtoWire.ProtoReader(truncatedLenPayload)
        r1.readTag()
        try {
            r1.readBytes()
            fail("Expected 64-to-32 truncated length-delimited field to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // 2. Signed 32-bit overflow length = Int.MAX_VALUE at pos > 0 must be rejected
        val overflowPayload = ProtoWire.encode {
            writeTag(1, ProtoWire.WIRE_LENGTH_DELIMITED)
            writeRawVarint64(Int.MAX_VALUE.toLong())
            writeBool(2, true)
        }
        val r2 = ProtoWire.ProtoReader(overflowPayload)
        r2.readTag()
        try {
            r2.readBytes()
            fail("Expected Int.MAX_VALUE length-delimited field to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // 3. Nested submessages deeper than 32 levels must be rejected
        var nested = byteArrayOf()
        repeat(40) {
            val inner = nested
            nested = ProtoWire.encode {
                writeBytes(1, inner, omitIfDefault = false)
            }
        }
        try {
            var cur = ProtoWire.ProtoReader(nested)
            repeat(40) {
                cur.readTag()
                cur = cur.readSubMessage()
            }
            fail("Expected deeply nested protobuf message (> 32) to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun joinInviteCodecSanitizesUrlsControlCharsAndRejectsOversizedInputs() {
        // 1. Unsafe javascript: and external phishing webUrls are stripped; local LAN URL is preserved
        assertEquals("", JoinInviteCodec.sanitizeLocalWebUrl("javascript:alert(1)"))
        assertEquals("", JoinInviteCodec.sanitizeLocalWebUrl("https://evil.example.com/login"))
        assertEquals("", JoinInviteCodec.sanitizeLocalWebUrl("http://user:pass@192.168.1.5:8080"))
        assertEquals("http://192.168.1.5:8080", JoinInviteCodec.sanitizeLocalWebUrl("http://192.168.1.5:8080"))

        val dirty = JoinInviteCodec.JoinInvite(
            channel = JoinInviteCodec.JoinChannel.LOCAL_WEB_HOST,
            hostName = "Alice\r\nSpoof",
            roomCode = "AB\u0000C12",
            webUrl = "javascript:alert(1)",
            lanPort = 999999
        )
        val decoded = JoinInviteCodec.decode(JoinInviteCodec.encode(dirty))
        assertEquals("AliceSpoof", decoded.hostName)
        assertEquals("ABC12", decoded.roomCode)
        assertEquals("", decoded.webUrl)
        assertEquals(0, decoded.lanPort)

        // 2. Oversized join invite string rejected before Base64 decoding
        try {
            JoinInviteCodec.decode("CWJ2:" + "A".repeat(40_000))
            fail("Expected oversized CWJ2 token to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun replayHtmlExporterIncludesStrictCspNoReferrerAndEscapesLineSeparators() {
        val replay = ReplayCodec.PortableReplay(
            rulesetName = "Classic\u2028Line\u2029Sep",
            boardWidth = 7,
            boardHeight = 7,
            topology = BoardTopology(),
            bonusSquares = emptyMap(),
            placedTiles = emptyList(),
            playerNamesBySeat = mapOf(0 to "Alice\u2028", 1 to "Bob\u2029"),
            finalScores = mapOf(0 to 10, 1 to 5),
            highestWord = "CAT",
            highestWordScore = 10,
            totalTurns = 1,
            endReason = "Done",
            playTurnRecords = emptyList(),
            completedEpochMs = 1L
        )
        val html = ReplayHtmlExporter.exportHtml(replay, shareCode = null)
        assertTrue(html.contains("Content-Security-Policy"))
        assertTrue(html.contains("default-src 'none'"))
        assertTrue(html.contains("connect-src 'none'"))
        assertTrue(html.contains("name=\"referrer\" content=\"no-referrer\""))
        assertFalse("Raw U+2028 must be escaped in script JSON", html.contains('\u2028'))
        assertFalse("Raw U+2029 must be escaped in script JSON", html.contains('\u2029'))
    }

    private class TestPeerTransport(
        override val localPeerId: String,
        private val registry: Map<String, TestPeerTransport>
    ) : PeerTransport {
        private var messageListener: ((String, PeerMessage) -> Unit)? = null
        private var connectionListener: ((String, Boolean) -> Unit)? = null

        /** Every outbound message, in order, for asserting ACK behavior. */
        val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, PeerMessage>>()

        override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
            sent.add(targetPeerId to message)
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
