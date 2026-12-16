package com.competitivewords.core

import com.competitivewords.core.crypto.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.security.SecureRandom

class MentalPokerAndIdentityTest {

    @Test
    fun ed25519MatchesOfficialRfc8032TestVectors() {
        // RFC 8032 Section 7.1 TEST 1 (empty message)
        val seed1 = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60".hexToBytes()
        val expectedPub1 = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        val expectedSig1 =
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"

        val pub1 = Ed25519.derivePublicKey(seed1)
        assertEquals(expectedPub1, pub1.toHex())

        val sig1 = Ed25519.sign(ByteArray(0), seed1)
        assertEquals(expectedSig1, sig1.toHex())
        assertTrue(Ed25519.verify(ByteArray(0), sig1, pub1))
        assertFalse("Tampered message must fail verification", Ed25519.verify(byteArrayOf(0x01), sig1, pub1))

        // RFC 8032 Section 7.1 TEST 2 (1-byte message 0x72)
        val seed2 = "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb".hexToBytes()
        val expectedPub2 = "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"
        val expectedSig2 =
            "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
                "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"
        val msg2 = byteArrayOf(0x72)

        assertEquals(expectedPub2, Ed25519.derivePublicKey(seed2).toHex())
        val sig2 = Ed25519.sign(msg2, seed2)
        assertEquals(expectedSig2, sig2.toHex())
        assertTrue(Ed25519.verify(msg2, sig2, expectedPub2.hexToBytes()))
    }

    @Test
    fun mentalPokerSafePrimeGroupIsValid() {
        assertTrue("P must be prime", MentalPokerGroup.P.isProbablePrime(64))
        assertTrue("Q = (P-1)/2 must be prime", MentalPokerGroup.Q.isProbablePrime(64))
        assertEquals(MentalPokerGroup.P, MentalPokerGroup.Q.multiply(BigInteger.TWO).add(BigInteger.ONE))
    }

