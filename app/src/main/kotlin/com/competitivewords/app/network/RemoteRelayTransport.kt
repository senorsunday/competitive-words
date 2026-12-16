package com.competitivewords.app.network

import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.SecretKey

/**
 * Network configuration for remote internet rooms and zero-server direct invites.
 * Kept backward-compatible with persisted LocalStorageRepository settings.
 */
data class NetworkSettings(
    val signalingServerUrl: String = "wss://competitive-words-signaling.fly.dev/ws",
    val stunUrls: List<String> = listOf(
        "stun:stun.l.google.com:19302",
        "stun:stun1.l.google.com:19302"
    ),
    val turnUrl: String = "",
    val turnUsername: String = "",
    val turnCredential: String = "",
    val autoImportMessageTurns: Boolean = false,
    val useWebRedirectLinks: Boolean = false
) {
    fun shareLinkFormat(): com.competitivewords.core.util.ShareLinkFormat =
        com.competitivewords.core.util.ShareLinkFormat.fromUseWebRedirect(useWebRedirectLinks)

    companion object {
        /**
         * Returns true if [rawUrl] uses plaintext `ws://` or `http://` targeting a non-loopback
         * host, contains embedded userinfo credentials, or cannot be parsed.
         * Matches Android's `network_security_config.xml` which restricts cleartext to loopback.
         */
        fun isInsecureRemoteRelayUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return true
            if (uri.userInfo != null) return true
            val scheme = uri.scheme?.lowercase() ?: return true
            if (scheme == "wss" || scheme == "https") return false
            if (scheme != "ws" && scheme != "http") return true
            val host = uri.host?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return true
            return host != "localhost" && host != "127.0.0.1" && host != "::1"
        }
    }
}

/**
 * Pure-Kotlin Remote Internet Transport replacing `io.getstream:stream-webrtc-android`
 * (eliminating the ~43 MB native Chromium media stack).
 *
 * Supports BOTH:
 *  1. 1-step 6-character Room Codes via the Go WebSocket signaling/relay server
 *     (`wss://competitive-words-signaling.fly.dev/ws` or any user-configured URL), with
 *     end-to-end ECDH P-256 + AES-256-GCM encryption, Ed25519-signed key exchange (when keys are
 *     present), 6-digit SAS safety codes, replay protection, and transparent payload chunking.
 *     Uses the clean `"relay"` envelope type when advertised by the server, and seamlessly
 *     falls back to `"ice"` envelope relaying on older un-redeployed signaling servers.
 *  2. Zero-server manual CW2 invite/reply code exchange via [DirectPeerLink] (STUN + UDP
 *     hole-punching + direct TCP fallback, E2E encrypted).
 */
