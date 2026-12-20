@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.competitivewords.core.platform

import kotlin.math.abs
import kotlin.math.roundToLong

private fun jsDateNow(): Double = js("Date.now()")

private fun jsPerformanceNow(): Double =
    js("(typeof performance !== 'undefined' && typeof performance.now === 'function') ? performance.now() : Date.now()")

private fun jsNormalizeNfc(text: String): String = js("text.normalize('NFC')")

private fun jsNormalizeNfd(text: String): String = js("text.normalize('NFD')")

private fun jsIsNonSpacingMark(text: String): Boolean = js("/^\\p{Mn}$/u.test(text)")

private fun jsIsCodePointLetterOrDigit(codePoint: Int): Boolean =
    js("/^[\\p{L}\\p{Nd}]$/u.test(String.fromCodePoint(codePoint))")

private fun jsLocalIsoDate(): String = js(
    """(() => {
        const d = new Date();
        const y = d.getFullYear();
        const m = String(d.getMonth() + 1).padStart(2, '0');
        const day = String(d.getDate()).padStart(2, '0');
        return y + '-' + m + '-' + day;
    })()"""
)

internal class PlatformAtomicRef<T>(var value: T)

/**
 * WebAssembly (wasmJs) implementation of `:core` platform primitives.
 */
internal object CorePlatform {
    private var deterministicSearchFlag: Boolean = false

    fun currentTimeMillis(): Long = jsDateNow().toLong()

    fun nanoTime(): Long = (jsPerformanceNow() * 1_000_000.0).toLong()

    fun normalizeNfc(text: String): String = jsNormalizeNfc(text)

    fun normalizeNfd(text: String): String = jsNormalizeNfd(text)

    fun isNonSpacingMark(ch: Char): Boolean {
        if (ch.code < 0x0300) return false
        return jsIsNonSpacingMark(ch.toString())
    }

    fun isCodePointLetterOrDigit(codePoint: Int): Boolean {
        if (codePoint < 0x80) {
            return codePoint in 'A'.code..'Z'.code ||
                codePoint in 'a'.code..'z'.code ||
                codePoint in '0'.code..'9'.code
        }
        return jsIsCodePointLetterOrDigit(codePoint)
    }

    fun isIdeograph(symbol: String): Boolean {
        if (symbol.isEmpty()) return false
        val code = symbol[0].code
        return code in 0x4E00..0x9FFF || // CJK Unified Ideographs
            code in 0x3400..0x4DBF || // CJK Extension A
            code in 0xF900..0xFAFF || // CJK Compatibility Ideographs
            code in 0x3005..0x3007
    }

    fun formatOneDecimal(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "0.0"
        val scaled = (value * 10.0).roundToLong()
        val sign = if (scaled < 0L) "-" else ""
        val absScaled = abs(scaled)
        return "$sign${absScaled / 10L}.${absScaled % 10L}"
    }

    inline fun <T> synchronizedLock(lock: Any, block: () -> T): T = block()

    fun getDeterministicSearchFlag(): Boolean = deterministicSearchFlag

    fun setDeterministicSearchFlag(value: Boolean) {
        deterministicSearchFlag = value
    }

    fun signEd25519Hex(message: ByteArray, privateKeyHex: String): String {
        throw UnsupportedOperationException("Ed25519 signing is not enabled in the browser Wasm build")
    }

    fun verifyEd25519Hex(message: ByteArray, signatureHex: String, publicKeyHex: String): Boolean = false

    fun todayIsoDate(): String = jsLocalIsoDate()

    /**
     * Parses ISO-8601 `YYYY-MM-DD` and returns ISO day of week (`1` = Monday .. `7` = Sunday),
     * matching `java.time.LocalDate.parse(isoDate).dayOfWeek.value`.
     */
    fun isoDateDayOfWeek(isoDate: String): Int? {
        val parts = isoDate.trim().split('-')
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (m !in 1..12 || d < 1) return null
        val isLeap = (y % 4 == 0 && y % 100 != 0) || (y % 400 == 0)
        val maxDay = when (m) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (isLeap) 29 else 28
            else -> return null
        }
        if (d > maxDay) return null
        val t = intArrayOf(0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4)
        val adjY = if (m < 3) y - 1 else y
        val sunZero = (adjY + adjY / 4 - adjY / 100 + adjY / 400 + t[m - 1] + d).mod(7)
        return if (sunZero == 0) 7 else sunZero
    }
}
