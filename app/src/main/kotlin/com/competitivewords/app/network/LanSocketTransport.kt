package com.competitivewords.app.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Local Wi-Fi P2P Transport using Android NSD (mDNS) + length-prefixed TCP sockets.
 * Works on any Android device on the same LAN without requiring Google Play Services (ADR-0002).
 */
class LanSocketTransport(
    context: Context,
    override val localPeerId: String,
    private val displayName: String
) : PeerTransport {

    companion object {
        const val SERVICE_TYPE = "_competitivewords._tcp."
        private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
    }

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val ioExecutor = Executors.newCachedThreadPool()
    private val peerSockets = ConcurrentHashMap<String, Socket>()
    private val peerOutputs = ConcurrentHashMap<String, DataOutputStream>()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false
    @Volatile private var msgListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connListener: ((String, Boolean) -> Unit)? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    data class DiscoveredLanLobby(val serviceName: String, val host: InetAddress, val port: Int)

    fun startHosting(onStarted: (port: Int) -> Unit = {}, onError: (String) -> Unit = {}) {
        running = true
        ioExecutor.execute {
            try {
                val ss = ServerSocket(0)
                serverSocket = ss
                registerNsdService(ss.localPort)
                onStarted(ss.localPort)
                while (running && !ss.isClosed) {
                    val client = ss.accept()
                    handleAcceptedSocket(client)
                }
            } catch (e: Exception) {
                if (running) onError(e.message ?: "LAN host failed")
            }
        }
    }

    fun startDiscovery(onLobbyFound: (DiscoveredLanLobby) -> Unit, onError: (String) -> Unit = {}) {
        val manager = nsdManager ?: run {
            onError("NSD discovery unavailable")
            return
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType == SERVICE_TYPE) {
                    @Suppress("DEPRECATION")
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = info.host ?: return
                            onLobbyFound(DiscoveredLanLobby(info.serviceName, host, info.port))
                        }
                    })
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onError("NSD discovery failed ($errorCode)")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun connectToHost(host: String, port: Int, onError: (String) -> Unit = {}) {
        running = true
        ioExecutor.execute {
            try {
                val socket = Socket(host, port)
                handleAcceptedSocket(socket)
            } catch (e: Exception) {
                onError(e.message ?: "LAN connect failed")
            }
        }
    }

    private fun registerNsdService(port: Int) {
        val manager = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "CW-$displayName"
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun handleAcceptedSocket(socket: Socket) {
        ioExecutor.execute {
            val dis = DataInputStream(socket.getInputStream())
            val dos = DataOutputStream(socket.getOutputStream())
            var remotePeerId = socket.remoteSocketAddress.toString()
            peerSockets[remotePeerId] = socket
            peerOutputs[remotePeerId] = dos
            try {
                while (running && !socket.isClosed) {
                    val len = dis.readInt()
                    if (len <= 0 || len > MAX_FRAME_BYTES) break
                    val buf = ByteArray(len)
                    dis.readFully(buf)
                    val msg = WireCodec.decode(buf)
                    if (msg is PeerMessage.LobbyHello && remotePeerId != msg.peerId) {
                        peerSockets.remove(remotePeerId)
                        peerOutputs.remove(remotePeerId)
                        remotePeerId = msg.peerId
                        peerSockets[remotePeerId] = socket
                        peerOutputs[remotePeerId] = dos
                        connListener?.invoke(remotePeerId, true)
                    }
                    msgListener?.invoke(remotePeerId, msg)
                }
            } catch (_: Exception) {
                // Socket closed
            } finally {
                peerSockets.remove(remotePeerId)
                peerOutputs.remove(remotePeerId)
                runCatching { socket.close() }
                connListener?.invoke(remotePeerId, false)
            }
        }
    }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val dos = peerOutputs[targetPeerId] ?: return
        val bytes = WireCodec.encode(message)
        ioExecutor.execute {
            synchronized(dos) {
                runCatching {
                    dos.writeInt(bytes.size)
                    dos.write(bytes)
                    dos.flush()
                }
            }
        }
    }

    override fun broadcast(message: PeerMessage) {
        val bytes = WireCodec.encode(message)
        for (dos in peerOutputs.values) {
            ioExecutor.execute {
                synchronized(dos) {
                    runCatching {
                        dos.writeInt(bytes.size)
                        dos.write(bytes)
                        dos.flush()
                    }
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

    override fun connectedPeerIds(): Set<String> = peerSockets.keys.toSet()

    fun stopAll() {
        running = false
        registrationListener?.let { runCatching { nsdManager?.unregisterService(it) } }
        discoveryListener?.let { runCatching { nsdManager?.stopServiceDiscovery(it) } }
        runCatching { serverSocket?.close() }
        peerSockets.values.forEach { runCatching { it.close() } }
        peerSockets.clear()
        peerOutputs.clear()
    }
}
