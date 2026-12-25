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
        val lexiconChecksums: Map<String, String>, // lexiconId -> sha256
        /** Same-room lobbies: which game the sender wants to join ([SameRoomGame]); null elsewhere. */
        val gameKind: String? = null,
        /**
         * Same-room features this peer understands ([SameRoomGame.CAP_CHASE], ...). Older builds send
         * none, so a host can keep them out of lobbies whose rules they would misread.
         */
        val capabilities: Set<String> = emptySet()
    ) : PeerMessage()

    data class RulesetSync(
        val matchId: String,
        val ruleset: Ruleset,
        val seats: List<PlayerSeat>,
        /**
         * Set by creators whose app keeps challenges and the catch-up blank in step on every phone.
         * Older builds leave it out, so their matches can't use those rules.
         */
        val liveRules: Boolean = false
    ) : PeerMessage()

    // Mental Poker initial setup
    data class ShuffleDeckStep(
        val matchId: String,
        val stepIndex: Int,
        val encryptedDeckHex: List<String>,
        /** Proof the deck is the previous one shuffled under one exponent ([com.competitivewords.core.crypto.MentalPokerProofs]). */
        val proof: String? = null
    ) : PeerMessage()

    data class LockSlotsStep(
        val matchId: String,
        val stepIndex: Int,
        val slotIds: List<Int>,
        val lockedDeckHex: List<String>,
        /** Proof every slot was re-keyed from the same slot of the previous deck. */
        val proof: String? = null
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
        val remaskedHex: List<String>,
        val proof: String? = null
    ) : PeerMessage()

    data class SwapShuffleStep(
        val matchId: String,
        val swapperSeatIndex: Int,
        val poolSlotIds: List<Int>,
        val stepIndex: Int,
        val shuffledHex: List<String>,
        val proof: String? = null
    ) : PeerMessage()

    data class SwapLockStep(
        val matchId: String,
        val swapperSeatIndex: Int,
        val newSlotIds: List<Int>,
        val stepIndex: Int,
        val lockedHex: List<String>,
        val proof: String? = null
    ) : PeerMessage()

    // Signed Turn with Mental Poker ownership proof keys for played tiles
    data class SignedTurnBroadcast(
        val matchId: String,
        val record: TurnRecord,
        val playedSlotRevealKeysHex: Map<Int, String> = emptyMap(), // slotId -> player's inverse key
        val playedTileSlots: Map<Int, Int> = emptyMap(),            // tileId -> slotId
        val drawnCount: Int = 0,
        /**
         * Challenges resolved before this turn. A challenge can leave the turn number unchanged, so a peer
         * that hasn't seen it yet needs this to know the turn is early.
         */
        val challengesResolved: Int = 0
    ) : PeerMessage()

    /** The active player challenges the last play. Every peer judges it with the match's own dictionary. */
    data class ChallengeBroadcast(
        val matchId: String,
        val challengerSeatIndex: Int,
        val turnNumber: Int,
        val timestampEpochMs: Long,
        val signatureHex: String = ""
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

    // Mid-match human seat control scope switching & remote/same-room veto voting (freezes Elo)
    data class SeatScopeChangeProposed(
        val matchId: String,
        val proposalId: String,
        val targetSeatIndex: Int,
        val newScope: SeatControlScope,
        val proposerSeatIndex: Int
    ) : PeerMessage()

    data class SeatScopeChangeVoted(
        val matchId: String,
        val proposalId: String,
        val voterSeatIndex: Int,
        val approve: Boolean
    ) : PeerMessage()

    // Reliability & integrity envelope (CRC-32 + sequence number + ACK for automatic retries)
    data class ReliableEnvelope(
        val seqId: Long,
        val crc32Hex: String,
        val payloadBase64: String,
        /**
         * The sending wrapper's sequence space. A new wrapper (e.g. after a transport rebind) starts
         * a new one at seq 1, and the receiver starts a fresh window for it instead of treating the
         * new frames as duplicates of the old ones.
         */
        val session: String = ""
    ) : PeerMessage()

    data class AckFrame(
        val seqId: Long,
        val ok: Boolean = true,
        /** Echoes [ReliableEnvelope.session], so a late ACK for an old sequence space is ignored. */
        val session: String = ""
    ) : PeerMessage()

    /**
     * Mid-match turn state transfer sent over a live [PeerTransport] (LAN, USB, Nearby, WebRTC)
     * when players switch an existing local/packet/cloud match onto a live connection mid-game.
     */
    data class TurnStateSync(
        val matchId: String,
        val turnNumber: Int,
        val encodedTurnCode: String
    ) : PeerMessage()

    /**
     * Real-time Same-Room Free-for-All waiting room sync (LAN Wi-Fi, Nearby Offline, USB Direct).
     */
    data class FfaLobbySync(
        val roomId: String,
        val hostPeerId: String,
        val hostName: String,
        val growingBoard: Boolean,
        val boardSizeOverride: Int?,
        val maxPlayers: Int,
        val players: List<Pair<String, String>>, // ordered (peerId, displayName); index 0 is host
        val started: Boolean = false,
        /** Which game this lobby hosts ([SameRoomGame]); a guest leaves a lobby for another game. */
        val gameKind: String = SameRoomGame.FREE_FOR_ALL
    ) : PeerMessage()

    /**
     * Authoritative real-time Free-for-All snapshot broadcast from host to all connected peers.
     */
    data class FfaSnapshotSync(
        val sessionId: String,
        val boardVersion: Int,
        val snapshotJson: String
    ) : PeerMessage()

    /**
     * Guest real-time Free-for-All action request sent to the authoritative host.
     */
    data class FfaActionRequest(
        val sessionId: String,
        val requestId: String,
        val expectedBoardWidth: Int,
        val actionKind: String, // "PLAY", "SWAP", "FINISH"
        val placements: List<TilePlacementInput> = emptyList(),
        val blankExchanges: List<BlankExchange> = emptyList(),
        val swapTileIds: List<Int> = emptyList()
    ) : PeerMessage()

    /**
     * Authoritative host reply to a guest's [FfaActionRequest].
     */
    data class FfaActionResponse(
        val sessionId: String,
        val requestId: String,
        val accepted: Boolean,
        val collision: Boolean = false,
        val errorMessage: String? = null,
        val boardVersion: Int = 0
    ) : PeerMessage()
}

