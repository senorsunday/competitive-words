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
    val autoImportMessageTurns: Boolean = false
)

/**
 * Pure-Kotlin Remote Internet Transport replacing `io.getstream:stream-webrtc-android`
 * (eliminating the ~43 MB native Chromium media stack).
 *
 * Supports BOTH:
 *  1. 1-step 6-character Room Codes via the Go WebSocket signaling/relay server
 *     (`wss://competitive-words-signaling.fly.dev/ws` or any user-configured URL), with
 *     end-to-end ECDH P-256 + AES-256-GCM encryption and transparent payload chunking.
 *     Uses the clean `"relay"` envelope type when advertised by the server, and seamlessly
 *     falls back to `"ice"` envelope relaying on older un-redeployed signaling servers.
 *  2. Zero-server manual CW2 invite/reply code exchange via [DirectPeerLink] (STUN + UDP
 *     hole-punching + direct TCP fallback, E2E encrypted).
 */
class RemoteRelayTransport(
    override val localPeerId: String,
    private val settings: NetworkSettings = NetworkSettings(),
    private val httpClient: OkHttpClient = defaultHttpClient()
) : PeerTransport {

    companion object {
        private const val RELAY_CHUNK_RAW_BYTES = 24 * 1024
        private val AAD_RELAY = "CW-WS-RELAY-V1".toByteArray(Charsets.UTF_8)

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val localKeyPair = PeerChannelCrypto.generateEphemeralKeyPair()
    private val localPubKeyEncoded = PeerChannelCrypto.encodePublicKey(localKeyPair)

    // E2E session state per remote peer connected via WebSocket relay
    private val relayPeerKeys = ConcurrentHashMap<String, SecretKey>()
    private val relayConnectedPeers = ConcurrentHashMap.newKeySet<String>()
    private val sentKxToPeers = ConcurrentHashMap.newKeySet<String>()
    private val pendingOutbound = ConcurrentHashMap<String, ConcurrentLinkedQueue<ByteArray>>()
    private val inboundChunkBuffers = ConcurrentHashMap<String, ConcurrentHashMap<Int, ByteArray>>()
    private val nextMsgId = AtomicInteger(1)

    @Volatile private var relaySocket: WebSocket? = null
    @Volatile private var serverSupportsRelayType: Boolean = false
    @Volatile private var msgListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connListener: ((String, Boolean) -> Unit)? = null
    private val closed = AtomicBoolean(false)

    private val directLink = DirectPeerLink(
        localPeerId = localPeerId,
        localKeyPair = localKeyPair,
        stunUrls = settings.stunUrls,
        onPeerConnected = { remotePeerId -> connListener?.invoke(remotePeerId, true) },
        onPeerDisconnected = { remotePeerId -> connListener?.invoke(remotePeerId, false) },
        onMessage = { remotePeerId, msg -> msgListener?.invoke(remotePeerId, msg) }
    )

    // ---- Mode 1: 1-Step 6-Character Room Codes via Go WebSocket Signaling/Relay Server ----

    fun createRoomViaSignaling(
        onRoomCreated: (roomCode: String) -> Unit,
        onError: (String) -> Unit
    ) {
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
        connectRelay(
            onOpen = { ws ->
                ws.send(JSONObject().apply {
                    put("type", "join_room")
                    put("room", roomCode.trim().uppercase())
                    put("peerId", localPeerId)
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
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: Exception) {
            onError(e.message ?: "Invalid signaling server URL")
            return
        }

        relaySocket?.close(1000, "reconnecting")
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
                            relayPeerKeys.remove(leftPeer)
                            sentKxToPeers.remove(leftPeer)
                            pendingOutbound.remove(leftPeer)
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
        val payload = JSONObject().apply {
            put("cw_relay", true)
            put("k", "kx")
            put("pub", localPubKeyEncoded)
        }
        sendEnvelope(targetPeerId = remotePeerId, payload = payload)
    }

    private fun handleRelayPayload(fromPeerId: String, payload: JSONObject) {
        when (payload.optString("k")) {
            "kx" -> {
                val remotePub = payload.optString("pub")
                if (remotePub.isBlank()) return
                val sharedKey = runCatching {
                    PeerChannelCrypto.deriveSharedAesKey(
                        localPrivateKey = localKeyPair.private,
                        remotePublicKeyEncoded = remotePub,
                        peerIdA = localPeerId,
                        peerIdB = fromPeerId
                    )
                }.getOrNull() ?: return

                relayPeerKeys[fromPeerId] = sharedKey
                // Reply with our own public key if we haven't already sent it to this peer
                if (sentKxToPeers.add(fromPeerId)) {
                    initiateKeyExchange(fromPeerId)
                }
                if (relayConnectedPeers.add(fromPeerId)) {
                    connListener?.invoke(fromPeerId, true)
                }
                flushPendingOutbound(fromPeerId, sharedKey)
            }

            "d" -> {
                val sharedKey = relayPeerKeys[fromPeerId] ?: return
                val msgId = payload.optInt("id", -1)
                val idx = payload.optInt("i", 0)
                val total = payload.optInt("n", 1)
                val dataB64 = payload.optString("b")
                if (msgId < 0 || total <= 0 || idx < 0 || idx >= total || dataB64.isBlank()) return

                val chunkBytes = runCatching { Base64.getUrlDecoder().decode(dataB64) }.getOrNull() ?: return
                val fullCiphertext = if (total == 1) {
                    chunkBytes
                } else {
                    val bufKey = "$fromPeerId:$msgId"
                    val parts = inboundChunkBuffers.computeIfAbsent(bufKey) { ConcurrentHashMap() }
                    parts[idx] = chunkBytes
                    if (parts.size < total) return
                    inboundChunkBuffers.remove(bufKey)
                    val out = ByteArrayOutputStream()
                    for (i in 0 until total) {
                        val part = parts[i] ?: return
                        out.write(part)
                    }
                    out.toByteArray()
                }

                val plaintext = runCatching {
                    PeerChannelCrypto.decrypt(sharedKey, fullCiphertext, AAD_RELAY)
                }.getOrNull() ?: return
                val msg = runCatching { WireCodec.decode(plaintext) }.getOrNull() ?: return
                msgListener?.invoke(fromPeerId, msg)
            }
        }
    }

    private fun flushPendingOutbound(targetPeerId: String, key: SecretKey) {
        val queue = pendingOutbound[targetPeerId] ?: return
        while (true) {
            val raw = queue.poll() ?: break
            sendEncryptedRelayBytes(targetPeerId, key, raw)
        }
    }

    private fun sendEncryptedRelayBytes(targetPeerId: String, key: SecretKey, rawWireBytes: ByteArray) {
        val ciphertext = PeerChannelCrypto.encrypt(key, rawWireBytes, AAD_RELAY)
        val msgId = nextMsgId.getAndIncrement()
        val totalChunks = ((ciphertext.size + RELAY_CHUNK_RAW_BYTES - 1) / RELAY_CHUNK_RAW_BYTES).coerceAtLeast(1)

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

    private fun sendEnvelope(targetPeerId: String, payload: JSONObject) {
        val ws = relaySocket ?: return
        val envelopeType = if (serverSupportsRelayType) "relay" else "ice"
        ws.send(JSONObject().apply {
            put("type", envelopeType)
            put("target", targetPeerId)
            put("payload", payload)
        }.toString())
    }

    private fun disconnectAllRelayPeers() {
        val peers = relayConnectedPeers.toList()
        relayConnectedPeers.clear()
        relayPeerKeys.clear()
        sentKxToPeers.clear()
        pendingOutbound.clear()
        inboundChunkBuffers.clear()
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

        val key = relayPeerKeys[targetPeerId]
        if (key != null) {
            sendEncryptedRelayBytes(targetPeerId, key, raw)
        } else if (relaySocket != null) {
            pendingOutbound.computeIfAbsent(targetPeerId) { ConcurrentLinkedQueue() }.add(raw)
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
                val key = relayPeerKeys[peerId] ?: continue
                sendEncryptedRelayBytes(peerId, key, raw)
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
        relayConnectedPeers.clear()
        relayPeerKeys.clear()
        sentKxToPeers.clear()
        pendingOutbound.clear()
        inboundChunkBuffers.clear()
        directLink.closeAll()
    }
}
