package com.competitivewords.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.network.LanSocketTransport
import com.competitivewords.app.network.PeerChannelCrypto
import com.competitivewords.app.network.UsbDirectTransport
import com.competitivewords.app.network.WireCodec
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.ReliablePeerTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Android-context loopback integration tests for [LanSocketTransport] and [UsbDirectTransport].
 * Pure-JVM WireCodec, ReliablePeerTransport, TurnTransferCoordinator, and SharedBoardControls
 * tests live in [WireCodecAndControlsTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TransportAndWireCodecLoopbackTest {

    @Test
    fun lanSocketTransport_localhostTcpLoopback_deliversReliableTurnStateSync() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hostLan = LanSocketTransport(context, localPeerId = "host-peer", displayName = "Host")
        val guestLan = LanSocketTransport(context, localPeerId = "guest-peer", displayName = "Guest")

        val hostReliable = ReliablePeerTransport(
            delegate = hostLan,
            encodePayload = WireCodec::encode,
            decodePayload = WireCodec::decode,
            maxRetries = 3,
            initialRetryDelayMs = 150L
        )
        val guestReliable = ReliablePeerTransport(
            delegate = guestLan,
            encodePayload = WireCodec::encode,
            decodePayload = WireCodec::decode,
            maxRetries = 3,
            initialRetryDelayMs = 150L
        )

        val portRef = AtomicInteger(0)
        val hostReady = CountDownLatch(1)
        val helloReceivedOnHost = CountDownLatch(1)
        val turnSyncReceivedOnGuest = CountDownLatch(1)
        val receivedOnGuest = AtomicReference<PeerMessage?>()

        hostReliable.setMessageListener { _, msg ->
            if (msg is PeerMessage.LobbyHello && msg.peerId == "guest-peer") {
                helloReceivedOnHost.countDown()
            }
        }
        guestReliable.setMessageListener { _, msg ->
            if (msg is PeerMessage.TurnStateSync) {
                receivedOnGuest.set(msg)
                turnSyncReceivedOnGuest.countDown()
            }
        }

        try {
            hostLan.startHosting(
                onStarted = { port ->
                    portRef.set(port)
                    hostReady.countDown()
                }
            )
            assertTrue("LAN host should bind an ephemeral localhost port", hostReady.await(10, TimeUnit.SECONDS))
            val port = portRef.get()
            assertTrue("Bound port must be > 0", port > 0)

            guestLan.connectToHost("127.0.0.1", port)
            val deadline = System.currentTimeMillis() + 10_000L
            while (guestLan.connectedPeerIds().isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(25L)
            }
            assertTrue("Guest should connect to localhost host socket", guestLan.connectedPeerIds().isNotEmpty())

            guestLan.broadcast(
                PeerMessage.LobbyHello(
                    peerId = "guest-peer",
                    displayName = "Guest",
                    lexiconChecksums = mapOf("en" to "abc123")
                )
            )
            assertTrue("Host should receive guest LobbyHello", helloReceivedOnHost.await(10, TimeUnit.SECONDS))

            val expectedSync = PeerMessage.TurnStateSync(
                matchId = "m-tcp-42",
                turnNumber = 12,
                encodedTurnCode = "CWT2:LOOPBACK_TEST_TURN"
            )
            hostReliable.sendToPeer("guest-peer", expectedSync)

            assertTrue("Guest should receive reliable TurnStateSync over localhost TCP", turnSyncReceivedOnGuest.await(10, TimeUnit.SECONDS))
            assertEquals(expectedSync, receivedOnGuest.get())
        } finally {
            hostReliable.shutdown()
            guestReliable.shutdown()
            hostLan.stopAll()
            guestLan.stopAll()
        }
    }

    @Test
    fun usbDirectTransport_stopClosesAHandshakeInProgressAndNeverReportsItConnected() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = Ed25519.createProfile("UsbHost")
        val hostUsb = UsbDirectTransport(
            context = context,
            localPeerId = host.publicKeyHex,
            displayName = "UsbHost",
            localPrivateKeyHex = host.privateKeyHex
        )
        val connected = AtomicInteger()
        hostUsb.setConnectionListener { _, isConnected -> if (isConnected) connected.incrementAndGet() }
        try {
            val port = hostUsb.startHost(port = 0, bindAddress = java.net.InetAddress.getLoopbackAddress())
            java.net.Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 5_000
                val dis = java.io.DataInputStream(sock.getInputStream())
                // Read the host's key exchange, then stop the host before answering it.
                dis.readFully(ByteArray(dis.readInt()))
                hostUsb.stop()
                val closed = try {
                    dis.read() == -1
                } catch (_: java.net.SocketException) {
                    true
                } catch (_: java.net.SocketTimeoutException) {
                    false
                }
                assertTrue("Stop must close a socket that is still handshaking", closed)
            }
            assertEquals(0, connected.get())
        } finally {
            hostUsb.stop()
        }
    }

    @Test
    fun usbDirectTransport_encryptedEd25519Loopback_authenticatesAndRejectsDowngrade() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hostProfile = Ed25519.createProfile("UsbHost")
        val guestProfile = Ed25519.createProfile("UsbGuest")
        val hostPubHex = hostProfile.publicKeyHex
        val hostPrivHex = hostProfile.privateKeyHex
        val guestPubHex = guestProfile.publicKeyHex
        val guestPrivHex = guestProfile.privateKeyHex

        val hostUsb = UsbDirectTransport(
            context = context,
            localPeerId = hostPubHex,
            displayName = "UsbHost",
            localPrivateKeyHex = hostPrivHex
        )
        val guestUsb = UsbDirectTransport(
            context = context,
            localPeerId = guestPubHex,
            displayName = "UsbGuest",
            localPrivateKeyHex = guestPrivHex
        )

        val receivedLatch = CountDownLatch(1)
        val receivedMsg = AtomicReference<PeerMessage?>()
        guestUsb.setMessageListener { _, msg ->
            if (msg is PeerMessage.FfaSnapshotSync) {
                receivedMsg.set(msg)
                receivedLatch.countDown()
            }
        }

        try {
            val port = hostUsb.startHost(port = 0, bindAddress = java.net.InetAddress.getLoopbackAddress())
            assertTrue("USB host should bind ephemeral localhost port", port > 0)

            val roguePubHex = Ed25519.createProfile("Rogue").publicKeyHex
            val hostReportedPeers = java.util.Collections.synchronizedList(mutableListOf<String>())
            hostUsb.setConnectionListener { id, connected -> if (connected) hostReportedPeers.add(id) }
            java.net.Socket("127.0.0.1", port).use { rogueSock ->
                rogueSock.soTimeout = 5_000
                val dis = java.io.DataInputStream(rogueSock.getInputStream())
                val dos = java.io.DataOutputStream(rogueSock.getOutputStream())
                val hostKxLen = dis.readInt()
                val hostKx = ByteArray(hostKxLen)
                dis.readFully(hostKx)
                val fakeKp = PeerChannelCrypto.generateEphemeralKeyPair()
                val fakeKx = org.json.JSONObject().apply {
                    put("v", 2)
                    put("peerId", roguePubHex)
                    put("pub", PeerChannelCrypto.encodePublicKey(fakeKp))
                }.toString().toByteArray(Charsets.UTF_8)
                dos.writeInt(fakeKx.size)
                dos.write(fakeKx)
                dos.flush()
                // Keep the socket open and wait (bounded by soTimeout) for the host to close it.
                val eof = try {
                    dis.read() == -1
                } catch (_: java.net.SocketTimeoutException) {
                    false
                } catch (_: java.io.IOException) {
                    true // connection reset by the host
                }
                assertTrue("Host must close an unsigned downgrade handshake", eof)
            }
            assertFalse(
                "Unsigned Ed25519 downgrade peer must never be reported as connected",
                hostReportedPeers.contains(roguePubHex)
            )
            assertFalse(hostUsb.connectedPeerIds().contains(roguePubHex))

            guestUsb.connectToHost("127.0.0.1", port)
            val deadline = System.currentTimeMillis() + 10_000L
            while ((!hostUsb.connectedPeerIds().contains(guestPubHex) || !guestUsb.connectedPeerIds().contains(hostPubHex)) &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(25L)
            }
            assertTrue("Host should authenticate Ed25519 USB guest", hostUsb.isPeerAuthenticated(guestPubHex))
            assertTrue("Guest should authenticate Ed25519 USB host", guestUsb.isPeerAuthenticated(hostPubHex))
            val hostSas = hostUsb.peerSafetyCode(guestPubHex)
            val guestSas = guestUsb.peerSafetyCode(hostPubHex)
            val sasFormat = Regex("^\\d{3} \\d{3}$")
            assertTrue("Host SAS must be a six-digit code, was $hostSas", hostSas != null && sasFormat.matches(hostSas))
            assertTrue("Guest SAS must be a six-digit code, was $guestSas", guestSas != null && sasFormat.matches(guestSas))
            assertEquals("Both peers should derive identical 6-digit SAS safety code", hostSas, guestSas)

            val expected = PeerMessage.FfaSnapshotSync("ffa-usb-1", 4, "{\"fmt\":\"cw_ffa_v1\"}")
            hostUsb.sendToPeer(guestPubHex, expected)
            assertTrue("Guest should decrypt encrypted USB message", receivedLatch.await(10, TimeUnit.SECONDS))
            assertEquals(expected, receivedMsg.get())
        } finally {
            hostUsb.stop()
            guestUsb.stop()
        }
    }
}
