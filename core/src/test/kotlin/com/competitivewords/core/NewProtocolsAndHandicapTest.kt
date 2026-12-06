package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayerAnalyticsEngine
import com.competitivewords.core.lexicon.WordGlossary
import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.ReliablePeerTransport
import com.competitivewords.core.util.DeterministicTileBag
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.MessageTurnCodec
import com.competitivewords.core.util.QrCodeEncoder
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.StandardCharsets

class NewProtocolsAndHandicapTest {

    @Test
    fun narrowbandVoiceModemRoundTripsMultiChunkPayloadIn300To3400Hz() {
        val band = UhfAcousticModem.UhfBand.NARROWBAND_VOICE
        assertTrue(band.freqsHz.all { it in 300.0..3400.0 })

        val payload = "CWT3:narrowband-voice-phone-call-test-payload-0123456789ABCDEF".toByteArray(StandardCharsets.UTF_8)
        val bursts = UhfAcousticModem.modulatePacket(
            type = UhfAcousticModem.PacketType.TURN_STATE,
            payload = payload,
            band = band,
            packetId = 42
        )
        assertTrue(bursts.size >= 2)

        val demod = UhfAcousticModem.StreamDemodulator(band)
        val received = mutableListOf<UhfAcousticModem.DecodedPacket>()
        val silence = ShortArray(2000)
        val totalLen = silence.size + bursts.sumOf { it.size + silence.size }
        val stream = ShortArray(totalLen)
        var pos = silence.size
        for (b in bursts) {
            b.copyInto(stream, pos)
            pos += b.size + silence.size
        }

        var off = 0
        while (off < stream.size) {
            val end = minOf(stream.size, off + 1024)
            demod.feed(stream.copyOfRange(off, end), onPacket = { received += it })
            off = end
        }
        assertEquals(1, received.size)
        assertEquals(42, received.first().packetId)
        assertArrayEquals(payload, received.first().payload)
    }

    @Test
    fun qrCodeEncoderSupportsHighCapacityVersionsUpTo666Bytes() {
        val medium = "CWJ2:" + "A".repeat(240)
        val qrMedium = QrCodeEncoder.encode(medium)
        assertTrue("Expected version >= 10 (size >= 57), got ${qrMedium.size}", qrMedium.size >= 57)

        val large = "CWT3:" + "B".repeat(520)
        val qrLarge = QrCodeEncoder.encode(large)
        assertTrue("Expected version >= 17 (size >= 85), got ${qrLarge.size}", qrLarge.size >= 85)
    }

    @Test
    fun messageTurnAndJoinInviteRejectCorruptedCrcPayloads() {
        val ruleset = Ruleset.classic()
        val bagSeed = 99887766L
        val bag = DeterministicTileBag.initialBag(ruleset, bagSeed)
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        val matchUuid = "12345678-1234-4123-8123-123456789abc"
        val state = MatchEngine.createInitialState(
            matchId = matchUuid,
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to bag.take(7), 1 to bag.drop(7).take(7)),
            initialRackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = bag.size - 14
        ).copy(bagSeed = bagSeed)

        val code = MessageTurnCodec.encode(state, bag.drop(14))
        val decoded = MessageTurnCodec.decode(code)
        assertEquals(bagSeed, decoded.state.bagSeed)
        assertEquals(listOf("Alice", "Bob"), decoded.state.seats.map { it.displayName })
        assertEquals(bag.size - 14, decoded.remainingBagTiles.size)

        val raw = code.removePrefix("CWT3:")
        val flippedChar = if (raw[raw.length / 2] == 'A') 'B' else 'A'
        val corrupted = "CWT3:" + raw.substring(0, raw.length / 2) + flippedChar + raw.substring(raw.length / 2 + 1)
        var failed = false
        try {
            MessageTurnCodec.decode(corrupted)
        } catch (_: Exception) {
            failed = true
        }
        assertTrue("Corrupted CWT3 code must fail CRC verification", failed)

        val invite = JoinInviteCodec.JoinInvite(
            channel = JoinInviteCodec.JoinChannel.USB_DIRECT,
            hostName = "Host",
            lanHost = "192.168.42.129",
            lanPort = 41928,
            rulesetName = "Classic",
            uhfBandOrdinal = UhfAcousticModem.UhfBand.NARROWBAND_VOICE.ordinal
        )
        val invCode = JoinInviteCodec.encode(invite)
        val decInv = JoinInviteCodec.decode(invCode)
        assertEquals(JoinInviteCodec.JoinChannel.USB_DIRECT, decInv.channel)
        assertEquals("192.168.42.129", decInv.lanHost)
        assertEquals(UhfAcousticModem.UhfBand.NARROWBAND_VOICE.ordinal, decInv.uhfBandOrdinal)

