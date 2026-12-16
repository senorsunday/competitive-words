package com.competitivewords.core.util

import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin, zero-dependency ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level M, Versions 1–20).
 * Supports UTF-8 payloads up to 666 bytes — comfortably encoding LAN URLs, compact join invites
 * (`CWJ2:`), and shared-seed turn transfer codes (`CWT3:`).
 */
object QrCodeEncoder {

    data class QrMatrix(
        val version: Int,
        val size: Int,
        val mask: Int,
        val modules: BooleanArray // row-major: modules[y * size + x] == true means dark module
    ) {
        fun isDark(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val ecCodewordsPerBlock: Int,
        val group1Blocks: Int,
        val group1DataPerBlock: Int,
        val group2Blocks: Int,
        val group2DataPerBlock: Int,
        val alignmentCenters: IntArray
    ) {
        val totalDataCodewords: Int
            get() = group1Blocks * group1DataPerBlock + group2Blocks * group2DataPerBlock

        // Versions 1-9 use 8-bit length (12 bits overhead -> 2 bytes);
        // Versions 10-20 use 16-bit length (20 bits overhead -> 3 bytes).
        val maxBytePayload: Int
            get() = totalDataCodewords - if (version <= 9) 2 else 3
    }

    // ISO/IEC 18004 Table 9 for Error Correction Level M, Versions 1–20
    private val VERSION_SPECS = arrayOf(
        VersionSpec(1, 21, 10, 1, 16, 0, 0, intArrayOf()),
        VersionSpec(2, 25, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
        VersionSpec(3, 29, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
        VersionSpec(4, 33, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
        VersionSpec(5, 37, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
        VersionSpec(6, 41, 16, 4, 27, 0, 0, intArrayOf(6, 34)),
        VersionSpec(7, 45, 18, 4, 31, 0, 0, intArrayOf(6, 22, 38)),
        VersionSpec(8, 49, 22, 2, 38, 2, 39, intArrayOf(6, 24, 42)),
        VersionSpec(9, 53, 22, 3, 36, 2, 37, intArrayOf(6, 26, 46)),
        VersionSpec(10, 57, 26, 4, 43, 1, 44, intArrayOf(6, 28, 50)),
        VersionSpec(11, 61, 30, 1, 50, 4, 51, intArrayOf(6, 30, 54)),
        VersionSpec(12, 65, 22, 6, 36, 2, 37, intArrayOf(6, 32, 58)),
        VersionSpec(13, 69, 22, 8, 37, 1, 38, intArrayOf(6, 34, 62)),
        VersionSpec(14, 73, 24, 4, 40, 5, 41, intArrayOf(6, 26, 46, 66)),
        VersionSpec(15, 77, 24, 5, 41, 5, 42, intArrayOf(6, 26, 48, 70)),
        VersionSpec(16, 81, 28, 7, 45, 3, 46, intArrayOf(6, 26, 50, 74)),
        VersionSpec(17, 85, 28, 10, 46, 1, 47, intArrayOf(6, 30, 54, 78)),
        VersionSpec(18, 89, 26, 9, 43, 4, 44, intArrayOf(6, 30, 56, 82)),
        VersionSpec(19, 93, 26, 3, 44, 11, 45, intArrayOf(6, 30, 58, 86)),
        VersionSpec(20, 97, 26, 3, 41, 13, 42, intArrayOf(6, 34, 62, 90))
    )

    // GF(256) lookup tables with primitive polynomial 0x11D
    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var v = 1
        for (i in 0 until 255) {
            GF_EXP[i] = v
            GF_LOG[v] = i
            v = v shl 1
            if (v >= 256) v = v xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun reedSolomonRemainder(data: IntArray, ecLen: Int): IntArray {
        var gen = intArrayOf(1)
        for (i in 0 until ecLen) {
            val next = IntArray(gen.size + 1)
            val root = GF_EXP[i]
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor gfMul(gen[j], root)
            }
            gen = next
        }
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLen) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return rem
    }

    /**
     * Encodes [text] as a UTF-8 Byte-mode QR code with ECC Level M (Versions 1–20, up to 666 bytes).
     */
    fun encode(text: String): QrMatrix {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        // ISO/IEC 18004 defaults Byte mode to ISO-8859-1, so non-ASCII payloads carry a UTF-8 ECI
        // header (12 bits, which rounds the header up by exactly one codeword). ASCII payloads keep
        // the plain path and its full capacity.
        val needsUtf8Eci = bytes.any { it < 0 }
        val eciOverheadBytes = if (needsUtf8Eci) 1 else 0
        val spec = VERSION_SPECS.firstOrNull { bytes.size + eciOverheadBytes <= it.maxBytePayload }
            ?: throw IllegalArgumentException("Payload too long for QR versions 1-20: ${bytes.size} bytes")

        val codewords = buildFinalCodewords(bytes, spec, needsUtf8Eci)
        val size = spec.size
        val isFunction = BooleanArray(size * size)
        val baseModules = BooleanArray(size * size)

        drawFunctionPatterns(spec, baseModules, isFunction)
        placeCodewords(spec, codewords, baseModules, isFunction)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = BooleanArray(size * size)

        for (mask in 0..7) {
            val candidate = baseModules.copyOf()
            applyMask(size, mask, candidate, isFunction)
            drawFormatBits(size, mask, candidate)
            val penalty = computePenaltyScore(size, candidate)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }
        return QrMatrix(spec.version, size, bestMask, bestModules)
    }

    private fun buildFinalCodewords(bytes: ByteArray, spec: VersionSpec, utf8Eci: Boolean = false): IntArray {
        val totalDataBits = spec.totalDataCodewords * 8
        val bits = ArrayList<Int>(totalDataBits)

        fun appendBits(value: Int, bitCount: Int) {
            for (i in bitCount - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }

        if (utf8Eci) {
            // ECI mode indicator (0111) + designator 26 (UTF-8) in the one-byte form
            appendBits(0b0111, 4)
            appendBits(26, 8)
        }
        // Byte mode indicator (0100) + 8-bit length (V1–9) or 16-bit length (V10–20)
        appendBits(0b0100, 4)
        appendBits(bytes.size, if (spec.version <= 9) 8 else 16)
        for (b in bytes) {
            appendBits(b.toInt() and 0xFF, 8)
        }
        repeat(minOf(4, totalDataBits - bits.size)) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val dataBytes = IntArray(spec.totalDataCodewords)
        val filledBytes = bits.size / 8
        for (i in 0 until filledBytes) {
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[i * 8 + b]
            dataBytes[i] = v
        }
        var padIdx = 0
        for (i in filledBytes until spec.totalDataCodewords) {
            dataBytes[i] = if (padIdx % 2 == 0) 0xEC else 0x11
            padIdx++
        }

        val totalBlocks = spec.group1Blocks + spec.group2Blocks
        val dataBlocks = ArrayList<IntArray>(totalBlocks)
        var offset = 0
        repeat(spec.group1Blocks) {
            dataBlocks.add(dataBytes.copyOfRange(offset, offset + spec.group1DataPerBlock))
            offset += spec.group1DataPerBlock
        }
        repeat(spec.group2Blocks) {
            dataBlocks.add(dataBytes.copyOfRange(offset, offset + spec.group2DataPerBlock))
            offset += spec.group2DataPerBlock
        }
        val ecBlocks = dataBlocks.map { blk -> reedSolomonRemainder(blk, spec.ecCodewordsPerBlock) }

        val maxDataLen = maxOf(spec.group1DataPerBlock, spec.group2DataPerBlock)
        val totalCodewords = spec.totalDataCodewords + totalBlocks * spec.ecCodewordsPerBlock
        val result = IntArray(totalCodewords)
        var outIdx = 0
        for (i in 0 until maxDataLen) {
            for (blk in dataBlocks) {
                if (i < blk.size) result[outIdx++] = blk[i]
            }
        }
        for (i in 0 until spec.ecCodewordsPerBlock) {
            for (ec in ecBlocks) {
                result[outIdx++] = ec[i]
            }
        }
        return result
    }

    private fun drawFunctionPatterns(spec: VersionSpec, modules: BooleanArray, isFunction: BooleanArray) {
        val size = spec.size
        fun setFn(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y * size + x] = dark
                isFunction[y * size + x] = true
            }
        }

        // Timing patterns (row 6 and col 6)
        for (i in 0 until size) {
            setFn(6, i, i % 2 == 0)
            setFn(i, 6, i % 2 == 0)
        }

        // 3 Finder patterns + 1-module white separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    val dark = dist != 2 && dist != 4
                    setFn(cx + dx, cy + dy, dark)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Alignment patterns (skip corners overlapping finders)
        val centers = spec.alignmentCenters
        for (cy in centers) {
            for (cx in centers) {
                if ((cx == 6 && cy == 6) || (cx == 6 && cy == size - 7) || (cx == size - 7 && cy == 6)) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFn(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }

        // Reserve format info strips + mandatory dark module at (8, size - 8)
        for (i in 0..8) {
            if (i != 6) {
                setFn(8, i, false)
                setFn(i, 8, false)
            }
        }
        for (i in 0 until 8) {
            setFn(size - 1 - i, 8, false)
            setFn(8, size - 1 - i, false)
        }
        setFn(8, size - 8, true)

        // 18-bit BCH Version Information blocks for Version >= 7
        if (spec.version >= 7) {
            var rem = spec.version shl 12
            for (i in 17 downTo 12) {
                if (((rem ushr i) and 1) != 0) {
                    rem = rem xor (0x1F25 shl (i - 12))
                }
            }
            val bits = (spec.version shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((bits ushr i) and 1) != 0
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFn(a, b, dark)
                setFn(b, a, dark)
            }
        }
    }

    private fun placeCodewords(spec: VersionSpec, codewords: IntArray, modules: BooleanArray, isFunction: BooleanArray) {
        val size = spec.size
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var right = size - 1
        var upward = true
        while (right >= 1) {
            if (right == 6) right = 5 // Skip vertical timing column
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (j in 0..1) {
                    val x = right - j
                    val idx = y * size + x
                    if (!isFunction[idx]) {
                        val dark = if (bitIdx < totalBits) {
                            ((codewords[bitIdx ushr 3] ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        modules[idx] = dark
                        bitIdx++
                    }
                }
            }
            upward = !upward
            right -= 2
        }
    }

    private fun applyMask(size: Int, mask: Int, modules: BooleanArray, isFunction: BooleanArray) {
        for (r in 0 until size) {
            for (c in 0 until size) {
                val idx = r * size + c
                if (isFunction[idx]) continue
                val invert = when (mask) {
                    0 -> (r + c) % 2 == 0
                    1 -> r % 2 == 0
                    2 -> c % 3 == 0
                    3 -> (r + c) % 3 == 0
                    4 -> ((r / 2) + (c / 3)) % 2 == 0
                    5 -> ((r * c) % 2) + ((r * c) % 3) == 0
                    6 -> (((r * c) % 2) + ((r * c) % 3)) % 2 == 0
                    7 -> (((r + c) % 2) + ((r * c) % 3)) % 2 == 0
                    else -> false
                }
                if (invert) modules[idx] = !modules[idx]
            }
        }
    }

    private fun drawFormatBits(size: Int, mask: Int, modules: BooleanArray) {
        // ECC Level M indicator = 00 (0), combined with 3-bit mask
        val data5 = (0b00 shl 3) or (mask and 0x7)
        var rem = data5 shl 10
        for (i in 14 downTo 10) {
            if (((rem ushr i) and 1) != 0) {
                rem = rem xor (0x537 shl (i - 10))
            }
        }
        val bits = ((data5 shl 10) or rem) xor 0x5412

        fun bit(pos: Int): Boolean = ((bits ushr pos) and 1) != 0

        for (i in 0..5) modules[8 * size + i] = bit(14 - i)
        modules[8 * size + 7] = bit(8)
        modules[8 * size + 8] = bit(7)
        modules[7 * size + 8] = bit(6)
        for (i in 0..5) modules[(5 - i) * size + 8] = bit(5 - i)

        for (i in 0..6) modules[(size - 1 - i) * size + 8] = bit(14 - i)
        for (i in 0..7) modules[8 * size + (size - 8 + i)] = bit(7 - i)
    }

    private fun computePenaltyScore(size: Int, modules: BooleanArray): Int {
        var penalty = 0

        for (y in 0 until size) {
            var runColor = modules[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + x + 1]
                ) {
                    penalty += 3
                }
            }
        }

        fun matchesFinderLike(arr: BooleanArray, start: Int, step: Int): Boolean {
            val p1 = booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)
            val p2 = booleanArrayOf(false, false, false, false, true, false, true, true, true, false, true)
            var m1 = true
            var m2 = true
            for (i in 0 until 11) {
                val v = arr[start + i * step]
                if (v != p1[i]) m1 = false
                if (v != p2[i]) m2 = false
                if (!m1 && !m2) return false
            }
            return true
        }
        for (y in 0 until size) {
            for (x in 0..size - 11) {
                if (matchesFinderLike(modules, y * size + x, 1)) penalty += 40
            }
        }
        for (x in 0 until size) {
            for (y in 0..size - 11) {
                if (matchesFinderLike(modules, y * size + x, size)) penalty += 40
            }
        }

        var darkCount = 0
        for (m in modules) if (m) darkCount++
        val total = size * size
        val k = kotlin.math.abs(darkCount * 20 - total * 10) / total
        penalty += k * 10

        return penalty
    }
}
