package com.competitivewords.app.firebase

import android.content.Context
import com.competitivewords.app.R
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.protocol.PeerMessage
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

class FirestoreMultiplayerRepository(
    context: Context,
    private val turnAlerts: TurnAlertSender = TurnAlertSender.shared
) : RoomTransportBackend {

    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(
        context.getString(R.string.firestore_database_id)
    )

    private val rng = SecureRandom()

    private fun requireUserId(): String {
        val uid = Firebase.auth.currentUser?.uid
        check(!uid.isNullOrBlank()) { "Must be signed in with Google to use online multiplayer." }
        return uid
    }

    suspend fun syncUserProfile(
        displayName: String,
        peerId: String,
        avatarColorHex: Long
    ): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val path = "users/$uid"
        val docRef = db.collection("users").document(uid)
        return try {
            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    FirestorePayloadBuilders.buildUserUpdateMap(
                        displayName = displayName,
                        peerId = peerId,
                        avatarColorHex = avatarColorHex
                    )
                ).await()
            } else {
                docRef.set(
                    FirestorePayloadBuilders.buildUserCreateMap(
                        uid = uid,
                        displayName = displayName,
                        peerId = peerId,
                        avatarColorHex = avatarColorHex
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ---- Cloud Backup Sync (/users/{uid}/backups/profile_sync) ----

    suspend fun saveUserCloudBackup(
        payloadJson: String,
        summaryLabel: String,
        matchesPlayed: Int,
        wins: Int,
        customRulesetCount: Int
    ): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        if (payloadJson.length > FirestorePayloadBuilders.MAX_BACKUP_JSON_CHARS) {
            return Result.failure(IllegalArgumentException("Cloud backup payload exceeds safe size limit."))
        }
        val path = "users/$uid/backups/$PROFILE_BACKUP_DOC_ID"
        val ref = db.collection("users").document(uid).collection("backups").document(PROFILE_BACKUP_DOC_ID)
        return try {
            ref.set(
                FirestorePayloadBuilders.buildUserBackupMap(
                    uid = uid,
                    payloadJson = payloadJson,
                    summaryLabel = summaryLabel,
                    matchesPlayed = matchesPlayed,
                    wins = wins,
                    customRulesetCount = customRulesetCount
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun loadUserCloudBackup(): Result<UserCloudBackupDoc?> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val path = "users/$uid/backups/$PROFILE_BACKUP_DOC_ID"
        val ref = db.collection("users").document(uid).collection("backups").document(PROFILE_BACKUP_DOC_ID)
        return try {
            val snap = ref.get().await()
            if (!snap.exists()) {
                Result.success(null)
            } else {
                Result.success(
                    snap.toObject(UserCloudBackupDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    /**
     * Permanently removes all Cloud Firestore records owned by the currently signed-in user:
     *  - Hosted rooms (`rooms/{roomId}`) plus their `snapshots` and `messages` subcollections
     *  - Non-hosted room memberships and own sent messages in finished/departed rooms
     *  - Cloud backup (`users/{uid}/backups/profile_sync`)
     *  - Phones registered for turn alerts (`users/{uid}/devices`)
     *  - Cloud user profile (`users/{uid}`)
     */
    suspend fun deleteAllUserCloudData(): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        var currentPath = "users/$uid"
        return try {
            // 1. Clean up every room where this user is a host or member, page by page, until none remain.
            //    Each page must make progress; otherwise cleanup fails so the auth account is not deleted.
            while (true) {
                currentPath = "rooms"
                val roomSnaps = db.collection("rooms")
                    .whereArrayContains("memberUids", uid)
                    .limit(20)
                    .get()
                    .await()
                if (roomSnaps.isEmpty) break

                var madeProgress = false
                for (doc in roomSnaps.documents) {
                    val roomId = doc.id
                    currentPath = "rooms/$roomId"
                    val room = doc.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        ?: continue
                    val roomRef = doc.reference

                    if (room.hostUid == uid) {
                        // Close the room: it becomes FINISHED and the rules stop every member write to its
                        // snapshots and messages (and any restart), so the cleanup below can't be outrun.
                        roomRef.update(
                            mapOf(
                                "closing" to true,
                                "status" to RoomStatus.FINISHED,
                                "activeTurnUid" to "",
                                "activeTurnName" to "",
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()

                        // Delete the snapshots and messages subcollections. A write already in flight when the
                        // room closed can still land, so rescan until a pass finds nothing before deleting the parent.
                        var childPasses = 0
                        while (true) {
                            var deletedAny = false
                            for (child in listOf("snapshots", "messages")) {
                                currentPath = "rooms/$roomId/$child"
                                val docs = roomRef.collection(child)
                                    .whereArrayContains("memberUids", uid)
                                    .get()
                                    .await()
                                for (childDoc in docs.documents) {
                                    childDoc.reference.delete().await()
                                    deletedAny = true
                                }
                            }
                            if (!deletedAny) break
                            childPasses++
                            if (childPasses >= MAX_CHILD_CLEANUP_PASSES) {
                                return Result.failure(
                                    IllegalStateException("Room $roomId kept receiving writes during account cleanup")
                                )
                            }
                        }

                        // Delete hosted room document
                        currentPath = "rooms/$roomId"
                        roomRef.delete().await()
                        madeProgress = true
                    } else if (uid in room.memberUids) {
                        val nextMemberUids = room.memberUids.filterNot { it == uid }
                        val nextMembers = room.members.filterNot { it.uid == uid }
                        if (room.status == RoomStatus.WAITING) {
                            // Delete own messages while still a member: the rules stop allowing it once we leave.
                            currentPath = "rooms/$roomId/messages"
                            val waitingMsgs = roomRef.collection("messages")
                                .whereArrayContains("memberUids", uid)
                                .get()
                                .await()
                            for (msgDoc in waitingMsgs.documents) {
                                if (msgDoc.getString("senderUid") == uid) {
                                    msgDoc.reference.delete().await()
                                }
                            }
                            currentPath = "rooms/$roomId"
                            roomRef.update(
                                mapOf(
                                    "memberUids" to nextMemberUids,
                                    "members" to nextMembers.map { it.toMap() },
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            ).await()
                        } else {
                            if (room.status == RoomStatus.IN_PROGRESS) {
                                roomRef.update(
                                    mapOf(
                                        "status" to RoomStatus.FINISHED,
                                        "activeTurnUid" to "",
                                        "activeTurnName" to "",
                                        "updatedAt" to FieldValue.serverTimestamp()
                                    )
                                ).await()
                            }
                            // Remove own messages while still a member of the FINISHED room
                            currentPath = "rooms/$roomId/messages"
                            val ownMsgs = roomRef.collection("messages")
                                .whereArrayContains("memberUids", uid)
                                .get()
                                .await()
                            for (msgDoc in ownMsgs.documents) {
                                if (msgDoc.getString("senderUid") == uid) {
                                    msgDoc.reference.delete().await()
                                }
                            }
                            // Remove self from memberUids & members (Action 6)
                            currentPath = "rooms/$roomId"
                            roomRef.update(
                                mapOf(
                                    "memberUids" to nextMemberUids,
                                    "members" to nextMembers.map { it.toMap() },
                                    "status" to RoomStatus.FINISHED,
                                    "activeTurnUid" to "",
                                    "activeTurnName" to "",
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            ).await()
                        }
                        madeProgress = true
                    }
                }
                if (!madeProgress) {
                    // Rooms remain that this account can't clean up: report failure so the caller keeps the
                    // auth account and the user can retry, instead of claiming complete erasure.
                    return Result.failure(
                        IllegalStateException("Account cleanup could not remove ${roomSnaps.size()} room record(s)")
                    )
                }
            }

            // 2. Delete all user backup documents (including profile_sync)
            currentPath = "users/$uid/backups"
            val backups = db.collection("users").document(uid).collection("backups").get().await()
            for (backupDoc in backups.documents) {
                backupDoc.reference.delete().await()
            }

            // 3. Delete the phones registered for turn alerts
            currentPath = "users/$uid/devices"
            for (deviceDoc in devicesOf(uid).get().await().documents) {
                deviceDoc.reference.delete().await()
            }

            // 4. Delete user profile document
            currentPath = "users/$uid"
            db.collection("users").document(uid).delete().await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.DELETE, currentPath)
            Result.failure(e)
        }
    }

    // ---- Phones that get turn alerts (/users/{uid}/devices/{installationId}) ----

    private fun devicesOf(uid: String) = db.collection("users").document(uid).collection("devices")

    /**
     * Registers this phone for the signed-in user's turn alerts under its Firebase installation ID, and
     * drops phones that have not renewed theirs for [STALE_DEVICE_DAYS] days (an old phone, a reinstall).
     */
    suspend fun saveTurnAlertDevice(installationId: String): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        return try {
            devicesOf(uid).document(installationId).set(FirestorePayloadBuilders.buildTurnAlertDeviceMap()).await()
            val staleBefore = java.util.Date(
                System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(STALE_DEVICE_DAYS)
            )
            for (stale in devicesOf(uid).whereLessThan("updatedAt", staleBefore).get().await().documents) {
                if (stale.id != installationId) stale.reference.delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.WRITE, "users/$uid/devices")
            Result.failure(e)
        }
    }

    suspend fun removeTurnAlertDevice(installationId: String): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        return try {
            devicesOf(uid).document(installationId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.DELETE, "users/$uid/devices")
            Result.failure(e)
        }
    }

    // ---- Room Queries & Lifecycle (/rooms/{roomId}) ----

    fun observeMyRooms(uid: String): Flow<List<MultiplayerRoomDoc>> {
        if (uid.isBlank()) return flowOf(emptyList())
        val path = "rooms"
        return db.collection("rooms")
            .whereArrayContains("memberUids", uid)
            .limit(20)
            .snapshots()
            .map { snapshot ->
                snapshot.documents
                    .mapNotNull { it.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                    .sortedWith(
                        compareByDescending<MultiplayerRoomDoc> {
                            it.status == RoomStatus.IN_PROGRESS && it.activeTurnUid == uid
                        }
                            .thenByDescending { it.status == RoomStatus.IN_PROGRESS }
                            .thenByDescending { it.status == RoomStatus.WAITING }
                            .thenByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                    )
            }
            .catch { e ->
                if (FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(e)) throw e
                val ffe = FirestoreErrorHandler.unwrapFirestoreException(e)
                FirestoreErrorHandler.logFirestoreError(ffe ?: e, OperationType.LIST, path)
                emit(emptyList())
            }
    }

    /** One background poll's rooms, and where the next poll resumes (null: the next poll starts over). */
    data class RoomPollPage(val rooms: List<MultiplayerRoomDoc>, val nextCursor: String?)

    /**
     * Reads the user's rooms, at most MAX_ROOM_POLL_PAGES pages per call to bound the reads. A user with
     * more rooms than that is covered across polls: each call resumes after [resumeAfterRoomId], and once
     * the list ends the next call starts again from the beginning, so no room is skipped for good.
     */
    suspend fun fetchMyRoomsOnce(uid: String, resumeAfterRoomId: String? = null): Result<RoomPollPage> {
        if (uid.isBlank()) return Result.success(RoomPollPage(emptyList(), null))
        val path = "rooms"
        return try {
            val rooms = ArrayList<MultiplayerRoomDoc>()
            var cursor: String? = resumeAfterRoomId?.takeIf { it.isNotBlank() }
            var reachedEnd = false
            for (page in 0 until MAX_ROOM_POLL_PAGES) {
                var query = db.collection("rooms")
                    .whereArrayContains("memberUids", uid)
                    .orderBy(com.google.firebase.firestore.FieldPath.documentId())
                    .limit(ROOM_POLL_PAGE_SIZE.toLong())
                cursor?.let { query = query.startAfter(it) }
                val snapshot = query.get().await()
                snapshot.documents.mapNotNullTo(rooms) {
                    it.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                if (snapshot.size() < ROOM_POLL_PAGE_SIZE) {
                    reachedEnd = true
                    break
                }
                cursor = snapshot.documents.last().id
            }
            Result.success(RoomPollPage(rooms, if (reachedEnd) null else cursor))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    fun observeOpenRooms(): Flow<List<MultiplayerRoomDoc>> {
        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank()) return flowOf(emptyList())
        val path = "rooms"
        return db.collection("rooms")
            .whereEqualTo("status", RoomStatus.WAITING)
            .limit(20)
            .snapshots()
            .map { snapshot ->
                snapshot.documents
                    .mapNotNull { it.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                    .filter { it.memberUids.size < it.maxPlayers }
                    .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
            }
            .catch { e ->
                if (FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(e)) throw e
                val ffe = FirestoreErrorHandler.unwrapFirestoreException(e)
                FirestoreErrorHandler.logFirestoreError(ffe ?: e, OperationType.LIST, path)
                emit(emptyList())
            }
    }

    /**
     * The room as it changes: null once it is gone or this user lost access. If the listener keeps
     * failing for any other reason, the flow ends after [onListenerLost], which callers use to show a
     * disconnected state and offer to reconnect, never a null that would read as "room closed".
     */
    override fun observeRoom(roomId: String, onListenerLost: () -> Unit): Flow<MultiplayerRoomDoc?> {
        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank() || roomId.isBlank()) return flowOf(null)
        val path = "rooms/$roomId"
        return db.collection("rooms").document(roomId)
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            // A missing document (or revoked access, e.g. removed from the room) means the room is gone
            // for us. Any other listener failure is reattached with backoff; if it keeps failing the
            // flow ends without a null that callers would read as "room closed".
            .retryWhen { cause, attempt ->
                if (FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(cause)) return@retryWhen false
                val ffe = FirestoreErrorHandler.unwrapFirestoreException(cause)
                FirestoreErrorHandler.logFirestoreError(ffe ?: cause, OperationType.GET, path)
                val permanent = ffe?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
                if (permanent || attempt >= ROOM_OBSERVER_MAX_RETRIES) return@retryWhen false
                kotlinx.coroutines.delay(1_000L shl attempt.toInt().coerceAtMost(5))
                true
            }
            .catch { e ->
                if (FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(e)) throw e
                if (FirestoreErrorHandler.isPermissionDenied(e)) emit(null) else onListenerLost()
            }
    }

    suspend fun getRoom(roomId: String): Result<MultiplayerRoomDoc?> {
        runCatching { requireUserId() }.exceptionOrNull()?.let { return Result.failure(it) }
        val path = "rooms/$roomId"
        return try {
            val snap = db.collection("rooms").document(roomId).get().await()
            if (!snap.exists()) Result.success(null)
            else Result.success(snap.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun createRoom(
        hostDisplayName: String,
        hostPeerId: String,
        ruleset: Ruleset,
        maxPlayers: Int = 4
    ): Result<MultiplayerRoomDoc> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val roomRef = db.collection("rooms").document()
        val path = "rooms/${roomRef.id}"
        val code = generateRoomCode()
        val langCode = ruleset.languageCodes.firstOrNull().orEmpty().ifBlank { "en" }
        val payload = FirestorePayloadBuilders.buildRoomCreateMap(
            roomCode = code,
            hostUid = uid,
            hostName = hostDisplayName,
            hostPeerId = hostPeerId,
            maxPlayers = maxPlayers,
            rulesetName = ruleset.name,
            boardWidth = ruleset.boardWidth,
            boardHeight = ruleset.boardHeight,
            languageCode = langCode
        )
        return try {
            roomRef.set(payload).await()
            val created = roomRef.get().await()
                .toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: MultiplayerRoomDoc(
                    id = roomRef.id,
                    roomCode = code,
                    hostUid = uid,
                    hostName = hostDisplayName.trim().take(40).ifBlank { "Host" },
                    status = RoomStatus.WAITING,
                    maxPlayers = maxPlayers.coerceIn(2, 4),
                    rulesetName = ruleset.name.trim().take(80),
                    boardWidth = ruleset.boardWidth,
                    boardHeight = ruleset.boardHeight,
                    languageCode = langCode,
                    matchId = "",
                    memberUids = listOf(uid),
                    members = listOf(
                        RoomMemberEntry(
                            uid = uid,
                            peerId = hostPeerId,
                            displayName = hostDisplayName.trim().take(40).ifBlank { "Host" },
                            ready = true
                        )
                    )
                )
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinRoomByCode(
        rawCode: String,
        displayName: String,
        peerId: String
    ): Result<MultiplayerRoomDoc> {
        runCatching { requireUserId() }.exceptionOrNull()?.let { return Result.failure(it) }
        val code = rawCode.trim().uppercase()
        if (!ROOM_CODE_REGEX.matches(code)) {
            return Result.failure(IllegalArgumentException("Enter a valid 6-character room code."))
        }
        val path = "rooms"
        return try {
            val querySnap = db.collection("rooms")
                .whereEqualTo("roomCode", code)
                .whereEqualTo("status", RoomStatus.WAITING)
                .limit(1)
                .get()
                .await()
            val matchDoc = querySnap.documents.firstOrNull()
                ?: return Result.failure(IllegalStateException("No open room found for code $code."))
            joinRoomById(matchDoc.id, displayName, peerId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun joinRoomById(
        roomId: String,
        displayName: String,
        peerId: String
    ): Result<MultiplayerRoomDoc> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val roomRef = db.collection("rooms").document(roomId)
        val path = "rooms/$roomId"
        val cleanName = displayName.trim().take(40).ifBlank { "Player" }
        return try {
            val joinedRoom = db.runTransaction { tx ->
                val snap = tx.get(roomRef)
                if (!snap.exists()) throw IllegalStateException("Room no longer exists.")
                val room = snap.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("Invalid room data.")

                if (uid in room.memberUids) {
                    return@runTransaction room
                }
                if (room.status != RoomStatus.WAITING) {
                    throw IllegalStateException("Match has already started.")
                }
                if (room.memberUids.size >= room.maxPlayers) {
                    throw IllegalStateException("Room is full (${room.maxPlayers}/${room.maxPlayers}).")
                }

                val newMember = RoomMemberEntry(
                    uid = uid,
                    peerId = peerId.take(128),
                    displayName = cleanName,
                    ready = true
                )
                val nextMemberUids = room.memberUids + uid
                val nextMembers = room.members + newMember
                tx.update(
                    roomRef,
                    mapOf(
                        "memberUids" to nextMemberUids,
                        "members" to nextMembers.map { it.toMap() },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                room.copy(memberUids = nextMemberUids, members = nextMembers)
            }.await()
            Result.success(joinedRoom)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun leaveWaitingRoom(roomId: String): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val roomRef = db.collection("rooms").document(roomId)
        val path = "rooms/$roomId"
        return try {
            db.runTransaction { tx ->
                val snap = tx.get(roomRef)
                if (!snap.exists()) return@runTransaction
                val room = snap.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: return@runTransaction
                if (room.status != RoomStatus.WAITING) return@runTransaction
                if (room.hostUid == uid) {
                    tx.delete(roomRef)
                } else if (uid in room.memberUids) {
                    val nextMemberUids = room.memberUids.filterNot { it == uid }
                    val nextMembers = room.members.filterNot { it.uid == uid }
                    tx.update(
                        roomRef,
                        mapOf(
                            "memberUids" to nextMemberUids,
                            "members" to nextMembers.map { it.toMap() },
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun startRoomMatch(
        roomId: String,
        matchId: String,
        ruleset: Ruleset,
        activeTurnUid: String = "",
        activeTurnName: String = "",
        scoresSummary: String = ""
    ): Result<Unit> {
        runCatching { requireUserId() }.exceptionOrNull()?.let { return Result.failure(it) }
        val roomRef = db.collection("rooms").document(roomId)
        val path = "rooms/$roomId"
        val langCode = ruleset.languageCodes.firstOrNull().orEmpty().ifBlank { "en" }
        return try {
            roomRef.update(
                mapOf(
                    "status" to RoomStatus.IN_PROGRESS,
                    "matchId" to matchId.take(80),
                    "rulesetName" to ruleset.name.trim().take(80).ifBlank { "Standard" },
                    "boardWidth" to ruleset.boardWidth.coerceIn(4, 100),
                    "boardHeight" to ruleset.boardHeight.coerceIn(4, 100),
                    "languageCode" to langCode.take(20),
                    "activeTurnUid" to activeTurnUid.take(128),
                    "activeTurnName" to activeTurnName.trim().take(40),
                    "turnNumber" to 0,
                    "scoresSummary" to scoresSummary.trim().take(200),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            turnAlerts.turnSaved(roomId, matchId, 0, activeTurnUid)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /**
     * One-tap Cloud Rematch: transitions a FINISHED room directly back to IN_PROGRESS
     * with a fresh matchId so all room members play again without a new room code.
     *
     * The room update and the new match's turn-zero snapshot commit in one batch, so a failure
     * leaves the old match FINISHED (and the rematch retryable) instead of pointing the room at a
     * match whose snapshot was never written.
     */
    suspend fun rematchRoom(
        roomId: String,
        memberUids: List<String>,
        newMatchId: String,
        activeTurnUid: String,
        activeTurnName: String,
        scoresSummary: String,
        nextRematchCount: Int,
        snapshotStatus: String,
        snapshotJson: String
    ): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        if (snapshotJson.length > FirestorePayloadBuilders.MAX_SNAPSHOT_JSON_CHARS) {
            return Result.failure(IllegalArgumentException("Match snapshot exceeds safe size limit."))
        }
        val roomRef = db.collection("rooms").document(roomId)
        val snapRef = roomRef.collection("snapshots").document(LATEST_SNAPSHOT_DOC_ID)
        val path = "rooms/$roomId"
        val matchId = newMatchId.take(80)
        return try {
            db.runBatch { batch ->
                batch.update(
                    roomRef,
                    mapOf(
                        "status" to RoomStatus.IN_PROGRESS,
                        "matchId" to matchId,
                        "activeTurnUid" to activeTurnUid.take(128),
                        "activeTurnName" to activeTurnName.trim().take(40),
                        "turnNumber" to 0,
                        "scoresSummary" to scoresSummary.trim().take(200),
                        "rematchCount" to nextRematchCount.coerceIn(1, 1000),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(
                    snapRef,
                    FirestorePayloadBuilders.buildRoomSnapshotMap(
                        matchId = matchId,
                        turnNumber = 0,
                        activeTurnUid = activeTurnUid,
                        activeTurnName = activeTurnName,
                        status = snapshotStatus,
                        scoresSummary = scoresSummary,
                        snapshotJson = snapshotJson,
                        memberUids = memberUids,
                        updatedByUid = uid
                    )
                )
            }.await()
            turnAlerts.turnSaved(roomId, matchId, 0, activeTurnUid)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ---- Async Cloud Match Snapshots (/rooms/{roomId}/snapshots/latest) ----

    /**
     * Publishes one turn: the `latest` snapshot and the room's turn metadata commit in one batch, so
     * the lobby never shows progress that the snapshot cannot resume from. The room update carries
     * [matchId] unchanged, which fences it against a rematch that started meanwhile: a
     * different value would change `matchId`, which the rules reject for turn progress, so a delayed
     * publisher of an old match cannot overwrite its successor. On failure nothing is written, and the next publish sends the
     * whole state again.
     */
    suspend fun publishTurnState(
        roomId: String,
        memberUids: List<String>,
        matchId: String,
        turnNumber: Int,
        activeTurnUid: String,
        activeTurnName: String,
        snapshotStatus: String,
        scoresSummary: String,
        snapshotJson: String,
        finished: Boolean
    ): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        if (snapshotJson.length > FirestorePayloadBuilders.MAX_SNAPSHOT_JSON_CHARS) {
            return Result.failure(IllegalArgumentException("Match snapshot exceeds safe size limit."))
        }
        val roomRef = db.collection("rooms").document(roomId)
        val snapRef = roomRef.collection("snapshots").document(LATEST_SNAPSHOT_DOC_ID)
        val path = "rooms/$roomId"
        val revision = turnNumber.coerceIn(0, FirestorePayloadBuilders.MAX_TURN_REVISION)
        // The rules let the room's counter grow by at most MAX_REVISION_STEP per write. Modes that only
        // write the snapshot during play (Growing Board Hard) reach the room's counter first at the
        // finish, so that write advances it by at most one step from the stored value. The snapshot
        // keeps the full revision; its own counter moved with every turn.
        val roomRevision = if (finished) {
            val stored = runCatching { roomRef.get().await().getLong("turnNumber") }.getOrNull()
            if (stored == null) {
                revision
            } else {
                val storedInt = stored.coerceIn(0L, FirestorePayloadBuilders.MAX_TURN_REVISION.toLong()).toInt()
                revision.coerceIn(storedInt, minOf(storedInt + MAX_REVISION_STEP, FirestorePayloadBuilders.MAX_TURN_REVISION))
            }
        } else {
            revision
        }
        val turnUid = if (finished) "" else activeTurnUid.take(128)
        val turnName = if (finished) "" else activeTurnName.trim().take(40)
        val summary = scoresSummary.trim().take(200)
        return try {
            db.runBatch { batch ->
                batch.set(
                    snapRef,
                    FirestorePayloadBuilders.buildRoomSnapshotMap(
                        matchId = matchId,
                        turnNumber = revision,
                        activeTurnUid = turnUid,
                        activeTurnName = turnName,
                        status = snapshotStatus,
                        scoresSummary = summary,
                        snapshotJson = snapshotJson,
                        memberUids = memberUids,
                        updatedByUid = uid
                    )
                )
                batch.update(
                    roomRef,
                    mapOf(
                        "matchId" to matchId.take(80),
                        "status" to if (finished) RoomStatus.FINISHED else RoomStatus.IN_PROGRESS,
                        "activeTurnUid" to turnUid,
                        "activeTurnName" to turnName,
                        "turnNumber" to roomRevision,
                        "scoresSummary" to summary,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }.await()
            if (!finished) turnAlerts.turnSaved(roomId, matchId, roomRevision, turnUid)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveRoomSnapshot(
        roomId: String,
        memberUids: List<String>,
        matchId: String,
        turnNumber: Int,
        activeTurnUid: String,
        activeTurnName: String,
        status: String,
        scoresSummary: String,
        snapshotJson: String
    ): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        if (snapshotJson.length > FirestorePayloadBuilders.MAX_SNAPSHOT_JSON_CHARS) {
            return Result.failure(IllegalArgumentException("Match snapshot exceeds safe size limit."))
        }
        val path = "rooms/$roomId/snapshots/$LATEST_SNAPSHOT_DOC_ID"
        val ref = db.collection("rooms").document(roomId)
            .collection("snapshots").document(LATEST_SNAPSHOT_DOC_ID)
        return try {
            ref.set(
                FirestorePayloadBuilders.buildRoomSnapshotMap(
                    matchId = matchId,
                    turnNumber = turnNumber,
                    activeTurnUid = activeTurnUid,
                    activeTurnName = activeTurnName,
                    status = status,
                    scoresSummary = scoresSummary,
                    snapshotJson = snapshotJson,
                    memberUids = memberUids,
                    updatedByUid = uid
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun loadRoomSnapshot(roomId: String): Result<RoomMatchSnapshotDoc?> {
        runCatching { requireUserId() }.exceptionOrNull()?.let { return Result.failure(it) }
        val path = "rooms/$roomId/snapshots/$LATEST_SNAPSHOT_DOC_ID"
        val ref = db.collection("rooms").document(roomId)
            .collection("snapshots").document(LATEST_SNAPSHOT_DOC_ID)
        return try {
            val snap = ref.get().await()
            if (!snap.exists()) Result.success(null)
            else Result.success(
                snap.toObject(RoomMatchSnapshotDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    sealed class FfaTxOutcome {
        data class Committed(
            val snapshotJson: String,
            val turnNumber: Int,
            val scoresSummary: String,
            val finished: Boolean
        ) : FfaTxOutcome()

        data class Conflict(val latestSnapshotJson: String) : FfaTxOutcome()
        data class Rejected(val reason: String) : FfaTxOutcome()
    }

    /**
     * Atomically applies a simultaneous real-time Free-for-All play, swap, or finish inside a
     * Firestore transaction on `/rooms/{roomId}/snapshots/latest` + `/rooms/{roomId}`.
     * If another human claimed a square moments earlier, the transaction retries automatically
     * on the latest state and cleanly returns [FfaTxOutcome.Conflict] so the client recalls collided drafts.
     */
    suspend fun applyFfaSnapshotTransaction(
        roomId: String,
        expectedMatchId: String,
        transform: (currentSnapshotJson: String) -> FfaTxOutcome
    ): Result<FfaTxOutcome> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val roomRef = db.collection("rooms").document(roomId)
        val snapRef = roomRef.collection("snapshots").document(LATEST_SNAPSHOT_DOC_ID)
        val path = "rooms/$roomId/snapshots/$LATEST_SNAPSHOT_DOC_ID"
        return try {
            val outcome = db.runTransaction { tx ->
                val roomSnap = tx.get(roomRef)
                val matchSnap = tx.get(snapRef)
                if (!roomSnap.exists() || !matchSnap.exists()) {
                    return@runTransaction FfaTxOutcome.Rejected("Match room is no longer active.")
                }
                val room = roomSnap.toObject(MultiplayerRoomDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: return@runTransaction FfaTxOutcome.Rejected("Invalid room data.")
                val snapDoc = matchSnap.toObject(RoomMatchSnapshotDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: return@runTransaction FfaTxOutcome.Rejected("Invalid match snapshot.")
                if (uid !in room.memberUids) {
                    return@runTransaction FfaTxOutcome.Rejected("You are not a member of this room.")
                }
                if (room.status != RoomStatus.IN_PROGRESS || room.matchId != expectedMatchId) {
                    // The room has finished or moved to a rematch; the stored snapshot may still be the
                    // old match, so don't hand it back as the current one.
                    return@runTransaction FfaTxOutcome.Rejected("This match is no longer active.")
                }
                if (snapDoc.matchId != expectedMatchId || snapDoc.status == RoomStatus.FINISHED) {
                    return@runTransaction FfaTxOutcome.Conflict(snapDoc.snapshotJson)
                }

                when (val result = transform(snapDoc.snapshotJson)) {
                    is FfaTxOutcome.Committed -> {
                        if (result.snapshotJson.length > FirestorePayloadBuilders.MAX_SNAPSHOT_JSON_CHARS) {
                            return@runTransaction FfaTxOutcome.Rejected("Snapshot exceeds size limit.")
                        }
                        val nextTurn = maxOf(result.turnNumber, snapDoc.turnNumber)
                        val nextStatus = if (result.finished) RoomStatus.FINISHED else RoomStatus.IN_PROGRESS
                        tx.set(
                            snapRef,
                            FirestorePayloadBuilders.buildRoomSnapshotMap(
                                matchId = snapDoc.matchId,
                                turnNumber = nextTurn,
                                activeTurnUid = "",
                                activeTurnName = "Free-for-All",
                                status = nextStatus,
                                scoresSummary = result.scoresSummary,
                                snapshotJson = result.snapshotJson,
                                memberUids = room.memberUids,
                                updatedByUid = uid
                            )
                        )
                        tx.update(
                            roomRef,
                            mapOf(
                                "status" to nextStatus,
                                "activeTurnUid" to "",
                                "activeTurnName" to if (result.finished) "" else "Free-for-All",
                                "turnNumber" to nextTurn.coerceIn(0, FirestorePayloadBuilders.MAX_TURN_REVISION),
                                "scoresSummary" to result.scoresSummary.trim().take(200),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                        result.copy(turnNumber = nextTurn)
                    }
                    is FfaTxOutcome.Conflict -> result
                    is FfaTxOutcome.Rejected -> result
                }
            }.await()
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observeRoomSnapshot(roomId: String): Flow<RoomMatchSnapshotDoc?> {
        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank() || roomId.isBlank()) return flowOf(null)
        val path = "rooms/$roomId/snapshots/$LATEST_SNAPSHOT_DOC_ID"
        return db.collection("rooms").document(roomId)
            .collection("snapshots").document(LATEST_SNAPSHOT_DOC_ID)
            .snapshots()
            .map { snap ->
                if (!snap.exists()) null
                else snap.toObject(RoomMatchSnapshotDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { e ->
                if (FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(e)) throw e
                val ffe = FirestoreErrorHandler.unwrapFirestoreException(e)
                FirestoreErrorHandler.logFirestoreError(ffe ?: e, OperationType.GET, path)
                emit(null)
            }
    }

    // ---- Real-Time Protocol Messages (/rooms/{roomId}/messages/{messageId}) ----

    override suspend fun sendRoomMessage(
        roomId: String,
        memberUids: List<String>,
        senderPeerId: String,
        targetPeerId: String,
        message: PeerMessage,
        clientSeq: Long
    ): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val msgRef = db.collection("rooms").document(roomId).collection("messages").document()
        val path = "rooms/$roomId/messages/${msgRef.id}"
        return try {
            val (messageType, nativePayload) = FirestoreWirePayloadCodec.encodeToPayload(message)
            val data = FirestorePayloadBuilders.buildRoomMessageCreateMap(
                senderUid = uid,
                senderPeerId = senderPeerId,
                targetPeerId = targetPeerId,
                messageType = messageType,
                clientSeq = clientSeq,
                memberUids = memberUids,
                payload = nativePayload
            )
            msgRef.set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    override fun observeRoomMessages(roomId: String, uid: String): Flow<List<RoomMessageDoc>> {
        if (uid.isBlank() || roomId.isBlank()) return flowOf(emptyList())
        val path = "rooms/$roomId/messages"
        return db.collection("rooms").document(roomId).collection("messages")
            .whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snapshot ->
                snapshot.documents
                    .mapNotNull { it.toObject(RoomMessageDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                    .sortedWith(
                        compareBy<RoomMessageDoc>(
                            { it.createdAt?.seconds ?: Long.MAX_VALUE },
                            { it.createdAt?.nanoseconds ?: Int.MAX_VALUE },
                            { it.clientSeq },
                            { it.id }
                        )
                    )
            }
            .catch { e ->
                if (FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(e)) throw e
                val ffe = FirestoreErrorHandler.unwrapFirestoreException(e)
                FirestoreErrorHandler.logFirestoreError(ffe ?: e, OperationType.LIST, path)
                emit(emptyList())
            }
    }

    suspend fun sendRoomReaction(
        roomId: String,
        memberUids: List<String>,
        senderPeerId: String,
        senderName: String,
        reactionId: QuickReactionId
    ): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val msgRef = db.collection("rooms").document(roomId).collection("messages").document()
        val path = "rooms/$roomId/messages/${msgRef.id}"
        return try {
            val cleanName = senderName.trim().take(40).ifBlank { "Player" }
            val data = FirestorePayloadBuilders.buildRoomMessageCreateMap(
                senderUid = uid,
                senderPeerId = senderPeerId.ifBlank { uid },
                targetPeerId = "",
                messageType = RoomMessageType.REACTION,
                clientSeq = System.currentTimeMillis().coerceAtLeast(1L),
                memberUids = memberUids,
                payload = mapOf(
                    "reactionId" to reactionId.name,
                    "senderName" to cleanName
                )
            )
            msgRef.set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirestoreErrorHandler.logFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observeRoomReactions(roomId: String, uid: String): Flow<RoomReactionEvent?> {
        if (uid.isBlank() || roomId.isBlank()) return flowOf(null)
        return observeRoomMessages(roomId, uid).map { docs ->
            val latest = docs.lastOrNull { it.messageType == RoomMessageType.REACTION }
                ?: return@map null
            val reaction = QuickReactionId.fromWire(latest.payload["reactionId"] as? String)
                ?: return@map null
            val senderName = (latest.payload["senderName"] as? String).orEmpty()
                .filterNot { it.isISOControl() }
                .trim()
                .take(40)
                .ifBlank { "Player" }
            val createdMs = latest.createdAt?.toDate()?.time ?: latest.clientSeq
            RoomReactionEvent(
                id = latest.id,
                roomId = roomId,
                senderUid = latest.senderUid,
                senderName = senderName,
                reactionId = reaction,
                createdEpochMs = createdMs
            )
        }
    }

    private fun generateRoomCode(): String {
        val chars = ROOM_CODE_ALPHABET
        return buildString(6) {
            repeat(6) {
                append(chars[rng.nextInt(chars.length)])
            }
        }
    }

    companion object {
        private const val MAX_CHILD_CLEANUP_PASSES = 5
        private const val ROOM_POLL_PAGE_SIZE = 50
        private const val STALE_DEVICE_DAYS = 60L
        private const val ROOM_OBSERVER_MAX_RETRIES = 5L
        private const val MAX_ROOM_POLL_PAGES = 20
        /** Matches isPlausibleRevisionStep in firestore.rules: the most a room counter may grow per write. */
        const val MAX_REVISION_STEP = 50_000
        const val PROFILE_BACKUP_DOC_ID = "profile_sync"
        const val LATEST_SNAPSHOT_DOC_ID = "latest"
        private const val ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val ROOM_CODE_REGEX = Regex("^[A-Z0-9]{6}$")
    }
}
