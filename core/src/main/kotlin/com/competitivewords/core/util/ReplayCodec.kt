package com.competitivewords.core.util

import com.competitivewords.core.model.*
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Pure-Kotlin compact codec for exporting and importing shareable match replays.
 *
 * - Current v2 wire format (Protocol Buffers v3): `CWR2:<base64url(raw-deflate(protobuf-bytes))>`
 * - Legacy v1 wire format (delimited text):       `CWR1:<base64url(raw-deflate(utf8-wire-body))>`
 * - Deep link:                                    `competitivewords://replay?data=CWR2:...`
 *
 * Transparently decodes both `CWR2:` (forward-compatible proto3) and legacy `CWR1:` payloads.
 */
object ReplayCodec {

    const val PREFIX_V2: String = "CWR2:"
    const val PREFIX_V1: String = "CWR1:"
    const val PREFIX: String = PREFIX_V2
    const val DEEP_LINK_PREFIX: String = "competitivewords://replay?data="
    const val WEB_REDIRECT_PREFIX: String = "${ShareLinkFormat.GITHUB_PAGES_BASE_URL}/replay/?data="

    private const val MAX_RAW_INPUT_BYTES = 128 * 1024
    private const val MAX_DECOMPRESSED_BYTES = 512 * 1024
    private val TOKEN_REGEX = Regex("""CWR[12]:[A-Za-z0-9_-]{8,}""")

    data class PortableReplay(
        val rulesetName: String,
        val boardWidth: Int,
        val boardHeight: Int,
        val topology: BoardTopology,
        val bonusSquares: Map<Coord, BonusSquareType>,
        val placedTiles: List<PlacedTile>,
        val playerNamesBySeat: Map<Int, String>,
        val finalScores: Map<Int, Int>,
        val highestWord: String,
        val highestWordScore: Int,
        val totalTurns: Int,
        val endReason: String,
        val playTurnRecords: List<TurnRecord>,
        val completedEpochMs: Long = 0L,
        val shiftHistory: List<ExecutedBoardShift> = emptyList()
    ) {
        fun toFinalBoard(): Board = Board(
            width = boardWidth,
            height = boardHeight,
            topology = topology,
            startZone = StartZone.forDimensions(boardWidth, boardHeight),
            bonusSquares = bonusSquares,
            placedTiles = placedTiles.associateBy { it.coord }
        )
    }

    fun buildDeepLink(
        code: String,
        format: ShareLinkFormat = ShareLinkFormat.DIRECT_URI
    ): String = ShareLinkFormat.buildLink("replay", code, format)

    fun extractCode(raw: String): String? = TOKEN_REGEX.find(raw)?.value

