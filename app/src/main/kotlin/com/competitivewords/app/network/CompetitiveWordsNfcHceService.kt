package com.competitivewords.app.network

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import java.nio.charset.StandardCharsets

/**
 * In-memory handoff store shared between the foreground UI and [CompetitiveWordsNfcHceService].
 * Holding the active `CWJ2:` join invite or `CWT3:` turn packet here lets two modern Android
 * devices tap back-to-back via Host Card Emulation (HCE) + ReaderMode without deprecated Android Beam.
 *
 * Payloads automatically expire after [DEFAULT_TTL_MS] so an abandoned tap cannot be silently
 * skimmed by a nearby NFC reader minutes later.
 */
object NfcHcePayloadStore {
    /** Custom Application ID (`F0` + ASCII `"CWORDS"` + `0x01`). */
    val AID_BYTES: ByteArray = byteArrayOf(
        0xF0.toByte(), 0x43, 0x57, 0x4F, 0x52, 0x44, 0x53, 0x01
    )

    const val DEFAULT_TTL_MS: Long = 120_000L
    const val MAX_HCE_PAYLOAD_BYTES: Int = 32 * 1024

    @Volatile
    // Monotonic and counts deep sleep: neither wall-clock changes nor the device sleeping may extend
    // the payload lifetime.
    internal var clockMs: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    @Volatile
    private var storedPayload: ByteArray = ByteArray(0)

    @Volatile
    private var expiresAtEpochMs: Long = 0L

    @Volatile
    var onTapServed: (() -> Unit)? = null

    val activePayload: ByteArray
        get() {
            val payload = storedPayload
            if (payload.isEmpty()) return ByteArray(0)
            if (clockMs() > expiresAtEpochMs) {
                clear()
                return ByteArray(0)
            }
            return payload
        }

    fun setPayloadText(
        text: String,
        ttlMs: Long = DEFAULT_TTL_MS,
        onServed: (() -> Unit)? = null
    ) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_HCE_PAYLOAD_BYTES) {
            "NFC HCE payload exceeds $MAX_HCE_PAYLOAD_BYTES byte limit"
        }
        storedPayload = bytes
        expiresAtEpochMs = clockMs() + ttlMs.coerceIn(1_000L, 10 * 60_000L)
        onTapServed = onServed
    }

    fun clear() {
        storedPayload = ByteArray(0)
        expiresAtEpochMs = 0L
        onTapServed = null
    }

    internal fun matchesSelectAidApdu(apdu: ByteArray): Boolean {
        if (apdu.size < 5 + AID_BYTES.size) return false
        if ((apdu[0].toInt() and 0xFF) != 0x00) return false
        if ((apdu[1].toInt() and 0xFF) != 0xA4) return false
        if (apdu[2] != 0x04.toByte()) return false
        val lc = apdu[4].toInt() and 0xFF
        if (lc != AID_BYTES.size) return false
        if (apdu.size < 5 + lc) return false
        for (i in AID_BYTES.indices) {
            if (apdu[5 + i] != AID_BYTES[i]) return false
        }
        return true
    }
}

/**
 * ISO-DEP Host Card Emulation (HCE) service for Competitive Words phone-to-phone NFC tap.
 *
 * Protocol:
 *  1. Reader sends `SELECT AID` (`00 A4 04 00 08 F043574F52445301 [00]`).
 *     - Rejects any SELECT APDU whose AID does not exactly match [NfcHcePayloadStore.AID_BYTES].
 *     - If no active (unexpired) payload is set, responds `6A 82` (File not found).
 *     - Otherwise responds with 2-byte big-endian payload length + `90 00`.
 *  2. Reader sends `READ CHUNK` (`00 B0 <offsetHi> <offsetLo> <maxLen>`).
 *     - Responds with slice `payload[offset until end]` + `90 00`.
 *     - Once the final byte is delivered, invokes [NfcHcePayloadStore.onTapServed].
 */
class CompetitiveWordsNfcHceService : HostApduService() {
    /** Payload captured by this tap's SELECT; every READ BINARY serves this exact array. */
    private var selectedPayload: ByteArray? = null
    /** Bytes served contiguously from offset 0 for [selectedPayload]. */
    private var servedUpTo = 0
    private var tapReported = false

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        val apdu = commandApdu ?: return SW_WRONG_LENGTH
        if (apdu.size < 4) return SW_WRONG_LENGTH

        val cla = apdu[0].toInt() and 0xFF
        val ins = apdu[1].toInt() and 0xFF

        // SELECT AID (00 A4 04 00 Lc AID...)
        if (cla == 0x00 && ins == 0xA4 && apdu[2] == 0x04.toByte()) {
            if (!NfcHcePayloadStore.matchesSelectAidApdu(apdu)) return SW_FILE_NOT_FOUND
            val payload = NfcHcePayloadStore.activePayload
            if (payload.isEmpty()) return SW_FILE_NOT_FOUND
            selectedPayload = payload
            servedUpTo = 0
            tapReported = false
            val len = payload.size.coerceAtMost(0xFFFF)
            return byteArrayOf(
                ((len ushr 8) and 0xFF).toByte(),
                (len and 0xFF).toByte(),
                0x90.toByte(),
                0x00.toByte()
            )
        }

        // READ BINARY CHUNK (00 B0 offsetHi offsetLo Le)
        if (cla == 0x00 && ins == 0xB0 && apdu.size >= 5) {
            // Bound to the SELECTed payload: if the active one was cleared or replaced since, the reader
            // must SELECT again rather than stitch chunks from two payloads together.
            val payload = selectedPayload ?: return SW_FILE_NOT_FOUND
            if (NfcHcePayloadStore.activePayload !== payload) {
                selectedPayload = null
                return SW_FILE_NOT_FOUND
            }
            val offset = ((apdu[2].toInt() and 0xFF) shl 8) or (apdu[3].toInt() and 0xFF)
            val reqLen = (apdu[4].toInt() and 0xFF).let { if (it == 0) 220 else it.coerceAtMost(240) }
            if (offset >= payload.size) return SW_WRONG_LENGTH
            val end = (offset + reqLen).coerceAtMost(payload.size)
            val sliceLen = end - offset
            val out = ByteArray(sliceLen + 2)
            payload.copyInto(out, 0, offset, end)
            out[sliceLen] = 0x90.toByte()
            out[sliceLen + 1] = 0x00.toByte()
            // Count only contiguous progress, and report the tap once the whole payload was served.
            if (offset <= servedUpTo) servedUpTo = maxOf(servedUpTo, end)
            if (servedUpTo >= payload.size && !tapReported) {
                tapReported = true
                NfcHcePayloadStore.onTapServed?.invoke()
            }
            return out
        }

        return SW_INS_NOT_SUPPORTED
    }

    override fun onDeactivated(reason: Int) {
        selectedPayload = null
        servedUpTo = 0
        tapReported = false
    }

    companion object {
        private val SW_FILE_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
        private val SW_WRONG_LENGTH = byteArrayOf(0x67.toByte(), 0x00.toByte())
        private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D.toByte(), 0x00.toByte())
    }
}
