package com.competitivewords.core.crypto

import com.competitivewords.core.model.PlayerProfile
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin RFC 8032 Ed25519 implementation.
 * Works identically on Android API 26+ and JVM without external native libraries.
 */
object Ed25519 {
    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L = BigInteger.ONE.shiftLeft(252).add(BigInteger("27742317777372353535851937790883648493"))
    private val D = BigInteger("-121665").multiply(BigInteger("121666").modInverse(P)).mod(P)
    private val I = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    private data class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private val NEUTRAL = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    private val BASE: Point by lazy {
        val gy = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
        val gx = recoverX(gy, sign = 0)!!
        Point(gx, gy, BigInteger.ONE, gx.multiply(gy).mod(P))
    }

    private val rng = SecureRandom()

    data class KeyPairBytes(val privateSeed: ByteArray, val publicKey: ByteArray)

    fun generateKeyPair(random: SecureRandom = rng): KeyPairBytes {
        val seed = ByteArray(32)
        random.nextBytes(seed)
        return KeyPairBytes(seed, derivePublicKey(seed))
    }

    fun createProfile(displayName: String, avatarColorHex: Long = 0xFF2E7D32L): PlayerProfile {
        val kp = generateKeyPair()
        return PlayerProfile(
            displayName = displayName,
            avatarColorHex = avatarColorHex,
            publicKeyHex = kp.publicKey.toHex(),
            privateKeyHex = kp.privateSeed.toHex()
        )
    }

    fun derivePublicKey(privateSeed: ByteArray): ByteArray {
        require(privateSeed.size == 32) { "Ed25519 private seed must be 32 bytes" }
        val h = sha512(privateSeed)
        return try {
            val a = clampScalar(h.copyOfRange(0, 32))
            encodePoint(scalarMult(BASE, a))
        } finally {
            h.fill(0)
        }
    }

    fun sign(message: ByteArray, privateSeed: ByteArray): ByteArray {
        require(privateSeed.size == 32) { "Ed25519 private seed must be 32 bytes" }
        val h = sha512(privateSeed)
        var prefix: ByteArray? = null
        var rHash: ByteArray? = null
        return try {
            val a = clampScalar(h.copyOfRange(0, 32))
            prefix = h.copyOfRange(32, 64)
            val publicKey = encodePoint(scalarMult(BASE, a))

            rHash = sha512(prefix + message)
            val r = decodeLittleEndian(rHash).mod(L)
            val rPoint = encodePoint(scalarMult(BASE, r))

            val kHash = sha512(rPoint + publicKey + message)
            val k = decodeLittleEndian(kHash).mod(L)
            val s = r.add(k.multiply(a)).mod(L)

            rPoint + encodeLittleEndian32(s)
        } finally {
            h.fill(0)
            prefix?.fill(0)
            rHash?.fill(0)
        }
    }

    fun verify(message: ByteArray, signature: ByteArray, publicKey: ByteArray): Boolean {
        if (signature.size != 64 || publicKey.size != 32) return false
        val aPoint = decodePoint(publicKey) ?: return false
        // Reject small-order / identity public keys (order 1, 2, 4, or 8 torsion points)
        if (pointsEqual(scalarMult(aPoint, BigInteger.valueOf(8)), NEUTRAL)) return false
        val rBytes = signature.copyOfRange(0, 32)
        val sBytes = signature.copyOfRange(32, 64)
        val rPoint = decodePoint(rBytes) ?: return false
        val s = decodeLittleEndian(sBytes)
        if (s >= L || s < BigInteger.ZERO) return false

        val kHash = sha512(rBytes + publicKey + message)
        val k = decodeLittleEndian(kHash).mod(L)

        val lhs = scalarMult(BASE, s)
        val rhs = pointAdd(rPoint, scalarMult(aPoint, k))
        return pointsEqual(lhs, rhs)
    }

    private fun clampScalar(bytes: ByteArray): BigInteger {
        val clamped = bytes.copyOf()
        clamped[0] = (clamped[0].toInt() and 248).toByte()
        clamped[31] = ((clamped[31].toInt() and 127) or 64).toByte()
        return decodeLittleEndian(clamped)
    }

    private fun pointAdd(p1: Point, p2: Point): Point {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = BigInteger.valueOf(2L).multiply(p1.t).multiply(p2.t).multiply(D).mod(P)
        val d = BigInteger.valueOf(2L).multiply(p1.z).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        val x3 = e.multiply(f).mod(P)
        val y3 = g.multiply(h).mod(P)
        val t3 = e.multiply(h).mod(P)
        val z3 = f.multiply(g).mod(P)
        return Point(x3, y3, z3, t3)
    }

    private fun scalarMult(point: Point, scalar: BigInteger): Point {
        var result = NEUTRAL
        var addend = point
        var k = scalar
        while (k > BigInteger.ZERO) {
            if (k.testBit(0)) {
                result = pointAdd(result, addend)
            }
            addend = pointAdd(addend, addend)
            k = k.shiftRight(1)
        }
        return result
    }

    private fun pointsEqual(p1: Point, p2: Point): Boolean {
        val xEq = p1.x.multiply(p2.z).subtract(p2.x.multiply(p1.z)).mod(P) == BigInteger.ZERO
        val yEq = p1.y.multiply(p2.z).subtract(p2.y.multiply(p1.z)).mod(P) == BigInteger.ZERO
        return xEq && yEq
    }

    private fun encodePoint(point: Point): ByteArray {
        val zInv = point.z.modInverse(P)
        val x = point.x.multiply(zInv).mod(P)
        val y = point.y.multiply(zInv).mod(P)
        val out = encodeLittleEndian32(y)
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    private fun decodePoint(bytes: ByteArray): Point? {
        if (bytes.size != 32) return null
        val sign = (bytes[31].toInt() ushr 7) and 1
        val copy = bytes.copyOf()
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = decodeLittleEndian(copy)
        if (y >= P) return null
        val x = recoverX(y, sign) ?: return null
        return Point(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    private fun recoverX(y: BigInteger, sign: Int): BigInteger? {
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val x2 = u.multiply(v.modInverse(P)).mod(P)
        if (x2 == BigInteger.ZERO) {
            return if (sign == 1) null else BigInteger.ZERO
        }
        var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (x.multiply(x).subtract(x2).mod(P) != BigInteger.ZERO) {
            x = x.multiply(I).mod(P)
        }
        if (x.multiply(x).subtract(x2).mod(P) != BigInteger.ZERO) {
            return null
        }
        if ((if (x.testBit(0)) 1 else 0) != sign) {
            x = P.subtract(x)
        }
        return x
    }

    private fun sha512(input: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").digest(input)

    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        val reversed = ByteArray(bytes.size)
        for (i in bytes.indices) {
            reversed[bytes.size - 1 - i] = bytes[i]
        }
        return BigInteger(1, reversed)
    }

    private fun encodeLittleEndian32(value: BigInteger): ByteArray {
        val out = ByteArray(32)
        val big = value.toByteArray()
        var outIdx = 0
        for (i in big.size - 1 downTo 0) {
            if (outIdx >= 32) break
            out[outIdx++] = big[i]
        }
        return out
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "Hex string must have even length" }
    return ByteArray(length / 2) { i ->
        substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

fun hexToBytesOrNull(hex: String): ByteArray? =
    if (hex.length % 2 != 0) null else runCatching { hex.hexToBytes() }.getOrNull()
