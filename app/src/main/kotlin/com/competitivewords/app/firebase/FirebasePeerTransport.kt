package com.competitivewords.app.firebase

import android.util.Log
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong

/**
 * Cloud Firestore real-time implementation of [PeerTransport].
 *
 * Relays Mental Poker shuffle/lock/draw steps, signed turn broadcasts, word override votes,
 * and resignation key releases over `/rooms/{roomId}/messages/{messageId}` using native
 * Firestore Maps and Lists.
 */
internal interface RoomTransportBackend {
    suspend fun sendRoomMessage(
        roomId: String,
        memberUids: List<String>,
        senderPeerId: String,
        targetPeerId: String,
        message: PeerMessage,
        clientSeq: Long
    ): Result<Unit>

    fun observeRoom(roomId: String, onListenerLost: () -> Unit = {}): kotlinx.coroutines.flow.Flow<MultiplayerRoomDoc?>

    fun observeRoomMessages(roomId: String, uid: String): kotlinx.coroutines.flow.Flow<List<RoomMessageDoc>>
}

class FirebasePeerTransport internal constructor(
    private val repo: RoomTransportBackend,
    val roomId: String,
    private val localUid: String,
    override val localPeerId: String,
    initialMemberUids: List<String>,
    initialUidToPeerId: Map<String, String> = emptyMap(),
    private val onRoomUpdated: (MultiplayerRoomDoc?) -> Unit,
    private val onTransportError: (String) -> Unit
) : PeerTransport {

    constructor(
        repo: FirestoreMultiplayerRepository,
        roomId: String,
        localUid: String,
        localPeerId: String,
        initialMemberUids: List<String>,
        initialUidToPeerId: Map<String, String> = emptyMap(),
        onRoomUpdated: (MultiplayerRoomDoc?) -> Unit,
        onTransportError: (String) -> Unit
    ) : this(
        repo = repo as RoomTransportBackend,
        roomId = roomId,
        localUid = localUid,
        localPeerId = localPeerId,
        initialMemberUids = initialMemberUids,
        initialUidToPeerId = initialUidToPeerId,
        onRoomUpdated = onRoomUpdated,
        onTransportError = onTransportError
    )

    private data class OutgoingPacket(
        val targetPeerId: String,
        val message: PeerMessage,
        val clientSeq: Long
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendChannel = Channel<OutgoingPacket>(capacity = Channel.UNLIMITED)
    private val deliveryMutex = Mutex()
    private val seqCounter = AtomicLong(0L)
    // Every snapshot replays the room's full message history, so the seen set must cover all of it;
    // evicting old IDs would redeliver them on the next snapshot.
    private val seenMessageIds: MutableSet<String> = Collections.synchronizedSet(HashSet())
    // Messages that arrive before setMessageListener is called; delivered once a listener exists.
    private val pendingMessages = ArrayList<Pair<String, PeerMessage>>()

    @Volatile private var currentMemberUids: List<String> = initialMemberUids.distinct()
    @Volatile private var currentPeerIds: Set<String> = emptySet()
    @Volatile private var uidToPeerId: Map<String, String> = initialUidToPeerId
    @Volatile private var messageListener: ((fromPeerId: String, message: PeerMessage) -> Unit)? = null
    @Volatile private var connectionListener: ((peerId: String, connected: Boolean) -> Unit)? = null

    init {
        startSendLoop()
        startRoomObserver()
        startMessageObserver()
    }

    private fun startSendLoop() {
        scope.launch {
            for (packet in sendChannel) {
                val members = currentMemberUids
                if (members.isEmpty()) continue
                val result = repo.sendRoomMessage(
                    roomId = roomId,
                    memberUids = members,
                    senderPeerId = localPeerId,
                    targetPeerId = packet.targetPeerId,
                    message = packet.message,
                    clientSeq = packet.clientSeq
                )
                result.onFailure { err ->
                    Log.e(TAG, "Failed to relay room message seq=${packet.clientSeq}", err)
                    onTransportError(err.localizedMessage ?: "Failed to send online move.")
                }
            }
        }
    }

    private fun startRoomObserver() {
        scope.launch {
            // collect (not collectLatest): a newer snapshot must not cancel the join/leave callbacks
            // for a membership change that has already been committed to currentPeerIds.
            val lost = {
                // The room listener gave up: report it, and treat the peers as gone until reconnect.
                onTransportError(ROOM_LISTENER_LOST_MESSAGE)
                val listener = connectionListener
                val peers = currentPeerIds
                currentPeerIds = emptySet()
                if (listener != null) {
                    scope.launch { for (peer in peers) deliveryMutex.withLock { listener(peer, false) } }
                }
                Unit
            }
            repo.observeRoom(roomId, onListenerLost = lost).collect { room ->
                if (room != null) {
                    val prevPeers = currentPeerIds
                    currentMemberUids = room.memberUids.distinct()
                    uidToPeerId = room.members
                        .filter { it.uid.isNotBlank() && it.peerId.isNotBlank() }
                        .associate { it.uid to it.peerId }
                    val nextPeers = room.members
                        .map { it.peerId }
                        .filter { it.isNotBlank() && it != localPeerId }
                        .toSet()
                    currentPeerIds = nextPeers

                    val listener = connectionListener
                    if (listener != null) {
                        for (joined in nextPeers - prevPeers) {
                            deliveryMutex.withLock { listener(joined, true) }
                        }
                        for (left in prevPeers - nextPeers) {
                            deliveryMutex.withLock { listener(left, false) }
                        }
                    }
                }
                onRoomUpdated(room)
            }
        }
    }

    private fun startMessageObserver() {
        scope.launch {
            repo.observeRoomMessages(roomId, localUid).collect { docs ->
                for (doc in docs) {
                    if (doc.id.isBlank()) continue
                    if (doc.messageType == RoomMessageType.REACTION) continue
                    if (doc.senderUid == localUid || doc.senderPeerId == localPeerId) continue
                    // Authenticate senderPeerId against Firestore-verified senderUid in room.members
                    val authoritativePeerId = uidToPeerId[doc.senderUid]
                    if (authoritativePeerId == null || authoritativePeerId != doc.senderPeerId) continue
                    if (doc.targetPeerId.isNotBlank() && doc.targetPeerId != localPeerId) continue
                    if (!markSeenMessageId(doc.id)) continue

                    val decoded = runCatching {
                        FirestoreWirePayloadCodec.decodeFromPayload(doc.payload)
                    }.onFailure { err ->
                        Log.e(TAG, "Could not decode room message ${doc.id}", err)
                    }.getOrNull() ?: continue

                    deliveryMutex.withLock {
                        val listener = messageListener
                        if (listener == null) {
                            if (pendingMessages.size < MAX_PENDING_MESSAGES) {
                                pendingMessages += authoritativePeerId to decoded
                            } else {
                                Log.w(TAG, "Dropping room message ${doc.id}: no listener yet and buffer full")
                            }
                        } else {
                            listener(authoritativePeerId, decoded)
                        }
                    }
                }
            }
        }
    }

    private fun markSeenMessageId(id: String): Boolean {
        synchronized(seenMessageIds) {
            return seenMessageIds.add(id)
        }
    }

    override fun connectedPeerIds(): Set<String> = currentPeerIds

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val seq = seqCounter.incrementAndGet()
        sendChannel.trySend(OutgoingPacket(targetPeerId = targetPeerId, message = message, clientSeq = seq))
    }

    override fun broadcast(message: PeerMessage) {
        val seq = seqCounter.incrementAndGet()
        sendChannel.trySend(OutgoingPacket(targetPeerId = "", message = message, clientSeq = seq))
    }

    override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) {
        scope.launch {
            deliveryMutex.withLock {
                messageListener = listener
                val backlog = pendingMessages.toList()
                pendingMessages.clear()
                backlog.forEach { (from, msg) -> listener(from, msg) }
            }
        }
    }

    override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) {
        connectionListener = listener
    }

    fun close() {
        sendChannel.close()
        scope.cancel()
    }

    companion object {
        private const val ROOM_LISTENER_LOST_MESSAGE = "Lost the connection to the online room. Reopen the game to reconnect."
        private const val TAG = "FirebasePeerTransport"
        private const val MAX_PENDING_MESSAGES = 512
    }
}
