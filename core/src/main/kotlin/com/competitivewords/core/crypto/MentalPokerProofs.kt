package com.competitivewords.core.crypto

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Non-interactive zero-knowledge proofs that a Mental Poker deck transition keeps the tile bag intact.
 *
 * Two kinds of transition happen while the bag is built and when tiles are swapped:
 *  - **Shuffle** ([ShuffleProof]): `output[i] = input[pi(i)]^d` for a secret permutation `pi` and a
 *    secret exponent `d` shared by every element. The proof is the permutation-commitment shuffle
 *    argument of Terelius and Wikström ("Proofs of Restricted Shuffles", 2010), specialised to a
 *    common exponent instead of re-encryption, made non-interactive with Fiat-Shamir.
 *  - **Per-slot re-key** ([SlotKeyProof]): `output[j] = input[j]^(e_j)` with a secret exponent per
 *    slot. One Schnorr proof of knowledge per slot (batched under one challenge) shows each output is
 *    a power of its own input. Nobody knows discrete logarithms between different tiles' elements, so
 *    no slot can be swapped for a copy of another.
 *
 * Together these let every peer check every step, so no peer can add, drop or duplicate tiles.
 * Everything works in the prime-order subgroup QR_p of [MentalPokerGroup].
 */
object MentalPokerProofs {

    private val P get() = MentalPokerGroup.P
    private val Q get() = MentalPokerGroup.Q

    /** Bits in each Fiat-Shamir challenge, and the statistical hiding margin of the integer responses. */
    private const val CHALLENGE_BITS = 128
    private const val STAT_BITS = 80
    /** Bits of the secret randomizers r_j, r̂_i (same short-exponent setting as the deck keys). */
    private const val RANDOMIZER_BITS = 256
    private const val K_PRIME_BITS = CHALLENGE_BITS + CHALLENGE_BITS + STAT_BITS
    private const val K_HAT_BITS = RANDOMIZER_BITS + CHALLENGE_BITS + STAT_BITS
    private const val ELEMENT_BYTES = 128
    private const val PROOF_VERSION = 1

    // ---- Independent generators (nobody knows a discrete log between any two) ----

    private val generatorCache = HashMap<String, BigInteger>()

    private fun hashToGroup(label: String): BigInteger = synchronized(generatorCache) {
        generatorCache.getOrPut(label) {
            var counter = 0
            while (true) {
                val digest = MessageDigest.getInstance("SHA-512")
                    .digest("CW-PROOF-GEN-v1:$label:$counter".toByteArray(Charsets.UTF_8))
                val x = BigInteger(1, digest).mod(P)
                val sq = x.multiply(x).mod(P)
                if (sq > BigInteger.ONE && sq < P.subtract(BigInteger.ONE)) return@getOrPut sq
                counter++
            }
            @Suppress("UNREACHABLE_CODE")
            BigInteger.ONE
        }
    }

    private val g: BigInteger get() = hashToGroup("g")
    private val h0: BigInteger get() = hashToGroup("h0")
    private fun h(i: Int): BigInteger = hashToGroup("h:$i")

    // ---- Shuffle ----

    class ShuffleProof internal constructor(
        internal val c: List<BigInteger>,
        internal val cHat: List<BigInteger>,
        internal val v: BigInteger,
        internal val k1: BigInteger,
        internal val k2: BigInteger,
        internal val k3: BigInteger,
        internal val k4: BigInteger,
        internal val kPrime: List<BigInteger>,
        internal val kHat: List<BigInteger>
    ) {
        fun encode(): String = encodeProof { out ->
            out.writeByte(1)
            writeInt(out, c.size)
            c.forEach { writeElement(out, it) }
            cHat.forEach { writeElement(out, it) }
            for (x in listOf(v, k1, k2, k3, k4)) writeNumber(out, x)
            kPrime.forEach { writeNumber(out, it) }
            kHat.forEach { writeNumber(out, it) }
        }

        companion object {
            fun decode(encoded: String, expectedSize: Int): ShuffleProof? = decodeProof(encoded) { inp ->
                if (inp.readUnsignedByte() != 1) return@decodeProof null
                val n = inp.readInt()
                if (n != expectedSize || n <= 0) return@decodeProof null
                val c = List(n) { readElement(inp) }
                val cHat = List(n) { readElement(inp) }
                val (v, k1, k2, k3, k4) = List(5) { readNumber(inp) }
                val kPrime = List(n) { readNumber(inp) }
                val kHat = List(n) { readNumber(inp) }
                ShuffleProof(c, cHat, v, k1, k2, k3, k4, kPrime, kHat)
            }
        }
    }