        val rawInv = invCode.removePrefix("CWJ2:")
        val badInvChar = if (rawInv[rawInv.length / 2] == 'X') 'Y' else 'X'
        val badInv = "CWJ2:" + rawInv.substring(0, rawInv.length / 2) + badInvChar + rawInv.substring(rawInv.length / 2 + 1)
        var invFailed = false
        try {
            JoinInviteCodec.decode(badInv)
        } catch (_: Exception) {
            invFailed = true
        }
        assertTrue("Corrupted CWJ2 invite must fail CRC verification", invFailed)
    }

    @Test
    fun handicapBlankTriggersAt50PtDeficitAndFreezesElo() {
        val ruleset = Ruleset.classic().copy(handicapBlankDeficit = 50)
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        val initial = MatchEngine.createInitialState(
            matchId = "hcap-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to emptyList(), 1 to emptyList()),
            initialRackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 50
        ).copy(scores = mapOf(0 to 20, 1 to 75))
        assertTrue("Handicap match must freeze Elo from start", initial.eloFrozen)

        val boosted = MatchEngine.applyHandicapBlankIfEligible(initial)
        assertEquals(1, boosted.racks[0]?.size)
        assertTrue(boosted.racks[0]!!.first().isBlank)
        assertTrue(boosted.eloFrozen)

        // Calling again on same turn does not double-grant
        val boostedAgain = MatchEngine.applyHandicapBlankIfEligible(boosted)
        assertEquals(1, boostedAgain.racks[0]?.size)
    }

    @Test
    fun seatScopeSwitchEnforcesMinOneLocalHumanAndFreezesElo() {
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN, controlScope = SeatControlScope.THIS_DEVICE),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN, controlScope = SeatControlScope.THIS_DEVICE)
        )
        val state = MatchEngine.createInitialState(
            matchId = "switch-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to emptyList(), 1 to emptyList()),
            initialRackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 50
        )
        assertFalse(state.eloFrozen)

        val movedBob = MatchEngine.applySeatScopeChange(state, targetSeatIndex = 1, newScope = SeatControlScope.REMOTE)
        assertEquals(SeatControlScope.REMOTE, movedBob.seats[1].controlScope)
        assertTrue("Switching player scope mid-match must freeze Elo", movedBob.eloFrozen)

        var rejectedLastLocal = false
        try {
            MatchEngine.applySeatScopeChange(movedBob, targetSeatIndex = 0, newScope = SeatControlScope.SAME_ROOM)
        } catch (_: IllegalArgumentException) {
            rejectedLastLocal = true
        }
        assertTrue("Must reject moving the last THIS_DEVICE human away", rejectedLastLocal)
    }

    @Test
    fun analyticsSkipsEloUpdateWhenMatchIsEloFrozen() {
        val records = listOf(
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "m1",
                completedEpochMs = 1_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15x15",
                myScore = 400,
                topOpponentScore = 200,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-6", "Bot", aiTier = 6)),
                highestWord = "QUARTZ",
                highestWordScore = 88,
                eloFrozen = true
            )
        )
        val report = PlayerAnalyticsEngine.compute(records)
        assertEquals(1200, report.currentElo)
        assertEquals(1200, report.peakElo)
        assertEquals(1, report.totalMatches)
    }

    @Test
    fun reliablePeerTransportVerifiesCrcAndDeduplicates() {
        val deliveredToB = mutableListOf<PeerMessage>()
        val rawInboxA = mutableListOf<Pair<String, PeerMessage>>()
        val rawInboxB = mutableListOf<Pair<String, PeerMessage>>()

        var listenerA: ((String, PeerMessage) -> Unit)? = null
        var listenerB: ((String, PeerMessage) -> Unit)? = null

        val rawA = object : PeerTransport {
            override val localPeerId = "peer-a"
            override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
                rawInboxB += "peer-a" to message
                listenerB?.invoke("peer-a", message)
            }
            override fun broadcast(message: PeerMessage) = sendToPeer("peer-b", message)
            override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { listenerA = listener }
            override fun setConnectionListener(listener: (String, Boolean) -> Unit) {}
            override fun connectedPeerIds() = setOf("peer-b")
        }
        val rawB = object : PeerTransport {
            override val localPeerId = "peer-b"
            override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
                rawInboxA += "peer-b" to message
                listenerA?.invoke("peer-b", message)
            }
            override fun broadcast(message: PeerMessage) = sendToPeer("peer-a", message)
            override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { listenerB = listener }
            override fun setConnectionListener(listener: (String, Boolean) -> Unit) {}
            override fun connectedPeerIds() = setOf("peer-a")
        }

        val enc: (PeerMessage) -> ByteArray = { msg ->
            when (msg) {
                is PeerMessage.LobbyHello -> "HELLO:${msg.peerId}:${msg.displayName}".toByteArray()
                else -> "OTHER".toByteArray()
            }
        }
        val dec: (ByteArray) -> PeerMessage = { bytes ->
            val parts = String(bytes).split(":")
            PeerMessage.LobbyHello(parts[1], parts[2], emptyMap())
        }

        val relA = ReliablePeerTransport(rawA, enc, dec)
        val relB = ReliablePeerTransport(rawB, enc, dec)
        relB.setMessageListener { _, msg -> deliveredToB += msg }

        val hello = PeerMessage.LobbyHello("peer-a", "Alice", emptyMap())
        relA.sendToPeer("peer-b", hello)
        assertEquals(1, deliveredToB.size)
        assertTrue(rawInboxA.any { it.second is PeerMessage.AckFrame })

        // Re-deliver the exact same ReliableEnvelope -> must be deduplicated!
        val sentEnv = rawInboxB.first().second as PeerMessage.ReliableEnvelope
        listenerB?.invoke("peer-a", sentEnv)
        assertEquals(1, deliveredToB.size)

        // Corrupt CRC -> must be rejected!
        val badEnv = sentEnv.copy(seqId = sentEnv.seqId + 1, crc32Hex = "00000000")
        listenerB?.invoke("peer-a", badEnv)
        assertEquals(1, deliveredToB.size)

        relA.shutdown()
        relB.shutdown()
    }

    @Test
    fun builtInCc0GlossaryResolvesCommonCrosswordWords() {
        val qi = WordGlossary.lookup("QI")
        assertNotNull(qi)
        assertTrue(qi!!.definition.isNotBlank())
        assertNotNull(WordGlossary.lookup("za"))
        assertNotNull(WordGlossary.lookup("XI"))
    }

    @Test
    fun reliablePeerTransportDeliversTurnStateSyncPacket() {
        var listenerA: ((String, PeerMessage) -> Unit)? = null
        var listenerB: ((String, PeerMessage) -> Unit)? = null
        val deliveredToB = mutableListOf<PeerMessage>()

        val rawA = object : PeerTransport {
            override val localPeerId = "peer-a"
            override fun sendToPeer(targetPeerId: String, message: PeerMessage) { listenerB?.invoke("peer-a", message) }
            override fun broadcast(message: PeerMessage) = sendToPeer("peer-b", message)
            override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { listenerA = listener }
            override fun setConnectionListener(listener: (String, Boolean) -> Unit) {}
            override fun connectedPeerIds() = setOf("peer-b")
        }
        val rawB = object : PeerTransport {
            override val localPeerId = "peer-b"
            override fun sendToPeer(targetPeerId: String, message: PeerMessage) { listenerA?.invoke("peer-b", message) }
            override fun broadcast(message: PeerMessage) = sendToPeer("peer-a", message)
            override fun setMessageListener(listener: (String, PeerMessage) -> Unit) { listenerB = listener }
            override fun setConnectionListener(listener: (String, Boolean) -> Unit) {}
            override fun connectedPeerIds() = setOf("peer-a")
        }

        val enc: (PeerMessage) -> ByteArray = { msg ->
            when (msg) {
                is PeerMessage.TurnStateSync -> "SYNC|${msg.matchId}|${msg.turnNumber}|${msg.encodedTurnCode}".toByteArray()
                else -> "OTHER".toByteArray()
            }
        }
        val dec: (ByteArray) -> PeerMessage = { bytes ->
            val p = String(bytes).split("|", limit = 4)
            PeerMessage.TurnStateSync(p[1], p[2].toInt(), p[3])
        }

        val relA = ReliablePeerTransport(rawA, enc, dec)
        val relB = ReliablePeerTransport(rawB, enc, dec)
        relB.setMessageListener { _, msg -> deliveredToB += msg }

        val packet = PeerMessage.TurnStateSync("match-42", 7, "CWT3:sample_payload")
        relA.broadcast(packet)

        assertEquals(1, deliveredToB.size)
        assertEquals(packet, deliveredToB.first())
        relA.shutdown()
        relB.shutdown()
    }
}
