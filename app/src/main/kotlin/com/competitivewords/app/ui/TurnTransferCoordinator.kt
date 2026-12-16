package com.competitivewords.app.ui

import com.competitivewords.app.network.UsbDirectTransport
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.MessageTurnCodec
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.RulesetCodec
import com.competitivewords.core.util.UhfAcousticModem
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Coordinates offline turn/invite encoding, decoding, payload classification, and join-invite
 * assembly for SMS/MMS/RCS, QR, NFC, UHF, Narrowband Voice, USB Direct, and LAN handoffs.
 * Extracted from [AppViewModel] to keep transfer logic modular and directly unit-testable.
 */
class TurnTransferCoordinator {

    sealed interface ParsedTransferPayload {
        data class TurnPacket(val rawText: String, val targetMode: ConnectionMode) : ParsedTransferPayload
        data class ItemModeTurnPacket(val rawText: String, val targetMode: ConnectionMode) : ParsedTransferPayload
        data class GrowingBoardTurnPacket(val rawText: String, val targetMode: ConnectionMode) : ParsedTransferPayload
        data class JoinInvitePacket(val invite: JoinInviteCodec.JoinInvite) : ParsedTransferPayload
        data class SharedReplay(val rawText: String) : ParsedTransferPayload
        data class SharedRuleset(val rawText: String) : ParsedTransferPayload
    }

    data class EncodedMessageTurn(
        val code: String,
        val shareBody: String
    )

    fun encodeMessageTurn(
        match: MatchState,
        remainingBag: List<Tile>,
        linkFormat: com.competitivewords.core.util.ShareLinkFormat = com.competitivewords.core.util.ShareLinkFormat.DIRECT_URI
    ): EncodedMessageTurn? {
        val code = runCatching {
            MessageTurnCodec.encode(match, remainingBag)
        }.getOrNull() ?: return null
        val body = MessageTurnCodec.formatShareMessage(match, code, linkFormat)
        return EncodedMessageTurn(code = code, shareBody = body)
    }

    fun encodeUhfTurnBytes(
        match: MatchState,
        remainingBag: List<Tile>
    ): ByteArray? = runCatching {
        MessageTurnCodec.encodeCompressedProtoBytes(match, remainingBag)
    }.getOrNull()

    fun decodeMessageTurn(rawCodeOrLink: String): Pair<String?, MessageTurnCodec.DecodedTurn>? {
        val extracted = MessageTurnCodec.extractCode(rawCodeOrLink)
        val decoded = runCatching {
            MessageTurnCodec.decode(rawCodeOrLink)
        }.getOrNull() ?: return null
        return extracted to decoded
    }

    fun decodeUhfTurnBytes(bytes: ByteArray): MessageTurnCodec.DecodedTurn? = runCatching {
        MessageTurnCodec.decodeCompressedProtoBytes(bytes)
    }.getOrNull()

    /**
     * Classifies an incoming NFC, UHF, QR, or deep-link string payload into its concrete
     * transfer envelope type (`CWT2:/CWT1:`, `CWIM1:`, `CWGB1:`, `CWJ2:`, `CWR2:/CWR1:`, or `CW2:/CW1:`).
     */
    fun classifyIncomingPayload(
        rawPayload: String,
        viaUhf: Boolean = false
    ): ParsedTransferPayload? {
        val text = rawPayload.trim()
        if (text.isEmpty()) return null

        if (com.competitivewords.app.firebase.ItemModeSessionCodec.isItemTurnCode(text)) {
            val mode = if (viaUhf) ConnectionMode.UHF_RADIO else ConnectionMode.SMS_MMS_RCS
            return ParsedTransferPayload.ItemModeTurnPacket(rawText = text, targetMode = mode)
        }
        if (com.competitivewords.app.firebase.GrowingBoardSessionCodec.isGrowingBoardTurnCode(text)) {
            val mode = if (viaUhf) ConnectionMode.UHF_RADIO else ConnectionMode.SMS_MMS_RCS
            return ParsedTransferPayload.GrowingBoardTurnPacket(rawText = text, targetMode = mode)
        }
        if (MessageTurnCodec.extractCode(text) != null) {
            val mode = if (viaUhf) ConnectionMode.UHF_RADIO else ConnectionMode.SMS_MMS_RCS
            return ParsedTransferPayload.TurnPacket(rawText = text, targetMode = mode)
        }
        if (JoinInviteCodec.extractCode(text) != null) {
            val invite = runCatching { JoinInviteCodec.decode(text) }.getOrNull() ?: return null
            return ParsedTransferPayload.JoinInvitePacket(invite)
        }
        if (ReplayCodec.extractCode(text) != null) {
            return ParsedTransferPayload.SharedReplay(rawText = text)
        }
        if (text.contains("CW2:") || text.contains("CW1:")) {
            return ParsedTransferPayload.SharedRuleset(rawText = text)
        }
        return null
    }

