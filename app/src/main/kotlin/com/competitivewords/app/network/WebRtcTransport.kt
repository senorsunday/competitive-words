package com.competitivewords.app.network

import android.content.Context
import android.util.Base64
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import okhttp3.*
import org.json.JSONObject
import org.webrtc.*
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Remote Internet P2P Transport over WebRTC DataChannels (ADR-0002).
 * Supports BOTH:
 *  1. 1-step 6-character Room Codes via the default CI-deployed Go WebSocket signaling server
 *     (or any user-configured signaling URL), AND
 *  2. Zero-server manual SDP offer/answer exchange via copyable invite/reply codes or QR payloads.
 */
data class NetworkSettings(
    val signalingServerUrl: String = "wss://competitive-words-signaling.fly.dev/ws",
    val stunUrls: List<String> = listOf(
        "stun:stun.l.google.com:19302",
        "stun:stun1.l.google.com:19302"
    ),
    val turnUrl: String = "",
    val turnUsername: String = "",
    val turnCredential: String = ""
)

class WebRtcTransport(
    context: Context,
    override val localPeerId: String,
    private val settings: NetworkSettings = NetworkSettings()
) : PeerTransport {

    private val peerConnectionFactory: PeerConnectionFactory
    private val peerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val dataChannels = ConcurrentHashMap<String, DataChannel>()
    private val httpClient = OkHttpClient()

    @Volatile private var signalingSocket: WebSocket? = null
    @Volatile private var msgListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connListener: ((String, Boolean) -> Unit)? = null

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .createInitializationOptions()
        )
        peerConnectionFactory = PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    private fun iceServers(): List<PeerConnection.IceServer> = buildList {
        for (stun in settings.stunUrls) {
            if (stun.isNotBlank()) add(PeerConnection.IceServer.builder(stun).createIceServer())
        }
        if (settings.turnUrl.isNotBlank()) {
            add(
                PeerConnection.IceServer.builder(settings.turnUrl)
                    .setUsername(settings.turnUsername)
                    .setPassword(settings.turnCredential)
                    .createIceServer()
            )
        }
    }

    // ---- Mode 1: 1-Step Room Codes via Go WebSocket Signaling Server ----

    fun createRoomViaSignaling(
        onRoomCreated: (roomCode: String) -> Unit,
        onError: (String) -> Unit
    ) {
        connectSignaling(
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
        connectSignaling(
            onOpen = { ws ->
                ws.send(JSONObject().apply {
                    put("type", "join_room")
                    put("room", roomCode.trim().uppercase())
                    put("peerId", localPeerId)
                }.toString())
            },
            onRoomReady = { code, peers ->
                onJoined(code, peers)
                // Initiate WebRTC DataChannel offers to every peer already in the room
                for (remotePeer in peers) {
                    if (remotePeer != localPeerId) {
                        initiateOfferToPeer(remotePeer)
                    }
                }
            },
            onError = onError
        )
    }

    private fun connectSignaling(
        onOpen: (WebSocket) -> Unit,
        onRoomReady: (String, List<String>) -> Unit,
        onError: (String) -> Unit
    ) {
        val request = Request.Builder().url(settings.signalingServerUrl).build()
        signalingSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onOpen(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("type")) {
                    "room_created", "room_joined" -> {
                        val code = json.getString("room")
                        val peersArr = json.optJSONArray("peers")
                        val peers = buildList {
                            if (peersArr != null) for (i in 0 until peersArr.length()) add(peersArr.getString(i))
                        }
                        onRoomReady(code, peers)
                    }
                    "offer" -> {
                        val from = json.getString("peerId")
                        val sdp = json.getJSONObject("payload").getString("sdp")
                        handleRemoteOffer(from, sdp)
                    }
                    "answer" -> {
                        val from = json.getString("peerId")
                        val sdp = json.getJSONObject("payload").getString("sdp")
                        peerConnections[from]?.setRemoteDescription(
                            SimpleSdpObserver(),
                            SessionDescription(SessionDescription.Type.ANSWER, sdp)
                        )
                    }
                    "ice" -> {
                        val from = json.getString("peerId")
                        val p = json.getJSONObject("payload")
                        peerConnections[from]?.addIceCandidate(
                            IceCandidate(p.getString("sdpMid"), p.getInt("sdpMLineIndex"), p.getString("candidate"))
                        )
                    }
                    "error" -> onError(json.optString("error", "Signaling error"))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onError(t.message ?: "Signaling connection failed (use zero-server QR/code fallback)")
            }
        })
    }

    // ---- Mode 2: Zero-Server Manual SDP Offer/Answer Invite Token (QR or Copy/Paste) ----

    fun createZeroServerOfferToken(
        remotePeerPlaceholderId: String,
        onTokenReady: (inviteToken: String) -> Unit
    ) {
        val pc = createPeerConnection(remotePeerPlaceholderId, useSignaling = false) { gatheredSdp ->
            val token = encodeSdpToken(localPeerId, "offer", gatheredSdp)
            onTokenReady(token)
        }
        val dc = pc.createDataChannel("competitive-words", DataChannel.Init().apply { ordered = true })
        bindDataChannel(remotePeerPlaceholderId, dc)
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), desc)
            }
        }, MediaConstraints())
    }

    fun acceptZeroServerOfferAndCreateAnswerToken(
        inviteToken: String,
        onAnswerTokenReady: (answerToken: String, remotePeerId: String) -> Unit
    ) {
        val (remotePeerId, _, offerSdp) = decodeSdpToken(inviteToken)
        val pc = createPeerConnection(remotePeerId, useSignaling = false) { gatheredSdp ->
            val token = encodeSdpToken(localPeerId, "answer", gatheredSdp)
            onAnswerTokenReady(token, remotePeerId)
        }
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        pc.setLocalDescription(SimpleSdpObserver(), desc)
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))
    }

    fun completeZeroServerHandshake(remotePeerPlaceholderId: String, answerToken: String) {
        val (remotePeerId, _, answerSdp) = decodeSdpToken(answerToken)
        val pc = peerConnections.remove(remotePeerPlaceholderId) ?: peerConnections[remotePeerId] ?: return
        peerConnections[remotePeerId] = pc
        dataChannels.remove(remotePeerPlaceholderId)?.let { dataChannels[remotePeerId] = it }
        pc.setRemoteDescription(SimpleSdpObserver(), SessionDescription(SessionDescription.Type.ANSWER, answerSdp))
    }

    private fun initiateOfferToPeer(remotePeerId: String) {
        val pc = createPeerConnection(remotePeerId, useSignaling = true, onIceGatheringComplete = null)
        val dc = pc.createDataChannel("competitive-words", DataChannel.Init().apply { ordered = true })
        bindDataChannel(remotePeerId, dc)
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), desc)
                signalingSocket?.send(JSONObject().apply {
                    put("type", "offer")
                    put("target", remotePeerId)
                    put("payload", JSONObject().put("sdp", desc.description))
                }.toString())
            }
        }, MediaConstraints())
    }

    private fun handleRemoteOffer(remotePeerId: String, sdp: String) {
        val pc = createPeerConnection(remotePeerId, useSignaling = true, onIceGatheringComplete = null)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        pc.setLocalDescription(SimpleSdpObserver(), desc)
                        signalingSocket?.send(JSONObject().apply {
                            put("type", "answer")
                            put("target", remotePeerId)
                            put("payload", JSONObject().put("sdp", desc.description))
                        }.toString())
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun createPeerConnection(
        remotePeerId: String,
        useSignaling: Boolean,
        onIceGatheringComplete: ((String) -> Unit)?
    ): PeerConnection {
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        val pc = requireNotNull(peerConnectionFactory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                if (useSignaling) {
                    signalingSocket?.send(JSONObject().apply {
                        put("type", "ice")
                        put("target", remotePeerId)
                        put("payload", JSONObject().apply {
                            put("sdpMid", candidate.sdpMid)
                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                            put("candidate", candidate.sdp)
                        })
                    }.toString())
                }
            }

            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                if (state == PeerConnection.IceGatheringState.COMPLETE && onIceGatheringComplete != null) {
                    val localSdp = peerConnections[remotePeerId]?.localDescription?.description ?: return
                    onIceGatheringComplete(localSdp)
                }
            }

            override fun onDataChannel(dc: DataChannel) {
                bindDataChannel(remotePeerId, dc)
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
                when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> connListener?.invoke(remotePeerId, true)
                    PeerConnection.PeerConnectionState.DISCONNECTED,
                    PeerConnection.PeerConnectionState.FAILED,
                    PeerConnection.PeerConnectionState.CLOSED -> connListener?.invoke(remotePeerId, false)
                    else -> Unit
                }
            }

            override fun onSignalingChange(p0: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) = Unit
            override fun onIceConnectionReceivingChange(p0: Boolean) = Unit
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) = Unit
            override fun onAddStream(p0: MediaStream?) = Unit
            override fun onRemoveStream(p0: MediaStream?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) = Unit
        }))
        peerConnections[remotePeerId] = pc
        return pc
    }

    private fun bindDataChannel(remotePeerId: String, dc: DataChannel) {
        dataChannels[remotePeerId] = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() {
                if (dc.state() == DataChannel.State.OPEN) {
                    connListener?.invoke(remotePeerId, true)
                } else if (dc.state() == DataChannel.State.CLOSED) {
                    connListener?.invoke(remotePeerId, false)
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                val data = ByteArray(buffer.data.remaining())
                buffer.data.get(data)
                val msg = runCatching { WireCodec.decode(data) }.getOrNull() ?: return
                msgListener?.invoke(remotePeerId, msg)
            }
        })
    }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val dc = dataChannels[targetPeerId] ?: return
        if (dc.state() != DataChannel.State.OPEN) return
        dc.send(DataChannel.Buffer(ByteBuffer.wrap(WireCodec.encode(message)), true))
    }

    override fun broadcast(message: PeerMessage) {
        val payload = WireCodec.encode(message)
        for (dc in dataChannels.values) {
            if (dc.state() == DataChannel.State.OPEN) {
                dc.send(DataChannel.Buffer(ByteBuffer.wrap(payload), true))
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
        dataChannels.filterValues { it.state() == DataChannel.State.OPEN }.keys

    fun closeAll() {
        signalingSocket?.close(1000, "closed")
        dataChannels.values.forEach { runCatching { it.close() } }
        peerConnections.values.forEach { runCatching { it.close() } }
        dataChannels.clear()
        peerConnections.clear()
    }

    private fun encodeSdpToken(peerId: String, type: String, sdp: String): String {
        val raw = JSONObject().apply {
            put("p", peerId); put("t", type); put("s", sdp)
        }.toString().toByteArray(Charsets.UTF_8)
        return "CW1:" + Base64.encodeToString(raw, Base64.NO_WRAP or Base64.URL_SAFE)
    }

    private fun decodeSdpToken(token: String): Triple<String, String, String> {
        val clean = token.trim().removePrefix("CW1:")
        val json = JSONObject(Base64.decode(clean, Base64.URL_SAFE).toString(Charsets.UTF_8))
        return Triple(json.getString("p"), json.getString("t"), json.getString("s"))
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }
}