/**
 * Compact framing utilities for wire transports (TCP / Nearby / WebRTC DataChannels).
 */
object HexCodec {
    private const val MAX_BIGINT_HEX_CHARS = 512

    fun bigIntToHex(value: BigInteger): String = value.toString(16)

    fun hexToBigInt(hex: String): BigInteger {
        val clean = hex.trim()
        require(clean.isNotEmpty() && clean.length <= MAX_BIGINT_HEX_CHARS) {
            "Hex BigInteger length out of bounds"
        }
        require(clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Hex BigInteger must contain only unsigned hex digits"
        }
        return BigInteger(clean, 16)
    }
}

/**
 * Game discriminators for same-room lobbies. Free-for-All and Growing Board Hard Mode share the LAN,
 * Nearby and USB discovery identifiers, so the join handshake says which game each side means.
 */
object SameRoomGame {
    const val FREE_FOR_ALL = "ffa"
    const val GROWING_HARD = "growing_hard"
    /**
     * Growing Board Hard Mode with Chase decay. A separate game kind because builds from before Chase
     * read the lobby's mode code as a board size and would join an Outer-Ring Co-op game instead;
     * with an unknown kind they leave the lobby.
     */
    const val GROWING_HARD_CHASE = "growing_hard_chase"

    /** Capability: understands [GROWING_HARD_CHASE] lobbies and Chase decay rules. */
    const val CAP_CHASE = "chase"

    fun isGrowingHard(gameKind: String?): Boolean =
        gameKind == GROWING_HARD || gameKind == GROWING_HARD_CHASE
}
