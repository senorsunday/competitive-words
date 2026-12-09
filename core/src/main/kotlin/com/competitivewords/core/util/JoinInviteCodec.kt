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
    const val WEB_REDIRECT_PREFIX = "${ShareLinkFormat.GITHUB_PAGES_BASE_URL}/join/?data="
    private val TOKEN_REGEX = Regex("""CWJ2:[A-Za-z0-9_-]{6,}""")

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
                2 -> hostName = reader.readString()
                3 -> roomCode = reader.readString()
                4 -> webUrl = reader.readString()
                5 -> lanHost = reader.readString()
                6 -> lanPort = reader.readUInt32()
                7 -> rulesetName = reader.readString()
                8 -> rulesetCode = reader.readString()
                9 -> turnCode = reader.readString()
                10 -> uhfBandOrdinal = reader.readUInt32()
                11 -> sessionId = reader.readString()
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
        val token = extractCode(rawInput.trim())
            ?: throw IllegalArgumentException("Missing $PREFIX join invite code")
        val payload = Base64.getUrlDecoder().decode(token.removePrefix(PREFIX))
        val raw = if (payload.size >= 6 && payload[0] == CRC_FRAMED_MAGIC) {
            val expectedCrc = ((payload[1].toInt() and 0xFF) shl 24) or
                ((payload[2].toInt() and 0xFF) shl 16) or
                ((payload[3].toInt() and 0xFF) shl 8) or
                (payload[4].toInt() and 0xFF)
            val decompressed = CompactCompression.decompress(payload.copyOfRange(5, payload.size))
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
