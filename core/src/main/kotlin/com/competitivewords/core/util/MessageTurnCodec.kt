package com.competitivewords.core.util

import com.competitivewords.core.model.*
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Compact, self-contained turn-by-turn multiplayer packet codec for playing over
 * SMS, MMS, RCS, NFC, UHF acoustic radio, or any messaging app — with zero server required.
 *
 * - Current v2 wire format (Protocol Buffers v3): `CWT2:<base64url(raw-deflate(protobuf-bytes))>`
 * - Legacy v1 wire format (delimited text):       `CWT1:<base64url(raw-deflate(utf8-payload))>`
 * - Deep link:                                    `competitivewords://turn?data=CWT2:...`
 *
 * Decodes both `CWT2:` (forward-compatible proto3 with unknown-field skipping) and legacy `CWT1:`.
 */
object MessageTurnCodec {

    const val PREFIX_V3 = "CWT3:"
    const val PREFIX_V2 = "CWT2:"
    const val PREFIX_V1 = "CWT1:"
    const val PREFIX = PREFIX_V3
    const val DEEP_LINK_PREFIX = "competitivewords://turn?data="
    const val WEB_REDIRECT_PREFIX = "${ShareLinkFormat.GITHUB_PAGES_BASE_URL}/turn/#data="

    private val TOKEN_REGEX = Regex("""CWT[123]:[A-Za-z0-9_-]{8,}""")

    data class DecodedTurn(
        val state: MatchState,
        val remainingBagTiles: List<Tile>
    )

    fun buildDeepLink(
        code: String,
        format: ShareLinkFormat = ShareLinkFormat.DIRECT_URI
    ): String = ShareLinkFormat.buildLink("turn", code, format)

    fun extractCode(raw: String): String? = TOKEN_REGEX.find(raw.trim())?.value

    fun formatShareMessage(
        state: MatchState,
        code: String,
        linkFormat: ShareLinkFormat = ShareLinkFormat.DIRECT_URI
    ): String {
        val lastRec = state.turnHistory.lastOrNull()
        val lastSummary = if (lastRec != null) {
            val actor = state.seats.getOrNull(lastRec.seatIndex)?.displayName ?: "P${lastRec.seatIndex + 1}"
            val moveDesc = when (lastRec.action) {
                is TurnAction.PlayWords -> {
                    val words = lastRec.formedWords.joinToString("+") { it.word }.ifBlank { "play" }
                    "$words (+${lastRec.scoreDelta})"
                }
                is TurnAction.TileSwap -> "swapped tiles"
                TurnAction.Pass -> "passed"
                TurnAction.Resign -> "resigned"
            }
            "$actor: $moveDesc"
        } else {
            "New game"
        }
        val scoreLine = state.seats.joinToString(" | ") { s ->
            "${s.displayName} ${state.scores[s.seatIndex] ?: 0}"
        }
        val nextName = if (state.status == MatchStatus.FINISHED) {
            "Final"
        } else {
            "Your turn: ${state.seats.getOrNull(state.activeSeatIndex)?.displayName ?: "Next"}"
        }
        // Pure GSM-7 ASCII formatting (no emojis or Unicode bullets) so carriers use 160-char SMS segments instead of 70-char UCS-2.
        return buildString {
            appendLine("$lastSummary | $scoreLine | $nextName")
            append(buildDeepLink(code, linkFormat))
        }
    }

    /**
     * Encodes a turn into the smallest possible wire format:
     * - `CWT3:` when [MatchState.bagSeed] enables deterministic shared-seed bit-packed replay + Zstd-22,
     *   or Zstd-22 compressed full protobuf when smaller than `CWT2:`.
     * - `CWT2:` raw-deflated protobuf v3 fallback.
     */
    private const val CRC_ENVELOPE_MAGIC: Byte = 0x5B

    private fun wrapWithCrc32(payload: ByteArray): ByteArray {
        val crc = CRC32().apply { update(payload) }.value.toInt()
        val out = ByteArray(1 + 4 + payload.size)
        out[0] = CRC_ENVELOPE_MAGIC
        out[1] = ((crc ushr 24) and 0xFF).toByte()
        out[2] = ((crc ushr 16) and 0xFF).toByte()
        out[3] = ((crc ushr 8) and 0xFF).toByte()
        out[4] = (crc and 0xFF).toByte()
        payload.copyInto(out, 5)
        return out
    }

    private fun unwrapAndVerifyCrc32(bytes: ByteArray): ByteArray {
        if (bytes.size >= 6 && bytes[0] == CRC_ENVELOPE_MAGIC) {
            val expected = ((bytes[1].toInt() and 0xFF) shl 24) or
                ((bytes[2].toInt() and 0xFF) shl 16) or
                ((bytes[3].toInt() and 0xFF) shl 8) or
                (bytes[4].toInt() and 0xFF)
            val payload = bytes.copyOfRange(5, bytes.size)
            val actual = CRC32().apply { update(payload) }.value.toInt()
            require(actual == expected) { "Corrupted turn packet (checksum mismatch)" }
            return payload
        }
        return bytes
    }

    fun encode(state: MatchState, remainingBagTiles: List<Tile>): String {
        val seededBytes = SeededTurnCodec.tryEncodeCompressedBytes(state, remainingBagTiles)
        if (seededBytes != null) {
            val framed = wrapWithCrc32(seededBytes)
            val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(framed)
            return "$PREFIX_V3$b64"
        }
        // Unseeded fallback: wrap full protobuf with format tag 0x05 and compress with Zstd-22 / Deflate-9
        val proto = encodeProtoBytes(state, remainingBagTiles)
        val tagged = ByteArray(1 + proto.size)
        tagged[0] = 0x05
        proto.copyInto(tagged, 1)
        val zstdSmallest = CompactCompression.compressSmallest(tagged)
        val framed = wrapWithCrc32(zstdSmallest)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(framed)
        return "$PREFIX_V3$b64"
    }

    /** Explicit legacy v2 raw-deflate protobuf encoder retained for comparison and backward-compatibility tests. */
    internal fun encodeV2(state: MatchState, remainingBagTiles: List<Tile>): String {
        val compressed = deflate(encodeProtoBytes(state, remainingBagTiles))
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return "$PREFIX_V2$b64"
    }

    /**
     * Compact binary turn bytes for NFC HCE, QR, USB & UHF/Narrowband acoustic packets.
     * Uses CWT3 shared-seed bit-packed + Zstd-22 + CRC-32 whenever [MatchState.bagSeed] is present.
     */
    fun encodeCompressedProtoBytes(state: MatchState, remainingBagTiles: List<Tile>): ByteArray {
        val seeded = SeededTurnCodec.tryEncodeCompressedBytes(state, remainingBagTiles)
        if (seeded != null) {
            val framed = wrapWithCrc32(seeded)
            val out = ByteArray(1 + framed.size)
            out[0] = 0x03
            framed.copyInto(out, 1)
            return out
        }
        val proto = encodeProtoBytes(state, remainingBagTiles)
        val tagged = ByteArray(1 + proto.size)
        tagged[0] = 0x05
        proto.copyInto(tagged, 1)
        val best = CompactCompression.compressSmallest(tagged)
        val framed = wrapWithCrc32(best)
        val out = ByteArray(1 + framed.size)
        out[0] = 0x03
        framed.copyInto(out, 1)
        return out
    }

    fun decodeCompressedProtoBytes(compressed: ByteArray): DecodedTurn {
        if (compressed.size >= 2 && compressed[0] == 0x03.toByte()) {
            return decodeV3Bytes(compressed.copyOfRange(1, compressed.size))
        }
        return decodeProtoBytes(inflate(compressed))
    }

    private fun decodeV3Bytes(bytes: ByteArray): DecodedTurn {
        val compressed = unwrapAndVerifyCrc32(bytes)
        val raw = CompactCompression.decompress(compressed)
        require(raw.isNotEmpty()) { "Empty CWT3 payload" }
        return when (raw[0].toInt() and 0xFF) {
            3, 6, 7 -> SeededTurnCodec.decodeDecompressedBytes(raw)
            4, 5 -> decodeProtoBytes(raw.copyOfRange(1, raw.size))
            else -> throw IllegalArgumentException("Unsupported CWT3 inner version: ${raw[0].toInt() and 0xFF}")
        }
    }

