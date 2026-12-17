package com.competitivewords.core.util

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Pure-Kotlin GIF89a animated image encoder (no native or third-party dependencies).
 *
 * Uses a curated 256-color Global Color Table (216-color 6x6x6 RGB cube plus 40 emerald/ivory/amber/slate
 * accent tones) backed by a 15-bit RGB555 lookup table for fast, crisp encoding of board game frames.
 */
object AnimatedGifEncoder {

    data class GifFrame(
        val argbPixels: IntArray,
        val delayCentiseconds: Int = 100
    )

    private val palette: IntArray = buildPalette()
    private val rgb555Lut: ByteArray = buildRgb555Lut(palette)

    /**
     * Encodes one or more ARGB frames of identical dimensions into a looping GIF89a byte array.
     *
     * @param width Frame width in pixels (1..65535)
     * @param height Frame height in pixels (1..65535)
     * @param frames Ordered list of frames; each [GifFrame.argbPixels] must have length `width * height`.
     * @param loopCount Number of repeats (`0` = loop forever).
     */
    fun encode(
        width: Int,
        height: Int,
        frames: List<GifFrame>,
        loopCount: Int = 0
    ): ByteArray {
        require(frames.isNotEmpty()) { "At least one frame is required" }
        // Size the initial buffer from a Long estimate so large frames cannot overflow Int,
        // and cap it; the stream grows as needed.
        val estimate = width.toLong() * height.toLong() / 2L * frames.size.toLong()
        val out = ByteArrayOutputStream(estimate.coerceIn(1024L, 4L * 1024L * 1024L).toInt())
        val writer = StreamWriter(out, width, height, loopCount, animated = frames.size > 1)
        for (frame in frames) writer.addFrame(frame.argbPixels, frame.delayCentiseconds)
        writer.finish()
        return out.toByteArray()
    }

    /**
     * Writes a GIF to [out] one frame at a time, so a caller can render a frame, add it, and reuse
     * its pixel buffer for the next one instead of holding every frame in memory.
     *
     * @param animated Whether more than one frame will be added (decides the looping extension).
     * @param loopCount Number of repeats (`0` = loop forever, negative = play once).
     */
    class StreamWriter(
        private val out: OutputStream,
        private val width: Int,
        private val height: Int,
        loopCount: Int = 0,
        animated: Boolean = true
    ) {
        private val indices: ByteArray
        private val lzwEncoder = LzwEncoder()
        private var frameCount = 0
        private var finished = false

        init {
            require(width in 1..65535 && height in 1..65535) { "Invalid GIF dimensions: ${width}x$height" }
            indices = ByteArray(width * height)

            // 1. Header: GIF89a
            out.write("GIF89a".toByteArray(Charsets.US_ASCII))

            // 2. Logical Screen Descriptor
            writeLe16(out, width)
            writeLe16(out, height)
            // Packed: Global Color Table flag (1) | Color res (7 -> 8-bit) | Sort (0) | GCT size (7 -> 2^(7+1)=256)
            out.write(0xF7)
            out.write(0x00) // Background color index
            out.write(0x00) // Pixel aspect ratio

            // 3. Global Color Table (256 * 3 = 768 bytes)
            for (rgb in palette) {
                out.write((rgb ushr 16) and 0xFF)
                out.write((rgb ushr 8) and 0xFF)
                out.write(rgb and 0xFF)
            }

            // 4. NETSCAPE2.0 Application Extension for looping (negative loopCount = play once, omit extension)
            if (animated && loopCount >= 0) {
                out.write(0x21) // Extension Introducer
                out.write(0xFF) // Application Extension Label
                out.write(0x0B) // Block size = 11
                out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
                out.write(0x03) // Sub-block size = 3
                out.write(0x01) // Sub-block ID
                writeLe16(out, loopCount.coerceIn(0, 65535))
                out.write(0x00) // Block terminator
            }
        }

        /** Encodes one frame; [argbPixels] can be reused by the caller once this returns. */
        fun addFrame(argbPixels: IntArray, delayCentiseconds: Int = 100) {
            check(!finished) { "GIF already finished" }
            require(argbPixels.size == width * height) {
                "Frame pixel count ${argbPixels.size} != ${width * height}"
            }

            // 5. Graphic Control Extension
            out.write(0x21) // Extension Introducer
            out.write(0xF9) // Graphic Control Label
            out.write(0x04) // Block size
            out.write(0x04) // Packed: disposal = 1 (leave in place), no user input, no transparency
            writeLe16(out, delayCentiseconds.coerceIn(2, 65535))
            out.write(0x00) // Transparent color index (unused)
            out.write(0x00) // Block terminator

            // 6. Image Descriptor
            out.write(0x2C) // Image Separator
            writeLe16(out, 0) // Left
            writeLe16(out, 0) // Top
            writeLe16(out, width)
            writeLe16(out, height)
            out.write(0x00) // Packed: no local color table, not interlaced

            // Quantize ARGB -> 8-bit palette index via fast RGB555 LUT
            for (i in argbPixels.indices) {
                val c = argbPixels[i]
                val r5 = (c ushr 19) and 0x1F
                val g5 = (c ushr 11) and 0x1F
                val b5 = (c ushr 3) and 0x1F
                indices[i] = rgb555Lut[(r5 shl 10) or (g5 shl 5) or b5]
            }

            // 7. Image Data (LZW min code size = 8)
            lzwEncoder.encode(indices, out)
            frameCount++
        }

        /** Writes the trailer. At least one frame must have been added. */
        fun finish() {
            check(!finished) { "GIF already finished" }
            require(frameCount > 0) { "At least one frame is required" }
            // 8. GIF Trailer
            out.write(0x3B)
            out.flush()
            finished = true
        }
    }

