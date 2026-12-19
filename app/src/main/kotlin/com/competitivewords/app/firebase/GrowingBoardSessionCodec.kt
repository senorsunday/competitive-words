package com.competitivewords.app.firebase

import com.competitivewords.app.data.GrowingBoardStorage
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.util.CompactCompression
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Full-fidelity JSON & compact compressed turn-code (`CWGB1:`) serializer/deserializer for
 * **Growing Board** multiplayer across ALL transports:
 * - **Non-Hard Mode (Standard Multiplayer Parity)**: Firebase Cloud, Local Web Host, LAN Wi-Fi,
 *   Nearby Offline, Direct USB Cable, Internet WebRTC, SMS/MMS/RCS, UHF Radio, QR Code, NFC.
 * - **Hard Mode (Free-for-All Real-Time Multiplayer Parity)**: Firebase Real-Time Online Rooms,
 *   Same-Room LAN Wi-Fi, Local Web Host, Nearby Offline, and Direct USB Cable.
 */
object GrowingBoardSessionCodec {

    const val GB_RULESET_PREFIX = "Growing · "
    const val GB_COOP_RULESET_PREFIX = "Growing Co-op · "
    const val GB_HARD_RULESET_PREFIX = "Growing Hard · "
    const val GB_HARD_COOP_RULESET_PREFIX = "Growing Hard Co-op · "
    const val GB_CHASE_RULESET_PREFIX = "Growing Chase · "
    const val GB_CHASE_COOP_RULESET_PREFIX = "Growing Chase Co-op · "

    const val TURN_CODE_PREFIX = "CWGB1:"
    const val DEEP_LINK_PREFIX = "competitivewords://gbturn?data="
    private const val FORMAT_MARKER = "cw_gb_v1"
    private const val MAX_DECOMPRESSED_BYTES = 350 * 1024

    fun isGrowingBoardRoomRuleset(rulesetName: String): Boolean =
        rulesetName.startsWith(GB_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_COOP_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_HARD_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_HARD_COOP_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_CHASE_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_CHASE_COOP_RULESET_PREFIX)

    fun isHardGrowingBoardRoomRuleset(rulesetName: String): Boolean =
        rulesetName.startsWith(GB_HARD_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_HARD_COOP_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_CHASE_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_CHASE_COOP_RULESET_PREFIX)

    fun isChaseGrowingBoardRoomRuleset(rulesetName: String): Boolean =
        rulesetName.startsWith(GB_CHASE_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_CHASE_COOP_RULESET_PREFIX)

    fun decayStyleForRoomRuleset(rulesetName: String): GrowingBoardEngine.DecayStyle = when {
        isChaseGrowingBoardRoomRuleset(rulesetName) -> GrowingBoardEngine.DecayStyle.CHASE
        isHardGrowingBoardRoomRuleset(rulesetName) -> GrowingBoardEngine.DecayStyle.OUTER_RING
        else -> GrowingBoardEngine.DecayStyle.NONE
    }

    fun isCoopGrowingBoardRoomRuleset(rulesetName: String): Boolean =
        rulesetName.startsWith(GB_COOP_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_HARD_COOP_RULESET_PREFIX) ||
            rulesetName.startsWith(GB_CHASE_COOP_RULESET_PREFIX)

    fun tagRoomRulesetName(
        rulesetName: String,
        mode: GrowingBoardMode,
        hardModeDecay: Boolean,
        decayStyle: GrowingBoardEngine.DecayStyle? = null
    ): String {
        val clean = stripRoomRulesetPrefix(rulesetName)
        val resolvedDecay = GrowingBoardEngine.resolveDecayStyle(hardModeDecay, decayStyle)
        val prefix = when {
            resolvedDecay == GrowingBoardEngine.DecayStyle.CHASE && mode == GrowingBoardMode.COOPERATIVE ->
                GB_CHASE_COOP_RULESET_PREFIX
            resolvedDecay == GrowingBoardEngine.DecayStyle.CHASE ->
                GB_CHASE_RULESET_PREFIX
            resolvedDecay == GrowingBoardEngine.DecayStyle.OUTER_RING && mode == GrowingBoardMode.COOPERATIVE ->
                GB_HARD_COOP_RULESET_PREFIX
            resolvedDecay == GrowingBoardEngine.DecayStyle.OUTER_RING ->
                GB_HARD_RULESET_PREFIX
            mode == GrowingBoardMode.COOPERATIVE -> GB_COOP_RULESET_PREFIX
            else -> GB_RULESET_PREFIX
        }
        return "$prefix$clean"
    }

