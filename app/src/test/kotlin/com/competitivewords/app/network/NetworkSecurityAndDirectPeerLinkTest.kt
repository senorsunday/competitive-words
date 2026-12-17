package com.competitivewords.app.network

import com.competitivewords.app.AppTestFixtures
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.toHex
import com.competitivewords.core.protocol.PeerMessage
import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class NetworkSecurityAndDirectPeerLinkTest {

    // -------------------------------------------------------------------------
    // 1. LocalWebHostServer DNS-rebinding, CSRF, Header Auth, and PIN Lockout
    // -------------------------------------------------------------------------

    @Test
    fun localWebHostServer_hostHeaderAndSameOriginHelpersValidateStrictly() {
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("127.0.0.1:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("localhost:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("[::1]:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("192.168.1.42:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("10.0.0.5:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("172.16.4.8:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("[fd12::1]:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("[fe80::1]:8787"))
        assertTrue(LocalWebHostServer.isAllowedLocalHostHeader("android-phone.local:8787"))

        assertFalse(LocalWebHostServer.isAllowedLocalHostHeader(""))
        assertFalse(LocalWebHostServer.isAllowedLocalHostHeader("evil.example.com:8787"))
        assertFalse(LocalWebHostServer.isAllowedLocalHostHeader("8.8.8.8:8787"))
        assertFalse(LocalWebHostServer.isAllowedLocalHostHeader("127.0.0.1:99999"))
        assertFalse(LocalWebHostServer.isAllowedLocalHostHeader("127.0.0.1:0"))
        assertFalse(LocalWebHostServer.isAllowedLocalHostHeader("::1:8787"))
        assertFalse(LocalWebHostServer.isAllowedLocalHostHeader("bad host.local:8787"))

        assertTrue(LocalWebHostServer.isSameOriginAsHost("http://127.0.0.1:8787", "127.0.0.1:8787"))
        assertTrue(LocalWebHostServer.isSameOriginAsHost("https://192.168.1.5", "192.168.1.5:443"))
        assertTrue(LocalWebHostServer.isSameOriginAsHost("http://localhost", "localhost:80"))
        assertFalse(LocalWebHostServer.isSameOriginAsHost("http://127.0.0.1:9999", "127.0.0.1:8787"))
        assertFalse(LocalWebHostServer.isSameOriginAsHost("http://192.168.1.9:8787", "127.0.0.1:8787"))
        assertFalse(LocalWebHostServer.isSameOriginAsHost("file:///etc/passwd", "127.0.0.1:8787"))
        assertFalse(LocalWebHostServer.isSameOriginAsHost("javascript:alert(1)", "127.0.0.1:8787"))
    }

    private fun rawHttpExchange(port: Int, rawRequest: String): Pair<Int, String> {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5_000
            sock.getOutputStream().write(rawRequest.toByteArray(StandardCharsets.UTF_8))
            sock.getOutputStream().flush()
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
            val statusLine = reader.readLine().orEmpty()
            val statusCode = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: -1
            val rest = reader.readText()
            return statusCode to rest
        }
    }

    @Test
    fun localWebHostServer_enforcesHostCsrfTokenHeaderAndPinRateLimit() {
        val bridge = AppTestFixtures.StubWebHostBridge(
            joinPin = "4242",
            defaultToken = "tok-header-secret"
        )
        AppTestFixtures.withLocalWebHostServer(bridge) { _, port ->
            // 1. Disallowed Host header (DNS rebinding) -> 403
            val (badHostCode, badHostBody) = rawHttpExchange(
                port,
                "GET /api/state HTTP/1.1\r\nHost: evil.attacker.example\r\nConnection: close\r\n\r\n"
            )
            assertEquals(403, badHostCode)
            assertTrue(badHostBody.contains("Disallowed Host header"))

            // 2. Cross-site Sec-Fetch-Site -> 403
            val (crossSiteCode, crossSiteBody) = rawHttpExchange(
                port,
                "GET /api/state HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nSec-Fetch-Site: cross-site\r\nConnection: close\r\n\r\n"
            )
            assertEquals(403, crossSiteCode)
            assertTrue(crossSiteBody.contains("Cross-site API request rejected"))

            // 3. Mismatched Origin header -> 403
            val (badOriginCode, badOriginBody) = rawHttpExchange(
                port,
                "GET /api/state HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nOrigin: http://127.0.0.1:9999\r\nConnection: close\r\n\r\n"
            )
            assertEquals(403, badOriginCode)
            assertTrue(badOriginBody.contains("Cross-origin API request rejected"))

            // 4. Scheme mismatch (https Origin against http server) -> 403
            val (badSchemeCode, badSchemeBody) = rawHttpExchange(
                port,
                "GET /api/state HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nOrigin: https://127.0.0.1:$port\r\nConnection: close\r\n\r\n"
            )
            assertEquals(403, badSchemeCode)
            assertTrue(badSchemeBody.contains("Cross-origin API request rejected"))

            // 5. X-CW-Token header auth accepted without query token on /api/state
            val (authCode, authBody) = rawHttpExchange(
                port,
                "GET /api/state HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nOrigin: http://127.0.0.1:$port\r\nX-CW-Token: tok-header-secret\r\nConnection: close\r\n\r\n"
            )
            assertEquals(200, authCode)
            assertTrue(authBody.contains("\"lobby\""))

            // 6. PIN brute-force rate limit -> 429 Too Many Requests after repeated failures
            var saw429 = false
            for (attempt in 1..20) {
                val (code, body) = AppTestFixtures.httpPost(
                    "http://127.0.0.1:$port/api/join",
                    """{"name":"Brute$attempt","pin":"0000"}"""
                )
                if (code == 429) {
                    assertTrue(body.contains("Too many failed PIN attempts"))
                    saw429 = true
                    break
                }
                assertEquals(403, code)
            }
            assertTrue("Expected 429 lockout after repeated wrong PIN attempts", saw429)
        }
    }

    // -------------------------------------------------------------------------
    // 2. DirectPeerLink End-to-End Localhost Handshake & Token Validation
    // -------------------------------------------------------------------------

    @Test
    fun directPeerLink_offerAnswerHandshakeAndEncryptedMessageExchange() {
        val kpA = PeerChannelCrypto.generateEphemeralKeyPair()
        val kpB = PeerChannelCrypto.generateEphemeralKeyPair()

        val peerAConnected = CountDownLatch(1)
        val peerBConnected = CountDownLatch(1)
        val msgToA = CountDownLatch(1)
        val msgToB = CountDownLatch(1)
        val receivedByA = CopyOnWriteArrayList<Pair<String, PeerMessage>>()
        val receivedByB = CopyOnWriteArrayList<Pair<String, PeerMessage>>()

        val linkA = DirectPeerLink(
            localPeerId = "peer-direct-a",
            localKeyPair = kpA,
            stunUrls = emptyList(),
            onPeerConnected = { if (it == "peer-direct-b") peerAConnected.countDown() },
            onPeerDisconnected = {},
            onMessage = { from, msg ->
                receivedByA.add(from to msg)
                msgToA.countDown()
            }
        )
        val linkB = DirectPeerLink(
            localPeerId = "peer-direct-b",
            localKeyPair = kpB,
            stunUrls = emptyList(),
            onPeerConnected = { if (it == "peer-direct-a") peerBConnected.countDown() },
            onPeerDisconnected = {},
            onMessage = { from, msg ->
                receivedByB.add(from to msg)
                msgToB.countDown()
            }
        )

        try {
            val offerRef = AtomicReference<String>()
            val offerReady = CountDownLatch(1)
            linkA.createOfferToken("placeholder-b") { token ->
                offerRef.set(token)
                offerReady.countDown()
            }
            assertTrue("Offer token ready", offerReady.await(5, TimeUnit.SECONDS))
            val offerToken = offerRef.get()
            assertTrue(offerToken.startsWith("CW2:"))

            // Wrong token type rejected synchronously
            var offerRejected = false
            try {
                linkA.completeHandshake("placeholder-b", offerToken)
            } catch (_: IllegalArgumentException) {
                offerRejected = true
            }
            assertTrue("completeHandshake must reject an offer token", offerRejected)

            val answerRef = AtomicReference<String>()
            val remoteIdRef = AtomicReference<String>()
            val answerReady = CountDownLatch(1)
            linkB.acceptOfferAndCreateAnswerToken(offerToken) { answer, remotePeerId ->
                answerRef.set(answer)
                remoteIdRef.set(remotePeerId)
                answerReady.countDown()
            }
            assertTrue("Answer token ready", answerReady.await(5, TimeUnit.SECONDS))
            assertEquals("peer-direct-a", remoteIdRef.get())

            // Wrong token type passed to acceptOfferAndCreateAnswerToken rejected synchronously
            var answerRejected = false
            try {
                linkA.acceptOfferAndCreateAnswerToken(answerRef.get()) { _, _ -> }
            } catch (_: IllegalArgumentException) {
                answerRejected = true
            }
            assertTrue("acceptOfferAndCreateAnswerToken must reject an answer token", answerRejected)

            linkA.completeHandshake("placeholder-b", answerRef.get())
            assertTrue("Peer A connected to B", peerAConnected.await(8, TimeUnit.SECONDS))
            assertTrue("Peer B connected to A", peerBConnected.await(8, TimeUnit.SECONDS))
            assertTrue("peer-direct-b" in linkA.connectedPeerIds())
            assertTrue("peer-direct-a" in linkB.connectedPeerIds())

            val helloFromA = PeerMessage.LobbyHello(peerId = "peer-direct-a", displayName = "Alice", lexiconChecksums = emptyMap())
            val helloFromB = PeerMessage.LobbyHello(peerId = "peer-direct-b", displayName = "Bob", lexiconChecksums = emptyMap())
            assertTrue(linkA.sendToPeer("peer-direct-b", WireCodec.encode(helloFromA)))
            assertTrue(linkB.sendToPeer("peer-direct-a", WireCodec.encode(helloFromB)))

            assertTrue("B received A's message", msgToB.await(5, TimeUnit.SECONDS))
            assertTrue("A received B's message", msgToA.await(5, TimeUnit.SECONDS))
            assertEquals("peer-direct-a", receivedByB.first().first)
            assertEquals("Alice", (receivedByB.first().second as PeerMessage.LobbyHello).displayName)
            assertEquals("peer-direct-b", receivedByA.first().first)
            assertEquals("Bob", (receivedByA.first().second as PeerMessage.LobbyHello).displayName)
        } finally {
            linkA.closeAll()
            linkB.closeAll()
        }
    }

    @Test
    fun directPeerLink_parseStunUrlAndTokenDecodeValidation() {
        assertEquals("stun.l.google.com" to 19302, DirectPeerLink.parseStunUrl("stun:stun.l.google.com:19302"))
        assertEquals("stun.example.org" to 3478, DirectPeerLink.parseStunUrl("stun:stun.example.org"))
        assertNull(DirectPeerLink.parseStunUrl("stuns:stun.example.org:5349"))
        assertNull(DirectPeerLink.parseStunUrl("http://stun.example.org:3478"))
        assertNull(DirectPeerLink.parseStunUrl("stun:user@host:3478"))
        assertNull(DirectPeerLink.parseStunUrl("stun:host:99999"))
        assertNull(DirectPeerLink.parseStunUrl("stun::3478"))

        val kp = PeerChannelCrypto.generateEphemeralKeyPair()
        val link = DirectPeerLink("p1", kp, emptyList(), {}, {}, { _, _ -> })
        try {
            val payload = DirectPeerLink.InvitePayload(
                peerId = "p1",
                type = "offer",
                publicKeyEncoded = PeerChannelCrypto.encodePublicKey(kp),
                udpCandidates = listOf("127.0.0.1:5000"),
                tcpCandidates = listOf("127.0.0.1:5001"),
                nonce = "abcdef123456"
            )
            val token = link.encodeToken(payload)
            val decoded = link.decodeToken(token)
            assertEquals(payload, decoded)

            var threw = false
            try {
                link.decodeToken("CW2:" + "A".repeat(10_000))
            } catch (_: Exception) {
                threw = true
            }
            assertTrue("Oversized token must be rejected", threw)
        } finally {
            link.closeAll()
        }
    }

    // -------------------------------------------------------------------------
    // 3. NearbyConnectionsTransport Cryptographic Auth Helpers
    // -------------------------------------------------------------------------

    @Test
    fun nearbyConnectionsTransport_ed25519AuthDigitsSigningAndVerification() {
        val kp = Ed25519.generateKeyPair()
        val peerIdHex = kp.publicKey.toHex()
        val privHex = kp.privateSeed.toHex()
        val authDigits = "74921"

        val signPayload = NearbyConnectionsTransport.buildAuthSignPayload(peerIdHex, authDigits)
        assertTrue(String(signPayload, StandardCharsets.UTF_8).contains(NearbyConnectionsTransport.SERVICE_ID))

        val sigHex = NearbyConnectionsTransport.signAuthDigits(privHex, peerIdHex, authDigits)
        assertNotNull(sigHex)
        assertTrue(NearbyConnectionsTransport.verifyAuthDigits(peerIdHex, authDigits, sigHex!!))

        // Tampered auth digits, signature, or peer ID must fail verification
        assertFalse(NearbyConnectionsTransport.verifyAuthDigits(peerIdHex, "00000", sigHex))
        val otherKp = Ed25519.generateKeyPair()
        assertFalse(NearbyConnectionsTransport.verifyAuthDigits(otherKp.publicKey.toHex(), authDigits, sigHex))
        val flippedSig = (if (sigHex.startsWith("0")) "1" else "0") + sigHex.drop(1)
        assertFalse(NearbyConnectionsTransport.verifyAuthDigits(peerIdHex, authDigits, flippedSig))
        assertFalse(NearbyConnectionsTransport.verifyAuthDigits("not-ed25519", authDigits, sigHex))
        assertNull(NearbyConnectionsTransport.signAuthDigits("deadbeef", peerIdHex, authDigits))
    }
}