    /**
     * Proves `output[i] = input[permutation[i]]^exponent`. [context] binds the proof to one step of one
     * match (match ID, phase, step, prover), so it can't be replayed elsewhere.
     */
    fun proveShuffle(
        context: String,
        input: List<BigInteger>,
        output: List<BigInteger>,
        permutation: IntArray,
        exponent: BigInteger,
        rng: SecureRandom = SecureRandom()
    ): ShuffleProof {
        val n = input.size
        require(output.size == n && permutation.size == n) { "Shuffle proof size mismatch" }
        val inverse = IntArray(n).also { inv -> permutation.forEachIndexed { i, j -> inv[j] = i } }

        // Permutation commitment: c_j = g^{r_j} h_{pi^-1(j)}
        val r = List(n) { BigInteger(RANDOMIZER_BITS, rng) }
        val c = List(n) { j -> g.modPow(r[j], P).multiply(h(inverse[j])).mod(P) }

        val e = challengeVector(context, input, output, c)
        val ePrime = List(n) { i -> e[permutation[i]] }

        // Product chain over e': ĉ_i = g^{r̂_i} ĉ_{i-1}^{e'_i}
        val rHat = List(n) { BigInteger(RANDOMIZER_BITS, rng) }
        val cHat = ArrayList<BigInteger>(n)
        var prev = h0
        var bigRHat = BigInteger.ZERO
        for (i in 0 until n) {
            val next = g.modPow(rHat[i], P).multiply(prev.modPow(ePrime[i], P)).mod(P)
            cHat.add(next)
            bigRHat = rHat[i].add(ePrime[i].multiply(bigRHat)).mod(Q)
            prev = next
        }
        val rBar = r.fold(BigInteger.ZERO) { acc, x -> acc.add(x) }.mod(Q)
        val rTilde = r.indices.fold(BigInteger.ZERO) { acc, j -> acc.add(r[j].multiply(e[j])) }.mod(Q)
        val a = multiExp(input, e)

        val w1 = randomModQ(rng)
        val w2 = randomModQ(rng)
        val w3 = randomModQ(rng)
        val w4 = randomModQ(rng)
        val wPrime = List(n) { BigInteger(K_PRIME_BITS, rng) }
        val wHat = List(n) { BigInteger(K_HAT_BITS, rng) }
        val t1 = g.modPow(w1, P)
        val t2 = g.modPow(w2, P)
        val t3 = g.modPow(w3, P).multiply(multiExp(List(n) { h(it) }, wPrime)).mod(P)
        val t4 = multiExp(output, wPrime).multiply(a.modPow(w4, P).modInverse(P)).mod(P)
        val tHat = List(n) { i ->
            val base = if (i == 0) h0 else cHat[i - 1]
            g.modPow(wHat[i], P).multiply(base.modPow(wPrime[i], P)).mod(P)
        }
        val v = finalChallenge(context, input, output, c, cHat, listOf(t1, t2, t3, t4), tHat)

        return ShuffleProof(
            c = c,
            cHat = cHat,
            v = v,
            k1 = w1.add(v.multiply(rBar)).mod(Q),
            k2 = w2.add(v.multiply(bigRHat)).mod(Q),
            k3 = w3.add(v.multiply(rTilde)).mod(Q),
            k4 = w4.add(v.multiply(exponent)).mod(Q),
            kPrime = List(n) { wPrime[it].add(v.multiply(ePrime[it])) },
            kHat = List(n) { wHat[it].add(v.multiply(rHat[it])) }
        )
    }