    fun encode(replay: PortableReplay): String {
        val protoBytes = encodeProtoBytes(replay)
        val compressed = deflateRaw(protoBytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return PREFIX_V2 + encoded
    }

    fun encodeProtoBytes(replay: PortableReplay): ByteArray = ProtoWire.encode {
        val topoBits = (if (replay.topology.wrapHorizontal) 1 else 0) or (if (replay.topology.wrapVertical) 2 else 0)
        writeString(1, replay.rulesetName)
        writeUInt32(2, replay.boardWidth)
        writeUInt32(3, replay.boardHeight)
        writeUInt32(4, topoBits)
        writeString(5, replay.highestWord)
        writeSInt32(6, replay.highestWordScore)
        writeUInt32(7, replay.totalTurns)
        writeString(8, replay.endReason)
        writeUInt64(9, replay.completedEpochMs)

        val seats = (replay.playerNamesBySeat.keys + replay.finalScores.keys).distinct().sorted()
        for (seat in seats) {
            writeMessage(10) {
                writeUInt32(1, seat)
                writeString(2, replay.playerNamesBySeat[seat] ?: "P${seat + 1}")
                writeSInt32(3, replay.finalScores[seat] ?: 0)
            }
        }
        for ((c, b) in replay.bonusSquares.entries
            .filter { it.value != BonusSquareType.NONE }
            .sortedWith(compareBy<Map.Entry<Coord, BonusSquareType>> { it.key.y }.thenBy { it.key.x })
        ) {
            writeMessage(11) {
                writeUInt32(1, c.x)
                writeUInt32(2, c.y)
                writeUInt32(3, b.ordinal)
            }
        }
        for (pt in replay.placedTiles
            .sortedWith(compareBy<PlacedTile> { it.placedOnTurn }.thenBy { it.coord.y }.thenBy { it.coord.x })
        ) {
            writeMessage(12) {
                writeUInt32(1, pt.coord.x)
                writeUInt32(2, pt.coord.y)
                writeUInt32(3, pt.placedOnTurn)
                writeMessage(4) {
                    writeUInt32(1, pt.tile.id)
                    writeString(2, pt.tile.symbol)
                    writeUInt32(3, pt.tile.points)
                    writeBool(4, pt.tile.isBlank)
                    writeString(5, pt.tile.assignedBlankSymbol.orEmpty())
                }
            }
        }
        for (rec in replay.playTurnRecords.sortedBy { it.turnNumber }) {
            writeMessage(13) {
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
                        if (fw.coords.isNotEmpty()) {
                            val flat = ArrayList<Int>(fw.coords.size * 2)
                            for (c in fw.coords) {
                                flat += c.x
                                flat += c.y
                            }
                            writePackedUInt32(6, flat)
                        }
                    }
                }
                when (val a = rec.action) {
                    is TurnAction.PlayWords -> {
                        for (p in a.placements) {
                            writeMessage(6) {
                                writeUInt32(1, p.coord.x)
                                writeUInt32(2, p.coord.y)
                                writeUInt32(3, p.tileId)
                                writeString(4, p.assignedBlankSymbol.orEmpty())
                            }
                        }
                        for (ex in a.blankExchanges) {
                            writeMessage(8) {
                                writeUInt32(1, ex.boardCoord.x)
                                writeUInt32(2, ex.boardCoord.y)
                                writeUInt32(3, ex.rackTileId)
                            }
                        }
                    }
                    is TurnAction.TileSwap -> {
                        if (a.tileIds.isNotEmpty()) {
                            writePackedUInt32(7, a.tileIds)
                        }
                    }
                    else -> Unit
                }
            }
        }
        for (sh in replay.shiftHistory.sortedBy { it.executedAfterTurnNumber }) {
            writeMessage(14) {
                writeUInt32(1, sh.axis.ordinal)
                writeUInt32(2, sh.index)
                writeUInt32(3, sh.direction.ordinal)
                writeUInt32(4, sh.executedAfterTurnNumber)
                writeUInt32(5, sh.kind.ordinal)
                writeUInt32(6, sh.ringMinX)
                writeUInt32(7, sh.ringMinY)
                writeUInt32(8, sh.ringSize)
                if (sh.movedTileCoords.isNotEmpty()) {
                    val flat = ArrayList<Int>(sh.movedTileCoords.size * 2)
                    for (c in sh.movedTileCoords.sortedWith(compareBy<Coord> { it.y }.thenBy { it.x })) {
                        flat += c.x
                        flat += c.y
                    }
                    writePackedUInt32(9, flat)
                }
            }
        }
    }

    fun decodeProtoBytes(bytes: ByteArray): PortableReplay {
        val reader = ProtoWire.ProtoReader(bytes)
        var rulesetName = ""
        var boardWidth = 15
        var boardHeight = 15
        var topoBits = 0
        var highestWord = ""
        var highestWordScore = 0
        var totalTurns = 0
        var endReason = ""
        var completedEpochMs = 0L
        val playerNames = LinkedHashMap<Int, String>()
        val finalScores = LinkedHashMap<Int, Int>()
        val bonuses = LinkedHashMap<Coord, BonusSquareType>()
        val placedTiles = ArrayList<PlacedTile>()
        val records = ArrayList<TurnRecord>()
        val shifts = ArrayList<ExecutedBoardShift>()

        val bonusTypes = BonusSquareType.entries
        val axes = Axis.entries
        val biBonuses = BidirectionalWordBonus.entries
        val shiftDirs = ShiftDirection.entries
        val shiftKinds = ShiftKind.entries

        while (reader.hasRemaining()) {
            val tag = reader.readTag()
            val field = reader.fieldNumber(tag)
            val wire = reader.wireType(tag)
            when (field) {
                1 -> rulesetName = reader.readString()
                2 -> boardWidth = reader.readUInt32().coerceIn(4, 100)
                3 -> boardHeight = reader.readUInt32().coerceIn(4, 100)
                4 -> topoBits = reader.readUInt32()
                5 -> highestWord = reader.readString()
                6 -> highestWordScore = reader.readSInt32()
                7 -> totalTurns = reader.readUInt32()
                8 -> endReason = reader.readString()
                9 -> completedEpochMs = reader.readUInt64()
                10 -> {
                    val sub = reader.readSubMessage()
                    var seat = 0
                    var name = ""
                    var score = 0
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> seat = sub.readUInt32()
                            2 -> name = sub.readString()
                            3 -> score = sub.readSInt32()
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    playerNames[seat] = name
                    finalScores[seat] = score
                }
                11 -> {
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
                    if (bt != BonusSquareType.NONE) {
                        bonuses[Coord(cx, cy)] = bt
                    }
                }
                12 -> {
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
                    placedTiles += PlacedTile(Coord(cx, cy), tile, turn)
                }
                13 -> {
                    val sub = reader.readSubMessage()
                    var turn = 1
                    var seat = 0
                    var actionKind = 0
                    var delta = 0
                    val words = ArrayList<FormedWord>()
                    val placements = ArrayList<TilePlacementInput>()
                    val blankExchanges = ArrayList<BlankExchange>()
                    val swappedIds = ArrayList<Int>()
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        val sw = sub.wireType(st)
                        when (sub.fieldNumber(st)) {
                            1 -> turn = sub.readUInt32()
                            2 -> seat = sub.readUInt32()
                            3 -> actionKind = sub.readUInt32()
                            4 -> delta = sub.readSInt32()
                            5 -> {
                                val ws = sub.readSubMessage()
                                var wText = ""
                                var axis = Axis.HORIZONTAL
                                var wScore = 0
                                var isRev = false
                                var bi = BidirectionalWordBonus.NONE
                                val flatCoords = ArrayList<Int>()
                                while (ws.hasRemaining()) {
                                    val wt = ws.readTag()
                                    val ww = ws.wireType(wt)
                                    when (ws.fieldNumber(wt)) {
                                        1 -> wText = ws.readString()
                                        2 -> axis = axes.getOrElse(ws.readUInt32()) { Axis.HORIZONTAL }
                                        3 -> wScore = ws.readSInt32()
                                        4 -> isRev = ws.readBool()
                                        5 -> bi = biBonuses.getOrElse(ws.readUInt32()) { BidirectionalWordBonus.NONE }
                                        6 -> {
                                            if (ww == ProtoWire.WIRE_LENGTH_DELIMITED) ws.readPackedUInt32(flatCoords)
                                            else flatCoords += ws.readUInt32()
                                        }
                                        else -> ws.skipField(ww)
                                    }
                                }
                                val coords = ArrayList<Coord>(flatCoords.size / 2)
                                var ci = 0
                                while (ci + 1 < flatCoords.size) {
                                    coords += Coord(flatCoords[ci], flatCoords[ci + 1])
                                    ci += 2
                                }
                                words += FormedWord(
                                    word = wText,
                                    axis = axis,
                                    coords = coords,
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
                                if (sw == ProtoWire.WIRE_LENGTH_DELIMITED) sub.readPackedUInt32(swappedIds)
                                else swappedIds += sub.readUInt32()
                            }
                            8 -> {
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
                            else -> sub.skipField(sw)
                        }
                    }
                    val action: TurnAction = when (actionKind) {
                        0 -> TurnAction.PlayWords(placements, blankExchanges = blankExchanges)
                        1 -> TurnAction.TileSwap(swappedIds)
                        3 -> TurnAction.Resign
                        else -> TurnAction.Pass
                    }
                    records += TurnRecord(
                        turnNumber = turn,
                        seatIndex = seat,
                        playerId = "replay-seat-$seat",
                        action = action,
                        formedWords = words,
                        scoreDelta = delta,
                        timestampEpochMs = completedEpochMs
                    )
                }
                14 -> {
                    val sub = reader.readSubMessage()
                    var axis = Axis.HORIZONTAL
                    var index = 0
                    var dir = ShiftDirection.RIGHT
                    var afterTurn = 0
                    var kind = ShiftKind.LINE
                    var ringMinX = 0
                    var ringMinY = 0
                    var ringSize = 0
                    val flatMoved = ArrayList<Int>()
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        val sw = sub.wireType(st)
                        when (sub.fieldNumber(st)) {
                            1 -> axis = axes.getOrElse(sub.readUInt32()) { Axis.HORIZONTAL }
                            2 -> index = sub.readUInt32()
                            3 -> dir = shiftDirs.getOrElse(sub.readUInt32()) { ShiftDirection.RIGHT }
                            4 -> afterTurn = sub.readUInt32()
                            5 -> kind = shiftKinds.getOrElse(sub.readUInt32()) { ShiftKind.LINE }
                            6 -> ringMinX = sub.readUInt32()
                            7 -> ringMinY = sub.readUInt32()
                            8 -> ringSize = sub.readUInt32()
                            9 -> {
                                if (sw == ProtoWire.WIRE_LENGTH_DELIMITED) sub.readPackedUInt32(flatMoved)
                                else flatMoved += sub.readUInt32()
                            }
                            else -> sub.skipField(sw)
                        }
                    }
                    val moved = LinkedHashSet<Coord>(flatMoved.size / 2)
                    var mi = 0
                    while (mi + 1 < flatMoved.size) {
                        moved += Coord(flatMoved[mi], flatMoved[mi + 1])
                        mi += 2
                    }
                    shifts += ExecutedBoardShift(
                        axis = axis,
                        index = index,
                        direction = dir,
                        executedAfterTurnNumber = afterTurn,
                        movedTileCoords = moved,
                        kind = kind,
                        ringMinX = ringMinX,
                        ringMinY = ringMinY,
                        ringSize = ringSize
                    )
                }
                else -> reader.skipField(wire)
            }
        }

        val validBonuses = bonuses.filterKeys { it.x in 0 until boardWidth && it.y in 0 until boardHeight }
        return PortableReplay(
            rulesetName = rulesetName,
            boardWidth = boardWidth,
            boardHeight = boardHeight,
            topology = BoardTopology(
                wrapHorizontal = (topoBits and 1) != 0,
                wrapVertical = (topoBits and 2) != 0
            ),
            bonusSquares = validBonuses,
            placedTiles = placedTiles,
            playerNamesBySeat = playerNames,
            finalScores = finalScores,
            highestWord = highestWord,
            highestWordScore = highestWordScore,
            totalTurns = totalTurns,
            endReason = endReason,
            playTurnRecords = records,
            completedEpochMs = completedEpochMs,
            shiftHistory = shifts
        )
    }

    fun decode(rawInput: String): PortableReplay {
        val trimmed = rawInput.trim()
        require(trimmed.length <= MAX_RAW_INPUT_BYTES) { "Replay payload exceeds maximum size" }
        val token = extractCode(trimmed)
            ?: throw IllegalArgumentException("Missing $PREFIX_V2 or $PREFIX_V1 replay code")
        return when {
            token.startsWith(PREFIX_V2) -> {
                val compressed = Base64.getUrlDecoder().decode(token.removePrefix(PREFIX_V2))
                decodeProtoBytes(inflateRaw(compressed))
            }
            token.startsWith(PREFIX_V1) -> decodeLegacyV1(token)
            else -> throw IllegalArgumentException("Unsupported replay code prefix")
        }
    }

    /** Legacy v1 encoder retained for cross-version compatibility testing. */
    internal fun encodeLegacyV1(replay: PortableReplay): String {
        val sb = StringBuilder(2048)
        val topoCode = (if (replay.topology.wrapHorizontal) 1 else 0) or (if (replay.topology.wrapVertical) 2 else 0)
        sb.append("v1|")
            .append(esc(replay.rulesetName)).append('|')
            .append(replay.boardWidth).append('|')
            .append(replay.boardHeight).append('|')
            .append(topoCode).append('|')
            .append(esc(replay.highestWord)).append('|')
            .append(replay.highestWordScore).append('|')
            .append(replay.totalTurns).append('|')
            .append(esc(replay.endReason)).append('|')
            .append(replay.completedEpochMs)
            .append('\n')

        val seats = (replay.playerNamesBySeat.keys + replay.finalScores.keys).distinct().sorted()
        sb.append("S|")
        sb.append(
            seats.joinToString(";") { seat ->
                val name = esc(replay.playerNamesBySeat[seat] ?: "P${seat + 1}")
                val score = replay.finalScores[seat] ?: 0
                "$seat:$name:$score"
            }
        ).append('\n')

        sb.append("B|")
        sb.append(
            replay.bonusSquares.entries
                .filter { it.value != BonusSquareType.NONE }
                .sortedWith(compareBy<Map.Entry<Coord, BonusSquareType>> { it.key.y }.thenBy { it.key.x })
                .joinToString(";") { (c, b) -> "${c.x},${c.y},${bonusToCode(b)}" }
        ).append('\n')

        sb.append("T|")
        sb.append(
            replay.placedTiles
                .sortedWith(compareBy<PlacedTile> { it.placedOnTurn }.thenBy { it.coord.y }.thenBy { it.coord.x })
                .joinToString(";") { pt ->
                    val t = pt.tile
                    listOf(
                        pt.coord.x,
                        pt.coord.y,
                        t.id,
                        esc(t.symbol),
                        t.points,
                        if (t.isBlank) 1 else 0,
                        esc(t.assignedBlankSymbol.orEmpty()),
                        pt.placedOnTurn
                    ).joinToString(",")
                }
        ).append('\n')

        for (rec in replay.playTurnRecords.sortedBy { it.turnNumber }) {
            val kind = when (rec.action) {
                is TurnAction.PlayWords -> "P"
                is TurnAction.TileSwap -> "W"
                is TurnAction.Pass -> "A"
                is TurnAction.Resign -> "G"
            }
            val wordsEncoded = rec.formedWords.joinToString(";") { fw ->
                val coordsStr = fw.coords.joinToString(".") { "${it.x}_${it.y}" }
                "${esc(fw.word)}:${fw.score}:${fw.axis.name.first()}:$coordsStr:${fw.bidirectionalBonus.name.first()}"
            }
            val placementsEncoded = when (val a = rec.action) {
                is TurnAction.PlayWords -> a.placements.joinToString(";") { p ->
                    "${p.coord.x},${p.coord.y},${p.tileId},${esc(p.assignedBlankSymbol.orEmpty())}"
                }
                is TurnAction.TileSwap -> a.tileIds.joinToString(",")
                else -> ""
            }
            sb.append("R|")
                .append(rec.turnNumber).append('|')
                .append(rec.seatIndex).append('|')
                .append(rec.scoreDelta).append('|')
                .append(kind).append('|')
                .append(wordsEncoded).append('|')
                .append(placementsEncoded)
                .append('\n')
        }

        val compressed = deflateRaw(sb.toString().toByteArray(StandardCharsets.UTF_8))
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return PREFIX_V1 + encoded
    }

    private fun decodeLegacyV1(token: String): PortableReplay {
        val b64 = token.removePrefix(PREFIX_V1)
        val compressed = Base64.getUrlDecoder().decode(b64)
        val rawText = inflateRaw(compressed).toString(StandardCharsets.UTF_8)
        val lines = rawText.lines().filter { it.isNotEmpty() }
        require(lines.size >= 4) { "Incomplete replay payload" }

        val header = lines[0].split('|')
        require(header.size >= 10 && header[0] == "v1") { "Unsupported replay format version" }
        val rulesetName = unesc(header[1])
        val boardWidth = header[2].toInt().coerceIn(4, 100)
        val boardHeight = header[3].toInt().coerceIn(4, 100)
        val topoBits = header[4].toIntOrNull() ?: 0
        val topology = BoardTopology(
            wrapHorizontal = (topoBits and 1) != 0,
            wrapVertical = (topoBits and 2) != 0
        )
        val highestWord = unesc(header[5])
        val highestWordScore = header[6].toIntOrNull() ?: 0
        val totalTurns = header[7].toIntOrNull() ?: 0
        val endReason = unesc(header[8])
        val completedEpochMs = header[9].toLongOrNull() ?: 0L

        val playerNames = LinkedHashMap<Int, String>()
        val finalScores = LinkedHashMap<Int, Int>()
        val bonuses = LinkedHashMap<Coord, BonusSquareType>()
        val placedTiles = ArrayList<PlacedTile>()
        val records = ArrayList<TurnRecord>()

        for (i in 1 until lines.size) {
            val line = lines[i]
            when {
                line.startsWith("S|") -> {
                    val body = line.removePrefix("S|")
                    if (body.isNotEmpty()) {
                        for (part in body.split(';')) {
                            val fields = part.split(':')
                            if (fields.size >= 3) {
                                val seat = fields[0].toIntOrNull() ?: continue
                                playerNames[seat] = unesc(fields[1])
                                finalScores[seat] = fields[2].toIntOrNull() ?: 0
                            }
                        }
                    }
                }
                line.startsWith("B|") -> {
                    val body = line.removePrefix("B|")
                    if (body.isNotEmpty()) {
                        for (part in body.split(';')) {
                            val f = part.split(',')
                            if (f.size >= 3) {
                                val x = f[0].toIntOrNull() ?: continue
                                val y = f[1].toIntOrNull() ?: continue
                                val bonus = codeToBonus(f[2])
                                if (x in 0 until boardWidth && y in 0 until boardHeight && bonus != BonusSquareType.NONE) {
                                    bonuses[Coord(x, y)] = bonus
                                }
                            }
                        }
                    }
                }
                line.startsWith("T|") -> {
                    val body = line.removePrefix("T|")
                    if (body.isNotEmpty()) {
                        for (part in body.split(';')) {
                            val f = part.split(',')
                            if (f.size >= 8) {
                                val x = f[0].toIntOrNull() ?: continue
                                val y = f[1].toIntOrNull() ?: continue
                                val id = f[2].toIntOrNull() ?: continue
                                val sym = unesc(f[3])
                                val pts = f[4].toIntOrNull() ?: 0
                                val isBlank = f[5] == "1"
                                val assigned = unesc(f[6]).ifEmpty { null }
                                val turn = f[7].toIntOrNull() ?: 1
                                placedTiles += PlacedTile(
                                    coord = Coord(x, y),
                                    tile = Tile(
                                        id = id,
                                        symbol = if (isBlank) "" else sym,
                                        points = if (isBlank) 0 else pts,
                                        isBlank = isBlank,
                                        assignedBlankSymbol = assigned
                                    ),
                                    placedOnTurn = turn
                                )
                            }
                        }
                    }
                }
                line.startsWith("R|") -> {
                    val f = line.split('|')
                    if (f.size >= 7) {
                        val turn = f[1].toIntOrNull() ?: continue
                        val seat = f[2].toIntOrNull() ?: 0
                        val delta = f[3].toIntOrNull() ?: 0
                        val kind = f[4]
                        val wordsRaw = f[5]
                        val placementsRaw = f[6]

                        val words = if (wordsRaw.isEmpty()) emptyList() else {
                            wordsRaw.split(';').mapNotNull { w ->
                                val wf = w.split(':')
                                if (wf.size < 4) return@mapNotNull null
                                val word = unesc(wf[0])
                                val score = wf[1].toIntOrNull() ?: 0
                                val axis = if (wf[2].startsWith("V")) Axis.VERTICAL else Axis.HORIZONTAL
                                val coords = if (wf[3].isEmpty()) emptyList() else {
                                    wf[3].split('.').mapNotNull { cp ->
                                        val xy = cp.split('_')
                                        if (xy.size == 2) {
                                            val cx = xy[0].toIntOrNull()
                                            val cy = xy[1].toIntOrNull()
                                            if (cx != null && cy != null) Coord(cx, cy) else null
                                        } else null
                                    }
                                }
                                val biBonus = when (wf.getOrNull(4)?.firstOrNull()) {
                                    'P' -> BidirectionalWordBonus.PALINDROME_TRIPLE
                                    'B' -> BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE
                                    else -> BidirectionalWordBonus.NONE
                                }
                                FormedWord(
                                    word = word,
                                    axis = axis,
                                    coords = coords,
                                    score = score,
                                    bidirectionalBonus = biBonus
                                )
                            }
                        }

                        val action: TurnAction = when (kind) {
                            "P" -> {
                                val placements = if (placementsRaw.isEmpty()) emptyList() else {
                                    placementsRaw.split(';').mapNotNull { p ->
                                        val pf = p.split(',')
                                        if (pf.size >= 3) {
                                            val px = pf[0].toIntOrNull() ?: return@mapNotNull null
                                            val py = pf[1].toIntOrNull() ?: return@mapNotNull null
                                            val pid = pf[2].toIntOrNull() ?: return@mapNotNull null
                                            val assigned = pf.getOrNull(3)?.let { unesc(it) }?.ifEmpty { null }
                                            TilePlacementInput(Coord(px, py), pid, assigned)
                                        } else null
                                    }
                                }
                                TurnAction.PlayWords(placements)
                            }
                            "W" -> {
                                val ids = if (placementsRaw.isEmpty()) emptyList() else {
                                    placementsRaw.split(',').mapNotNull { it.toIntOrNull() }
                                }
                                TurnAction.TileSwap(ids)
                            }
                            "G" -> TurnAction.Resign
                            else -> TurnAction.Pass
                        }

                        records += TurnRecord(
                            turnNumber = turn,
                            seatIndex = seat,
                            playerId = "replay-seat-$seat",
                            action = action,
                            formedWords = words,
                            scoreDelta = delta,
                            timestampEpochMs = completedEpochMs
                        )
                    }
                }
            }
        }

        return PortableReplay(
            rulesetName = rulesetName,
            boardWidth = boardWidth,
            boardHeight = boardHeight,
            topology = topology,
            bonusSquares = bonuses,
            placedTiles = placedTiles,
            playerNamesBySeat = playerNames,
            finalScores = finalScores,
            highestWord = highestWord,
            highestWordScore = highestWordScore,
            totalTurns = totalTurns,
            endReason = endReason,
            playTurnRecords = records,
            completedEpochMs = completedEpochMs
        )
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

    private fun bonusToCode(b: BonusSquareType): String = when (b) {
        BonusSquareType.DOUBLE_LETTER -> "2L"
        BonusSquareType.TRIPLE_LETTER -> "3L"
        BonusSquareType.QUADRUPLE_LETTER -> "4L"
        BonusSquareType.DOUBLE_WORD -> "2W"
        BonusSquareType.TRIPLE_WORD -> "3W"
        BonusSquareType.BLOCKED -> "X"
        BonusSquareType.NONE -> ""
    }

    private fun codeToBonus(c: String): BonusSquareType = when (c) {
        "2L" -> BonusSquareType.DOUBLE_LETTER
        "3L" -> BonusSquareType.TRIPLE_LETTER
        "4L" -> BonusSquareType.QUADRUPLE_LETTER
        "2W" -> BonusSquareType.DOUBLE_WORD
        "3W" -> BonusSquareType.TRIPLE_WORD
        "X" -> BonusSquareType.BLOCKED
        else -> BonusSquareType.NONE
    }

    private fun esc(s: String): String {
        val out = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                '%' -> out.append("%25")
                '|' -> out.append("%7C")
                ';' -> out.append("%3B")
                ':' -> out.append("%3A")
                ',' -> out.append("%2C")
                '\n' -> out.append("%0A")
                '\r' -> out.append("%0D")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun unesc(s: String): String {
        if ('%' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.append(hex.toChar())
                    i += 3
                    continue
                }
            }
            out.append(s[i])
            i++
        }
        return out.toString()
    }

    private fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflateRaw(compressed: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(minOf(maxOf(compressed.size * 2, 256), MAX_DECOMPRESSED_BYTES))
            val buf = ByteArray(1024)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    break
                }
                total += n
                require(total <= MAX_DECOMPRESSED_BYTES) { "Replay payload exceeds safe decompressed limit" }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
