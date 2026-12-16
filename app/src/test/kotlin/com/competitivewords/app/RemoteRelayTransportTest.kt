package com.competitivewords.app

import com.competitivewords.app.network.DirectPeerLink
import com.competitivewords.app.network.NetworkSettings
import com.competitivewords.app.network.PeerChannelCrypto
import com.competitivewords.app.network.RemoteRelayTransport
import com.competitivewords.core.protocol.PeerMessage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class RemoteRelayTransportTest {

    @Test
    fun peerChannelCryptoDerivesSymmetricKeyAndRejectsTampering() {
        val kpA = PeerChannelCrypto.generateEphemeralKeyPair()
        val kpB = PeerChannelCrypto.generateEphemeralKeyPair()

        val keyA = PeerChannelCrypto.deriveSharedAesKey(
            kpA.private,
            PeerChannelCrypto.encodePublicKey(kpB),
            "peer-alpha",
            "peer-beta"
        )
        val keyB = PeerChannelCrypto.deriveSharedAesKey(
            kpB.private,
            PeerChannelCrypto.encodePublicKey(kpA),
            "peer-beta",
            "peer-alpha"
        )
        assertArrayEquals(keyA.encoded, keyB.encoded)

        val aad = "TEST-AAD".toByteArray(Charsets.UTF_8)
        val plaintext = "Secret Mental Poker key share".toByteArray(Charsets.UTF_8)
        val ciphertext = PeerChannelCrypto.encrypt(keyA, plaintext, aad)
        assertArrayEquals(plaintext, PeerChannelCrypto.decrypt(keyB, ciphertext, aad))

        // Tampering with ciphertext must fail GCM verification
        val tampered = ciphertext.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        try {
            PeerChannelCrypto.decrypt(keyB, tampered, aad)
            fail("Expected AEAD failure for tampered ciphertext")
        } catch (_: Exception) {
            // Expected
        }

        // Wrong AAD must also fail verification
        try {
            PeerChannelCrypto.decrypt(keyB, ciphertext, "WRONG-AAD".toByteArray(Charsets.UTF_8))
            fail("Expected AEAD failure for mismatched AAD")
        } catch (_: Exception) {
            // Expected
        }
    }

    @Test
    fun directPeerLinkParsesStunXorMappedAddressAndRejectsLegacyCw1Tokens() {
        val link = DirectPeerLink(
            localPeerId = "peer-a",
            localKeyPair = PeerChannelCrypto.generateEphemeralKeyPair(),
            stunUrls = emptyList(),
            onPeerConnected = {},
            onPeerDisconnected = {},
            onMessage = { _, _ -> }
        )
        try {
            // Build synthetic RFC 5389 Binding Success response with XOR-MAPPED-ADDRESS = 203.0.113.42:54321
            val txId = ByteArray(12) { (it + 1).toByte() }
            val magic = 0x2112A442
            val xPort = 54321 xor (magic ushr 16)
            val ip = intArrayOf(203, 0, 113, 42)
            val resp = ByteArray(32)
            resp[0] = 0x01; resp[1] = 0x01 // Binding Success
            resp[2] = 0x00; resp[3] = 0x0C // attr length = 12 bytes
            resp[4] = 0x21; resp[5] = 0x12; resp[6] = 0xA4.toByte(); resp[7] = 0x42
            System.arraycopy(txId, 0, resp, 8, 12)
            // Attribute 0x0020 (XOR-MAPPED-ADDRESS), length 8
            resp[20] = 0x00; resp[21] = 0x20
            resp[22] = 0x00; resp[23] = 0x08
            resp[24] = 0x00; resp[25] = 0x01 // IPv4
            resp[26] = ((xPort ushr 8) and 0xFF).toByte()
            resp[27] = (xPort and 0xFF).toByte()
            for (i in 0 until 4) {
                val cookieByte = (magic ushr (24 - i * 8)) and 0xFF
                resp[28 + i] = (ip[i] xor cookieByte).toByte()
            }

            assertEquals("203.0.113.42:54321", link.parseStunBindingResponse(resp, resp.size, txId))

            try {
                link.decodeToken("CW1:eyJwIjoiMSIsInQiOiJvZmZlciIsInMiOiJ2PTAifQ==")
                fail("Legacy CW1 WebRTC SDP token should be rejected with a clear message")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains("CW1"))
            }
        } finally {
            link.closeAll()
        }
    }

    @Test
    fun zeroServerManualInviteHandshakeDeliversEncryptedPeerMessages() {
        val noStun = NetworkSettings(signalingServerUrl = "", stunUrls = emptyList())
        val host = RemoteRelayTransport("peer-host", noStun)
        val guest = RemoteRelayTransport("peer-guest", noStun)

        val hostConnected = CountDownLatch(1)
        val guestConnected = CountDownLatch(1)
        val hostReceived = AtomicReference<PeerMessage?>()
        val guestReceived = AtomicReference<PeerMessage?>()
        val hostMsgLatch = CountDownLatch(1)
        val guestMsgLatch = CountDownLatch(1)

        host.setConnectionListener { id, connected ->
            if (id == "peer-guest" && connected) hostConnected.countDown()
        }
        guest.setConnectionListener { id, connected ->
            if (id == "peer-host" && connected) guestConnected.countDown()
        }
        host.setMessageListener { _, msg ->
            hostReceived.set(msg)
            hostMsgLatch.countDown()
        }
        guest.setMessageListener { _, msg ->
            guestReceived.set(msg)
            guestMsgLatch.countDown()
        }

        try {
            val offerTokenRef = AtomicReference<String>()
            val offerLatch = CountDownLatch(1)
            host.createZeroServerOfferToken("guest-1") { token ->
                offerTokenRef.set(token)
                offerLatch.countDown()
            }
            assertTrue("Offer token timed out", offerLatch.await(10, TimeUnit.SECONDS))
            val offerToken = offerTokenRef.get()
            assertTrue(offerToken.startsWith("CW2:"))

            val answerTokenRef = AtomicReference<String>()
            val answerLatch = CountDownLatch(1)
            guest.acceptZeroServerOfferAndCreateAnswerToken(offerToken) { ans, remoteId ->
                assertEquals("peer-host", remoteId)
                answerTokenRef.set(ans)
                answerLatch.countDown()
            }
            assertTrue("Answer token timed out", answerLatch.await(10, TimeUnit.SECONDS))

            host.completeZeroServerHandshake("guest-1", answerTokenRef.get())

            assertTrue("Host did not connect", hostConnected.await(10, TimeUnit.SECONDS))
            assertTrue("Guest did not connect", guestConnected.await(10, TimeUnit.SECONDS))

            val helloFromHost = PeerMessage.LobbyHello("peer-host", "Alice", mapOf("en" to "abc123"))
            val helloFromGuest = PeerMessage.LobbyHello("peer-guest", "Bob", mapOf("en" to "abc123"))
            host.sendToPeer("peer-guest", helloFromHost)
            guest.sendToPeer("peer-host", helloFromGuest)

            assertTrue("Guest did not receive host message", guestMsgLatch.await(10, TimeUnit.SECONDS))
            assertTrue("Host did not receive guest message", hostMsgLatch.await(10, TimeUnit.SECONDS))
            assertEquals(helloFromHost, guestReceived.get())
            assertEquals(helloFromGuest, hostReceived.get())
        } finally {
            host.closeAll()
            guest.closeAll()
        }
    }

    @Test
    fun relayTransportModernProtocolEncryptsAndChunksLargeMessages() {
        runRelayRoundTripTest(advertiseRelayCapability = true, expectedWireType = "relay")
    }

    @Test
    fun relayTransportLegacySignalingServerFallbackWorksEndToEnd() {
        runRelayRoundTripTest(advertiseRelayCapability = false, expectedWireType = "ice")
    }

    private fun runRelayRoundTripTest(advertiseRelayCapability: Boolean, expectedWireType: String) {
        val server = InProcessRelayWsServer(advertiseRelayCapability)
        server.start()

        val settings = NetworkSettings(signalingServerUrl = "ws://127.0.0.1:${server.port}/ws", stunUrls = emptyList())
        val host = RemoteRelayTransport("peer-host", settings)
        val guest = RemoteRelayTransport("peer-guest", settings)

        val hostConnected = CountDownLatch(1)
        val guestConnected = CountDownLatch(1)
        val hostDisconnected = CountDownLatch(1)
        val guestMsgs = Collections.synchronizedList(mutableListOf<PeerMessage>())
        val hostMsgs = Collections.synchronizedList(mutableListOf<PeerMessage>())
        val guestGotTwo = CountDownLatch(2)
        val hostGotOne = CountDownLatch(1)

        host.setConnectionListener { id, connected ->
            if (id == "peer-guest") {
                if (connected) hostConnected.countDown() else hostDisconnected.countDown()
            }
        }
        guest.setConnectionListener { id, connected ->
            if (id == "peer-host" && connected) guestConnected.countDown()
        }
        guest.setMessageListener { _, msg ->
            guestMsgs.add(msg)
            guestGotTwo.countDown()
        }
        host.setMessageListener { _, msg ->
            hostMsgs.add(msg)
            hostGotOne.countDown()
        }

        try {
            val roomCodeRef = AtomicReference<String>()
            val createdLatch = CountDownLatch(1)
            host.createRoomViaSignaling(
                onRoomCreated = { code ->
                    roomCodeRef.set(code)
                    createdLatch.countDown()
                },
                onError = { err -> fail("Host error: $err") }
            )
            assertTrue("Room create timed out", createdLatch.await(10, TimeUnit.SECONDS))
            val roomCode = roomCodeRef.get()
            assertEquals(6, roomCode.length)

            val joinedLatch = CountDownLatch(1)
            guest.joinRoomViaSignaling(
                roomCode = roomCode,
                onJoined = { code, _ ->
                    assertEquals(roomCode, code)
                    joinedLatch.countDown()
                },
                onError = { err -> fail("Guest error: $err") }
            )
            assertTrue("Room join timed out", joinedLatch.await(10, TimeUnit.SECONDS))
            assertTrue("Host E2E connect timed out", hostConnected.await(10, TimeUnit.SECONDS))
            assertTrue("Guest E2E connect timed out", guestConnected.await(10, TimeUnit.SECONDS))

            // 1. Standard LobbyHello message
            val hello = PeerMessage.LobbyHello("peer-host", "SECRET_HOST_DISPLAY_NAME", mapOf("en" to "sha-test"))
            host.sendToPeer("peer-guest", hello)

            // 2. Large >32 KB Mental Poker deck message that requires transparent multi-chunking
            val bigDeck = List(120) { idx -> "a".repeat(320) + idx.toString().padStart(4, '0') }
            val bigShuffle = PeerMessage.ShuffleDeckStep("match-99", 1, bigDeck)
            host.broadcast(bigShuffle)

            // 3. Guest -> Host reply
            val reply = PeerMessage.LobbyHello("peer-guest", "Bob", mapOf("en" to "sha-test"))
            guest.sendToPeer("peer-host", reply)

            assertTrue("Guest did not receive both messages", guestGotTwo.await(10, TimeUnit.SECONDS))
            assertTrue("Host did not receive reply", hostGotOne.await(10, TimeUnit.SECONDS))
            assertTrue(guestMsgs.contains(hello))
            assertTrue(guestMsgs.contains(bigShuffle))
            assertEquals(listOf(reply), hostMsgs)

            // Verify wire protocol type and E2E confidentiality: server must NEVER see plaintext strings!
            val observedFrames = server.observedRelayEnvelopes.toList()
            assertTrue("Expected relayed frames", observedFrames.isNotEmpty())
            assertTrue(observedFrames.all { it.getString("type") == expectedWireType })
            // Check every inbound frame as received, before the fixture rewrites or filters it.
            val allServerTraffic = server.rawInboundText.joinToString("\n")
            assertFalse("Relay server must not see plaintext display name", allServerTraffic.contains("SECRET_HOST_DISPLAY_NAME"))
            assertFalse("Relay server must not see plaintext deck hex", allServerTraffic.contains("a".repeat(64)))

            // The large deck must actually be split: group data chunks by sender and message ID.
            val dataChunksByMessage = observedFrames
                .mapNotNull { env ->
                    val payload = env.optJSONObject("payload") ?: return@mapNotNull null
                    if (payload.optString("k") != "d") return@mapNotNull null
                    Triple(env.getString("peerId") + ":" + payload.getInt("id"), payload.getInt("i"), payload.getInt("n"))
                }
                .groupBy { it.first }
            val multiChunk = dataChunksByMessage.values.filter { chunks -> chunks.first().third > 1 }
            assertEquals("Exactly the large deck should need several chunks", 1, multiChunk.size)
            val deckChunks = multiChunk.single()
            val expectedCount = deckChunks.first().third
            assertTrue("Deck should use more than one chunk", expectedCount >= 2)
            assertEquals((0 until expectedCount).toSet(), deckChunks.map { it.second }.toSet())
            assertTrue(deckChunks.all { it.third == expectedCount })

            // Closing guest triggers peer_left notification at host
            guest.closeAll()
            assertTrue("Host did not receive peer_left disconnect", hostDisconnected.await(10, TimeUnit.SECONDS))
        } finally {
            host.closeAll()
            guest.closeAll()
            server.stop()
        }
    }

    /**
     * Minimal RFC 6455 WebSocket signaling/relay test server mirroring `signaling-server/server.go`.
     */
    private class InProcessRelayWsServer(private val advertiseRelayCapability: Boolean) {
        private val serverSocket = ServerSocket(0)
        private val pool = Executors.newCachedThreadPool()
        private val rooms = ConcurrentHashMap<String, ConcurrentHashMap<String, WsClient>>()
        val observedRelayEnvelopes = Collections.synchronizedList(mutableListOf<JSONObject>())
        /** Every inbound text frame, captured before dispatch so unrecognized frames are inspected too. */
        val rawInboundText = Collections.synchronizedList(mutableListOf<String>())
        /** Accepted sockets, tracked from accept() so stop() also closes ones that never joined a room. */
        private val acceptedSockets = ConcurrentHashMap.newKeySet<Socket>()
        @Volatile private var stopping = false

        val port: Int get() = serverSocket.localPort

        private class WsClient(val socket: Socket, val out: BufferedOutputStream) {
            @Synchronized
            fun sendText(text: String) {
                val payload = text.toByteArray(Charsets.UTF_8)
                out.write(0x81) // FIN + text frame
                when {
                    payload.size < 126 -> out.write(payload.size)
                    payload.size <= 65535 -> {
                        out.write(126)
                        out.write((payload.size ushr 8) and 0xFF)
                        out.write(payload.size and 0xFF)
                    }
                    else -> error("Frame too large")
                }
                out.write(payload)
                out.flush()
            }
        }

        fun start() {
            pool.execute {
                while (!serverSocket.isClosed) {
                    val sock = runCatching { serverSocket.accept() }.getOrNull() ?: break
                    acceptedSockets.add(sock)
                    if (stopping) {
                        acceptedSockets.remove(sock)
                        try { sock.close() } catch (_: Throwable) {}
                        break
                    }
                    pool.execute { handleClient(sock) }
                }
            }
        }

        fun stop() {
            stopping = true
            try { serverSocket.close() } catch (_: Throwable) {}
            acceptedSockets.forEach { try { it.close() } catch (_: Throwable) {} }
            acceptedSockets.clear()
            rooms.values.forEach { rm -> rm.values.forEach { try { it.socket.close() } catch (_: Throwable) {} } }
            rooms.clear()
            try { pool.shutdownNow() } catch (_: Throwable) {}
        }

        private fun handleClient(socket: Socket) {
            var roomCode: String? = null
            var peerId: String? = null
            try {
                val input = BufferedInputStream(socket.getInputStream())
                val out = BufferedOutputStream(socket.getOutputStream())
                val headers = readHttpHeaders(input)
                val wsKey = headers["sec-websocket-key"] ?: return
                val accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((wsKey.trim() + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.UTF_8))
                )
                val handshake = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
                out.write(handshake.toByteArray(Charsets.US_ASCII))
                out.flush()

                val client = WsClient(socket, out)
                val dis = DataInputStream(input)
                while (!socket.isClosed) {
                    val text = readWsTextFrame(dis) ?: break
                    rawInboundText.add(text)
                    val env = JSONObject(text)
                    when (val type = env.getString("type")) {
                        "create_room" -> {
                            val pid = env.getString("peerId")
                            val code = "TST234"
                            val rm = rooms.computeIfAbsent(code) { ConcurrentHashMap() }
                            rm[pid] = client
                            roomCode = code
                            peerId = pid
                            client.sendText(JSONObject().apply {
                                put("type", "room_created")
                                put("room", code)
                                put("peerId", pid)
                                put("peers", JSONArray(listOf(pid)))
                                if (advertiseRelayCapability) put("capabilities", JSONArray(listOf("relay")))
                            }.toString())
                        }
                        "join_room" -> {
                            val code = env.getString("room")
                            val pid = env.getString("peerId")
                            val rm = rooms[code] ?: continue
                            val others = rm.entries.filter { it.key != pid }.map { it.value }
                            rm[pid] = client
                            roomCode = code
                            peerId = pid
                            client.sendText(JSONObject().apply {
                                put("type", "room_joined")
                                put("room", code)
                                put("peerId", pid)
                                put("peers", JSONArray(rm.keys.toList()))
                                if (advertiseRelayCapability) put("capabilities", JSONArray(listOf("relay")))
                            }.toString())
                            val joinedNotice = JSONObject().apply {
                                put("type", "peer_joined")
                                put("room", code)
                                put("peerId", pid)
                            }.toString()
                            others.forEach { it.sendText(joinedNotice) }
                        }
                        "relay", "offer", "answer", "ice" -> {
                            if (type == "relay" && !advertiseRelayCapability) {
                                client.sendText(JSONObject().put("type", "error").put("error", "unknown message type").toString())
                                continue
                            }
                            val code = roomCode ?: continue
                            val pid = peerId ?: continue
                            val rm = rooms[code] ?: continue
                            val outEnv = JSONObject(env.toString()).apply {
                                put("room", code)
                                put("peerId", pid)
                            }
                            observedRelayEnvelopes.add(outEnv)
                            val target = outEnv.optString("target")
                            if (target.isNotEmpty()) {
                                rm[target]?.sendText(outEnv.toString())
                            } else {
                                rm.forEach { (id, c) -> if (id != pid) c.sendText(outEnv.toString()) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Socket closed
            } finally {
                val code = roomCode
                val pid = peerId
                if (code != null && pid != null) {
                    val rm = rooms[code]
                    rm?.remove(pid)
                    val left = JSONObject().apply {
                        put("type", "peer_left")
                        put("room", code)
                        put("peerId", pid)
                    }.toString()
                    rm?.values?.forEach { try { it.sendText(left) } catch (_: Throwable) {} }
                }
                try { socket.close() } catch (_: Throwable) {}
                acceptedSockets.remove(socket)
            }
        }

        private fun readHttpHeaders(input: BufferedInputStream): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            val lineBuf = ByteArrayOutputStream()
            var firstLine = true
            while (true) {
                val b = input.read()
                if (b == -1) break
                if (b == '\n'.code) {
                    val line = lineBuf.toString(Charsets.US_ASCII.name()).trimEnd('\r')
                    lineBuf.reset()
                    if (line.isEmpty()) break
                    if (!firstLine) {
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            map[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                        }
                    }
                    firstLine = false
                } else {
                    lineBuf.write(b)
                }
            }
            return map
        }

        private fun readWsTextFrame(dis: DataInputStream): String? {
            while (true) {
                val b0 = dis.read()
                if (b0 == -1) return null
                val b1 = dis.read()
                if (b1 == -1) return null
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    len = dis.readUnsignedShort().toLong()
                } else if (len == 127L) {
                    len = dis.readLong()
                }
                val mask = ByteArray(4)
                if (masked) dis.readFully(mask)
                val payload = ByteArray(len.toInt())
                dis.readFully(payload)
                if (masked) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                    }
                }
                when (opcode) {
                    0x1 -> return payload.toString(Charsets.UTF_8)
                    0x8 -> return null
                    else -> continue
                }
            }
        }
    }
}