    /** True when [proof] shows [output] is [input] permuted and raised to one common secret exponent. */
    fun verifyShuffle(context: String, input: List<BigInteger>, output: List<BigInteger>, proof: ShuffleProof): Boolean =
        runCatching {
            val n = input.size
            if (n == 0 || output.size != n || proof.c.size != n || proof.cHat.size != n ||
                proof.kPrime.size != n || proof.kHat.size != n
            ) return false
            for (x in input + output + proof.c + proof.cHat) if (!isGroupElement(x)) return false
            if (proof.v.signum() < 0 || proof.v.bitLength() > CHALLENGE_BITS) return false
            for (k in listOf(proof.k1, proof.k2, proof.k3, proof.k4)) if (k.signum() < 0 || k >= Q) return false
            if (proof.kPrime.any { it.signum() < 0 || it.bitLength() > K_PRIME_BITS + 1 }) return false
            if (proof.kHat.any { it.signum() < 0 || it.bitLength() > K_HAT_BITS + 1 }) return false

            val e = challengeVector(context, input, output, proof.c)
            val v = proof.v
            val prodE = e.fold(BigInteger.ONE) { acc, x -> acc.multiply(x).mod(Q) }
            val a = multiExp(input, e)

            val prodC = proof.c.fold(BigInteger.ONE) { acc, x -> acc.multiply(x).mod(P) }
            val prodH = (0 until n).fold(BigInteger.ONE) { acc, i -> acc.multiply(h(i)).mod(P) }
            val u1 = prodC.multiply(prodH.modInverse(P)).mod(P)
            val u2 = proof.cHat.last().multiply(h0.modPow(prodE, P).modInverse(P)).mod(P)
            val u3 = multiExp(proof.c, e)

            val t1 = g.modPow(proof.k1, P).multiply(u1.modPow(v, P).modInverse(P)).mod(P)
            val t2 = g.modPow(proof.k2, P).multiply(u2.modPow(v, P).modInverse(P)).mod(P)
            val t3 = g.modPow(proof.k3, P).multiply(multiExp(List(n) { h(it) }, proof.kPrime))
                .multiply(u3.modPow(v, P).modInverse(P)).mod(P)
            val t4 = multiExp(output, proof.kPrime).multiply(a.modPow(proof.k4, P).modInverse(P)).mod(P)
            val cHatPowV = List(n) { i -> proof.cHat[i].modPow(v, P) }
            val cHatPowVInv = batchModInverse(cHatPowV, P)
            val tHat = List(n) { i ->
                val base = if (i == 0) h0 else proof.cHat[i - 1]
                g.modPow(proof.kHat[i], P).multiply(base.modPow(proof.kPrime[i], P))
                    .multiply(cHatPowVInv[i]).mod(P)
            }
            v == finalChallenge(context, input, output, proof.c, proof.cHat, listOf(t1, t2, t3, t4), tHat)
        }.getOrDefault(false)

    // ---- Per-slot re-key ----

    class SlotKeyProof internal constructor(
        internal val v: BigInteger,
        internal val k: List<BigInteger>
    ) {
        fun encode(): String = encodeProof { out ->
            out.writeByte(2)
            writeInt(out, k.size)
            writeNumber(out, v)
            k.forEach { writeNumber(out, it) }
        }

        companion object {
            fun decode(encoded: String, expectedSize: Int): SlotKeyProof? = decodeProof(encoded) { inp ->
                if (inp.readUnsignedByte() != 2) return@decodeProof null
                val n = inp.readInt()
                if (n != expectedSize || n <= 0) return@decodeProof null
                val v = readNumber(inp)
                SlotKeyProof(v, List(n) { readNumber(inp) })
            }
        }
    }

    /** Proves `output[j] = input[j]^exponents[j]` for every slot j. */
    fun proveSlotKeys(
        context: String,
        input: List<BigInteger>,
        output: List<BigInteger>,
        exponents: List<BigInteger>,
        rng: SecureRandom = SecureRandom()
    ): SlotKeyProof {
        val n = input.size
        require(output.size == n && exponents.size == n) { "Slot key proof size mismatch" }
        val w = List(n) { randomModQ(rng) }
        val t = List(n) { input[it].modPow(w[it], P) }
        val v = slotChallenge(context, input, output, t)
        return SlotKeyProof(v, List(n) { w[it].add(v.multiply(exponents[it])).mod(Q) })
    }

