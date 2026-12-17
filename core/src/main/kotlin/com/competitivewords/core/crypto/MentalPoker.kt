package com.competitivewords.core.crypto

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Trustless Mental Poker Tile Bag protocol (ADR-0003).
 *
 * Uses commutative exponentiation in the prime-order quadratic-residue subgroup QR_p
 * of the RFC 2409 1024-bit MODP safe prime (p = 2q + 1, both p and q prime):
 *   - Every Tile ID m in [0, N) maps deterministically to a unique element M_m in QR_p
 *     via M_m = (SHA-256("CW-TILE-v1:" + matchId + ":" + m))^2 mod p.
 *   - Because all M_m reside in the prime-order subgroup QR_p, there is zero quadratic
 *     residuosity (Jacobi symbol) leakage.
 *   - Joint Shuffle: each peer applies a secret deck exponent d_p and shuffles the list.
 *   - Per-Slot Masking: each peer replaces its deck exponent with fresh independent
 *     per-slot exponents s_{p, j} via exponent (d_p^-1 * s_{p, j}) mod q.
 *   - Private Draw: to draw slot j for Player A, every other active peer publishes
 *     s_{p, j}^-1 mod q; only Player A holds s_{A, j}^-1 and recovers M_m.
 *   - Verifiable Play: when Player A plays tile m from slot j, Player A reveals
 *     s_{A, j}^-1 so every peer independently verifies C_j^(prod s^-1) == M_m.
 *   - Tile Swap: returned slots are re-masked with fresh secret exponents from non-swapping
 *     peers (revoking the swapper's visibility) and jointly re-shuffled with remaining undrawn slots.
 *   - Voluntary Resignation: a resigning peer publishes s_{p, j}^-1 for all undrawn slots so
 *     3-4 Player Matches continue cleanly without them.
 *   - Verifiability: every shuffle, lock and re-mask step can carry a zero-knowledge proof
 *     ([MentalPokerProofs]) that it kept the bag intact; every peer checks each one.
 */
object MentalPokerGroup {
    // RFC 2409 Second Oakley Group (1024-bit safe prime p = 2q + 1)
    val P: BigInteger = BigInteger(
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD1" +
            "29024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
            "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245" +
            "E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE65381" +
            "FFFFFFFFFFFFFFFF",
        16
    )

    val Q: BigInteger = P.subtract(BigInteger.ONE).shiftRight(1)

    fun mapTileIdToGroupElement(matchId: String, tileId: Int): BigInteger {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("CW-TILE-v1:$matchId:$tileId".toByteArray(Charsets.UTF_8))
        val h = BigInteger(1, digest).mod(P.subtract(BigInteger.valueOf(2L))).add(BigInteger.valueOf(2L))
        // Squaring projects uniformly into the prime-order subgroup QR_p (order Q)
        return h.multiply(h).mod(P)
    }

    fun randomExponent(rng: SecureRandom = SecureRandom()): BigInteger {
        while (true) {
            val candidate = BigInteger(256, rng)
            if (candidate >= BigInteger.valueOf(2L) && candidate < Q) {
                return candidate
            }
        }
    }

    fun requireValidGroupElement(element: BigInteger) {
        require(element >= BigInteger.valueOf(2L) && element < P.subtract(BigInteger.ONE)) {
            "Mental Poker group element out of range"
        }
        // p is a safe prime, so QR_p membership is the Legendre symbol, far cheaper than x^Q.
        require(MentalPokerProofs.isGroupElement(element)) {
            "Mental Poker element is not in prime-order subgroup QR_p"
        }
    }

    fun requireValidExponent(exponent: BigInteger) {
        require(exponent >= BigInteger.ONE && exponent < Q) {
            "Mental Poker exponent out of range"
        }
    }

    fun encrypt(element: BigInteger, exponent: BigInteger): BigInteger = element.modPow(exponent, P)

    fun invertExponent(exponent: BigInteger): BigInteger = exponent.modInverse(Q)
}

/**
 * Per-peer cryptographic state for one Match's Trustless Mental Poker Tile Bag.
 */
class MentalPokerPeer(
    val peerId: String,
    val matchId: String,
    val totalTiles: Int,
    private val rng: SecureRandom = SecureRandom()
) {
    private val tileIdToElement: Map<Int, BigInteger> =
        (0 until totalTiles).associateWith { MentalPokerGroup.mapTileIdToGroupElement(matchId, it) }
    private val elementToTileId: Map<BigInteger, Int> =
        tileIdToElement.entries.associate { (id, elem) -> elem to id }

    private var activeDeckExponent: BigInteger? = null
    private val perSlotExponents: MutableMap<Int, BigInteger> = HashMap()

    // Old slots a Tile Swap re-masked. Their keys stay live until the new bag commits, so an
    // interrupted swap leaves the current bag drawable.
    private var slotsRetiredBySwap: Set<Int> = emptySet()

    fun initialPlaintextDeck(): List<BigInteger> = (0 until totalTiles).map { tileIdToElement.getValue(it) }

    /**
     * Step 1 (Joint Shuffle): encrypts every element with a fresh secret deck exponent and shuffles uniformly.
     */
    fun shuffleAndEncryptDeck(deck: List<BigInteger>): List<BigInteger> = shuffleAndEncryptDeckProven(deck, null).deck

    /**
     * [shuffleAndEncryptDeck] that also proves, under [proofContext], that the output is the input
     * permuted and raised to one exponent ([MentalPokerProofs.proveShuffle]). No proof when the context is null.
     */
    fun shuffleAndEncryptDeckProven(deck: List<BigInteger>, proofContext: String?): ProvenDeck {
        require(deck.size == totalTiles) { "Deck size mismatch: expected $totalTiles, got ${deck.size}" }
        for (elem in deck) MentalPokerGroup.requireValidGroupElement(elem)
        val d = MentalPokerGroup.randomExponent(rng)
        activeDeckExponent = d
        return permuteAndRaise(deck, d, proofContext)
    }

    private fun randomPermutation(size: Int): IntArray {
        // Cryptographically strong Fisher-Yates shuffle
        val perm = IntArray(size) { it }
        for (i in size - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = perm[i]
            perm[i] = perm[j]
            perm[j] = tmp
        }
        return perm
    }

    private fun permuteAndRaise(deck: List<BigInteger>, exponent: BigInteger, proofContext: String?): ProvenDeck {
        val perm = randomPermutation(deck.size)
        val output = List(deck.size) { MentalPokerGroup.encrypt(deck[perm[it]], exponent) }
        val proof = proofContext?.let { MentalPokerProofs.proveShuffle(it, deck, output, perm, exponent, rng).encode() }
        return ProvenDeck(output, proof)
    }

    private fun raisePerSlot(deck: List<BigInteger>, exponents: List<BigInteger>, proofContext: String?): ProvenDeck {
        val output = List(deck.size) { MentalPokerGroup.encrypt(deck[it], exponents[it]) }
        val proof = proofContext?.let { MentalPokerProofs.proveSlotKeys(it, deck, output, exponents, rng).encode() }
        return ProvenDeck(output, proof)
    }

    /**
     * Step 2 (Per-Slot Locking): atomically strips this peer's deck exponent and applies
     * independent fresh per-slot exponents to each slot index.
     */
    fun applyPerSlotKeys(deck: List<BigInteger>, slotIndices: List<Int> = deck.indices.toList()): List<BigInteger> =
        applyPerSlotKeysProven(deck, slotIndices, null).deck

    /** [applyPerSlotKeys] with a per-slot proof ([MentalPokerProofs.proveSlotKeys]) when [proofContext] is set. */
    fun applyPerSlotKeysProven(deck: List<BigInteger>, slotIndices: List<Int>, proofContext: String?): ProvenDeck {
        require(deck.size == slotIndices.size) { "Deck and slotIndices size mismatch" }
        for (ciphertext in deck) MentalPokerGroup.requireValidGroupElement(ciphertext)
        val d = requireNotNull(activeDeckExponent) { "Must call shuffleAndEncryptDeck before applyPerSlotKeys" }
        val dInv = MentalPokerGroup.invertExponent(d)
        activeDeckExponent = null
        val exponents = slotIndices.map { slotId ->
            val s = MentalPokerGroup.randomExponent(rng)
            perSlotExponents[slotId] = s
            dInv.multiply(s).mod(MentalPokerGroup.Q)
        }
        return raisePerSlot(deck, exponents, proofContext)
    }

    /**
     * Releases this peer's decryption exponent (s^-1 mod Q) for a single slot so another peer can draw it,
     * OR to prove ownership of a played Tile on the Board.
     */
    fun releaseDecryptionKeyForSlot(slotId: Int): BigInteger {
        val s = requireNotNull(perSlotExponents[slotId]) { "No key held for slot $slotId" }
        return MentalPokerGroup.invertExponent(s)
    }

    /**
     * Releases decryption keys for all requested undrawn slots (used on Voluntary Resignation).
     */
    fun releaseAllUndrawnKeys(undrawnSlotIds: Collection<Int>): Map<Int, BigInteger> =
        undrawnSlotIds.associateWith { releaseDecryptionKeyForSlot(it) }

    /**
     * Decrypts a drawn slot using all other peers' released decryption keys plus this peer's private slot key.
     * Returns the recovered plaintext Tile ID.
     */
    fun decryptOwnDrawnSlot(
        slotId: Int,
        lockedCiphertext: BigInteger,
        otherPeersKeys: Collection<BigInteger>
    ): Int {
        MentalPokerGroup.requireValidGroupElement(lockedCiphertext)
        val ownInv = releaseDecryptionKeyForSlot(slotId)
        var combinedInv = ownInv
        for (k in otherPeersKeys) {
            MentalPokerGroup.requireValidExponent(k)
            combinedInv = combinedInv.multiply(k).mod(MentalPokerGroup.Q)
        }
        val plaintextElement = MentalPokerGroup.encrypt(lockedCiphertext, combinedInv)
        return requireNotNull(elementToTileId[plaintextElement]) {
            "Decryption failed for slot $slotId: invalid or tampered key share"
        }
    }

    /**
     * Public verification performed by EVERY peer when a Tile is played on the Board:
     * verifies that the locked ciphertext at slotId decrypts to the claimed tileId
     * using all peers' revealed inverse keys (including the player's own revealed key).
     */
    fun verifyPlayedTileOwnership(
        lockedCiphertext: BigInteger,
        allPeersRevealedKeys: Collection<BigInteger>,
        claimedTileId: Int
    ): Boolean {
        val expected = tileIdToElement[claimedTileId] ?: return false
        if (runCatching { MentalPokerGroup.requireValidGroupElement(lockedCiphertext) }.isFailure) return false
        var combinedInv = BigInteger.ONE
        for (k in allPeersRevealedKeys) {
            if (runCatching { MentalPokerGroup.requireValidExponent(k) }.isFailure) return false
            combinedInv = combinedInv.multiply(k).mod(MentalPokerGroup.Q)
        }
        val recovered = MentalPokerGroup.encrypt(lockedCiphertext, combinedInv)
        return recovered == expected
    }

    /**
     * Pass 1 of a secure Tile Swap re-shuffle: atomically strips this peer's old per-slot key
     * and applies a brand-new deck key in a single modular exponentiation (s_old^-1 * d_new mod Q)
     * so NO tile is ever exposed in plaintext during a Tile Swap.
     * Callers run this pass across all peers (non-swapping peers first), then run a joint
     * shuffleAndEncryptDeck + applyPerSlotKeys round on the resulting pool.
     * The old slot keys are kept until [commitSwapKeys], so the current bag still works if the swap
     * never finishes.
     */
    fun remaskSlotsToFreshDeckKey(slotCiphertexts: List<Pair<Int, BigInteger>>): List<BigInteger> =
        remaskSlotsToFreshDeckKeyProven(slotCiphertexts, null).deck

    /** [remaskSlotsToFreshDeckKey] with a per-slot proof when [proofContext] is set. */
    fun remaskSlotsToFreshDeckKeyProven(slotCiphertexts: List<Pair<Int, BigInteger>>, proofContext: String?): ProvenDeck {
        for ((_, ciphertext) in slotCiphertexts) MentalPokerGroup.requireValidGroupElement(ciphertext)
        val dNew = MentalPokerGroup.randomExponent(rng)
        activeDeckExponent = dNew
        slotsRetiredBySwap = slotCiphertexts.map { it.first }.toSet()
        val exponents = slotCiphertexts.map { (slotId, _) ->
            val oldS = perSlotExponents[slotId]
            if (oldS != null) {
                MentalPokerGroup.invertExponent(oldS).multiply(dNew).mod(MentalPokerGroup.Q)
            } else {
                dNew
            }
        }
        return raisePerSlot(slotCiphertexts.map { it.second }, exponents, proofContext)
    }

    /**
     * Called once the swapped bag is in place: forgets the keys of the slots that the last
     * re-mask replaced. Until then they stay usable, so an abandoned swap changes nothing.
     */
    fun commitSwapKeys() {
        for (slotId in slotsRetiredBySwap) perSlotExponents.remove(slotId)
        slotsRetiredBySwap = emptySet()
    }

    /**
     * Pass 2 of a Tile Swap re-shuffle: folds a fresh shuffle exponent into activeDeckExponent
     * and Fisher-Yates shuffles the re-masked pool so no peer can track returned Tiles.
     */
    fun shuffleRemaskedDeck(deck: List<BigInteger>): List<BigInteger> = shuffleRemaskedDeckProven(deck, null).deck

    /** [shuffleRemaskedDeck] with a shuffle proof when [proofContext] is set. */
    fun shuffleRemaskedDeckProven(deck: List<BigInteger>, proofContext: String?): ProvenDeck {
        for (elem in deck) MentalPokerGroup.requireValidGroupElement(elem)
        val prevD = requireNotNull(activeDeckExponent) { "Must call remaskSlotsToFreshDeckKey before shuffleRemaskedDeck" }
        val extra = MentalPokerGroup.randomExponent(rng)
        activeDeckExponent = prevD.multiply(extra).mod(MentalPokerGroup.Q)
        return permuteAndRaise(deck, extra, proofContext)
    }
}

/** A deck one peer produced, with the encoded proof that it is a legal transformation of its input. */
class ProvenDeck(val deck: List<BigInteger>, val proof: String?)

/**
 * Coordinates the shared public Mental Poker ledger observed identically by every peer.
 */
data class LockedTileBagState(
    val slotCiphertexts: Map<Int, BigInteger>, // slotId -> fully locked ciphertext
    val undrawnSlotQueue: List<Int>,           // ordered queue of remaining undrawn slotIds
    val releasedKeys: Map<Int, Map<String, BigInteger>>, // slotId -> (peerId -> inverseKey)
    val slotOwners: Map<Int, String>,          // slotId -> peerId who drew it
    val resignedPeerIds: Set<String> = emptySet()
) {
    val remainingCount: Int get() = undrawnSlotQueue.size
}