    fun stripRoomRulesetPrefix(rulesetName: String): String = when {
        rulesetName.startsWith(GB_CHASE_COOP_RULESET_PREFIX) -> rulesetName.removePrefix(GB_CHASE_COOP_RULESET_PREFIX)
        rulesetName.startsWith(GB_CHASE_RULESET_PREFIX) -> rulesetName.removePrefix(GB_CHASE_RULESET_PREFIX)
        rulesetName.startsWith(GB_HARD_COOP_RULESET_PREFIX) -> rulesetName.removePrefix(GB_HARD_COOP_RULESET_PREFIX)
        rulesetName.startsWith(GB_HARD_RULESET_PREFIX) -> rulesetName.removePrefix(GB_HARD_RULESET_PREFIX)
        rulesetName.startsWith(GB_COOP_RULESET_PREFIX) -> rulesetName.removePrefix(GB_COOP_RULESET_PREFIX)
        rulesetName.startsWith(GB_RULESET_PREFIX) -> rulesetName.removePrefix(GB_RULESET_PREFIX)
        else -> rulesetName
    }

    fun isGrowingBoardSnapshot(snapshotJson: String): Boolean {
        val trimmed = snapshotJson.trimStart()
        if (!trimmed.startsWith("{")) return false
        return trimmed.contains("\"$FORMAT_MARKER\"")
    }

    fun isGrowingBoardTurnCode(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.contains(TURN_CODE_PREFIX) || trimmed.contains(DEEP_LINK_PREFIX)
    }

    fun buildScoresSummary(session: GrowingBoardSession): String {
        if (session.mode == GrowingBoardMode.COOPERATIVE) {
            val sz = session.sharedSlot().activePlayableSize.coerceAtLeast(1)
            return "Team: ${session.teamScore()} (${sz}×${sz})"
        }
        return session.seats.joinToString(" · ") { seat ->
            val sc = session.scores[seat.seatIndex] ?: 0
            "${seat.displayName.take(14)}: $sc"
        }.take(200)
    }

    /**
     * Monotonic sync revision combining turn number, decayed ring losses, and completion state.
     * Note: For real-time Hard Mode timer ticks within the same turn and ring count,
     * callers should also check [isNewerThan].
     */
    fun syncRevision(session: GrowingBoardSession): Int {
        return session.turnNumber * 1000 +
            session.decayRingsLost * 20 +
            (if (session.isFinished) 500 else 0)
    }

    /** Returns true if [incoming] represents strictly newer state than [current] for the same session. */
    fun isNewerThan(incoming: GrowingBoardSession, current: GrowingBoardSession): Boolean {
        if (incoming.sessionId != current.sessionId) return true
        if (incoming.isFinished && !current.isFinished) return true
        val newRev = syncRevision(incoming)
        val curRev = syncRevision(current)
        if (newRev > curRev) return true
        if (newRev < curRev) return false
        // Same turn and same ring losses: in Hard Mode accept timer countdown advances
        if (incoming.hardModeDecay && current.hardModeDecay) {
            val inSec = incoming.decaySecondsForSeat(incoming.activeSeatIndex)
            val curSec = current.decaySecondsForSeat(current.activeSeatIndex)
            if (inSec < curSec) return true
            val inGrace = incoming.decayGraceSecondsForSeat(incoming.activeSeatIndex)
            val curGrace = current.decayGraceSecondsForSeat(current.activeSeatIndex)
            if (inGrace < curGrace) return true
        }
        return false
    }

    fun encode(session: GrowingBoardSession): String {
        val json = GrowingBoardStorage.encodeSessionJson(session)
        json.put("fmt", FORMAT_MARKER)
        return json.toString()
    }

