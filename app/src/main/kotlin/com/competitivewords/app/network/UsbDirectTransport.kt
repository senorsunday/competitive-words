package com.competitivewords.app.network

import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.ParcelFileDescriptor
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import javax.crypto.SecretKey

/**
 * Direct USB cable multiplayer transport supporting BOTH:
 * 1. Android USB Accessory (`UsbManager.openAccessory`) framed streams with CRC-32 checksums, AND
 * 2. Direct USB-Tethered TCP sockets (`usb0` / `rndis0` / `ncm0` local link on port [DEFAULT_USB_TCP_PORT])
 *    secured with ephemeral ECDH P-256, optional Ed25519 identity-bound signatures (with downgrade
 *    protection), and AES-256-GCM authenticated frames with directional monotonic sequence numbers.
 */
class UsbDirectTransport(
    private val context: Context,
    override val localPeerId: String,
    private val displayName: String,
    private val localPrivateKeyHex: String? = null,
    private val onStatusUpdate: (String) -> Unit = {}
) : PeerTransport {

    companion object {
        const val DEFAULT_USB_TCP_PORT = 41928

        /**
         * Parses what a joiner typed: a bare address ("192.168.42.129", "fe80::1"), the host's
         * "IP:port" display ("192.168.42.129:41928"), or a bracketed IPv6 with a port
         * ("[fe80::1]:41928"). A bare IPv6 address takes [defaultPort]. Returns null when a port
         * is present but isn't a number in 1..65535.
         */
        fun parseHostAndPort(input: String, defaultPort: Int = DEFAULT_USB_TCP_PORT): Pair<String, Int>? {
            val text = input.trim()
            if (text.startsWith("[")) {
                val close = text.indexOf(']')
                if (close <= 1) return null
                val host = text.substring(1, close)
                val rest = text.substring(close + 1)
                if (rest.isEmpty()) return host to defaultPort
                if (!rest.startsWith(":")) return null
                val port = rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                return host to port
            }
            return if (text.count { it == ':' } == 1) {
                val host = text.substringBefore(':')
                val port = text.substringAfter(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                host to port
            } else {
                text to defaultPort
            }
        }
        private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
        private const val MAX_HANDSHAKE_BYTES = 8 * 1024
        private const val MAX_PEERS = 8
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val USB_KX_SCOPE = "usb-tcp-v2"

        private fun usbFrameAad(fromPeerId: String, toPeerId: String, seq: Long): ByteArray =
            "CW-USB-TCP-V2|$fromPeerId|$toPeerId|$seq".toByteArray(StandardCharsets.UTF_8)
    }

    private data class TcpPeerSession(
        val peerId: String,
        val socket: Socket,
        val output: DataOutputStream,
        val aesKey: SecretKey,
        val safetyCode: String,
        val authenticated: Boolean,
        val txSeq: AtomicLong = AtomicLong(0L)
    )

    private val usbManager: UsbManager? = context.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val ioExecutor = ThreadPoolExecutor(
        24,
        24,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(64),
        ThreadPoolExecutor.DiscardPolicy()
    ).apply { allowCoreThreadTimeOut(true) }

    // Authenticated encrypted TCP peer sessions
    private val tcpSessions = ConcurrentHashMap<String, TcpPeerSession>()
    // Point-to-point Android USB Accessory streams
    private val accessoryOutputs = ConcurrentHashMap<String, DataOutputStream>()

    // Sockets accepted or connecting that have not registered a session yet. Stop closes them too,
    // and a handshake that finishes after Stop (or after a restart) is rejected by its generation.
    private val pendingSockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val generation = java.util.concurrent.atomic.AtomicInteger()
    private val registrationLock = Any()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var accessoryFd: ParcelFileDescriptor? = null
    @Volatile private var running = false
    @Volatile private var messageListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connectionListener: ((String, Boolean) -> Unit)? = null

    fun peerSafetyCode(peerId: String): String? = tcpSessions[peerId]?.safetyCode

    fun isPeerAuthenticated(peerId: String): Boolean = tcpSessions[peerId]?.authenticated == true

    /**
     * Detects the local USB tethering interface IPv4 address (`usb0`, `rndis0`, `ncm0`, `eth0`) if active.
     */
    fun detectUsbInterfaceAddress(): Inet4Address? = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val usbFirst = ifaces.filter { iface ->
            val n = iface.name.lowercase()
            iface.isUp && !iface.isLoopback && (n.startsWith("usb") || n.startsWith("rndis") || n.startsWith("ncm"))
        }
        val candidates = usbFirst.ifEmpty {
            ifaces.filter { it.isUp && !it.isLoopback }
        }
        for (iface in candidates) {
            for (addr in iface.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    return@runCatching addr
                }
            }
        }
        null
    }.getOrNull()

    fun detectUsbInterfaceIp(): String? = detectUsbInterfaceAddress()?.hostAddress

    fun connectedUsbAccessory(): UsbAccessory? = runCatching {
        usbManager?.accessoryList?.firstOrNull()
    }.getOrNull()

    fun startHost(port: Int = DEFAULT_USB_TCP_PORT, bindAddress: InetAddress? = null): Int {
        stop()
        running = true
        val gen = generation.get()

        // 1. Attach any open USB Accessory stream immediately if permitted
        connectedUsbAccessory()?.let { acc ->
            if (usbManager?.hasPermission(acc) == true) {
                openAccessoryStream(acc)
            }
        }

        // 2. Start USB-tethered direct TCP listener bound specifically to the USB/local interface (never wildcard 0.0.0.0)
        val resolvedBind = bindAddress
            ?: detectUsbInterfaceAddress()
            ?: LocalWebHostServer.resolvePreferredLanBindAddress()
            ?: InetAddress.getLoopbackAddress()
        val srv = try {
            ServerSocket(port, 16, resolvedBind)
        } catch (e: Exception) {
            // Don't leave the accessory stream (or running flag) behind from a half-started host.
            stop()
            throw e
        }
        serverSocket = srv
        val boundPort = srv.localPort
        val usbIp = resolvedBind.hostAddress ?: "127.0.0.1"
        onStatusUpdate("USB Direct hosting on $usbIp:$boundPort")

        ioExecutor.execute {
            while (running) {
                try {
                    val sock = srv.accept()
                    if (!trackPending(sock, gen)) break
                    val remoteIp = sock.inetAddress?.hostAddress.orEmpty()
                    if (!LocalWebHostServer.isStrictLocalIpOrLoopback(remoteIp) || tcpSessions.size >= MAX_PEERS) {
                        pendingSockets.remove(sock)
                        try { sock.close() } catch (_: Throwable) {}
                        continue
                    }
                    handleTcpPeerSocket(sock, gen)
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }
        return boundPort
    }

    fun connectToHost(hostIp: String, port: Int = DEFAULT_USB_TCP_PORT) {
        val trimmedHost = hostIp.trim()
        stop()
        running = true
        val gen = generation.get()

        connectedUsbAccessory()?.let { acc ->
            // Permission doesn't guarantee a descriptor; fall through to TCP if the accessory won't open.
            if (usbManager?.hasPermission(acc) == true && openAccessoryStream(acc)) {
                return
            }
        }

        if (!LocalWebHostServer.isStrictLocalIpOrLoopback(trimmedHost) || port !in 1..65535) {
            running = false
            onStatusUpdate("USB connect only allows local USB/LAN IP addresses")
            return
        }
        onStatusUpdate("Connecting via USB to $trimmedHost:$port…")

        ioExecutor.execute {
            var attempt = 0
            while (running && attempt < 3) {
                attempt++
                val sock = Socket()
                try {
                    if (!trackPending(sock, gen)) return@execute
                    sock.connect(InetSocketAddress(trimmedHost, port), 4000)
                    if (generation.get() != gen) {
                        pendingSockets.remove(sock)
                        try { sock.close() } catch (_: Throwable) {}
                        return@execute
                    }
                    onStatusUpdate("Connected over USB ($trimmedHost:$port)")
                    handleTcpPeerSocket(sock, gen)
                    return@execute
                } catch (e: Exception) {
                    pendingSockets.remove(sock)
                    try { sock.close() } catch (_: Throwable) {}
                    if (attempt >= 3 || !running) {
                        onStatusUpdate("USB connect failed: ${e.message}")
                    } else {
                        try { Thread.sleep(600L * attempt) } catch (_: Throwable) {}
                    }
                }
            }
        }
    }

    /** Returns false when the accessory couldn't be opened, so callers can try another path. */
    private fun openAccessoryStream(accessory: UsbAccessory): Boolean {
        val fd = runCatching { usbManager?.openAccessory(accessory) }.getOrNull() ?: return false
        accessoryFd = fd
        val input = DataInputStream(FileInputStream(fd.fileDescriptor))
        val output = DataOutputStream(FileOutputStream(fd.fileDescriptor))
        val remoteKey = "usb-accessory"
        accessoryOutputs[remoteKey] = output
        onStatusUpdate("USB Accessory connected")

        // Send initial LobbyHello
        try {
            writeCrcFrame(output, WireCodec.encode(PeerMessage.LobbyHello(localPeerId, displayName, emptyMap())))
        } catch (_: Throwable) {}

        val readerStarted = runCatching { ioExecutor.execute {
            var knownPeerId = remoteKey
            try {
                while (running) {
                    val raw = readCrcFrame(input) ?: continue
                    val msg = runCatching { WireCodec.decode(raw) }.getOrNull() ?: continue
                    if (msg is PeerMessage.LobbyHello) {
                        val claimed = msg.peerId.trim()
                        if (isValidPeerId(claimed) && claimed != localPeerId && knownPeerId == remoteKey) {
                            if (accessoryOutputs.putIfAbsent(claimed, output) == null) {
                                accessoryOutputs.remove(remoteKey, output)
                                knownPeerId = claimed
                                connectionListener?.invoke(knownPeerId, true)
                            }
                        }
                    }
                    messageListener?.invoke(knownPeerId, msg)
                }
            } catch (_: Exception) {
            } finally {
                accessoryOutputs.remove(knownPeerId, output)
                accessoryOutputs.remove(remoteKey, output)
                connectionListener?.invoke(knownPeerId, false)
            }
        } }.isSuccess
        if (!readerStarted) {
            // The executor is shut down: undo the open so the caller can fall back to TCP.
            accessoryOutputs.remove(remoteKey, output)
            try { fd.close() } catch (_: Throwable) {}
            if (accessoryFd === fd) accessoryFd = null
            return false
        }
        return true
    }

    /** Tracks [socket] until it registers; false (and the socket closed) if [gen] was already stopped. */
    private fun trackPending(socket: Socket, gen: Int): Boolean {
        synchronized(registrationLock) {
            if (running && generation.get() == gen) {
                pendingSockets.add(socket)
                return true
            }
        }
        try { socket.close() } catch (_: Throwable) {}
        return false
    }

    private fun handleTcpPeerSocket(socket: Socket, gen: Int) {
        try {
            ioExecutor.execute { runTcpPeerSocket(socket, gen) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // No thread will ever own this socket, so release it here.
            synchronized(registrationLock) { pendingSockets.remove(socket) }
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun runTcpPeerSocket(socket: Socket, gen: Int) {
        run {
            var registeredSession: TcpPeerSession? = null
            try {
                socket.tcpNoDelay = true
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                val dis = DataInputStream(socket.getInputStream())
                val dos = DataOutputStream(socket.getOutputStream())

                // 1. Ephemeral ECDH P-256 + optional Ed25519 identity-bound handshake
                val localKp = PeerChannelCrypto.generateEphemeralKeyPair()
                val localPub = PeerChannelCrypto.encodePublicKey(localKp)
                val kxOut = JSONObject().apply {
                    put("v", 2)
                    put("peerId", localPeerId)
                    put("pub", localPub)
                    val privHex = localPrivateKeyHex
                    if (!privHex.isNullOrBlank() && PeerChannelCrypto.isValidEd25519Hex(localPeerId)) {
                        runCatching {
                            PeerChannelCrypto.signKeyExchange(privHex, localPeerId, USB_KX_SCOPE, localPub)
                        }.getOrNull()?.let { put("sig", it) }
                    }
                }.toString().toByteArray(StandardCharsets.UTF_8)
                synchronized(dos) {
                    dos.writeInt(kxOut.size)
                    dos.write(kxOut)
                    dos.flush()
                }

                val kxLen = dis.readInt()
                if (kxLen <= 0 || kxLen > MAX_HANDSHAKE_BYTES) return@run
                val kxBuf = ByteArray(kxLen)
                dis.readFully(kxBuf)
                val kxJson = JSONObject(kxBuf.toString(StandardCharsets.UTF_8))
                val remotePeerId = kxJson.optString("peerId", "").trim()
                val remotePub = kxJson.optString("pub", "").trim()
                val remoteSig = kxJson.optString("sig", "").trim()
                if (!isValidPeerId(remotePeerId) || remotePeerId == localPeerId || remotePub.isEmpty()) {
                    return@run
                }

                val localHasEd25519 = !localPrivateKeyHex.isNullOrBlank() &&
                    PeerChannelCrypto.isValidEd25519Hex(localPeerId)
                val remoteHasEd25519 = PeerChannelCrypto.isValidEd25519Hex(remotePeerId)
                var authenticated = false
                if (remoteSig.isNotEmpty()) {
                    val ok = PeerChannelCrypto.verifyKeyExchange(
                        remotePeerIdPublicKeyHex = remotePeerId,
                        remotePeerId = remotePeerId,
                        localPeerId = USB_KX_SCOPE,
                        remoteEphemeralPubKeyEncoded = remotePub,
                        signatureHex = remoteSig
                    )
                    if (!ok) return@run
                    authenticated = true
                } else if (localHasEd25519 && remoteHasEd25519) {
                    // Downgrade protection: both peers have Ed25519 identity keys
                    return@run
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

                val session = TcpPeerSession(
                    peerId = remotePeerId,
                    socket = socket,
                    output = dos,
                    aesKey = aesKey,
                    safetyCode = safetyCode,
                    authenticated = authenticated
                )
                // Register only while this transport generation is still running (Stop may have
                // happened during the handshake); atomic registration also keeps a rogue socket
                // from hijacking an active peerId.
                // The connected announcement is made under the same lock as registration, so stop() can't
                // tear the session down between the two; stop() then reports the disconnect itself.
                val registered = synchronized(registrationLock) {
                    pendingSockets.remove(socket)
                    (running && generation.get() == gen && tcpSessions.size < MAX_PEERS &&
                        tcpSessions.putIfAbsent(remotePeerId, session) == null).also { ok ->
                        if (ok) {
                            registeredSession = session
                            connectionListener?.invoke(remotePeerId, true)
                        }
                    }
                }
                if (!registered) return@run
                socket.soTimeout = 0

                // Send initial LobbyHello encrypted over the authenticated channel
                sendEncryptedFrame(session, WireCodec.encode(PeerMessage.LobbyHello(localPeerId, displayName, emptyMap())))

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
                        usbFrameAad(fromPeerId = remotePeerId, toPeerId = localPeerId, seq = seq)
                    )
                    lastRxSeq = seq
                    val msg = WireCodec.decode(plain)
                    messageListener?.invoke(remotePeerId, msg)
                }
            } catch (_: Exception) {
                // Socket closed, timeout, handshake failure, or AEAD verification failure
            } finally {
                pendingSockets.remove(socket)
                val session = registeredSession
                if (session != null && tcpSessions.remove(session.peerId, session)) {
                    connectionListener?.invoke(session.peerId, false)
                }
                try { socket.close() } catch (_: Throwable) {}
            }
        }
    }

    private fun sendEncryptedFrame(session: TcpPeerSession, plain: ByteArray) {
        synchronized(session.output) {
            val seq = session.txSeq.incrementAndGet()
            val encrypted = runCatching {
                PeerChannelCrypto.encrypt(
                    session.aesKey,
                    plain,
                    usbFrameAad(fromPeerId = localPeerId, toPeerId = session.peerId, seq = seq)
                )
            }.getOrNull() ?: return
            try {
                session.output.writeLong(seq)
                session.output.writeInt(encrypted.size)
                session.output.write(encrypted)
                session.output.flush()
            } catch (_: Throwable) {}
        }
    }

    private fun writeCrcFrame(out: DataOutputStream, bytes: ByteArray) {
        val crc = CRC32().apply { update(bytes) }.value.toInt()
        synchronized(out) {
            out.writeInt(bytes.size)
            out.writeInt(crc)
            out.write(bytes)
            out.flush()
        }
    }

    private fun readCrcFrame(inp: DataInputStream): ByteArray? {
        val len = inp.readInt()
        val expectedCrc = inp.readInt()
        if (len <= 0 || len > MAX_FRAME_BYTES) {
            throw IOException("Invalid USB frame length: $len")
        }
        val buf = ByteArray(len)
        inp.readFully(buf)
        val actualCrc = CRC32().apply { update(buf) }.value.toInt()
        if (actualCrc != expectedCrc) return null
        return buf
    }

    private fun isValidPeerId(peerId: String): Boolean =
        peerId.length in 1..128 && peerId.none { it.isISOControl() }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val bytes = WireCodec.encode(message)
        val tcpSession = tcpSessions[targetPeerId]
        if (tcpSession != null) {
            ioExecutor.execute { sendEncryptedFrame(tcpSession, bytes) }
            return
        }
        // Fallback only for the unnamed point-to-point USB accessory link prior to LobbyHello binding
        val accOut = (accessoryOutputs[targetPeerId]
            ?: if (accessoryOutputs.size == 1) accessoryOutputs["usb-accessory"] else null)
            ?: return
        ioExecutor.execute {
            try { writeCrcFrame(accOut, bytes) } catch (_: Throwable) {}
        }
    }

    override fun broadcast(message: PeerMessage) {
        val bytes = WireCodec.encode(message)
        for (session in tcpSessions.values) {
            ioExecutor.execute { sendEncryptedFrame(session, bytes) }
        }
        val accOuts = accessoryOutputs.values.distinct()
        if (accOuts.isNotEmpty()) {
            ioExecutor.execute {
                for (out in accOuts) {
                    try { writeCrcFrame(out, bytes) } catch (_: Throwable) {}
                }
            }
        }
    }

    override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) {
        messageListener = listener
    }

    override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) {
        connectionListener = listener
    }

    override fun connectedPeerIds(): Set<String> = tcpSessions.keys + accessoryOutputs.keys

    fun stop() {
        val dropped = synchronized(registrationLock) {
            running = false
            generation.incrementAndGet()
            pendingSockets.forEach { try { it.close() } catch (_: Throwable) {} }
            pendingSockets.clear()
            // Taken under the lock: every session here has already had its connected announcement.
            tcpSessions.values.toList().also { sessions -> sessions.forEach { tcpSessions.remove(it.peerId, it) } }
        }
        try { serverSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        try { accessoryFd?.close() } catch (_: Throwable) {}
        accessoryFd = null
        // Close every socket and output before any callback runs, so a throwing listener can't leave
        // a removed session's socket open with its reader blocked.
        dropped.forEach { session -> try { session.socket.close() } catch (_: Throwable) {} }
        accessoryOutputs.clear()
        // The readers' own cleanup can no longer remove these sessions, so report the disconnects here.
        // Each callback is isolated so one failure doesn't stop the others.
        val listener = connectionListener
        dropped.forEach { session ->
            try {
                listener?.invoke(session.peerId, false)
            } catch (e: Exception) {
                System.err.println("UsbDirectTransport: disconnect listener failed for ${session.peerId}: ${e.message}")
            }
        }
    }
}