    fun buildJoinInvite(
        connectionMode: ConnectionMode,
        hostDisplayName: String,
        activeRuleset: Ruleset,
        activeFirebaseRoomCode: String?,
        webrtcRoomCode: String?,
        webHostUrl: String?,
        usbDirectIp: String,
        detectedUsbIp: String?,
        activeLanHostPort: Int,
        uhfBand: UhfAcousticModem.UhfBand,
        activeMatchId: String?
    ): JoinInviteCodec.JoinInvite {
        val rulesetCode = runCatching { RulesetCodec.encode(activeRuleset) }.getOrDefault("")
        val channel = when (connectionMode) {
            ConnectionMode.FIREBASE_CLOUD -> JoinInviteCodec.JoinChannel.FIREBASE_CLOUD
            ConnectionMode.LOCAL_WEB_HOST -> JoinInviteCodec.JoinChannel.LOCAL_WEB_HOST
            ConnectionMode.LAN_WIFI -> JoinInviteCodec.JoinChannel.LAN_WIFI
            ConnectionMode.USB_DIRECT -> JoinInviteCodec.JoinChannel.USB_DIRECT
            ConnectionMode.INTERNET_WEBRTC -> JoinInviteCodec.JoinChannel.INTERNET_WEBRTC
            ConnectionMode.SMS_MMS_RCS -> JoinInviteCodec.JoinChannel.SMS_MMS_RCS
            ConnectionMode.UHF_RADIO,
            ConnectionMode.NEARBY_OFFLINE,
            ConnectionMode.PASS_AND_PLAY -> JoinInviteCodec.JoinChannel.UHF_RADIO
        }
        val roomCode = when (connectionMode) {
            ConnectionMode.FIREBASE_CLOUD -> activeFirebaseRoomCode.orEmpty()
            ConnectionMode.INTERNET_WEBRTC -> webrtcRoomCode.orEmpty()
            else -> ""
        }
        val lanHost = when (connectionMode) {
            ConnectionMode.LAN_WIFI -> resolveLocalIpv4Address().orEmpty()
            ConnectionMode.USB_DIRECT -> usbDirectIp.ifBlank {
                detectedUsbIp ?: resolveLocalIpv4Address().orEmpty()
            }
            else -> ""
        }
        val lanPort = when (connectionMode) {
            ConnectionMode.LAN_WIFI -> activeLanHostPort
            ConnectionMode.USB_DIRECT -> UsbDirectTransport.DEFAULT_USB_TCP_PORT
            else -> 0
        }
        val resolvedWebUrl = if (connectionMode == ConnectionMode.LOCAL_WEB_HOST) {
            webHostUrl.orEmpty()
        } else {
            ""
        }
        return JoinInviteCodec.JoinInvite(
            channel = channel,
            hostName = hostDisplayName,
            roomCode = roomCode,
            webUrl = resolvedWebUrl,
            lanHost = lanHost,
            lanPort = lanPort,
            rulesetName = activeRuleset.name,
            rulesetCode = rulesetCode,
            uhfBandOrdinal = uhfBand.ordinal,
            sessionId = activeMatchId.orEmpty()
        )
    }

