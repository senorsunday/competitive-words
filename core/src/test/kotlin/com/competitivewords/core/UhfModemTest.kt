package com.competitivewords.core.util

import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class UhfModemTest {

    @Test
    fun nearUltrasonicBandRoundTripsJoinInviteWithRoomNoise() {
        val invite = JoinInviteCodec.JoinInvite(
            channel = JoinInviteCodec.JoinChannel.FIREBASE_CLOUD,
            roomCode = "ROOM-42",
            hostName = "Ada",
            rulesetCode = RulesetCodec.encode(Ruleset.classic().copy(name = "UHF Club"))
        )
        val payload = JoinInviteCodec.encodeBytes(invite)
        val bursts = UhfAcousticModem.modulatePacket(
            type = UhfAcousticModem.PacketType.JOIN_INVITE,
            payload = payload,
            band = UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC,
            packetId = 7
        )
        assertTrue("Expected at least 1 burst", bursts.isNotEmpty())

        val demod = UhfAcousticModem.StreamDemodulator(UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC)
        val packets = mutableListOf<UhfAcousticModem.DecodedPacket>()
        val rng = Random(2026)

        // Feed leading silence + noisy bursts in realistic 1024-sample AudioRecord chunks
        val stream = buildNoisyStream(bursts, noiseAmp = 900, rng = rng)
        var offset = 0
        while (offset < stream.size) {
            val len = minOf(1024, stream.size - offset)
            val slice = stream.copyOfRange(offset, offset + len)
            demod.feed(slice, onPacket = { packets.add(it) })
            offset += len
        }

        assertEquals("Should reassemble exactly 1 join packet", 1, packets.size)
        assertEquals(UhfAcousticModem.PacketType.JOIN_INVITE, packets[0].type)
        assertEquals(7, packets[0].packetId)
        assertArrayEquals(payload, packets[0].payload)
        val decodedInvite = JoinInviteCodec.decodeBytes(packets[0].payload)
        assertEquals("ROOM-42", decodedInvite.roomCode)
        assertEquals("Ada", decodedInvite.hostName)
    }

    @Test
    fun audibleFallbackRoundTripsMultiChunkTurnPayload() {
        // 135-byte payload forces 3 separate FSK chunks (48 + 48 + 39)
        val rng = Random(99)
        val largePayload = ByteArray(135) { rng.nextInt(0, 256).toByte() }
        val bursts = UhfAcousticModem.modulatePacket(
            type = UhfAcousticModem.PacketType.TURN_STATE,
            payload = largePayload,
            band = UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK,
            packetId = 19
        )
        assertEquals("135 bytes should split into 3 chunks", 3, bursts.size)

        val demod = UhfAcousticModem.StreamDemodulator(UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK)
        val frames = mutableListOf<UhfAcousticModem.DecodedFrame>()
        val packets = mutableListOf<UhfAcousticModem.DecodedPacket>()

        val stream = buildNoisyStream(bursts, noiseAmp = 700, rng = rng)
        demod.feed(stream, onFrame = { frames.add(it) }, onPacket = { packets.add(it) })

        assertEquals(3, frames.size)
        assertEquals(1, packets.size)
        assertEquals(UhfAcousticModem.PacketType.TURN_STATE, packets[0].type)
        assertArrayEquals(largePayload, packets[0].payload)
    }

    @Test
    fun corruptedAudioRejectsBadCrc() {
        val burst = UhfAcousticModem.modulateAck(packetId = 3, band = UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC)
        // Overwrite payload region with heavy garbage to break CRC
        val startCorrupt = UhfAcousticModem.SYMBOL_SAMPLES * 20
        for (i in startCorrupt until minOf(burst.size, startCorrupt + UhfAcousticModem.SYMBOL_SAMPLES * 8)) {
            burst[i] = 0
        }
        val frames = UhfAcousticModem.demodulateBuffer(burst, UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC)
        assertTrue("Corrupted frame must be rejected by CRC-16", frames.isEmpty())
    }

    private fun buildNoisyStream(bursts: List<ShortArray>, noiseAmp: Int, rng: Random): ShortArray {
        val gap = 2205 // 50 ms gap
        val total = gap + bursts.sumOf { it.size + gap } + gap
        val out = ShortArray(total)
        var pos = gap
        for (b in bursts) {
            b.copyInto(out, pos)
            pos += b.size + gap
        }
        for (i in out.indices) {
            val n = rng.nextInt(-noiseAmp, noiseAmp + 1)
            out[i] = (out[i].toInt() + n).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }
}
