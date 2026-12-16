package com.competitivewords.core.util

import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val band = UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC
        val okPayload = byteArrayOf(0x4F, 0x4B)
        val intact = UhfAcousticModem.modulateSingleFrame(UhfAcousticModem.PacketType.ACK, 3, 0, 1, okPayload, band)
        // Same header and payload length, different payload: only the payload and CRC symbols differ.
        val donor = UhfAcousticModem.modulateSingleFrame(UhfAcousticModem.PacketType.ACK, 3, 0, 1, byteArrayOf(0x4F, 0x58), band)
        assertEquals(intact.size, donor.size)

        // Layout: 1 guard + 8 preamble + 8 sync symbols, then 8 header bytes + payload + 2 CRC bytes at 4 symbols each.
        val sym = band.symbolSamples
        val crcStart = (1 + 8 + 8 + (8 + okPayload.size) * 4) * sym
        val crcEnd = crcStart + 2 * 4 * sym
        val corrupted = intact.copyOf()
        donor.copyInto(corrupted, destinationOffset = crcStart, startIndex = crcStart, endIndex = crcEnd)
        assertFalse("Donor CRC symbols must differ", intact.copyOfRange(crcStart, crcEnd).contentEquals(corrupted.copyOfRange(crcStart, crcEnd)))

        val goodDemod = UhfAcousticModem.StreamDemodulator(band)
        val goodFrames = mutableListOf<UhfAcousticModem.DecodedFrame>()
        goodDemod.feed(intact, onFrame = { goodFrames.add(it) }, onPacket = {})
        assertEquals("Intact ACK must decode", 1, goodFrames.size)
        assertEquals(UhfAcousticModem.PacketType.ACK, goodFrames[0].type)
        assertArrayEquals(okPayload, goodFrames[0].payload)
        assertEquals(0, goodDemod.crcErrorsDetected)

        val badDemod = UhfAcousticModem.StreamDemodulator(band)
        val badFrames = mutableListOf<UhfAcousticModem.DecodedFrame>()
        badDemod.feed(corrupted, onFrame = { badFrames.add(it) }, onPacket = {})
        assertTrue("Corrupted frame must be rejected by CRC-16", badFrames.isEmpty())
        assertTrue("CRC rejection must be counted", badDemod.crcErrorsDetected > 0)
    }

    @Test
    fun theCrcTrailerDoesNotShrinkTheLargestAcceptedPayload() {
        // Before the CRC trailer, 64 chunks of 48 bytes carried up to 3,072 bytes.
        assertTrue(UhfAcousticModem.MAX_PAYLOAD_BYTES >= 64 * UhfAcousticModem.MAX_CHUNK_BYTES)
    }

    @Test
    fun chunksFromTwoSendersWithTheSamePacketIdAreNeverJoined() {
        val band = UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK
        val rng = Random(7)
        val first = ByteArray(90) { rng.nextInt(0, 256).toByte() }
        val second = ByteArray(90) { rng.nextInt(0, 256).toByte() }
        // Different transfer tags, and (worst case) the same tag: neither mix may become a packet.
        for ((tagA, tagB) in listOf(0x1234 to 0x9876, 0x4242 to 0x4242)) {
            val a = UhfAcousticModem.modulatePacket(UhfAcousticModem.PacketType.TURN_STATE, first, band, packetId = 5, transferTag = tagA)
            val b = UhfAcousticModem.modulatePacket(UhfAcousticModem.PacketType.TURN_STATE, second, band, packetId = 5, transferTag = tagB)
            assertEquals(2, a.size)
            assertEquals(2, b.size)
            val demod = UhfAcousticModem.StreamDemodulator(band)
            val packets = mutableListOf<UhfAcousticModem.DecodedPacket>()
            val frames = mutableListOf<UhfAcousticModem.DecodedFrame>()
            demod.feed(buildNoisyStream(listOf(a[0], b[1]), noiseAmp = 300, rng = rng), onFrame = { frames.add(it) }, onPacket = { packets.add(it) })
            assertEquals("Both chunks decode as frames", 2, frames.size)
            assertTrue("Tags $tagA/$tagB: a mixed transfer must not be delivered", packets.isEmpty())

            // The real transfer still arrives whole.
            val clean = UhfAcousticModem.StreamDemodulator(band)
            val delivered = mutableListOf<UhfAcousticModem.DecodedPacket>()
            clean.feed(buildNoisyStream(a, noiseAmp = 300, rng = rng), onPacket = { delivered.add(it) })
            assertEquals(1, delivered.size)
            assertArrayEquals(first, delivered.single().payload)
        }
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
