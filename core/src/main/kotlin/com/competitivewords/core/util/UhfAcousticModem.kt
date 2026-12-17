package com.competitivewords.core.util

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin 4-FSK UHF Acoustic Modem & Multi-Chunk Packet Reassembler.
 *
 * Designed for zero-internet, zero-pairing phone-to-phone game joining and turn-by-turn
 * UHF multiplayer over standard Android audio hardware (`44,100 Hz` PCM 16-bit):
 *  - [UhfBand.UHF_NEAR_ULTRASONIC]: `18.0 – 19.44 kHz` (inaudible to most adults, high-frequency acoustic link)
 *  - [UhfBand.AUDIBLE_FALLBACK]: `2.76 – 4.20 kHz` (high-band audible fallback for devices whose hardware
 *    low-pass filters attenuate >17 kHz)
 *
 * Every tone sits on an exact integer DFT bin of [SYMBOL_SAMPLES] = 735 (`fs/N = 60 Hz`, 8 bins / 480 Hz apart),
 * guaranteeing zero inter-tone spectral leakage in the Goertzel detector.
 *
 * Frame layout:
 *  - Preamble: 8 alternating symbols `[0, 3, 0, 3, 0, 3, 0, 3]`
 *  - Sync word: 8 symbols `[1, 2, 3, 0, 2, 1, 0, 3]` (`0x6C, 0x93`)
 *  - Header (8 bytes): `[0x55, packetType, packetId, transferTagHi, transferTagLo, chunkIdx, totalChunks, payloadLen]`
 *  - Payload: `0..MAX_CHUNK_BYTES` bytes (typically protobuf `CWJ2` invite or compressed `CWT2` turn)
 *  - Checksum: 2-byte big-endian CRC-16/CCITT-FALSE over header + payload
 *
 * Every chunk of one transfer carries the same random 16-bit transfer tag (kept across retries), and
 * a payload that needs more than one chunk ends with a CRC-32 of the whole payload, so chunks from
 * two different senders are never joined into a packet neither of them sent.
 */
object UhfAcousticModem {
    const val SAMPLE_RATE: Int = 44_100
    const val SYMBOL_SAMPLES: Int = 735 // Exact 16.67 ms at 44100 Hz -> 60 Hz DFT bin spacing
    const val MAX_CHUNK_BYTES: Int = 48
    /** One chunk more than the 64 * 48 bytes payloads could use before the CRC trailer, so it costs no room. */
    const val MAX_TOTAL_CHUNKS: Int = 65

    private const val FRAME_MAGIC: Byte = 0x55
    private const val HEADER_BYTES: Int = 8
    private const val PAYLOAD_CRC_BYTES: Int = 4

    /** The largest payload [modulatePacket] accepts (at least the 3,072 bytes accepted before the CRC trailer). */
    const val MAX_PAYLOAD_BYTES: Int = MAX_TOTAL_CHUNKS * MAX_CHUNK_BYTES - PAYLOAD_CRC_BYTES
    private const val CRC_BYTES: Int = 2
    private const val TAPER_SAMPLES: Int = 64
    private const val AMPLITUDE: Double = 24_500.0

    private val PREAMBLE_SYMBOLS = intArrayOf(0, 3, 0, 3, 0, 3, 0, 3)
    private val SYNC_SYMBOLS = intArrayOf(1, 2, 3, 0, 2, 1, 0, 3)

    enum class UhfBand(
        val freqsHz: DoubleArray,
        val symbolSamples: Int = SYMBOL_SAMPLES
    ) {
        UHF_NEAR_ULTRASONIC(doubleArrayOf(18_000.0, 18_480.0, 18_960.0, 19_440.0), SYMBOL_SAMPLES),
        AUDIBLE_FALLBACK(doubleArrayOf(2_760.0, 3_240.0, 3_720.0, 4_200.0), SYMBOL_SAMPLES),
        /**
         * PSTN / VoLTE / AMR-NB phone-call voice band (300–3,400 Hz).
         * Carriers at 780, 1320, 1860, 2400 Hz (540 Hz spacing) with 33.3 ms (1470-sample) symbols
         * on exact 30 Hz DFT bins so turns survive standard cellular voice codecs.
         */
        NARROWBAND_VOICE(doubleArrayOf(780.0, 1_320.0, 1_860.0, 2_400.0), SYMBOL_SAMPLES * 2)
    }

