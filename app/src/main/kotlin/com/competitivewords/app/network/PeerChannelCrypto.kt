package com.competitivewords.app.network

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM / Android API 26+ end-to-end encryption helper for peer transport channels.
 * Uses ephemeral ECDH (secp256r1 / P-256) key agreement + AES-256-GCM authenticated encryption
 * so neither a WebSocket relay server nor passive network observers can read or tamper with
 * PeerMessage frames.
 */
internal object PeerChannelCrypto {
    private const val CURVE_NAME = "secp256r1"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()

    fun generateEphemeralKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE_NAME), secureRandom)
        return generator.generateKeyPair()
    }

    fun encodePublicKey(keyPair: KeyPair): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(keyPair.public.encoded)

    fun decodePublicKeyBytes(encoded: String): ByteArray =
        Base64.getUrlDecoder().decode(encoded.trim())

    /**
     * Derives a symmetric 256-bit AES key from ECDH shared secret and sorted peer IDs.
     * Both endpoints independently derive the exact same key regardless of who initiated.
     */
    fun deriveSharedAesKey(
        localPrivateKey: PrivateKey,
        remotePublicKeyEncoded: String,
        peerIdA: String,
        peerIdB: String
    ): SecretKey {
        val remotePubBytes = decodePublicKeyBytes(remotePublicKeyEncoded)
        val remotePubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(remotePubBytes))

        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(localPrivateKey)
        agreement.doPhase(remotePubKey, true)
        val rawSecret = agreement.generateSecret()

        val (first, second) = if (peerIdA <= peerIdB) peerIdA to peerIdB else peerIdB to peerIdA
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("CW-PEER-E2E-V1:".toByteArray(Charsets.UTF_8))
        digest.update(first.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(second.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(rawSecret)
        val keyBytes = digest.digest()
        return SecretKeySpec(keyBytes, "AES")
    }

    fun encrypt(key: SecretKey, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(iv.size + ciphertext.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
        }
    }

    fun decrypt(key: SecretKey, packet: ByteArray, aad: ByteArray): ByteArray {
        require(packet.size > GCM_IV_BYTES + (GCM_TAG_BITS / 8)) { "Encrypted packet too short" }
        val iv = packet.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = packet.copyOfRange(GCM_IV_BYTES, packet.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    fun randomNonceHex(bytes: Int = 8): String {
        val buf = ByteArray(bytes)
        secureRandom.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }
}
