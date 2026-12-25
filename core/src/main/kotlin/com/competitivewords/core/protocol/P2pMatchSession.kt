package com.competitivewords.core.protocol

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.MentalPokerPeer
import com.competitivewords.core.crypto.MentalPokerProofs
import com.competitivewords.core.crypto.hexToBytes
import com.competitivewords.core.crypto.toHex
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import java.math.BigInteger
import java.security.SecureRandom

/**
 * High-level Trustless P2P Match Coordinator (runs identically on every peer).
 *
 * Orchestrates:
 * 1. Lobby Ruleset sync & SHA-256 Lexicon Pack checksum verification
 * 2. Trustless Mental Poker joint shuffle, per-slot locking, private draw, Tile Swap re-shuffle,
 *    and Voluntary Resignation key release
 * 3. Ed25519 Turn signing + independent deterministic peer verification of both cryptographic
 *    Tile ownership and crossword word/score legality
 * 4. Mid-Match Word Override proposals & unanimous human voting when Override Lock is disabled
 * 5. Automatic pause on peer disconnect & resume upon reconnect
 * 6. Staying together after a match: once it is over the session is a lobby again, and any connected
 *    peer can start the next match over the same links
 */
class P2pMatchSession(
    val profile: PlayerProfile,
    transport: PeerTransport,
    lexicon: CompositeLexicon,
    val localLexiconChecksums: Map<String, String>,
    private val rng: SecureRandom = SecureRandom(),
    /** Loads the dictionary for the match's rules, which may differ from the ones chosen when connecting. */
    private val lexiconFor: ((Ruleset) -> CompositeLexicon)? = null
) {
    var lexicon: CompositeLexicon = lexicon
        private set
    var transport: PeerTransport = transport
        private set
    var matchId: String? = null
        private set
    var ruleset: Ruleset? = null
        private set
    var seats: List<PlayerSeat> = emptyList()
        private set
    var state: MatchState? = null
        private set
    var lastError: String? = null
        private set

    // Peer order for deterministic multi-peer Mental Poker ring steps (unique physical peer IDs)
    private var physicalPeerIds: List<String> = emptyList()
    private val peerChecksums: MutableMap<String, Map<String, String>> = HashMap()
    private val peerNames: MutableMap<String, String> = HashMap()
    private val disconnectedPeers: MutableSet<String> = HashSet()

    // Tile catalog shared deterministically from Ruleset
    private var tileCatalog: Map<Int, Tile> = emptyMap()

    // Mental Poker state
    private var pokerPeer: MentalPokerPeer? = null
    private val slotCiphertexts: MutableMap<Int, BigInteger> = LinkedHashMap()
    private val undrawnSlotQueue: ArrayDeque<Int> = ArrayDeque()
    private val releasedKeysBySlot: MutableMap<Int, MutableMap<String, BigInteger>> = HashMap()
    private val ownSlotIdsBySeat: MutableMap<Int, MutableMap<Int, Int>> = HashMap() // seatIndex -> (tileId -> slotId)
    private val pendingDrawSlotsBySeat: MutableMap<Int, MutableList<Int>> = HashMap()
    private val consumedSlotIds: MutableSet<Int> = HashSet()
    private val resignedPeerIds: MutableSet<String> = HashSet()
    // Peers whose key locks each slot. Slots made by a Tile Swap after a resignation are locked only
    // by the peers still playing; every other slot is locked by all of physicalPeerIds.
    private val slotKeyHolders: MutableMap<Int, List<String>> = HashMap()
    // Blanks a seat took back from the board with Steal the Blank. Everyone saw them on the board,
    // so they are played and revealed without a Mental Poker slot.
    private val reclaimedBlanksBySeat: MutableMap<Int, MutableSet<Int>> = HashMap()
    // The seat each drawn slot was dealt to. Only that seat may play, swap back or reveal it.
    private val slotOwners: MutableMap<Int, Int> = HashMap()
    private var nextSyntheticSlotId: Int = 0

    /**
     * Replacement tiles owed to the last mover while its play can still be challenged. They are drawn
     * when the next player accepts the play, so a voided play never has to put seen tiles back.
     */
    private data class DeferredDraw(val seatIndex: Int, val count: Int)
    private var deferredDraw: DeferredDraw? = null

    /** What the tile bookkeeping needs to take back the last play if a challenge voids it. */
    private class VoidablePlay(
        val seatIndex: Int,
        /** tileId -> slotId of every tile the play gave up; known on every peer from the ownership proofs. */
        val slotsByTile: Map<Int, Int>,
        val reclaimedBefore: Set<Int>,
        val reclaimedNow: Set<Int>
    )
    private var voidablePlay: VoidablePlay? = null
    private var challengesResolved: Int = 0
    /** Challenges that arrived before the play they are about, by turn number. */
    private val earlyChallenges = java.util.TreeMap<Int, Pair<String, PeerMessage.ChallengeBroadcast>>()

    /** Turn and tile count of a Tile Swap whose new bag is in place but whose signed turn hasn't been applied. */
    private var committedSwap: Pair<Int, Int>? = null

    // Pending Tile Swap state
    private var pendingSwapActionSeat: Int? = null
    private var pendingSwapReturnedTileIds: List<Int> = emptyList()

    // Active mid-Match Word Override proposals
    val activeOverrideProposals: MutableMap<String, MatchEngine.OverrideProposal> = LinkedHashMap()

    // End-game revealed racks from remote peers
    private val revealedEndGameRacks: MutableMap<Int, List<Tile>> = HashMap()
    // Rack reveals that arrived before this peer reached the end of the match (at most one per seat).
    private val earlyRackReveals: MutableMap<Int, Pair<String, PeerMessage.EndGameRackReveal>> = HashMap()
    // Set while a match that ends with rack scoring waits for every seat's verified rack. The state
    // is already FINISHED so no turn is accepted, but listeners only hear about it once the racks
    // are in and the final score is the same on every peer.
    private var awaitingFinalRacks: Boolean = false
    private var revealedLocalSeats: MutableSet<Int> = HashSet()
    /** Local seats whose swap is applied but whose replacement draw isn't allocated yet. */
    private val swapDrawOutstandingSeats: MutableSet<Int> = HashSet()
    /**
     * Scores before the engine's provisional rack deductions, taken when rack collection starts.
     * Later draws change the racks but not the deductions that were made.
     */
    private var endGameBaseScores: Map<Int, Int>? = null
    /** Rack reveals that arrived before a key share they need; retried when shares arrive. */
    private val revealsAwaitingKeyShares: MutableMap<Int, Pair<String, PeerMessage.EndGameRackReveal>> = HashMap()

    private val stateListeners = mutableListOf<(MatchState) -> Unit>()
    private var turnStateSyncListener: ((fromPeerId: String, msg: PeerMessage.TurnStateSync) -> Unit)? = null
    private var tileBagViolationListener: ((peerId: String) -> Unit)? = null
    private var challengeListener: ((ChallengeResult) -> Unit)? = null
    private var outdatedPeerListener: ((peerId: String) -> Unit)? = null
    private var peersListener: ((Map<String, String>) -> Unit)? = null
    private val peerCapabilities: MutableMap<String, Set<String>> = HashMap()

    // Verifiable bag setup: every shuffle and lock step is broadcast with a proof, and every peer
    // checks each one against the deck it has already verified before taking the next.
    private var setupDeck: List<BigInteger>? = null
    private var setupNextStep: Int = 0
    private var setupAborted: Boolean = false
    private val pendingSetupSteps: MutableMap<Int, Pair<String, PeerMessage>> = HashMap()
    /** Setup steps that arrived before the RulesetSync for their match (sent separately, maybe by other peers). */
    private val earlySetupSteps: MutableList<Pair<String, PeerMessage>> = ArrayList()

    /** A Tile Swap in progress: re-mask, shuffle and lock passes around [ring], each step proven. */
    private class SwapRun(
        val swapperSeatIndex: Int,
        val turnNumber: Int,
        val returnedSlotIds: List<Int>,
        val poolSlotIds: List<Int>,
        val newSlotIds: List<Int>,
        val ring: List<String>,
        var deck: List<BigInteger>,
        var nextStep: Int = 0,
        val pending: MutableMap<Int, Pair<String, PeerMessage>> = HashMap()
    )
    private var activeSwap: SwapRun? = null
    private var deferredSwapTurn: Pair<String, PeerMessage.SignedTurnBroadcast>? = null
    /** Swap steps that arrived before the swap's announcement. */
    private val earlySwapSteps: MutableList<Pair<String, PeerMessage>> = ArrayList()

    /**
     * Signed turns and resignations that arrived before this peer could take them, by turn number.
     * Each peer sends its own turns, so a slow link can deliver a later player's turn before an earlier
     * player's. The transport has already acknowledged them, so dropping one would lose it for good.
     */
    private val earlyTurns = java.util.TreeMap<Int, Pair<String, PeerMessage>>()
    /** Tile Swap announcements that arrived before the swapper's turn began here, by seat. */
    private val earlySwapAnnounces: MutableMap<Int, Pair<String, PeerMessage.SwapRemaskStep>> = HashMap()
    private var drainingEarlyTurns = false

    /** Who started the match being set up, and when; used to settle two phones starting at once. */
    private var setupCreatorPeerId: String? = null
    private var setupStartedAtNs: Long = 0L

    /**
     * Peers whose session still holds the match that ended here. An older app never gives that session a
     * second match, so those peers need [CAP_NEXT_MATCH]; one that reconnects has a fresh session.
     */
    private val peersHoldingLastMatch: MutableSet<String> = HashSet()

    /** A next match that was announced before this peer had the last one's final score. */
    private var earlyNextMatch: Pair<String, PeerMessage.RulesetSync>? = null

    init {
        peerChecksums[profile.publicKeyHex] = localLexiconChecksums
    }

    fun addStateListener(listener: (MatchState) -> Unit) {
        stateListeners.add(listener)
    }

    fun setTurnStateSyncListener(listener: ((fromPeerId: String, msg: PeerMessage.TurnStateSync) -> Unit)?) {
        turnStateSyncListener = listener
    }

    /**
     * Called (under the session lock) when a peer sends a tile bag step whose proof fails, so the bag
     * can't be trusted. The setup or swap stops there; the match can't go on with that peer.
     */
    fun setTileBagViolationListener(listener: ((peerId: String) -> Unit)?) {
        tileBagViolationListener = listener
    }

    /** Outcome of a challenge, the same on every peer. */
    data class ChallengeResult(
        val matchId: String,
        val challengerSeatIndex: Int,
        val moverSeatIndex: Int,
        val upheld: Boolean,
        val invalidWords: List<String>
    )

    /** Called (under the session lock) on every peer when a challenge is resolved. */
    fun setChallengeListener(listener: ((ChallengeResult) -> Unit)?) {
        challengeListener = listener
    }

    /** Called (under the session lock) when a match is refused because its creator's app is too old for the rules. */
    fun setOutdatedPeerListener(listener: ((peerId: String) -> Unit)?) {
        outdatedPeerListener = listener
    }

    /** Called (under the session lock) with [connectedPeers] whenever someone joins, leaves or is named. */
    fun setPeersListener(listener: ((Map<String, String>) -> Unit)?) {
        peersListener = listener
    }

    /** True once the match is over and its final score is in, so the players are back in a lobby together. */
    val isMatchOver: Boolean
        get() = synchronized(connectionLock) { matchIsOver() }

    /** True while a match started by this phone or another is being set up. */
    val isSettingUpMatch: Boolean
        get() = synchronized(connectionLock) { state == null && setupIsAlive() }

    private fun matchIsOver(): Boolean = state?.status == MatchStatus.FINISHED && !awaitingFinalRacks

    /** Whether the match being set up can still complete: nobody left, and it hasn't stalled. */
    private fun setupIsAlive(): Boolean {
        if (matchId == null || setupCreatorPeerId == null || setupAborted) return false
        if (System.nanoTime() - setupStartedAtNs > SETUP_STALL_NS) return false
        val connected = transport.connectedPeerIds()
        return physicalPeerIds.all { it == profile.publicKeyHex || it in connected }
    }

    /** The peers whose app can't take another match after the one that just ended without reconnecting. */
    fun peersNeedingReconnect(peerIds: Collection<String>): List<String> = synchronized(connectionLock) {
        peerIds.filter { it in peersHoldingLastMatch && CAP_NEXT_MATCH !in peerCapabilities[it].orEmpty() }
    }

    /**
     * The peers whose app can't play [targetRuleset] live: challenges and the catch-up blank need every
     * phone to handle them the same way, and older versions don't.
     */
    fun peersTooOldFor(targetRuleset: Ruleset, peerIds: Collection<String>): List<String> = synchronized(connectionLock) {
        if (!needsLiveRules(targetRuleset)) return@synchronized emptyList()
        peerIds.filter { it != profile.publicKeyHex && CAP_LIVE_RULES !in peerCapabilities[it].orEmpty() }
    }

    private fun needsLiveRules(targetRuleset: Ruleset): Boolean =
        targetRuleset.handicapBlankDeficit > 0 ||
            (targetRuleset.challengePolicy != ChallengePolicy.NONE && !targetRuleset.freePlayHonorRules)

    /**
     * Announces local Player Profile and installed Lexicon Pack SHA-256 checksums to connected peers.
     */
    fun sendLobbyHello() {
        transport.broadcast(lobbyHello())
    }

    private fun lobbyHello() = PeerMessage.LobbyHello(
        peerId = profile.publicKeyHex,
        displayName = profile.displayName,
        lexiconChecksums = localLexiconChecksums,
        capabilities = setOf(CAP_LIVE_RULES, CAP_NEXT_MATCH)
    )

    /** Display names of the peers connected now, by peer id; blank for one that hasn't introduced itself. */
    fun connectedPeers(): Map<String, String> = synchronized(connectionLock) {
        transport.connectedPeerIds().filter { it != profile.publicKeyHex }.associateWith { peerNames[it].orEmpty() }
    }

    /**
     * Rebinds this active [P2pMatchSession] to a different live [PeerTransport] mid-match
     * (e.g., LAN Wi-Fi <-> Direct USB Cable <-> Nearby Offline <-> Internet WebRTC <-> Cloud)
     * while preserving all Mental Poker keys, racks, slot ciphertexts, and match history intact.
     */
    fun rebindTransport(newTransport: PeerTransport) {
        if (transport === newTransport) return
        transport.setMessageListener { _, _ -> }
        transport.setConnectionListener { _, _ -> }
        transport = newTransport
        transport.setMessageListener { fromPeer, msg -> onMessage(fromPeer, msg) }
        transport.setConnectionListener { peerId, connected -> onConnectionChanged(newTransport, peerId, connected) }

        // Rebuild the missing set from the new transport: a peer that this transport can't reach is
        // missing even if the old transport never reported it as disconnected. The snapshot read and
        // the status decision run under the same lock as connection callbacks, so a callback either
        // lands before the snapshot (and is reflected in it) or after (and updates the result).
        serialized {
            val connectedNow = newTransport.connectedPeerIds()
            val missingNow = activePhysicalPeers().filter { it != profile.publicKeyHex && it !in connectedNow }
            disconnectedPeers.clear()
            disconnectedPeers.addAll(missingNow)
            val current = state
            if (current != null) {
                if (missingNow.isNotEmpty() && current.status == MatchStatus.IN_PROGRESS) {
                    updateState(current.copy(status = MatchStatus.PAUSED_DISCONNECTED))
                } else if (missingNow.isEmpty() && current.status == MatchStatus.PAUSED_DISCONNECTED) {
                    updateState(current.copy(status = MatchStatus.IN_PROGRESS))
                }
            }
            notifyPeers()
        }
        sendLobbyHello()
    }

    /**
     * Verifies every peer has identical SHA-256 checksums for all Lexicon Packs required by the Ruleset.
     */
    fun verifyLexiconChecksums(targetRuleset: Ruleset, requiredPeerIds: Collection<String>): List<String> {
        val mismatches = mutableListOf<String>()
        for (req in targetRuleset.lexiconRefs) {
            for (peerId in requiredPeerIds) {
                val peerMap = peerChecksums[peerId]
                val actual = peerMap?.get(req.id)
                if (actual != req.sha256) {
                    mismatches.add("Peer ${peerId.take(8)} missing or mismatched Lexicon '${req.displayName}' (expected ${req.sha256.take(10)}, got ${actual?.take(10) ?: "none"})")
                }
            }
        }
        return mismatches
    }

    /**
     * Lobby Creator calls this to sync the Ruleset + Seat Roster and kick off Trustless Mental Poker setup.
     */
    fun startMatchAsLobbyCreator(
        newMatchId: String,
        targetRuleset: Ruleset,
        targetSeats: List<PlayerSeat>
    ) {
        serialized {
            require(targetSeats.size in 2..4) { "Match requires 2–4 Players" }
            require(state == null || matchIsOver()) { "The current match isn't over" }
            require(state != null || !setupIsAlive() || setupCreatorPeerId == profile.publicKeyHex) {
                "Another player is already starting a match"
            }
            val peers = extractPhysicalPeerOrder(targetSeats)
            val checksumErrors = verifyLexiconChecksums(targetRuleset, peers)
            require(checksumErrors.isEmpty()) {
                "Lexicon checksum verification failed: ${checksumErrors.joinToString("; ")}"
            }

            require(peersTooOldFor(targetRuleset, peers).isEmpty()) {
                "Another player's app is too old for these rules"
            }
            require(peersNeedingReconnect(peers).isEmpty()) {
                "Another player's app has to reconnect before the next match"
            }

            val syncMsg = PeerMessage.RulesetSync(newMatchId, targetRuleset, targetSeats, liveRules = true)
            handleRulesetSync(profile.publicKeyHex, syncMsg)
            transport.broadcast(syncMsg)

            // Kick off Mental Poker Step 1 (Shuffle) starting with physicalPeerIds[0]
            val pp = requireNotNull(pokerPeer)
            if (physicalPeerIds.size == 1) {
                // Solo / Pass-and-Play (single physical device): nobody else to convince.
                setupDeck = null
                val firstDeck = pp.shuffleAndEncryptDeck(pp.initialPlaintextDeck())
                val locked = pp.applyPerSlotKeys(firstDeck, firstDeck.indices.toList())
                finalizeInitialLockedBag(firstDeck.indices.toList(), locked)
            } else {
                advanceSetup()
            }
        }
    }

    /**
     * Submits a PlayWords Turn from a local seat (human or AI hosted on this device),
     * signing it with Ed25519 and attaching Mental Poker ownership proof keys for every played Tile.
     */
    fun submitLocalPlayWords(
        seatIndex: Int,
        action: TurnAction.PlayWords,
        timestampEpochMs: Long = System.currentTimeMillis()
    ) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            if (activeSwap != null) return
            val preview = MatchEngine.previewPlay(current, seatIndex, action, lexicon)
            require(preview is MatchEngine.MovePreviewResult.Valid) {
                "Invalid local play: $preview"
            }

            val pp = requireNotNull(pokerPeer)
            val seatSlots = ownSlotIdsBySeat[seatIndex].orEmpty()
            val revealKeysHex = LinkedHashMap<Int, String>()
            val tileToSlot = LinkedHashMap<Int, Int>()
            for (tileId in tilesNeedingOwnershipProof(current, seatIndex, action)) {
                val slotId = requireNotNull(seatSlots[tileId]) {
                    "Missing Mental Poker slot mapping for tile $tileId"
                }
                tileToSlot[tileId] = slotId
                revealKeysHex[slotId] = HexCodec.bigIntToHex(pp.releaseDecryptionKeyForSlot(slotId))
            }

            val drawnCount = minOf(action.placements.size, bagCountAfterDeferredDraw(current))
            val unsignedRecord = TurnRecord(
                turnNumber = current.turnNumber,
                seatIndex = seatIndex,
                playerId = current.seats[seatIndex].playerId,
                action = action,
                formedWords = preview.formedWords,
                scoreDelta = preview.totalScore,
                timestampEpochMs = timestampEpochMs
            )
            val signedRecord = if (current.seats[seatIndex].kind == PlayerKind.HUMAN) {
                MatchEngine.signTurnRecord(current.matchId, unsignedRecord, profile.privateKeyHex)
            } else {
                // AI seat hosted on this runner peer signs with runner's key or keeps deterministic runner attestation
                MatchEngine.signTurnRecord(current.matchId, unsignedRecord, profile.privateKeyHex)
            }

            val msg = PeerMessage.SignedTurnBroadcast(
                matchId = current.matchId,
                record = signedRecord,
                playedSlotRevealKeysHex = revealKeysHex,
                playedTileSlots = tileToSlot,
                drawnCount = drawnCount,
                challengesResolved = challengesResolved
            )
            applyVerifiedSignedTurn(profile.publicKeyHex, msg, isLocal = true)
            transport.broadcast(msg)
        }
    }

    fun submitLocalPass(seatIndex: Int, timestampEpochMs: Long = System.currentTimeMillis()) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            if (activeSwap != null) return
            val unsigned = TurnRecord(
                turnNumber = current.turnNumber,
                seatIndex = seatIndex,
                playerId = current.seats[seatIndex].playerId,
                action = TurnAction.Pass,
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = timestampEpochMs
            )
            val signed = MatchEngine.signTurnRecord(current.matchId, unsigned, profile.privateKeyHex)
            val msg = PeerMessage.SignedTurnBroadcast(current.matchId, signed, challengesResolved = challengesResolved)
            applyVerifiedSignedTurn(profile.publicKeyHex, msg, isLocal = true)
            transport.broadcast(msg)
        }
    }

    /**
     * Challenges the last play from a local seat. Every peer judges it against its own copy of the
     * agreed dictionary, so the message only says who challenged which turn.
     */
    fun submitLocalChallenge(challengerSeatIndex: Int, timestampEpochMs: Long = System.currentTimeMillis()) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            val pending = current.pendingChallenge ?: return
            if (activeSwap != null || current.status != MatchStatus.IN_PROGRESS) return
            if (challengerSeatIndex != current.activeSeatIndex || challengerSeatIndex == pending.moverSeatIndex) return
            val unsigned = PeerMessage.ChallengeBroadcast(
                matchId = current.matchId,
                challengerSeatIndex = challengerSeatIndex,
                turnNumber = current.turnNumber,
                timestampEpochMs = timestampEpochMs
            )
            val msg = unsigned.copy(
                signatureHex = Ed25519.sign(challengePayload(unsigned), profile.privateKeyHex.hexToBytes()).toHex()
            )
            applyVerifiedChallenge(profile.publicKeyHex, msg, isLocal = true)
            transport.broadcast(msg)
        }
    }

    private fun challengePayload(msg: PeerMessage.ChallengeBroadcast): ByteArray =
        "CW-CHALLENGE-v1|${msg.matchId}|${msg.turnNumber}|${msg.challengerSeatIndex}|${msg.timestampEpochMs}".encodeToByteArray()

    /**
     * Whether [tileId] in [seatIndex]'s rack can go back in the bag with a Tile Swap. A blank taken back
     * from the board has no Mental Poker slot, so it can't be shuffled back in.
     */
    fun canSwapTile(seatIndex: Int, tileId: Int): Boolean = synchronized(connectionLock) {
        ownSlotIdsBySeat[seatIndex]?.containsKey(tileId) == true
    }

    /**
     * Initiates a Trustless Mental Poker Tile Swap:
     * Non-swapping peers re-mask first (immediately revoking swapper's knowledge of returned slots),
     * then all peers jointly shuffle and apply fresh per-slot keys before drawing replacements.
     */
    fun submitLocalTileSwap(seatIndex: Int, tileIds: List<Int>, timestampEpochMs: Long = System.currentTimeMillis()) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            require(current.status == MatchStatus.IN_PROGRESS) { "Match not in progress" }
            require(seatIndex == current.activeSeatIndex) { "Not seat $seatIndex's turn" }
            require(activeSwap == null) { "A Tile Swap is already in progress" }
            val bagCount = bagCountAfterDeferredDraw(current)
            require(tileIds.isNotEmpty() && bagCount >= current.ruleset.minBagSizeForSwap) {
                "Tile Swap preconditions not met"
            }
            require(tileIds.size <= bagCount) { "Cannot swap more Tiles than remain in the Tile Bag" }

            val seatSlots = requireNotNull(ownSlotIdsBySeat[seatIndex])
            val reclaimed = reclaimedBlanksBySeat[seatIndex].orEmpty()
            require(tileIds.none { it in reclaimed }) { "This blank can't be swapped" }
            val returnedSlotIds = tileIds.map { requireNotNull(seatSlots[it]) { "Tile $it not in seat $seatIndex's rack" } }
            // Swapping accepts the play before it, so its mover draws first.
            releaseDeferredDraw()
            val poolSlotIds = returnedSlotIds + undrawnSlotQueue.toList()
            val swapRing = swapPeerOrderFor(seatIndex)
            val initialPool = poolSlotIds.map { slotId ->
                slotId to requireNotNull(swapPoolCiphertext(slotId, swapRing)) {
                    "Tile Swap unavailable: a departed player's key for slot $slotId is missing"
                }
            }

            pendingSwapActionSeat = seatIndex
            pendingSwapReturnedTileIds = tileIds

            val activePeers = activePhysicalPeers()
            if (activePeers.size == 1) {
                val pp = requireNotNull(pokerPeer)
                val remasked = pp.remaskSlotsToFreshDeckKey(initialPool)
                val shuffled = pp.shuffleRemaskedDeck(remasked)
                val newSlots = List(shuffled.size) { nextSyntheticSlotId++ }
                val locked = pp.applyPerSlotKeys(shuffled, newSlots)
                applyNewSwapBagAndDraw(seatIndex, newSlots, locked)
                return
            }

            // Announce the swap (step -1) to everyone. Non-swapping peers then re-mask BEFORE the
            // swapping peer (zero plaintext exposure), and every step is broadcast with a proof.
            val announce = PeerMessage.SwapRemaskStep(
                matchId = current.matchId,
                swapperSeatIndex = seatIndex,
                returnedSlotIds = returnedSlotIds,
                poolSlotIds = poolSlotIds,
                stepIndex = SWAP_ANNOUNCE_STEP,
                remaskedHex = initialPool.map { HexCodec.bigIntToHex(it.second) }
            )
            handleSwapAnnounce(profile.publicKeyHex, announce)
            transport.broadcast(announce)
        }
    }

    /**
     * Voluntarily resigns a local seat, publishing all remaining undrawn per-slot Mental Poker
     * decryption keys so 3-4 Player Matches continue seamlessly without this peer.
     */
    fun submitLocalResign(seatIndex: Int, timestampEpochMs: Long = System.currentTimeMillis()) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            val pp = requireNotNull(pokerPeer)
            val unsigned = TurnRecord(
                turnNumber = current.turnNumber,
                seatIndex = seatIndex,
                playerId = current.seats[seatIndex].playerId,
                action = TurnAction.Resign,
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = timestampEpochMs
            )
            val signed = MatchEngine.signTurnRecord(current.matchId, unsigned, profile.privateKeyHex)

            // Only release keys if this physical peer has no other active human/AI seats
            val peerId = physicalPeerForSeat(current.seats[seatIndex])
            val hasOtherActiveSeats = current.seats.any {
                it.seatIndex != seatIndex && it.seatIndex !in current.resignedSeats && physicalPeerForSeat(it) == peerId
            }
            val releasedKeysHex = if (!hasOtherActiveSeats) {
                pp.releaseAllUndrawnKeys(undrawnSlotQueue).mapValues { (_, v) -> HexCodec.bigIntToHex(v) }
            } else {
                emptyMap()
            }

            val msg = PeerMessage.ResignKeyRelease(
                matchId = current.matchId,
                seatIndex = seatIndex,
                record = signed,
                releasedUndrawnKeysHex = releasedKeysHex
            )
            handleResignKeyRelease(profile.publicKeyHex, msg)
            transport.broadcast(msg)
        }
    }

    /**
     * Proposes adding or banning a word mid-Match (only valid when Override Lock was disabled pre-Match).
     */
    fun proposeMidMatchWordOverride(proposalId: String, word: String, isBan: Boolean) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            require(!current.ruleset.overrideLock) { "Override Lock is enabled; Word Overrides cannot be changed mid-Match" }
            val msg = PeerMessage.WordOverrideProposed(
                matchId = current.matchId,
                proposalId = proposalId,
                word = word.trim().uppercase(),
                isBan = isBan,
                proposedByPlayerId = profile.publicKeyHex
            )
            handleWordOverrideProposed(profile.publicKeyHex, msg)
            transport.broadcast(msg)
        }
    }

    fun voteOnWordOverride(proposalId: String, approve: Boolean) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            val msg = PeerMessage.WordOverrideVoted(
                matchId = current.matchId,
                proposalId = proposalId,
                voterPlayerId = profile.publicKeyHex,
                approve = approve
            )
            handleWordOverrideVoted(profile.publicKeyHex, msg)
            transport.broadcast(msg)
        }
    }

    /**
     * Proposes switching a human player's control scope (THIS_DEVICE / SAME_ROOM / REMOTE)
     * mid-match. Automatically freezes Elo. If remote/same-room human players are present,
     * they must approve (and any one of them may veto).
     */
    fun proposeMidMatchSeatScopeChange(
        proposalId: String,
        targetSeatIndex: Int,
        newScope: SeatControlScope,
        proposerSeatIndex: Int
    ) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            val msg = PeerMessage.SeatScopeChangeProposed(
                matchId = current.matchId,
                proposalId = proposalId,
                targetSeatIndex = targetSeatIndex,
                newScope = newScope,
                proposerSeatIndex = proposerSeatIndex
            )
            handleSeatScopeChangeProposed(profile.publicKeyHex, msg)
            transport.broadcast(msg)
        }
    }

    fun voteOnSeatScopeChange(proposalId: String, voterSeatIndex: Int, approve: Boolean) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
            val msg = PeerMessage.SeatScopeChangeVoted(
                matchId = current.matchId,
                proposalId = proposalId,
                voterSeatIndex = voterSeatIndex,
                approve = approve
            )
            handleSeatScopeChangeVoted(profile.publicKeyHex, msg)
            transport.broadcast(msg)
        }
    }

    private fun handleSeatScopeChangeProposed(fromPeerId: String, msg: PeerMessage.SeatScopeChangeProposed) {
        val current = state ?: return
        if (msg.matchId != current.matchId) return
        val proposerSeat = current.seats.getOrNull(msg.proposerSeatIndex) ?: return
        if (physicalPeerForSeat(proposerSeat) != fromPeerId) return
        val remoteHumanSeats = current.seats.filter {
            it.kind == PlayerKind.HUMAN &&
                it.seatIndex != msg.proposerSeatIndex &&
                it.controlScope != SeatControlScope.THIS_DEVICE
        }
        if (remoteHumanSeats.isEmpty()) {
            // Only local players — apply immediately (validating min 1 THIS_DEVICE human)
            runCatching {
                updateState(MatchEngine.applySeatScopeChange(current, msg.targetSeatIndex, msg.newScope))
            }.onFailure { lastError = it.message }
        } else {
            val proposal = SeatChangeProposal(
                proposalId = msg.proposalId,
                targetSeatIndex = msg.targetSeatIndex,
                newScope = msg.newScope,
                proposerSeatIndex = msg.proposerSeatIndex,
                approvedBySeats = setOf(msg.proposerSeatIndex)
            )
            updateState(current.copy(pendingSeatChangeProposal = proposal))
        }
    }

    private fun handleSeatScopeChangeVoted(fromPeerId: String, msg: PeerMessage.SeatScopeChangeVoted) {
        val current = state ?: return
        val pending = current.pendingSeatChangeProposal ?: return
        if (msg.matchId != current.matchId || msg.proposalId != pending.proposalId) return
        // A veto is final for this proposal; only a new proposal ID can collect approvals again.
        if (pending.vetoedBySeat != null) return
        val voterSeat = current.seats.getOrNull(msg.voterSeatIndex) ?: return
        if (physicalPeerForSeat(voterSeat) != fromPeerId) return
        if (!msg.approve) {
            // Vetoed by a remote or same-room human player!
            updateState(
                current.copy(
                    pendingSeatChangeProposal = pending.copy(vetoedBySeat = msg.voterSeatIndex)
                )
            )
            return
        }
        val nextApproved = pending.approvedBySeats + msg.voterSeatIndex
        val requiredVoters = current.seats
            .filter { it.kind == PlayerKind.HUMAN && it.controlScope != SeatControlScope.THIS_DEVICE }
            .map { it.seatIndex }
            .toSet()
        if (nextApproved.containsAll(requiredVoters)) {
            runCatching {
                updateState(MatchEngine.applySeatScopeChange(current, pending.targetSeatIndex, pending.newScope))
            }.onFailure { lastError = it.message }
        } else {
            updateState(current.copy(pendingSeatChangeProposal = pending.copy(approvedBySeats = nextApproved)))
        }
    }

    // ---- Internal Protocol Handlers ----

    private fun onMessage(fromPeerId: String, message: PeerMessage) {
        serialized {
            try {
                when (message) {
                    is PeerMessage.LobbyHello -> {
                        if (message.peerId == fromPeerId) {
                            if (message.capabilities.isNotEmpty()) {
                                peerCapabilities[fromPeerId] = message.capabilities
                            }
                            // Some links greet with no checksums of their own when they connect.
                            if (message.lexiconChecksums.isNotEmpty()) {
                                peerChecksums[fromPeerId] = message.lexiconChecksums
                            }
                            peerNames[fromPeerId] = message.displayName
                            notifyPeers()
                        }
                    }
                    is PeerMessage.RulesetSync -> handleRulesetSync(fromPeerId, message)
                    is PeerMessage.ShuffleDeckStep -> handleSetupStep(fromPeerId, message)
                    is PeerMessage.LockSlotsStep -> handleSetupStep(fromPeerId, message)
                    is PeerMessage.DrawKeyShares -> handleDrawKeyShares(fromPeerId, message)
                    is PeerMessage.SwapRemaskStep ->
                        if (message.stepIndex == SWAP_ANNOUNCE_STEP) handleSwapAnnounce(fromPeerId, message)
                        else handleSwapStep(fromPeerId, message)
                    is PeerMessage.SwapShuffleStep -> handleSwapStep(fromPeerId, message)
                    is PeerMessage.SwapLockStep -> handleSwapStep(fromPeerId, message)
                    is PeerMessage.SignedTurnBroadcast ->
                        if (!holdEarlyTurn(fromPeerId, message, message.matchId, message.record)) {
                            handleSignedTurn(fromPeerId, message)
                        }
                    is PeerMessage.ChallengeBroadcast -> handleChallenge(fromPeerId, message)
                    is PeerMessage.ResignKeyRelease ->
                        if (!holdEarlyTurn(fromPeerId, message, message.matchId, message.record)) {
                            handleResignKeyRelease(fromPeerId, message)
                        }
                    is PeerMessage.WordOverrideProposed -> handleWordOverrideProposed(fromPeerId, message)
                    is PeerMessage.WordOverrideVoted -> handleWordOverrideVoted(fromPeerId, message)
                    is PeerMessage.EndGameRackReveal -> handleEndGameRackReveal(fromPeerId, message)
                    is PeerMessage.SeatScopeChangeProposed -> handleSeatScopeChangeProposed(fromPeerId, message)
                    is PeerMessage.SeatScopeChangeVoted -> handleSeatScopeChangeVoted(fromPeerId, message)
                    is PeerMessage.TurnStateSync -> {
                        turnStateSyncListener?.invoke(fromPeerId, message)
                    }
                    is PeerMessage.ReliableEnvelope,
                    is PeerMessage.AckFrame,
                    is PeerMessage.FfaLobbySync,
                    is PeerMessage.FfaSnapshotSync,
                    is PeerMessage.FfaActionRequest,
                    is PeerMessage.FfaActionResponse -> {
                        // Handled by ReliablePeerTransport wrapper or real-time Free-for-All coordinator
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
    }

    private fun handleSignedTurn(fromPeerId: String, message: PeerMessage.SignedTurnBroadcast) {
        val run = activeSwap
        if (run != null && message.record.action is TurnAction.TileSwap &&
            message.record.seatIndex == run.swapperSeatIndex && fromPeerId == run.ring.last()
        ) {
            // The swapper finished its swap before this peer verified every step (the
            // steps come from several peers and can arrive late). Apply the turn once
            // the new bag is in place.
            deferredSwapTurn = fromPeerId to message
        } else {
            applyVerifiedSignedTurn(fromPeerId, message, isLocal = false)
        }
    }

    /**
     * Keeps [message] in [earlyTurns] when it is ahead of this peer's match: an earlier turn is still on
     * its way, the bag setup hasn't finished here, or the match is paused for a disconnect. Only the peer
     * that controls the seat can have a turn held. Returns false when the turn should be handled now.
     */
    private fun holdEarlyTurn(fromPeerId: String, message: PeerMessage, turnMatchId: String, record: TurnRecord): Boolean {
        if (turnMatchId != matchId) return false
        val seat = seats.getOrNull(record.seatIndex) ?: return false
        if (physicalPeerForSeat(seat) != fromPeerId) return false
        val current = state
        val nextTurn = current?.turnNumber ?: 1
        val pausedTurn = current?.status == MatchStatus.PAUSED_DISCONNECTED &&
            message is PeerMessage.SignedTurnBroadcast && record.turnNumber == nextTurn
        // The mover challenged the play before this turn, and that challenge hasn't been applied here.
        val awaitsChallenge = message is PeerMessage.SignedTurnBroadcast && record.turnNumber == nextTurn &&
            message.challengesResolved > challengesResolved
        val ahead = record.turnNumber > nextTurn || awaitsChallenge ||
            (current == null && record.turnNumber == nextTurn)
        if (!ahead && !pausedTurn) return false
        if (current?.status == MatchStatus.FINISHED) return false
        if (record.turnNumber - nextTurn < MAX_EARLY_TURNS) {
            earlyTurns.putIfAbsent(record.turnNumber, fromPeerId to message)
        }
        return true
    }

    /** Applies held turns and swap announcements that this peer has caught up with. Call under [connectionLock]. */
    private fun drainEarlyTurns() {
        if (drainingEarlyTurns) return
        drainingEarlyTurns = true
        try {
            while (true) {
                val current = state ?: return
                if (current.status == MatchStatus.FINISHED) {
                    earlyTurns.clear()
                    earlyChallenges.clear()
                    earlySwapAnnounces.clear()
                    if (awaitingFinalRacks) return
                    val (from, next) = earlyNextMatch ?: return
                    earlyNextMatch = null
                    runEarly { handleRulesetSync(from, next) }
                    return
                }
                if (current.status != MatchStatus.IN_PROGRESS) return
                earlyTurns.headMap(current.turnNumber).clear()
                earlyChallenges.headMap(current.turnNumber).clear()
                val challenge = earlyChallenges.remove(current.turnNumber)
                if (challenge != null) {
                    runEarly { applyVerifiedChallenge(challenge.first, challenge.second, isLocal = false) }
                    continue
                }
                if (activeSwap == null) {
                    earlySwapAnnounces.remove(current.activeSeatIndex)?.let { (from, announce) ->
                        runEarly { handleSwapAnnounce(from, announce) }
                    }
                }
                val nextTurn = state?.turnNumber ?: return
                val next = earlyTurns[nextTurn]?.second
                if (next is PeerMessage.SignedTurnBroadcast && next.challengesResolved > challengesResolved) return
                val (from, held) = earlyTurns.remove(nextTurn) ?: return
                runEarly {
                    when (held) {
                        is PeerMessage.SignedTurnBroadcast -> handleSignedTurn(from, held)
                        is PeerMessage.ResignKeyRelease -> handleResignKeyRelease(from, held)
                        else -> Unit
                    }
                }
            }
        } finally {
            drainingEarlyTurns = false
        }
    }

    private inline fun runEarly(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
        }
    }

    private val connectionLock = Any()

    private fun onConnectionChanged(source: PeerTransport, peerId: String, connected: Boolean) {
        serialized {
            // An event the old transport captured before a rebind describes a link that's gone.
            if (source === transport) applyConnectionChange(peerId, connected)
        }
    }

    private fun applyConnectionChange(peerId: String, connected: Boolean) {
        val current = state
        if (connected && matchIsOver()) peersHoldingLastMatch.remove(peerId)
        notifyPeers()
        if (current == null || matchIsOver()) {
            // In the lobby: the match can't start until each side knows the other's dictionaries.
            if (connected) transport.sendToPeer(peerId, lobbyHello())
            return
        }
        if (peerId !in activePhysicalPeers()) return
        if (!connected) {
            disconnectedPeers.add(peerId)
            if (current.status == MatchStatus.IN_PROGRESS) {
                updateState(current.copy(status = MatchStatus.PAUSED_DISCONNECTED))
            }
        } else {
            disconnectedPeers.remove(peerId)
            if (disconnectedPeers.isEmpty() && current.status == MatchStatus.PAUSED_DISCONNECTED) {
                updateState(current.copy(status = MatchStatus.IN_PROGRESS))
            }
        }
    }

    private fun notifyPeers() {
        peersListener?.invoke(connectedPeers())
    }

    private fun handleRulesetSync(fromPeerId: String, msg: PeerMessage.RulesetSync) {
        // A remote ruleset only sets up a new match in the lobby: before the first match, or once the
        // last one is over. While a match is in progress or paused for a disconnect, a remote peer
        // cannot replace its match ID, ruleset or keys.
        if (fromPeerId != profile.publicKeyHex) {
            if (state != null) {
                if (msg.matchId == matchId) return
                if (!matchIsOver()) {
                    // The sender got the final score first. Kept until this peer has it too.
                    if (awaitingFinalRacks && fromPeerId in activePhysicalPeers()) earlyNextMatch = fromPeerId to msg
                    return
                }
            } else {
                // Two phones started a match at the same moment. Every phone keeps the one from the lower
                // peer ID, so they all end up in the same match.
                val creator = setupCreatorPeerId
                if (creator != null && creator < fromPeerId && setupIsAlive()) return
            }
        }
        val candidatePeers = extractPhysicalPeerOrder(msg.seats)
        if (fromPeerId != profile.publicKeyHex &&
            (fromPeerId !in candidatePeers || profile.publicKeyHex !in candidatePeers)
        ) {
            return
        }
        if (!msg.liveRules && needsLiveRules(msg.ruleset)) {
            lastError = "The other player's app is too old for these rules"
            outdatedPeerListener?.invoke(fromPeerId)
            return
        }
        if (state != null) leaveFinishedMatch()
        setupCreatorPeerId = fromPeerId
        setupStartedAtNs = System.nanoTime()
        matchId = msg.matchId
        ruleset = msg.ruleset
        seats = msg.seats
        physicalPeerIds = candidatePeers
        lexiconFor?.let { lexicon = it(msg.ruleset) }
        lexicon.applyOverrides(msg.ruleset.wordOverrides)

        val distribution = LanguageRegistry.resolveTileDistribution(msg.ruleset)
        val expanded = distribution.expandToBagTiles()
        tileCatalog = expanded.associateBy { it.id }
        nextSyntheticSlotId = expanded.size
        releasedKeysBySlot.clear()
        slotKeyHolders.clear()
        reclaimedBlanksBySeat.clear()
        slotOwners.clear()
        deferredDraw = null
        voidablePlay = null
        challengesResolved = 0
        committedSwap = null
        consumedSlotIds.clear()
        resignedPeerIds.clear()
        revealedEndGameRacks.clear()
        earlyRackReveals.clear()
        awaitingFinalRacks = false
        revealedLocalSeats = HashSet()
        swapDrawOutstandingSeats.clear()
        endGameBaseScores = null
        revealsAwaitingKeyShares.clear()
        activeOverrideProposals.clear()
        pokerPeer = MentalPokerPeer(
            peerId = profile.publicKeyHex,
            matchId = msg.matchId,
            totalTiles = expanded.size,
            rng = rng
        )
        activeSwap = null
        deferredSwapTurn = null
        earlySwapSteps.clear()
        earlyTurns.clear()
        earlyChallenges.clear()
        earlySwapAnnounces.clear()
        setupDeck = pokerPeer?.initialPlaintextDeck()
        setupNextStep = 0
        setupAborted = false
        pendingSetupSteps.clear()
        // Steps that arrived before this RulesetSync (the two travel as separate sends, and on some
        // transports from different peers) are replayed now instead of being lost.
        val early = earlySetupSteps.filter { setupMatchIdOf(it.second) == msg.matchId }
        earlySetupSteps.clear()
        for ((from, step) in early) handleSetupStep(from, step)
        // The creator starts the ring itself once its RulesetSync is out; anyone else whose turn is
        // first (or comes up from the replayed steps) goes now.
        if (fromPeerId != profile.publicKeyHex) advanceSetup()
    }

    /** Drops what is left of a finished match that setting up the next one doesn't already reset. */
    private fun leaveFinishedMatch() {
        state = null
        lastError = null
        earlyNextMatch = null
        disconnectedPeers.clear()
        ownSlotIdsBySeat.clear()
        pendingDrawSlotsBySeat.clear()
        slotCiphertexts.clear()
        undrawnSlotQueue.clear()
        pendingSwapActionSeat = null
        pendingSwapReturnedTileIds = emptyList()
    }

    private fun setupMatchIdOf(msg: PeerMessage): String? = when (msg) {
        is PeerMessage.ShuffleDeckStep -> msg.matchId
        is PeerMessage.LockSlotsStep -> msg.matchId
        else -> null
    }

    /**
     * Initial bag setup. Peer k (in [physicalPeerIds] order) shuffles at step k, then locks at step
     * m + k. Each step is broadcast with a proof; every peer verifies the steps in order against its
     * own last verified deck, so no peer can add, drop or duplicate a tile.
     */
    private fun handleSetupStep(fromPeerId: String, msg: PeerMessage) {
        val stepMatchId = setupMatchIdOf(msg) ?: return
        if (state != null && stepMatchId == matchId) return // Never allow resetting an already-initialized match
        if (stepMatchId != matchId || pokerPeer == null) {
            // Possibly ahead of its RulesetSync: keep it (bounded) until that match is set up.
            if (earlySetupSteps.size >= MAX_EARLY_STEPS) earlySetupSteps.removeAt(0)
            earlySetupSteps.add(fromPeerId to msg)
            return
        }
        if (setupAborted) return
        val m = physicalPeerIds.size
        if (m < 2) return
        val (stepIndex, global) = when (msg) {
            is PeerMessage.ShuffleDeckStep -> msg.stepIndex to msg.stepIndex
            is PeerMessage.LockSlotsStep -> msg.stepIndex to m + msg.stepIndex
            else -> return
        }
        if (stepIndex !in 0 until m || fromPeerId != physicalPeerIds[stepIndex]) return
        if (fromPeerId == profile.publicKeyHex || global < setupNextStep) return
        pendingSetupSteps.putIfAbsent(global, fromPeerId to msg)
        advanceSetup()
    }

    private fun setupProofContext(currentMatchId: String, shuffle: Boolean, k: Int, actor: String): String =
        "CW-MP-v1|$currentMatchId|setup|${if (shuffle) "shuffle" else "lock"}|$k|$actor"

    /** Applies verified setup steps in order, taking this peer's own turn when it comes up. */
    private fun advanceSetup() {
        val pp = pokerPeer ?: return
        val currentMatchId = matchId ?: return
        val m = physicalPeerIds.size
        val slotIds = (0 until tileCatalog.size).toList()
        while (state == null && !setupAborted) {
            val deck = setupDeck ?: return
            if (setupNextStep == 2 * m) {
                setupDeck = null
                pendingSetupSteps.clear()
                finalizeInitialLockedBag(slotIds, deck)
                return
            }
            val shuffle = setupNextStep < m
            val k = if (shuffle) setupNextStep else setupNextStep - m
            val actor = physicalPeerIds[k]
            val context = setupProofContext(currentMatchId, shuffle, k, actor)
            if (actor == profile.publicKeyHex) {
                val produced = if (shuffle) {
                    pp.shuffleAndEncryptDeckProven(deck, context)
                } else {
                    pp.applyPerSlotKeysProven(deck, slotIds, context)
                }
                // Advance before sending: a synchronous transport may deliver the next step back inline.
                setupDeck = produced.deck
                setupNextStep++
                val hex = produced.deck.map(HexCodec::bigIntToHex)
                transport.broadcast(
                    if (shuffle) {
                        PeerMessage.ShuffleDeckStep(currentMatchId, k, hex, produced.proof)
                    } else {
                        PeerMessage.LockSlotsStep(currentMatchId, k, slotIds, hex, produced.proof)
                    }
                )
                continue
            }
            val (from, msg) = pendingSetupSteps.remove(setupNextStep) ?: return
            val output = verifyProvenStep(msg, deck, context)
            if (output == null || (msg is PeerMessage.LockSlotsStep && msg.slotIds != slotIds)) {
                setupAborted = true
                setupDeck = null
                pendingSetupSteps.clear()
                reportTileBagViolation(from, "tile bag setup")
                return
            }
            setupDeck = output
            setupNextStep++
        }
    }

    /**
     * Checks a broadcast deck step against [input]: a shuffle step must carry a valid shuffle proof,
     * every other step a valid per-slot proof. Returns the step's deck, or null if it doesn't check out.
     */
    private fun verifyProvenStep(msg: PeerMessage, input: List<BigInteger>, context: String): List<BigInteger>? {
        val (hex, proof, isShuffle) = when (msg) {
            is PeerMessage.ShuffleDeckStep -> Triple(msg.encryptedDeckHex, msg.proof, true)
            is PeerMessage.LockSlotsStep -> Triple(msg.lockedDeckHex, msg.proof, false)
            is PeerMessage.SwapRemaskStep -> Triple(msg.remaskedHex, msg.proof, false)
            is PeerMessage.SwapShuffleStep -> Triple(msg.shuffledHex, msg.proof, true)
            is PeerMessage.SwapLockStep -> Triple(msg.lockedHex, msg.proof, false)
            else -> return null
        }
        if (proof == null || hex.size != input.size) return null
        val output = runCatching { hex.map(HexCodec::hexToBigInt) }.getOrNull() ?: return null
        val valid = if (isShuffle) {
            val decoded = MentalPokerProofs.ShuffleProof.decode(proof, input.size) ?: return null
            MentalPokerProofs.verifyShuffle(context, input, output, decoded)
        } else {
            val decoded = MentalPokerProofs.SlotKeyProof.decode(proof, input.size) ?: return null
            MentalPokerProofs.verifySlotKeys(context, input, output, decoded)
        }
        return if (valid) output else null
    }

    private fun reportTileBagViolation(peerId: String, phase: String) {
        lastError = "Peer ${peerId.take(8)} sent a $phase step that failed verification"
        tileBagViolationListener?.invoke(peerId)
    }

    private fun finalizeInitialLockedBag(slotIds: List<Int>, lockedDeck: List<BigInteger>) {
        val currentRuleset = requireNotNull(ruleset)
        val currentMatchId = requireNotNull(matchId)

        slotCiphertexts.clear()
        undrawnSlotQueue.clear()
        ownSlotIdsBySeat.clear()
        pendingDrawSlotsBySeat.clear()
        consumedSlotIds.clear()

        for (i in slotIds.indices) {
            slotCiphertexts[slotIds[i]] = lockedDeck[i]
            undrawnSlotQueue.addLast(slotIds[i])
        }

        val initialRacks = seats.associate { it.seatIndex to emptyList<Tile>() }
        val initialRackCounts = seats.associate { it.seatIndex to 0 }
        val baseState = MatchEngine.createInitialState(
            matchId = currentMatchId,
            ruleset = currentRuleset,
            seats = seats,
            initialRacks = initialRacks,
            initialRackCounts = initialRackCounts,
            remainingBagCount = undrawnSlotQueue.size
        )
        updateState(baseState)
        peersHoldingLastMatch.clear()
        peersHoldingLastMatch.addAll(physicalPeerIds.filter { it != profile.publicKeyHex })

        // Deal initial Racks to all seats via Mental Poker key sharing
        for (seat in seats) {
            val drawN = minOf(currentRuleset.rackSize, undrawnSlotQueue.size)
            allocateAndRequestDraws(seat.seatIndex, drawN)
        }
    }

    private fun allocateAndRequestDraws(targetSeatIndex: Int, count: Int) {
        if (count <= 0 || undrawnSlotQueue.isEmpty()) return
        val current = state ?: return
        val pp = pokerPeer ?: return

        val drawnSlots = mutableListOf<Int>()
        repeat(minOf(count, undrawnSlotQueue.size)) {
            drawnSlots.add(undrawnSlotQueue.removeFirst())
        }
        for (slotId in drawnSlots) slotOwners[slotId] = targetSeatIndex

        val updatedCounts = current.rackCounts.toMutableMap()
        updatedCounts[targetSeatIndex] = (updatedCounts[targetSeatIndex] ?: 0) + drawnSlots.size
        updateState(current.copy(rackCounts = updatedCounts, remainingBagCount = undrawnSlotQueue.size))

        val ownerPeerId = physicalPeerForSeat(current.seats[targetSeatIndex])
        if (ownerPeerId == profile.publicKeyHex) {
            pendingDrawSlotsBySeat.getOrPut(targetSeatIndex) { mutableListOf() }.addAll(drawnSlots)
            tryDecryptPendingDraws(targetSeatIndex)
        } else {
            // Release our per-slot decryption keys to the drawing peer so ONLY they can decrypt
            val keysHex = drawnSlots.associateWith { slotId ->
                val k = pp.releaseDecryptionKeyForSlot(slotId)
                releasedKeysBySlot.getOrPut(slotId) { HashMap() }[profile.publicKeyHex] = k
                HexCodec.bigIntToHex(k)
            }
            transport.sendToPeer(
                ownerPeerId,
                PeerMessage.DrawKeyShares(current.matchId, targetSeatIndex, keysHex)
            )
            // Also broadcast the public release (Wait: safe because ONLY targetSeatIndex holds its own key,
            // and everyone needs every non-owner's key later to verify played tiles!)
            for (other in activePhysicalPeers()) {
                if (other != profile.publicKeyHex && other != ownerPeerId) {
                    transport.sendToPeer(
                        other,
                        PeerMessage.DrawKeyShares(current.matchId, targetSeatIndex, keysHex)
                    )
                }
            }
        }
    }

    /** Tiles left in the bag for the active player, once the last mover has drawn its owed replacements. */
    private fun bagCountAfterDeferredDraw(current: MatchState): Int =
        current.remainingBagCount - (deferredDraw?.count ?: 0)

    /** The last play was accepted: its mover draws its replacements, and it can't be challenged any more. */
    private fun releaseDeferredDraw(keepChallenge: Boolean = false) {
        val owed = deferredDraw ?: return
        deferredDraw = null
        if (!keepChallenge) state = state?.copy(pendingChallenge = null)
        allocateAndRequestDraws(owed.seatIndex, owed.count)
    }

    /**
     * Tracks a catch-up blank the engine just handed out. Everyone can work out from the scores who gets
     * one, so it is a public tile without a slot, like a blank taken back from the board.
     */
    private fun trackHandicapBlank(firstNewId: Int, after: MatchState): MatchState {
        if (after.nextHandicapTileId <= firstNewId) return after
        val blank = Tile(id = firstNewId, symbol = "", points = 0, isBlank = true)
        tileCatalog = tileCatalog + (blank.id to blank)
        val seatIndex = after.activeSeatIndex
        reclaimedBlanksBySeat.getOrPut(seatIndex) { HashSet() }.add(blank.id)
        // Other phones' racks stay hidden, apart from their size.
        return if (physicalPeerForSeat(after.seats[seatIndex]) == profile.publicKeyHex) after
        else after.copy(racks = after.racks + (seatIndex to emptyList()))
    }

    private fun handleChallenge(fromPeerId: String, msg: PeerMessage.ChallengeBroadcast) {
        if (msg.matchId != matchId) return
        val seat = seats.getOrNull(msg.challengerSeatIndex) ?: return
        if (physicalPeerForSeat(seat) != fromPeerId) return
        val current = state
        if (current?.status == MatchStatus.FINISHED) return
        val nextTurn = current?.turnNumber ?: 1
        val held = msg.turnNumber > nextTurn ||
            (current?.status == MatchStatus.PAUSED_DISCONNECTED && msg.turnNumber == nextTurn)
        if (held) {
            if (msg.turnNumber - nextTurn < MAX_EARLY_TURNS) earlyChallenges.putIfAbsent(msg.turnNumber, fromPeerId to msg)
            return
        }
        applyVerifiedChallenge(fromPeerId, msg, isLocal = false)
    }

    private fun applyVerifiedChallenge(fromPeerId: String, msg: PeerMessage.ChallengeBroadcast, isLocal: Boolean) {
        val current = requireNotNull(state) { "Match not started" }
        require(msg.matchId == current.matchId && msg.turnNumber == current.turnNumber) { "Rejected challenge: wrong turn" }
        require(current.status == MatchStatus.IN_PROGRESS) { "Rejected challenge: match is not in progress" }
        require(activeSwap == null && committedSwap == null) { "Rejected challenge: a Tile Swap has started" }
        val pending = requireNotNull(current.pendingChallenge) { "Rejected challenge: no play to challenge" }
        require(msg.challengerSeatIndex == current.activeSeatIndex && msg.challengerSeatIndex != pending.moverSeatIndex) {
            "Rejected challenge: seat ${msg.challengerSeatIndex} can't challenge now"
        }
        val signer = physicalPeerForSeat(current.seats[msg.challengerSeatIndex])
        require(fromPeerId == signer) { "Rejected challenge: sender does not control seat ${msg.challengerSeatIndex}" }
        if (!isLocal) {
            require(Ed25519.verify(challengePayload(msg), msg.signatureHex.hexToBytes(), signer.hexToBytes())) {
                "Rejected challenge: invalid Ed25519 signature"
            }
        }

        val upheld = pending.unverifiedWords.isNotEmpty()
        // A play that stands draws its tiles now; one that is voided never draws.
        if (upheld) deferredDraw = null else releaseDeferredDraw(keepChallenge = true)
        val judged = requireNotNull(state)
        val outcome = MatchEngine.applyChallenge(judged, msg.challengerSeatIndex, lexicon, msg.timestampEpochMs)
        challengesResolved++
        val play = voidablePlay
        voidablePlay = null
        var next = outcome.newState
        var firstNewHandicapId = judged.nextHandicapTileId
        if (outcome.upheld && play != null) {
            next = takeBackPlay(play, pending, judged, next)
            pending.handicapGrantTileId?.let { revoked ->
                reclaimedBlanksBySeat[pending.handicapGrantSeatIndex]?.remove(revoked)
                firstNewHandicapId = revoked
            }
        }
        updateState(trackHandicapBlank(firstNewHandicapId, next))
        challengeListener?.invoke(
            ChallengeResult(
                matchId = current.matchId,
                challengerSeatIndex = msg.challengerSeatIndex,
                moverSeatIndex = pending.moverSeatIndex,
                upheld = outcome.upheld,
                invalidWords = outcome.invalidWords
            )
        )
    }

    /** Gives a voided play's tiles, and the slots that prove them, back to its mover. */
    private fun takeBackPlay(
        play: VoidablePlay,
        pending: PendingChallenge,
        judged: MatchState,
        reverted: MatchState
    ): MatchState {
        val seatIndex = play.seatIndex
        consumedSlotIds.removeAll(play.slotsByTile.values.toSet())
        if (play.reclaimedBefore.isEmpty()) {
            reclaimedBlanksBySeat.remove(seatIndex)
        } else {
            reclaimedBlanksBySeat[seatIndex] = play.reclaimedBefore.toMutableSet()
        }
        if (physicalPeerForSeat(judged.seats[seatIndex]) != profile.publicKeyHex) return reverted
        ownSlotIdsBySeat.getOrPut(seatIndex) { HashMap() }.putAll(play.slotsByTile)
        // A tile from an earlier draw may have been decrypted since the play; keep it.
        val before = pending.moverRackBeforePlay.orEmpty()
        val beforeIds = before.map { it.id }.toSet()
        val arrivedSince = judged.racks[seatIndex].orEmpty().filter { it.id !in beforeIds && it.id !in play.reclaimedNow }
        return reverted.copy(racks = reverted.racks + (seatIndex to before + arrivedSince))
    }

    private fun handleDrawKeyShares(fromPeerId: String, msg: PeerMessage.DrawKeyShares) {
        if (matchId == null || msg.matchId != matchId) return
        if (fromPeerId !in physicalPeerIds || fromPeerId == profile.publicKeyHex) return
        if (msg.slotKeysHex.size > tileCatalog.size) return
        for ((slotId, hexKey) in msg.slotKeysHex) {
            val key = HexCodec.hexToBigInt(hexKey)
            com.competitivewords.core.crypto.MentalPokerGroup.requireValidExponent(key)
            releasedKeysBySlot.getOrPut(slotId) { HashMap() }.putIfAbsent(fromPeerId, key)
        }
        tryDecryptPendingDraws(msg.targetSeatIndex)
        retryRevealsAwaitingKeyShares()
    }

    private fun tryDecryptPendingDraws(seatIndex: Int) {
        val current = state ?: return
        val pp = pokerPeer ?: return
        val pending = pendingDrawSlotsBySeat[seatIndex] ?: return
        if (pending.isEmpty()) return

        val decryptedTiles = mutableListOf<Tile>()
        val resolvedSlots = mutableListOf<Int>()

        for (slotId in pending) {
            val requiredOtherPeers = keyHoldersFor(slotId).filter { it != profile.publicKeyHex }
            val released = releasedKeysBySlot[slotId].orEmpty()
            if (requiredOtherPeers.all { it in released }) {
                val otherKeys = requiredOtherPeers.map { released.getValue(it) }
                val tileId = pp.decryptOwnDrawnSlot(slotId, slotCiphertexts.getValue(slotId), otherKeys)
                val tile = tileCatalog.getValue(tileId)
                decryptedTiles.add(tile)
                ownSlotIdsBySeat.getOrPut(seatIndex) { HashMap() }[tileId] = slotId
                resolvedSlots.add(slotId)
            }
        }

        if (resolvedSlots.isNotEmpty()) {
            pending.removeAll(resolvedSlots.toSet())
            val newRacks = current.racks.toMutableMap()
            newRacks[seatIndex] = newRacks[seatIndex].orEmpty() + decryptedTiles
            updateState(current.copy(racks = newRacks))
        }
    }

    private fun applyVerifiedSignedTurn(fromPeerId: String, msg: PeerMessage.SignedTurnBroadcast, isLocal: Boolean) {
        val current = requireNotNull(state) { "Match not started" }
        require(msg.matchId == current.matchId) { "Rejected turn: matchId mismatch" }
        require(current.status == MatchStatus.IN_PROGRESS) { "Rejected turn: match is not in progress" }
        val record = msg.record
        val seat = requireNotNull(current.seats.getOrNull(record.seatIndex)) {
            "Rejected turn: invalid seat index ${record.seatIndex}"
        }
        require(record.playerId == seat.playerId) { "Rejected turn: playerId mismatch for seat ${record.seatIndex}" }
        val expectedSignerPubKey = physicalPeerForSeat(seat)
        require(fromPeerId == expectedSignerPubKey) { "Rejected turn: sender does not control seat ${record.seatIndex}" }
        require(record.turnNumber == current.turnNumber) {
            "Rejected Turn #${record.turnNumber}: expected turn #${current.turnNumber}"
        }
        if (record.action !is TurnAction.Resign) {
            require(record.seatIndex == current.activeSeatIndex) {
                "Rejected Turn #${record.turnNumber}: seat ${record.seatIndex} is not active seat ${current.activeSeatIndex}"
            }
        }

        // 1. Verify Ed25519 signature for remote turns
        if (!isLocal) {
            val recordToVerify = record.copy(playerId = record.playerId)
            val sigOk = Ed25519.verify(
                MatchEngine.canonicalTurnPayload(current.matchId, recordToVerify),
                record.signatureHex.hexToBytes(),
                expectedSignerPubKey.hexToBytes()
            )
            require(sigOk) { "Rejected Turn #${record.turnNumber}: invalid Ed25519 signature" }
        }

        if (record.action is TurnAction.TileSwap) {
            require(committedSwap == current.turnNumber to record.action.tileIds.distinct().size) {
                "Rejected Turn #${record.turnNumber}: no matching Tile Swap took place"
            }
        } else if (record.action !is TurnAction.Resign) {
            require(activeSwap == null && committedSwap == null) {
                "Rejected Turn #${record.turnNumber}: a Tile Swap already took this turn"
            }
        }

        when (val action = record.action) {
            is TurnAction.PlayWords -> {
                if (MatchEngine.isGoingOutChallengePending(current)) {
                    // Playing on instead of challenging accepts the play that went out, and the match
                    // ends there: these tiles stay in the rack.
                    updateState(MatchEngine.acceptGoingOutPlay(current))
                    return
                }
                val pp = requireNotNull(pokerPeer)
                val ownerPeer = expectedSignerPubKey
                val explicitPlayedTiles = HashMap<Int, Tile>()
                val playedSlotsThisTurn = HashSet<Int>()
                val expectedDrawCount = minOf(action.placements.size, bagCountAfterDeferredDraw(current))
                require(msg.drawnCount == expectedDrawCount) {
                    "Rejected Turn #${record.turnNumber}: drawnCount ${msg.drawnCount} does not match expected $expectedDrawCount"
                }

                // 2. Cryptographically verify Mental Poker tile ownership for every rack Tile the turn
                // uses: the placed tiles and any tile traded for a blank. Blanks taken back from the
                // board are public and need no proof.
                val heldReclaimed = reclaimedBlanksBySeat[record.seatIndex].orEmpty().toSet()
                for (placement in action.placements) {
                    if (placement.tileId in heldReclaimed) {
                        explicitPlayedTiles[placement.tileId] = tileCatalog.getValue(placement.tileId)
                    }
                }
                for (tileId in tilesNeedingOwnershipProof(current, record.seatIndex, action)) {
                    val slotId = requireNotNull(msg.playedTileSlots[tileId]) {
                        "Missing slot mapping for played tile $tileId"
                    }
                    require(playedSlotsThisTurn.add(slotId)) {
                        "Rejected Turn #${record.turnNumber}: duplicate slot $slotId"
                    }
                    require(slotOwners[slotId] == record.seatIndex) {
                        "Rejected Turn #${record.turnNumber}: slot $slotId was not dealt to seat ${record.seatIndex}"
                    }
                    require(slotId !in consumedSlotIds && slotId !in undrawnSlotQueue) {
                        "Rejected Turn #${record.turnNumber}: slot $slotId already consumed or still undrawn"
                    }
                    val lockedCiphertext = requireNotNull(slotCiphertexts[slotId]) {
                        "Rejected Turn #${record.turnNumber}: unknown slot $slotId"
                    }
                    val revealHex = requireNotNull(msg.playedSlotRevealKeysHex[slotId]) {
                        "Missing ownership proof key for slot $slotId"
                    }
                    val ownerKey = HexCodec.hexToBigInt(revealHex)
                    com.competitivewords.core.crypto.MentalPokerGroup.requireValidExponent(ownerKey)
                    val allKeys = releasedKeysBySlot.getOrPut(slotId) { HashMap() }
                    val holders = keyHoldersFor(slotId)
                    val candidateKeys = HashMap(allKeys)
                    candidateKeys[ownerPeer] = ownerKey
                    if (!isLocal && holders.contains(profile.publicKeyHex) && profile.publicKeyHex != ownerPeer) {
                        candidateKeys.putIfAbsent(profile.publicKeyHex, pp.releaseDecryptionKeyForSlot(slotId))
                    }

                    val verified = pp.verifyPlayedTileOwnership(
                        lockedCiphertext = lockedCiphertext,
                        allPeersRevealedKeys = holders.map {
                            requireNotNull(candidateKeys[it]) {
                                "Rejected Turn #${record.turnNumber}: missing key share for slot $slotId"
                            }
                        },
                        claimedTileId = tileId
                    )
                    require(verified) {
                        "Rejected Turn #${record.turnNumber}: cryptographic Tile ownership proof failed for tile ${tileId} (slot $slotId)"
                    }
                    allKeys[ownerPeer] = ownerKey
                    if (!isLocal && holders.contains(profile.publicKeyHex) && profile.publicKeyHex != ownerPeer) {
                        allKeys.putIfAbsent(profile.publicKeyHex, pp.releaseDecryptionKeyForSlot(slotId))
                    }
                    explicitPlayedTiles[tileId] = tileCatalog.getValue(tileId)
                }

                // 3. Independently validate word legality & exact score via MatchEngine
                val preview = MatchEngine.previewPlay(
                    state = current,
                    seatIndex = record.seatIndex,
                    action = action,
                    lexicon = lexicon,
                    explicitTiles = explicitPlayedTiles
                )
                require(preview is MatchEngine.MovePreviewResult.Valid) {
                    "Rejected Turn #${record.turnNumber}: illegal play ($preview)"
                }
                require(preview.totalScore == record.scoreDelta) {
                    "Rejected Turn #${record.turnNumber}: score mismatch (claimed ${record.scoreDelta}, computed ${preview.totalScore})"
                }

                // The turn is good, so the play before it stands and its mover draws.
                releaseDeferredDraw()
                val accepted = requireNotNull(state)

                consumedSlotIds.addAll(playedSlotsThisTurn)

                // Remove played tiles from local slot map if local
                if (isLocal) {
                    val seatSlots = ownSlotIdsBySeat[record.seatIndex]
                    for (p in action.placements) seatSlots?.remove(p.tileId)
                    for (ex in action.blankExchanges) seatSlots?.remove(ex.rackTileId)
                }
                val reclaimedNow = reclaimedBlankIds(current, action)
                if (reclaimedNow.isNotEmpty() || heldReclaimed.isNotEmpty()) {
                    val placedIds = action.placements.map { it.tileId }.toSet()
                    val stillHeld = (heldReclaimed + reclaimedNow) - placedIds
                    if (stillHeld.isEmpty()) {
                        reclaimedBlanksBySeat.remove(record.seatIndex)
                    } else {
                        reclaimedBlanksBySeat[record.seatIndex] = stillHeld.toMutableSet()
                    }
                }

                // Apply Turn (draws happen right below via Mental Poker key sharing)
                val postPlayState = MatchEngine.applyPlayWords(
                    state = accepted,
                    seatIndex = record.seatIndex,
                    action = action,
                    lexicon = lexicon,
                    drawnReplacementTiles = emptyList(),
                    drawnCountForRemote = 0,
                    explicitPlayedTiles = if (isLocal) null else explicitPlayedTiles,
                    timestampEpochMs = record.timestampEpochMs,
                    signatureHex = record.signatureHex
                )
                val challengeable = postPlayState.pendingChallenge != null
                voidablePlay = if (challengeable) {
                    VoidablePlay(
                        seatIndex = record.seatIndex,
                        slotsByTile = msg.playedTileSlots.filterValues { it in playedSlotsThisTurn },
                        reclaimedBefore = heldReclaimed,
                        reclaimedNow = reclaimedNow
                    )
                } else {
                    null
                }
                val draws = postPlayState.status == MatchStatus.IN_PROGRESS && expectedDrawCount > 0
                if (draws && challengeable) deferredDraw = DeferredDraw(record.seatIndex, expectedDrawCount)
                updateState(trackHandicapBlank(accepted.nextHandicapTileId, postPlayState))
                if (draws && !challengeable) allocateAndRequestDraws(record.seatIndex, expectedDrawCount)
            }
            is TurnAction.Pass -> {
                releaseDeferredDraw()
                voidablePlay = null
                val updated = MatchEngine.applyPass(
                    state = requireNotNull(state),
                    seatIndex = record.seatIndex,
                    timestampEpochMs = record.timestampEpochMs,
                    signatureHex = record.signatureHex
                )
                updateState(trackHandicapBlank(current.nextHandicapTileId, updated))
            }
            is TurnAction.TileSwap -> {
                committedSwap = null
                voidablePlay = null
                val updated = MatchEngine.applyTileSwap(
                    state = current,
                    seatIndex = record.seatIndex,
                    swappedTileIds = action.tileIds,
                    replacementTiles = emptyList(),
                    timestampEpochMs = record.timestampEpochMs,
                    signatureHex = record.signatureHex
                )
                updateState(trackHandicapBlank(current.nextHandicapTileId, updated))
            }
            is TurnAction.Resign -> {
                val updated = MatchEngine.applyResign(
                    state = current,
                    seatIndex = record.seatIndex,
                    timestampEpochMs = record.timestampEpochMs,
                    signatureHex = record.signatureHex
                )
                updateState(updated)
            }
        }
    }

    /**
     * The swapper's peer announces a Tile Swap with its public starting pool. Everyone checks it,
     * then the ring runs three passes (re-mask, shuffle, lock), each step broadcast with a proof and
     * verified by every peer in order.
     */
    private fun handleSwapAnnounce(fromPeerId: String, msg: PeerMessage.SwapRemaskStep) {
        val current = state ?: return
        if (pokerPeer == null) return
        if (current.status != MatchStatus.IN_PROGRESS || msg.matchId != current.matchId) return
        if (msg.swapperSeatIndex != current.activeSeatIndex) {
            // Possibly ahead of the turn before it: keep it until that seat's turn begins here.
            val seat = current.seats.getOrNull(msg.swapperSeatIndex) ?: return
            if (physicalPeerForSeat(seat) == fromPeerId) earlySwapAnnounces[msg.swapperSeatIndex] = fromPeerId to msg
            return
        }
        if (activeSwap != null || committedSwap != null) return
        val bagCount = bagCountAfterDeferredDraw(current)
        if (bagCount < current.ruleset.minBagSizeForSwap) return
        val swapOrder = swapPeerOrderFor(msg.swapperSeatIndex)
        if (swapOrder.size < 2 || fromPeerId != swapOrder.last()) return
        if (msg.returnedSlotIds.size !in 1..minOf(maxRackTiles(current.ruleset), bagCount)) return
        if (msg.poolSlotIds.size != msg.remaskedHex.size || msg.poolSlotIds.size > tileCatalog.size) return
        val undrawn = undrawnSlotQueue.drop(deferredDraw?.count ?: 0)
        if (msg.poolSlotIds != msg.returnedSlotIds + undrawn) return
        if (msg.returnedSlotIds.distinct().size != msg.returnedSlotIds.size) return
        if (msg.returnedSlotIds.any { it in consumedSlotIds || it in undrawnSlotQueue || it !in slotCiphertexts }) return
        if (msg.returnedSlotIds.any { slotOwners[it] != msg.swapperSeatIndex }) return

        // The ring starts from the public bag with departed players' layers removed; anything else
        // would let the swapper inject tiles.
        val expected = msg.poolSlotIds.map { swapPoolCiphertext(it, swapOrder) ?: return }
        val incoming = runCatching { msg.remaskedHex.map(HexCodec::hexToBigInt) }.getOrNull() ?: return
        if (incoming != expected) return

        // Swapping accepts the play before it, so its mover draws before the bag is reshuffled.
        releaseDeferredDraw()
        activeSwap = SwapRun(
            swapperSeatIndex = msg.swapperSeatIndex,
            turnNumber = current.turnNumber,
            returnedSlotIds = msg.returnedSlotIds,
            poolSlotIds = msg.poolSlotIds,
            newSlotIds = List(msg.poolSlotIds.size) { nextSyntheticSlotId + it },
            ring = swapOrder,
            deck = expected
        )
        val early = earlySwapSteps.toList()
        earlySwapSteps.clear()
        for ((from, step) in early) handleSwapStep(from, step)
        advanceSwap()
    }

    /** Most slots a rack can hold: a catch-up blank adds one tile, and playing it draws a real one. */
    private fun maxRackTiles(rules: Ruleset): Int = rules.rackSize + if (rules.handicapBlankDeficit > 0) 1 else 0

    private fun handleSwapStep(fromPeerId: String, msg: PeerMessage) {
        val current = state ?: return
        if (current.status != MatchStatus.IN_PROGRESS) return
        val (stepMatchId, seat, stepIndex, phase) = when (msg) {
            is PeerMessage.SwapRemaskStep -> SwapStepKey(msg.matchId, msg.swapperSeatIndex, msg.stepIndex, 0)
            is PeerMessage.SwapShuffleStep -> SwapStepKey(msg.matchId, msg.swapperSeatIndex, msg.stepIndex, 1)
            is PeerMessage.SwapLockStep -> SwapStepKey(msg.matchId, msg.swapperSeatIndex, msg.stepIndex, 2)
            else -> return
        }
        if (stepMatchId != current.matchId) return
        if (fromPeerId == profile.publicKeyHex) return
        val run = activeSwap
        val belongsToRun = run != null && run.swapperSeatIndex == seat && when (msg) {
            is PeerMessage.SwapRemaskStep -> msg.returnedSlotIds == run.returnedSlotIds && msg.poolSlotIds == run.poolSlotIds
            is PeerMessage.SwapShuffleStep -> msg.poolSlotIds == run.poolSlotIds
            is PeerMessage.SwapLockStep -> msg.newSlotIds == run.newSlotIds
            else -> false
        }
        if (run == null || seat != current.activeSeatIndex || !belongsToRun) {
            // Possibly ahead of its announcement: keep it (bounded) for the next swap that starts.
            if (earlySwapSteps.size >= MAX_EARLY_STEPS) earlySwapSteps.removeAt(0)
            earlySwapSteps.add(fromPeerId to msg)
            return
        }
        val m = run.ring.size
        if (stepIndex !in 0 until m || fromPeerId != run.ring[stepIndex]) return
        val global = phase * m + stepIndex
        if (global < run.nextStep) return
        run.pending.putIfAbsent(global, fromPeerId to msg)
        advanceSwap()
    }

    private data class SwapStepKey(val matchId: String, val seat: Int, val stepIndex: Int, val phase: Int)

    private fun swapProofContext(currentMatchId: String, run: SwapRun, phase: Int, k: Int, actor: String): String =
        "CW-MP-v1|$currentMatchId|swap|${run.turnNumber}|${run.swapperSeatIndex}|${SWAP_PHASES[phase]}|$k|$actor"

    /** Applies verified swap steps in order, taking this peer's own steps when they come up. */
    private fun advanceSwap() {
        while (true) {
            val run = activeSwap ?: return
            val current = state ?: return
            val pp = pokerPeer ?: return
            val m = run.ring.size
            if (run.nextStep == 3 * m) {
                activeSwap = null
                // The old slots went back into the bag; their keys must not play or reveal anything again.
                for (slotId in run.returnedSlotIds) slotOwners.remove(slotId)
                applyNewSwapBagAndDraw(run.swapperSeatIndex, run.newSlotIds, run.deck)
                val deferred = deferredSwapTurn
                deferredSwapTurn = null
                if (deferred != null) {
                    runCatching { applyVerifiedSignedTurn(deferred.first, deferred.second, isLocal = false) }
                        .onFailure { lastError = it.message ?: it.javaClass.simpleName }
                }
                return
            }
            val phase = run.nextStep / m
            val k = run.nextStep % m
            val actor = run.ring[k]
            val context = swapProofContext(current.matchId, run, phase, k, actor)
            if (actor == profile.publicKeyHex) {
                val produced = when (phase) {
                    0 -> pp.remaskSlotsToFreshDeckKeyProven(run.poolSlotIds.zip(run.deck), context)
                    1 -> pp.shuffleRemaskedDeckProven(run.deck, context)
                    else -> pp.applyPerSlotKeysProven(run.deck, run.newSlotIds, context)
                }
                // Advance before sending: a synchronous transport may deliver the next step back inline.
                run.deck = produced.deck
                run.nextStep++
                val hex = produced.deck.map(HexCodec::bigIntToHex)
                transport.broadcast(
                    when (phase) {
                        0 -> PeerMessage.SwapRemaskStep(
                            current.matchId, run.swapperSeatIndex, run.returnedSlotIds, run.poolSlotIds, k, hex, produced.proof
                        )
                        1 -> PeerMessage.SwapShuffleStep(current.matchId, run.swapperSeatIndex, run.poolSlotIds, k, hex, produced.proof)
                        else -> PeerMessage.SwapLockStep(current.matchId, run.swapperSeatIndex, run.newSlotIds, k, hex, produced.proof)
                    }
                )
                continue
            }
            val (from, msg) = run.pending.remove(run.nextStep) ?: return
            val output = verifyProvenStep(msg, run.deck, context)
            if (output == null) {
                activeSwap = null
                deferredSwapTurn = null
                reportTileBagViolation(from, "tile swap")
                return
            }
            run.deck = output
            run.nextStep++
        }
    }

    private fun applyNewSwapBagAndDraw(
        swapperSeatIndex: Int,
        newSlotIds: List<Int>,
        lockedDeck: List<BigInteger>
    ) {
        val current = state ?: return
        pokerPeer?.commitSwapKeys()
        val ring = swapPeerOrderFor(swapperSeatIndex)
        if (ring.toSet() != physicalPeerIds.toSet()) {
            for (id in newSlotIds) slotKeyHolders[id] = ring
        }
        nextSyntheticSlotId = maxOf(nextSyntheticSlotId, (newSlotIds.maxOrNull() ?: 0) + 1)
        undrawnSlotQueue.clear()
        for (i in newSlotIds.indices) {
            slotCiphertexts[newSlotIds[i]] = lockedDeck[i]
            undrawnSlotQueue.addLast(newSlotIds[i])
        }

        val swapCount = newSlotIds.size - (current.remainingBagCount)
        committedSwap = current.turnNumber to swapCount
        if (pendingSwapActionSeat == swapperSeatIndex) {
            val returnedIds = pendingSwapReturnedTileIds
            pendingSwapActionSeat = null
            pendingSwapReturnedTileIds = emptyList()

            // Remove returned tiles from local rack & slot map before drawing replacements
            val returnedSet = returnedIds.toSet()
            val seatSlots = ownSlotIdsBySeat[swapperSeatIndex]
            for (id in returnedIds) seatSlots?.remove(id)
            val newRacks = current.racks.toMutableMap()
            newRacks[swapperSeatIndex] = current.racks[swapperSeatIndex].orEmpty().filterNot { it.id in returnedSet }
            val newCounts = current.rackCounts.toMutableMap()
            newCounts[swapperSeatIndex] = (newCounts[swapperSeatIndex] ?: 0) - returnedIds.size
            updateState(current.copy(racks = newRacks, rackCounts = newCounts, remainingBagCount = undrawnSlotQueue.size))

            // Broadcast signed TileSwap Turn record
            val unsigned = TurnRecord(
                turnNumber = current.turnNumber,
                seatIndex = swapperSeatIndex,
                playerId = current.seats[swapperSeatIndex].playerId,
                action = TurnAction.TileSwap(returnedIds),
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = System.currentTimeMillis()
            )
            val signed = MatchEngine.signTurnRecord(current.matchId, unsigned, profile.privateKeyHex)
            val turnMsg = PeerMessage.SignedTurnBroadcast(current.matchId, signed, challengesResolved = challengesResolved)
            // If this swap ends the match, the rack is revealed only once its replacements are drawn.
            swapDrawOutstandingSeats.add(swapperSeatIndex)
            applyVerifiedSignedTurn(profile.publicKeyHex, turnMsg, isLocal = true)
            transport.broadcast(turnMsg)
        } else {
            val newCounts = current.rackCounts.toMutableMap()
            newCounts[swapperSeatIndex] = ((newCounts[swapperSeatIndex] ?: 0) - swapCount).coerceAtLeast(0)
            updateState(current.copy(rackCounts = newCounts, remainingBagCount = undrawnSlotQueue.size))
        }

        val waitedForDraw = swapDrawOutstandingSeats.remove(swapperSeatIndex)
        if (swapCount > 0) {
            allocateAndRequestDraws(swapperSeatIndex, swapCount)
        } else if (waitedForDraw && awaitingFinalRacks) {
            revealLocalRacksWhenReady()
        }
    }

    private fun handleResignKeyRelease(fromPeerId: String, msg: PeerMessage.ResignKeyRelease) {
        val current = state ?: return
        if (msg.matchId != current.matchId) return
        if (msg.record.action !is TurnAction.Resign) return
        val seat = current.seats.getOrNull(msg.seatIndex) ?: return
        val resigningPeerId = physicalPeerForSeat(seat)
        if (fromPeerId != resigningPeerId) return
        if (msg.record.seatIndex != msg.seatIndex || msg.record.playerId != seat.playerId) return
        if (msg.releasedUndrawnKeysHex.size > tileCatalog.size) return
        if (seat.kind == PlayerKind.HUMAN && !MatchEngine.verifyTurnSignature(current.matchId, msg.record)) {
            return
        }

        // Store all released undrawn keys from the resigning peer so future draws succeed without them!
        for ((slotId, keyHex) in msg.releasedUndrawnKeysHex) {
            val key = HexCodec.hexToBigInt(keyHex)
            com.competitivewords.core.crypto.MentalPokerGroup.requireValidExponent(key)
            releasedKeysBySlot.getOrPut(slotId) { HashMap() }.putIfAbsent(resigningPeerId, key)
        }
        if (msg.releasedUndrawnKeysHex.isNotEmpty()) {
            resignedPeerIds.add(resigningPeerId)
            retryRevealsAwaitingKeyShares()
        }

        // A resignation closes the last play's challenge window, unless that play went out: then the match
        // still waits for the next player's answer. Its mover draws the tiles it is owed.
        if (deferredDraw != null) {
            releaseDeferredDraw()
            voidablePlay = null
        }
        if (msg.seatIndex == current.activeSeatIndex) committedSwap = null
        val updated = MatchEngine.applyResign(
            state = requireNotNull(state),
            seatIndex = msg.seatIndex,
            timestampEpochMs = msg.record.timestampEpochMs,
            signatureHex = msg.record.signatureHex
        )
        updateState(updated)
    }

    private fun handleWordOverrideProposed(fromPeerId: String, msg: PeerMessage.WordOverrideProposed) {
        val current = state ?: return
        if (msg.matchId != current.matchId || current.ruleset.overrideLock) return
        if (msg.proposedByPlayerId != fromPeerId) return
        val isSeatedHuman = current.seats.any {
            it.kind == PlayerKind.HUMAN && it.playerId == fromPeerId && it.seatIndex !in current.resignedSeats
        }
        if (!isSeatedHuman) return
        val proposal = MatchEngine.OverrideProposal(
            proposalId = msg.proposalId,
            word = msg.word,
            isBan = msg.isBan,
            proposedByPlayerId = msg.proposedByPlayerId,
            approvals = setOf(msg.proposedByPlayerId)
        )
        activeOverrideProposals[msg.proposalId] = proposal
        checkAndFinalizeOverrideProposal(msg.proposalId)
    }

    private fun handleWordOverrideVoted(fromPeerId: String, msg: PeerMessage.WordOverrideVoted) {
        val current = state ?: return
        if (msg.matchId != current.matchId) return
        if (msg.voterPlayerId != fromPeerId) return
        val isSeatedHuman = current.seats.any {
            it.kind == PlayerKind.HUMAN && it.playerId == fromPeerId && it.seatIndex !in current.resignedSeats
        }
        if (!isSeatedHuman) return
        val existing = activeOverrideProposals[msg.proposalId] ?: return
        val updated = if (msg.approve) {
            existing.copy(approvals = existing.approvals + msg.voterPlayerId)
        } else {
            existing.copy(rejectedBy = msg.voterPlayerId)
        }
        activeOverrideProposals[msg.proposalId] = updated
        checkAndFinalizeOverrideProposal(msg.proposalId)
    }

    private fun checkAndFinalizeOverrideProposal(proposalId: String) {
        val current = state ?: return
        val proposal = activeOverrideProposals[proposalId] ?: return
        if (proposal.rejectedBy != null) {
            activeOverrideProposals.remove(proposalId)
            updateState(current)
            return
        }
        val activeHumanIds = current.seats
            .filter { it.kind == PlayerKind.HUMAN && it.seatIndex !in current.resignedSeats }
            .map { it.playerId }
            .toSet()
        if (proposal.isUnanimouslyApproved(activeHumanIds)) {
            activeOverrideProposals.remove(proposalId)
            val updated = MatchEngine.applyApprovedWordOverride(current, proposal, lexicon)
            updateState(updated)
        } else {
            // Publish the opened or updated proposal so listeners copy it into UI state.
            updateState(current)
        }
    }

    private fun handleEndGameRackReveal(fromPeerId: String, msg: PeerMessage.EndGameRackReveal) {
        val current = state ?: return
        val pp = pokerPeer ?: return
        if (msg.matchId != current.matchId) return
        val seat = current.seats.getOrNull(msg.seatIndex) ?: return
        val ownerPeer = physicalPeerForSeat(seat)
        if (ownerPeer != fromPeerId) return
        if (msg.rackTileSlots.size > maxRackTiles(current.ruleset)) return
        if (!awaitingFinalRacks) {
            // The owner reached the end first (its last turn may still be on the way): keep the reveal
            // until this peer gets there too.
            if (current.status == MatchStatus.IN_PROGRESS || current.status == MatchStatus.PAUSED_DISCONNECTED) {
                earlyRackReveals[msg.seatIndex] = fromPeerId to msg
            }
            return
        }

        val verifiedTiles = mutableListOf<Tile>()
        val seenSlots = HashSet<Int>()
        for ((tileId, slotId) in msg.rackTileSlots) {
            if (!seenSlots.add(slotId)) return
            if (slotOwners[slotId] != msg.seatIndex) return
            if (slotId in consumedSlotIds || slotId in undrawnSlotQueue) return
            val ciphertext = slotCiphertexts[slotId] ?: return
            val revealHex = msg.rackSlotRevealKeysHex[slotId] ?: return
            val ownerKey = HexCodec.hexToBigInt(revealHex)
            com.competitivewords.core.crypto.MentalPokerGroup.requireValidExponent(ownerKey)
            val candidateKeys = HashMap(releasedKeysBySlot[slotId].orEmpty())
            candidateKeys[ownerPeer] = ownerKey
            val holders = keyHoldersFor(slotId)
            if (holders.contains(profile.publicKeyHex) && profile.publicKeyHex != ownerPeer) {
                candidateKeys.putIfAbsent(profile.publicKeyHex, pp.releaseDecryptionKeyForSlot(slotId))
            }
            val allKeys = holders.map {
                candidateKeys[it] ?: run {
                    // A key share for this slot is still on its way: keep the reveal and retry when it lands.
                    revealsAwaitingKeyShares[msg.seatIndex] = fromPeerId to msg
                    return
                }
            }
            if (!pp.verifyPlayedTileOwnership(ciphertext, allKeys, tileId)) return
            verifiedTiles.add(tileCatalog[tileId] ?: return)
        }
        for (tileId in reclaimedBlanksBySeat[msg.seatIndex].orEmpty()) {
            if (tileId in msg.rackTileSlots) return
            verifiedTiles.add(tileCatalog[tileId] ?: return)
        }
        revealsAwaitingKeyShares.remove(msg.seatIndex)
        revealedEndGameRacks[msg.seatIndex] = verifiedTiles
        completeEndGameIfAllRacksRevealed()
    }

    private fun retryRevealsAwaitingKeyShares() {
        if (!awaitingFinalRacks || revealsAwaitingKeyShares.isEmpty()) return
        val waiting = revealsAwaitingKeyShares.values.toList()
        revealsAwaitingKeyShares.clear()
        for ((from, msg) in waiting) handleEndGameRackReveal(from, msg)
    }

    /**
     * Starts the end-game rack exchange: every peer reveals the racks of the seats it controls with
     * ownership proofs, and the final score is computed only from verified racks, so every peer
     * deducts the same points.
     */
    private fun beginEndGameRackReveal(finished: MatchState) {
        awaitingFinalRacks = true
        state = finished
        val provisionalWentOut = if (finished.endCode == MatchEndCode.PLAYER_EMPTIED_RACK) {
            finished.seats.firstOrNull {
                it.seatIndex !in finished.resignedSeats && (finished.rackCounts[it.seatIndex] ?: 0) == 0
            }?.seatIndex
        } else {
            null
        }
        val provisionalDeltas = MatchEngine.endGameRackScoreDeltas(finished.seats, provisionalWentOut, finished.racks)
        endGameBaseScores = finished.scores.mapValues { (seatIndex, score) -> score - (provisionalDeltas[seatIndex] ?: 0) }
        revealLocalRacksWhenReady()
        val early = earlyRackReveals.values.toList()
        earlyRackReveals.clear()
        for ((from, msg) in early) handleEndGameRackReveal(from, msg)
        completeEndGameIfAllRacksRevealed()
    }

    private fun revealLocalRacksWhenReady() {
        val current = state ?: return
        val pp = pokerPeer ?: return
        for (seat in current.seats) {
            if (seat.seatIndex in current.resignedSeats || seat.seatIndex in revealedLocalSeats) continue
            if (physicalPeerForSeat(seat) != profile.publicKeyHex) continue
            if (seat.seatIndex in swapDrawOutstandingSeats) continue
            // Wait for replacement draws still being decrypted, so the reveal is the whole rack.
            if (pendingDrawSlotsBySeat[seat.seatIndex].orEmpty().isNotEmpty()) continue
            val rack = current.racks[seat.seatIndex].orEmpty()
            if (rack.size != (current.rackCounts[seat.seatIndex] ?: rack.size)) continue
            val slots = ownSlotIdsBySeat[seat.seatIndex].orEmpty()
            val reclaimed = reclaimedBlanksBySeat[seat.seatIndex].orEmpty()
            val tileSlots = rack.filterNot { it.id in reclaimed }.associate { tile -> tile.id to (slots[tile.id] ?: return) }
            val revealKeys = tileSlots.values.associateWith { HexCodec.bigIntToHex(pp.releaseDecryptionKeyForSlot(it)) }
            revealedLocalSeats.add(seat.seatIndex)
            revealedEndGameRacks[seat.seatIndex] = rack
            transport.broadcast(
                PeerMessage.EndGameRackReveal(
                    matchId = current.matchId,
                    seatIndex = seat.seatIndex,
                    rackSlotRevealKeysHex = revealKeys,
                    rackTileSlots = tileSlots
                )
            )
        }
        completeEndGameIfAllRacksRevealed()
    }

    private fun completeEndGameIfAllRacksRevealed() {
        if (!awaitingFinalRacks) return
        val provisional = state ?: return
        val playing = provisional.seats.filter { it.seatIndex !in provisional.resignedSeats }
        for (seat in playing) {
            val revealed = revealedEndGameRacks[seat.seatIndex] ?: return
            if (revealed.size != (provisional.rackCounts[seat.seatIndex] ?: revealed.size)) return
        }
        awaitingFinalRacks = false
        // Undo the deductions the engine made from this peer's partial view of the racks, then score
        // the verified racks. A resigned seat's rack counts as empty on every peer.
        val wentOut = if (provisional.endCode == MatchEndCode.PLAYER_EMPTIED_RACK) {
            playing.firstOrNull { (provisional.rackCounts[it.seatIndex] ?: 0) == 0 }?.seatIndex
        } else {
            null
        }
        // Undo the deductions as they were made, from the racks held when collection began.
        val baseScores = endGameBaseScores ?: run {
            val localDeltas = MatchEngine.endGameRackScoreDeltas(provisional.seats, wentOut, provisional.racks)
            provisional.scores.mapValues { (seatIndex, score) -> score - (localDeltas[seatIndex] ?: 0) }
        }
        endGameBaseScores = null
        val finalRacks = playing.associate { it.seatIndex to revealedEndGameRacks.getValue(it.seatIndex) }
        val final = MatchEngine.finalizeEndGame(
            state = provisional.copy(scores = baseScores),
            wentOutSeatIndex = wentOut,
            reason = provisional.endReason ?: "",
            revealedFinalRacks = finalRacks,
            endCode = provisional.endCode ?: MatchEndCode.FINISHED,
            endActorName = provisional.endActorName
        )
        updateState(final)
    }

    private fun extractPhysicalPeerOrder(seatList: List<PlayerSeat>): List<String> =
        seatList.map { physicalPeerForSeat(it) }.distinct()

    private fun physicalPeerForSeat(seat: PlayerSeat): String =
        if (seat.kind == PlayerKind.AI) requireNotNull(seat.aiRunnerPeerId) { "AI seat requires aiRunnerPeerId" }
        else seat.playerId

    /** Ids of the board blanks this play takes back with Steal the Blank. */
    private fun reclaimedBlankIds(state: MatchState, action: TurnAction.PlayWords): Set<Int> =
        action.blankExchanges.mapNotNull { state.board.placedTiles[it.boardCoord]?.tile?.id }.toSet()

    /**
     * The rack tiles a play must prove it owns: every placed tile except blanks taken back from the
     * board (this turn or earlier), plus each tile traded for a blank.
     */
    private fun tilesNeedingOwnershipProof(state: MatchState, seatIndex: Int, action: TurnAction.PlayWords): List<Int> {
        val publicBlanks = reclaimedBlankIds(state, action) + reclaimedBlanksBySeat[seatIndex].orEmpty()
        return (action.placements.map { it.tileId }.filterNot { it in publicBlanks } +
            action.blankExchanges.map { it.rackTileId }).distinct()
    }

    private fun activePhysicalPeers(): List<String> =
        physicalPeerIds.filter { it !in resignedPeerIds }

    private fun keyHoldersFor(slotId: Int): List<String> = slotKeyHolders[slotId] ?: physicalPeerIds

    /**
     * The ciphertext a Tile Swap ring starts from: the public locked slot with the layers of every
     * key holder outside the ring removed, using the keys they released. Null when a needed key
     * was never released, in which case the swap cannot run.
     */
    private fun swapPoolCiphertext(slotId: Int, ring: List<String>): BigInteger? {
        var ciphertext = slotCiphertexts[slotId] ?: return null
        for (holder in keyHoldersFor(slotId)) {
            if (holder in ring) continue
            val released = releasedKeysBySlot[slotId]?.get(holder) ?: return null
            ciphertext = com.competitivewords.core.crypto.MentalPokerGroup.encrypt(ciphertext, released)
        }
        return ciphertext
    }

    private fun swapPeerOrderFor(swapperSeatIndex: Int): List<String> {
        val current = requireNotNull(state)
        val swapperPeer = physicalPeerForSeat(current.seats[swapperSeatIndex])
        val active = activePhysicalPeers()
        // Non-swapping peers go first so returned slots are re-blinded before swapper touches them
        return active.filter { it != swapperPeer } + active.filter { it == swapperPeer }
    }

    private fun updateState(newState: MatchState) {
        if (awaitingFinalRacks) {
            // Late draws and counts still land while the racks are collected; nobody hears about
            // them until the final score is ready.
            state = newState
            revealLocalRacksWhenReady()
            return
        }
        val previous = state
        if (newState.status == MatchStatus.FINISHED && previous?.status != MatchStatus.FINISHED &&
            newState.endCode in RACK_SCORED_ENDS
        ) {
            beginEndGameRackReveal(newState)
            return
        }
        state = newState
        synchronized(notifyLock) { pendingNotifications.addLast(newState) }
    }

    // Transport callbacks (messages, connection changes) and local commands run one at a time under
    // [connectionLock], so two of them can't both read the old state and overwrite each other. State
    // listeners run after the lock is released, in the order the states were produced, so a listener
    // that takes app locks or calls back into the session can't deadlock against a transport thread.
    private val notifyLock = Any()
    private val pendingNotifications = ArrayDeque<MatchState>()
    private var notifying = false

    private inline fun <T> serialized(block: () -> T): T {
        try {
            return synchronized(connectionLock) {
                try {
                    block()
                } finally {
                    drainEarlyTurns()
                }
            }
        } finally {
            drainNotifications()
        }
    }

    private fun drainNotifications() {
        synchronized(notifyLock) {
            if (notifying) return
            notifying = true
        }
        var released = false
        try {
            while (true) {
                val next = synchronized(notifyLock) {
                    pendingNotifications.removeFirstOrNull().also { if (it == null) { notifying = false; released = true } }
                } ?: return
                // One failing listener must not starve the others or stop later updates.
                for (l in stateListeners) {
                    try {
                        l(next)
                    } catch (e: Exception) {
                        // A failing failure handler must not stop the other listeners either.
                        try {
                            listenerFailureHandler(e)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } finally {
            if (!released) synchronized(notifyLock) { notifying = false }
        }
    }

    /** Reports a state listener that threw; delivery continues to the other listeners. */
    @Volatile
    var listenerFailureHandler: (Exception) -> Unit = { e ->
        System.err.println("P2pMatchSession: state listener failed: ${e.message}")
    }

    // Registered last: a transport may deliver buffered messages synchronously from these calls,
    // and the handlers need every field above (locks, queues) to be initialized.
    init {
        transport.setMessageListener { fromPeer, msg -> onMessage(fromPeer, msg) }
        val initialTransport = transport
        transport.setConnectionListener { peerId, connected -> onConnectionChanged(initialTransport, peerId, connected) }
    }

    companion object {
        /** Capability: plays challenges and the catch-up blank the same way on every phone. */
        const val CAP_LIVE_RULES = "live_rules_2"

        /** Capability: takes another match over the same connection once the last one is over. */
        const val CAP_NEXT_MATCH = "next_match_1"

        /** A setup that has gone this long without finishing no longer keeps another player from starting. */
        private const val SETUP_STALL_NS = 60_000_000_000L

        /** Ends whose final score depends on the racks left in hand. */
        private val RACK_SCORED_ENDS = setOf(MatchEndCode.PLAYER_EMPTIED_RACK, MatchEndCode.CONSECUTIVE_SCORELESS_TURNS)

        /** Step index of the swapper's announcement that opens a Tile Swap. */
        private const val SWAP_ANNOUNCE_STEP = -1

        /** Bag steps kept while waiting for the message that sets them up (up to 4 peers x 3 passes). */
        private const val MAX_EARLY_STEPS = 12

        /** How far ahead of this peer's match a turn may be and still be held. */
        private const val MAX_EARLY_TURNS = 12

        private val SWAP_PHASES = listOf("remask", "shuffle", "lock")
    }
}