class RemoteRelayTransport(
    override val localPeerId: String,
    private val settings: NetworkSettings = NetworkSettings(),
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val localPrivateKeyHex: String? = null
) : PeerTransport {

    companion object {
        private const val RELAY_CHUNK_RAW_BYTES = 24 * 1024
        // 192 × 24 KiB = 4.5 MiB per message: enough for the initial shuffle of the largest bag the
        // ruleset editor allows (10,000 tiles, about 3.5 MB once wrapped for reliable delivery).
        // Sender and receiver share this limit, and it matches WireCodec.MAX_WIRE_BYTES and the
        // reliable-envelope payload cap so no layer rejects what another admits.
        private const val MAX_RELAY_CHUNKS = 192
        /** Below the server's 120-frame burst and 60/s refill, leaving room for join/ping frames. */
        private const val RELAY_PACE_BURST = 100
        private const val RELAY_PACE_PER_SECOND = 50.0
        private const val MAX_RELAY_CHUNK_B64_CHARS = 48 * 1024
        private const val MAX_RELAY_CIPHERTEXT_BYTES = MAX_RELAY_CHUNKS * RELAY_CHUNK_RAW_BYTES
        private const val MAX_INBOUND_CHUNK_BUFFERS = 32
        /** One peer can't hold more than this many unfinished multipart messages at once. */
        private const val MAX_INBOUND_CHUNK_BUFFERS_PER_PEER = 4
        /** Unfinished multipart messages older than this are dropped so they can't hold buffer slots. */
        private const val INBOUND_CHUNK_TTL_MS = 30_000L
        private const val MAX_PENDING_OUTBOUND_PEERS = 32
        private const val MAX_PENDING_OUTBOUND_PER_PEER = 64
        private const val MAX_SEEN_MSG_IDS_PER_PEER = 256

        internal fun relayDataAad(fromPeerId: String, toPeerId: String, msgId: Int): ByteArray =
            "CW-WS-RELAY-V1:$fromPeerId:$toPeerId:$msgId".toByteArray(Charsets.UTF_8)

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private data class EphemeralKeyState(
        val keyPair: java.security.KeyPair,
        val pubEncoded: String
    )

    private fun newEphemeralKeyState(): EphemeralKeyState {
        val kp = PeerChannelCrypto.generateEphemeralKeyPair()
        return EphemeralKeyState(kp, PeerChannelCrypto.encodePublicKey(kp))
    }

    @Volatile private var relayKeyState: EphemeralKeyState = newEphemeralKeyState()
    internal val currentLocalPubKeyEncoded: String get() = relayKeyState.pubEncoded
    private val directLinkKeyPair = PeerChannelCrypto.generateEphemeralKeyPair()

    // E2E session state per remote peer connected via WebSocket relay
    private val relayPeerKeys = ConcurrentHashMap<String, SecretKey>()
    private val relayConnectedPeers = ConcurrentHashMap.newKeySet<String>()
    private val sentKxToPeers = ConcurrentHashMap.newKeySet<String>()
    private val peerSafetyCodes = ConcurrentHashMap<String, String>()
    private val authenticatedRelayPeers = ConcurrentHashMap.newKeySet<String>()
    private val seenRelayMsgIds = ConcurrentHashMap<String, LinkedHashSet<Int>>()
    private val minSeenRelayMsgId = ConcurrentHashMap<String, Int>()
    private val pendingOutbound = ConcurrentHashMap<String, ConcurrentLinkedQueue<ByteArray>>()
    private val peerChannelLocks = ConcurrentHashMap<String, Any>()
    private val inboundChunkBuffers = ConcurrentHashMap<String, ConcurrentHashMap<Int, ByteArray>>()
    private val inboundChunkStartedAt = ConcurrentHashMap<String, Long>()

    private fun expireStaleInboundChunks(now: Long) {
        val it = inboundChunkStartedAt.entries.iterator()
        while (it.hasNext()) {
            val (key, started) = it.next()
            if (now - started > INBOUND_CHUNK_TTL_MS) {
                inboundChunkBuffers.remove(key)
                it.remove()
            }
        }
    }
    private val nextMsgId = AtomicInteger(1)

    @Volatile private var relaySocket: WebSocket? = null
    @Volatile private var activeRoomCode: String? = null
    @Volatile private var hostReconnectToken: String? = null
    @Volatile private var serverSupportsRelayType: Boolean = false
    @Volatile private var msgListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connListener: ((String, Boolean) -> Unit)? = null
    private val closed = AtomicBoolean(false)

    private fun peerLock(peerId: String): Any = peerChannelLocks.computeIfAbsent(peerId) { Any() }

    private val directLink = DirectPeerLink(
        localPeerId = localPeerId,
        localKeyPair = directLinkKeyPair,
        stunUrls = settings.stunUrls,
        onPeerConnected = { remotePeerId -> connListener?.invoke(remotePeerId, true) },
        onPeerDisconnected = { remotePeerId -> connListener?.invoke(remotePeerId, false) },
        onMessage = { remotePeerId, msg -> msgListener?.invoke(remotePeerId, msg) }
    )

    fun safetyCodeForPeer(peerId: String): String? = peerSafetyCodes[peerId]

    fun isPeerAuthenticated(peerId: String): Boolean = peerId in authenticatedRelayPeers

    // ---- Mode 1: 1-Step 6-Character Room Codes via Go WebSocket Signaling/Relay Server ----

    fun createRoomViaSignaling(
        onRoomCreated: (roomCode: String) -> Unit,
        onError: (String) -> Unit
    ) {
        activeRoomCode = null
        hostReconnectToken = null
        connectRelay(
            onOpen = { ws ->
                ws.send(JSONObject().apply {
                    put("type", "create_room")
                    put("peerId", localPeerId)
                }.toString())
            },
            onRoomReady = { code, _ -> onRoomCreated(code) },
            onError = onError
        )
    }

    fun joinRoomViaSignaling(
        roomCode: String,
        onJoined: (roomCode: String, existingPeers: List<String>) -> Unit,
        onError: (String) -> Unit
    ) {
        val normalizedRoom = roomCode.trim().uppercase()
        val tokenForRoom = if (activeRoomCode == normalizedRoom) hostReconnectToken else null
        if (tokenForRoom == null) {
            hostReconnectToken = null
        }
        connectRelay(
            onOpen = { ws ->
                ws.send(JSONObject().apply {
                    put("type", "join_room")
                    put("room", normalizedRoom)
                    put("peerId", localPeerId)
                    if (!tokenForRoom.isNullOrBlank()) {
                        put("hostToken", tokenForRoom)
                    }
                }.toString())
            },
            onRoomReady = { code, peers ->
                onJoined(code, peers)
                for (remotePeer in peers) {
                    if (remotePeer != localPeerId) {
                        initiateKeyExchange(remotePeer)
                    }
                }
            },
            onError = onError
        )
    }

    private fun connectRelay(
        onOpen: (WebSocket) -> Unit,
        onRoomReady: (String, List<String>) -> Unit,
        onError: (String) -> Unit
    ) {
        val url = settings.signalingServerUrl.trim()
        if (url.isEmpty()) {
            onError("Signaling server URL is empty")
            return
        }
        if (NetworkSettings.isInsecureRemoteRelayUrl(url)) {
            onError("Refusing insecure plaintext relay URL; use wss:// for remote servers")
            return
        }
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: Exception) {
            onError(e.message ?: "Invalid signaling server URL")
            return
        }

        relaySocket?.close(1000, "reconnecting")
        disconnectAllRelayPeers()
        // Rotate ephemeral ECDH keypair on every fresh relay connection for forward secrecy
        relayKeyState = newEphemeralKeyState()
        serverSupportsRelayType = false

        relaySocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closed.get()) {
                    webSocket.close(1000, "closed")
                    return
                }
                onOpen(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closed.get()) return
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("type")) {
                    "room_created", "room_joined" -> {
                        val capsArr = json.optJSONArray("capabilities")
                        if (capsArr != null) {
                            for (i in 0 until capsArr.length()) {
                                if (capsArr.optString(i) == "relay") {
                                    serverSupportsRelayType = true
                                }
                            }
                        }
                        val code = json.getString("room")
                        activeRoomCode = code
                        if (json.optString("type") == "room_created") {
                            val token = json.optString("hostToken", "").trim()
                            if (token.isNotEmpty()) {
                                hostReconnectToken = token
                            }
                        }
                        val peersArr = json.optJSONArray("peers")
                        val peers = buildList {
                            if (peersArr != null) {
                                for (i in 0 until peersArr.length()) add(peersArr.getString(i))
                            }
                        }
                        onRoomReady(code, peers)
                    }

                    "peer_joined" -> {
                        val joinedPeer = json.optString("peerId")
                        if (joinedPeer.isNotBlank() && joinedPeer != localPeerId) {
                            initiateKeyExchange(joinedPeer)
                        }
                    }

                    "peer_left" -> {
                        val leftPeer = json.optString("peerId")
                        if (leftPeer.isNotBlank()) {
                            cleanupPeerState(leftPeer)
                            if (relayConnectedPeers.remove(leftPeer)) {
                                connListener?.invoke(leftPeer, false)
                            }
                        }
                    }

                    "relay", "ice" -> {
                        val from = json.optString("peerId")
                        if (from.isBlank() || from == localPeerId) return
                        val payload = json.optJSONObject("payload") ?: return
                        if (!payload.optBoolean("cw_relay", false)) return
                        handleRelayPayload(from, payload)
                    }

                    "error" -> {
                        onError(json.optString("error", "Signaling error"))
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (relaySocket == webSocket) {
                    disconnectAllRelayPeers()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (relaySocket == webSocket) {
                    disconnectAllRelayPeers()
                }
                if (!closed.get()) {
                    onError(t.message ?: "Relay connection failed (use zero-server invite fallback)")
                }
            }
        })
    }

    private fun initiateKeyExchange(remotePeerId: String) {
        sentKxToPeers.add(remotePeerId)
        val pubEncoded = relayKeyState.pubEncoded
        val payload = JSONObject().apply {
            put("cw_relay", true)
            put("k", "kx")
            put("pub", pubEncoded)
            val privHex = localPrivateKeyHex
            if (!privHex.isNullOrBlank() && PeerChannelCrypto.isValidEd25519Hex(localPeerId)) {
                runCatching {
                    PeerChannelCrypto.signKeyExchange(privHex, localPeerId, remotePeerId, pubEncoded)
                }.getOrNull()?.let { put("sig", it) }
            }
        }
        sendEnvelope(targetPeerId = remotePeerId, payload = payload)
    }

    private fun handleRelayPayload(fromPeerId: String, payload: JSONObject) {
        when (payload.optString("k")) {
            "kx" -> {
                // Reject unsolicited mid-session key replacement (prevents relay MITM rekeying)
                if (relayPeerKeys.containsKey(fromPeerId)) return
                val remotePub = payload.optString("pub").trim()
                if (remotePub.isBlank()) return
                val sigHex = payload.optString("sig", "").trim()
                val localHasEd25519 = !localPrivateKeyHex.isNullOrBlank() &&
                    PeerChannelCrypto.isValidEd25519Hex(localPeerId)
                val remoteHasEd25519 = PeerChannelCrypto.isValidEd25519Hex(fromPeerId)
                var peerAuthenticated = false
                if (sigHex.isNotEmpty()) {
                    val valid = PeerChannelCrypto.verifyKeyExchange(
                        remotePeerIdPublicKeyHex = fromPeerId,
                        remotePeerId = fromPeerId,
                        localPeerId = localPeerId,
                        remoteEphemeralPubKeyEncoded = remotePub,
                        signatureHex = sigHex
                    )
                    if (!valid) return
                    peerAuthenticated = true
                } else if (localHasEd25519 && remoteHasEd25519) {
                    // Downgrade protection: both peers have Ed25519 identity keys, so reject unsigned KX
                    return
                }

                val keyState = relayKeyState
                val sharedKey = runCatching {
                    PeerChannelCrypto.deriveSharedAesKey(
                        localPrivateKey = keyState.keyPair.private,
                        remotePublicKeyEncoded = remotePub,
                        peerIdA = localPeerId,
                        peerIdB = fromPeerId
                    )
                }.getOrNull() ?: return

                val installed = synchronized(peerLock(fromPeerId)) {
                    if (relayPeerKeys.putIfAbsent(fromPeerId, sharedKey) != null) {
                        false
                    } else {
                        peerSafetyCodes[fromPeerId] = PeerChannelCrypto.computeSafetyCode(
                            localPubKeyEncoded = keyState.pubEncoded,
                            remotePubKeyEncoded = remotePub,
                            peerIdA = localPeerId,
                            peerIdB = fromPeerId
                        )
                        if (peerAuthenticated) {
                            authenticatedRelayPeers.add(fromPeerId)
                        }
                        flushPendingOutboundLocked(fromPeerId, sharedKey)
                        true
                    }
                }
                if (!installed) return
                // Reply with our own public key if we haven't already sent it to this peer
                if (sentKxToPeers.add(fromPeerId)) {
                    initiateKeyExchange(fromPeerId)
                }
                if (relayConnectedPeers.add(fromPeerId)) {
                    connListener?.invoke(fromPeerId, true)
                }
            }

            "d" -> {
                val sharedKey = relayPeerKeys[fromPeerId] ?: return
                val msgId = payload.optInt("id", -1)
                val idx = payload.optInt("i", 0)
                val total = payload.optInt("n", 1)
                val dataB64 = payload.optString("b")
                if (
                    msgId < 0 ||
                    total <= 0 ||
                    total > MAX_RELAY_CHUNKS ||
                    idx < 0 ||
                    idx >= total ||
                    dataB64.isBlank() ||
                    dataB64.length > MAX_RELAY_CHUNK_B64_CHARS
                ) return
                if (isSeenRelayMsgId(fromPeerId, msgId)) return

                val chunkBytes = runCatching { Base64.getUrlDecoder().decode(dataB64) }.getOrNull() ?: return
                val fullCiphertext = if (total == 1) {
                    chunkBytes
                } else {
                    val bufKey = "$fromPeerId:$msgId"
                    val existingParts = inboundChunkBuffers[bufKey]
                    val parts = if (existingParts != null) {
                        existingParts
                    } else {
                        val now = System.currentTimeMillis()
                        expireStaleInboundChunks(now)
                        val peerPrefix = "$fromPeerId:"
                        if (inboundChunkBuffers.keys.count { it.startsWith(peerPrefix) } >= MAX_INBOUND_CHUNK_BUFFERS_PER_PEER) return
                        if (inboundChunkBuffers.size >= MAX_INBOUND_CHUNK_BUFFERS) return
                        inboundChunkStartedAt.putIfAbsent(bufKey, now)
                        inboundChunkBuffers.computeIfAbsent(bufKey) { ConcurrentHashMap() }
                    }
                    parts[idx] = chunkBytes
                    if (parts.size < total) return
                    inboundChunkBuffers.remove(bufKey)
                    inboundChunkStartedAt.remove(bufKey)
                    val out = ByteArrayOutputStream()
                    for (i in 0 until total) {
                        val part = parts[i] ?: return
                        if (out.size() + part.size > MAX_RELAY_CIPHERTEXT_BYTES) return
                        out.write(part)
                    }
                    out.toByteArray()
                }
                if (fullCiphertext.size > MAX_RELAY_CIPHERTEXT_BYTES) return

                val aad = relayDataAad(fromPeerId = fromPeerId, toPeerId = localPeerId, msgId = msgId)
                val plaintext = runCatching {
                    PeerChannelCrypto.decrypt(sharedKey, fullCiphertext, aad)
                }.getOrNull() ?: return
                // Record message ID only AFTER AES-GCM authentication succeeds so spoofed frames
                // cannot poison the replay window.
                if (!recordSeenRelayMsgId(fromPeerId, msgId)) return
                val msg = runCatching { WireCodec.decode(plaintext) }.getOrNull() ?: return
                msgListener?.invoke(fromPeerId, msg)
            }
        }
    }

    private fun isSeenRelayMsgId(peerId: String, msgId: Int): Boolean {
        val floor = minSeenRelayMsgId[peerId] ?: 0
        if (msgId < floor) return true
        val set = seenRelayMsgIds[peerId] ?: return false
        return synchronized(set) { msgId in set }
    }

    private fun recordSeenRelayMsgId(peerId: String, msgId: Int): Boolean {
        val set = seenRelayMsgIds.computeIfAbsent(peerId) { LinkedHashSet() }
        return synchronized(set) {
            val floor = minSeenRelayMsgId[peerId] ?: 0
            if (msgId < floor) return@synchronized false
            if (!set.add(msgId)) return@synchronized false
            while (set.size > MAX_SEEN_MSG_IDS_PER_PEER) {
                val oldest = set.minOrNull() ?: break
                set.remove(oldest)
                val nextFloor = maxOf(floor, oldest + 1)
                minSeenRelayMsgId[peerId] = nextFloor
            }
            true
        }
    }

    private fun cleanupPeerState(peerId: String) {
        synchronized(peerLock(peerId)) {
            relayPeerKeys.remove(peerId)
            pendingOutbound.remove(peerId)
        }
        sentKxToPeers.remove(peerId)
        peerSafetyCodes.remove(peerId)
        authenticatedRelayPeers.remove(peerId)
        seenRelayMsgIds.remove(peerId)
        minSeenRelayMsgId.remove(peerId)
        val prefix = "$peerId:"
        inboundChunkBuffers.keys.removeIf { it.startsWith(prefix) }
        inboundChunkStartedAt.keys.removeIf { it.startsWith(prefix) }
    }

    private fun flushPendingOutboundLocked(targetPeerId: String, key: SecretKey) {
        val queue = pendingOutbound.remove(targetPeerId) ?: return
        while (true) {
            val raw = queue.poll() ?: break
            sendEncryptedRelayBytes(targetPeerId, key, raw)
        }
    }

    private fun sendEncryptedRelayBytes(targetPeerId: String, key: SecretKey, rawWireBytes: ByteArray) {
        val msgId = nextMsgId.getAndIncrement()
        val aad = relayDataAad(fromPeerId = localPeerId, toPeerId = targetPeerId, msgId = msgId)
        val ciphertext = PeerChannelCrypto.encrypt(key, rawWireBytes, aad)
        val totalChunks = ((ciphertext.size + RELAY_CHUNK_RAW_BYTES - 1) / RELAY_CHUNK_RAW_BYTES).coerceAtLeast(1)
        if (totalChunks > MAX_RELAY_CHUNKS) {
            // The receiver would drop every chunk; fail visibly instead of retrying forever.
            android.util.Log.e("RemoteRelayTransport", "Relay message too large: $totalChunks chunks (limit $MAX_RELAY_CHUNKS)")
            return
        }

        for (i in 0 until totalChunks) {
            val start = i * RELAY_CHUNK_RAW_BYTES
            val end = minOf(ciphertext.size, start + RELAY_CHUNK_RAW_BYTES)
            val slice = ciphertext.copyOfRange(start, end)
            val payload = JSONObject().apply {
                put("cw_relay", true)
                put("k", "d")
                put("id", msgId)
                put("i", i)
                put("n", totalChunks)
                put("b", Base64.getUrlEncoder().withoutPadding().encodeToString(slice))
            }
            sendEnvelope(targetPeerId = targetPeerId, payload = payload)
        }
    }

    /**
     * The signaling server allows a burst of 120 frames per connection, refilled at 60 per second, and
     * drops the connection beyond that. Relay frames go out in order through one sender thread that
     * stays under that budget, so a large multipart message (up to [MAX_RELAY_CHUNKS] chunks) gets
     * through without blocking the caller.
     */
    private val pacedSender = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "cw-relay-sender").apply { isDaemon = true }
    }
    private var paceTokens = RELAY_PACE_BURST.toDouble()
    private var paceRefilledAtNs = System.nanoTime()

    private fun awaitPaceToken() {
        while (true) {
            val now = System.nanoTime()
            paceTokens = minOf(
                RELAY_PACE_BURST.toDouble(),
                paceTokens + (now - paceRefilledAtNs) / 1e9 * RELAY_PACE_PER_SECOND
            )
            paceRefilledAtNs = now
            if (paceTokens >= 1.0) {
                paceTokens -= 1.0
                return
            }
            val waitMs = ((1.0 - paceTokens) / RELAY_PACE_PER_SECOND * 1000).toLong().coerceAtLeast(1L)
            Thread.sleep(waitMs)
        }
    }

    private fun sendEnvelope(targetPeerId: String, payload: JSONObject) {
        if (relaySocket == null) return
        val envelopeType = if (serverSupportsRelayType) "relay" else "ice"
        val frame = JSONObject().apply {
            put("type", envelopeType)
            put("target", targetPeerId)
            put("payload", payload)
        }.toString()
        try {
            pacedSender.execute {
                try {
                    awaitPaceToken()
                } catch (_: InterruptedException) {
                    return@execute
                }
                relaySocket?.send(frame)
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Transport closed.
        }
    }

    private fun disconnectAllRelayPeers() {
        val peers = relayConnectedPeers.toList()
        relayConnectedPeers.clear()
        relayPeerKeys.clear()
        sentKxToPeers.clear()
        peerSafetyCodes.clear()
        authenticatedRelayPeers.clear()
        seenRelayMsgIds.clear()
        minSeenRelayMsgId.clear()
        pendingOutbound.clear()
        peerChannelLocks.clear()
        inboundChunkBuffers.clear()
        inboundChunkStartedAt.clear()
        for (peer in peers) {
            connListener?.invoke(peer, false)
        }
    }

    // ---- Mode 2: Zero-Server Manual Invite/Reply Token (CW2: STUN + UDP/TCP Direct Link) ----

    fun createZeroServerOfferToken(
        remotePeerPlaceholderId: String,
        onTokenReady: (inviteToken: String) -> Unit
    ) {
        directLink.createOfferToken(remotePeerPlaceholderId, onTokenReady)
    }

    fun acceptZeroServerOfferAndCreateAnswerToken(
        inviteToken: String,
        onAnswerTokenReady: (answerToken: String, remotePeerId: String) -> Unit
    ) {
        directLink.acceptOfferAndCreateAnswerToken(inviteToken, onAnswerTokenReady)
    }

    fun completeZeroServerHandshake(remotePeerPlaceholderId: String, answerToken: String) {
        directLink.completeHandshake(remotePeerPlaceholderId, answerToken)
    }

    // ---- PeerTransport Implementation ----

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        if (closed.get()) return
        val raw = WireCodec.encode(message)
        if (directLink.sendToPeer(targetPeerId, raw)) return

        synchronized(peerLock(targetPeerId)) {
            val key = relayPeerKeys[targetPeerId]
            if (key != null) {
                sendEncryptedRelayBytes(targetPeerId, key, raw)
            } else if (relaySocket != null) {
                val queue = pendingOutbound[targetPeerId] ?: run {
                    if (pendingOutbound.size >= MAX_PENDING_OUTBOUND_PEERS) return
                    pendingOutbound.computeIfAbsent(targetPeerId) { ConcurrentLinkedQueue() }
                }
                if (queue.size < MAX_PENDING_OUTBOUND_PER_PEER) {
                    queue.add(raw)
                }
            }
        }
    }

    override fun broadcast(message: PeerMessage) {
        if (closed.get()) return
        val raw = WireCodec.encode(message)
        val directPeers = directLink.connectedPeerIds()
        for (peerId in directPeers) {
            directLink.sendToPeer(peerId, raw)
        }
        for (peerId in relayConnectedPeers) {
            if (peerId !in directPeers) {
                synchronized(peerLock(peerId)) {
                    val key = relayPeerKeys[peerId] ?: continue
                    sendEncryptedRelayBytes(peerId, key, raw)
                }
            }
        }
    }

    override fun setMessageListener(listener: (String, PeerMessage) -> Unit) {
        msgListener = listener
    }

    override fun setConnectionListener(listener: (String, Boolean) -> Unit) {
        connListener = listener
    }

    override fun connectedPeerIds(): Set<String> =
        relayConnectedPeers + directLink.connectedPeerIds()

    fun closeAll() {
        if (!closed.compareAndSet(false, true)) return
        relaySocket?.close(1000, "closed")
        relaySocket = null
        activeRoomCode = null
        hostReconnectToken = null
        relayConnectedPeers.clear()
        relayPeerKeys.clear()
        sentKxToPeers.clear()
        peerSafetyCodes.clear()
        authenticatedRelayPeers.clear()
        seenRelayMsgIds.clear()
        minSeenRelayMsgId.clear()
        pendingOutbound.clear()
        peerChannelLocks.clear()
        inboundChunkBuffers.clear()
        inboundChunkStartedAt.clear()
        pacedSender.shutdownNow()
        directLink.closeAll()
    }
}
