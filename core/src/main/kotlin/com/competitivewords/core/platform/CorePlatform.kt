package com.competitivewords.core.platform

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.hexToBytes
import com.competitivewords.core.crypto.toHex
import java.text.Normalizer
import java.util.Locale

internal class PlatformAtomicRef<T>(@Volatile var value: T)

/**
 * Platform primitives for `:core` (JVM implementation).
 * The `:web` Kotlin/Wasm module provides its own implementation of this object.
 */
internal object CorePlatform {
    private val deterministicSearchFlag: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }

    fun currentTimeMillis(): Long = System.currentTimeMillis()

    fun nanoTime(): Long = System.nanoTime()

    fun normalizeNfc(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)

    fun normalizeNfd(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)

    fun isNonSpacingMark(ch: Char): Boolean = Character.getType(ch) == Character.NON_SPACING_MARK.toInt()

    fun isCodePointLetterOrDigit(codePoint: Int): Boolean = Character.isLetterOrDigit(codePoint)

    fun isIdeograph(symbol: String): Boolean {
        if (symbol.isEmpty()) return false
        return Character.isIdeographic(symbol.codePointAt(0))
    }

    fun formatOneDecimal(value: Double): String = String.format(Locale.US, "%.1f", value)

    inline fun <T> synchronizedLock(lock: Any, block: () -> T): T = synchronized(lock, block)

    fun getDeterministicSearchFlag(): Boolean = deterministicSearchFlag.get()

    fun setDeterministicSearchFlag(value: Boolean) {
        deterministicSearchFlag.set(value)
    }

    fun signEd25519Hex(message: ByteArray, privateKeyHex: String): String =
        Ed25519.sign(message, privateKeyHex.hexToBytes()).toHex()

    fun verifyEd25519Hex(message: ByteArray, signatureHex: String, publicKeyHex: String): Boolean =
        Ed25519.verify(
            message = message,
            signature = signatureHex.hexToBytes(),
            publicKey = publicKeyHex.hexToBytes()
        )

    fun todayIsoDate(): String = java.time.LocalDate.now().toString()

    /**
     * Parses an ISO-8601 `YYYY-MM-DD` date string and returns ISO day of week (`1` = Monday .. `7` = Sunday),
     * or `null` if invalid.
     */
    fun isoDateDayOfWeek(isoDate: String): Int? =
        runCatching { java.time.LocalDate.parse(isoDate).dayOfWeek.value }.getOrNull()
}
