package com.competitivewords.app.ui

import com.competitivewords.app.data.ActiveMatchSnapshot
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.firebase.FirebasePeerTransport
import com.competitivewords.app.firebase.FirestoreMultiplayerRepository
import com.competitivewords.app.firebase.GrowingBoardSessionCodec
import com.competitivewords.app.firebase.ItemModeSessionCodec
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.QuickReactionId
import com.competitivewords.app.firebase.RoomMatchSnapshotDoc
import com.competitivewords.app.firebase.RoomReactionEvent
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerProfile
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import kotlin.random.Random

/**
 * Coordinates Firebase Auth-backed Cloud Multiplayer rooms, async play-at-your-own-pace
 * match snapshots, one-tap cloud rematches, and automatic cloud profile/stats/ruleset backup sync.
 */
class FirebaseSessionCoordinator(
    private val repo: FirestoreMultiplayerRepository?,
    private val storage: LocalStorageRepository,
    private val authenticatedUid: String,
    private val scope: CoroutineScope
) {
    private var myRoomsObserverJob: Job? = null
    private var openRoomsObserverJob: Job? = null
    private var asyncRoomObserverJob: Job? = null
    private var asyncSnapshotObserverJob: Job? = null
    private var reactionObserverJob: Job? = null
    private var lastObservedReactionId: String? = null
    private var firebaseTransport: FirebasePeerTransport? = null
    private var lastMemberCount: Int = 0
    private var cloudBackupUploadJob: Job? = null

    val isEnabled: Boolean
        get() = repo != null && authenticatedUid.isNotBlank()

    fun startAccountObservers(
        profile: PlayerProfile,
        onMyRoomsChanged: (List<MultiplayerRoomDoc>) -> Unit,
        onOpenRoomsChanged: (List<MultiplayerRoomDoc>) -> Unit,
        onCloudBackupRestored: (sectionsMerged: Int) -> Unit,
        onCloudSyncStatusChanged: (syncing: Boolean, syncedEpochMs: Long?, error: String?) -> Unit
    ) {
        val activeRepo = repo ?: return
        if (authenticatedUid.isBlank()) return

        scope.launch {
            activeRepo.syncUserProfile(
                displayName = profile.displayName,
                peerId = profile.publicKeyHex,
                avatarColorHex = profile.avatarColorHex
            )
            // Automatically merge any existing cloud backup on sign-in, then upload latest state
            onCloudSyncStatusChanged(true, null, null)
            val loadResult = activeRepo.loadUserCloudBackup()
            loadResult.onSuccess { backupDoc ->
                if (backupDoc != null && backupDoc.payloadJson.isNotBlank()) {
                    val localHistoryEmpty = withContext(Dispatchers.IO) { storage.loadHistory().isEmpty() }
                    val merged = withContext(Dispatchers.IO) {
                        storage.mergeCloudBackupJson(
                            rawJson = backupDoc.payloadJson,
                            localPlayerId = profile.publicKeyHex,
                            overwriteSettings = localHistoryEmpty
                        )
                    }
                    val mergeError = merged.exceptionOrNull()
                    if (mergeError != null) {
                        // The backup was found but couldn't be applied: report it and keep the old sync time.
                        onCloudSyncStatusChanged(false, null, mergeError.localizedMessage ?: mergeError.javaClass.simpleName)
                        return@onSuccess
                    }
                    merged.getOrNull()?.let { sections ->
                        if (sections > 0) onCloudBackupRestored(sections)
                    }
                }
                // No backup in the cloud is not a sync: report no timestamp so the UI doesn't
                // show a confirmed backup. A real upload records its own time.
                val ts = backupDoc?.let { it.updatedAt?.toDate()?.time ?: System.currentTimeMillis() }
                onCloudSyncStatusChanged(false, ts, null)
            }.onFailure { err ->
                onCloudSyncStatusChanged(false, null, err.localizedMessage)
            }
        }

        myRoomsObserverJob?.cancel()
        myRoomsObserverJob = scope.launch {
            activeRepo.observeMyRooms(authenticatedUid).collect { rooms ->
                onMyRoomsChanged(rooms)
            }
        }

        openRoomsObserverJob?.cancel()
        openRoomsObserverJob = scope.launch {
            activeRepo.observeOpenRooms().collect { rooms ->
                onOpenRoomsChanged(rooms)
            }
        }
    }

    fun syncProfileUpdate(profile: PlayerProfile) {
        val activeRepo = repo ?: return
        if (authenticatedUid.isBlank()) return
        scope.launch {
            activeRepo.syncUserProfile(
                displayName = profile.displayName,
                peerId = profile.publicKeyHex,
                avatarColorHex = profile.avatarColorHex
            )
        }
    }

    fun scheduleCloudBackupUpload(
        profile: PlayerProfile,
        matchesPlayed: Int,
        wins: Int,
        customRulesetCount: Int,
        onSyncStatusChanged: (syncing: Boolean, syncedEpochMs: Long?, error: String?) -> Unit
    ) {
        val activeRepo = repo ?: return
        if (authenticatedUid.isBlank()) return
        cloudBackupUploadJob?.cancel()
        cloudBackupUploadJob = scope.launch {
            onSyncStatusChanged(true, null, null)
            val json = withContext(Dispatchers.IO) { storage.exportCompactCloudBackupJson() }
            val summary = "${profile.displayName.take(24)} • ${wins}W/${matchesPlayed}G • $customRulesetCount rulesets"
            val result = activeRepo.saveUserCloudBackup(
                payloadJson = json,
                summaryLabel = summary,
                matchesPlayed = matchesPlayed,
                wins = wins,
                customRulesetCount = customRulesetCount
            )
            result.onSuccess {
                onSyncStatusChanged(false, System.currentTimeMillis(), null)
            }.onFailure { err ->
                onSyncStatusChanged(false, null, err.localizedMessage ?: "Cloud backup failed")
            }
        }
    }

    suspend fun restoreCloudBackupNow(
        localPlayerId: String,
        overwriteSettings: Boolean = true
    ): Result<Int> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        val loaded = activeRepo.loadUserCloudBackup()
        return loaded.fold(
            onSuccess = { doc ->
                if (doc == null || doc.payloadJson.isBlank()) {
                    Result.success(0)
                } else {
                    withContext(Dispatchers.IO) {
                        storage.mergeCloudBackupJson(
                            rawJson = doc.payloadJson,
                            localPlayerId = localPlayerId,
                            overwriteSettings = overwriteSettings
                        )
                    }
                }
            },
            onFailure = { Result.failure(it) }
        )
    }

    suspend fun createRoom(
        hostDisplayName: String,
        hostPeerId: String,
        ruleset: Ruleset,
        maxPlayers: Int = 4
    ): Result<MultiplayerRoomDoc> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        return activeRepo.createRoom(hostDisplayName, hostPeerId, ruleset, maxPlayers)
    }

    suspend fun joinRoomByCode(
        rawCode: String,
        displayName: String,
        peerId: String
    ): Result<MultiplayerRoomDoc> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        return activeRepo.joinRoomByCode(rawCode, displayName, peerId)
    }

    suspend fun joinRoomById(
        roomId: String,
        displayName: String,
        peerId: String
    ): Result<MultiplayerRoomDoc> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        return activeRepo.joinRoomById(roomId, displayName, peerId)
    }

    suspend fun startRoomMatch(
        room: MultiplayerRoomDoc,
        matchId: String,
        ruleset: Ruleset
    ): Result<Unit> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        val firstMember = room.members.firstOrNull()
        val initialScores = room.members.joinToString(" • ") { "${it.displayName}: 0" }
        return activeRepo.startRoomMatch(
            roomId = room.id,
            matchId = matchId,
            ruleset = ruleset,
            activeTurnUid = firstMember?.uid.orEmpty(),
            activeTurnName = firstMember?.displayName.orEmpty(),
            scoresSummary = initialScores
        )
    }

    fun attachLiveRoomTransport(
        room: MultiplayerRoomDoc,
        localPeerId: String,
        onRoomUpdated: (room: MultiplayerRoomDoc?, memberCountChanged: Boolean) -> Unit,
        onTransportError: (String) -> Unit
    ): FirebasePeerTransport? {
        val activeRepo = repo ?: return null
        detachRoomObserversOnly()
        lastMemberCount = room.memberUids.size
        val transport = FirebasePeerTransport(
            repo = activeRepo,
            roomId = room.id,
            localUid = authenticatedUid,
            localPeerId = localPeerId,
            initialMemberUids = room.memberUids,
            initialUidToPeerId = room.members
                .filter { it.uid.isNotBlank() && it.peerId.isNotBlank() }
                .associate { it.uid to it.peerId },
            onRoomUpdated = { updatedRoom ->
                if (updatedRoom == null) {
                    firebaseTransport?.close()
                    firebaseTransport = null
                    lastMemberCount = 0
                    onRoomUpdated(null, false)
                } else {
                    val countChanged = updatedRoom.memberUids.size != lastMemberCount
                    lastMemberCount = updatedRoom.memberUids.size
                    onRoomUpdated(updatedRoom, countChanged)
                }
            },
            onTransportError = onTransportError
        )
        firebaseTransport = transport
        return transport
    }

    /**
     * Attaches real-time room + snapshot listeners for an Async "Play at Your Own Pace" cloud match.
     * Supports resuming an existing in-progress or finished cloud room even after app restart
     * or switching devices, and automatically delivers opponent moves and one-tap rematches.
     */
    fun attachAsyncRoomObservers(
        roomId: String,
        onRoomChanged: (MultiplayerRoomDoc?) -> Unit,
        onSnapshotReceived: (RoomMatchSnapshotDoc) -> Unit,
        onReactionReceived: (RoomReactionEvent) -> Unit = {}
    ) {
        val activeRepo = repo ?: return
        detachRoomObserversOnly()
        asyncRoomObserverJob = scope.launch {
            activeRepo.observeRoom(roomId).collect { updated ->
                onRoomChanged(updated)
            }
        }
        asyncSnapshotObserverJob = scope.launch {
            activeRepo.observeRoomSnapshot(roomId).collect { snapDoc ->
                if (snapDoc != null && snapDoc.snapshotJson.isNotBlank()) {
                    onSnapshotReceived(snapDoc)
                }
            }
        }
        attachReactionObserver(roomId, onReactionReceived)
    }

    fun attachReactionObserver(
        roomId: String,
        onReactionReceived: (RoomReactionEvent) -> Unit
    ) {
        val activeRepo = repo ?: return
        if (authenticatedUid.isBlank() || roomId.isBlank()) return
        reactionObserverJob?.cancel()
        lastObservedReactionId = null
        val attachTimeMs = System.currentTimeMillis()
        reactionObserverJob = scope.launch {
            activeRepo.observeRoomReactions(roomId, authenticatedUid).collect { event ->
                if (event == null || event.id == lastObservedReactionId) return@collect
                lastObservedReactionId = event.id
                // Ignore stale historical reactions older than 20 seconds on initial attach
                if (event.createdEpochMs >= attachTimeMs - 20_000L) {
                    onReactionReceived(event)
                }
            }
        }
    }

    suspend fun sendRoomReaction(
        room: MultiplayerRoomDoc,
        senderPeerId: String,
        senderName: String,
        reactionId: QuickReactionId
    ): Result<Unit> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        return activeRepo.sendRoomReaction(
            roomId = room.id,
            memberUids = room.memberUids,
            senderPeerId = senderPeerId,
            senderName = senderName,
            reactionId = reactionId
        )
    }

    suspend fun loadRoomAndRawSnapshot(roomId: String): Result<Pair<MultiplayerRoomDoc, RoomMatchSnapshotDoc?>> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        val roomRes = activeRepo.getRoom(roomId)
        val room = roomRes.getOrElse { return Result.failure(it) }
            ?: return Result.failure(IllegalStateException("Room no longer exists."))
        val snapDoc = activeRepo.loadRoomSnapshot(roomId).getOrNull()
        return Result.success(room to snapDoc)
    }

    suspend fun loadRoomAndSnapshot(roomId: String): Result<Pair<MultiplayerRoomDoc, ActiveMatchSnapshot?>> {
        val loaded = loadRoomAndRawSnapshot(roomId).getOrElse { return Result.failure(it) }
        val (room, snapDoc) = loaded
        val decoded = snapDoc?.snapshotJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                LocalStorageRepository.decodeActiveMatchSnapshot(JSONObject(raw), allowFinished = true)
            }.getOrNull()
        }
        return Result.success(room to decoded)
    }

    /**
     * Persists an Item Mode multiplayer session snapshot to `/rooms/{roomId}/snapshots/latest`
     * and updates `/rooms/{roomId}` turn metadata so all room members sync seamlessly.
     */
    fun publishItemModeCloudState(
        room: MultiplayerRoomDoc,
        session: ItemModeEngine.ItemModeSession
    ) {
        val activeRepo = repo ?: return
        if (authenticatedUid.isBlank() || room.id.isBlank()) return
        val activeSeat = session.activeSeat()
        val activeUid = resolveUidForSeat(room, activeSeat)
        val scoresSummary = session.seats.joinToString(" • ") { seat ->
            "${seat.displayName.take(16)}: ${session.scores[seat.seatIndex] ?: 0}"
        }.take(200)
        val rev = ItemModeSessionCodec.syncRevision(session)
        val json = ItemModeSessionCodec.encode(session)
        val statusStr = if (session.isFinished) MatchStatus.FINISHED.name else MatchStatus.IN_PROGRESS.name

        scope.launch {
            // A rejected snapshot (stale match or revision) means the room metadata is stale too.
            val saved = activeRepo.saveRoomSnapshot(
                roomId = room.id,
                memberUids = room.memberUids,
                matchId = session.sessionId,
                turnNumber = rev,
                activeTurnUid = if (session.isFinished) "" else activeUid,
                activeTurnName = if (session.isFinished) "" else activeSeat.displayName,
                status = statusStr,
                scoresSummary = scoresSummary,
                snapshotJson = json
            )
            if (saved.isFailure) return@launch
            if (session.isFinished) {
                activeRepo.markRoomFinished(
                    roomId = room.id,
                    expectedMatchId = session.sessionId,
                    turnNumber = rev,
                    scoresSummary = scoresSummary
                )
            } else {
                activeRepo.updateRoomTurnProgress(
                    roomId = room.id,
                    expectedMatchId = session.sessionId,
                    activeTurnUid = activeUid,
                    activeTurnName = activeSeat.displayName,
                    turnNumber = rev,
                    scoresSummary = scoresSummary,
                    finished = false
                )
            }
        }
    }

    /**
     * Persists a Growing Board multiplayer session snapshot (Normal or Hard Mode) to
     * `/rooms/{roomId}/snapshots/latest` and updates `/rooms/{roomId}` turn metadata.
     */
    fun publishGrowingBoardCloudState(
        room: MultiplayerRoomDoc,
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ) {
        val activeRepo = repo ?: return
        if (authenticatedUid.isBlank() || room.id.isBlank()) return
        val activeSeat = session.activeSeat()
        val activeUid = resolveUidForSeat(room, activeSeat)
        val scoresSummary = GrowingBoardSessionCodec.buildScoresSummary(session)
        val rev = GrowingBoardSessionCodec.syncRevision(session)
        val json = GrowingBoardSessionCodec.encode(session)
        val statusStr = if (session.isFinished) MatchStatus.FINISHED.name else MatchStatus.IN_PROGRESS.name

        scope.launch {
            // A rejected snapshot (stale match or revision) means the room metadata is stale too.
            val saved = activeRepo.saveRoomSnapshot(
                roomId = room.id,
                memberUids = room.memberUids,
                matchId = session.sessionId,
                turnNumber = rev,
                activeTurnUid = if (session.isFinished) "" else activeUid,
                activeTurnName = if (session.isFinished) "" else activeSeat.displayName,
                status = statusStr,
                scoresSummary = scoresSummary,
                snapshotJson = json
            )
            if (saved.isFailure) return@launch
            if (session.isFinished) {
                activeRepo.markRoomFinished(
                    roomId = room.id,
                    expectedMatchId = session.sessionId,
                    turnNumber = rev,
                    scoresSummary = scoresSummary
                )
            } else {
                activeRepo.updateRoomTurnProgress(
                    roomId = room.id,
                    expectedMatchId = session.sessionId,
                    activeTurnUid = activeUid,
                    activeTurnName = activeSeat.displayName,
                    turnNumber = rev,
                    scoresSummary = scoresSummary,
                    finished = false
                )
            }
        }
    }

    /**
     * Persists the latest cloud match turn state to `/rooms/{roomId}/snapshots/latest`
     * and updates `/rooms/{roomId}` turn metadata so Home Screen & Lobby immediately show
     * "Your Turn" / standings across all devices.
     */
    fun publishCloudMatchState(
        room: MultiplayerRoomDoc,
        state: MatchState,
        remainingBagTiles: List<Tile>,
        initialBagTiles: List<Tile>
    ) {
        val activeRepo = repo ?: return
        if (authenticatedUid.isBlank() || room.id.isBlank()) return
        val bagForAsync = remainingBagTiles.ifEmpty {
            reconstructUnseenBagTiles(state)
        }
        val activeSeat = state.activePlayerSeat
        val activeUid = resolveUidForSeat(room, activeSeat)
        val scoresSummary = formatScoresSummary(state)
        val snapshot = ActiveMatchSnapshot(
            state = state,
            remainingBagTiles = bagForAsync,
            savedEpochMs = System.currentTimeMillis(),
            initialBagTiles = initialBagTiles,
            isReplay = false,
            connectionModeName = ConnectionMode.FIREBASE_CLOUD.name,
            dailyIsoDate = null
        )
        val json = LocalStorageRepository.encodeActiveMatchSnapshot(snapshot).toString()

        scope.launch {
            // A rejected snapshot (stale match or revision) means the room metadata is stale too.
            val saved = activeRepo.saveRoomSnapshot(
                roomId = room.id,
                memberUids = room.memberUids,
                matchId = state.matchId,
                turnNumber = state.turnNumber,
                activeTurnUid = if (state.status == MatchStatus.FINISHED) "" else activeUid,
                activeTurnName = if (state.status == MatchStatus.FINISHED) "" else activeSeat.displayName,
                status = state.status.name,
                scoresSummary = scoresSummary,
                snapshotJson = json
            )
            if (saved.isFailure) return@launch
            if (state.status == MatchStatus.FINISHED) {
                activeRepo.markRoomFinished(
                    roomId = room.id,
                    expectedMatchId = state.matchId,
                    turnNumber = state.turnNumber,
                    scoresSummary = scoresSummary
                )
            } else {
                activeRepo.updateRoomTurnProgress(
                    roomId = room.id,
                    expectedMatchId = state.matchId,
                    activeTurnUid = activeUid,
                    activeTurnName = activeSeat.displayName,
                    turnNumber = state.turnNumber,
                    scoresSummary = scoresSummary,
                    finished = false
                )
            }
        }
    }

    /**
     * One-Tap Cloud Rematch: creates a brand-new shuffled game for the same room members,
     * transitions `/rooms/{roomId}` from FINISHED -> IN_PROGRESS with a fresh matchId,
     * and publishes turn 0 to `/rooms/{roomId}/snapshots/latest`.
     */
    suspend fun startOneTapCloudRematch(
        room: MultiplayerRoomDoc,
        ruleset: Ruleset
    ): Result<Triple<MatchState, List<Tile>, List<Tile>>> {
        val activeRepo = repo ?: return Result.failure(IllegalStateException("Not signed in"))
        if (room.members.size !in 2..4) {
            return Result.failure(IllegalStateException("Need 2–4 players in room for a rematch."))
        }
        val newMatchId = UUID.randomUUID().toString()
        val seats = room.members.mapIndexed { idx, member ->
            PlayerSeat(
                seatIndex = idx,
                playerId = member.peerId,
                displayName = member.displayName,
                kind = PlayerKind.HUMAN
            )
        }
        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val initialBag = dist.expandToBagTiles().shuffled(Random.Default)
        val bagQueue = ArrayDeque(initialBag)
        val racks = mutableMapOf<Int, List<Tile>>()
        val counts = mutableMapOf<Int, Int>()
        for (seat in seats) {
            val drawn = buildList {
                repeat(minOf(ruleset.rackSize, bagQueue.size)) { add(bagQueue.removeFirst()) }
            }
            racks[seat.seatIndex] = drawn
            counts[seat.seatIndex] = drawn.size
        }
        val remainingBag = bagQueue.toList()
        val initialState = MatchEngine.createInitialState(
            matchId = newMatchId,
            ruleset = ruleset,
            seats = seats,
            initialRacks = racks,
            initialRackCounts = counts,
            remainingBagCount = remainingBag.size
        )
        val firstMember = room.members.first()
        val scoresSummary = formatScoresSummary(initialState)
        val snapshot = ActiveMatchSnapshot(
            state = initialState,
            remainingBagTiles = remainingBag,
            savedEpochMs = System.currentTimeMillis(),
            initialBagTiles = initialBag,
            isReplay = false,
            connectionModeName = ConnectionMode.FIREBASE_CLOUD.name,
            dailyIsoDate = null
        )
        val rematchRes = activeRepo.rematchRoom(
            roomId = room.id,
            memberUids = room.memberUids,
            newMatchId = newMatchId,
            activeTurnUid = firstMember.uid,
            activeTurnName = firstMember.displayName,
            scoresSummary = scoresSummary,
            nextRematchCount = (room.rematchCount + 1).coerceAtLeast(1),
            snapshotStatus = MatchStatus.IN_PROGRESS.name,
            snapshotJson = LocalStorageRepository.encodeActiveMatchSnapshot(snapshot).toString()
        )
        rematchRes.onFailure { return Result.failure(it) }

        return Result.success(Triple(initialState, remainingBag, initialBag))
    }

    fun leaveRoom(room: MultiplayerRoomDoc?) {
        detachRoomObserversOnly()
        if (room != null && room.status == RoomStatus.WAITING && repo != null) {
            scope.launch {
                repo.leaveWaitingRoom(room.id)
            }
        }
    }

    fun detachRoomObserversOnly() {
        asyncRoomObserverJob?.cancel()
        asyncRoomObserverJob = null
        asyncSnapshotObserverJob?.cancel()
        asyncSnapshotObserverJob = null
        reactionObserverJob?.cancel()
        reactionObserverJob = null
        lastObservedReactionId = null
        firebaseTransport?.close()
        firebaseTransport = null
        lastMemberCount = 0
    }

    fun prepareForSignOut() {
        myRoomsObserverJob?.cancel()
        myRoomsObserverJob = null
        openRoomsObserverJob?.cancel()
        openRoomsObserverJob = null
        cloudBackupUploadJob?.cancel()
        cloudBackupUploadJob = null
        detachRoomObserversOnly()
    }

    companion object {
        fun formatScoresSummary(state: MatchState): String =
            state.seats.joinToString(" • ") { seat ->
                "${seat.displayName.take(16)}: ${state.scores[seat.seatIndex] ?: 0}"
            }.take(200)

        fun resolveUidForSeat(room: MultiplayerRoomDoc, seat: PlayerSeat): String {
            room.members.firstOrNull { it.peerId == seat.playerId }?.let { return it.uid }
            return room.members.getOrNull(seat.seatIndex)?.uid.orEmpty()
        }

        fun resolveLocalSeatIndex(
            room: MultiplayerRoomDoc?,
            match: MatchState,
            localUid: String,
            localPeerId: String
        ): Int? {
            match.seats.firstOrNull { it.playerId == localPeerId }?.let { return it.seatIndex }
            if (room != null && localUid.isNotBlank()) {
                val memberIndex = room.members.indexOfFirst { it.uid == localUid }
                if (memberIndex in match.seats.indices) {
                    val memberPeerId = room.members[memberIndex].peerId
                    match.seats.firstOrNull { it.playerId == memberPeerId }?.let { return it.seatIndex }
                    return match.seats[memberIndex].seatIndex
                }
            }
            return null
        }

        /**
         * If an async snapshot originated from a live Mental Poker session where localBagTiles
         * were not stored in plaintext, deterministically reconstructs the remaining unseen
         * bag tiles by subtracting placed board tiles and known rack tiles from the ruleset pool.
         */
        fun reconstructUnseenBagTiles(state: MatchState): List<Tile> {
            val allTiles = LanguageRegistry.resolveTileDistribution(state.ruleset).expandToBagTiles()
            val usedIds = HashSet<Int>()
            state.board.placedTiles.values.forEach { usedIds.add(it.tile.id) }
            state.racks.values.forEach { rack -> rack.forEach { usedIds.add(it.id) } }
            val unseen = allTiles.filterNot { it.id in usedIds }
            val seededRandom = Random(state.matchId.hashCode().toLong() xor state.turnNumber.toLong())
            return unseen.shuffled(seededRandom).take(state.remainingBagCount.coerceAtLeast(0))
        }
    }
}
