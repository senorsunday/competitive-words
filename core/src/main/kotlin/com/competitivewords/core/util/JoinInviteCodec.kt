package com.competitivewords.core.util

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Compact Protobuf-encoded game join invite (`CWJ2:` + `competitivewords://join?data=CWJ2:...`).
 *
 * Designed to fit comfortably inside a single NFC NDEF tag/HCE tap OR a short UHF acoustic burst,
 * while supporting forward/backward schema compatibility via [ProtoWire].
 */
object JoinInviteCodec {

    const val PREFIX = "CWJ2:"
    const val DEEP_LINK_PREFIX = "competitivewords://join?data="
    const val WEB_REDIRECT_PREFIX = "${ShareLinkFormat.GITHUB_PAGES_BASE_URL}/join/#data="
    private const val MAX_ENCODED_CHARS = 32 * 1024
    private const val MAX_DECOMPRESSED_BYTES = 64 * 1024
    private val TOKEN_REGEX = Regex("""CWJ2:[A-Za-z0-9_-]{6,32768}""")
    private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    enum class JoinChannel {
        FIREBASE_CLOUD,
        LOCAL_WEB_HOST,
        LAN_WIFI,
        INTERNET_WEBRTC,
        SMS_MMS_RCS,
        UHF_RADIO,
        USB_DIRECT,
        QR_CODE
    }

    data class JoinInvite(
        val channel: JoinChannel,
        val hostName: String = "",
        val roomCode: String = "",
        val webUrl: String = "",
        val lanHost: String = "",
        val lanPort: Int = 0,
        val rulesetName: String = "",
        val rulesetCode: String = "",
        val turnCode: String = "",
        val uhfBandOrdinal: Int = 0,
        val sessionId: String = ""
    )

    fun buildDeepLink(
        code: String,
        format: ShareLinkFormat = ShareLinkFormat.DIRECT_URI
    ): String = ShareLinkFormat.buildLink("join", code, format)

    fun extractCode(raw: String): String? = TOKEN_REGEX.find(raw)?.value

    fun encodeBytes(invite: JoinInvite): ByteArray = ProtoWire.encode {
        writeUInt32(1, invite.channel.ordinal, omitIfDefault = false)
        writeString(2, invite.hostName)
        writeString(3, invite.roomCode)
        writeString(4, invite.webUrl)
        writeString(5, invite.lanHost)
        writeUInt32(6, invite.lanPort)
        writeString(7, invite.rulesetName)
        writeString(8, invite.rulesetCode)
        writeString(9, invite.turnCode)
        writeUInt32(10, invite.uhfBandOrdinal)
        writeString(11, invite.sessionId)
    }

    fun decodeBytes(bytes: ByteArray): JoinInvite {
        require(bytes.size <= MAX_DECOMPRESSED_BYTES) { "Join invite exceeds maximum decoded size" }
        val reader = ProtoWire.ProtoReader(bytes)
        var channel = JoinChannel.FIREBASE_CLOUD
        var hostName = ""
        var roomCode = ""
        var webUrl = ""
        var lanHost = ""
        var lanPort = 0
        var rulesetName = ""
        var rulesetCode = ""
        var turnCode = ""
        var uhfBandOrdinal = 0
        var sessionId = ""

        while (reader.hasRemaining()) {
            val tag = reader.readTag()
            val field = reader.fieldNumber(tag)
            val wire = reader.wireType(tag)
            when (field) {
                1 -> channel = JoinChannel.entries.getOrElse(reader.readUInt32()) { JoinChannel.FIREBASE_CLOUD }
                2 -> hostName = sanitizeShortText(reader.readString(), 64)
                3 -> roomCode = sanitizeShortText(reader.readString(), 32)
                4 -> webUrl = sanitizeLocalWebUrl(reader.readString())
                5 -> lanHost = sanitizeShortText(reader.readString(), 64)
                6 -> lanPort = reader.readUInt32().takeIf { it in 0..65535 } ?: 0
                7 -> rulesetName = sanitizeShortText(reader.readString(), 80)
                8 -> rulesetCode = reader.readString().trim().take(16_384)
                9 -> turnCode = reader.readString().trim().take(32_768)
                10 -> uhfBandOrdinal = reader.readUInt32().coerceIn(0, 16)
                11 -> sessionId = sanitizeShortText(reader.readString(), 64)
                else -> reader.skipField(wire)
            }
        }
        return JoinInvite(
            channel = channel,
            hostName = hostName,
            roomCode = roomCode,
            webUrl = webUrl,
            lanHost = lanHost,
            lanPort = lanPort,
            rulesetName = rulesetName,
            rulesetCode = rulesetCode,
            turnCode = turnCode,
            uhfBandOrdinal = uhfBandOrdinal,
            sessionId = sessionId
        )
    }

