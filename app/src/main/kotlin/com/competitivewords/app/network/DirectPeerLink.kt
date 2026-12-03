package com.competitivewords.app.network

import com.competitivewords.core.protocol.PeerMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPair
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.SecretKey

/**
 * Pure-Kotlin zero-server direct P2P link for manual invite/reply token exchange (CW2 tokens).
 *
 * Replaces WebRTC's ~43 MB native SDP/ICE stack with:
 *  - Minimal RFC 5389 STUN Binding Request client to discover public UDP reflexive endpoints,
 *  - Compact CW2 invite/reply tokens carrying ephemeral P-256 ECDH keys + UDP/TCP endpoints,
 *  - Dual-path connection: direct TCP (instant on LAN/reachable IPs) racing simultaneous UDP
 *    NAT hole-punching with lightweight reliable ordered chunking & ACKs,
 *  - End-to-end AES-256-GCM encryption on every packet.
 */
internal class DirectPeerLink(
    private val localPeerId: String,
    private val localKeyPair: KeyPair,
    private val stunUrls: List<String>,
    private val onPeerConnected: (String) -> Unit,
    private val onPeerDisconnected: (String) -> Unit,
    private val onMessage: (String, PeerMessage) -> Unit
) {
    companion object {
        private const val TOKEN_PREFIX_V2 = "CW2:"
        private const val TOKEN_PREFIX_V1 = "CW1:"
        private const val STUN_MAGIC_COOKIE = 0x2112A442
        private const val STUN_BINDING_REQUEST = 0x0001
        private const val STUN_BINDING_SUCCESS = 0x0101
        private const val STUN_ATTR_MAPPED_ADDRESS = 0x0001
        private const val STUN_ATTR_XOR_MAPPED_ADDRESS = 0x0020
        private const val STUN_TIMEOUT_MS = 1000
        private const val MAX_TCP_FRAME_BYTES = 2 * 1024 * 1024
        private const val UDP_PROTOCOL_VERSION: Byte = 2
        private const val UDP_TYPE_HELLO: Byte = 1
        private const val UDP_TYPE_DATA: Byte = 2
        private const val UDP_TYPE_ACK: Byte = 3
        private const val UDP_TYPE_KEEPALIVE: Byte = 4
        private const val UDP_CHUNK_BYTES = 1024
        private const val UDP_MAX_RETRIES = 25
        private const val PUNCH_MAX_ATTEMPTS = 60

        private val AAD_TCP = "CW-DIRECT-TCP-V2".toByteArray(Charsets.UTF_8)
        private val AAD_UDP = "CW-DIRECT-UDP-V2".toByteArray(Charsets.UTF_8)
    }

    internal data class InvitePayload(
        val peerId: String,
        val type: String,
        val publicKeyEncoded: String,
        val udpCandidates: List<String>,
        val tcpCandidates: List<String>,
        val nonce: String
    )

    private data class PendingUdpFrame(
        val seq: Int,
        val rawDatagram: ByteArray,
        var retriesLeft: Int = UDP_MAX_RETRIES,
        @Volatile var lastSentMs: Long = 0L
    )

    private class PendingDirectSession(
        val placeholderId: String,
        val localNonce: String,
        val tcpServer: ServerSocket,
        val udpSocket: DatagramSocket,
        val connected: AtomicBoolean = AtomicBoolean(false),
        val closed: AtomicBoolean = AtomicBoolean(false),
        @Volatile var remotePeerId: String? = null,
        @Volatile var remoteNonce: String? = null,
        @Volatile var sharedKey: SecretKey? = null,
        @Volatile var activeTcpSocket: Socket? = null,
        @Volatile var activeTcpOut: DataOutputStream? = null,
        @Volatile var activeUdpRemote: InetSocketAddress? = null
    ) {
        val nextSeq = AtomicInteger(1)
        val nextMsgId = AtomicInteger(1)
        val pendingAcks = ConcurrentHashMap<Int, PendingUdpFrame>()
        val inboundChunks = ConcurrentHashMap<Int, ConcurrentHashMap<Int, ByteArray>>()
        val completedMsgIds = Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())
    }

    private val ioExecutor = Executors.newCachedThreadPool()
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val sessionsByPlaceholder = ConcurrentHashMap<String, PendingDirectSession>()
    private val activeSessionsByPeer = ConcurrentHashMap<String, PendingDirectSession>()
    private val closed = AtomicBoolean(false)

    init {
        scheduler.scheduleWithFixedDelay({ retransmitAndKeepaliveTick() }, 200, 200, TimeUnit.MILLISECONDS)
    }

    fun createOfferToken(
        remotePeerPlaceholderId: String,
        onTokenReady: (inviteToken: String) -> Unit
    ) {
        ioExecutor.execute {
            if (closed.get()) return@execute
            val session = openLocalSession(remotePeerPlaceholderId)
            sessionsByPlaceholder[remotePeerPlaceholderId] = session
            val token = buildToken("offer", session)
            startAcceptLoop(session)
            onTokenReady(token)
        }
    }

    fun acceptOfferAndCreateAnswerToken(
        inviteToken: String,
        onAnswerTokenReady: (answerToken: String, remotePeerId: String) -> Unit
    ) {
        val offer = decodeToken(inviteToken)
        require(offer.type == "offer") { "Expected an invite offer token" }

        ioExecutor.execute {
            if (closed.get()) return@execute
            val session = openLocalSession(offer.peerId)
            val sharedKey = PeerChannelCrypto.deriveSharedAesKey(
                localPrivateKey = localKeyPair.private,
                remotePublicKeyEncoded = offer.publicKeyEncoded,
                peerIdA = localPeerId,
                peerIdB = offer.peerId
            )
            session.remotePeerId = offer.peerId
            session.remoteNonce = offer.nonce
            session.sharedKey = sharedKey
            sessionsByPlaceholder[offer.peerId] = session
            activeSessionsByPeer[offer.peerId] = session

            val answerToken = buildToken("answer", session)
            startAcceptLoop(session)
            startUdpReceiveLoop(session)
            beginDirectConnect(session, offer)
            onAnswerTokenReady(answerToken, offer.peerId)
        }
    }

    fun completeHandshake(remotePeerPlaceholderId: String, answerToken: String) {
        val answer = decodeToken(answerToken)
        require(answer.type == "answer") { "Expected a reply answer token" }

        val session = sessionsByPlaceholder.remove(remotePeerPlaceholderId)
            ?: sessionsByPlaceholder.remove(answer.peerId)
            ?: activeSessionsByPeer[answer.peerId]
            ?: error("No pending invite found; create an invite code first")

        val sharedKey = PeerChannelCrypto.deriveSharedAesKey(
            localPrivateKey = localKeyPair.private,
            remotePublicKeyEncoded = answer.publicKeyEncoded,
            peerIdA = localPeerId,
            peerIdB = answer.peerId
        )
        session.remotePeerId = answer.peerId
        session.remoteNonce = answer.nonce
        session.sharedKey = sharedKey
        activeSessionsByPeer[answer.peerId] = session

        startUdpReceiveLoop(session)
        beginDirectConnect(session, answer)
    }

    fun sendToPeer(targetPeerId: String, payload: ByteArray): Boolean {
        val session = activeSessionsByPeer[targetPeerId] ?: return false
        val key = session.sharedKey ?: return false
        if (!session.connected.get() || session.closed.get()) return false

        val tcpOut = session.activeTcpOut
        if (tcpOut != null) {
            ioExecutor.execute {
                val encrypted = PeerChannelCrypto.encrypt(key, payload, AAD_TCP)
                synchronized(tcpOut) {
                    runCatching {
                        tcpOut.writeInt(encrypted.size)
                        tcpOut.write(encrypted)
                        tcpOut.flush()
                    }.onFailure {
                        handleSessionDisconnect(session)
                    }
                }
            }
            return true
        }

        val udpRemote = session.activeUdpRemote ?: return false
        sendOverReliableUdp(session, key, udpRemote, payload)
        return true
    }

    fun connectedPeerIds(): Set<String> =
        activeSessionsByPeer.filterValues { it.connected.get() && !it.closed.get() }.keys.toSet()

    fun closeAll() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { scheduler.shutdownNow() }
        val all = (sessionsByPlaceholder.values + activeSessionsByPeer.values).toSet()
        sessionsByPlaceholder.clear()
        activeSessionsByPeer.clear()
        all.forEach { closeSession(it, notify = false) }
        runCatching { ioExecutor.shutdownNow() }
    }

    private fun openLocalSession(placeholderId: String): PendingDirectSession {
        val tcpServer = ServerSocket(0)
        val udpSocket = DatagramSocket(0)
        return PendingDirectSession(
            placeholderId = placeholderId,
            localNonce = PeerChannelCrypto.randomNonceHex(8),
            tcpServer = tcpServer,
            udpSocket = udpSocket
        )
    }

    private fun buildToken(type: String, session: PendingDirectSession): String {
        val udpCandidates = LinkedHashSet<String>()
        val tcpCandidates = LinkedHashSet<String>()

        // Discover public UDP reflexive address via RFC 5389 STUN on the exact UDP socket we bound
        val stunEndpoint = discoverStunMappedEndpoint(session.udpSocket)
        if (stunEndpoint != null) {
            udpCandidates.add(stunEndpoint)
        }

        val localIps = discoverLocalIpv4Addresses()
        val udpPort = session.udpSocket.localPort
        val tcpPort = session.tcpServer.localPort
        for (ip in localIps) {
            udpCandidates.add("$ip:$udpPort")
            tcpCandidates.add("$ip:$tcpPort")
        }
        // Always include loopback as last candidate for same-device / emulator testing
        udpCandidates.add("127.0.0.1:$udpPort")
        tcpCandidates.add("127.0.0.1:$tcpPort")

        return encodeToken(
            InvitePayload(
                peerId = localPeerId,
                type = type,
                publicKeyEncoded = PeerChannelCrypto.encodePublicKey(localKeyPair),
                udpCandidates = udpCandidates.toList(),
                tcpCandidates = tcpCandidates.toList(),
                nonce = session.localNonce
            )
        )
    }

    private fun startAcceptLoop(session: PendingDirectSession) {
        ioExecutor.execute {
            while (!closed.get() && !session.closed.get() && !session.tcpServer.isClosed) {
                val socket = runCatching { session.tcpServer.accept() }.getOrNull() ?: break
                ioExecutor.execute { handleTcpCandidateSocket(session, socket) }
            }
        }
    }

    private fun beginDirectConnect(session: PendingDirectSession, remote: InvitePayload) {
        // Path A: Try direct TCP candidates concurrently (instant on LAN / Wi-Fi / VPN)
        for (candidate in remote.tcpCandidates) {
            val (host, port) = parseHostPort(candidate) ?: continue
            ioExecutor.execute {
                if (closed.get() || session.closed.get() || session.connected.get()) return@execute
                val socket = Socket()
                val ok = runCatching {
                    socket.connect(InetSocketAddress(host, port), 1500)
                }.isSuccess
                if (ok) {
                    handleTcpCandidateSocket(session, socket)
                } else {
                    runCatching { socket.close() }
                }
            }
        }

        // Path B: Simultaneous UDP NAT hole-punching to all remote UDP candidates
        val udpTargets = remote.udpCandidates.mapNotNull { parseHostPort(it) }
            .mapNotNull { (h, p) -> runCatching { InetSocketAddress(InetAddress.getByName(h), p) }.getOrNull() }
        if (udpTargets.isEmpty()) return

        ioExecutor.execute {
            val key = session.sharedKey ?: return@execute
            val helloPacket = buildEncryptedUdpPacket(key, UDP_TYPE_HELLO, "$localPeerId|${session.localNonce}".toByteArray(Charsets.UTF_8))
            repeat(PUNCH_MAX_ATTEMPTS) {
                if (closed.get() || session.closed.get() || session.connected.get()) return@execute
                for (target in udpTargets) {
                    runCatching {
                        session.udpSocket.send(DatagramPacket(helloPacket, helloPacket.size, target))
                    }
                }
                runCatching { Thread.sleep(250) }
            }
        }
    }

    private fun handleTcpCandidateSocket(session: PendingDirectSession, socket: Socket) {
        // Wait briefly for sharedKey if guest connected while host is applying answer
        var waitMs = 0
        while (session.sharedKey == null && waitMs < 15_000 && !closed.get() && !session.closed.get()) {
            runCatching { Thread.sleep(100) }
            waitMs += 100
        }
        val key = session.sharedKey ?: run {
            runCatching { socket.close() }
            return
        }
        val expectedPeerId = session.remotePeerId ?: run {
            runCatching { socket.close() }
            return
        }

        try {
            socket.tcpNoDelay = true
            val dis = DataInputStream(socket.getInputStream())
            val dos = DataOutputStream(socket.getOutputStream())

            // Mutual authenticated HELLO exchange
            val helloPlain = "HELLO:$localPeerId:${session.localNonce}".toByteArray(Charsets.UTF_8)
            val helloEnc = PeerChannelCrypto.encrypt(key, helloPlain, AAD_TCP)
            synchronized(dos) {
                dos.writeInt(helloEnc.size)
                dos.write(helloEnc)
                dos.flush()
            }

            val respLen = dis.readInt()
            if (respLen <= 0 || respLen > MAX_TCP_FRAME_BYTES) {
                runCatching { socket.close() }
                return
            }
            val respBuf = ByteArray(respLen)
            dis.readFully(respBuf)
            val respPlain = PeerChannelCrypto.decrypt(key, respBuf, AAD_TCP).toString(Charsets.UTF_8)
            val parts = respPlain.split(":")
            if (parts.size < 3 || parts[0] != "HELLO" || parts[1] != expectedPeerId) {
                runCatching { socket.close() }
                return
            }

            if (session.activeTcpSocket != null) {
                // Another TCP socket already won the race
                runCatching { socket.close() }
                return
            }
            session.activeTcpSocket = socket
            session.activeTcpOut = dos
            runCatching { session.tcpServer.close() }

            if (session.connected.compareAndSet(false, true)) {
                onPeerConnected(expectedPeerId)
            }

            while (!closed.get() && !session.closed.get() && !socket.isClosed) {
                val len = dis.readInt()
                if (len <= 0 || len > MAX_TCP_FRAME_BYTES) break
                val enc = ByteArray(len)
                dis.readFully(enc)
                val plain = PeerChannelCrypto.decrypt(key, enc, AAD_TCP)
                val msg = runCatching { WireCodec.decode(plain) }.getOrNull() ?: continue
                onMessage(expectedPeerId, msg)
            }
        } catch (_: Exception) {
            // Connection closed or handshake failed on this candidate
        } finally {
            runCatching { socket.close() }
            if (session.activeTcpSocket == socket) {
                session.activeTcpSocket = null
                session.activeTcpOut = null
                handleSessionDisconnect(session)
            }
        }
    }

    private fun startUdpReceiveLoop(session: PendingDirectSession) {
        ioExecutor.execute {
            val buf = ByteArray(2048)
            while (!closed.get() && !session.closed.get() && !session.udpSocket.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                val ok = runCatching {
                    session.udpSocket.soTimeout = 0
                    session.udpSocket.receive(packet)
                }.isSuccess
                if (!ok) break

                val key = session.sharedKey ?: continue
                val expectedPeerId = session.remotePeerId ?: continue
                if (packet.length < 2 || buf[0] != UDP_PROTOCOL_VERSION) continue

                val encrypted = buf.copyOfRange(1, packet.length)
                val inner = runCatching { PeerChannelCrypto.decrypt(key, encrypted, AAD_UDP) }.getOrNull() ?: continue
                if (inner.isEmpty()) continue

                val senderAddr = InetSocketAddress(packet.address, packet.port)
                when (inner[0]) {
                    UDP_TYPE_HELLO -> {
                        val text = inner.copyOfRange(1, inner.size).toString(Charsets.UTF_8)
                        val remoteId = text.substringBefore("|")
                        if (remoteId != expectedPeerId) continue
                        val firstLatch = session.activeUdpRemote == null
                        session.activeUdpRemote = senderAddr
                        if (firstLatch) {
                            // Immediately reflect HELLO back so the other side also latches our NAT mapping
                            val reply = buildEncryptedUdpPacket(
                                key,
                                UDP_TYPE_HELLO,
                                "$localPeerId|${session.localNonce}".toByteArray(Charsets.UTF_8)
                            )
                            runCatching { session.udpSocket.send(DatagramPacket(reply, reply.size, senderAddr)) }
                        }
                        if (session.connected.compareAndSet(false, true)) {
                            onPeerConnected(expectedPeerId)
                        }
                    }

                    UDP_TYPE_DATA -> {
                        if (session.activeUdpRemote == null) {
                            session.activeUdpRemote = senderAddr
                        }
                        handleInboundUdpData(session, key, expectedPeerId, senderAddr, inner)
                    }

                    UDP_TYPE_ACK -> {
                        if (inner.size >= 5) {
                            val seq = DataInputStream(ByteArrayInputStream(inner, 1, 4)).readInt()
                            session.pendingAcks.remove(seq)
                        }
                    }

                    UDP_TYPE_KEEPALIVE -> {
                        session.activeUdpRemote = senderAddr
                    }
                }
            }
        }
    }

    private fun sendOverReliableUdp(
        session: PendingDirectSession,
        key: SecretKey,
        remote: InetSocketAddress,
        payload: ByteArray
    ) {
        val msgId = session.nextMsgId.getAndIncrement()
        val totalChunks = ((payload.size + UDP_CHUNK_BYTES - 1) / UDP_CHUNK_BYTES).coerceAtLeast(1)
        val now = System.currentTimeMillis()

        for (idx in 0 until totalChunks) {
            val start = idx * UDP_CHUNK_BYTES
            val end = minOf(payload.size, start + UDP_CHUNK_BYTES)
            val slice = if (start < end) payload.copyOfRange(start, end) else ByteArray(0)
            val seq = session.nextSeq.getAndIncrement()

            val bodyOut = ByteArrayOutputStream(12 + slice.size)
            DataOutputStream(bodyOut).use { dos ->
                dos.writeInt(seq)
                dos.writeInt(msgId)
                dos.writeShort(idx)
                dos.writeShort(totalChunks)
                dos.write(slice)
            }
            val datagram = buildEncryptedUdpPacket(key, UDP_TYPE_DATA, bodyOut.toByteArray())
            val pending = PendingUdpFrame(seq = seq, rawDatagram = datagram, lastSentMs = now)
            session.pendingAcks[seq] = pending
            ioExecutor.execute {
                runCatching { session.udpSocket.send(DatagramPacket(datagram, datagram.size, remote)) }
            }
        }
    }

    private fun handleInboundUdpData(
        session: PendingDirectSession,
        key: SecretKey,
        remotePeerId: String,
        senderAddr: InetSocketAddress,
        inner: ByteArray
    ) {
        if (inner.size < 13) return
        val dis = DataInputStream(ByteArrayInputStream(inner, 1, inner.size - 1))
        val seq = dis.readInt()
        val msgId = dis.readInt()
        val chunkIdx = dis.readUnsignedShort()
        val totalChunks = dis.readUnsignedShort()
        val chunkBytes = ByteArray(inner.size - 13)
        dis.readFully(chunkBytes)

        // Always ACK immediately
        val ackOut = ByteArrayOutputStream(4)
        DataOutputStream(ackOut).use { it.writeInt(seq) }
        val ackPacket = buildEncryptedUdpPacket(key, UDP_TYPE_ACK, ackOut.toByteArray())
        runCatching { session.udpSocket.send(DatagramPacket(ackPacket, ackPacket.size, senderAddr)) }

        if (totalChunks <= 0 || chunkIdx >= totalChunks) return
        if (session.completedMsgIds.contains(msgId)) return

        val chunkMap = session.inboundChunks.computeIfAbsent(msgId) { ConcurrentHashMap() }
        chunkMap[chunkIdx] = chunkBytes
        if (chunkMap.size == totalChunks) {
            if (!session.completedMsgIds.add(msgId)) return
            session.inboundChunks.remove(msgId)
            val assembled = ByteArrayOutputStream()
            for (i in 0 until totalChunks) {
                val part = chunkMap[i] ?: return
                assembled.write(part)
            }
            val msg = runCatching { WireCodec.decode(assembled.toByteArray()) }.getOrNull() ?: return
            onMessage(remotePeerId, msg)
        }
    }

    private fun retransmitAndKeepaliveTick() {
        if (closed.get()) return
        val now = System.currentTimeMillis()
        for (session in activeSessionsByPeer.values) {
            if (session.closed.get() || !session.connected.get()) continue
            val remote = session.activeUdpRemote ?: continue
            if (session.activeTcpSocket != null) continue
            for ((seq, frame) in session.pendingAcks) {
                if (now - frame.lastSentMs >= 200) {
                    if (frame.retriesLeft <= 0) {
                        session.pendingAcks.remove(seq)
                        continue
                    }
                    frame.retriesLeft--
                    frame.lastSentMs = now
                    runCatching {
                        session.udpSocket.send(DatagramPacket(frame.rawDatagram, frame.rawDatagram.size, remote))
                    }
                }
            }
        }
    }

    private fun handleSessionDisconnect(session: PendingDirectSession) {
        if (session.activeTcpSocket != null || session.activeUdpRemote != null) return
        closeSession(session, notify = true)
    }

    private fun closeSession(session: PendingDirectSession, notify: Boolean) {
        if (!session.closed.compareAndSet(false, true)) return
        val peerId = session.remotePeerId
        if (peerId != null) {
            activeSessionsByPeer.remove(peerId, session)
        }
        runCatching { session.activeTcpSocket?.close() }
        runCatching { session.tcpServer.close() }
        runCatching { session.udpSocket.close() }
        if (notify && peerId != null && session.connected.getAndSet(false)) {
            onPeerDisconnected(peerId)
        }
    }

    private fun buildEncryptedUdpPacket(key: SecretKey, type: Byte, body: ByteArray): ByteArray {
        val inner = ByteArray(1 + body.size)
        inner[0] = type
        System.arraycopy(body, 0, inner, 1, body.size)
        val encrypted = PeerChannelCrypto.encrypt(key, inner, AAD_UDP)
        return ByteArray(1 + encrypted.size).apply {
            this[0] = UDP_PROTOCOL_VERSION
            System.arraycopy(encrypted, 0, this, 1, encrypted.size)
        }
    }

    /**
     * Minimal RFC 5389 STUN Binding Request to discover this socket's public NAT-mapped IP:port.
     */
    internal fun discoverStunMappedEndpoint(socket: DatagramSocket): String? {
        val random = SecureRandom()
        val prevTimeout = runCatching { socket.soTimeout }.getOrDefault(0)
        try {
            socket.soTimeout = STUN_TIMEOUT_MS
            for (rawUrl in stunUrls) {
                val (host, port) = parseStunUrl(rawUrl) ?: continue
                val endpoint = runCatching {
                    val txId = ByteArray(12).also { random.nextBytes(it) }
                    val req = ByteArray(20)
                    req[0] = (STUN_BINDING_REQUEST ushr 8).toByte()
                    req[1] = (STUN_BINDING_REQUEST and 0xFF).toByte()
                    req[2] = 0
                    req[3] = 0
                    req[4] = ((STUN_MAGIC_COOKIE ushr 24) and 0xFF).toByte()
                    req[5] = ((STUN_MAGIC_COOKIE ushr 16) and 0xFF).toByte()
                    req[6] = ((STUN_MAGIC_COOKIE ushr 8) and 0xFF).toByte()
                    req[7] = (STUN_MAGIC_COOKIE and 0xFF).toByte()
                    System.arraycopy(txId, 0, req, 8, 12)

                    val addr = InetAddress.getByName(host)
                    socket.send(DatagramPacket(req, req.size, addr, port))

                    val respBuf = ByteArray(512)
                    val resp = DatagramPacket(respBuf, respBuf.size)
                    socket.receive(resp)
                    parseStunBindingResponse(respBuf, resp.length, txId)
                }.getOrNull()
                if (endpoint != null) return endpoint
            }
            return null
        } finally {
            runCatching { socket.soTimeout = prevTimeout }
        }
    }

    internal fun parseStunBindingResponse(buf: ByteArray, length: Int, expectedTxId: ByteArray): String? {
        if (length < 20) return null
        val msgType = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
        if (msgType != STUN_BINDING_SUCCESS) return null
        for (i in 0 until 12) {
            if (buf[8 + i] != expectedTxId[i]) return null
        }
        val msgLen = ((buf[2].toInt() and 0xFF) shl 8) or (buf[3].toInt() and 0xFF)
        val limit = minOf(length, 20 + msgLen)
        var offset = 20
        while (offset + 4 <= limit) {
            val attrType = ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
            val attrLen = ((buf[offset + 2].toInt() and 0xFF) shl 8) or (buf[offset + 3].toInt() and 0xFF)
            val valueStart = offset + 4
            if (valueStart + attrLen > limit) break
            if ((attrType == STUN_ATTR_XOR_MAPPED_ADDRESS || attrType == STUN_ATTR_MAPPED_ADDRESS) && attrLen >= 8) {
                val family = buf[valueStart + 1].toInt() and 0xFF
                if (family == 0x01) { // IPv4
                    val rawPort = ((buf[valueStart + 2].toInt() and 0xFF) shl 8) or (buf[valueStart + 3].toInt() and 0xFF)
                    val port = if (attrType == STUN_ATTR_XOR_MAPPED_ADDRESS) rawPort xor (STUN_MAGIC_COOKIE ushr 16) else rawPort
                    val ipBytes = ByteArray(4)
                    for (i in 0 until 4) {
                        val b = buf[valueStart + 4 + i].toInt() and 0xFF
                        val cookieByte = (STUN_MAGIC_COOKIE ushr (24 - i * 8)) and 0xFF
                        ipBytes[i] = (if (attrType == STUN_ATTR_XOR_MAPPED_ADDRESS) b xor cookieByte else b).toByte()
                    }
                    val ipStr = InetAddress.getByAddress(ipBytes).hostAddress
                    if (!ipStr.isNullOrBlank() && port in 1..65535) {
                        return "$ipStr:$port"
                    }
                }
            }
            val paddedLen = (attrLen + 3) and 3.inv()
            offset = valueStart + paddedLen
        }
        return null
    }

    private fun parseStunUrl(url: String): Pair<String, Int>? {
        val clean = url.trim().removePrefix("stun:").removePrefix("stuns:").trim()
        if (clean.isEmpty()) return null
        val colon = clean.lastIndexOf(':')
        return if (colon > 0) {
            val host = clean.substring(0, colon)
            val port = clean.substring(colon + 1).toIntOrNull() ?: 3478
            host to port
        } else {
            clean to 3478
        }
    }

    private fun discoverLocalIpv4Addresses(): List<String> = runCatching {
        val result = LinkedHashSet<String>()
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    addr.hostAddress?.let { result.add(it) }
                }
            }
        }
        result.toList()
    }.getOrDefault(emptyList())

    private fun parseHostPort(candidate: String): Pair<String, Int>? {
        val idx = candidate.lastIndexOf(':')
        if (idx <= 0 || idx >= candidate.lastIndex) return null
        val host = candidate.substring(0, idx).trim()
        val port = candidate.substring(idx + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return host to port
    }

    internal fun encodeToken(payload: InvitePayload): String {
        val json = JSONObject().apply {
            put("v", 2)
            put("p", payload.peerId)
            put("t", payload.type)
            put("k", payload.publicKeyEncoded)
            put("u", JSONArray(payload.udpCandidates))
            put("tcp", JSONArray(payload.tcpCandidates))
            put("n", payload.nonce)
        }
        val raw = json.toString().toByteArray(Charsets.UTF_8)
        return TOKEN_PREFIX_V2 + Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
    }

    internal fun decodeToken(token: String): InvitePayload {
        val trimmed = token.trim()
        if (trimmed.startsWith(TOKEN_PREFIX_V1)) {
            error("Legacy WebRTC CW1 token is no longer supported; both devices must use the updated app.")
        }
        require(trimmed.startsWith(TOKEN_PREFIX_V2)) { "Unrecognized invite token format" }
        val encoded = trimmed.removePrefix(TOKEN_PREFIX_V2)
        val json = JSONObject(Base64.getUrlDecoder().decode(encoded).toString(Charsets.UTF_8))
        val udpArr = json.optJSONArray("u") ?: JSONArray()
        val tcpArr = json.optJSONArray("tcp") ?: JSONArray()
        return InvitePayload(
            peerId = json.getString("p"),
            type = json.getString("t"),
            publicKeyEncoded = json.getString("k"),
            udpCandidates = (0 until udpArr.length()).map { udpArr.getString(it) },
            tcpCandidates = (0 until tcpArr.length()).map { tcpArr.getString(it) },
            nonce = json.getString("n")
        )
    }
}