    fun decode(
        snapshotJson: String,
        installedLexicons: List<LexiconRef> = emptyList()
    ): GrowingBoardSession? = runCatching {
        val root = JSONObject(snapshotJson)
        if (root.optString("fmt") != FORMAT_MARKER) return null
        val decoded = GrowingBoardStorage.decodeSessionJson(root) ?: return null
        if (installedLexicons.isEmpty()) return decoded
        // Resolve the snapshot's own pack IDs so every device restores the same selection, as
        // GrowingBoardStorage does. A pack that isn't installed here keeps its saved reference rather
        // than being swapped for whatever other packs share its language.
        val installedById = installedLexicons.associateBy { it.id }
        val resolvedRefs = decoded.ruleset.lexiconRefs.map { ref ->
            installedById[ref.id]?.takeIf { installed ->
                // With a saved checksum, the same ID only counts when it is the same content and language.
                ref.sha256.isBlank() || installed.sha256.isBlank() ||
                    (installed.sha256.equals(ref.sha256, ignoreCase = true) &&
                        installed.languageCode.equals(ref.languageCode, ignoreCase = true))
            }
                // An imported list installed here under its own ID matches by content checksum and language.
                ?: ref.sha256.takeIf { it.isNotBlank() }?.let { sha ->
                    installedLexicons.firstOrNull {
                        it.sha256.equals(sha, ignoreCase = true) && it.languageCode.equals(ref.languageCode, ignoreCase = true)
                    }
                }
                ?: ref
        }
        decoded.copy(ruleset = decoded.ruleset.copy(lexiconRefs = resolvedRefs))
    }.getOrNull()

    fun encodeCompactTurnCode(session: GrowingBoardSession): String {
        val jsonBytes = encode(session).toByteArray(StandardCharsets.UTF_8)
        val compressed = CompactCompression.compressSmallest(jsonBytes)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return TURN_CODE_PREFIX + b64
    }

    fun encodeCompactBytes(session: GrowingBoardSession): ByteArray {
        val jsonBytes = encode(session).toByteArray(StandardCharsets.UTF_8)
        return CompactCompression.compressSmallest(jsonBytes)
    }

    fun decodeCompactTurnCode(
        raw: String,
        installedLexicons: List<LexiconRef> = emptyList()
    ): GrowingBoardSession? {
        val extracted = extractTurnCode(raw) ?: return null
        val payloadB64 = extracted.removePrefix(TURN_CODE_PREFIX).trim()
        val compressed = runCatching { Base64.getUrlDecoder().decode(payloadB64) }.getOrNull() ?: return null
        return decodeCompactBytes(compressed, installedLexicons)
    }

    fun decodeCompactBytes(
        compressed: ByteArray,
        installedLexicons: List<LexiconRef> = emptyList()
    ): GrowingBoardSession? {
        val rawBytes = runCatching {
            CompactCompression.decompress(compressed, maxOutputBytes = MAX_DECOMPRESSED_BYTES)
        }.getOrNull() ?: return null
        val json = String(rawBytes, StandardCharsets.UTF_8)
        return decode(json, installedLexicons)
    }

    fun formatShareMessage(session: GrowingBoardSession, turnCode: String): String {
        val lastRec = session.sharedSlot().turnHistory.lastOrNull()
        val lastDesc = if (lastRec != null) {
            val actor = session.seats.firstOrNull { it.seatIndex == lastRec.seatIndex }?.displayName ?: "Player"
            when (lastRec.action) {
                is TurnAction.PlayWords -> {
                    val w = lastRec.formedWords.firstOrNull()?.word ?: "word"
                    "$actor played $w (+${lastRec.scoreDelta})"
                }
                is TurnAction.TileSwap -> "$actor swapped tiles"
                TurnAction.Pass -> "$actor passed"
                TurnAction.Resign -> "$actor resigned"
            }
        } else {
            "Growing Board started!"
        }
        val nextName = session.activeSeat().displayName
        val scores = buildScoresSummary(session)
        val sz = session.sharedSlot().activePlayableSize.coerceAtLeast(1)
        val label = if (session.mode == GrowingBoardMode.COOPERATIVE) "Growing Co-op" else "Growing Board"
        return "Competitive Words ($label ${sz}×${sz}) — $lastDesc | Next: $nextName | $scores\n$DEEP_LINK_PREFIX$turnCode\n$turnCode"
    }

    private fun extractTurnCode(raw: String): String? {
        val deepIdx = raw.indexOf(DEEP_LINK_PREFIX)
        if (deepIdx >= 0) {
            val after = raw.substring(deepIdx + DEEP_LINK_PREFIX.length)
            val token = after.takeWhile { !it.isWhitespace() && it != '&' }
            if (token.startsWith(TURN_CODE_PREFIX)) return token
        }
        val idx = raw.indexOf(TURN_CODE_PREFIX)
        if (idx >= 0) {
            return raw.substring(idx).takeWhile { !it.isWhitespace() }
        }
        return null
    }
}