    /** True when [proof] shows each output slot is a power of the same input slot. */
    fun verifySlotKeys(context: String, input: List<BigInteger>, output: List<BigInteger>, proof: SlotKeyProof): Boolean =
        runCatching {
            val n = input.size
            if (n == 0 || output.size != n || proof.k.size != n) return false
            for (x in input + output) if (!isGroupElement(x)) return false
            if (proof.v.signum() < 0 || proof.v.bitLength() > CHALLENGE_BITS) return false
            if (proof.k.any { it.signum() < 0 || it >= Q }) return false
            val outPowV = List(n) { output[it].modPow(proof.v, P) }
            val outPowVInv = batchModInverse(outPowV, P)
            val t = List(n) {
                input[it].modPow(proof.k[it], P).multiply(outPowVInv[it]).mod(P)
            }
            proof.v == slotChallenge(context, input, output, t)
        }.getOrDefault(false)

    // ---- Group membership without a full exponentiation ----

    /**
     * True for x in QR_p, the order-Q subgroup (excluding 1 and p-1, as the deck code requires).
     * p is a safe prime, so membership is the Legendre symbol (x/p) = 1, computed with the Jacobi
     * algorithm instead of a 1024-bit exponentiation.
     */
    fun isGroupElement(x: BigInteger): Boolean {
        if (x < BigInteger.TWO || x >= P.subtract(BigInteger.ONE)) return false
        return jacobi(x, P) == 1
    }

    internal fun jacobi(aIn: BigInteger, nIn: BigInteger): Int {
        var a = aIn.mod(nIn)
        var n = nIn
        var result = 1
        while (a.signum() != 0) {
            val tz = a.lowestSetBit
            if (tz > 0) {
                a = a.shiftRight(tz)
                val nMod8 = n.toInt() and 7
                if ((tz and 1) == 1 && (nMod8 == 3 || nMod8 == 5)) result = -result
            }
            val t = a
            a = n
            n = t
            if ((a.toInt() and 3) == 3 && (n.toInt() and 3) == 3) result = -result
            a = a.mod(n)
        }
        return if (n == BigInteger.ONE) result else 0
    }

    // ---- Helpers ----

    /**
     * Montgomery's batch inversion: computes `values[i].modInverse(mod)` for every element using a
     * single modular inversion and 3(n - 1) modular multiplications.
     */
    private fun batchModInverse(values: List<BigInteger>, mod: BigInteger): List<BigInteger> {
        val n = values.size
        if (n == 0) return emptyList()
        if (n == 1) return listOf(values[0].modInverse(mod))
        val prefix = arrayOfNulls<BigInteger>(n)
        prefix[0] = values[0]
        for (i in 1 until n) {
            prefix[i] = prefix[i - 1]!!.multiply(values[i]).mod(mod)
        }
        var invAcc = prefix[n - 1]!!.modInverse(mod)
        val out = arrayOfNulls<BigInteger>(n)
        for (i in n - 1 downTo 1) {
            out[i] = invAcc.multiply(prefix[i - 1]!!).mod(mod)
            invAcc = invAcc.multiply(values[i]).mod(mod)
        }
        out[0] = invAcc
        return out.map { it!! }
    }

    private fun randomModQ(rng: SecureRandom): BigInteger {
        while (true) {
            val x = BigInteger(Q.bitLength(), rng)
            if (x < Q) return x
        }
    }

    private fun multiExp(bases: List<BigInteger>, exponents: List<BigInteger>): BigInteger {
        var acc = BigInteger.ONE
        for (i in bases.indices) acc = acc.multiply(bases[i].modPow(exponents[i], P)).mod(P)
        return acc
    }

