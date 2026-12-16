package com.competitivewords.core

import com.competitivewords.core.crypto.MentalPokerGroup
import com.competitivewords.core.crypto.MentalPokerProofs
import java.math.BigInteger
import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MentalPokerProofsTest {
    private val rng = SecureRandom()
    private val p = MentalPokerGroup.P

    private fun deck(n: Int) = (0 until n).map { MentalPokerGroup.mapTileIdToGroupElement("m-proof", it) }

    private fun randomPermutation(n: Int): IntArray {
        val perm = IntArray(n) { it }
        for (i in n - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = perm[i]; perm[i] = perm[j]; perm[j] = t
        }
        return perm
    }

    private fun shuffle(input: List<BigInteger>, perm: IntArray, d: BigInteger) = List(input.size) { input[perm[it]].modPow(d, p) }

    @Test
    fun anHonestShuffleVerifiesAndSurvivesEncoding() {
        val input = deck(24)
        val perm = randomPermutation(input.size)
        val d = MentalPokerGroup.randomExponent(rng)
        val output = shuffle(input, perm, d)
        val proof = MentalPokerProofs.proveShuffle("ctx", input, output, perm, d, rng)
        assertTrue(MentalPokerProofs.verifyShuffle("ctx", input, output, proof))
        val decoded = MentalPokerProofs.ShuffleProof.decode(proof.encode(), input.size)
        assertNotNull(decoded)
        assertTrue(MentalPokerProofs.verifyShuffle("ctx", input, output, decoded!!))
        assertNull(MentalPokerProofs.ShuffleProof.decode(proof.encode(), input.size + 1))
    }

    @Test
    fun aShuffleProofIsBoundToItsContextAndDecks() {
        val input = deck(10)
        val perm = randomPermutation(10)
        val d = MentalPokerGroup.randomExponent(rng)
        val output = shuffle(input, perm, d)
        val proof = MentalPokerProofs.proveShuffle("match-a:step-1", input, output, perm, d, rng)
        assertFalse(MentalPokerProofs.verifyShuffle("match-a:step-2", input, output, proof))
        assertFalse(MentalPokerProofs.verifyShuffle("match-a:step-1", output, input, proof))
    }

    @Test
    fun aShuffleThatDuplicatesATileIsRejected() {
        val input = deck(12)
        val perm = randomPermutation(12)
        val d = MentalPokerGroup.randomExponent(rng)
        val honest = shuffle(input, perm, d)
        // Replace one tile with a second copy of another: same permutation and exponent otherwise.
        val cheat = honest.toMutableList().also { it[0] = it[1] }
        val proof = MentalPokerProofs.proveShuffle("ctx", input, cheat, perm, d, rng)
        assertFalse(MentalPokerProofs.verifyShuffle("ctx", input, cheat, proof))
        // Nor does the honest proof carry over to the tampered deck.
        val honestProof = MentalPokerProofs.proveShuffle("ctx", input, honest, perm, d, rng)
        assertFalse(MentalPokerProofs.verifyShuffle("ctx", input, cheat, honestProof))
    }

    @Test
    fun aShuffleThatSwapsInAnOutsideTileIsRejected() {
        val input = deck(8)
        val perm = randomPermutation(8)
        val d = MentalPokerGroup.randomExponent(rng)
        val outsider = MentalPokerGroup.mapTileIdToGroupElement("m-proof", 999).modPow(d, p)
        val cheat = shuffle(input, perm, d).toMutableList().also { it[3] = outsider }
        val proof = MentalPokerProofs.proveShuffle("ctx", input, cheat, perm, d, rng)
        assertFalse(MentalPokerProofs.verifyShuffle("ctx", input, cheat, proof))
    }

    @Test
    fun aShuffleWithTwoDifferentExponentsIsRejected() {
        val input = deck(6)
        val perm = randomPermutation(6)
        val d = MentalPokerGroup.randomExponent(rng)
        val cheat = shuffle(input, perm, d).toMutableList()
        cheat[2] = input[perm[2]].modPow(MentalPokerGroup.randomExponent(rng), p)
        val proof = MentalPokerProofs.proveShuffle("ctx", input, cheat, perm, d, rng)
        assertFalse(MentalPokerProofs.verifyShuffle("ctx", input, cheat, proof))
    }

    @Test
    fun honestSlotKeysVerifyAndForeignSlotsAreRejected() {
        val input = deck(9)
        val exps = List(9) { MentalPokerGroup.randomExponent(rng) }
        val output = List(9) { input[it].modPow(exps[it], p) }
        val proof = MentalPokerProofs.proveSlotKeys("ctx", input, output, exps, rng)
        assertTrue(MentalPokerProofs.verifySlotKeys("ctx", input, output, proof))
        val decoded = MentalPokerProofs.SlotKeyProof.decode(proof.encode(), 9)!!
        assertTrue(MentalPokerProofs.verifySlotKeys("ctx", input, output, decoded))
        assertFalse(MentalPokerProofs.verifySlotKeys("other", input, output, proof))

        // Slot 4 re-keyed from slot 5's tile instead of its own.
        val cheat = output.toMutableList().also { it[4] = input[5].modPow(exps[4], p) }
        val cheatProof = MentalPokerProofs.proveSlotKeys("ctx", input, cheat, exps, rng)
        assertFalse(MentalPokerProofs.verifySlotKeys("ctx", input, cheat, cheatProof))
        assertFalse(MentalPokerProofs.verifySlotKeys("ctx", input, cheat, proof))
    }

    @Test
    fun groupMembershipMatchesTheExponentTest() {
        repeat(200) {
            val x = BigInteger(1024, rng).mod(p)
            val slow = x >= BigInteger.TWO && x < p.subtract(BigInteger.ONE) && x.modPow(MentalPokerGroup.Q, p) == BigInteger.ONE
            assertEquals(slow, MentalPokerProofs.isGroupElement(x))
        }
        assertTrue(MentalPokerProofs.isGroupElement(MentalPokerGroup.mapTileIdToGroupElement("m", 1)))
        assertFalse(MentalPokerProofs.isGroupElement(p.subtract(BigInteger.ONE)))
        assertFalse(MentalPokerProofs.isGroupElement(BigInteger.ONE))
    }

    @Test
    fun garbageProofsDecodeToNull() {
        assertNull(MentalPokerProofs.ShuffleProof.decode("not base64!!", 3))
        assertNull(MentalPokerProofs.SlotKeyProof.decode("AQID", 3))
        assertNull(MentalPokerProofs.ShuffleProof.decode("", 3))
    }
}