    private fun writeLe16(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun buildPalette(): IntArray {
        val colors = IntArray(256)
        var idx = 0
        // 216-color uniform 6x6x6 RGB cube
        val levels = intArrayOf(0, 51, 102, 153, 204, 255)
        for (r in levels) {
            for (g in levels) {
                for (b in levels) {
                    colors[idx++] = (r shl 16) or (g shl 8) or b
                }
            }
        }
        // 40 curated UI / board / tile / highlight colors for crisp game frames
        val accents = intArrayOf(
            // Deep emerald header & dark board surfaces
            0x0B1F1B, 0x0E2924, 0x143C34, 0x1B4D42, 0x1F5347, 0x265F52,
            // Warm ivory / wood tile faces
            0xFAF4E6, 0xF5EBD6, 0xEFE1C4, 0xE6D3B0, 0xD8BE94, 0xC6A678,
            // Gold & amber highlights (new moves, leader badges)
            0xFFE599, 0xF4D58D, 0xE2B766, 0xF59E0B, 0xD97706, 0xB45309,
            // Classic bonus square tones (TW crimson, DW rose, TL blue, DL sky)
            0xB91C1C, 0xDC2626, 0xEA580C, 0xF472B6, 0xFB7185, 0xFDA4AF,
            0x1D4ED8, 0x2563EB, 0x3B82F6, 0x38BDF8, 0x7DD3FC, 0xBAE6FD,
            // Cool slate / text grays
            0x111827, 0x1F2937, 0x374151, 0x4B5563, 0x6B7280, 0x9CA3AF,
            0xCBD5E1, 0xE2E8F0, 0xF1F5F9, 0xA5C4BC
        )
        for (c in accents) {
            if (idx < 256) colors[idx++] = c
        }
        return colors
    }

    private fun buildRgb555Lut(pal: IntArray): ByteArray {
        val lut = ByteArray(32 * 32 * 32)
        val pr = IntArray(pal.size) { (pal[it] ushr 16) and 0xFF }
        val pg = IntArray(pal.size) { (pal[it] ushr 8) and 0xFF }
        val pb = IntArray(pal.size) { pal[it] and 0xFF }

        var offset = 0
        for (r5 in 0..31) {
            val r = (r5 shl 3) or (r5 ushr 2)
            for (g5 in 0..31) {
                val g = (g5 shl 3) or (g5 ushr 2)
                for (b5 in 0..31) {
                    val b = (b5 shl 3) or (b5 ushr 2)
                    var bestIdx = 0
                    var bestDist = Int.MAX_VALUE
                    for (i in pal.indices) {
                        val dr = r - pr[i]
                        val dg = g - pg[i]
                        val db = b - pb[i]
                        // Weighted perceptual Euclidean distance
                        val d = dr * dr * 2 + dg * dg * 4 + db * db
                        if (d < bestDist) {
                            bestDist = d
                            bestIdx = i
                            if (d == 0) break
                        }
                    }
                    lut[offset++] = bestIdx.toByte()
                }
            }
        }
        return lut
    }

    /**
     * Standard GIF variable-width LZW compressor (minCodeSize = 8, maxCode = 4095)
     * using open-addressing hash table for fast low-allocation encoding.
     */
    private class LzwEncoder {
        private val hashSize = 5003
        private val hashKeys = IntArray(hashSize)
        private val hashCodes = IntArray(hashSize)
        private val subBlock = ByteArray(256)

        fun encode(pixels: ByteArray, out: OutputStream) {
            val minCodeSize = 8
            val clearCode = 1 shl minCodeSize // 256
            val eoiCode = clearCode + 1       // 257

            out.write(minCodeSize)

            var bitBuffer = 0
            var bitCount = 0
            var subBlockLen = 0

            fun flushSubBlock() {
                if (subBlockLen > 0) {
                    out.write(subBlockLen)
                    out.write(subBlock, 0, subBlockLen)
                    subBlockLen = 0
                }
            }

            fun writeCode(code: Int, codeSize: Int) {
                bitBuffer = bitBuffer or (code shl bitCount)
                bitCount += codeSize
                while (bitCount >= 8) {
                    subBlock[subBlockLen++] = (bitBuffer and 0xFF).toByte()
                    if (subBlockLen == 255) flushSubBlock()
                    bitBuffer = bitBuffer ushr 8
                    bitCount -= 8
                }
            }

            fun resetTable() {
                hashKeys.fill(-1)
            }

            resetTable()
            var codeSize = minCodeSize + 1 // 9
            var nextCode = eoiCode + 1     // 258
            var maxCodeForSize = (1 shl codeSize) - 1

            writeCode(clearCode, codeSize)

            if (pixels.isEmpty()) {
                writeCode(eoiCode, codeSize)
                if (bitCount > 0) {
                    subBlock[subBlockLen++] = (bitBuffer and 0xFF).toByte()
                }
                flushSubBlock()
                out.write(0x00)
                return
            }

            var prefix = pixels[0].toInt() and 0xFF
            for (i in 1 until pixels.size) {
                val suffix = pixels[i].toInt() and 0xFF
                val key = (prefix shl 8) or suffix
                var slot = ((suffix shl 4) xor prefix) % hashSize
                if (slot < 0) slot += hashSize
                val step = if (slot == 0) 1 else hashSize - slot

                var found = -1
                while (true) {
                    val existing = hashKeys[slot]
                    if (existing == key) {
                        found = hashCodes[slot]
                        break
                    }
                    if (existing == -1) break
                    slot -= step
                    if (slot < 0) slot += hashSize
                }

                if (found != -1) {
                    prefix = found
                } else {
                    writeCode(prefix, codeSize)
                    if (nextCode < 4096) {
                        hashKeys[slot] = key
                        hashCodes[slot] = nextCode
                        if (nextCode > maxCodeForSize && codeSize < 12) {
                            codeSize++
                            maxCodeForSize = (1 shl codeSize) - 1
                        }
                        nextCode++
                    } else {
                        writeCode(clearCode, codeSize)
                        resetTable()
                        codeSize = minCodeSize + 1
                        nextCode = eoiCode + 1
                        maxCodeForSize = (1 shl codeSize) - 1
                    }
                    prefix = suffix
                }
            }

            writeCode(prefix, codeSize)
            writeCode(eoiCode, codeSize)
            if (bitCount > 0) {
                subBlock[subBlockLen++] = (bitBuffer and 0xFF).toByte()
            }
            flushSubBlock()
            out.write(0x00) // Zero-length terminator
        }
    }
}
