package com.competitivewords.app.network

import android.content.Context
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.hexToBytesOrNull
import com.competitivewords.core.crypto.toHex
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Local Offline P2P Transport backed by Google Nearby Connections (Bluetooth + Wi-Fi Direct/Hotspot).
 * Requires no internet or Wi-Fi router (ADR-0002).
 *
 * When [localPrivateKeyHex] is provided, each Nearby endpoint cryptographically proves its
 * Ed25519 identity by signing Google Nearby's UKEY2 `authenticationDigits` before any game
 * message is accepted, preventing nearby attackers from spoofing another player's peer ID.
 */
class NearbyConnectionsTransport(
    context: Context,
    override val localPeerId: String,
    private val displayName: String,
    private val localPrivateKeyHex: String? = null
) : PeerTransport {

    companion object {
        const val SERVICE_ID = "com.competitivewords.app.NEARBY_P2P"
        private const val MAX_PEERS = 8
        private const val MAX_PAYLOAD_BYTES = 2 * 1024 * 1024
        private const val TAG = "NearbyTransport"
        private const val AUTH_FRAME_PREFIX = "CW-NAUTH:"
        /** A connected endpoint that hasn't proven its identity by then is dropped, freeing its peer slot. */
        private const val IDENTITY_PROOF_DEADLINE_MS = 15_000L
        /** At most one STREAM payload is read per endpoint at a time, and this many in total. */
        private const val MAX_CONCURRENT_STREAM_READERS = 4
        /** A stream that hasn't finished by then is closed, which ends its reader thread. */
        private const val STREAM_READ_DEADLINE_MS = 30_000L

        internal fun buildAuthSignPayload(peerId: String, authDigits: String): ByteArray =
            "CW-NEARBY-AUTH:$SERVICE_ID:$peerId:$authDigits".toByteArray(Charsets.UTF_8)

        internal fun signAuthDigits(privateKeyHex: String, peerId: String, authDigits: String): String? {
            val seed = hexToBytesOrNull(privateKeyHex.trim()) ?: return null
            if (seed.size != 32) return null
            return try {
                Ed25519.sign(buildAuthSignPayload(peerId, authDigits), seed).toHex()
            } catch (_: Throwable) {
                null
            } finally {
                seed.fill(0)
            }
        }

        internal fun verifyAuthDigits(claimedPeerId: String, authDigits: String, signatureHex: String): Boolean {
            val cleanPeerId = claimedPeerId.trim()
            if (!PeerChannelCrypto.isValidEd25519Hex(cleanPeerId)) return false
            val sigBytes = hexToBytesOrNull(signatureHex.trim()) ?: return false
            val pubBytes = hexToBytesOrNull(cleanPeerId) ?: return false
            if (sigBytes.size != 64 || pubBytes.size != 32) return false
            return runCatching {
                Ed25519.verify(buildAuthSignPayload(cleanPeerId, authDigits), sigBytes, pubBytes)
            }.getOrDefault(false)
        }
    }

    private val client: ConnectionsClient = Nearby.getConnectionsClient(context.applicationContext)
    private val pendingEndpoints = ConcurrentHashMap.newKeySet<String>()
    private val connectedEndpoints = ConcurrentHashMap.newKeySet<String>()
    private val endpointAuthDigits = ConcurrentHashMap<String, String>()
    private val endpointToPeerId = ConcurrentHashMap<String, String>()
    private val peerIdToEndpoint = ConcurrentHashMap<String, String>()

    @Volatile private var msgListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connListener: ((String, Boolean) -> Unit)? = null
    @Volatile private var discoveryListener: ((endpointId: String, name: String) -> Unit)? = null

    private fun requiresCryptographicAuth(): Boolean =
        !localPrivateKeyHex.isNullOrBlank() && PeerChannelCrypto.isValidEd25519Hex(localPeerId)

    private fun sendIdentityProof(endpointId: String) {
        val privHex = localPrivateKeyHex?.takeIf { it.isNotBlank() } ?: return
        val authDigits = endpointAuthDigits[endpointId] ?: return
        val sigHex = signAuthDigits(privHex, localPeerId, authDigits) ?: return
        val frame = "$AUTH_FRAME_PREFIX$localPeerId|$sigHex".toByteArray(Charsets.UTF_8)
        client.sendPayload(endpointId, Payload.fromBytes(frame))
    }

    /**
     * Binds a verified peer ID to [endpointId]. Returns the normalized ID only when this creates a new
     * binding; a repeated valid proof is a no-op (null), so "connected" is reported once.
     */
    private fun bindVerifiedEndpointPeerId(endpointId: String, claimedPeerId: String, signatureHex: String): String? {
        val clean = claimedPeerId.trim()
        if (clean.isEmpty() || clean == localPeerId) return null
        val authDigits = endpointAuthDigits[endpointId] ?: return null
        if (!verifyAuthDigits(clean, authDigits, signatureHex)) return null
        if (endpointToPeerId[endpointId] != null) return null
        val existingOwner = peerIdToEndpoint.putIfAbsent(clean, endpointId)
        if (existingOwner != null && existingOwner != endpointId) return null
        endpointToPeerId[endpointId] = clean
        return clean
    }

    private val proofDeadlineHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val proofDeadlines = ConcurrentHashMap<String, Runnable>()

    private fun scheduleProofDeadline(endpointId: String) {
        cancelProofDeadline(endpointId)
        val task = Runnable {
            proofDeadlines.remove(endpointId)
            if (endpointId in connectedEndpoints && endpointToPeerId[endpointId] == null) {
                client.disconnectFromEndpoint(endpointId)
                closeStreamReader(endpointId)
                // A local disconnect doesn't report onDisconnected, so release the slot here.
                connectedEndpoints.remove(endpointId)
                pendingEndpoints.remove(endpointId)
                endpointAuthDigits.remove(endpointId)
            }
        }
        proofDeadlines[endpointId] = task
        proofDeadlineHandler.postDelayed(task, IDENTITY_PROOF_DEADLINE_MS)
    }

    private fun cancelProofDeadline(endpointId: String) {
        proofDeadlines.remove(endpointId)?.let { proofDeadlineHandler.removeCallbacks(it) }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (endpointId !in connectedEndpoints) return
            if (payload.type == Payload.Type.STREAM) {
                // Large frames (e.g. long Growing Board snapshots) arrive as a stream; read it off the
                // main thread with the same size cap, then handle it like a BYTES payload.
                val stream = payload.asStream()?.asInputStream() ?: return
                // Identity proofs are small BYTES frames, so an endpoint that hasn't proven itself has no
                // reason to stream. Each endpoint gets one reader at a time, with a global cap and a deadline.
                val unproven = requiresCryptographicAuth() && endpointToPeerId[endpointId] == null
                val admitted = !unproven && synchronized(activeStreamReaders) {
                    if (endpointId in activeStreamReaders || activeStreamReaders.size >= MAX_CONCURRENT_STREAM_READERS) {
                        false
                    } else {
                        activeStreamReaders[endpointId] = stream
                        true
                    }
                }
                if (!admitted) {
                    val _ = runCatching { stream.close() }
                    client.cancelPayload(payload.id)
                    return
                }
                val deadline = Runnable { closeStreamReader(endpointId, stream) }
                proofDeadlineHandler.postDelayed(deadline, STREAM_READ_DEADLINE_MS)
                Thread {
                    val bytes = try {
                        runCatching { stream.use { readBounded(it, MAX_PAYLOAD_BYTES) } }.getOrNull()
                    } finally {
                        proofDeadlineHandler.removeCallbacks(deadline)
                        synchronized(activeStreamReaders) { activeStreamReaders.remove(endpointId, stream) }
                    }
                    if (bytes != null) proofDeadlineHandler.post { handleIncomingBytes(endpointId, bytes) }
                }.apply { isDaemon = true }.start()
                return
            }
            val bytes = payload.asBytes() ?: return
            handleIncomingBytes(endpointId, bytes)
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    /** Open STREAM payload readers, by endpoint; closed on disconnect, stop, or deadline. */
    private val activeStreamReaders = HashMap<String, java.io.InputStream>()

    private fun closeStreamReader(endpointId: String, stream: java.io.InputStream? = null) {
        val open = synchronized(activeStreamReaders) {
            val current = activeStreamReaders[endpointId]
            if (current != null && (stream == null || current === stream)) activeStreamReaders.remove(endpointId) else null
        }
        open?.let { val _ = runCatching { it.close() } }
    }

    private fun closeAllStreamReaders() {
        val open = synchronized(activeStreamReaders) {
            val all = activeStreamReaders.values.toList()
            activeStreamReaders.clear()
            all
        }
        open.forEach { val _ = runCatching { it.close() } }
    }

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            if (out.size() + n > limit) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun handleIncomingBytes(endpointId: String, bytes: ByteArray) {
        run {
            if (endpointId !in connectedEndpoints) return
            if (bytes.isEmpty() || bytes.size > MAX_PAYLOAD_BYTES) return

            // Intercept Ed25519 identity proof frame bound to Nearby UKEY2 authDigits before decoding PeerMessage
            if (bytes.size <= 512) {
                val prefixBytes = AUTH_FRAME_PREFIX.toByteArray(Charsets.UTF_8)
                if (bytes.size > prefixBytes.size &&
                    bytes.copyOfRange(0, prefixBytes.size).contentEquals(prefixBytes)
                ) {
                    val body = String(bytes, prefixBytes.size, bytes.size - prefixBytes.size, Charsets.UTF_8)
                    val sep = body.indexOf('|')
                    if (sep > 0) {
                        val claimedPeerId = body.substring(0, sep)
                        val sigHex = body.substring(sep + 1)
                        val boundPeerId = bindVerifiedEndpointPeerId(endpointId, claimedPeerId, sigHex)
                        if (boundPeerId != null) {
                            cancelProofDeadline(endpointId)
                            connListener?.invoke(boundPeerId, true)
                        }
                    }
                    return
                }
            }

            // Fail closed when local Ed25519 identity is configured: drop unauthenticated game frames
            val verifiedPeerId = endpointToPeerId[endpointId]
            if (verifiedPeerId == null && requiresCryptographicAuth()) {
                return
            }

            val message = runCatching { WireCodec.decode(bytes) }.getOrNull() ?: return
            if (verifiedPeerId == null && message is PeerMessage.LobbyHello) {
                // Legacy/test mode without Ed25519 keys
                val claimed = message.peerId.trim()
                if (claimed.isEmpty() || claimed == localPeerId) return
                val existingEndpoint = peerIdToEndpoint[claimed]
                if (existingEndpoint != null && existingEndpoint != endpointId && existingEndpoint in connectedEndpoints) {
                    return
                }
                if (peerIdToEndpoint.putIfAbsent(claimed, endpointId) != null && peerIdToEndpoint[claimed] != endpointId) {
                    return
                }
                endpointToPeerId[endpointId] = claimed
            }
            val peerId = endpointToPeerId[endpointId] ?: endpointId
            msgListener?.invoke(peerId, message)
        }
    }

    /** BYTES payloads are capped by Nearby; anything larger goes as a STREAM payload. */
    private fun payloadFor(frame: ByteArray): Payload =
        if (frame.size > ConnectionsClient.MAX_BYTES_DATA_SIZE) {
            Payload.fromStream(java.io.ByteArrayInputStream(frame))
        } else {
            Payload.fromBytes(frame)
        }

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (connectedEndpoints.size + pendingEndpoints.size >= MAX_PEERS &&
                endpointId !in connectedEndpoints &&
                endpointId !in pendingEndpoints
            ) {
                client.rejectConnection(endpointId)
                return
            }
            pendingEndpoints.add(endpointId)
            endpointAuthDigits[endpointId] = info.authenticationDigits
            client.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            pendingEndpoints.remove(endpointId)
            if (result.status.isSuccess) {
                if (connectedEndpoints.size >= MAX_PEERS && endpointId !in connectedEndpoints) {
                    endpointAuthDigits.remove(endpointId)
                    client.disconnectFromEndpoint(endpointId)
                    return
                }
                connectedEndpoints.add(endpointId)
                sendIdentityProof(endpointId)
                if (requiresCryptographicAuth()) scheduleProofDeadline(endpointId)
                if (!requiresCryptographicAuth()) {
                    val peerId = endpointToPeerId[endpointId] ?: endpointId
                    connListener?.invoke(peerId, true)
                }
            } else {
                connectedEndpoints.remove(endpointId)
                endpointAuthDigits.remove(endpointId)
                val peerId = endpointToPeerId.remove(endpointId)
                if (peerId != null) {
                    peerIdToEndpoint.remove(peerId, endpointId)
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            cancelProofDeadline(endpointId)
            closeStreamReader(endpointId)
            pendingEndpoints.remove(endpointId)
            connectedEndpoints.remove(endpointId)
            endpointAuthDigits.remove(endpointId)
            val peerId = endpointToPeerId.remove(endpointId) ?: endpointId
            peerIdToEndpoint.remove(peerId, endpointId)
            connListener?.invoke(peerId, false)
        }
    }

    fun startAdvertising(onError: (String) -> Unit = {}) {
        val options = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startAdvertising(displayName, SERVICE_ID, lifecycleCallback, options)
            .addOnFailureListener { onError(it.message ?: "Nearby advertising failed") }
    }

    fun startDiscovery(onEndpointFound: (String, String) -> Unit, onError: (String) -> Unit = {}) {
        discoveryListener = onEndpointFound
        val options = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startDiscovery(
            SERVICE_ID,
            object : EndpointDiscoveryCallback() {
                override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
                    discoveryListener?.invoke(endpointId, info.endpointName)
                }

                override fun onEndpointLost(endpointId: String) = Unit
            },
            options
        ).addOnFailureListener { onError(it.message ?: "Nearby discovery failed") }
    }

    fun requestConnection(endpointId: String, onError: (String) -> Unit = {}) {
        client.requestConnection(displayName, endpointId, lifecycleCallback)
            .addOnFailureListener { onError(it.message ?: "Nearby connect failed") }
    }

    fun stopAll() {
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        proofDeadlines.values.forEach { proofDeadlineHandler.removeCallbacks(it) }
        proofDeadlines.clear()
        closeAllStreamReaders()
        pendingEndpoints.clear()
        connectedEndpoints.clear()
        endpointAuthDigits.clear()
        endpointToPeerId.clear()
        peerIdToEndpoint.clear()
    }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val endpoint = peerIdToEndpoint[targetPeerId] ?: return
        client.sendPayload(endpoint, payloadFor(WireCodec.encode(message)))
            .addOnFailureListener { android.util.Log.w(TAG, "Nearby send to $targetPeerId failed", it) }
    }

    override fun broadcast(message: PeerMessage) {
        val endpoints = peerIdToEndpoint.values.toList()
        if (endpoints.isEmpty()) return
        client.sendPayload(endpoints, payloadFor(WireCodec.encode(message)))
            .addOnFailureListener { android.util.Log.w(TAG, "Nearby broadcast failed", it) }
    }

    override fun setMessageListener(listener: (String, PeerMessage) -> Unit) {
        msgListener = listener
    }

    override fun setConnectionListener(listener: (String, Boolean) -> Unit) {
        connListener = listener
    }

    override fun connectedPeerIds(): Set<String> = peerIdToEndpoint.keys.toSet()
}
