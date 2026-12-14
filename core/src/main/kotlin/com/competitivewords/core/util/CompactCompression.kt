package com.competitivewords.core.util

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Multi-codec lossless compression wrapper for compact SMS/MMS/RCS, NFC, and UHF turn payloads.
 *
 * Uses a 1-byte algorithm header followed by the payload:
 * - [ALGO_RAW] (`0x00`): uncompressed raw bytes (optimal for tiny <30-byte payloads)
 * - [ALGO_DEFLATE] (`0x01`): raw Deflate level 9
 * - [ALGO_ZSTD_22] (`0x02`): **Zstandard (Zstd) Level 22** ultra-compression via `zstd-jni`
 *
 * [compressSmallest] runs Zstd-22, Deflate-9, and Raw and picks whichever produces the fewest bytes,
 * guaranteeing that small turn headers never suffer compression expansion while larger move logs
 * and custom rulesets get maximum Zstd level 22 compression.
 */
object CompactCompression {
    const val ALGO_RAW: Byte = 0x00
    const val ALGO_DEFLATE: Byte = 0x01
    const val ALGO_ZSTD_22: Byte = 0x02

    const val ZSTD_MAX_LEVEL: Int = 22

    private val zstdAvailable: Boolean by lazy {
        runCatching {
            val probe = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val c = com.github.luben.zstd.Zstd.compress(probe, ZSTD_MAX_LEVEL)
            val d = com.github.luben.zstd.Zstd.decompress(c, probe.size)
            d.contentEquals(probe)
        }.getOrDefault(false)
    }

    fun isZstdAvailable(): Boolean = zstdAvailable

    fun compressZstdLevel22(input: ByteArray): ByteArray? {
        if (!zstdAvailable) return null
        return runCatching {
            com.github.luben.zstd.Zstd.compress(input, ZSTD_MAX_LEVEL)
        }.getOrNull()
    }

    /**
     * Compresses [input] with Zstd-22, Deflate-9, and Raw, returning the strictly smallest
     * tagged byte array (`[algoByte, ...payload]`).
     */
    fun compressSmallest(input: ByteArray): ByteArray {
        val rawTagged = tag(ALGO_RAW, input)
        var best = rawTagged

        val deflated = deflateRaw(input)
        val deflateTagged = tag(ALGO_DEFLATE, deflated)
        if (deflateTagged.size < best.size) {
            best = deflateTagged
        }

        val zstd = compressZstdLevel22(input)
        if (zstd != null) {
            val zstdTagged = tag(ALGO_ZSTD_22, zstd)
            if (zstdTagged.size < best.size) {
                best = zstdTagged
            }
        }
        return best
    }

    /**
     * Decompresses a tagged payload created by [compressSmallest].
     */
    fun decompress(encoded: ByteArray, maxOutputBytes: Int = 512 * 1024): ByteArray {
        require(encoded.isNotEmpty()) { "Compressed payload is empty" }
        val algo = encoded[0]
        val body = encoded.copyOfRange(1, encoded.size)
        return when (algo) {
            ALGO_RAW -> {
                require(body.size <= maxOutputBytes) { "Raw payload exceeds limit" }
                body
            }
            ALGO_DEFLATE -> inflateRaw(body, maxOutputBytes)
            ALGO_ZSTD_22 -> decompressZstd(body, maxOutputBytes)
            else -> throw IllegalArgumentException("Unsupported compression algorithm id: ${algo.toInt() and 0xFF}")
        }
    }

    private fun decompressZstd(body: ByteArray, maxOutputBytes: Int): ByteArray {
        require(zstdAvailable) { "Zstd native library unavailable for Zstd-compressed payload" }
        require(maxOutputBytes > 0) { "maxOutputBytes must be positive" }
        val origSize = try {
            com.github.luben.zstd.Zstd.getFrameContentSize(body)
        } catch (e: Throwable) {
            throw IllegalArgumentException("Malformed Zstd frame header: ${e.message}", e)
        }
        if (origSize > 0L) {
            require(origSize <= maxOutputBytes) { "Zstd frame exceeds output limit ($origSize bytes)" }
            return try {
                com.github.luben.zstd.Zstd.decompress(body, origSize.toInt())
            } catch (e: Throwable) {
                throw IllegalArgumentException("Zstd decompression failed: ${e.message}", e)
            }
        }
        // Fallback streaming/sized decompression when frame content size isn't stored
        val out = ByteArray(maxOutputBytes)
        val actual = try {
            com.github.luben.zstd.Zstd.decompress(out, body)
        } catch (e: Throwable) {
            throw IllegalArgumentException("Zstd decompression failed: ${e.message}", e)
        }
        require(!com.github.luben.zstd.Zstd.isError(actual)) {
            "Zstd decompression failed: ${com.github.luben.zstd.Zstd.getErrorName(actual)}"
        }
        return out.copyOf(actual.toInt())
    }

    private fun tag(algo: Byte, payload: ByteArray): ByteArray {
        val out = ByteArray(1 + payload.size)
        out[0] = algo
        payload.copyInto(out, 1)
        return out
    }

    fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    fun inflateRaw(input: ByteArray, maxOutputBytes: Int = 512 * 1024): ByteArray {
        require(maxOutputBytes > 0) { "maxOutputBytes must be positive" }
        val inflater = Inflater(true)
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(minOf(input.size * 3, maxOutputBytes))
            val buf = ByteArray(1024)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    continue
                }
                total += n
                require(total <= maxOutputBytes) { "Inflated payload exceeds $maxOutputBytes bytes" }
                out.write(buf, 0, n)
            }
            require(inflater.finished()) { "Truncated or malformed deflate stream" }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
