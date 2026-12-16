package com.competitivewords.app.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.SecretKey

/**
 * Local Wi-Fi P2P Transport using Android NSD (mDNS) + encrypted length-prefixed TCP sockets.
 * Every TCP link performs an ephemeral ECDH (P-256) handshake with optional Ed25519 identity
 * binding and encrypts all subsequent PeerMessage frames with AES-256-GCM so passive Wi-Fi
 * observers cannot read hidden tile racks or tamper with messages.
 */
class LanSocketTransport(
    context: Context,
    override val localPeerId: String,
    private val displayName: String,
    private val localPrivateKeyHex: String? = null
) : PeerTransport {

    companion object {
        const val SERVICE_TYPE = "_competitivewords._tcp."
        private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
        private const val MAX_HANDSHAKE_BYTES = 4 * 1024
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val MAX_PEERS = 16
        private const val LAN_KX_SCOPE = "LAN"

        internal fun lanFrameAad(fromPeerId: String, toPeerId: String, seq: Long): ByteArray =
            "CW-LAN-TCP-V2|$fromPeerId|$toPeerId|$seq".toByteArray(Charsets.UTF_8)
    }

    private class LanPeerSession(
        val peerId: String,
        val socket: Socket,
        val output: DataOutputStream,
        val aesKey: SecretKey,
        val safetyCode: String,
        val authenticated: Boolean,
        val txSeq: AtomicLong = AtomicLong(0L)
    )

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val ioExecutor = ThreadPoolExecutor(
        48,
        48,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        ThreadPoolExecutor.DiscardPolicy()
    ).apply { allowCoreThreadTimeOut(true) }
    private val peerSessions = ConcurrentHashMap<String, LanPeerSession>()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false
    /** Bumped by [stopAll]; work started under an older generation never publishes anything. */
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)
    /** Sockets from acquisition until their session registers (or fails), so stop can close them. */
    private val pendingSockets = java.util.Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())
    /** Orders session admission and "connected" notifications with [stopAll]'s teardown. */
    private val admissionLock = Any()
    @Volatile private var msgListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connListener: ((String, Boolean) -> Unit)? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    data class DiscoveredLanLobby(val serviceName: String, val host: InetAddress, val port: Int)

    fun safetyCodeForPeer(peerId: String): String? = peerSessions[peerId]?.safetyCode

    fun isPeerAuthenticated(peerId: String): Boolean = peerSessions[peerId]?.authenticated == true

    /**
     * Starts hosting. [onDiscoveryFailed] reports that guests can't find the lobby by discovery
     * (NSD registration failed) while the server stays open for a manual IP connection on that port.
     */
    fun startHosting(
        onStarted: (port: Int) -> Unit = {},
        onError: (String) -> Unit = {},
        onDiscoveryFailed: (port: Int) -> Unit = {}
    ) {
        running = true
        val gen = generation.get()
        ioExecutor.execute {
            var ss: ServerSocket? = null
            try {
                ss = ServerSocket(0)
                if (generation.get() != gen) {
                    ss.close()
                    return@execute
                }
                serverSocket = ss
                val port = ss.localPort
                // Report hosting first: a synchronous discovery failure must land after it, or the
                // hosting status would overwrite the discovery warning.
                onStarted(port)
                if (generation.get() != gen) return@execute
                registerNsdService(port) { if (generation.get() == gen) onDiscoveryFailed(port) }
                if (generation.get() != gen) return@execute
                while (running && generation.get() == gen && !ss.isClosed) {
                    val client = ss.accept()
                    val remoteIp = client.inetAddress?.hostAddress.orEmpty()
                    if (!LocalWebHostServer.isStrictLocalIpOrLoopback(remoteIp) || peerSessions.size >= MAX_PEERS) {
                        try { client.close() } catch (_: Throwable) {}
                        continue
                    }
                    handleAcceptedSocket(client, gen)
                }
            } catch (e: Exception) {
                if (running && generation.get() == gen) onError(e.message ?: "LAN host failed")
            } finally {
                if (generation.get() != gen) try { ss?.close() } catch (_: Throwable) {}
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
        val trimmedHost = host.trim()
        if (!LocalWebHostServer.isStrictLocalIpOrLoopback(trimmedHost) || port !in 1..65535) {
            onError("LAN connections only allow local network IP addresses")
            return
        }
        running = true
        val gen = generation.get()
        ioExecutor.execute {
            val socket = Socket()
            pendingSockets.add(socket)
            try {
                socket.connect(InetSocketAddress(trimmedHost, port), CONNECT_TIMEOUT_MS)
                handleAcceptedSocket(socket, gen)
            } catch (e: Exception) {
                pendingSockets.remove(socket)
                try { socket.close() } catch (_: Throwable) {}
                if (generation.get() == gen) onError(e.message ?: "LAN connect failed")
            }
        }
    }

    private fun registerNsdService(port: Int, onFailed: () -> Unit) {
        val manager = nsdManager ?: run {
            onFailed()
            return
        }
        val info = NsdServiceInfo().apply {
            serviceName = "CW-$displayName"
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = onFailed()
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Throwable) {
            onFailed()
        }
    }

    private fun handleAcceptedSocket(socket: Socket, gen: Int) {
        pendingSockets.add(socket)
        if (generation.get() != gen) {
            pendingSockets.remove(socket)
            try { socket.close() } catch (_: Throwable) {}
            return
        }
        ioExecutor.execute {
            var registeredSession: LanPeerSession? = null
            try {
                socket.tcpNoDelay = true
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                val dis = DataInputStream(socket.getInputStream())
                val dos = DataOutputStream(socket.getOutputStream())

                // 1. Ephemeral ECDH P-256 + optional Ed25519 identity-bound handshake
                val localKp = PeerChannelCrypto.generateEphemeralKeyPair()
                val localPub = PeerChannelCrypto.encodePublicKey(localKp)
                val kxOut = JSONObject().apply {
                    put("v", 1)
                    put("peerId", localPeerId)
                    put("pub", localPub)
                    val privHex = localPrivateKeyHex
                    if (!privHex.isNullOrBlank() && PeerChannelCrypto.isValidEd25519Hex(localPeerId)) {
                        runCatching {
                            PeerChannelCrypto.signKeyExchange(privHex, localPeerId, LAN_KX_SCOPE, localPub)
                        }.getOrNull()?.let { put("sig", it) }
                    }
                }.toString().toByteArray(Charsets.UTF_8)
                synchronized(dos) {
                    dos.writeInt(kxOut.size)
                    dos.write(kxOut)
                    dos.flush()
                }

                val kxLen = dis.readInt()
                if (kxLen <= 0 || kxLen > MAX_HANDSHAKE_BYTES) return@execute
                val kxBuf = ByteArray(kxLen)
                dis.readFully(kxBuf)
                val kxJson = JSONObject(kxBuf.toString(Charsets.UTF_8))
                val remotePeerId = kxJson.optString("peerId", "").trim()
                val remotePub = kxJson.optString("pub", "").trim()
                val remoteSig = kxJson.optString("sig", "").trim()
                if (remotePeerId.isEmpty() ||
                    remotePeerId.length > 128 ||
                    remotePeerId.any { it.isISOControl() } ||
                    remotePeerId == localPeerId ||
                    remotePub.isEmpty()
                ) return@execute

                val localHasEd25519 = !localPrivateKeyHex.isNullOrBlank() &&
                    PeerChannelCrypto.isValidEd25519Hex(localPeerId)
                val remoteHasEd25519 = PeerChannelCrypto.isValidEd25519Hex(remotePeerId)
                var authenticated = false
                if (remoteSig.isNotEmpty()) {
                    val ok = PeerChannelCrypto.verifyKeyExchange(
                        remotePeerIdPublicKeyHex = remotePeerId,
                        remotePeerId = remotePeerId,
                        localPeerId = LAN_KX_SCOPE,
                        remoteEphemeralPubKeyEncoded = remotePub,
                        signatureHex = remoteSig
                    )
                    if (!ok) return@execute
                    authenticated = true
                } else if (localHasEd25519 && remoteHasEd25519) {
                    // Downgrade protection: both peers have Ed25519 identity keys
                    return@execute
                }

                val aesKey = PeerChannelCrypto.deriveSharedAesKey(
                    localPrivateKey = localKp.private,
                    remotePublicKeyEncoded = remotePub,
                    peerIdA = localPeerId,
                    peerIdB = remotePeerId
                )
                val safetyCode = PeerChannelCrypto.computeSafetyCode(
                    localPubKeyEncoded = localPub,
                    remotePubKeyEncoded = remotePub,
                    peerIdA = localPeerId,
                    peerIdB = remotePeerId
                )

                val session = LanPeerSession(
                    peerId = remotePeerId,
                    socket = socket,
                    output = dos,
                    aesKey = aesKey,
                    safetyCode = safetyCode,
                    authenticated = authenticated
                )
                // Atomic check prevents a rogue socket from hijacking an active peerId. Admission and the
                // "connected" callback happen under the same lock as stopAll(), and only for the current
                // generation, so a handshake finishing after a stop can't announce a connection.
                val admitted = synchronized(admissionLock) {
                    if (!running || generation.get() != gen || socket.isClosed) return@synchronized false
                    if (peerSessions.size >= MAX_PEERS) return@synchronized false
                    if (peerSessions.putIfAbsent(remotePeerId, session) != null) return@synchronized false
                    registeredSession = session
                    pendingSockets.remove(socket)
                    connListener?.invoke(remotePeerId, true)
                    true
                }
                if (!admitted) return@execute
                socket.soTimeout = 0

                // 2. AES-256-GCM encrypted frame loop with directional monotonic sequence binding
                var lastRxSeq = 0L
                while (running && !socket.isClosed) {
                    val seq = dis.readLong()
                    if (seq <= lastRxSeq) break
                    val len = dis.readInt()
                    if (len <= 0 || len > MAX_FRAME_BYTES) break
                    val encrypted = ByteArray(len)
                    dis.readFully(encrypted)
                    val plain = PeerChannelCrypto.decrypt(
                        aesKey,
                        encrypted,
                        lanFrameAad(fromPeerId = remotePeerId, toPeerId = localPeerId, seq = seq)
                    )
                    lastRxSeq = seq
                    val msg = WireCodec.decode(plain)
                    msgListener?.invoke(remotePeerId, msg)
                }
            } catch (_: Exception) {
                // Socket closed, timeout, or AEAD verification failure
            } finally {
                pendingSockets.remove(socket)
                val session = registeredSession
                if (session != null && peerSessions.remove(session.peerId, session)) {
                    connListener?.invoke(session.peerId, false)
                }
                try { socket.close() } catch (_: Throwable) {}
            }
        }
    }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val session = peerSessions[targetPeerId] ?: return
        val plain = WireCodec.encode(message)
        ioExecutor.execute {
            synchronized(session.output) {
                val seq = session.txSeq.incrementAndGet()
                val encrypted = runCatching {
                    PeerChannelCrypto.encrypt(
                        session.aesKey,
                        plain,
                        lanFrameAad(fromPeerId = localPeerId, toPeerId = session.peerId, seq = seq)
                    )
                }.getOrNull() ?: return@synchronized
                try {
                    session.output.writeLong(seq)
                    session.output.writeInt(encrypted.size)
                    session.output.write(encrypted)
                    session.output.flush()
                } catch (_: Throwable) {}
            }
        }
    }

    override fun broadcast(message: PeerMessage) {
        val plain = WireCodec.encode(message)
        for (session in peerSessions.values) {
            ioExecutor.execute {
                synchronized(session.output) {
                    val seq = session.txSeq.incrementAndGet()
                    val encrypted = runCatching {
                        PeerChannelCrypto.encrypt(
                            session.aesKey,
                            plain,
                            lanFrameAad(fromPeerId = localPeerId, toPeerId = session.peerId, seq = seq)
                        )
                    }.getOrNull() ?: return@synchronized
                    try {
                        session.output.writeLong(seq)
                        session.output.writeInt(encrypted.size)
                        session.output.write(encrypted)
                        session.output.flush()
                    } catch (_: Throwable) {}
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

    override fun connectedPeerIds(): Set<String> = peerSessions.keys.toSet()

    fun stopAll() {
        synchronized(admissionLock) {
            generation.incrementAndGet()
            running = false
        }
        pendingSockets.toList().forEach { try { it.close() } catch (_: Throwable) {} }
        pendingSockets.clear()
        registrationListener?.let { try { nsdManager?.unregisterService(it) } catch (_: Throwable) {} }
        discoveryListener?.let { try { nsdManager?.stopServiceDiscovery(it) } catch (_: Throwable) {} }
        try { serverSocket?.close() } catch (_: Throwable) {}
        peerSessions.values.forEach { try { it.socket.close() } catch (_: Throwable) {} }
        peerSessions.clear()
    }
}
