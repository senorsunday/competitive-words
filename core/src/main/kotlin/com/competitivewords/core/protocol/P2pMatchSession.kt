package com.competitivewords.core.protocol

import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.MentalPokerPeer
import com.competitivewords.core.crypto.hexToBytes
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
 */
class P2pMatchSession(
    val profile: PlayerProfile,
    transport: PeerTransport,
    val lexicon: CompositeLexicon,
    val localLexiconChecksums: Map<String, String>,
    private val rng: SecureRandom = SecureRandom()
) {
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
    private var nextSyntheticSlotId: Int = 0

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
     * Announces local Player Profile and installed Lexicon Pack SHA-256 checksums to connected peers.
     */
    fun sendLobbyHello() {
        transport.broadcast(
            PeerMessage.LobbyHello(
                peerId = profile.publicKeyHex,
                displayName = profile.displayName,
                lexiconChecksums = localLexiconChecksums
            )
        )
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
            val peers = extractPhysicalPeerOrder(targetSeats)
            val checksumErrors = verifyLexiconChecksums(targetRuleset, peers)
            require(checksumErrors.isEmpty()) {
                "Lexicon checksum verification failed: ${checksumErrors.joinToString("; ")}"
            }

            val syncMsg = PeerMessage.RulesetSync(newMatchId, targetRuleset, targetSeats)
            handleRulesetSync(profile.publicKeyHex, syncMsg)
            transport.broadcast(syncMsg)

            // Kick off Mental Poker Step 1 (Shuffle) starting with physicalPeerIds[0]
            val pp = requireNotNull(pokerPeer)
            val firstDeck = pp.shuffleAndEncryptDeck(pp.initialPlaintextDeck())
            val stepMsg = PeerMessage.ShuffleDeckStep(
                matchId = newMatchId,
                stepIndex = 0,
                encryptedDeckHex = firstDeck.map(HexCodec::bigIntToHex)
            )
            if (physicalPeerIds.size == 1) {
                // Solo / Pass-and-Play (single physical device)
                val locked = pp.applyPerSlotKeys(firstDeck, firstDeck.indices.toList())
                finalizeInitialLockedBag(firstDeck.indices.toList(), locked)
            } else {
                transport.sendToPeer(physicalPeerIds[1], stepMsg)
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

            val drawnCount = minOf(action.placements.size, current.remainingBagCount)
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
                drawnCount = drawnCount
            )
            applyVerifiedSignedTurn(profile.publicKeyHex, msg, isLocal = true)
            transport.broadcast(msg)
        }
    }

    fun submitLocalPass(seatIndex: Int, timestampEpochMs: Long = System.currentTimeMillis()) {
        serialized {
            val current = requireNotNull(state) { "Match not started" }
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
            val msg = PeerMessage.SignedTurnBroadcast(current.matchId, signed)
            applyVerifiedSignedTurn(profile.publicKeyHex, msg, isLocal = true)
            transport.broadcast(msg)
        }
    }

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
            require(tileIds.isNotEmpty() && current.remainingBagCount >= current.ruleset.minBagSizeForSwap) {
                "Tile Swap preconditions not met"
            }

            val seatSlots = requireNotNull(ownSlotIdsBySeat[seatIndex])
            val reclaimed = reclaimedBlanksBySeat[seatIndex].orEmpty()
            require(tileIds.none { it in reclaimed }) { "A blank taken back from the board can't be swapped" }
            val returnedSlotIds = tileIds.map { requireNotNull(seatSlots[it]) { "Tile $it not in seat $seatIndex's rack" } }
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

            // Order peers so non-swapping peers re-mask BEFORE the swapping peer (zero plaintext exposure)
            val swapOrder = swapPeerOrderFor(seatIndex)
            val firstPeer = swapOrder.first()
            val msg = PeerMessage.SwapRemaskStep(
                matchId = current.matchId,
                swapperSeatIndex = seatIndex,
                returnedSlotIds = returnedSlotIds,
                poolSlotIds = poolSlotIds,
                stepIndex = 0,
                remaskedHex = initialPool.map { HexCodec.bigIntToHex(it.second) }
            )
            if (firstPeer == profile.publicKeyHex) {
                handleSwapRemaskStep(profile.publicKeyHex, msg)
            } else {
                transport.sendToPeer(firstPeer, msg)
            }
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
                            peerChecksums[fromPeerId] = message.lexiconChecksums
                        }
                    }
                    is PeerMessage.RulesetSync -> handleRulesetSync(fromPeerId, message)
                    is PeerMessage.ShuffleDeckStep -> handleShuffleDeckStep(fromPeerId, message)
                    is PeerMessage.LockSlotsStep -> handleLockSlotsStep(fromPeerId, message)
                    is PeerMessage.DrawKeyShares -> handleDrawKeyShares(fromPeerId, message)
                    is PeerMessage.SwapRemaskStep -> handleSwapRemaskStep(fromPeerId, message)
                    is PeerMessage.SwapShuffleStep -> handleSwapShuffleStep(fromPeerId, message)
                    is PeerMessage.SwapLockStep -> handleSwapLockStep(fromPeerId, message)
                    is PeerMessage.SignedTurnBroadcast -> applyVerifiedSignedTurn(fromPeerId, message, isLocal = false)
                    is PeerMessage.ResignKeyRelease -> handleResignKeyRelease(fromPeerId, message)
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

    private val connectionLock = Any()

    private fun onConnectionChanged(source: PeerTransport, peerId: String, connected: Boolean) {
        serialized {
            // An event the old transport captured before a rebind describes a link that's gone.
            if (source === transport) applyConnectionChange(peerId, connected)
        }
    }

    private fun applyConnectionChange(peerId: String, connected: Boolean) {
        val current = state ?: return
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

    /**
     * A shuffle step that arrived before the RulesetSync that sets up its match (the two travel as
     * separate sends, and on some transports from different peers). It is replayed once that match
     * is installed instead of being dropped after the transport already acknowledged it.
     */
    private var earlyShuffleStep: Pair<String, PeerMessage.ShuffleDeckStep>? = null

    private fun handleRulesetSync(fromPeerId: String, msg: PeerMessage.RulesetSync) {
        // A remote ruleset only sets up a new match during lobby setup. Once a match is installed
        // (in progress, paused for a disconnect, or finished) a remote peer cannot replace its match
        // ID, ruleset or keys; a new match uses a new session.
        if (state != null && fromPeerId != profile.publicKeyHex) {
            return
        }
        val candidatePeers = extractPhysicalPeerOrder(msg.seats)
        if (fromPeerId != profile.publicKeyHex && fromPeerId !in candidatePeers) {
            return
        }
        matchId = msg.matchId
        ruleset = msg.ruleset
        seats = msg.seats
        physicalPeerIds = candidatePeers
        lexicon.applyOverrides(msg.ruleset.wordOverrides)

        val distribution = LanguageRegistry.resolveTileDistribution(msg.ruleset)
        val expanded = distribution.expandToBagTiles()
        tileCatalog = expanded.associateBy { it.id }
        nextSyntheticSlotId = expanded.size
        releasedKeysBySlot.clear()
        slotKeyHolders.clear()
        reclaimedBlanksBySeat.clear()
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
        val early = earlyShuffleStep
        earlyShuffleStep = null
        if (early != null && early.second.matchId == msg.matchId) {
            handleShuffleDeckStep(early.first, early.second)
        }
    }

    private fun handleShuffleDeckStep(fromPeerId: String, msg: PeerMessage.ShuffleDeckStep) {
        if (state != null) return // Never allow resetting an already-initialized match
        if (msg.matchId != matchId) {
            // Possibly ahead of its RulesetSync: keep the latest one until that match is set up.
            earlyShuffleStep = fromPeerId to msg
            return
        }
        val pp = pokerPeer ?: return
        val myIndex = physicalPeerIds.indexOf(profile.publicKeyHex)
        if (myIndex <= 0) return
        if (msg.stepIndex != myIndex - 1 || fromPeerId != physicalPeerIds[myIndex - 1]) return
        if (msg.encryptedDeckHex.size != tileCatalog.size) return

        val incoming = msg.encryptedDeckHex.map(HexCodec::hexToBigInt)
        val nextDeck = pp.shuffleAndEncryptDeck(incoming)

        if (myIndex < physicalPeerIds.lastIndex) {
            transport.sendToPeer(
                physicalPeerIds[myIndex + 1],
                PeerMessage.ShuffleDeckStep(msg.matchId, myIndex, nextDeck.map(HexCodec::bigIntToHex))
            )
        } else {
            // Last peer in shuffle ring immediately starts Pass 2 (Per-Slot Locking) at peer 0
            val slotIds = nextDeck.indices.toList()
            val lockMsg = PeerMessage.LockSlotsStep(
                matchId = msg.matchId,
                stepIndex = -1,
                slotIds = slotIds,
                lockedDeckHex = nextDeck.map(HexCodec::bigIntToHex)
            )
            transport.sendToPeer(physicalPeerIds[0], lockMsg)
        }
    }

    private fun handleLockSlotsStep(fromPeerId: String, msg: PeerMessage.LockSlotsStep) {
        if (state != null) return // Never allow resetting an already-initialized match
        if (msg.matchId != matchId) return
        val pp = pokerPeer ?: return
        if (physicalPeerIds.isEmpty()) return
        val myIndex = physicalPeerIds.indexOf(profile.publicKeyHex)
        if (myIndex < 0) return
        if (msg.lockedDeckHex.size != tileCatalog.size || msg.slotIds.size != tileCatalog.size) return
        if (msg.slotIds.distinct().size != msg.slotIds.size) return

        // If stepIndex == physicalPeerIds.lastIndex, this is the final broadcast of the locked bag!
        if (msg.stepIndex == physicalPeerIds.lastIndex) {
            if (fromPeerId != physicalPeerIds.last()) return
            val incoming = msg.lockedDeckHex.map(HexCodec::hexToBigInt)
            for (elem in incoming) com.competitivewords.core.crypto.MentalPokerGroup.requireValidGroupElement(elem)
            finalizeInitialLockedBag(msg.slotIds, incoming)
            return
        }

        val expectedSender = when {
            msg.stepIndex == -1 && myIndex == 0 -> physicalPeerIds.last()
            msg.stepIndex == myIndex - 1 && myIndex > 0 -> physicalPeerIds[myIndex - 1]
            else -> return
        }
        if (fromPeerId != expectedSender) return

        val incoming = msg.lockedDeckHex.map(HexCodec::hexToBigInt)
        val locked = pp.applyPerSlotKeys(incoming, msg.slotIds)
        val outMsg = PeerMessage.LockSlotsStep(
            matchId = msg.matchId,
            stepIndex = myIndex,
            slotIds = msg.slotIds,
            lockedDeckHex = locked.map(HexCodec::bigIntToHex)
        )
        if (myIndex < physicalPeerIds.lastIndex) {
            transport.sendToPeer(physicalPeerIds[myIndex + 1], outMsg)
        } else {
            // Broadcast final locked bag BEFORE dealing initial draws so synchronous peers initialize first
            transport.broadcast(outMsg)
            finalizeInitialLockedBag(msg.slotIds, locked)
        }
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

        when (val action = record.action) {
            is TurnAction.PlayWords -> {
                val pp = requireNotNull(pokerPeer)
                val ownerPeer = expectedSignerPubKey
                val explicitPlayedTiles = HashMap<Int, Tile>()
                val playedSlotsThisTurn = HashSet<Int>()
                val expectedDrawCount = minOf(action.placements.size, current.remainingBagCount)
                require(msg.drawnCount == expectedDrawCount) {
                    "Rejected Turn #${record.turnNumber}: drawnCount ${msg.drawnCount} does not match expected $expectedDrawCount"
                }

                // 2. Cryptographically verify Mental Poker tile ownership for every rack Tile the turn
                // uses: the placed tiles and any tile traded for a blank. Blanks taken back from the
                // board are public and need no proof.
                val heldReclaimed = reclaimedBlanksBySeat[record.seatIndex].orEmpty()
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
                    state = current,
                    seatIndex = record.seatIndex,
                    action = action,
                    lexicon = lexicon,
                    drawnReplacementTiles = emptyList(),
                    drawnCountForRemote = 0,
                    explicitPlayedTiles = if (isLocal) null else explicitPlayedTiles,
                    timestampEpochMs = record.timestampEpochMs,
                    signatureHex = record.signatureHex
                )
                updateState(postPlayState)

                if (postPlayState.status == MatchStatus.IN_PROGRESS && expectedDrawCount > 0) {
                    allocateAndRequestDraws(record.seatIndex, expectedDrawCount)
                }
            }
            is TurnAction.Pass -> {
                val updated = MatchEngine.applyPass(
                    state = current,
                    seatIndex = record.seatIndex,
                    timestampEpochMs = record.timestampEpochMs,
                    signatureHex = record.signatureHex
                )
                updateState(updated)
            }
            is TurnAction.TileSwap -> {
                val updated = MatchEngine.applyTileSwap(
                    state = current,
                    seatIndex = record.seatIndex,
                    swappedTileIds = action.tileIds,
                    replacementTiles = emptyList(),
                    timestampEpochMs = record.timestampEpochMs,
                    signatureHex = record.signatureHex
                )
                updateState(updated)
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

    private fun handleSwapRemaskStep(fromPeerId: String, msg: PeerMessage.SwapRemaskStep) {
        val current = state ?: return
        val pp = pokerPeer ?: return
        if (current.status != MatchStatus.IN_PROGRESS || msg.matchId != current.matchId) return
        if (msg.swapperSeatIndex != current.activeSeatIndex) return
        if (current.remainingBagCount < current.ruleset.minBagSizeForSwap) return
        val swapOrder = swapPeerOrderFor(msg.swapperSeatIndex)
        if (msg.stepIndex !in swapOrder.indices || swapOrder[msg.stepIndex] != profile.publicKeyHex) return
        val expectedSender = if (msg.stepIndex == 0) swapOrder.last() else swapOrder[msg.stepIndex - 1]
        if (fromPeerId != expectedSender) return
        if (msg.returnedSlotIds.size !in 1..current.ruleset.rackSize) return
        if (msg.poolSlotIds.size != msg.remaskedHex.size || msg.poolSlotIds.size > tileCatalog.size) return
        if (msg.poolSlotIds != msg.returnedSlotIds + undrawnSlotQueue.toList()) return
        if (msg.returnedSlotIds.any { it in consumedSlotIds || it in undrawnSlotQueue || it !in slotCiphertexts }) return

        val incoming = msg.remaskedHex.map(HexCodec::hexToBigInt)
        if (msg.stepIndex == 0) {
            // The ring starts from the public bag with departed players' layers removed; anything else
            // would let the swapper inject tiles.
            val expected = msg.poolSlotIds.map { swapPoolCiphertext(it, swapOrder) ?: return }
            if (incoming != expected) return
        }
        val paired = msg.poolSlotIds.zip(incoming)
        val remasked = pp.remaskSlotsToFreshDeckKey(paired)
        val nextStep = msg.stepIndex + 1

        if (nextStep < swapOrder.size) {
            transport.sendToPeer(
                swapOrder[nextStep],
                msg.copy(stepIndex = nextStep, remaskedHex = remasked.map(HexCodec::bigIntToHex))
            )
        } else {
            // Pass 1 complete -> start Pass 2 (Joint Shuffle) at swapOrder[0]
            val shuffleMsg = PeerMessage.SwapShuffleStep(
                matchId = msg.matchId,
                swapperSeatIndex = msg.swapperSeatIndex,
                poolSlotIds = msg.poolSlotIds,
                stepIndex = 0,
                shuffledHex = remasked.map(HexCodec::bigIntToHex)
            )
            if (swapOrder[0] == profile.publicKeyHex) {
                handleSwapShuffleStep(profile.publicKeyHex, shuffleMsg)
            } else {
                transport.sendToPeer(swapOrder[0], shuffleMsg)
            }
        }
    }

    private fun handleSwapShuffleStep(fromPeerId: String, msg: PeerMessage.SwapShuffleStep) {
        val current = state ?: return
        val pp = pokerPeer ?: return
        if (current.status != MatchStatus.IN_PROGRESS || msg.matchId != current.matchId) return
        if (msg.swapperSeatIndex != current.activeSeatIndex) return
        val swapOrder = swapPeerOrderFor(msg.swapperSeatIndex)
        if (msg.stepIndex !in swapOrder.indices || swapOrder[msg.stepIndex] != profile.publicKeyHex) return
        val expectedSender = if (msg.stepIndex == 0) swapOrder.last() else swapOrder[msg.stepIndex - 1]
        if (fromPeerId != expectedSender) return
        if (msg.shuffledHex.size != msg.poolSlotIds.size || msg.shuffledHex.size > tileCatalog.size) return

        val incoming = msg.shuffledHex.map(HexCodec::hexToBigInt)
        val shuffled = pp.shuffleRemaskedDeck(incoming)
        val nextStep = msg.stepIndex + 1

        if (nextStep < swapOrder.size) {
            transport.sendToPeer(
                swapOrder[nextStep],
                msg.copy(stepIndex = nextStep, shuffledHex = shuffled.map(HexCodec::bigIntToHex))
            )
        } else {
            // Pass 2 complete -> start Pass 3 (Fresh Per-Slot Keys) with fresh synthetic slot IDs
            val newSlotIds = List(shuffled.size) { nextSyntheticSlotId + it }
            val lockMsg = PeerMessage.SwapLockStep(
                matchId = msg.matchId,
                swapperSeatIndex = msg.swapperSeatIndex,
                newSlotIds = newSlotIds,
                stepIndex = 0,
                lockedHex = shuffled.map(HexCodec::bigIntToHex)
            )
            if (swapOrder[0] == profile.publicKeyHex) {
                handleSwapLockStep(profile.publicKeyHex, lockMsg)
            } else {
                transport.sendToPeer(swapOrder[0], lockMsg)
            }
        }
    }

    private fun handleSwapLockStep(fromPeerId: String, msg: PeerMessage.SwapLockStep) {
        val current = state ?: return
        val pp = pokerPeer ?: return
        if (current.status != MatchStatus.IN_PROGRESS || msg.matchId != current.matchId) return
        if (msg.swapperSeatIndex != current.activeSeatIndex) return
        if (current.remainingBagCount < current.ruleset.minBagSizeForSwap) return
        val swapOrder = swapPeerOrderFor(msg.swapperSeatIndex)
        if (msg.newSlotIds.size != msg.lockedHex.size || msg.newSlotIds.size > tileCatalog.size) return
        if (msg.newSlotIds.distinct().size != msg.newSlotIds.size) return
        val swapCount = msg.newSlotIds.size - current.remainingBagCount
        if (swapCount !in 1..current.ruleset.rackSize) return
        if (msg.newSlotIds.any { it in slotCiphertexts }) return

        if (msg.stepIndex == swapOrder.size) {
            if (fromPeerId != swapOrder.last()) return
            val incoming = msg.lockedHex.map(HexCodec::hexToBigInt)
            for (elem in incoming) com.competitivewords.core.crypto.MentalPokerGroup.requireValidGroupElement(elem)
            // Final broadcast received by all peers
            applyNewSwapBagAndDraw(msg.swapperSeatIndex, msg.newSlotIds, incoming)
            return
        }

        if (msg.stepIndex !in swapOrder.indices || swapOrder[msg.stepIndex] != profile.publicKeyHex) return
        val expectedSender = if (msg.stepIndex == 0) swapOrder.last() else swapOrder[msg.stepIndex - 1]
        if (fromPeerId != expectedSender) return

        val incoming = msg.lockedHex.map(HexCodec::hexToBigInt)
        val locked = pp.applyPerSlotKeys(incoming, msg.newSlotIds)
        val nextStep = msg.stepIndex + 1
        val outMsg = msg.copy(stepIndex = nextStep, lockedHex = locked.map(HexCodec::bigIntToHex))
        if (nextStep < swapOrder.size) {
            transport.sendToPeer(swapOrder[nextStep], outMsg)
        } else {
            transport.broadcast(outMsg)
            applyNewSwapBagAndDraw(msg.swapperSeatIndex, msg.newSlotIds, locked)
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
            val turnMsg = PeerMessage.SignedTurnBroadcast(current.matchId, signed)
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

        val updated = MatchEngine.applyResign(
            state = current,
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
        if (msg.rackTileSlots.size > current.ruleset.rackSize) return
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
            return synchronized(connectionLock) { block() }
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

    private companion object {
        /** Ends whose final score depends on the racks left in hand. */
        val RACK_SCORED_ENDS = setOf(MatchEndCode.PLAYER_EMPTIED_RACK, MatchEndCode.CONSECUTIVE_SCORELESS_TURNS)
    }
}