    @Test
    fun threePeerMentalPokerShuffleDrawVerifySwapAndResign() {
        val totalTiles = 30
        val p1 = MentalPokerPeer("peer1", "match-crypto", totalTiles, SecureRandom())
        val p2 = MentalPokerPeer("peer2", "match-crypto", totalTiles, SecureRandom())
        val p3 = MentalPokerPeer("peer3", "match-crypto", totalTiles, SecureRandom())

        // Pass 1: Joint Shuffle across all 3 peers
        val d0 = p1.initialPlaintextDeck()
        val d1 = p1.shuffleAndEncryptDeck(d0)
        val d2 = p2.shuffleAndEncryptDeck(d1)
        val d3 = p3.shuffleAndEncryptDeck(d2)

        // Pass 2: Per-slot locking across all 3 peers
        val slots = (0 until totalTiles).toList()
        val l1 = p1.applyPerSlotKeys(d3, slots)
        val l2 = p2.applyPerSlotKeys(l1, slots)
        val lockedBag = p3.applyPerSlotKeys(l2, slots)

        // Draw slot 0 privately for Peer 1: Peer 2 & Peer 3 release keys ONLY for slot 0
        val k2Slot0 = p2.releaseDecryptionKeyForSlot(0)
        val k3Slot0 = p3.releaseDecryptionKeyForSlot(0)
        val drawnTileId = p1.decryptOwnDrawnSlot(0, lockedBag[0], listOf(k2Slot0, k3Slot0))
        assertTrue("Recovered tile ID must be valid", drawnTileId in 0 until totalTiles)

        // Verify secrecy: Peer 2 CANNOT decrypt slot 0 using only its own key + Peer 3's key!
        var failedForPeer2 = false
        try {
            p2.decryptOwnDrawnSlot(0, lockedBag[0], listOf(k3Slot0))
        } catch (_: IllegalArgumentException) {
            failedForPeer2 = true
        }
        assertTrue("Peer 2 must NOT be able to decrypt Peer 1's private draw", failedForPeer2)

        // Verify ownership proof when Peer 1 plays drawnTileId
        val k1Slot0 = p1.releaseDecryptionKeyForSlot(0)
        assertTrue(p2.verifyPlayedTileOwnership(lockedBag[0], listOf(k1Slot0, k2Slot0, k3Slot0), drawnTileId))
        val forgedId = (drawnTileId + 1) % totalTiles
        assertFalse(
            "Forged Tile ID must fail ownership proof",
            p2.verifyPlayedTileOwnership(lockedBag[0], listOf(k1Slot0, k2Slot0, k3Slot0), forgedId)
        )

        // Record the six tiles in the swap pool so the swap can be checked to preserve them exactly.
        val originalPoolTiles = (0..5).map { slot ->
            p1.decryptOwnDrawnSlot(
                slot,
                lockedBag[slot],
                listOf(p2.releaseDecryptionKeyForSlot(slot), p3.releaseDecryptionKeyForSlot(slot))
            )
        }

        // Verify zero-plaintext Tile Swap re-shuffle: Peer 1 returns slot 0 into undrawn slots 1..5
        val swapPoolSlots = (0..5).toList()
        val swapPoolPairs = swapPoolSlots.map { it to lockedBag[it] }
        // Non-swappers (p2, p3) re-mask FIRST, then swapper (p1)
        val rm2 = p2.remaskSlotsToFreshDeckKey(swapPoolPairs)
        val rm3 = p3.remaskSlotsToFreshDeckKey(swapPoolSlots.zip(rm2))
        val rm1 = p1.remaskSlotsToFreshDeckKey(swapPoolSlots.zip(rm3))
        // Until the new bag commits, the old bag still draws: an interrupted swap must not strand it.
        assertEquals(
            originalPoolTiles[1],
            p1.decryptOwnDrawnSlot(
                1,
                lockedBag[1],
                listOf(p2.releaseDecryptionKeyForSlot(1), p3.releaseDecryptionKeyForSlot(1))
            )
        )
        // Joint shuffle
        val sh2 = p2.shuffleRemaskedDeck(rm1)
        val sh3 = p3.shuffleRemaskedDeck(sh2)
        val sh1 = p1.shuffleRemaskedDeck(sh3)
        // Fresh per-slot keys with new slot IDs 100..105
        val newSlotIds = (100..105).toList()
        val sl2 = p2.applyPerSlotKeys(sh1, newSlotIds)
        val sl3 = p3.applyPerSlotKeys(sl2, newSlotIds)
        val newLocked = p1.applyPerSlotKeys(sl3, newSlotIds)
        // Committing the swapped bag retires the old slot keys.
        listOf(p1, p2, p3).forEach { it.commitSwapKeys() }
        assertThrows(IllegalArgumentException::class.java) { p2.releaseDecryptionKeyForSlot(1) }

        // Now Peer 3 voluntarily resigns and releases keys for slots 100..105
        val p3Released = p3.releaseAllUndrawnKeys(newSlotIds)
        // Peer 1 draws slot 100 using Peer 2's key + Peer 3's resigned key release!
        val k2New = p2.releaseDecryptionKeyForSlot(100)
        val postSwapTile = p1.decryptOwnDrawnSlot(100, newLocked[0], listOf(k2New, p3Released.getValue(100)))
        assertTrue("Post-swap + post-resign draw must recover valid tile ID", postSwapTile in 0 until totalTiles)

        // The resigning peer releases exactly the requested slots, and every released key works.
        assertEquals(newSlotIds.toSet(), p3Released.keys)
        val postSwapTiles = newSlotIds.mapIndexed { idx, slot ->
            p1.decryptOwnDrawnSlot(
                slot,
                newLocked[idx],
                listOf(p2.releaseDecryptionKeyForSlot(slot), p3Released.getValue(slot))
            )
        }
        // Same six tiles, with counts: a duplicated or missing tile fails here.
        assertEquals(originalPoolTiles.sorted(), postSwapTiles.sorted())
    }
}
