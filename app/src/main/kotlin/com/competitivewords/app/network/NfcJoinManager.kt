package com.competitivewords.app.network

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Manages real Android NFC tag reading/writing AND phone-to-phone NFC HCE handoff via
 * [NfcAdapter.enableReaderMode] (`Ndef`, `NdefFormatable`, and `IsoDep` against
 * [CompetitiveWordsNfcHceService]).
 */
object NfcJoinManager {

    private const val READER_FLAGS =
        NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V

    internal const val MAX_NFC_PAYLOAD_BYTES = 32_768
    /** Share-token prefixes (CWJ2:, CWT3:, CW2:, CWR2:, …) all start with "CW" and end in a colon. */
    private val GAME_TOKEN_REGEX = Regex("""\bCW[A-Z0-9]{0,5}:""")
    private const val MAX_HCE_READ_CHUNKS = 256

    fun isNfcSupported(context: Context): Boolean = NfcAdapter.getDefaultAdapter(context) != null

    fun isNfcEnabled(context: Context): Boolean = NfcAdapter.getDefaultAdapter(context)?.isEnabled == true

    /**
     * Enables NFC Reader Mode on [activity].
     * - When [writeUriPayload] is non-null, tapping a writable NFC sticker/tag writes an NDEF URI
     *   record (`competitivewords://join?data=...` or `competitivewords://turn?data=...`).
     * - When [writeUriPayload] is null, tapping either a programmed NFC tag OR another Android phone
     *   running [CompetitiveWordsNfcHceService] reads and returns the payload string.
     */
    fun startReaderMode(
        activity: Activity,
        writeUriPayload: String? = null,
        onPayloadRead: (String) -> Unit,
        onTagWritten: () -> Unit = {},
        onError: (String) -> Unit = {}
    ): Boolean {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return false
        if (!adapter.isEnabled) return false

        val callback = NfcAdapter.ReaderCallback { tag ->
            if (writeUriPayload != null) {
                val writeResult = writeUriToTag(tag, writeUriPayload)
                activity.runOnUiThread {
                    if (writeResult == null) onTagWritten() else onError(writeResult)
                }
            } else {
                val read = readFromNdefTag(tag) ?: readFromPeerHce(tag)
                activity.runOnUiThread {
                    if (!read.isNullOrBlank()) {
                        onPayloadRead(read)
                    } else {
                        onError("NFC_EMPTY_OR_UNSUPPORTED")
                    }
                }
            }
        }
        return runCatching {
            adapter.enableReaderMode(activity, callback, READER_FLAGS, null)
            true
        }.getOrDefault(false)
    }

    fun stopReaderMode(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        try { adapter.disableReaderMode(activity) } catch (_: Throwable) {}
    }

