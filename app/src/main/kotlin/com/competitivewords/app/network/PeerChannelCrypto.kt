package com.competitivewords.app.network

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.hexToBytes
import com.competitivewords.core.crypto.toHex
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM / Android API 26+ end-to-end encryption helper for peer transport channels.
 * Uses ephemeral ECDH (secp256r1 / P-256) key agreement + AES-256-GCM authenticated encryption,
 * optional Ed25519-signed key-exchange binding to prevent relay/LAN MITM, and 6-digit Short
 * Authentication Strings (SAS) for human verification.
 */
internal object PeerChannelCrypto {
    private const val CURVE_NAME = "secp256r1"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val MIN_PUB_KEY_BYTES = 32
    private const val MAX_PUB_KEY_BYTES = 256
    private val HEX_64_REGEX = Regex("^[0-9a-fA-F]{64}$")

    private val secureRandom = SecureRandom()

    fun generateEphemeralKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE_NAME), secureRandom)
        return generator.generateKeyPair()
    }

    fun encodePublicKey(keyPair: KeyPair): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(keyPair.public.encoded)

    fun decodePublicKeyBytes(encoded: String): ByteArray {
        val trimmed = encoded.trim()
        require(trimmed.length in 16..512) { "Invalid encoded public key length" }
        return Base64.getUrlDecoder().decode(trimmed)
    }

    fun isValidEd25519Hex(hex: String): Boolean = HEX_64_REGEX.matches(hex.trim())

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
        require(remotePubBytes.size in MIN_PUB_KEY_BYTES..MAX_PUB_KEY_BYTES) {
            "Unexpected ECDH public key size: ${remotePubBytes.size}"
        }
        val remotePubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(remotePubBytes))
        require(remotePubKey is ECPublicKey) { "Remote key is not an EC public key" }
        require(remotePubKey.w != ECPoint.POINT_INFINITY) { "Remote EC public key is point at infinity" }
        if (localPrivateKey is ECPrivateKey) {
            require(
                remotePubKey.params.curve == localPrivateKey.params.curve &&
                    remotePubKey.params.order == localPrivateKey.params.order &&
                    remotePubKey.params.cofactor == localPrivateKey.params.cofactor
            ) { "Remote EC public key does not match expected P-256 curve parameters" }
        }

        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(localPrivateKey)
        agreement.doPhase(remotePubKey, true)
        val rawSecret = agreement.generateSecret()
        var keyBytes: ByteArray? = null
        try {
            require(rawSecret.any { it.toInt() != 0 }) { "Degenerate all-zero ECDH shared secret" }
            val (first, second) = if (peerIdA <= peerIdB) peerIdA to peerIdB else peerIdB to peerIdA
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update("CW-PEER-E2E-V1:".toByteArray(Charsets.UTF_8))
            digest.update(first.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(second.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(rawSecret)
            keyBytes = digest.digest()
            return SecretKeySpec(keyBytes, "AES")
        } finally {
            rawSecret.fill(0)
            keyBytes?.fill(0)
        }
    }

    /**
     * Signs an ephemeral ECDH public key bound to the local and remote peer IDs using the
     * sender's long-term Ed25519 identity key. Prevents a relay or LAN MITM from substituting keys.
     */
    fun signKeyExchange(
        localPrivateKeyHex: String,
        localPeerId: String,
        remotePeerId: String,
        ephemeralPubKeyEncoded: String
    ): String {
        val payload = "CW-KX-V1|$localPeerId|$remotePeerId|$ephemeralPubKeyEncoded".toByteArray(Charsets.UTF_8)
        val privBytes = localPrivateKeyHex.trim().hexToBytes()
        return try {
            Ed25519.sign(payload, privBytes).toHex()
        } finally {
            privBytes.fill(0)
        }
    }

    /**
     * Verifies an Ed25519-signed ECDH key exchange message from [remotePeerId].
     */
    fun verifyKeyExchange(
        remotePeerIdPublicKeyHex: String,
        remotePeerId: String,
        localPeerId: String,
        remoteEphemeralPubKeyEncoded: String,
        signatureHex: String
    ): Boolean {
        if (!isValidEd25519Hex(remotePeerIdPublicKeyHex)) return false
        if (signatureHex.trim().length != 128) return false
        val payload = "CW-KX-V1|$remotePeerId|$localPeerId|$remoteEphemeralPubKeyEncoded".toByteArray(Charsets.UTF_8)
        return runCatching {
            Ed25519.verify(
                message = payload,
                signature = signatureHex.trim().hexToBytes(),
                publicKey = remotePeerIdPublicKeyHex.trim().hexToBytes()
            )
        }.getOrDefault(false)
    }

    /**
     * Computes a symmetric 6-digit Short Authentication String (SAS) formatted as "XXX XXX"
     * from both peers' ephemeral ECDH public keys and IDs so players can verbally confirm
     * no MITM substituted keys.
     */
    fun computeSafetyCode(
        localPubKeyEncoded: String,
        remotePubKeyEncoded: String,
        peerIdA: String,
        peerIdB: String
    ): String {
        val (firstId, firstPub, secondId, secondPub) = if (peerIdA <= peerIdB) {
            listOf(peerIdA, localPubKeyEncoded, peerIdB, remotePubKeyEncoded)
        } else {
            listOf(peerIdB, remotePubKeyEncoded, peerIdA, localPubKeyEncoded)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("CW-SAS-V1:".toByteArray(Charsets.UTF_8))
        digest.update(firstId.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(firstPub.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(secondId.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(secondPub.toByteArray(Charsets.UTF_8))
        val hash = digest.digest()
        val num = (((hash[0].toInt() and 0x7F) shl 24) or
            ((hash[1].toInt() and 0xFF) shl 16) or
            ((hash[2].toInt() and 0xFF) shl 8) or
            (hash[3].toInt() and 0xFF)) % 1_000_000
        val padded = num.toString().padStart(6, '0')
        return "${padded.substring(0, 3)} ${padded.substring(3, 6)}"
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
        require(packet.size >= GCM_IV_BYTES + (GCM_TAG_BITS / 8)) { "Encrypted packet too short" }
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
