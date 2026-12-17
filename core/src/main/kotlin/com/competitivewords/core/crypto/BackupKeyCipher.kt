package com.competitivewords.core.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional passphrase protection for the identity private key inside a local backup file.
 *
 * Format: `cwk1:<iterations>:<salt b64>:<iv b64>:<ciphertext+tag b64>`.
 * The key is derived with PBKDF2-HMAC-SHA256 and sealed with AES-256-GCM. The public key is
 * bound as associated data, so a sealed key cannot be paired with a different public key.
 */
object BackupKeyCipher {
    const val PREFIX = "cwk1"
    const val DEFAULT_ITERATIONS = 210_000
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val MAX_SEALED_CHARS = 1024

    /** Thrown when the passphrase is wrong or the sealed key was altered. */
    class WrongPassphraseException : GeneralSecurityException("Wrong backup passphrase")

    fun seal(
        privateKeyHex: String,
        publicKeyHex: String,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom()
    ): String {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsupported iteration count" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt, iterations)
        val plain = privateKeyHex.lowercase().toByteArray(Charsets.US_ASCII)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad(publicKeyHex))
            val sealed = cipher.doFinal(plain)
            val enc = Base64.getEncoder().withoutPadding()
            return listOf(PREFIX, iterations.toString(), enc.encodeToString(salt), enc.encodeToString(iv), enc.encodeToString(sealed))
                .joinToString(":")
        } finally {
            key.fill(0)
            plain.fill(0)
        }
    }

    /** Returns the private key hex, or throws [WrongPassphraseException] / [IllegalArgumentException]. */
    fun open(sealed: String, publicKeyHex: String, passphrase: CharArray): String {
        require(sealed.length <= MAX_SEALED_CHARS) { "Encrypted key is too long" }
        val parts = sealed.trim().split(':')
        require(parts.size == 5 && parts[0] == PREFIX) { "Unsupported encrypted key format" }
        val iterations = parts[1].toIntOrNull()
        require(iterations != null && iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsupported iteration count" }
        val dec = Base64.getDecoder()
        val salt = runCatching { dec.decode(parts[2]) }.getOrNull()
        val iv = runCatching { dec.decode(parts[3]) }.getOrNull()
        val body = runCatching { dec.decode(parts[4]) }.getOrNull()
        require(salt != null && salt.size == SALT_BYTES && iv != null && iv.size == IV_BYTES && body != null && body.size > TAG_BITS / 8) {
            "Malformed encrypted key"
        }
        if (passphrase.isEmpty()) throw WrongPassphraseException()
        val key = deriveKey(passphrase, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad(publicKeyHex))
            val plain = try {
                cipher.doFinal(body)
            } catch (_: GeneralSecurityException) {
                throw WrongPassphraseException()
            }
            try {
                return String(plain, Charsets.US_ASCII)
            } finally {
                plain.fill(0)
            }
        } finally {
            key.fill(0)
        }
    }

    fun isSealed(value: String): Boolean = value.startsWith("$PREFIX:")

    private fun aad(publicKeyHex: String): ByteArray =
        "competitive-words-backup-key|${publicKeyHex.trim().lowercase()}".toByteArray(Charsets.US_ASCII)

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