    /**
     * Extracts a Competitive Words URI or share payload from an `ACTION_NDEF_DISCOVERED` launch intent.
     */
    @Suppress("DEPRECATION")
    fun extractPayloadFromIntent(intent: Intent?): String? {
        if (intent == null) return null
        val rawMsgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
        } else {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        }
        if (rawMsgs != null) {
            for (raw in rawMsgs) {
                val msg = raw as? NdefMessage ?: continue
                extractFromNdefMessage(msg)?.let { return it }
            }
        }
        return null
    }

    private fun readFromNdefTag(tag: Tag): String? {
        val ndef = Ndef.get(tag) ?: return null
        return runCatching {
            ndef.connect()
            val msg = ndef.ndefMessage ?: ndef.cachedNdefMessage
            msg?.let { extractFromNdefMessage(it) }
        }.also {
            try { ndef.close() } catch (_: Throwable) {}
        }.getOrNull()
    }

    private fun extractFromNdefMessage(message: NdefMessage): String? {
        for (record in message.records) {
            val payload = record.payload ?: continue
            if (payload.size > MAX_NFC_PAYLOAD_BYTES) continue
            // URI record (e.g. competitivewords://join?data=CWJ2:...)
            // Labels and unrelated links on the same tag are skipped so a later game record is still found.
            record.toUri()?.toString()
                ?.takeIf { it.isNotBlank() && it.length <= MAX_NFC_PAYLOAD_BYTES && looksLikeGameData(it) }
                ?.let { return it }
            // Well-known Text record
            if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)) {
                if (payload.isNotEmpty()) {
                    val status = payload[0].toInt() and 0xFF
                    val langLen = status and 0x3F
                    // Bit 7 of the status byte selects UTF-16 for the text body.
                    val charset = if (status and 0x80 != 0) Charsets.UTF_16 else StandardCharsets.UTF_8
                    if (payload.size > 1 + langLen) {
                        val text = String(payload, 1 + langLen, payload.size - 1 - langLen, charset).trim()
                        if (text.isNotBlank() && looksLikeGameData(text)) return text
                    }
                }
            }
            // Fallback raw UTF-8 record
            val rawText = String(payload, StandardCharsets.UTF_8).trim()
            if (looksLikeGameData(rawText)) return rawText
        }
        return null
    }

    /** True for Competitive Words links and share tokens; other tag content is ignored. */
    private fun looksLikeGameData(text: String): Boolean =
        GAME_TOKEN_REGEX.containsMatchIn(text) ||
            text.startsWith("competitivewords://") ||
            text.startsWith(com.competitivewords.core.util.ShareLinkFormat.GITHUB_PAGES_BASE_URL)

    private fun readFromPeerHce(tag: Tag): String? {
        val isoDep = IsoDep.get(tag) ?: return null
        return runCatching {
            isoDep.timeout = 4000
            isoDep.connect()
            val aid = NfcHcePayloadStore.AID_BYTES
            val selectCmd = ByteArray(6 + aid.size)
            selectCmd[0] = 0x00
            selectCmd[1] = 0xA4.toByte()
            selectCmd[2] = 0x04
            selectCmd[3] = 0x00
            selectCmd[4] = aid.size.toByte()
            aid.copyInto(selectCmd, 5)
            selectCmd[5 + aid.size] = 0x00

            val selResp = isoDep.transceive(selectCmd)
            if (selResp.size < 4 || !isSuccessSw(selResp)) return@runCatching null
            val totalLen = ((selResp[0].toInt() and 0xFF) shl 8) or (selResp[1].toInt() and 0xFF)
            if (totalLen <= 0 || totalLen > MAX_NFC_PAYLOAD_BYTES) return@runCatching null

            val out = ByteArrayOutputStream(totalLen)
            var offset = 0
            var chunks = 0
            while (offset < totalLen && chunks < MAX_HCE_READ_CHUNKS) {
                chunks++
                val chunk = minOf(220, totalLen - offset)
                val readCmd = byteArrayOf(
                    0x00,
                    0xB0.toByte(),
                    ((offset ushr 8) and 0xFF).toByte(),
                    (offset and 0xFF).toByte(),
                    (chunk and 0xFF).toByte()
                )
                val resp = isoDep.transceive(readCmd)
                if (resp.size < 2 || !isSuccessSw(resp)) return@runCatching null
                val dataLen = minOf(resp.size - 2, totalLen - offset)
                if (dataLen <= 0) break
                out.write(resp, 0, dataLen)
                offset += dataLen
            }
            if (out.size() != totalLen) return@runCatching null
            out.toString(StandardCharsets.UTF_8.name()).takeIf { it.isNotBlank() }
        }.also {
            try { isoDep.close() } catch (_: Throwable) {}
        }.getOrNull()
    }

    private fun writeUriToTag(tag: Tag, uri: String): String? {
        val message = NdefMessage(arrayOf(NdefRecord.createUri(uri)))
        val size = message.toByteArray().size
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return runCatching {
                ndef.connect()
                if (!ndef.isWritable) return@runCatching "NFC_TAG_READ_ONLY"
                if (ndef.maxSize < size) return@runCatching "NFC_TAG_TOO_SMALL"
                ndef.writeNdefMessage(message)
                null
            }.also {
                try { ndef.close() } catch (_: Throwable) {}
            }.getOrElse { it.message ?: "NFC_WRITE_FAILED" }
        }
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            return runCatching {
                formatable.connect()
                formatable.format(message)
                null
            }.also {
                try { formatable.close() } catch (_: Throwable) {}
            }.getOrElse { it.message ?: "NFC_WRITE_FAILED" }
        }
        return "NFC_TAG_UNSUPPORTED"
    }

    private fun isSuccessSw(resp: ByteArray): Boolean {
        return resp.size >= 2 &&
            resp[resp.size - 2] == 0x90.toByte() &&
            resp[resp.size - 1] == 0x00.toByte()
    }
}