    enum class PacketType(val code: Byte) {
        JOIN_INVITE(1),
        TURN_STATE(2),
        ACK(3);

        companion object {
            fun fromCode(code: Byte): PacketType? = entries.firstOrNull { it.code == code }
        }
    }

    data class DecodedFrame(
        val type: PacketType,
        val packetId: Int,
        val chunkIndex: Int,
        val totalChunks: Int,
        val payload: ByteArray,
        val transferTag: Int = 0
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DecodedFrame) return false
            return type == other.type &&
                packetId == other.packetId &&
                transferTag == other.transferTag &&
                chunkIndex == other.chunkIndex &&
                totalChunks == other.totalChunks &&
                payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var r = type.hashCode()
            r = 31 * r + packetId
            r = 31 * r + transferTag
            r = 31 * r + chunkIndex
            r = 31 * r + totalChunks
            r = 31 * r + payload.contentHashCode()
            return r
        }
    }

    data class DecodedPacket(
        val type: PacketType,
        val packetId: Int,
        val payload: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DecodedPacket) return false
            return type == other.type && packetId == other.packetId && payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var r = type.hashCode()
            r = 31 * r + packetId
            r = 31 * r + payload.contentHashCode()
            return r
        }
    }

    /**
     * Splits [payload] into chunks of at most [MAX_CHUNK_BYTES] bytes and modulates each chunk
     * into a standalone 16-bit PCM burst (`ShortArray`).
     */
    fun modulatePacket(
        type: PacketType,
        payload: ByteArray,
        band: UhfBand = UhfBand.UHF_NEAR_ULTRASONIC,
        packetId: Int = 1,
        transferTag: Int = newTransferTag()
    ): List<ShortArray> {
        val id = ((packetId - 1) and 0x7F) + 1
        if (payload.size <= MAX_CHUNK_BYTES) {
            return listOf(
                modulateSingleFrame(
                    type = type,
                    packetId = id,
                    chunkIndex = 0,
                    totalChunks = 1,
                    chunkPayload = payload,
                    band = band,
                    transferTag = transferTag
                )
            )
        }
        require(payload.size <= MAX_PAYLOAD_BYTES) {
            "UHF payload too large (${payload.size} bytes, max $MAX_PAYLOAD_BYTES)"
        }
        val sealed = payload + crc32Bytes(payload, 0, payload.size)
        val totalChunks = (sealed.size + MAX_CHUNK_BYTES - 1) / MAX_CHUNK_BYTES
        return (0 until totalChunks).map { idx ->
            val start = idx * MAX_CHUNK_BYTES
            val end = minOf(sealed.size, start + MAX_CHUNK_BYTES)
            modulateSingleFrame(
                type = type,
                packetId = id,
                chunkIndex = idx,
                totalChunks = totalChunks,
                chunkPayload = sealed.copyOfRange(start, end),
                band = band,
                transferTag = transferTag
            )
        }
    }

    /** A fresh random tag for one transfer; resend the same bursts to retry it. */
    fun newTransferTag(): Int = java.security.SecureRandom().nextInt(0x10000)

    private fun crc32Bytes(data: ByteArray, offset: Int, length: Int): ByteArray {
        val crc = java.util.zip.CRC32().apply { update(data, offset, length) }.value
        return ByteArray(PAYLOAD_CRC_BYTES) { i -> (crc ushr (8 * (PAYLOAD_CRC_BYTES - 1 - i))).toByte() }
    }

    fun modulateAck(
        packetId: Int,
        band: UhfBand = UhfBand.UHF_NEAR_ULTRASONIC
    ): ShortArray = modulateSingleFrame(
        type = PacketType.ACK,
        packetId = ((packetId - 1) and 0x7F) + 1,
        chunkIndex = 0,
        totalChunks = 1,
        chunkPayload = byteArrayOf(0x4F, 0x4B), // "OK"
        band = band
    )

    fun modulateSingleFrame(
        type: PacketType,
        packetId: Int,
        chunkIndex: Int,
        totalChunks: Int,
        chunkPayload: ByteArray,
        band: UhfBand = UhfBand.UHF_NEAR_ULTRASONIC,
        transferTag: Int = 0
    ): ShortArray {
        require(chunkPayload.size <= MAX_CHUNK_BYTES) { "Chunk payload exceeds $MAX_CHUNK_BYTES bytes" }
        require(totalChunks in 1..MAX_TOTAL_CHUNKS) { "Invalid totalChunks: $totalChunks" }
        require(chunkIndex in 0 until totalChunks) { "Invalid chunkIndex: $chunkIndex" }

        val frameBody = ByteArray(HEADER_BYTES + chunkPayload.size + CRC_BYTES)
        frameBody[0] = FRAME_MAGIC
        frameBody[1] = type.code
        frameBody[2] = (packetId and 0xFF).toByte()
        frameBody[3] = ((transferTag ushr 8) and 0xFF).toByte()
        frameBody[4] = (transferTag and 0xFF).toByte()
        frameBody[5] = (chunkIndex and 0xFF).toByte()
        frameBody[6] = (totalChunks and 0xFF).toByte()
        frameBody[7] = (chunkPayload.size and 0xFF).toByte()
        chunkPayload.copyInto(frameBody, destinationOffset = HEADER_BYTES)

        val crc = crc16Ccitt(frameBody, 0, HEADER_BYTES + chunkPayload.size)
        frameBody[HEADER_BYTES + chunkPayload.size] = ((crc ushr 8) and 0xFF).toByte()
        frameBody[HEADER_BYTES + chunkPayload.size + 1] = (crc and 0xFF).toByte()

        val totalSymbols = PREAMBLE_SYMBOLS.size + SYNC_SYMBOLS.size + frameBody.size * 4
        val symbols = IntArray(totalSymbols)
        var sIdx = 0
        for (sym in PREAMBLE_SYMBOLS) symbols[sIdx++] = sym
        for (sym in SYNC_SYMBOLS) symbols[sIdx++] = sym
        for (b in frameBody) {
            val v = b.toInt() and 0xFF
            symbols[sIdx++] = (v ushr 6) and 0x03
            symbols[sIdx++] = (v ushr 4) and 0x03
            symbols[sIdx++] = (v ushr 2) and 0x03
            symbols[sIdx++] = v and 0x03
        }

        // Add small leading/trailing silence guards (1 symbol each) for clean AudioTrack playback
        val symLen = band.symbolSamples
        val guardSamples = symLen
        val out = ShortArray(guardSamples + totalSymbols * symLen + guardSamples)
        val freqs = band.freqsHz
        var outOffset = guardSamples
        for (sym in symbols) {
            val freq = freqs[sym]
            val omega = 2.0 * PI * freq / SAMPLE_RATE.toDouble()
            for (n in 0 until symLen) {
                val env = when {
                    n < TAPER_SAMPLES -> 0.5 * (1.0 - cos(PI * n / TAPER_SAMPLES.toDouble()))
                    n >= symLen - TAPER_SAMPLES ->
                        0.5 * (1.0 - cos(PI * (symLen - 1 - n) / TAPER_SAMPLES.toDouble()))
                    else -> 1.0
                }
                val sample = (AMPLITUDE * env * sin(omega * n)).toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                out[outOffset + n] = sample.toShort()
            }
            outOffset += symLen
        }
        return out
    }

    fun crc16Ccitt(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFF
        for (i in offset until offset + length) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc and 0xFFFF
    }

    /**
     * Convenience helper that demodulates a complete PCM buffer into all valid frames.
     */
    fun demodulateBuffer(samples: ShortArray, band: UhfBand = UhfBand.UHF_NEAR_ULTRASONIC): List<DecodedFrame> {
        val demod = StreamDemodulator(band)
        val frames = mutableListOf<DecodedFrame>()
        // Feed bounded slices so a long recording is never trimmed before sync detection.
        val slice = band.symbolSamples * 64
        var offset = 0
        while (offset < samples.size) {
            val end = minOf(samples.size, offset + slice)
            demod.feed(samples.copyOfRange(offset, end), onFrame = { frames.add(it) })
            offset = end
        }
        // Flush tail with silence guard so the final frame can finish cleanly
        demod.feed(ShortArray(band.symbolSamples * 2), onFrame = { frames.add(it) })
        return frames
    }

    /**
     * Stateful streaming Goertzel FSK demodulator + multi-chunk packet reassembler.
     * Safe to feed arbitrary-size `AudioRecord` PCM chunks continuously.
     */
    class StreamDemodulator(
        val band: UhfBand = UhfBand.UHF_NEAR_ULTRASONIC
    ) {
        private val symSamples = band.symbolSamples
        private val coeffs = DoubleArray(4) { i ->
            2.0 * cos(2.0 * PI * band.freqsHz[i] / SAMPLE_RATE.toDouble())
        }
        private val maxBufferSamples = SAMPLE_RATE * 16
        private val pendingPacketTimeoutSamples = SAMPLE_RATE.toLong() * 30L
        private var buffer = ShortArray(0)
        private var totalSamplesProcessed: Long = 0L
        private var pendingPacketKey: Long = -1L
        private var pendingTotalChunks: Int = 0
        private var pendingUpdatedAtSample: Long = 0L
        private val receivedChunks = LinkedHashMap<Int, ByteArray>()

        @Volatile
        var lastSignalLevel: Float = 0f
            private set

        @Volatile
        var crcErrorsDetected: Int = 0
            private set

        val chunkProgress: Pair<Int, Int>
            get() = receivedChunks.size to pendingTotalChunks

        fun reset() {
            buffer = ShortArray(0)
            totalSamplesProcessed = 0L
            pendingPacketKey = -1L
            pendingTotalChunks = 0
            pendingUpdatedAtSample = 0L
            receivedChunks.clear()
            lastSignalLevel = 0f
            crcErrorsDetected = 0
        }

        fun feed(
            chunk: ShortArray,
            length: Int = chunk.size,
            onFrame: (DecodedFrame) -> Unit = {},
            onPacket: (DecodedPacket) -> Unit = {}
        ) {
            val safeLen = length.coerceIn(0, chunk.size)
            if (safeLen == 0) return

            totalSamplesProcessed += safeLen.toLong()
            // Pending chunks expire relative to where each decoded frame ends (see assembleChunk),
            // not the end of this read, so a large read cannot drop a frame that ended in time.

            buffer = when {
                safeLen >= maxBufferSamples -> {
                    chunk.copyOfRange(safeLen - maxBufferSamples, safeLen)
                }
                buffer.size + safeLen > maxBufferSamples -> {
                    val keepExisting = (maxBufferSamples - safeLen).coerceAtLeast(0)
                    val existingStart = buffer.size - keepExisting
                    val merged = ShortArray(keepExisting + safeLen)
                    if (keepExisting > 0) {
                        buffer.copyInto(merged, 0, existingStart, buffer.size)
                    }
                    chunk.copyInto(merged, keepExisting, 0, safeLen)
                    merged
                }
                else -> {
                    val merged = ShortArray(buffer.size + safeLen)
                    buffer.copyInto(merged, 0, 0, buffer.size)
                    chunk.copyInto(merged, buffer.size, 0, safeLen)
                    merged
                }
            }

            updateSignalLevel(chunk, safeLen)
            val bufferStartSample = totalSamplesProcessed - buffer.size

            val minFrameSymbols = SYNC_SYMBOLS.size + (HEADER_BYTES + CRC_BYTES) * 4
            val minFrameSamples = minFrameSymbols * symSamples
            val coarseStep = symSamples / 6 // ~122 or ~245 samples

            var pos = 0
            while (pos + minFrameSamples <= buffer.size) {
                val syncMatch = matchSyncAt(pos)
                if (syncMatch) {
                    val refinedPos = refineSyncPosition(pos, coarseStep)
                    val headerStart = refinedPos + SYNC_SYMBOLS.size * symSamples
                    val headerEnd = headerStart + HEADER_BYTES * 4 * symSamples
                    if (headerEnd > buffer.size) {
                        break // Wait for more samples
                    }
                    val header = decodeBytes(headerStart, HEADER_BYTES)
                    val magic = header[0]
                    val pType = PacketType.fromCode(header[1])
                    val pId = header[2].toInt() and 0xFF
                    val tag = ((header[3].toInt() and 0xFF) shl 8) or (header[4].toInt() and 0xFF)
                    val cIdx = header[5].toInt() and 0xFF
                    val cTotal = header[6].toInt() and 0xFF
                    val pLen = header[7].toInt() and 0xFF

                    if (magic == FRAME_MAGIC &&
                        pType != null &&
                        cTotal in 1..MAX_TOTAL_CHUNKS &&
                        cIdx in 0 until cTotal &&
                        pLen in 0..MAX_CHUNK_BYTES
                    ) {
                        val bodyBytes = HEADER_BYTES + pLen + CRC_BYTES
                        val frameEnd = headerStart + bodyBytes * 4 * symSamples
                        if (frameEnd > buffer.size) {
                            // Valid header locked — keep buffer from `pos` and wait for remaining PCM
                            break
                        }
                        val fullBody = decodeBytes(headerStart, bodyBytes)
                        val expectedCrc = crc16Ccitt(fullBody, 0, HEADER_BYTES + pLen)
                        val receivedCrc = ((fullBody[HEADER_BYTES + pLen].toInt() and 0xFF) shl 8) or
                            (fullBody[HEADER_BYTES + pLen + 1].toInt() and 0xFF)
                        if (expectedCrc == receivedCrc) {
                            val payload = fullBody.copyOfRange(HEADER_BYTES, HEADER_BYTES + pLen)
                            val frame = DecodedFrame(pType, pId, cIdx, cTotal, payload, tag)
                            onFrame(frame)
                            assembleChunk(frame, bufferStartSample + frameEnd)?.let(onPacket)
                            pos = frameEnd
                            continue
                        } else {
                            crcErrorsDetected++
                        }
                    }
                }
                pos += coarseStep
            }

            if (pos > 0) {
                val keepFrom = pos.coerceAtMost(buffer.size)
                buffer = if (keepFrom < buffer.size) {
                    buffer.copyOfRange(keepFrom, buffer.size)
                } else {
                    ShortArray(0)
                }
            }
            // Cap buffer memory (~16 seconds max for narrowband) if continuous noise never yields a frame
            if (buffer.size > maxBufferSamples) {
                buffer = buffer.copyOfRange(buffer.size - maxBufferSamples / 2, buffer.size)
            }
            // Every sample before the retained buffer has been scanned, so no frame that could still
            // complete the pending packet starts there. Expire once that scanned point passes the window.
            val scannedThroughSample = totalSamplesProcessed - buffer.size
            if (pendingPacketKey != -1L && scannedThroughSample - pendingUpdatedAtSample > pendingPacketTimeoutSamples) {
                pendingPacketKey = -1L
                pendingTotalChunks = 0
                pendingUpdatedAtSample = 0L
                receivedChunks.clear()
            }
        }

        private fun assembleChunk(frame: DecodedFrame, frameEndSample: Long): DecodedPacket? {
            if (frame.totalChunks == 1) {
                return DecodedPacket(frame.type, frame.packetId, frame.payload)
            }
            if (pendingPacketKey != -1L && frameEndSample - pendingUpdatedAtSample > pendingPacketTimeoutSamples) {
                pendingPacketKey = -1L
                pendingTotalChunks = 0
                pendingUpdatedAtSample = 0L
                receivedChunks.clear()
            }
            val key = (frame.type.code.toLong() shl 32) or (frame.transferTag.toLong() shl 16) or
                (frame.packetId.toLong() shl 8) or frame.totalChunks.toLong()
            if (key != pendingPacketKey) {
                pendingPacketKey = key
                pendingTotalChunks = frame.totalChunks
                receivedChunks.clear()
            }
            pendingUpdatedAtSample = frameEndSample
            receivedChunks[frame.chunkIndex] = frame.payload
            if (receivedChunks.size == frame.totalChunks) {
                val maxAssembledBytes = MAX_TOTAL_CHUNKS * MAX_CHUNK_BYTES
                val totalLen = (0 until frame.totalChunks).sumOf { receivedChunks[it]?.size ?: 0 }
                if (totalLen !in 0..maxAssembledBytes) {
                    pendingPacketKey = -1L
                    pendingTotalChunks = 0
                    pendingUpdatedAtSample = 0L
                    receivedChunks.clear()
                    return null
                }
                val combined = ByteArray(totalLen)
                var offset = 0
                for (i in 0 until frame.totalChunks) {
                    val part = receivedChunks[i] ?: return null
                    part.copyInto(combined, offset)
                    offset += part.size
                }
                pendingPacketKey = -1L
                pendingTotalChunks = 0
                pendingUpdatedAtSample = 0L
                receivedChunks.clear()
                // The trailing CRC-32 covers the whole payload: a mix of chunks fails it.
                if (combined.size < PAYLOAD_CRC_BYTES) return null
                val bodyLen = combined.size - PAYLOAD_CRC_BYTES
                if (!crc32Bytes(combined, 0, bodyLen).contentEquals(combined.copyOfRange(bodyLen, combined.size))) {
                    crcErrorsDetected++
                    return null
                }
                return DecodedPacket(frame.type, frame.packetId, combined.copyOf(bodyLen))
            }
            return null
        }

        private fun matchSyncAt(startPos: Int): Boolean {
            for (i in SYNC_SYMBOLS.indices) {
                val symStart = startPos + i * symSamples
                val det = detectSymbol(symStart)
                if (det != SYNC_SYMBOLS[i]) return false
            }
            return true
        }

        private fun refineSyncPosition(approxPos: Int, radius: Int): Int {
            val minP = (approxPos - radius).coerceAtLeast(0)
            val maxP = (approxPos + radius).coerceAtMost(buffer.size - SYNC_SYMBOLS.size * symSamples)
            var bestPos = approxPos
            var bestScore = -1.0
            var p = minP
            while (p <= maxP) {
                var score = 0.0
                var allMatched = true
                for (i in SYNC_SYMBOLS.indices) {
                    val expected = SYNC_SYMBOLS[i]
                    val mags = goertzelPowers(p + i * symSamples)
                    var bestIdx = 0
                    var sum = 0.0
                    for (t in 0 until 4) {
                        sum += mags[t]
                        if (mags[t] > mags[bestIdx]) bestIdx = t
                    }
                    if (bestIdx != expected) {
                        allMatched = false
                        break
                    }
                    score += if (sum > 1e-9) mags[expected] / sum else 0.0
                }
                if (allMatched && score > bestScore) {
                    bestScore = score
                    bestPos = p
                }
                p += 24
            }
            return bestPos
        }

        private fun decodeBytes(startPos: Int, byteCount: Int): ByteArray {
            val out = ByteArray(byteCount)
            var pos = startPos
            for (i in 0 until byteCount) {
                val s0 = detectSymbol(pos)
                val s1 = detectSymbol(pos + symSamples)
                val s2 = detectSymbol(pos + symSamples * 2)
                val s3 = detectSymbol(pos + symSamples * 3)
                out[i] = ((s0 shl 6) or (s1 shl 4) or (s2 shl 2) or s3).toByte()
                pos += symSamples * 4
            }
            return out
        }

        private fun detectSymbol(startPos: Int): Int {
            val powers = goertzelPowers(startPos)
            var best = 0
            for (i in 1 until 4) {
                if (powers[i] > powers[best]) best = i
            }
            return best
        }

        private fun goertzelPowers(startPos: Int): DoubleArray {
            val powers = DoubleArray(4)
            val end = startPos + symSamples
            for (t in 0 until 4) {
                val c = coeffs[t]
                var sPrev = 0.0
                var sPrev2 = 0.0
                var idx = startPos
                while (idx < end) {
                    val x = buffer[idx].toDouble()
                    val s = x + c * sPrev - sPrev2
                    sPrev2 = sPrev
                    sPrev = s
                    idx++
                }
                powers[t] = sPrev2 * sPrev2 + sPrev * sPrev - c * sPrev * sPrev2
            }
            return powers
        }

        private fun updateSignalLevel(chunk: ShortArray, length: Int) {
            if (length < symSamples) return
            val offset = length - symSamples
            var maxTone = 0.0
            for (t in 0 until 4) {
                val c = coeffs[t]
                var sPrev = 0.0
                var sPrev2 = 0.0
                var idx = offset
                val end = offset + symSamples
                while (idx < end) {
                    val x = chunk[idx].toDouble() / 32768.0
                    val s = x + c * sPrev - sPrev2
                    sPrev2 = sPrev
                    sPrev = s
                    idx++
                }
                val mag = sqrt((sPrev2 * sPrev2 + sPrev * sPrev - c * sPrev * sPrev2).coerceAtLeast(0.0)) / (symSamples / 2.0)
                if (mag > maxTone) maxTone = mag
            }
            // Boost slightly for visual meter clarity and smooth
            val normalized = (maxTone * 2.5).toFloat().coerceIn(0f, 1f)
            lastSignalLevel = lastSignalLevel * 0.4f + normalized * 0.6f
        }
    }
}
