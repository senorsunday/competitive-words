package com.competitivewords.core.protocol

import com.competitivewords.core.model.*
import java.math.BigInteger

/**
 * Abstract P2P transport seam (ADR-0002).
 * Implemented by Google Nearby Connections, LAN NSD+TCP, WebRTC DataChannels,
 * and an in-memory harness for deterministic end-to-end tests.
 */
interface PeerTransport {
    val localPeerId: String
    fun sendToPeer(targetPeerId: String, message: PeerMessage)
    fun broadcast(message: PeerMessage)
    fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit)
    fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit)
    fun connectedPeerIds(): Set<String>
}

sealed class PeerMessage {
    data class LobbyHello(
        val peerId: String,
        val displayName: String,
        val lexiconChecksums: Map<String, String> // lexiconId -> sha256
    ) : PeerMessage()

    data class RulesetSync(
        val matchId: String,
        val ruleset: Ruleset,
        val seats: List<PlayerSeat>
    ) : PeerMessage()

    // Mental Poker initial setup
    data class ShuffleDeckStep(
        val matchId: String,
        val stepIndex: Int,
        val encryptedDeckHex: List<String>
    ) : PeerMessage()

    data class LockSlotsStep(
        val matchId: String,
        val stepIndex: Int,
        val slotIds: List<Int>,
        val lockedDeckHex: List<String>
    ) : PeerMessage()

    // Private Tile draw: sender shares s_{sender, slotId}^-1 mod Q for target drawing peer
    data class DrawKeyShares(
        val matchId: String,
        val targetSeatIndex: Int,
        val slotKeysHex: Map<Int, String> // slotId -> inverseKey hex
    ) : PeerMessage()

    // Trustless Tile Swap re-shuffle
    data class SwapRemaskStep(
        val matchId: String,
        val swapperSeatIndex: Int,
        val returnedSlotIds: List<Int>,
        val poolSlotIds: List<Int>,
        val stepIndex: Int,
        val remaskedHex: List<String>
    ) : PeerMessage()

    data class SwapShuffleStep(
        val matchId: String,
        val swapperSeatIndex: Int,
        val poolSlotIds: List<Int>,
        val stepIndex: Int,
        val shuffledHex: List<String>
    ) : PeerMessage()

    data class SwapLockStep(
        val matchId: String,
        val swapperSeatIndex: Int,
        val newSlotIds: List<Int>,
        val stepIndex: Int,
        val lockedHex: List<String>
    ) : PeerMessage()

    // Signed Turn with Mental Poker ownership proof keys for played tiles
    data class SignedTurnBroadcast(
        val matchId: String,
        val record: TurnRecord,
        val playedSlotRevealKeysHex: Map<Int, String> = emptyMap(), // slotId -> player's inverse key
        val playedTileSlots: Map<Int, Int> = emptyMap(),            // tileId -> slotId
        val drawnCount: Int = 0
    ) : PeerMessage()

    // Voluntary resignation: releases all remaining undrawn per-slot keys so 3-4 player Matches continue
    data class ResignKeyRelease(
        val matchId: String,
        val seatIndex: Int,
        val record: TurnRecord,
        val releasedUndrawnKeysHex: Map<Int, String>
    ) : PeerMessage()

    // Mid-Match Word Override proposal & unanimous voting (only when Override Lock is disabled)
    data class WordOverrideProposed(
        val matchId: String,
        val proposalId: String,
        val word: String,
        val isBan: Boolean,
        val proposedByPlayerId: String
    ) : PeerMessage()

    data class WordOverrideVoted(
        val matchId: String,
        val proposalId: String,
        val voterPlayerId: String,
        val approve: Boolean
    ) : PeerMessage()

    // End-Game remaining rack reveal so every peer computes identical final scores
    data class EndGameRackReveal(
        val matchId: String,
        val seatIndex: Int,
        val rackSlotRevealKeysHex: Map<Int, String>,
        val rackTileSlots: Map<Int, Int>
    ) : PeerMessage()
}

/**
 * Compact framing utilities for wire transports (TCP / Nearby / WebRTC DataChannels).
 */
object HexCodec {
    fun bigIntToHex(value: BigInteger): String = value.toString(16)
    fun hexToBigInt(hex: String): BigInteger = BigInteger(hex, 16)
}