    fun encodeProtoBytes(state: MatchState, remainingBagTiles: List<Tile>): ByteArray = ProtoWire.encode {
        val r = state.ruleset
        val topoBits = (if (r.topology.wrapHorizontal) 1 else 0) or (if (r.topology.wrapVertical) 2 else 0)
        writeString(1, state.matchId)
        writeString(2, r.id)
        writeString(3, r.name)
        writeUInt32(4, r.boardWidth)
        writeUInt32(5, r.boardHeight)
        writeUInt32(6, topoBits)
        writeUInt32(7, r.rackSize)
        writeUInt32(8, r.fullRackBonus, omitIfDefault = false)
        writeUInt32(9, r.minBagSizeForSwap)
        writeUInt32(10, r.scorelessTurnsMultiplier)
        writeUInt32(11, buildFlags(r))
        for (lang in r.languageCodes) writeString(12, lang)
        writeUInt32(13, state.activeSeatIndex)
        writeUInt32(14, state.turnNumber)
        writeUInt32(15, state.consecutiveScorelessTurns)
        writeUInt32(16, state.status.ordinal)
        writeSInt32(17, state.endCode?.ordinal ?: -1, omitIfDefault = false)
        writeString(18, state.endReason.orEmpty())
        if (state.resignedSeats.isNotEmpty()) {
            writePackedUInt32(19, state.resignedSeats.sorted())
        }
        for (s in state.seats.sortedBy { it.seatIndex }) {
            writeMessage(20) {
                writeUInt32(1, s.seatIndex)
                writeString(2, s.playerId)
                writeString(3, s.displayName)
                writeUInt32(4, s.kind.ordinal)
                writeUInt32(5, s.aiTier ?: 0)
                writeUInt32(6, s.aiStyle.ordinal)
                writeSInt32(7, state.scores[s.seatIndex] ?: 0)
                for (t in state.racks[s.seatIndex].orEmpty()) {
                    writeMessage(8) { writeTileProto(t) }
                }
            }
        }
        for (t in remainingBagTiles) {
            writeMessage(21) { writeTileProto(t) }
        }
        for ((c, b) in state.board.bonusSquares.entries
            .filter { it.value != BonusSquareType.NONE }
            .sortedWith(compareBy<Map.Entry<Coord, BonusSquareType>> { it.key.y }.thenBy { it.key.x })
        ) {
            writeMessage(22) {
                writeUInt32(1, c.x)
                writeUInt32(2, c.y)
                writeUInt32(3, b.ordinal)
            }
        }
        for (p in state.board.placedTiles.values
            .sortedWith(compareBy<PlacedTile> { it.placedOnTurn }.thenBy { it.coord.y }.thenBy { it.coord.x })
        ) {
            writeMessage(23) {
                writeUInt32(1, p.coord.x)
                writeUInt32(2, p.coord.y)
                writeUInt32(3, p.placedOnTurn)
                writeMessage(4) { writeTileProto(p.tile) }
            }
        }
        for (rec in state.turnHistory.takeLast(80)) {
            writeMessage(24) {
                val actionKind = when (rec.action) {
                    is TurnAction.PlayWords -> 0
                    is TurnAction.TileSwap -> 1
                    TurnAction.Pass -> 2
                    TurnAction.Resign -> 3
                }
                writeUInt32(1, rec.turnNumber)
                writeUInt32(2, rec.seatIndex)
                writeUInt32(3, actionKind)
                writeSInt32(4, rec.scoreDelta)
                for (fw in rec.formedWords) {
                    writeMessage(5) {
                        writeString(1, fw.word)
                        writeUInt32(2, fw.axis.ordinal)
                        writeSInt32(3, fw.score)
                        writeBool(4, fw.isReversed)
                        writeUInt32(5, fw.bidirectionalBonus.ordinal)
                    }
                }
                (rec.action as? TurnAction.PlayWords)?.let { play ->
                    for (pl in play.placements) {
                        writeMessage(6) {
                            writeUInt32(1, pl.coord.x)
                            writeUInt32(2, pl.coord.y)
                            writeUInt32(3, pl.tileId)
                            writeString(4, pl.assignedBlankSymbol.orEmpty())
                        }
                    }
                    for (ex in play.blankExchanges) {
                        writeMessage(7) {
                            writeUInt32(1, ex.boardCoord.x)
                            writeUInt32(2, ex.boardCoord.y)
                            writeUInt32(3, ex.rackTileId)
                        }
                    }
                }
            }
        }
        if (r.shiftyIntervalTurns in 2..12) {
            writeUInt32(25, r.shiftyIntervalTurns)
        }
        state.pendingBoardShift?.let { ps ->
            writeMessage(26) {
                writeUInt32(1, ps.axis.ordinal)
                writeUInt32(2, ps.index)
                writeUInt32(3, ps.direction.ordinal)
                writeUInt32(4, ps.triggerAfterTurnNumber)
                if (ps.kind != ShiftKind.LINE) writeUInt32(6, ps.kind.ordinal)
                if (ps.isRing) {
                    writeUInt32(7, ps.ringMinX)
                    writeUInt32(8, ps.ringMinY)
                    writeUInt32(9, ps.ringSize)
                }
            }
        }
        state.lastBoardShift?.let { ls ->
            writeMessage(27) {
                writeUInt32(1, ls.axis.ordinal)
                writeUInt32(2, ls.index)
                writeUInt32(3, ls.direction.ordinal)
                writeUInt32(4, ls.executedAfterTurnNumber)
                if (ls.movedTileCoords.isNotEmpty()) {
                    writePackedUInt32(
                        5,
                        ls.movedTileCoords
                            .sortedWith(compareBy<Coord> { it.y }.thenBy { it.x })
                            .map { ((it.y and 0xFFFF) shl 16) or (it.x and 0xFFFF) }
                    )
                }
                if (ls.kind != ShiftKind.LINE) writeUInt32(6, ls.kind.ordinal)
                if (ls.isRing) {
                    writeUInt32(7, ls.ringMinX)
                    writeUInt32(8, ls.ringMinY)
                    writeUInt32(9, ls.ringSize)
                }
            }
        }
        for (sh in state.shiftHistory.sortedBy { it.executedAfterTurnNumber }) {
            writeMessage(28) {
                writeUInt32(1, sh.axis.ordinal)
                writeUInt32(2, sh.index)
                writeUInt32(3, sh.direction.ordinal)
                writeUInt32(4, sh.executedAfterTurnNumber)
                if (sh.movedTileCoords.isNotEmpty()) {
                    writePackedUInt32(
                        5,
                        sh.movedTileCoords
                            .sortedWith(compareBy<Coord> { it.y }.thenBy { it.x })
                            .map { ((it.y and 0xFFFF) shl 16) or (it.x and 0xFFFF) }
                    )
                }
                if (sh.kind != ShiftKind.LINE) writeUInt32(6, sh.kind.ordinal)
                if (sh.isRing) {
                    writeUInt32(7, sh.ringMinX)
                    writeUInt32(8, sh.ringMinY)
                    writeUInt32(9, sh.ringSize)
                }
            }
        }
        state.pendingChallenge?.let { pc ->
            writeMessage(29) {
                writeUInt32(1, pc.turnNumber)
                writeUInt32(2, pc.moverSeatIndex)
                if (pc.placedCoords.isNotEmpty()) {
                    val flat = ArrayList<Int>(pc.placedCoords.size * 2)
                    for (c in pc.placedCoords) {
                        flat += c.x
                        flat += c.y
                    }
                    writePackedUInt32(3, flat)
                }
                for (t in pc.playedTiles) writeMessage(4) { writeTileProto(t) }
                for (t in pc.drawnReplacementTiles) writeMessage(5) { writeTileProto(t) }
                writeSInt32(6, pc.scoreDelta)
                for (w in pc.formedWords) writeString(7, w)
                for (w in pc.unverifiedWords) writeString(8, w)
                pc.boardBeforePlay?.let { bbp ->
                    writeBool(9, true)
                    for (p in bbp.placedTiles.values
                        .sortedWith(compareBy<PlacedTile> { it.placedOnTurn }.thenBy { it.coord.y }.thenBy { it.coord.x })
                    ) {
                        writeMessage(10) {
                            writeUInt32(1, p.coord.x)
                            writeUInt32(2, p.coord.y)
                            writeUInt32(3, p.placedOnTurn)
                            writeMessage(4) { writeTileProto(p.tile) }
                        }
                    }
                }
                pc.moverRackBeforePlay?.let { mrbp ->
                    writeBool(11, true)
                    for (t in mrbp) writeMessage(12) { writeTileProto(t) }
                }
                writeSInt32(13, pc.moverRackCountBeforePlay ?: -1, omitIfDefault = false)
                pc.pendingBoardShiftBeforePlay?.let { ps ->
                    writeMessage(14) {
                        writeUInt32(1, ps.axis.ordinal)
                        writeUInt32(2, ps.index)
                        writeUInt32(3, ps.direction.ordinal)
                        writeUInt32(4, ps.triggerAfterTurnNumber)
                        if (ps.kind != ShiftKind.LINE) writeUInt32(6, ps.kind.ordinal)
                        if (ps.isRing) {
                            writeUInt32(7, ps.ringMinX)
                            writeUInt32(8, ps.ringMinY)
                            writeUInt32(9, ps.ringSize)
                        }
                    }
                }
                pc.lastBoardShiftBeforePlay?.let { ls ->
                    writeMessage(15) {
                        writeUInt32(1, ls.axis.ordinal)
                        writeUInt32(2, ls.index)
                        writeUInt32(3, ls.direction.ordinal)
                        writeUInt32(4, ls.executedAfterTurnNumber)
                        if (ls.movedTileCoords.isNotEmpty()) {
                            writePackedUInt32(
                                5,
                                ls.movedTileCoords
                                    .sortedWith(compareBy<Coord> { it.y }.thenBy { it.x })
                                    .map { ((it.y and 0xFFFF) shl 16) or (it.x and 0xFFFF) }
                            )
                        }
                        if (ls.kind != ShiftKind.LINE) writeUInt32(6, ls.kind.ordinal)
                        if (ls.isRing) {
                            writeUInt32(7, ls.ringMinX)
                            writeUInt32(8, ls.ringMinY)
                            writeUInt32(9, ls.ringSize)
                        }
                    }
                }
                writeSInt32(16, pc.shiftHistorySizeBeforePlay ?: -1, omitIfDefault = false)
                pc.handicapGrantSeatIndex?.let { writeUInt32(17, it, omitIfDefault = false) }
                pc.handicapGrantTileId?.let { writeUInt32(18, it, omitIfDefault = false) }
                pc.handicapPrevTriggeredTurn?.let { writeUInt32(19, it, omitIfDefault = false) }
            }
        }
        // Word overrides and handicap state (fields 40-45). Older packets omit them and decode to the defaults.
        for (w in state.activeOverrides.addedWords.sorted()) writeString(40, w)
        for (w in state.activeOverrides.bannedWords.sorted()) writeString(41, w)
        writeString(42, state.activeOverrides.id)
        writeUInt32(43, r.handicapBlankDeficit)
        for ((seat, turn) in state.handicapLastTriggeredTurnBySeat.entries.sortedBy { it.key }) {
            writeMessage(44) {
                writeUInt32(1, seat)
                writeUInt32(2, turn)
            }
        }
        writeUInt32(45, state.nextHandicapTileId)
        // Match clock (fields 46-51). Untimed matches omit them and decode as untimed.
        val clock = r.matchClock
        if (clock.mode != MatchClockMode.NONE) {
            writeUInt32(46, clock.mode.ordinal, omitIfDefault = false)
            writeUInt32(47, clock.perTurnSeconds, omitIfDefault = false)
            writeUInt32(48, clock.chessTotalSeconds, omitIfDefault = false)
            writeUInt32(49, clock.overtimePolicy.ordinal, omitIfDefault = false)
            writeUInt32(50, clock.overtimePenaltyPerMinute, omitIfDefault = false)
            for ((seat, millis) in state.remainingClockMillis.entries.sortedBy { it.key }) {
                writeMessage(51) {
                    writeUInt32(1, seat, omitIfDefault = false)
                    writeSInt64(2, millis, omitIfDefault = false)
                }
            }
        }
        for (adj in state.scoreAdjustments) {
            writeMessage(52) {
                writeUInt32(1, adj.turnNumber, omitIfDefault = false)
                writeUInt32(2, adj.seatIndex, omitIfDefault = false)
                writeSInt32(3, adj.delta, omitIfDefault = false)
            }
        }
    }

