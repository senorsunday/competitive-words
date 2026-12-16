package com.competitivewords.core

import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.ReliablePeerTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Retry paths of [ReliablePeerTransport] with a routed in-memory wire: a CRC failure is answered by
 * a NACK to the sender, which resends at once; a dropped packet is recovered by the retry timer.
 */
class ReliablePeerTransportRetryTest {

    private data class WireSend(val from: String, val to: String, val message: PeerMessage)

    /** Two raw transports joined by a wire; [tamper] can drop (null) or alter each A-to-B envelope. */
    private class Wire(val tamper: (attempt: Int, PeerMessage.ReliableEnvelope) -> PeerMessage.ReliableEnvelope?) {
        val log = CopyOnWriteArrayList<WireSend>()
        private var envelopeAttempts = 0
        val a = End("peer-a")
        val b = End("peer-b")

        inner class End(override val localPeerId: String) : PeerTransport {
            @Volatile var listener: ((String, PeerMessage) -> Unit)? = null
            override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
                log += WireSend(localPeerId, targetPeerId, message)
                val target = if (targetPeerId == a.localPeerId) a else if (targetPeerId == b.localPeerId) b else return
                var out: PeerMessage = message
                if (localPeerId == "peer-a" && message is PeerMessage.ReliableEnvelope) {
                    out = tamper(++envelopeAttempts, message) ?: return
                }
                target.listener?.invoke(localPeerId, out)
            }
            override fun broadcast(message: PeerMessage) =
                sendToPeer(if (localPeerId == "peer-a") "peer-b" else "peer-a", message)
            override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) { this.listener = listener }
            override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) = Unit
            override fun connectedPeerIds(): Set<String> = setOf(if (localPeerId == "peer-a") "peer-b" else "peer-a")
        }
    }

    private val enc: (PeerMessage) -> ByteArray = { msg ->
        val sync = msg as PeerMessage.TurnStateSync
        "${sync.matchId}|${sync.turnNumber}|${sync.encodedTurnCode}".toByteArray()
    }
    private val dec: (ByteArray) -> PeerMessage = { bytes ->
        val p = String(bytes).split("|", limit = 3)
        PeerMessage.TurnStateSync(p[0], p[1].toInt(), p[2])
    }

    @Test
    fun corruptCrcIsNackedToTheSenderWhichResendsBeforeAnyRetryTimer() {
        // The first envelope arrives with a bad checksum; later attempts are clean.
        val wire = Wire { attempt, env -> if (attempt == 1) env.copy(crc32Hex = "00000000") else env }
        val integrityErrors = CopyOnWriteArrayList<String>()
        val delivered = CopyOnWriteArrayList<PeerMessage>()
        // Retry timers far beyond the test: any resend here can only come from the NACK.
        val reliableA = ReliablePeerTransport(wire.a, enc, dec, maxRetries = 4, initialRetryDelayMs = 600_000L)
        val reliableB = ReliablePeerTransport(
            wire.b, enc, dec, maxRetries = 4, initialRetryDelayMs = 600_000L,
            onIntegrityError = { _, reason -> integrityErrors += reason }
        )
        try {
            reliableB.setMessageListener { _, msg -> delivered += msg }
            val payload = PeerMessage.TurnStateSync("m-retry", 3, "CWT2:RETRY_OK")
            reliableA.sendToPeer("peer-b", payload)

            assertEquals(listOf(payload), delivered)
            assertEquals(1, integrityErrors.size)
            val envelopes = wire.log.filter { it.message is PeerMessage.ReliableEnvelope }
            assertEquals("Original send plus one NACK-triggered resend", 2, envelopes.size)
            assertTrue(envelopes.all { it.from == "peer-a" && it.to == "peer-b" })
            val seq = (envelopes.first().message as PeerMessage.ReliableEnvelope).seqId
            assertEquals(seq, (envelopes.last().message as PeerMessage.ReliableEnvelope).seqId)
            val acks = wire.log.filter { it.message is PeerMessage.AckFrame }
            assertEquals(
                "NACK for the corrupt attempt, then ACK for the clean one, both to the sender",
                listOf(WireSend("peer-b", "peer-a", PeerMessage.AckFrame(seq, ok = false)), WireSend("peer-b", "peer-a", PeerMessage.AckFrame(seq, ok = true))),
                acks
            )
        } finally {
            reliableA.shutdown()
            reliableB.shutdown()
        }
    }

    @Test
    fun droppedPacketIsResentByTheTimerAndTheAckStopsFurtherRetries() {
        // The first envelope is lost; nothing NACKs it, so only the retry timer can resend.
        val wire = Wire { attempt, env -> if (attempt == 1) null else env }
        val delivered = CopyOnWriteArrayList<PeerMessage>()
        val reliableA = ReliablePeerTransport(wire.a, enc, dec, maxRetries = 4, initialRetryDelayMs = 40L)
        val reliableB = ReliablePeerTransport(wire.b, enc, dec, maxRetries = 4, initialRetryDelayMs = 40L)
        try {
            reliableB.setMessageListener { _, msg -> delivered += msg }
            val payload = PeerMessage.TurnStateSync("m-drop", 4, "CWT2:DROP_OK")
            reliableA.sendToPeer("peer-b", payload)
            val deadline = System.nanoTime() + 5_000_000_000L
            while (delivered.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(listOf(payload), delivered)
            // Every later retry slot (80, 160, 320, 640 ms) passes with no further send.
            Thread.sleep(1_400)
            val envelopes = wire.log.filter { it.message is PeerMessage.ReliableEnvelope }
            assertEquals("Lost send plus one timed resend", 2, envelopes.size)
            val seq = (envelopes.last().message as PeerMessage.ReliableEnvelope).seqId
            assertEquals(
                listOf(WireSend("peer-b", "peer-a", PeerMessage.AckFrame(seq, ok = true))),
                wire.log.filter { it.message is PeerMessage.AckFrame }
            )
        } finally {
            reliableA.shutdown()
            reliableB.shutdown()
        }
    }
}
