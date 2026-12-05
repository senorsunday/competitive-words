package com.competitivewords.app.network

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import java.nio.charset.StandardCharsets

/**
 * In-memory handoff store shared between the foreground UI and [CompetitiveWordsNfcHceService].
 * Holding the active `CWJ2:` join invite or `CWT2:` turn packet here lets two modern Android
 * devices tap back-to-back via Host Card Emulation (HCE) + ReaderMode without deprecated Android Beam.
 */
object NfcHcePayloadStore {
    /** Custom Application ID (`F0` + ASCII `"CWORDS"` + `0x01`). */
    val AID_BYTES: ByteArray = byteArrayOf(
        0xF0.toByte(), 0x43, 0x57, 0x4F, 0x52, 0x44, 0x53, 0x01
    )

    @Volatile
    var activePayload: ByteArray = ByteArray(0)

    @Volatile
    var onTapServed: (() -> Unit)? = null

    fun setPayloadText(text: String, onServed: (() -> Unit)? = null) {
        activePayload = text.toByteArray(StandardCharsets.UTF_8)
        onTapServed = onServed
    }

    fun clear() {
        activePayload = ByteArray(0)
        onTapServed = null
    }
}

/**
 * ISO-DEP Host Card Emulation (HCE) service for Competitive Words phone-to-phone NFC tap.
 *
 * Protocol:
 *  1. Reader sends `SELECT AID` (`00 A4 04 00 08 F043574F52445301 [00]`).
 *     - If no payload is active, responds `6A 82` (File not found).
 *     - Otherwise responds with 2-byte big-endian payload length + `90 00`.
 *  2. Reader sends `READ CHUNK` (`00 B0 <offsetHi> <offsetLo> <maxLen>`).
 *     - Responds with slice `payload[offset until end]` + `90 00`.
 *     - Once the final byte is delivered, invokes [NfcHcePayloadStore.onTapServed].
 */
class CompetitiveWordsNfcHceService : HostApduService() {
    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        val apdu = commandApdu ?: return SW_WRONG_LENGTH
        if (apdu.size < 4) return SW_WRONG_LENGTH

        val cla = apdu[0].toInt() and 0xFF
        val ins = apdu[1].toInt() and 0xFF

        // SELECT AID (00 A4 04 00 Lc AID...)
        if (cla == 0x00 && ins == 0xA4 && apdu[2] == 0x04.toByte()) {
            val payload = NfcHcePayloadStore.activePayload
            if (payload.isEmpty()) return SW_FILE_NOT_FOUND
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
            val payload = NfcHcePayloadStore.activePayload
            if (payload.isEmpty()) return SW_FILE_NOT_FOUND
            val offset = ((apdu[2].toInt() and 0xFF) shl 8) or (apdu[3].toInt() and 0xFF)
            val reqLen = (apdu[4].toInt() and 0xFF).let { if (it == 0) 220 else it.coerceAtMost(240) }
            if (offset >= payload.size) return SW_WRONG_LENGTH
            val end = (offset + reqLen).coerceAtMost(payload.size)
            val sliceLen = end - offset
            val out = ByteArray(sliceLen + 2)
            payload.copyInto(out, 0, offset, end)
            out[sliceLen] = 0x90.toByte()
            out[sliceLen + 1] = 0x00.toByte()
            if (end >= payload.size) {
                NfcHcePayloadStore.onTapServed?.invoke()
            }
            return out
        }

        return SW_INS_NOT_SUPPORTED
    }

    override fun onDeactivated(reason: Int) = Unit

    companion object {
        private val SW_FILE_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
        private val SW_WRONG_LENGTH = byteArrayOf(0x67.toByte(), 0x00.toByte())
        private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D.toByte(), 0x00.toByte())
    }
}