    fun decodeProtoBytes(bytes: ByteArray): DecodedTurn {
        val reader = ProtoWire.ProtoReader(bytes)
        var matchId = ""
        var rulesetId = Ruleset.CLASSIC_ID
        var rulesetName = "Standard 15×15"
        var width = 15
        var height = 15
        var topoBits = 0
        var rackSize = 7
        var fullRackBonus = 50
        var minBagForSwap = 7
        var scorelessMult = 2
        var flags = 0
        val langCodes = ArrayList<String>()
        var activeSeatIndex = 0
        var turnNumber = 0
        var consecutiveScoreless = 0
        var status = MatchStatus.IN_PROGRESS
        var endCodeOrd = -1
        var endReason: String? = null
        val resignedSeats = LinkedHashSet<Int>()
        val seats = ArrayList<PlayerSeat>()
        val scores = LinkedHashMap<Int, Int>()
        val racks = LinkedHashMap<Int, List<Tile>>()
        val remainingBag = ArrayList<Tile>()
        val bonusSquares = LinkedHashMap<Coord, BonusSquareType>()
        val placedTiles = LinkedHashMap<Coord, PlacedTile>()
        val turnHistory = ArrayList<TurnRecord>()
        var shiftyIntervalTurns = 0
        var pendingBoardShift: ScheduledBoardShift? = null
        var lastBoardShift: ExecutedBoardShift? = null
        val shiftHistory = ArrayList<ExecutedBoardShift>()
        var rawPendingChallenge: PendingChallenge? = null
        var rawPendingChallengeBoardTiles: Map<Coord, PlacedTile>? = null
        val addedWords = LinkedHashSet<String>()
        val bannedWords = LinkedHashSet<String>()
        var overrideListId = ""
        var handicapBlankDeficit = 0
        val handicapLastTriggered = LinkedHashMap<Int, Int>()
        var nextHandicapTileId = 100_000
        var clockMode = MatchClockMode.NONE
        var clockPerTurnSeconds = MatchClockConfig().perTurnSeconds
        var clockChessTotalSeconds = MatchClockConfig().chessTotalSeconds
        var clockOvertimePolicy = MatchClockConfig().overtimePolicy
        var clockPenaltyPerMinute = MatchClockConfig().overtimePenaltyPerMinute
        val clockMillis = LinkedHashMap<Int, Long>()
        val scoreAdjustments = ArrayList<ScoreAdjustmentRecord>()

        val bonusTypes = BonusSquareType.entries
        val axes = Axis.entries
        val biBonuses = BidirectionalWordBonus.entries
        val shiftDirs = ShiftDirection.entries

        while (reader.hasRemaining()) {
            val tag = reader.readTag()
            val field = reader.fieldNumber(tag)
            val wire = reader.wireType(tag)
            when (field) {
                1 -> matchId = reader.readString()
                2 -> rulesetId = reader.readString()
                3 -> rulesetName = reader.readString()
                4 -> width = reader.readUInt32().coerceIn(4, 100)
                5 -> height = reader.readUInt32().coerceIn(4, 100)
                6 -> topoBits = reader.readUInt32()
                7 -> rackSize = reader.readUInt32().coerceIn(3, 12)
                8 -> fullRackBonus = reader.readUInt32().coerceAtLeast(0)
                9 -> minBagForSwap = reader.readUInt32().coerceAtLeast(1)
                10 -> scorelessMult = reader.readUInt32().coerceAtLeast(1)
                11 -> flags = reader.readUInt32()
                12 -> reader.readString().takeIf { it.isNotBlank() }?.let { langCodes += it }
                13 -> activeSeatIndex = reader.readUInt32()
                14 -> turnNumber = reader.readUInt32()
                15 -> consecutiveScoreless = reader.readUInt32()
                16 -> status = MatchStatus.entries.getOrElse(reader.readUInt32()) { MatchStatus.IN_PROGRESS }
                17 -> endCodeOrd = reader.readSInt32()
                18 -> endReason = reader.readString().ifBlank { null }
                40 -> reader.readString().takeIf { it.isNotBlank() }?.let { addedWords += it }
                41 -> reader.readString().takeIf { it.isNotBlank() }?.let { bannedWords += it }
                42 -> overrideListId = reader.readString()
                43 -> handicapBlankDeficit = reader.readUInt32()
                44 -> {
                    val sub = reader.readSubMessage()
                    var seat = 0
                    var turn = 0
                    while (sub.hasRemaining()) {
                        val t = sub.readTag()
                        when (sub.fieldNumber(t)) {
                            1 -> seat = sub.readUInt32()
                            2 -> turn = sub.readUInt32()
                            else -> sub.skipField(sub.wireType(t))
                        }
                    }
                    handicapLastTriggered[seat] = turn
                }
                45 -> nextHandicapTileId = reader.readUInt32()
                46 -> clockMode = MatchClockMode.entries.getOrElse(reader.readUInt32()) { MatchClockMode.NONE }
                47 -> clockPerTurnSeconds = reader.readUInt32().coerceIn(15, 300)
                48 -> clockChessTotalSeconds = reader.readUInt32().coerceIn(60, 7200)
                49 -> clockOvertimePolicy = ChessOvertimePolicy.entries.getOrElse(reader.readUInt32()) { clockOvertimePolicy }
                50 -> clockPenaltyPerMinute = reader.readUInt32().coerceIn(0, 1_000)
                51 -> {
                    val sub = reader.readSubMessage()
                    var seat = -1
                    var millis = 0L
                    while (sub.hasRemaining()) {
                        val t = sub.readTag()
                        when (sub.fieldNumber(t)) {
                            1 -> seat = sub.readUInt32()
                            2 -> millis = sub.readSInt64()
                            else -> sub.skipField(sub.wireType(t))
                        }
                    }
                    if (seat in 0 until 16) clockMillis[seat] = millis
                }
                52 -> {
                    val sub = reader.readSubMessage()
                    var turn = 0
                    var seat = 0
                    var delta = 0
                    while (sub.hasRemaining()) {
                        val t = sub.readTag()
                        when (sub.fieldNumber(t)) {
                            1 -> turn = sub.readUInt32()
                            2 -> seat = sub.readUInt32()
                            3 -> delta = sub.readSInt32()
                            else -> sub.skipField(sub.wireType(t))
                        }
                    }
                    scoreAdjustments += ScoreAdjustmentRecord(turn, seat, delta)
                }
                19 -> {
                    val tmp = ArrayList<Int>()
                    if (wire == ProtoWire.WIRE_LENGTH_DELIMITED) reader.readPackedUInt32(tmp)
                    else tmp += reader.readUInt32()
                    resignedSeats.addAll(tmp)
                }
                20 -> {
                    val sub = reader.readSubMessage()
                    var seatIdx = 0
                    var playerId = ""
                    var displayName = ""
                    var kind = PlayerKind.HUMAN
                    var aiTier = 0
                    var aiStyle = AiStyle.BALANCED
                    var score = 0
                    val rack = ArrayList<Tile>()
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> seatIdx = sub.readUInt32()
                            2 -> playerId = sub.readString()
                            3 -> displayName = sub.readString()
                            4 -> kind = PlayerKind.entries.getOrElse(sub.readUInt32()) { PlayerKind.HUMAN }
                            5 -> aiTier = sub.readUInt32()
                            6 -> aiStyle = AiStyle.entries.getOrElse(sub.readUInt32()) { AiStyle.BALANCED }
                            7 -> score = sub.readSInt32()
                            8 -> rack += readTileProto(sub.readSubMessage())
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    seats += PlayerSeat(
                        seatIndex = seatIdx,
                        playerId = playerId,
                        displayName = displayName.ifBlank { "Player ${seatIdx + 1}" },
                        kind = kind,
                        aiTier = if (kind == PlayerKind.AI) aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL) else null,
                        aiStyle = aiStyle
                    )
                    scores[seatIdx] = score
                    racks[seatIdx] = rack
                }
                21 -> remainingBag += readTileProto(reader.readSubMessage())
                22 -> {
                    val sub = reader.readSubMessage()
                    var cx = 0
                    var cy = 0
                    var bt = BonusSquareType.NONE
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> cx = sub.readUInt32()
                            2 -> cy = sub.readUInt32()
                            3 -> bt = bonusTypes.getOrElse(sub.readUInt32()) { BonusSquareType.NONE }
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    if (bt != BonusSquareType.NONE) bonusSquares[Coord(cx, cy)] = bt
                }
                23 -> {
                    val sub = reader.readSubMessage()
                    var cx = 0
                    var cy = 0
                    var turn = 1
                    var tile = Tile(0, "A", 1)
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> cx = sub.readUInt32()
                            2 -> cy = sub.readUInt32()
                            3 -> turn = sub.readUInt32()
                            4 -> tile = readTileProto(sub.readSubMessage())
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    val coord = Coord(cx, cy)
                    placedTiles[coord] = PlacedTile(coord, tile, turn)
                }
                24 -> {
                    val sub = reader.readSubMessage()
                    var tNum = 1
                    var seatIdx = 0
                    var actionKind = 0
                    var delta = 0
                    val words = ArrayList<FormedWord>()
                    val placements = ArrayList<TilePlacementInput>()
                    val blankExchanges = ArrayList<BlankExchange>()
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> tNum = sub.readUInt32()
                            2 -> seatIdx = sub.readUInt32()
                            3 -> actionKind = sub.readUInt32()
                            4 -> delta = sub.readSInt32()
                            5 -> {
                                val ws = sub.readSubMessage()
                                var wText = ""
                                var axis = Axis.HORIZONTAL
                                var wScore = 0
                                var isRev = false
                                var bi = BidirectionalWordBonus.NONE
                                while (ws.hasRemaining()) {
                                    val wt = ws.readTag()
                                    when (ws.fieldNumber(wt)) {
                                        1 -> wText = ws.readString()
                                        2 -> axis = axes.getOrElse(ws.readUInt32()) { Axis.HORIZONTAL }
                                        3 -> wScore = ws.readSInt32()
                                        4 -> isRev = ws.readBool()
                                        5 -> bi = biBonuses.getOrElse(ws.readUInt32()) { BidirectionalWordBonus.NONE }
                                        else -> ws.skipField(ws.wireType(wt))
                                    }
                                }
                                words += FormedWord(
                                    word = wText,
                                    axis = axis,
                                    coords = emptyList(),
                                    score = wScore,
                                    isReversed = isRev,
                                    bidirectionalBonus = bi
                                )
                            }
                            6 -> {
                                val ps = sub.readSubMessage()
                                var px = 0
                                var py = 0
                                var pid = 0
                                var assigned: String? = null
                                while (ps.hasRemaining()) {
                                    val pt = ps.readTag()
                                    when (ps.fieldNumber(pt)) {
                                        1 -> px = ps.readUInt32()
                                        2 -> py = ps.readUInt32()
                                        3 -> pid = ps.readUInt32()
                                        4 -> assigned = ps.readString().ifEmpty { null }
                                        else -> ps.skipField(ps.wireType(pt))
                                    }
                                }
                                placements += TilePlacementInput(Coord(px, py), pid, assigned)
                            }
                            7 -> {
                                val bs = sub.readSubMessage()
                                var bx = 0
                                var by = 0
                                var rid = 0
                                while (bs.hasRemaining()) {
                                    val bt = bs.readTag()
                                    when (bs.fieldNumber(bt)) {
                                        1 -> bx = bs.readUInt32()
                                        2 -> by = bs.readUInt32()
                                        3 -> rid = bs.readUInt32()
                                        else -> bs.skipField(bs.wireType(bt))
                                    }
                                }
                                blankExchanges += BlankExchange(Coord(bx, by), rid)
                            }
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    val action: TurnAction = when (actionKind) {
                        0 -> TurnAction.PlayWords(placements, blankExchanges = blankExchanges)
                        1 -> TurnAction.TileSwap(emptyList())
                        3 -> TurnAction.Resign
                        else -> TurnAction.Pass
                    }
                    turnHistory += TurnRecord(
                        turnNumber = tNum,
                        seatIndex = seatIdx,
                        playerId = "seat-$seatIdx",
                        action = action,
                        formedWords = words,
                        scoreDelta = delta,
                        timestampEpochMs = System.currentTimeMillis()
                    )
                }
                25 -> {
                    val v = reader.readUInt32()
                    shiftyIntervalTurns = if (v in 2..12) v else 0
                }
                26 -> {
                    val sub = reader.readSubMessage()
                    var ax = Axis.HORIZONTAL
                    var idx = 0
                    var dir = ShiftDirection.LEFT
                    var trig = 3
                    var kind = ShiftKind.LINE
                    var rx = 0
                    var ry = 0
                    var rs = 0
                    val shiftKinds = ShiftKind.entries
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> ax = axes.getOrElse(sub.readUInt32()) { Axis.HORIZONTAL }
                            2 -> idx = sub.readUInt32()
                            3 -> dir = shiftDirs.getOrElse(sub.readUInt32()) { ShiftDirection.LEFT }
                            4 -> trig = sub.readUInt32()
                            6 -> kind = shiftKinds.getOrElse(sub.readUInt32()) { ShiftKind.LINE }
                            7 -> rx = sub.readUInt32()
                            8 -> ry = sub.readUInt32()
                            9 -> rs = sub.readUInt32()
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    pendingBoardShift = ScheduledBoardShift(ax, idx, dir, trig, kind, rx, ry, rs)
                }
                27 -> {
                    val sub = reader.readSubMessage()
                    var ax = Axis.HORIZONTAL
                    var idx = 0
                    var dir = ShiftDirection.LEFT
                    var execTurn = 0
                    val moved = LinkedHashSet<Coord>()
                    var kind = ShiftKind.LINE
                    var rx = 0
                    var ry = 0
                    var rs = 0
                    val shiftKinds = ShiftKind.entries
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> ax = axes.getOrElse(sub.readUInt32()) { Axis.HORIZONTAL }
                            2 -> idx = sub.readUInt32()
                            3 -> dir = shiftDirs.getOrElse(sub.readUInt32()) { ShiftDirection.LEFT }
                            4 -> execTurn = sub.readUInt32()
                            5 -> {
                                val packedList = ArrayList<Int>()
                                sub.readPackedUInt32(packedList)
                                for (packed in packedList) {
                                    moved += Coord(packed and 0xFFFF, (packed ushr 16) and 0xFFFF)
                                }
                            }
                            6 -> kind = shiftKinds.getOrElse(sub.readUInt32()) { ShiftKind.LINE }
                            7 -> rx = sub.readUInt32()
                            8 -> ry = sub.readUInt32()
                            9 -> rs = sub.readUInt32()
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    lastBoardShift = ExecutedBoardShift(ax, idx, dir, execTurn, moved, kind, rx, ry, rs)
                }
                28 -> {
                    val sub = reader.readSubMessage()
                    var ax = Axis.HORIZONTAL
                    var idx = 0
                    var dir = ShiftDirection.LEFT
                    var execTurn = 0
                    val moved = LinkedHashSet<Coord>()
                    var kind = ShiftKind.LINE
                    var rx = 0
                    var ry = 0
                    var rs = 0
                    val shiftKinds = ShiftKind.entries
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> ax = axes.getOrElse(sub.readUInt32()) { Axis.HORIZONTAL }
                            2 -> idx = sub.readUInt32()
                            3 -> dir = shiftDirs.getOrElse(sub.readUInt32()) { ShiftDirection.LEFT }
                            4 -> execTurn = sub.readUInt32()
                            5 -> {
                                val packedList = ArrayList<Int>()
                                sub.readPackedUInt32(packedList)
                                for (packed in packedList) {
                                    moved += Coord(packed and 0xFFFF, (packed ushr 16) and 0xFFFF)
                                }
                            }
                            6 -> kind = shiftKinds.getOrElse(sub.readUInt32()) { ShiftKind.LINE }
                            7 -> rx = sub.readUInt32()
                            8 -> ry = sub.readUInt32()
                            9 -> rs = sub.readUInt32()
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    shiftHistory += ExecutedBoardShift(ax, idx, dir, execTurn, moved, kind, rx, ry, rs)
                }
                29 -> {
                    val sub = reader.readSubMessage()
                    var pcTurn = 0
                    var pcMover = 0
                    val pcFlatCoords = ArrayList<Int>()
                    val pcPlayedTiles = ArrayList<Tile>()
                    val pcDrawnTiles = ArrayList<Tile>()
                    var pcScoreDelta = 0
                    val pcFormedWords = ArrayList<String>()
                    val pcUnverifiedWords = ArrayList<String>()
                    var hasBoardBefore = false
                    val boardBeforePlaced = LinkedHashMap<Coord, PlacedTile>()
                    var hasRackBefore = false
                    val rackBefore = ArrayList<Tile>()
                    var rackCountBefore: Int? = null
                    var pendingShiftBefore: ScheduledBoardShift? = null
                    var lastShiftBefore: ExecutedBoardShift? = null
                    var shiftHistSizeBefore: Int? = null
                    var handicapGrantSeat: Int? = null
                    var handicapGrantTile: Int? = null
                    var handicapPrevTriggered: Int? = null
                    val shiftKinds = ShiftKind.entries
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        val sw = sub.wireType(st)
                        when (sub.fieldNumber(st)) {
                            1 -> pcTurn = sub.readUInt32()
                            2 -> pcMover = sub.readUInt32()
                            3 -> {
                                if (sw == ProtoWire.WIRE_LENGTH_DELIMITED) sub.readPackedUInt32(pcFlatCoords)
                                else pcFlatCoords += sub.readUInt32()
                            }
                            4 -> pcPlayedTiles += readTileProto(sub.readSubMessage())
                            5 -> pcDrawnTiles += readTileProto(sub.readSubMessage())
                            6 -> pcScoreDelta = sub.readSInt32()
                            7 -> pcFormedWords += sub.readString()
                            8 -> pcUnverifiedWords += sub.readString()
                            9 -> hasBoardBefore = sub.readBool()
                            10 -> {
                                val ps = sub.readSubMessage()
                                var cx = 0
                                var cy = 0
                                var turn = 1
                                var tile = Tile(0, "A", 1)
                                while (ps.hasRemaining()) {
                                    val pt = ps.readTag()
                                    when (ps.fieldNumber(pt)) {
                                        1 -> cx = ps.readUInt32()
                                        2 -> cy = ps.readUInt32()
                                        3 -> turn = ps.readUInt32()
                                        4 -> tile = readTileProto(ps.readSubMessage())
                                        else -> ps.skipField(ps.wireType(pt))
                                    }
                                }
                                val coord = Coord(cx, cy)
                                boardBeforePlaced[coord] = PlacedTile(coord, tile, turn)
                            }
                            11 -> hasRackBefore = sub.readBool()
                            12 -> rackBefore += readTileProto(sub.readSubMessage())
                            13 -> {
                                val v = sub.readSInt32()
                                rackCountBefore = if (v >= 0) v else null
                            }
                            14 -> {
                                val ps = sub.readSubMessage()
                                var ax = Axis.HORIZONTAL
                                var idx = 0
                                var dir = ShiftDirection.LEFT
                                var trig = 3
                                var kind = ShiftKind.LINE
                                var rx = 0
                                var ry = 0
                                var rs = 0
                                while (ps.hasRemaining()) {
                                    val pt = ps.readTag()
                                    when (ps.fieldNumber(pt)) {
                                        1 -> ax = axes.getOrElse(ps.readUInt32()) { Axis.HORIZONTAL }
                                        2 -> idx = ps.readUInt32()
                                        3 -> dir = shiftDirs.getOrElse(ps.readUInt32()) { ShiftDirection.LEFT }
                                        4 -> trig = ps.readUInt32()
                                        6 -> kind = shiftKinds.getOrElse(ps.readUInt32()) { ShiftKind.LINE }
                                        7 -> rx = ps.readUInt32()
                                        8 -> ry = ps.readUInt32()
                                        9 -> rs = ps.readUInt32()
                                        else -> ps.skipField(ps.wireType(pt))
                                    }
                                }
                                pendingShiftBefore = ScheduledBoardShift(ax, idx, dir, trig, kind, rx, ry, rs)
                            }
                            15 -> {
                                val ls = sub.readSubMessage()
                                var ax = Axis.HORIZONTAL
                                var idx = 0
                                var dir = ShiftDirection.LEFT
                                var execTurn = 0
                                val moved = LinkedHashSet<Coord>()
                                var kind = ShiftKind.LINE
                                var rx = 0
                                var ry = 0
                                var rs = 0
                                while (ls.hasRemaining()) {
                                    val lt = ls.readTag()
                                    when (ls.fieldNumber(lt)) {
                                        1 -> ax = axes.getOrElse(ls.readUInt32()) { Axis.HORIZONTAL }
                                        2 -> idx = ls.readUInt32()
                                        3 -> dir = shiftDirs.getOrElse(ls.readUInt32()) { ShiftDirection.LEFT }
                                        4 -> execTurn = ls.readUInt32()
                                        5 -> {
                                            val packedList = ArrayList<Int>()
                                            ls.readPackedUInt32(packedList)
                                            for (packed in packedList) {
                                                moved += Coord(packed and 0xFFFF, (packed ushr 16) and 0xFFFF)
                                            }
                                        }
                                        6 -> kind = shiftKinds.getOrElse(ls.readUInt32()) { ShiftKind.LINE }
                                        7 -> rx = ls.readUInt32()
                                        8 -> ry = ls.readUInt32()
                                        9 -> rs = ls.readUInt32()
                                        else -> ls.skipField(ls.wireType(lt))
                                    }
                                }
                                lastShiftBefore = ExecutedBoardShift(ax, idx, dir, execTurn, moved, kind, rx, ry, rs)
                            }
                            16 -> {
                                val v = sub.readSInt32()
                                shiftHistSizeBefore = if (v >= 0) v else null
                            }
                            17 -> handicapGrantSeat = sub.readUInt32()
                            18 -> handicapGrantTile = sub.readUInt32()
                            19 -> handicapPrevTriggered = sub.readUInt32()
                            else -> sub.skipField(sw)
                        }
                    }
                    val pcCoords = ArrayList<Coord>(pcFlatCoords.size / 2)
                    var ci = 0
                    while (ci + 1 < pcFlatCoords.size) {
                        pcCoords += Coord(pcFlatCoords[ci], pcFlatCoords[ci + 1])
                        ci += 2
                    }
                    rawPendingChallenge = PendingChallenge(
                        turnNumber = pcTurn,
                        moverSeatIndex = pcMover,
                        placedCoords = pcCoords,
                        playedTiles = pcPlayedTiles,
                        drawnReplacementTiles = pcDrawnTiles,
                        scoreDelta = pcScoreDelta,
                        formedWords = pcFormedWords,
                        unverifiedWords = pcUnverifiedWords,
                        moverRackBeforePlay = if (hasRackBefore) rackBefore else null,
                        moverRackCountBeforePlay = rackCountBefore,
                        pendingBoardShiftBeforePlay = pendingShiftBefore,
                        lastBoardShiftBeforePlay = lastShiftBefore,
                        shiftHistorySizeBeforePlay = shiftHistSizeBefore,
                        handicapGrantSeatIndex = handicapGrantSeat,
                        handicapGrantTileId = handicapGrantTile,
                        handicapPrevTriggeredTurn = handicapPrevTriggered
                    )
                    rawPendingChallengeBoardTiles = if (hasBoardBefore) boardBeforePlaced else null
                }
                else -> reader.skipField(wire)
            }
        }

        val sortedSeats = seats.sortedBy { it.seatIndex }
        require(sortedSeats.isNotEmpty()) { "Turn packet has no players" }
        requireContiguousSeats(sortedSeats)
        require(activeSeatIndex in sortedSeats.indices) { "Turn packet has an invalid active seat" }
        val seatIdByIndex = sortedSeats.associate { it.seatIndex to it.playerId }
        val fixedHistory = turnHistory.map { rec ->
            rec.copy(playerId = seatIdByIndex[rec.seatIndex] ?: rec.playerId)
        }
        val topology = BoardTopology(
            wrapHorizontal = (topoBits and 1) != 0,
            wrapVertical = (topoBits and 2) != 0
        )
        val ruleset = Ruleset(
            id = rulesetId.ifBlank { Ruleset.CLASSIC_ID },
            name = rulesetName.ifBlank { "Standard 15×15" },
            boardWidth = width,
            boardHeight = height,
            topology = topology,
            languageCodes = langCodes.ifEmpty { listOf("en") },
            rackSize = rackSize,
            fullRackBonus = fullRackBonus,
            minBagSizeForSwap = minBagForSwap,
            scorelessTurnsMultiplier = scorelessMult,
            freePlayHonorRules = (flags and FLAG_FREE_PLAY) != 0,
            challengePolicy = when {
                (flags and FLAG_CHALLENGE_FIVE_PT) != 0 -> ChallengePolicy.FIVE_POINT_PENALTY
                (flags and FLAG_CHALLENGE_DOUBLE) != 0 -> ChallengePolicy.DOUBLE_CHALLENGE
                else -> ChallengePolicy.NONE
            },
            allowReverseHorizontal = (flags and FLAG_REV_H) != 0,
            allowReverseVertical = (flags and FLAG_REV_V) != 0,
            doubleBidirectionalWords = (flags and FLAG_BIDIR_DOUBLE) != 0,
            triplePalindromeWords = (flags and FLAG_PALINDROME_TRIPLE) != 0,
            allowStealBlank = (flags and FLAG_STEAL_BLANK) != 0,
            mysteryBonusSquares = (flags and FLAG_MYSTERY_BONUS) != 0,
            shiftyIntervalTurns = shiftyIntervalTurns,
            shiftyLineShiftsEnabled = (flags and FLAG_SHIFTY_NO_LINES) == 0,
            shiftyRingRotationEnabled = (flags and FLAG_SHIFTY_RING) != 0,
            shiftyRingCenterOnly = (flags and FLAG_SHIFTY_RING_CENTER) != 0,
            wordOverrides = WordOverrideList(
                id = overrideListId.ifBlank { "default" },
                name = "Default",
                addedWords = addedWords,
                bannedWords = bannedWords
            ),
            handicapBlankDeficit = handicapBlankDeficit,
            matchClock = MatchClockConfig(
                mode = clockMode,
                perTurnSeconds = clockPerTurnSeconds,
                chessTotalSeconds = clockChessTotalSeconds,
                overtimePolicy = clockOvertimePolicy,
                overtimePenaltyPerMinute = clockPenaltyPerMinute
            )
        )
        val board = Board(
            width = width,
            height = height,
            topology = topology,
            startZone = StartZone.forDimensions(width, height),
            bonusSquares = bonusSquares,
            placedTiles = placedTiles
        )
        val pendingChallenge = rawPendingChallenge?.let { pc ->
            val beforeTiles = rawPendingChallengeBoardTiles
            if (beforeTiles != null) pc.copy(boardBeforePlay = board.copy(placedTiles = beforeTiles)) else pc
        }
        val rackCounts = sortedSeats.associate { it.seatIndex to (racks[it.seatIndex]?.size ?: 0) }
        val state = MatchState(
            matchId = matchId.ifBlank { "msg-${System.currentTimeMillis()}" },
            ruleset = ruleset,
            board = board,
            seats = sortedSeats,
            scores = scores,
            racks = racks,
            rackCounts = rackCounts,
            remainingBagCount = remainingBag.size,
            activeSeatIndex = activeSeatIndex.coerceIn(0, sortedSeats.lastIndex),
            turnNumber = turnNumber,
            consecutiveScorelessTurns = consecutiveScoreless,
            resignedSeats = resignedSeats,
            turnHistory = fixedHistory,
            status = status,
            endReason = endReason,
            endCode = endCodeOrd.takeIf { it >= 0 }?.let { MatchEndCode.entries.getOrNull(it) },
            pendingChallenge = pendingChallenge,
            pendingBoardShift = pendingBoardShift,
            lastBoardShift = lastBoardShift,
            shiftHistory = if (shiftHistory.isNotEmpty()) shiftHistory else listOfNotNull(lastBoardShift),
            handicapLastTriggeredTurnBySeat = handicapLastTriggered,
            nextHandicapTileId = nextHandicapTileId,
            remainingClockMillis = if (clockMode != MatchClockMode.NONE) clockMillis else emptyMap(),
            scoreAdjustments = scoreAdjustments
        )
        return DecodedTurn(state = state, remainingBagTiles = remainingBag)
    }

    fun decode(raw: String): DecodedTurn {
        val code = extractCode(raw) ?: throw IllegalArgumentException("Missing $PREFIX_V3, $PREFIX_V2, or $PREFIX_V1 turn code")
        return when {
            code.startsWith(PREFIX_V3) -> {
                val compressed = Base64.getUrlDecoder().decode(code.removePrefix(PREFIX_V3))
                decodeV3Bytes(compressed)
            }
            code.startsWith(PREFIX_V2) -> {
                val compressed = Base64.getUrlDecoder().decode(code.removePrefix(PREFIX_V2))
                decodeProtoBytes(inflate(compressed))
            }
            code.startsWith(PREFIX_V1) -> decodeLegacyV1(code)
            else -> throw IllegalArgumentException("Unsupported turn code prefix")
        }
    }

    /** Legacy v1 text encoder retained for backward-compatibility tests. */
    internal fun encodeLegacyV1(state: MatchState, remainingBagTiles: List<Tile>): String {
        val r = state.ruleset
        val flags = buildFlags(r)
        val lines = buildList {
            add("1")
            add(esc(state.matchId))
            add(esc(r.id))
            add(esc(r.name))
            add(
                listOf(
                    r.boardWidth,
                    r.boardHeight,
                    if (r.topology.wrapHorizontal) 1 else 0,
                    if (r.topology.wrapVertical) 1 else 0,
                    r.rackSize,
                    r.fullRackBonus,
                    r.minBagSizeForSwap,
                    r.scorelessTurnsMultiplier,
                    flags,
                    state.activeSeatIndex,
                    state.turnNumber,
                    state.consecutiveScorelessTurns,
                    state.status.ordinal,
                    state.endCode?.ordinal ?: -1
                ).joinToString(",")
            )
            add(r.languageCodes.joinToString(",") { esc(it) })
            add(esc(state.endReason.orEmpty()))
            add(state.resignedSeats.sorted().joinToString(","))
            add(
                state.seats.sortedBy { it.seatIndex }.joinToString(";") { s ->
                    listOf(
                        s.seatIndex.toString(),
                        esc(s.playerId),
                        esc(s.displayName),
                        s.kind.ordinal.toString(),
                        (s.aiTier ?: -1).toString(),
                        s.aiStyle.ordinal.toString()
                    ).joinToString(",")
                }
            )
            add(state.seats.sortedBy { it.seatIndex }.joinToString(",") { "${it.seatIndex}:${state.scores[it.seatIndex] ?: 0}" })
            add(
                state.seats.sortedBy { it.seatIndex }.joinToString(";") { s ->
                    val tiles = state.racks[s.seatIndex].orEmpty()
                    "${s.seatIndex}=" + tiles.joinToString("~") { encodeTileLegacy(it) }
                }
            )
            add(remainingBagTiles.joinToString("~") { encodeTileLegacy(it) })
            add(
                state.board.bonusSquares.entries
                    .filter { it.value != BonusSquareType.NONE }
                    .sortedWith(compareBy({ it.key.y }, { it.key.x }))
                    .joinToString(";") { (c, b) -> "${c.x},${c.y},${b.ordinal}" }
            )
            add(
                state.board.placedTiles.values
                    .sortedWith(compareBy({ it.placedOnTurn }, { it.coord.y }, { it.coord.x }))
                    .joinToString(";") { p ->
                        listOf(
                            p.coord.x.toString(),
                            p.coord.y.toString(),
                            p.placedOnTurn.toString(),
                            p.tile.id.toString(),
                            esc(p.tile.symbol),
                            p.tile.points.toString(),
                            if (p.tile.isBlank) "1" else "0",
                            esc(p.tile.assignedBlankSymbol.orEmpty())
                        ).joinToString(",")
                    }
            )
            val historyTail = state.turnHistory.takeLast(80)
            add(
                historyTail.joinToString(";") { rec ->
                    val kindCode = when (rec.action) {
                        is TurnAction.PlayWords -> "P"
                        is TurnAction.TileSwap -> "S"
                        TurnAction.Pass -> "X"
                        TurnAction.Resign -> "R"
                    }
                    val wordsEnc = rec.formedWords.joinToString("~") { fw ->
                        "${esc(fw.word)}:${fw.axis.ordinal}:${fw.score}:${if (fw.isReversed) 1 else 0}:${fw.bidirectionalBonus.ordinal}"
                    }
                    val placementsEnc = (rec.action as? TurnAction.PlayWords)?.placements.orEmpty()
                        .joinToString("~") { "${it.coord.x}.${it.coord.y}.${it.tileId}.${esc(it.assignedBlankSymbol.orEmpty())}" }
                    listOf(
                        rec.turnNumber.toString(),
                        rec.seatIndex.toString(),
                        kindCode,
                        rec.scoreDelta.toString(),
                        wordsEnc,
                        placementsEnc
                    ).joinToString(",")
                }
            )
        }
        val rawBytes = lines.joinToString("\n").toByteArray(Charsets.UTF_8)
        val compressed = deflate(rawBytes)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return "$PREFIX_V1$b64"
    }

    private fun decodeLegacyV1(code: String): DecodedTurn {
        val payloadB64 = code.removePrefix(PREFIX_V1)
        val compressed = Base64.getUrlDecoder().decode(payloadB64)
        val text = String(inflate(compressed), Charsets.UTF_8)
        val lines = text.split("\n")
        require(lines.size >= 15) { "Truncated turn payload (${lines.size} lines)" }
        require(lines[0] == "1") { "Unsupported turn packet version: ${lines[0]}" }

        val matchId = unesc(lines[1]).ifBlank { "sms-${System.currentTimeMillis()}" }
        val rulesetId = unesc(lines[2]).ifBlank { Ruleset.CLASSIC_ID }
        val rulesetName = unesc(lines[3]).ifBlank { "Standard 15×15" }

        val nums = lines[4].split(",").map { it.toInt() }
        require(nums.size >= 14) { "Invalid turn header" }
        val width = nums[0].coerceIn(4, 100)
        val height = nums[1].coerceIn(4, 100)
        val topology = BoardTopology(wrapHorizontal = nums[2] == 1, wrapVertical = nums[3] == 1)
        val rackSize = nums[4].coerceIn(3, 12)
        val fullRackBonus = nums[5].coerceAtLeast(0)
        val minBagForSwap = nums[6].coerceAtLeast(1)
        val scorelessMult = nums[7].coerceAtLeast(1)
        val flags = nums[8]
        val activeSeatIndex = nums[9]
        val turnNumber = nums[10]
        val consecutiveScoreless = nums[11]
        val status = MatchStatus.entries.getOrElse(nums[12]) { MatchStatus.IN_PROGRESS }
        val endCode = nums[13].takeIf { it >= 0 }?.let { MatchEndCode.entries.getOrNull(it) }

        val langCodes = lines[5].split(",").map { unesc(it) }.filter { it.isNotBlank() }.ifEmpty { listOf("en") }
        val endReason = unesc(lines[6]).takeIf { it.isNotBlank() }
        val resignedSeats = lines[7].split(",").mapNotNull { it.toIntOrNull() }.toSet()

        val seats = lines[8].split(";").filter { it.isNotBlank() }.map { item ->
            val p = item.split(",")
            val seatIdx = p[0].toInt()
            val playerId = unesc(p[1])
            val displayName = unesc(p[2]).ifBlank { "Player ${seatIdx + 1}" }
            val kind = PlayerKind.entries.getOrElse(p[3].toInt()) { PlayerKind.HUMAN }
            val aiTier = p[4].toInt().takeIf { it in 1..PlayerSeat.MAX_AI_LEVEL }
            val aiStyle = AiStyle.entries.getOrElse(p.getOrNull(5)?.toIntOrNull() ?: 0) { AiStyle.BALANCED }
            PlayerSeat(
                seatIndex = seatIdx,
                playerId = playerId,
                displayName = displayName,
                kind = kind,
                aiTier = if (kind == PlayerKind.AI) (aiTier ?: 5) else null,
                aiStyle = aiStyle
            )
        }.sortedBy { it.seatIndex }
        require(seats.isNotEmpty()) { "Turn packet has no players" }

        val scores = mutableMapOf<Int, Int>()
        lines[9].split(",").filter { it.isNotBlank() }.forEach { pair ->
            val kv = pair.split(":")
            if (kv.size == 2) scores[kv[0].toInt()] = kv[1].toInt()
        }
        for (s in seats) scores.putIfAbsent(s.seatIndex, 0)

        val racks = mutableMapOf<Int, List<Tile>>()
        lines[10].split(";").filter { it.isNotBlank() }.forEach { entry ->
            val eq = entry.indexOf('=')
            if (eq > 0) {
                val seatIdx = entry.substring(0, eq).toInt()
                val tileStr = entry.substring(eq + 1)
                val tiles = if (tileStr.isBlank()) emptyList() else tileStr.split("~").filter { it.isNotBlank() }.map { decodeTileLegacy(it) }
                racks[seatIdx] = tiles
            }
        }
        for (s in seats) racks.putIfAbsent(s.seatIndex, emptyList())
        val rackCounts = seats.associate { it.seatIndex to (racks[it.seatIndex]?.size ?: 0) }

        val remainingBag = if (lines[11].isBlank()) emptyList()
        else lines[11].split("~").filter { it.isNotBlank() }.map { decodeTileLegacy(it) }

        val bonusSquares = buildMap {
            lines[12].split(";").filter { it.isNotBlank() }.forEach { entry ->
                val p = entry.split(",")
                if (p.size == 3) {
                    val b = BonusSquareType.entries.getOrNull(p[2].toInt())
                    if (b != null) put(Coord(p[0].toInt(), p[1].toInt()), b)
                }
            }
        }

        val placedTiles = buildMap {
            lines[13].split(";").filter { it.isNotBlank() }.forEach { entry ->
                val p = entry.split(",")
                if (p.size >= 8) {
                    val c = Coord(p[0].toInt(), p[1].toInt())
                    val isBlank = p[6] == "1"
                    val assigned = unesc(p[7]).takeIf { it.isNotEmpty() }
                    put(
                        c,
                        PlacedTile(
                            coord = c,
                            tile = Tile(
                                id = p[3].toInt(),
                                symbol = if (isBlank) "" else unesc(p[4]),
                                points = if (isBlank) 0 else p[5].toInt(),
                                isBlank = isBlank,
                                assignedBlankSymbol = assigned
                            ),
                            placedOnTurn = p[2].toInt()
                        )
                    )
                }
            }
        }

        val turnHistory = lines[14].split(";").filter { it.isNotBlank() }.mapNotNull { entry ->
            val p = entry.split(",")
            if (p.size < 4) return@mapNotNull null
            val tNum = p[0].toInt()
            val seatIdx = p[1].toInt()
            val kindCode = p[2]
            val delta = p[3].toInt()
            val wordsRaw = p.getOrNull(4).orEmpty()
            val placementsRaw = p.getOrNull(5).orEmpty()
            val placements = if (placementsRaw.isBlank()) emptyList() else {
                placementsRaw.split("~").filter { it.isNotBlank() }.mapNotNull { pl ->
                    val segs = pl.split(".")
                    if (segs.size < 3) return@mapNotNull null
                    TilePlacementInput(
                        coord = Coord(segs[0].toInt(), segs[1].toInt()),
                        tileId = segs[2].toInt(),
                        assignedBlankSymbol = segs.getOrNull(3)?.let { unesc(it) }?.takeIf { it.isNotEmpty() }
                    )
                }
            }
            val formedWords = if (wordsRaw.isBlank()) emptyList() else {
                wordsRaw.split("~").filter { it.isNotBlank() }.mapNotNull { w ->
                    val segs = w.split(":")
                    if (segs.size < 3) return@mapNotNull null
                    FormedWord(
                        word = unesc(segs[0]),
                        axis = Axis.entries.getOrElse(segs[1].toInt()) { Axis.HORIZONTAL },
                        coords = emptyList(),
                        score = segs[2].toInt(),
                        isReversed = segs.getOrNull(3) == "1",
                        bidirectionalBonus = segs.getOrNull(4)?.toIntOrNull()?.let { BidirectionalWordBonus.entries.getOrNull(it) }
                            ?: BidirectionalWordBonus.NONE
                    )
                }
            }
            val action = when (kindCode) {
                "P" -> TurnAction.PlayWords(placements)
                "S" -> TurnAction.TileSwap(emptyList())
                "R" -> TurnAction.Resign
                else -> TurnAction.Pass
            }
            TurnRecord(
                turnNumber = tNum,
                seatIndex = seatIdx,
                playerId = seats.getOrNull(seatIdx)?.playerId ?: "seat-$seatIdx",
                action = action,
                formedWords = formedWords,
                scoreDelta = delta,
                timestampEpochMs = System.currentTimeMillis()
            )
        }

        val ruleset = Ruleset(
            id = rulesetId,
            name = rulesetName,
            boardWidth = width,
            boardHeight = height,
            topology = topology,
            languageCodes = langCodes,
            rackSize = rackSize,
            fullRackBonus = fullRackBonus,
            minBagSizeForSwap = minBagForSwap,
            scorelessTurnsMultiplier = scorelessMult,
            freePlayHonorRules = (flags and FLAG_FREE_PLAY) != 0,
            allowReverseHorizontal = (flags and FLAG_REV_H) != 0,
            allowReverseVertical = (flags and FLAG_REV_V) != 0,
            doubleBidirectionalWords = (flags and FLAG_BIDIR_DOUBLE) != 0,
            triplePalindromeWords = (flags and FLAG_PALINDROME_TRIPLE) != 0,
            allowStealBlank = (flags and FLAG_STEAL_BLANK) != 0,
            mysteryBonusSquares = (flags and FLAG_MYSTERY_BONUS) != 0
        )

        val board = Board(
            width = width,
            height = height,
            topology = topology,
            startZone = StartZone.forDimensions(width, height),
            bonusSquares = bonusSquares,
            placedTiles = placedTiles
        )

        requireContiguousSeats(seats)
        val state = MatchState(
            matchId = matchId,
            ruleset = ruleset,
            board = board,
            seats = seats,
            scores = scores,
            racks = racks,
            rackCounts = rackCounts,
            remainingBagCount = remainingBag.size,
            activeSeatIndex = activeSeatIndex.coerceIn(0, seats.lastIndex),
            turnNumber = turnNumber,
            consecutiveScorelessTurns = consecutiveScoreless,
            resignedSeats = resignedSeats,
            turnHistory = turnHistory,
            status = status,
            endReason = endReason,
            endCode = endCode
        )
        return DecodedTurn(state = state, remainingBagTiles = remainingBag)
    }

    private fun ProtoWire.ProtoWriter.writeTileProto(t: Tile) {
        writeUInt32(1, t.id)
        writeString(2, t.symbol)
        writeUInt32(3, t.points)
        writeBool(4, t.isBlank)
        writeString(5, t.assignedBlankSymbol.orEmpty())
    }

    private fun readTileProto(reader: ProtoWire.ProtoReader): Tile {
        var id = 0
        var sym = ""
        var pts = 0
        var isBlank = false
        var assigned: String? = null
        while (reader.hasRemaining()) {
            val tag = reader.readTag()
            when (reader.fieldNumber(tag)) {
                1 -> id = reader.readUInt32()
                2 -> sym = reader.readString()
                3 -> pts = reader.readUInt32()
                4 -> isBlank = reader.readBool()
                5 -> assigned = reader.readString().ifEmpty { null }
                else -> reader.skipField(reader.wireType(tag))
            }
        }
        return Tile(
            id = id,
            symbol = if (isBlank) "" else sym,
            points = if (isBlank) 0 else pts,
            isBlank = isBlank,
            assignedBlankSymbol = assigned
        )
    }

    private const val FLAG_FREE_PLAY = 1 shl 0
    private const val FLAG_REV_H = 1 shl 1
    private const val FLAG_REV_V = 1 shl 2
    private const val FLAG_BIDIR_DOUBLE = 1 shl 3
    private const val FLAG_PALINDROME_TRIPLE = 1 shl 4
    private const val FLAG_STEAL_BLANK = 1 shl 5
    private const val FLAG_MYSTERY_BONUS = 1 shl 6
    private const val FLAG_SHIFTY_NO_LINES = 1 shl 7
    private const val FLAG_SHIFTY_RING = 1 shl 8
    private const val FLAG_SHIFTY_RING_CENTER = 1 shl 9
    private const val FLAG_CHALLENGE_DOUBLE = 1 shl 10
    private const val FLAG_CHALLENGE_FIVE_PT = 1 shl 11

    private fun buildFlags(r: Ruleset): Int {
        var f = 0
        if (r.freePlayHonorRules) f = f or FLAG_FREE_PLAY
        if (r.allowReverseHorizontal) f = f or FLAG_REV_H
        if (r.allowReverseVertical) f = f or FLAG_REV_V
        if (r.doubleBidirectionalWords) f = f or FLAG_BIDIR_DOUBLE
        if (r.triplePalindromeWords) f = f or FLAG_PALINDROME_TRIPLE
        if (r.allowStealBlank) f = f or FLAG_STEAL_BLANK
        if (r.mysteryBonusSquares) f = f or FLAG_MYSTERY_BONUS
        if (!r.shiftyLineShiftsEnabled) f = f or FLAG_SHIFTY_NO_LINES
        if (r.shiftyRingRotationEnabled) f = f or FLAG_SHIFTY_RING
        if (r.shiftyRingCenterOnly) f = f or FLAG_SHIFTY_RING_CENTER
        when (r.challengePolicy) {
            ChallengePolicy.DOUBLE_CHALLENGE -> f = f or FLAG_CHALLENGE_DOUBLE
            ChallengePolicy.FIVE_POINT_PENALTY -> f = f or FLAG_CHALLENGE_FIVE_PT
            ChallengePolicy.NONE -> Unit
        }
        return f
    }

    private fun encodeTileLegacy(tile: Tile): String =
        "${tile.id}:${esc(tile.symbol)}:${tile.points}:${if (tile.isBlank) 1 else 0}:${esc(tile.assignedBlankSymbol.orEmpty())}"

    private fun decodeTileLegacy(encoded: String): Tile {
        val p = encoded.split(":")
        val id = p[0].toInt()
        val sym = unesc(p[1])
        val pts = p[2].toInt()
        val isBlank = p[3] == "1"
        val assigned = p.getOrNull(4)?.let { unesc(it) }?.takeIf { it.isNotEmpty() }
        return Tile(
            id = id,
            symbol = if (isBlank) "" else sym,
            points = if (isBlank) 0 else pts,
            isBlank = isBlank,
            assignedBlankSymbol = assigned
        )
    }

    private fun esc(s: String): String =
        s.replace("%", "%25")
            .replace("\n", "%0A")
            .replace("\r", "%0D")
            .replace(",", "%2C")
            .replace(";", "%3B")
            .replace(":", "%3A")
            .replace("~", "%7E")
            .replace("=", "%3D")
            .replace(".", "%2E")

    private fun unesc(s: String): String {
        if ('%' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    sb.append(hex.toChar())
                    i += 3
                    continue
                }
            }
            sb.append(s[i])
            i++
        }
        return sb.toString()
    }

    private const val MAX_DECOMPRESSED_BYTES = 512 * 1024

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(minOf(maxOf(input.size, 64), MAX_DECOMPRESSED_BYTES))
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n) else break
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(input: ByteArray): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(input)
            val initialCapacity = minOf(maxOf(input.size * 3, 256), MAX_DECOMPRESSED_BYTES)
            val out = ByteArrayOutputStream(initialCapacity)
            val buf = ByteArray(1024)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    total += n
                    require(total <= MAX_DECOMPRESSED_BYTES) { "Turn payload exceeds safe decompressed limit" }
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                } else {
                    break
                }
            }
            require(inflater.finished()) { "Incomplete or malformed turn payload" }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    /** Seat IDs must equal their list positions: racks and scores use the ID, turn order uses the position. */
    private fun requireContiguousSeats(seats: List<PlayerSeat>) {
        require(seats.withIndex().all { (i, seat) -> seat.seatIndex == i }) {
            "Turn packet seat indexes must be contiguous from 0"
        }
    }
}