    sealed interface TurnImportValidationResult {
        data object Accepted : TurnImportValidationResult
        data class Rejected(val reason: String) : TurnImportValidationResult
    }

    /**
     * Validates an incoming asynchronous/offline turn packet (SMS/QR/NFC/UHF/TurnStateSync)
     * against the latest local progress for the same match ([activeMatch]: the active match, or the
     * saved copy when another match is active) and previously imported turn sequence:
     *  - Rejects stale or replayed packets that would roll back newer local progress for the same match.
     *  - Enforces seated cryptographic identity continuity when the active match has Ed25519-keyed
     *    human seats so forged packets cannot hijack seats mid-match.
     */
    fun validateIncomingTurnPacket(
        incoming: MatchState,
        activeMatch: MatchState?,
        highestImportedTurnNumber: Int?
    ): TurnImportValidationResult {
        val matchId = incoming.matchId
        if (matchId.isBlank() || incoming.seats.isEmpty()) {
            return TurnImportValidationResult.Rejected("Invalid turn packet")
        }
        val prevImported = highestImportedTurnNumber ?: -1
        if (prevImported >= 0 && incoming.turnNumber < prevImported) {
            return TurnImportValidationResult.Rejected("Rejected stale turn packet")
        }
        if (activeMatch != null && activeMatch.matchId == matchId) {
            // Prevent rolling back newer local progress (allow finishing transition on same turn number)
            val isFinishingTransition =
                incoming.status == com.competitivewords.core.model.MatchStatus.FINISHED &&
                    activeMatch.status != com.competitivewords.core.model.MatchStatus.FINISHED
            val isStale = if (isFinishingTransition) {
                incoming.turnNumber < activeMatch.turnNumber
            } else {
                incoming.turnNumber <= activeMatch.turnNumber
            }
            if (isStale) {
                return TurnImportValidationResult.Rejected("Rejected stale or replayed turn packet")
            }
            // Enforce seat count and Ed25519 seat identity continuity for ongoing matches
            if (incoming.seats.size != activeMatch.seats.size) {
                return TurnImportValidationResult.Rejected("Rejected turn packet with mismatched seats")
            }
            for (activeSeat in activeMatch.seats) {
                if (activeSeat.kind != PlayerKind.HUMAN) continue
                if (!com.competitivewords.app.network.PeerChannelCrypto.isValidEd25519Hex(activeSeat.playerId)) continue
                val incomingSeat = incoming.seats.firstOrNull { it.seatIndex == activeSeat.seatIndex }
                if (incomingSeat == null || incomingSeat.playerId != activeSeat.playerId) {
                    return TurnImportValidationResult.Rejected("Rejected turn packet with unauthorized seat change")
                }
            }
        }
        return TurnImportValidationResult.Accepted
    }

    /**
     * Resolves which human seat belongs to this device when loading a remote turn-by-turn match
     * so we never expose another remote human player's rack.
     */
    fun resolveLocalRemoteSeatIndex(
        state: MatchState,
        existingBoundSeat: Int?,
        localPublicKeyHex: String,
        matchesLocalPlayerId: (String, String) -> Boolean
    ): Int? {
        val humanSeats = state.seats.filter { it.kind == PlayerKind.HUMAN }
        if (humanSeats.size <= 1) return null
        if (existingBoundSeat != null) return existingBoundSeat
        val matchedByKey = humanSeats.firstOrNull { matchesLocalPlayerId(it.playerId, localPublicKeyHex) }
        return matchedByKey?.seatIndex
            ?: state.activeSeatIndex.takeIf { state.activePlayerSeat.kind == PlayerKind.HUMAN }
            ?: humanSeats.first().seatIndex
    }

    fun resolveLocalIpv4Address(): String? = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
        while (ifaces.hasMoreElements()) {
            val iface = ifaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (!addr.isLoopbackAddress && addr is Inet4Address) {
                    val host = addr.hostAddress
                    if (!host.isNullOrBlank()) return@runCatching host
                }
            }
        }
        null
    }.getOrNull()
}
