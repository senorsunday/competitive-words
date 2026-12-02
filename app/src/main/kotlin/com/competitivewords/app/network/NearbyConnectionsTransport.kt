package com.competitivewords.app.network

import android.content.Context
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Local Offline P2P Transport backed by Google Nearby Connections (Bluetooth + Wi-Fi Direct/Hotspot).
 * Requires no internet or Wi-Fi router (ADR-0002).
 */
class NearbyConnectionsTransport(
    context: Context,
    override val localPeerId: String,
    private val displayName: String
) : PeerTransport {

    companion object {
        const val SERVICE_ID = "com.competitivewords.app.NEARBY_P2P"
    }

    private val client: ConnectionsClient = Nearby.getConnectionsClient(context.applicationContext)
    private val endpointToPeerId = ConcurrentHashMap<String, String>()
    private val peerIdToEndpoint = ConcurrentHashMap<String, String>()

    @Volatile private var msgListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connListener: ((String, Boolean) -> Unit)? = null
    @Volatile private var discoveryListener: ((endpointId: String, name: String) -> Unit)? = null

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            val message = runCatching { WireCodec.decode(bytes) }.getOrNull() ?: return
            if (message is PeerMessage.LobbyHello) {
                endpointToPeerId[endpointId] = message.peerId
                peerIdToEndpoint[message.peerId] = endpointId
            }
            val peerId = endpointToPeerId[endpointId] ?: endpointId
            msgListener?.invoke(peerId, message)
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            // Auto-accept lobby peer connections; cryptographic Ed25519 identity is verified in LobbyHello
            client.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                val peerId = endpointToPeerId[endpointId] ?: endpointId
                connListener?.invoke(peerId, true)
            }
        }

        override fun onDisconnected(endpointId: String) {
            val peerId = endpointToPeerId.remove(endpointId) ?: endpointId
            peerIdToEndpoint.remove(peerId)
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
        endpointToPeerId.clear()
        peerIdToEndpoint.clear()
    }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val endpoint = peerIdToEndpoint[targetPeerId] ?: return
        client.sendPayload(endpoint, Payload.fromBytes(WireCodec.encode(message)))
    }

    override fun broadcast(message: PeerMessage) {
        val endpoints = peerIdToEndpoint.values.toList()
        if (endpoints.isEmpty()) return
        client.sendPayload(endpoints, Payload.fromBytes(WireCodec.encode(message)))
    }

    override fun setMessageListener(listener: (String, PeerMessage) -> Unit) {
        msgListener = listener
    }

    override fun setConnectionListener(listener: (String, Boolean) -> Unit) {
        connListener = listener
    }

    override fun connectedPeerIds(): Set<String> = peerIdToEndpoint.keys.toSet()
}
