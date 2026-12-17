package com.competitivewords.core

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assert.assertTrue

/** Independent GIF89a reader for tests: walks blocks, reads palettes and timing, and LZW-decodes each frame. */
object GifTestDecoder {
    class DecodedGif(
        val frames: List<IntArray>,
        val delaysCs: List<Int>,
        val loopCount: Int?,
        /** Clear codes seen in each frame's LZW stream, including the leading one. */
        val clearCodesPerFrame: List<Int>
    )

    /** Structured GIF89a reader: palettes, GCE delays, NETSCAPE2.0 loop count and LZW-decoded full-canvas frames. */
    fun decode(b: ByteArray, w: Int, h: Int): DecodedGif {
        fun u8(at: Int) = b[at].toInt() and 0xFF
        fun le16(at: Int) = u8(at) or (u8(at + 1) shl 8)
        assertEquals("GIF89a", String(b, 0, 6, Charsets.US_ASCII))
        assertEquals(w, le16(6))
        assertEquals(h, le16(8))
        fun readPalette(at: Int, packed: Int): IntArray {
            val n = 1 shl ((packed and 7) + 1)
            return IntArray(n) { k -> (0xFF shl 24) or (u8(at + 3 * k) shl 16) or (u8(at + 3 * k + 1) shl 8) or u8(at + 3 * k + 2) }
        }
        var i = 13
        var global: IntArray? = null
        if (u8(10) and 0x80 != 0) {
            global = readPalette(i, u8(10))
            i += 3 * global.size
        }
        val frames = mutableListOf<IntArray>()
        val clears = mutableListOf<Int>()
        val delays = mutableListOf<Int>()
        var loopCount: Int? = null
        fun readSubBlocks(): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                val n = u8(i++)
                if (n == 0) return out.toByteArray()
                out.write(b, i, n)
                i += n
            }
        }
        while (true) {
            when (u8(i)) {
                0x21 -> {
                    val label = u8(i + 1)
                    i += 2
                    when (label) {
                        0xF9 -> {
                            assertEquals("GCE block size", 4, u8(i))
                            delays += le16(i + 2)
                            i += 5
                            assertEquals("GCE terminator", 0, u8(i++))
                        }
                        0xFF -> {
                            val size = u8(i)
                            val app = String(b, i + 1, size, Charsets.US_ASCII)
                            i += 1 + size
                            val data = readSubBlocks()
                            if (app == "NETSCAPE2.0") {
                                assertEquals(1, data[0].toInt())
                                loopCount = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
                            }
                        }
                        else -> readSubBlocks()
                    }
                }
                0x2C -> {
                    val fx = le16(i + 1); val fy = le16(i + 3); val fw = le16(i + 5); val fh = le16(i + 7)
                    assertEquals(listOf(0, 0, w, h), listOf(fx, fy, fw, fh))
                    val packed = u8(i + 9)
                    assertEquals("Interlaced frames not expected", 0, packed and 0x40)
                    i += 10
                    var palette = global
                    if (packed and 0x80 != 0) {
                        palette = readPalette(i, packed)
                        i += 3 * palette.size
                    }
                    val minCodeSize = u8(i++)
                    val (indices, clearCount) = lzwDecode(readSubBlocks(), minCodeSize, w * h)
                    clears += clearCount
                    frames += IntArray(w * h) { k -> palette!![indices[k]] }
                }
                0x3B -> return DecodedGif(frames, delays, loopCount, clears)
                else -> fail("Unexpected GIF block 0x${u8(i).toString(16)} at $i")
            }
        }
    }

    private fun lzwDecode(data: ByteArray, minCodeSize: Int, pixelCount: Int): Pair<IntArray, Int> {
        val clear = 1 shl minCodeSize
        val end = clear + 1
        val out = IntArray(pixelCount)
        var outPos = 0
        val prefix = IntArray(4096)
        val suffix = IntArray(4096)
        val stack = IntArray(4097)
        var codeSize = minCodeSize + 1
        var next = end + 1
        var prev = -1
        var first = 0
        var bitBuf = 0L
        var bits = 0
        var pos = 0
        var clearCount = 0
        // Decode until the end-of-information code, which GIF89a requires as the final image code.
        var sawEnd = false
        while (true) {
            while (bits < codeSize) {
                if (pos >= data.size) fail("LZW stream ended without an end code after $outPos of $pixelCount pixels")
                bitBuf = bitBuf or ((data[pos++].toLong() and 0xFF) shl bits)
                bits += 8
            }
            val code = (bitBuf and ((1L shl codeSize) - 1)).toInt()
            bitBuf = bitBuf ushr codeSize
            bits -= codeSize
            if (code == clear) {
                clearCount++
                codeSize = minCodeSize + 1; next = end + 1; prev = -1; continue
            }
            if (code == end) { sawEnd = true; break }
            if (prev == -1) {
                if (outPos >= pixelCount) fail("LZW stream decodes more than $pixelCount pixels")
                out[outPos++] = code; prev = code; first = code; continue
            }
            var sp = 0
            var c = code
            if (code >= next) { stack[sp++] = first; c = prev }
            while (c > end) { stack[sp++] = suffix[c]; c = prefix[c] }
            first = c
            stack[sp++] = c
            if (outPos + sp > pixelCount) fail("LZW stream decodes more than $pixelCount pixels")
            while (sp > 0) out[outPos++] = stack[--sp]
            if (next < 4096) {
                prefix[next] = prev; suffix[next] = first; next++
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            prev = code
        }
        assertTrue("LZW stream must end with the end code", sawEnd)
        assertEquals("Decoded pixel count", pixelCount, outPos)
        return out to clearCount
    }
}
