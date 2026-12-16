package com.competitivewords.core.protocol

import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32

/**
 * Wraps any [PeerTransport] with CRC-32 integrity checking, sequence numbering,
 * automatic ACK responses, duplicate suppression, and exponential-backoff retries
 * for reliable game syncing and turn transfers.
 */
class ReliablePeerTransport(
    private val delegate: PeerTransport,
    private val encodePayload: (PeerMessage) -> ByteArray,
    private val decodePayload: (ByteArray) -> PeerMessage,
    private val maxRetries: Int = 3,
    private val initialRetryDelayMs: Long = 800L,
    private val onIntegrityError: ((fromPeerId: String, reason: String) -> Unit)? = null,
    private val onDeliveryFailed: ((targetPeerId: String, seqId: Long) -> Unit)? = null
) : PeerTransport {

    private data class PendingSend(
        val targetPeerId: String,
        val envelope: PeerMessage.ReliableEnvelope,
        var attempts: Int = 1,
        @Volatile var retryTask: ScheduledFuture<*>? = null
    )

    override val localPeerId: String get() = delegate.localPeerId

    private val seqGen = AtomicLong(1L)
    /**
     * This wrapper's sequence space; see [PeerMessage.ReliableEnvelope.session]. It starts with a
     * creation stamp that grows with every wrapper, so a receiver can tell a replacement from a late
     * frame of an older wrapper.
     */
    private val session: String = "${nextSessionEpoch()}.${java.util.UUID.randomUUID()}"
    /** Each peer's current sequence space, and the ones it has left (whose late frames are dropped). */
    private val sessionByPeer = HashMap<String, String>()
    private val retiredSessionsByPeer = HashMap<String, ArrayDeque<String>>()
    private val pendingByKey = ConcurrentHashMap<String, PendingSend>()
    private val seenSeqByPeer = ConcurrentHashMap<String, MutableSet<Long>>()
    private val minAcceptedSeqByPeer = ConcurrentHashMap<String, Long>()
    private val seenLock = Any()
    /** Frames admitted but not yet handed upstream; a copy arriving meanwhile isn't ACKed yet. */
    private val inFlight = HashSet<String>()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "cw-reliable-transport").apply { isDaemon = true }
    }

    @Volatile
    private var upstreamListener: ((String, PeerMessage) -> Unit)? = null

    /** Messages accepted (and ACKed) before an upstream listener existed; replayed when one is set. */
    private val earlyMessages = ArrayDeque<Pair<String, PeerMessage>>()
    private val upstreamLock = Any()
    /** True while [setMessageListener] replays the backlog; live messages queue behind it meanwhile. */
    private var drainingBacklog = false

    init {
        delegate.setMessageListener { fromPeerId, msg ->
            handleIncoming(fromPeerId, msg)
        }
    }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        if (message is PeerMessage.AckFrame || message is PeerMessage.ReliableEnvelope) {
            delegate.sendToPeer(targetPeerId, message)
            return
        }
        val envelope = wrapEnvelope(message)
        sendWithRetry(targetPeerId, envelope)
    }

    override fun broadcast(message: PeerMessage) {
        if (message is PeerMessage.AckFrame || message is PeerMessage.ReliableEnvelope) {
            delegate.broadcast(message)
            return
        }
        val peers = delegate.connectedPeerIds()
        if (peers.isEmpty()) {
            // Still forward through delegate for transports that manage broadcast internally
            delegate.broadcast(wrapEnvelope(message))
            return
        }
        for (peerId in peers) {
            val envelope = wrapEnvelope(message)
            sendWithRetry(peerId, envelope)
        }
    }

    override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) {
        synchronized(upstreamLock) {
            upstreamListener = listener
            drainingBacklog = true
        }
        // Replay buffered messages first; anything arriving meanwhile joins the queue, so the consumer
        // sees every message in arrival order (e.g. a RulesetSync before the shuffle that needs it).
        while (true) {
            val batch = synchronized(upstreamLock) {
                if (earlyMessages.isEmpty()) {
                    drainingBacklog = false
                    null
                } else {
                    val pending = earlyMessages.toList()
                    earlyMessages.clear()
                    pending
                }
            } ?: break
            for ((index, entry) in batch.withIndex()) {
                try {
                    listener(entry.first, entry.second)
                } catch (e: Throwable) {
                    // Keep the entries not yet handed over (they were ACKed) and let a later drain run.
                    synchronized(upstreamLock) {
                        for (rest in batch.subList(index + 1, batch.size).asReversed()) earlyMessages.addFirst(rest)
                        drainingBacklog = false
                    }
                    throw e
                }
            }
        }
    }

    override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) {
        delegate.setConnectionListener(listener)
    }

    override fun connectedPeerIds(): Set<String> = delegate.connectedPeerIds()

    fun shutdown() {
        pendingByKey.values.forEach { it.retryTask?.cancel(false) }
        pendingByKey.clear()
        scheduler.shutdownNow()
    }

    private fun wrapEnvelope(message: PeerMessage): PeerMessage.ReliableEnvelope {
        val raw = encodePayload(message)
        val crc = computeCrc32Hex(raw)
        val b64 = Base64.getEncoder().encodeToString(raw)
        return PeerMessage.ReliableEnvelope(
            seqId = seqGen.getAndIncrement(),
            crc32Hex = crc,
            payloadBase64 = b64,
            session = session
        )
    }

    private fun sendWithRetry(targetPeerId: String, envelope: PeerMessage.ReliableEnvelope) {
        val key = "$targetPeerId#${envelope.seqId}"
        val pending = PendingSend(targetPeerId = targetPeerId, envelope = envelope)
        pendingByKey[key] = pending
        // Schedule first: a throwing first send still gets retried, and a synchronous ACK during
        // the send cancels the already-scheduled retry.
        scheduleRetry(key, pending)
        try { delegate.sendToPeer(targetPeerId, envelope) } catch (_: Throwable) {}
    }

    private fun scheduleRetry(key: String, pending: PendingSend) {
        val delayMs = initialRetryDelayMs shl (pending.attempts - 1).coerceAtMost(4)
        pending.retryTask = scheduler.schedule({
            val active = pendingByKey[key] ?: return@schedule
            if (active.attempts > maxRetries) {
                pendingByKey.remove(key)
                onDeliveryFailed?.invoke(active.targetPeerId, active.envelope.seqId)
                return@schedule
            }
            active.attempts += 1
            if (active.targetPeerId in delegate.connectedPeerIds()) {
                try { delegate.sendToPeer(active.targetPeerId, active.envelope) } catch (_: Throwable) {}
            }
            scheduleRetry(key, active)
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun handleIncoming(fromPeerId: String, msg: PeerMessage) {
        when (msg) {
            is PeerMessage.AckFrame -> {
                // An ACK for another sequence space (an earlier wrapper's seq numbers) is not ours.
                if (msg.session.isNotEmpty() && msg.session != session) return
                val key = "$fromPeerId#${msg.seqId}"
                val pending = pendingByKey.remove(key)
                pending?.retryTask?.cancel(false)
                if (!msg.ok && pending != null && pending.attempts <= maxRetries) {
                    // Peer detected CRC corruption — re-transmit immediately!
                    pending.attempts += 1
                    pendingByKey[key] = pending
                    scheduleRetry(key, pending)
                    try { delegate.sendToPeer(fromPeerId, pending.envelope) } catch (_: Throwable) {}
                } else if (!msg.ok && pending != null) {
                    // A negative ACK on the last allowed attempt exhausts the budget, same as a timeout.
                    onDeliveryFailed?.invoke(pending.targetPeerId, pending.envelope.seqId)
                }
            }
            is PeerMessage.ReliableEnvelope -> {
                if (msg.seqId <= 0L) {
                    onIntegrityError?.invoke(fromPeerId, "Invalid seq=${msg.seqId}")
                    return
                }
                if (msg.payloadBase64.length > MAX_ENVELOPE_BASE64_CHARS) {
                    onIntegrityError?.invoke(fromPeerId, "Oversized envelope on seq=${msg.seqId}")
                    return
                }
                val raw = runCatching { Base64.getDecoder().decode(msg.payloadBase64) }.getOrNull()
                if (raw == null || raw.size > MAX_ENVELOPE_PAYLOAD_BYTES ||
                    !computeCrc32Hex(raw).equals(msg.crc32Hex, ignoreCase = true)
                ) {
                    onIntegrityError?.invoke(fromPeerId, "Checksum mismatch on seq=${msg.seqId}; requesting retry")
                    try { delegate.sendToPeer(fromPeerId, PeerMessage.AckFrame(seqId = msg.seqId, ok = false, session = msg.session)) } catch (_: Throwable) {}
                    return
                }
                // A positive ACK means "delivered": it is sent only once the frame has reached the
                // consumer (or its pre-listener buffer), or for a duplicate of one that did. A frame that
                // can't be decoded or tracked gets no ACK, so the sender retries and then reports failure.
                val inner = runCatching { decodePayload(raw) }.getOrNull()
                if (inner == null) {
                    onIntegrityError?.invoke(fromPeerId, "Corrupt payload on seq=${msg.seqId}")
                    return
                }
                val flightKey = "$fromPeerId#${msg.session}#${msg.seqId}"
                val verdict = synchronized(seenLock) {
                    admit(fromPeerId, msg).also { if (it == Admission.NEW) inFlight.add(flightKey) }
                }
                when (verdict) {
                    Admission.REJECTED -> return
                    // The first copy may still fail to be taken: no ACK yet, so the sender keeps retrying.
                    Admission.IN_FLIGHT -> return
                    Admission.DUPLICATE -> {
                        ack(fromPeerId, msg)
                        return
                    }
                    Admission.NEW -> Unit
                }
                val taken = try {
                    deliverUpstream(fromPeerId, inner)
                } finally {
                    synchronized(seenLock) { inFlight.remove(flightKey) }
                }
                if (!taken) {
                    // Not taken (buffer full): forget it so the sender's retry is delivered later.
                    synchronized(seenLock) {
                        if (sessionByPeer[fromPeerId] == msg.session) seenSeqByPeer[fromPeerId]?.remove(msg.seqId)
                    }
                    return
                }
                ack(fromPeerId, msg)
            }
            else -> {
                // Backward-compatible passthrough for legacy unwrapped frames
                deliverUpstream(fromPeerId, msg)
            }
        }
    }

    private enum class Admission { NEW, DUPLICATE, IN_FLIGHT, REJECTED }

    private fun ack(toPeerId: String, envelope: PeerMessage.ReliableEnvelope) {
        try {
            delegate.sendToPeer(toPeerId, PeerMessage.AckFrame(seqId = envelope.seqId, ok = true, session = envelope.session))
        } catch (_: Throwable) {}
    }

    /**
     * Decides whether [msg] is new in its sender's current sequence space. A frame from a new space
     * (the peer rebound its transport) starts a fresh window; one from a space the peer has left is
     * rejected. Call with [seenLock] held.
     */
    private fun admit(fromPeerId: String, msg: PeerMessage.ReliableEnvelope): Admission {
        val known = sessionByPeer[fromPeerId]
        if (known != msg.session) {
            if (retiredSessionsByPeer[fromPeerId]?.contains(msg.session) == true) return Admission.REJECTED
            // A wrapper older than the current one: a late frame, not a replacement.
            if (known != null && sessionEpoch(msg.session) < sessionEpoch(known)) {
                val retired = retiredSessionsByPeer.getOrPut(fromPeerId) { ArrayDeque() }
                retired.addLast(msg.session)
                while (retired.size > MAX_RETIRED_SESSIONS) retired.removeFirst()
                return Admission.REJECTED
            }
            if (known == null && !seenSeqByPeer.containsKey(fromPeerId) && sessionByPeer.size >= MAX_TRACKED_PEERS) {
                return Admission.REJECTED
            }
            if (known != null) {
                val retired = retiredSessionsByPeer.getOrPut(fromPeerId) { ArrayDeque() }
                retired.addLast(known)
                while (retired.size > MAX_RETIRED_SESSIONS) retired.removeFirst()
            }
            sessionByPeer[fromPeerId] = msg.session
            seenSeqByPeer.remove(fromPeerId)
            minAcceptedSeqByPeer.remove(fromPeerId)
        }
        val floor = minAcceptedSeqByPeer[fromPeerId] ?: 1L
        // Below the window floor: delivered long ago in this space.
        if (msg.seqId < floor) return Admission.DUPLICATE
        val seen = seenSeqByPeer.computeIfAbsent(fromPeerId) { HashSet() }
        if (!seen.add(msg.seqId)) {
            return if ("$fromPeerId#${msg.session}#${msg.seqId}" in inFlight) Admission.IN_FLIGHT else Admission.DUPLICATE
        }
        if (seen.size > MAX_SEEN_PER_PEER) {
            val newFloor = (seen.maxOrNull() ?: msg.seqId) - (MAX_SEEN_PER_PEER / 2)
            if (newFloor > floor) {
                minAcceptedSeqByPeer[fromPeerId] = newFloor
                seen.removeIf { it < newFloor }
            }
        }
        return Admission.NEW
    }

    /**
     * Hands a message to the upstream listener, or buffers it (bounded) until one is set. Returns
     * false when it could not be taken, so the caller withholds the ACK and the sender retries.
     */
    private fun deliverUpstream(fromPeerId: String, message: PeerMessage): Boolean {
        val listener = synchronized(upstreamLock) {
            val current = upstreamListener
            when {
                current == null || drainingBacklog -> {
                    // No consumer yet, or the backlog is replaying: queue behind it, in arrival order.
                    if (earlyMessages.size >= MAX_EARLY_MESSAGES) return false
                    earlyMessages.addLast(fromPeerId to message)
                    null
                }
                else -> current
            }
        } ?: return true
        listener(fromPeerId, message)
        return true
    }

    companion object {
        private val lastSessionEpoch = AtomicLong(0L)

        /** A creation stamp that never repeats or goes back within this process. */
        private fun nextSessionEpoch(): Long =
            lastSessionEpoch.updateAndGet { prev -> maxOf(prev + 1, System.currentTimeMillis()) }

        /** The creation stamp of a session id, or 0 for an id without one. */
        internal fun sessionEpoch(session: String): Long =
            session.substringBefore('.', "").toLongOrNull() ?: 0L

        /** Inner frame cap; after base64 + envelope it still fits the 4.5 MiB wire/relay limits. */
        private const val MAX_ENVELOPE_PAYLOAD_BYTES = 3 * 1024 * 1024
        private const val MAX_ENVELOPE_BASE64_CHARS = ((MAX_ENVELOPE_PAYLOAD_BYTES + 2) / 3) * 4 + 16
        private const val MAX_SEEN_PER_PEER = 512
        private const val MAX_TRACKED_PEERS = 64
        private const val MAX_EARLY_MESSAGES = 512
        private const val MAX_RETIRED_SESSIONS = 8

        fun computeCrc32Hex(data: ByteArray): String {
            val crc = CRC32()
            crc.update(data)
            return crc.value.toString(16).padStart(8, '0')
        }
    }
}