    private fun sanitizeShortText(raw: String, maxLen: Int): String =
        raw.filterNot { it.isISOControl() }.trim().take(maxLen)

    /**
     * Permits only local/LAN/loopback `http://` or `https://` URLs for Local Web Host invites,
     * stripping unsafe schemes (`javascript:`, `file:`, `intent:`), userinfo, and external domains.
     */
    internal fun sanitizeLocalWebUrl(raw: String): String {
        val cleaned = raw.filterNot { it.isISOControl() }.trim()
        if (cleaned.isEmpty() || cleaned.length > 512) return ""
        val uri = runCatching { java.net.URI(cleaned) }.getOrNull() ?: return ""
        val scheme = uri.scheme?.lowercase() ?: return ""
        if (scheme != "http" && scheme != "https") return ""
        if (uri.userInfo != null) return ""
        val host = uri.host?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return ""
        if (!isLocalOrPrivateHost(host)) return ""
        return cleaned
    }

    private fun isLocalOrPrivateHost(host: String): Boolean {
        if (host == "localhost" || host == "::1") return true
        val match = IPV4_REGEX.matchEntire(host) ?: return false
        val o1 = match.groupValues[1].toIntOrNull() ?: return false
        val o2 = match.groupValues[2].toIntOrNull() ?: return false
        val o3 = match.groupValues[3].toIntOrNull() ?: return false
        val o4 = match.groupValues[4].toIntOrNull() ?: return false
        if (o1 !in 0..255 || o2 !in 0..255 || o3 !in 0..255 || o4 !in 0..255) return false
        return o1 == 127 ||
            o1 == 10 ||
            (o1 == 172 && o2 in 16..31) ||
            (o1 == 192 && o2 == 168) ||
            (o1 == 169 && o2 == 254)
    }

    private const val CRC_FRAMED_MAGIC: Byte = 0x5A

    fun encode(invite: JoinInvite): String {
        val raw = encodeBytes(invite)
        val compressed = CompactCompression.compressSmallest(raw)
        val crc = computeCrc32(raw)
        val framed = ByteArray(1 + 4 + compressed.size)
        framed[0] = CRC_FRAMED_MAGIC
        framed[1] = ((crc ushr 24) and 0xFF).toByte()
        framed[2] = ((crc ushr 16) and 0xFF).toByte()
        framed[3] = ((crc ushr 8) and 0xFF).toByte()
        framed[4] = (crc and 0xFF).toByte()
        compressed.copyInto(framed, 5)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(framed)
        return "$PREFIX$encoded"
    }

    fun decode(rawInput: String): JoinInvite {
        val trimmed = rawInput.trim()
        require(trimmed.length <= MAX_ENCODED_CHARS + 512) { "Join invite exceeds maximum length" }
        val token = extractCode(trimmed)
            ?: throw IllegalArgumentException("Missing $PREFIX join invite code")
        require(token.length <= MAX_ENCODED_CHARS) { "Join invite token exceeds maximum length" }
        val payload = Base64.getUrlDecoder().decode(token.removePrefix(PREFIX))
        val raw = if (payload.size >= 6 && payload[0] == CRC_FRAMED_MAGIC) {
            val expectedCrc = ((payload[1].toInt() and 0xFF) shl 24) or
                ((payload[2].toInt() and 0xFF) shl 16) or
                ((payload[3].toInt() and 0xFF) shl 8) or
                (payload[4].toInt() and 0xFF)
            val decompressed = CompactCompression.decompress(
                payload.copyOfRange(5, payload.size),
                maxOutputBytes = MAX_DECOMPRESSED_BYTES
            )
            val actualCrc = computeCrc32(decompressed)
            require(actualCrc == expectedCrc) { "Corrupted join invite (checksum mismatch)" }
            decompressed
        } else {
            inflateRaw(payload)
        }
        return decodeBytes(raw)
    }

    private fun computeCrc32(data: ByteArray): Int {
        val crc = CRC32()
        crc.update(data)
        return crc.value.toInt()
    }

    private fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(512)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflateRaw(input: ByteArray): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(minOf(maxOf(input.size * 2, 128), 64 * 1024))
            val buf = ByteArray(512)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    break
                }
                total += n
                require(total <= 64 * 1024) { "Join invite exceeds size limit" }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