    private fun digestOf(tag: String, context: String, vararg lists: List<BigInteger>): MessageDigest {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("$tag\u0000".toByteArray(Charsets.UTF_8))
        val ctx = context.toByteArray(Charsets.UTF_8)
        md.update(intBytes(ctx.size))
        md.update(ctx)
        for (list in lists) {
            md.update(intBytes(list.size))
            for (x in list) md.update(fixedBytes(x))
        }
        return md
    }

    /** Expands a seed into [count] challenges of [CHALLENGE_BITS] bits, each non-zero. */
    private fun expand(seed: ByteArray, count: Int): List<BigInteger> = List(count) { i ->
        var ctr = 0
        while (true) {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(seed)
            md.update(intBytes(i))
            md.update(intBytes(ctr++))
            val x = BigInteger(1, md.digest().copyOf(CHALLENGE_BITS / 8))
            if (x.signum() > 0) return@List x
        }
        @Suppress("UNREACHABLE_CODE")
        BigInteger.ONE
    }

    private fun challengeVector(context: String, input: List<BigInteger>, output: List<BigInteger>, c: List<BigInteger>): List<BigInteger> =
        expand(digestOf("CW-SHUFFLE-E-v1", context, input, output, c).digest(), input.size)

    private fun finalChallenge(
        context: String,
        input: List<BigInteger>,
        output: List<BigInteger>,
        c: List<BigInteger>,
        cHat: List<BigInteger>,
        t: List<BigInteger>,
        tHat: List<BigInteger>
    ): BigInteger = expand(digestOf("CW-SHUFFLE-V-v1", context, input, output, c, cHat, t, tHat).digest(), 1)[0]

    private fun slotChallenge(context: String, input: List<BigInteger>, output: List<BigInteger>, t: List<BigInteger>): BigInteger =
        expand(digestOf("CW-SLOTKEY-V-v1", context, input, output, t).digest(), 1)[0]

    private fun intBytes(x: Int): ByteArray = byteArrayOf((x ushr 24).toByte(), (x ushr 16).toByte(), (x ushr 8).toByte(), x.toByte())

    private fun fixedBytes(x: BigInteger): ByteArray {
        val raw = x.toByteArray()
        val out = ByteArray(ELEMENT_BYTES)
        val src = if (raw.size > ELEMENT_BYTES) raw.copyOfRange(raw.size - ELEMENT_BYTES, raw.size) else raw
        System.arraycopy(src, 0, out, ELEMENT_BYTES - src.size, src.size)
        return out
    }

    // ---- Binary encoding ----

    private const val MAX_PROOF_BYTES = 8 * 1024 * 1024

    private inline fun encodeProof(write: (DataOutputStream) -> Unit): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(PROOF_VERSION)
            write(out)
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray())
    }

    private inline fun <T> decodeProof(encoded: String, read: (DataInputStream) -> T?): T? = runCatching {
        if (encoded.length > MAX_PROOF_BYTES * 4 / 3 + 4) return null
        val bytes = Base64.getDecoder().decode(encoded)
        DataInputStream(bytes.inputStream()).use { inp ->
            if (inp.readUnsignedByte() != PROOF_VERSION) return null
            val value = read(inp) ?: return null
            if (inp.read() != -1) return null // trailing bytes
            value
        }
    }.getOrNull()

    private fun writeInt(out: DataOutputStream, x: Int) = out.writeInt(x)
    private fun writeElement(out: DataOutputStream, x: BigInteger) = out.write(fixedBytes(x))
    private fun readElement(inp: DataInputStream): BigInteger {
        val b = ByteArray(ELEMENT_BYTES)
        inp.readFully(b)
        return BigInteger(1, b)
    }

    private fun writeNumber(out: DataOutputStream, x: BigInteger) {
        val b = x.toByteArray()
        out.writeShort(b.size)
        out.write(b)
    }

    private fun readNumber(inp: DataInputStream): BigInteger {
        val len = inp.readUnsignedShort()
        require(len in 1..ELEMENT_BYTES + 1) { "number too long" }
        val b = ByteArray(len)
        inp.readFully(b)
        return BigInteger(b)
    }
}
