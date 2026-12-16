package com.competitivewords.core.crypto

import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Builds a self-signed X.509 v3 certificate with an ECDSA P-256 key, using only the JDK (no
 * certificate library ships on every Android version). The Local Web Host serves HTTPS with it.
 *
 * No browser trusts it, so a guest's browser warns once. What it gives is encryption, and a
 * fingerprint the host shows on screen so guests can check they reached the host's phone.
 */
object SelfSignedCertificate {

    class Generated(
        /** The private key, PKCS#8 DER. */
        val privateKeyPkcs8: ByteArray,
        /** The certificate, DER. */
        val certificateDer: ByteArray
    )

    fun generate(
        commonName: String,
        validDays: Long = 3650,
        nowMs: Long = System.currentTimeMillis(),
        random: SecureRandom = SecureRandom()
    ): Generated {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), random)
        val keyPair = kpg.generateKeyPair()

        val serial = ByteArray(16).also { random.nextBytes(it) }
        serial[0] = (serial[0].toInt() and 0x7F or 0x01).toByte() // positive and non-zero
        // Back-date a day so a guest device with a slightly slow clock still accepts it.
        val notBefore = Instant.ofEpochMilli(nowMs).minusSeconds(24 * 60 * 60)
        val notAfter = Instant.ofEpochMilli(nowMs).plusSeconds(validDays * 24 * 60 * 60)
        val name = name(commonName)

        val tbs = seq(
            explicit(0, integer(byteArrayOf(2))), // v3
            integer(serial),
            ECDSA_WITH_SHA256,
            name,
            seq(time(notBefore), time(notAfter)),
            name,
            keyPair.public.encoded, // SubjectPublicKeyInfo, DER
            explicit(
                3,
                seq(
                    // basicConstraints, critical: not a CA
                    seq(oid(OID_BASIC_CONSTRAINTS), BOOLEAN_TRUE, octetString(seq())),
                    // keyUsage, critical: digitalSignature
                    seq(oid(OID_KEY_USAGE), BOOLEAN_TRUE, octetString(bitString(byteArrayOf(0x80.toByte()), unusedBits = 7))),
                    // extKeyUsage: serverAuth
                    seq(oid(OID_EXT_KEY_USAGE), octetString(seq(oid(OID_SERVER_AUTH))))
                )
            )
        )
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private, random)
        signer.update(tbs)
        val signature = signer.sign() // DER-encoded (r, s)
        val certificate = seq(tbs, ECDSA_WITH_SHA256, bitString(signature, unusedBits = 0))
        return Generated(privateKeyPkcs8 = keyPair.private.encoded, certificateDer = certificate)
    }

    /** SHA-256 of the certificate, as browsers show it: upper-case hex pairs joined by colons. */
    fun sha256Fingerprint(certificateDer: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(certificateDer)
            .joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

    // ---- Minimal DER ----

    private const val OID_BASIC_CONSTRAINTS = "2.5.29.19"
    private const val OID_KEY_USAGE = "2.5.29.15"
    private const val OID_EXT_KEY_USAGE = "2.5.29.37"
    private const val OID_SERVER_AUTH = "1.3.6.1.5.5.7.3.1"
    private const val OID_COMMON_NAME = "2.5.4.3"
    private val ECDSA_WITH_SHA256 = seq(oid("1.2.840.10045.4.3.2"))
    private val BOOLEAN_TRUE = byteArrayOf(0x01, 0x01, 0xFF.toByte())

    private fun name(commonName: String): ByteArray =
        seq(set(seq(oid(OID_COMMON_NAME), tlv(0x0C, commonName.toByteArray(Charsets.UTF_8)))))

    private fun time(instant: Instant): ByteArray {
        val utc = instant.atOffset(ZoneOffset.UTC)
        // RFC 5280: UTCTime through 2049, GeneralizedTime from 2050.
        return if (utc.year < 2050) {
            tlv(0x17, DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").format(utc).toByteArray(Charsets.US_ASCII))
        } else {
            tlv(0x18, DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").format(utc).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun integer(magnitude: ByteArray): ByteArray {
        var start = 0
        while (start < magnitude.size - 1 && magnitude[start] == 0.toByte()) start++
        val trimmed = magnitude.copyOfRange(start, magnitude.size)
        val body = if (trimmed[0].toInt() and 0x80 != 0) byteArrayOf(0) + trimmed else trimmed
        return tlv(0x02, body)
    }

    private fun oid(dotted: String): ByteArray {
        val parts = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (p in parts.drop(2)) {
            val groups = ArrayList<Int>()
            var v = p
            do {
                groups.add((v and 0x7F).toInt())
                v = v shr 7
            } while (v > 0)
            for (i in groups.indices.reversed()) out.write(if (i > 0) groups[i] or 0x80 else groups[i])
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun bitString(bytes: ByteArray, unusedBits: Int): ByteArray = tlv(0x03, byteArrayOf(unusedBits.toByte()) + bytes)
    private fun octetString(bytes: ByteArray): ByteArray = tlv(0x04, bytes)
    private fun seq(vararg parts: ByteArray): ByteArray = tlv(0x30, concat(parts))
    private fun set(vararg parts: ByteArray): ByteArray = tlv(0x31, concat(parts))
    private fun explicit(tag: Int, inner: ByteArray): ByteArray = tlv(0xA0 or tag, inner)

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    private fun tlv(tag: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = body.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> { out.write(0x81); out.write(len) }
            len <= 0xFFFF -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            else -> { out.write(0x83); out.write(len shr 16); out.write((len shr 8) and 0xFF); out.write(len and 0xFF) }
        }
        out.write(body)
        return out.toByteArray()
    }
}
