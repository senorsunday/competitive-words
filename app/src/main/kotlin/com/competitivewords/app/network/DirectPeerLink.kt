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
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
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
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val MAX_TCP_FRAME_BYTES = 2 * 1024 * 1024
        private const val MAX_INVITE_TOKEN_CHARS = 8 * 1024
        private const val MAX_DIRECT_CANDIDATES = 12
        private const val MAX_PENDING_SESSIONS = 16
        private const val MAX_HELLO_REPLIES = 8
        private const val UDP_REASSEMBLY_TTL_MS = 30_000L
        private const val UDP_GAP_TIMEOUT_MS = 10_000L
        /** An invite or reply that never connects gives its slot back after this long. */
        private const val PENDING_SESSION_TTL_MS = 15 * 60_000L
        private const val MAX_PENDING_TCP_CANDIDATES = 16
        private const val MAX_INFLIGHT_UDP_MESSAGES = 32
        private const val MAX_UDP_CHUNKS_PER_MSG = 1024
        private const val MAX_COMPLETED_MSG_IDS = 256
        private const val UDP_PROTOCOL_VERSION: Byte = 2
        private const val UDP_TYPE_HELLO: Byte = 1
        private const val UDP_TYPE_DATA: Byte = 2
        private const val UDP_TYPE_ACK: Byte = 3
        private const val UDP_TYPE_KEEPALIVE: Byte = 4
        private const val UDP_CHUNK_BYTES = 1024
        private const val UDP_MAX_RETRIES = 25
        private const val PUNCH_MAX_ATTEMPTS = 60

        internal fun directTcpAad(fromPeerId: String, toPeerId: String): ByteArray =
            "CW-DIRECT-TCP-V2:$fromPeerId->$toPeerId".toByteArray(Charsets.UTF_8)

        internal fun directUdpAad(fromPeerId: String, toPeerId: String): ByteArray =
            "CW-DIRECT-UDP-V2:$fromPeerId->$toPeerId".toByteArray(Charsets.UTF_8)

        private val IPV4_REGEX = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")

        internal fun parseStunUrl(url: String): Pair<String, Int>? {
            val trimmed = url.trim()
            val lower = trimmed.lowercase()
            // Strictly require `stun:` (reject `stuns:` so callers never silently downgrade TLS/DTLS STUN to plaintext UDP)
            if (!lower.startsWith("stun:")) return null
            val clean = trimmed.substring(5).trim()
            if (clean.isEmpty() || clean.contains('/') || clean.contains('@')) return null
            val colon = clean.lastIndexOf(':')
            return when {
                colon == 0 -> null
                colon > 0 -> {
                    val host = clean.substring(0, colon)
                    val port = clean.substring(colon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                    if (host.isBlank()) null else host to port
                }
                else -> clean to 3478
            }
        }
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
        /**
         * Every TCP socket that passed the authenticated HELLO, with its output stream. Both peers dial
         * each other at once, so each side can latch a different socket; losing sockets stay open as
         * readers so nothing the peer wrote on them is lost, and one can take over if the active one drops.
         */
        val authenticatedTcp = ConcurrentHashMap<Socket, DataOutputStream>()
        val nextSeq = AtomicInteger(1)
        val nextMsgId = AtomicInteger(1)
        val minAcceptedMsgId = AtomicInteger(1)
        val pendingAcks = ConcurrentHashMap<Int, PendingUdpFrame>()
        val inboundChunks = ConcurrentHashMap<Int, ConcurrentHashMap<Int, ByteArray>>()
        val completedMsgIds = LinkedHashSet<Int>()
        val inboundChunkStartedAt = ConcurrentHashMap<Int, Long>()
        /** Completed messages waiting for earlier IDs; guarded by itself. A null value is an undecodable message. */
        val readyMessages = java.util.TreeMap<Int, PeerMessage?>()
        var nextDeliverMsgId = 1
        var gapSinceMs = 0L
        /** HELLO replies sent on the latched path; bounded so two peers can't reflect HELLO forever. */
        val helloRepliesSent = AtomicInteger(0)
    }

    private val ioExecutor = ThreadPoolExecutor(
        48,
        48,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        ThreadPoolExecutor.DiscardPolicy()
    ).apply { allowCoreThreadTimeOut(true) }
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
            if (sessionsByPlaceholder.size >= MAX_PENDING_SESSIONS && !sessionsByPlaceholder.containsKey(remotePeerPlaceholderId)) {
                return@execute
            }
            val session = openLocalSession(remotePeerPlaceholderId)
            sessionsByPlaceholder.put(remotePeerPlaceholderId, session)?.let { previous ->
                closeSession(previous, notify = false)
            }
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
        // Validate the peer's key on the caller's thread, before any socket opens, so a bad invite
        // reaches the caller's error handling instead of failing silently on a worker.
        val sharedKey = PeerChannelCrypto.deriveSharedAesKey(
            localPrivateKey = localKeyPair.private,
            remotePublicKeyEncoded = offer.publicKeyEncoded,
            peerIdA = localPeerId,
            peerIdB = offer.peerId
        )

        ioExecutor.execute {
            if (closed.get()) return@execute
            if (sessionsByPlaceholder.size >= MAX_PENDING_SESSIONS && !sessionsByPlaceholder.containsKey(offer.peerId)) {
                return@execute
            }
            val session = openLocalSession(offer.peerId)
            session.remotePeerId = offer.peerId
            session.remoteNonce = offer.nonce
            session.sharedKey = sharedKey
            sessionsByPlaceholder.put(offer.peerId, session)?.let { previous ->
                closeSession(previous, notify = false)
            }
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
        // Derive the key before consuming the pending offer, so an invalid reply leaves the invite
        // available for a retry with the correct one.
        val sharedKey = PeerChannelCrypto.deriveSharedAesKey(
            localPrivateKey = localKeyPair.private,
            remotePublicKeyEncoded = answer.publicKeyEncoded,
            peerIdA = localPeerId,
            peerIdB = answer.peerId
        )

        val session = sessionsByPlaceholder.remove(remotePeerPlaceholderId)
            ?: sessionsByPlaceholder.remove(answer.peerId)
            ?: activeSessionsByPeer[answer.peerId]
            ?: error("No pending invite found; create an invite code first")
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
            val remotePeerId = session.remotePeerId ?: return false
            ioExecutor.execute {
                val encrypted = PeerChannelCrypto.encrypt(
                    key,
                    payload,
                    directTcpAad(fromPeerId = localPeerId, toPeerId = remotePeerId)
                )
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
        // The receiver drops messages over MAX_UDP_CHUNKS_PER_MSG chunks, so refuse them here.
        val chunks = (payload.size + UDP_CHUNK_BYTES - 1) / UDP_CHUNK_BYTES
        if (chunks > MAX_UDP_CHUNKS_PER_MSG) return false
        sendOverReliableUdp(session, key, udpRemote, payload)
        return true
    }

    fun connectedPeerIds(): Set<String> =
        activeSessionsByPeer.filterValues { it.connected.get() && !it.closed.get() }.keys.toSet()

    fun closeAll() {
        if (!closed.compareAndSet(false, true)) return
        try { scheduler.shutdownNow() } catch (_: Throwable) {}
        val all = (sessionsByPlaceholder.values + activeSessionsByPeer.values).toSet()
        sessionsByPlaceholder.clear()
        activeSessionsByPeer.clear()
        all.forEach { closeSession(it, notify = false) }
        try { ioExecutor.shutdownNow() } catch (_: Throwable) {}
    }

    private fun openLocalSession(placeholderId: String): PendingDirectSession {
        val tcpServer = ServerSocket(0)
        val udpSocket = DatagramSocket(0)
        val session = PendingDirectSession(
            placeholderId = placeholderId,
            localNonce = PeerChannelCrypto.randomNonceHex(8),
            tcpServer = tcpServer,
            udpSocket = udpSocket
        )
        // Release the slot (and its sockets) if this handshake never completes.
        runCatching {
            scheduler.schedule({
                if (!session.connected.get()) closeSession(session, notify = false)
            }, PENDING_SESSION_TTL_MS, TimeUnit.MILLISECONDS)
        }
        return session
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
            var acceptedCount = 0
            while (!closed.get() && !session.closed.get() && !session.tcpServer.isClosed) {
                val socket = runCatching { session.tcpServer.accept() }.getOrNull() ?: break
                if (acceptedCount >= MAX_PENDING_TCP_CANDIDATES || session.activeTcpSocket != null) {
                    try { socket.close() } catch (_: Throwable) {}
                    continue
                }
                acceptedCount++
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
                    try { socket.close() } catch (_: Throwable) {}
                }
            }
        }

        // Path B: Simultaneous UDP NAT hole-punching to all remote UDP candidates
        val udpTargets = remote.udpCandidates.mapNotNull { parseHostPort(it) }
            .mapNotNull { (h, p) -> runCatching { InetSocketAddress(InetAddress.getByName(h), p) }.getOrNull() }
        if (udpTargets.isEmpty()) return

        ioExecutor.execute {
            val key = session.sharedKey ?: return@execute
            val helloPacket = buildEncryptedUdpPacket(
                key,
                remote.peerId,
                UDP_TYPE_HELLO,
                "$localPeerId|${session.localNonce}".toByteArray(Charsets.UTF_8)
            )
            repeat(PUNCH_MAX_ATTEMPTS) {
                if (closed.get() || session.closed.get() || session.connected.get()) return@execute
                for (target in udpTargets) {
                    try {
                        session.udpSocket.send(DatagramPacket(helloPacket, helloPacket.size, target))
                    } catch (_: Throwable) {}
                }
                try { Thread.sleep(250) } catch (_: Throwable) {}
            }
        }
    }

    private fun handleTcpCandidateSocket(session: PendingDirectSession, socket: Socket) {
        // Wait briefly for sharedKey if guest connected while host is applying answer
        var waitMs = 0
        while (session.sharedKey == null && waitMs < 15_000 && !closed.get() && !session.closed.get()) {
            try { Thread.sleep(100) } catch (_: Throwable) {}
            waitMs += 100
        }
        val key = session.sharedKey ?: run {
            try { socket.close() } catch (_: Throwable) {}
            return
        }
        val expectedPeerId = session.remotePeerId ?: run {
            try { socket.close() } catch (_: Throwable) {}
            return
        }

        val expectedRemoteNonce = session.remoteNonce ?: run {
            try { socket.close() } catch (_: Throwable) {}
            return
        }

        try {
            socket.tcpNoDelay = true
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val dis = DataInputStream(socket.getInputStream())
            val dos = DataOutputStream(socket.getOutputStream())

            // Mutual authenticated HELLO exchange
            val outboundTcpAad = directTcpAad(fromPeerId = localPeerId, toPeerId = expectedPeerId)
            val inboundTcpAad = directTcpAad(fromPeerId = expectedPeerId, toPeerId = localPeerId)
            val helloPlain = "HELLO:$localPeerId:${session.localNonce}".toByteArray(Charsets.UTF_8)
            val helloEnc = PeerChannelCrypto.encrypt(key, helloPlain, outboundTcpAad)
            synchronized(dos) {
                dos.writeInt(helloEnc.size)
                dos.write(helloEnc)
                dos.flush()
            }

            val respLen = dis.readInt()
            if (respLen <= 0 || respLen > MAX_TCP_FRAME_BYTES) {
                try { socket.close() } catch (_: Throwable) {}
                return
            }
            val respBuf = ByteArray(respLen)
            dis.readFully(respBuf)
            val respPlain = PeerChannelCrypto.decrypt(key, respBuf, inboundTcpAad).toString(Charsets.UTF_8)
            val parts = respPlain.split(":")
            if (parts.size != 3 || parts[0] != "HELLO" || parts[1] != expectedPeerId || parts[2] != expectedRemoteNonce) {
                try { socket.close() } catch (_: Throwable) {}
                return
            }

            val claimed = synchronized(session) {
                if (session.closed.get()) return
                session.authenticatedTcp[socket] = dos
                if (session.activeTcpSocket != null) {
                    false
                } else {
                    session.activeTcpSocket = socket
                    session.activeTcpOut = dos
                    true
                }
            }
            socket.soTimeout = 0
            if (claimed) {
                try { session.tcpServer.close() } catch (_: Throwable) {}
                if (session.connected.compareAndSet(false, true)) {
                    onPeerConnected(expectedPeerId)
                }
            }
            // A socket that lost the race is not closed: the peer may have latched it and already
            // written to it, so keep reading it until the peer closes it or the session ends.

            while (!closed.get() && !session.closed.get() && !socket.isClosed) {
                val len = dis.readInt()
                if (len <= 0 || len > MAX_TCP_FRAME_BYTES) break
                val enc = ByteArray(len)
                dis.readFully(enc)
                val plain = PeerChannelCrypto.decrypt(key, enc, inboundTcpAad)
                val msg = runCatching { WireCodec.decode(plain) }.getOrNull() ?: continue
                onMessage(expectedPeerId, msg)
            }
        } catch (_: Exception) {
            // Connection closed or handshake failed on this candidate
        } finally {
            try { socket.close() } catch (_: Throwable) {}
            val lostActive = synchronized(session) {
                session.authenticatedTcp.remove(socket)
                if (session.activeTcpSocket != socket) return@synchronized false
                // Fall back to another authenticated socket to the same peer, if one is still open.
                val spare = session.authenticatedTcp.entries.firstOrNull { !it.key.isClosed }
                session.activeTcpSocket = spare?.key
                session.activeTcpOut = spare?.value
                spare == null
            }
            if (lostActive) handleSessionDisconnect(session)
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
                val expectedRemoteNonce = session.remoteNonce ?: continue
                if (packet.length < 2 || buf[0] != UDP_PROTOCOL_VERSION) continue

                val encrypted = buf.copyOfRange(1, packet.length)
                val inboundUdpAad = directUdpAad(fromPeerId = expectedPeerId, toPeerId = localPeerId)
                val inner = runCatching { PeerChannelCrypto.decrypt(key, encrypted, inboundUdpAad) }.getOrNull() ?: continue
                if (inner.isEmpty()) continue

                val senderAddr = InetSocketAddress(packet.address, packet.port)
                when (inner[0]) {
                    UDP_TYPE_HELLO -> {
                        val text = inner.copyOfRange(1, inner.size).toString(Charsets.UTF_8)
                        val remoteId = text.substringBefore("|")
                        val remoteNonce = text.substringAfter("|", "")
                        if (remoteId != expectedPeerId || remoteNonce != expectedRemoteNonce) continue
                        val fromLatchedPath = synchronized(session) {
                            val current = session.activeUdpRemote
                            if (current == null) {
                                session.activeUdpRemote = senderAddr
                                true
                            } else {
                                current == senderAddr
                            }
                        }
                        // Reflect HELLO so the other side also latches our NAT mapping. Keep answering repeated
                        // HELLOs on the latched path (up to a small cap) in case an earlier reply was lost and
                        // the other side is still punching.
                        if (fromLatchedPath && session.helloRepliesSent.getAndIncrement() < MAX_HELLO_REPLIES) {
                            val reply = buildEncryptedUdpPacket(
                                key,
                                expectedPeerId,
                                UDP_TYPE_HELLO,
                                "$localPeerId|${session.localNonce}".toByteArray(Charsets.UTF_8)
                            )
                            try { session.udpSocket.send(DatagramPacket(reply, reply.size, senderAddr)) } catch (_: Throwable) {}
                        }
                        if (session.connected.compareAndSet(false, true)) {
                            onPeerConnected(expectedPeerId)
                        }
                    }

                    UDP_TYPE_DATA -> {
                        val latched = session.activeUdpRemote ?: synchronized(session) {
                            session.activeUdpRemote ?: senderAddr.also { session.activeUdpRemote = it }
                        }
                        handleInboundUdpData(session, key, expectedPeerId, latched, inner)
                    }

                    UDP_TYPE_ACK -> {
                        if (inner.size >= 5) {
                            val seq = DataInputStream(ByteArrayInputStream(inner, 1, 4)).readInt()
                            session.pendingAcks.remove(seq)
                        }
                    }

                    UDP_TYPE_KEEPALIVE -> {
                        // Do not rebind activeUdpRemote on keepalive once latched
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
        val remotePeerId = session.remotePeerId ?: return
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
            val datagram = buildEncryptedUdpPacket(key, remotePeerId, UDP_TYPE_DATA, bodyOut.toByteArray())
            val pending = PendingUdpFrame(seq = seq, rawDatagram = datagram, lastSentMs = now)
            session.pendingAcks[seq] = pending
            ioExecutor.execute {
                try { session.udpSocket.send(DatagramPacket(datagram, datagram.size, remote)) } catch (_: Throwable) {}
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

        if (totalChunks <= 0 || totalChunks > MAX_UDP_CHUNKS_PER_MSG || chunkIdx >= totalChunks) return
        val now = System.currentTimeMillis()
        expireStaleInboundMessages(session, now)

        // Acknowledge only what this side keeps (or has already delivered), so the sender keeps
        // retransmitting chunks that were refused for lack of reassembly space.
        val alreadyHandled = msgId < session.minAcceptedMsgId.get() ||
            synchronized(session.readyMessages) { msgId < session.nextDeliverMsgId } ||
            synchronized(session.completedMsgIds) { msgId in session.completedMsgIds }
        var chunkMap: ConcurrentHashMap<Int, ByteArray>? = null
        if (!alreadyHandled) {
            chunkMap = session.inboundChunks[msgId] ?: run {
                if (session.inboundChunks.size >= MAX_INFLIGHT_UDP_MESSAGES) return
                session.inboundChunkStartedAt.putIfAbsent(msgId, now)
                session.inboundChunks.computeIfAbsent(msgId) { ConcurrentHashMap() }
            }
            chunkMap[chunkIdx] = chunkBytes
        }

        val ackOut = ByteArrayOutputStream(4)
        DataOutputStream(ackOut).use { it.writeInt(seq) }
        val ackPacket = buildEncryptedUdpPacket(key, remotePeerId, UDP_TYPE_ACK, ackOut.toByteArray())
        try { session.udpSocket.send(DatagramPacket(ackPacket, ackPacket.size, senderAddr)) } catch (_: Throwable) {}

        if (chunkMap == null || chunkMap.size != totalChunks) return
        val newlyCompleted = synchronized(session.completedMsgIds) {
            if (msgId < session.minAcceptedMsgId.get()) return@synchronized false
            if (!session.completedMsgIds.add(msgId)) return@synchronized false
            while (session.completedMsgIds.size > MAX_COMPLETED_MSG_IDS) {
                val oldest = session.completedMsgIds.minOrNull() ?: break
                session.completedMsgIds.remove(oldest)
                val curFloor = session.minAcceptedMsgId.get()
                if (oldest + 1 > curFloor) {
                    session.minAcceptedMsgId.set(oldest + 1)
                }
            }
            true
        }
        if (!newlyCompleted) return
        session.inboundChunks.remove(msgId)
        session.inboundChunkStartedAt.remove(msgId)
        val assembled = ByteArrayOutputStream()
        var tooLarge = false
        for (i in 0 until totalChunks) {
            val part = chunkMap[i] ?: return
            if (assembled.size() + part.size > MAX_TCP_FRAME_BYTES) { tooLarge = true; break }
            assembled.write(part)
        }
        // An undecodable message still takes its place in the order, so later messages aren't held behind it.
        val msg = if (tooLarge) null else runCatching { WireCodec.decode(assembled.toByteArray()) }.getOrNull()
        synchronized(session.readyMessages) {
            // Delivery may have skipped past this ID while it was being assembled; never rewind.
            if (msgId < session.nextDeliverMsgId) return
            session.readyMessages[msgId] = msg
        }
        deliverInOrder(session, remotePeerId, now)
    }

    /**
     * Delivers completed UDP messages strictly in message-ID order. If the next message is missing,
     * later ones wait; once the gap has lasted [UDP_GAP_TIMEOUT_MS] (the sender has given up on it)
     * or too many messages are waiting, delivery skips ahead to the earliest completed message.
     */
    private fun deliverInOrder(session: PendingDirectSession, remotePeerId: String, now: Long) {
        synchronized(session.readyMessages) {
            while (true) {
                val next = session.nextDeliverMsgId
                if (session.readyMessages.containsKey(next)) {
                    val msg = session.readyMessages.remove(next)
                    session.nextDeliverMsgId = next + 1
                    session.gapSinceMs = 0L
                    if (msg != null) onMessage(remotePeerId, msg)
                    continue
                }
                if (session.readyMessages.isEmpty()) {
                    session.gapSinceMs = 0L
                    return
                }
                if (session.gapSinceMs == 0L) session.gapSinceMs = now
                if (now - session.gapSinceMs >= UDP_GAP_TIMEOUT_MS ||
                    session.readyMessages.size >= MAX_INFLIGHT_UDP_MESSAGES
                ) {
                    android.util.Log.w("DirectPeerLink", "Skipping undeliverable UDP messages $next..${session.readyMessages.firstKey() - 1}")
                    session.nextDeliverMsgId = session.readyMessages.firstKey()
                    session.gapSinceMs = 0L
                    continue
                }
                return
            }
        }
    }

    /** Drops reassembly buffers whose remaining chunks never arrived, freeing their slots. */
    private fun expireStaleInboundMessages(session: PendingDirectSession, now: Long) {
        val iterator = session.inboundChunkStartedAt.entries.iterator()
        while (iterator.hasNext()) {
            val (id, startedAt) = iterator.next()
            if (now - startedAt >= UDP_REASSEMBLY_TTL_MS) {
                iterator.remove()
                session.inboundChunks.remove(id)
            }
        }
    }

    private fun retransmitAndKeepaliveTick() {
        if (closed.get()) return
        val now = System.currentTimeMillis()
        for (session in activeSessionsByPeer.values) {
            if (session.closed.get() || !session.connected.get()) continue
            // Lets a stalled gap time out even when no new datagrams arrive.
            session.remotePeerId?.let { deliverInOrder(session, it, now) }
            val remote = session.activeUdpRemote ?: continue
            // Keep retransmitting UDP messages sent before a TCP link came up; otherwise one whose
            // datagram was lost would never arrive.
            for ((seq, frame) in session.pendingAcks) {
                if (now - frame.lastSentMs >= 200) {
                    if (frame.retriesLeft <= 0) {
                        session.pendingAcks.remove(seq)
                        continue
                    }
                    frame.retriesLeft--
                    frame.lastSentMs = now
                    try {
                        session.udpSocket.send(DatagramPacket(frame.rawDatagram, frame.rawDatagram.size, remote))
                    } catch (_: Throwable) {}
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
            sessionsByPlaceholder.remove(peerId, session)
        }
        sessionsByPlaceholder.remove(session.placeholderId, session)
        try { session.activeTcpSocket?.close() } catch (_: Throwable) {}
        for (tcp in session.authenticatedTcp.keys) {
            try { tcp.close() } catch (_: Throwable) {}
        }
        try { session.tcpServer.close() } catch (_: Throwable) {}
        try { session.udpSocket.close() } catch (_: Throwable) {}
        if (notify && peerId != null && session.connected.getAndSet(false)) {
            onPeerDisconnected(peerId)
        }
    }

    private fun buildEncryptedUdpPacket(
        key: SecretKey,
        toPeerId: String,
        type: Byte,
        body: ByteArray
    ): ByteArray {
        val inner = ByteArray(1 + body.size)
        inner[0] = type
        System.arraycopy(body, 0, inner, 1, body.size)
        val encrypted = PeerChannelCrypto.encrypt(
            key,
            inner,
            directUdpAad(fromPeerId = localPeerId, toPeerId = toPeerId)
        )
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
                    // Verify STUN response originated from the queried server IP and port
                    if (resp.address != addr || resp.port != port) return@runCatching null
                    parseStunBindingResponse(respBuf, resp.length, txId)
                }.getOrNull()
                if (endpoint != null) return endpoint
            }
            return null
        } finally {
            try { socket.soTimeout = prevTimeout } catch (_: Throwable) {}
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
        val rawHost = candidate.substring(0, idx).trim()
        val host = rawHost.removePrefix("[").removeSuffix("]")
        val port = candidate.substring(idx + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        if (!isNumericIpLiteral(host)) return null
        return host to port
    }

    private fun isNumericIpLiteral(host: String): Boolean {
        if (IPV4_REGEX.matches(host)) {
            val parts = host.split('.')
            return parts.all { (it.toIntOrNull() ?: -1) in 0..255 }
        }
        // Allow numeric IPv6 literals (hex digits and colons only, no DNS hostnames)
        return host.contains(':') && host.length in 2..45 && host.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' }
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
        require(trimmed.length <= MAX_INVITE_TOKEN_CHARS) { "Invite token exceeds maximum size" }
        if (trimmed.startsWith(TOKEN_PREFIX_V1)) {
            error("Legacy WebRTC CW1 token is no longer supported; both devices must use the updated app.")
        }
        require(trimmed.startsWith(TOKEN_PREFIX_V2)) { "Unrecognized invite token format" }
        val encoded = trimmed.removePrefix(TOKEN_PREFIX_V2)
        val json = JSONObject(Base64.getUrlDecoder().decode(encoded).toString(Charsets.UTF_8))
        val peerId = json.getString("p").trim()
        val type = json.getString("t").trim()
        val pubKey = json.getString("k").trim()
        val nonce = json.getString("n").trim()
        require(peerId.isNotEmpty() && peerId.length <= 128) { "Invalid peerId in invite token" }
        require(nonce.isNotEmpty() && nonce.length <= 64) { "Invalid nonce in invite token" }
        val udpArr = json.optJSONArray("u") ?: JSONArray()
        val tcpArr = json.optJSONArray("tcp") ?: JSONArray()
        val udpCandidates = (0 until minOf(udpArr.length(), MAX_DIRECT_CANDIDATES))
            .map { udpArr.getString(it).trim() }
            .filter { parseHostPort(it) != null }
        val tcpCandidates = (0 until minOf(tcpArr.length(), MAX_DIRECT_CANDIDATES))
            .map { tcpArr.getString(it).trim() }
            .filter { parseHostPort(it) != null }
        return InvitePayload(
            peerId = peerId,
            type = type,
            publicKeyEncoded = pubKey,
            udpCandidates = udpCandidates,
            tcpCandidates = tcpCandidates,
            nonce = nonce
        )
    }
}
