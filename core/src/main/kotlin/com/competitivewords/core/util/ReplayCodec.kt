package com.competitivewords.core.util

import com.competitivewords.core.model.*
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater

/**
 * Pure-Kotlin compact codec for exporting and importing shareable match replays.
 *
 * - Wire format (Protocol Buffers v3): `CWR2:<base64url(raw-deflate(protobuf-bytes))>`
 * - Deep link:                         `competitivewords://replay?data=CWR2:...`
 */
object ReplayCodec {

    const val PREFIX_V2: String = "CWR2:"
    const val PREFIX: String = PREFIX_V2
    const val DEEP_LINK_PREFIX: String = "competitivewords://replay?data="
    const val WEB_REDIRECT_PREFIX: String = "${ShareLinkFormat.GITHUB_PAGES_BASE_URL}/replay/#data="

    private const val MAX_RAW_INPUT_BYTES = 128 * 1024
    private const val MAX_DECOMPRESSED_BYTES = 512 * 1024
    private val TOKEN_REGEX = Regex("""CWR2:[A-Za-z0-9_-]{8,}""")
    private val LEGACY_TOKEN_REGEX = Regex("""CWR1:[A-Za-z0-9_-]{8,}""")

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

    fun isLegacyCode(raw: String): Boolean =
        extractCode(raw) == null && LEGACY_TOKEN_REGEX.containsMatchIn(raw.trim())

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
                    var dir = ShiftDirection.LEFT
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
                            3 -> dir = shiftDirs.getOrElse(sub.readUInt32()) { ShiftDirection.LEFT }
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
        requirePlacementsOnBoard(placedTiles, boardWidth, boardHeight)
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
        val token = extractCode(trimmed) ?: run {
            if (isLegacyCode(trimmed)) {
                throw IllegalArgumentException("This replay link uses an older format (CWR1) that is no longer supported. Ask the sender to export a fresh CWR2 replay link.")
            }
            throw IllegalArgumentException("Missing $PREFIX_V2 replay code")
        }
        val compressed = Base64.getUrlDecoder().decode(token.removePrefix(PREFIX_V2))
        return decodeProtoBytes(inflateRaw(compressed))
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

    /** A replay with a tile off its own board is malformed; reject it rather than save it. */
    private fun requirePlacementsOnBoard(placed: List<PlacedTile>, width: Int, height: Int) {
        require(placed.all { it.coord.x in 0 until width && it.coord.y in 0 until height }) {
            "Replay has a tile outside its ${width}×$height board"
        }
    }

    // Strict: a truncated stream is rejected rather than saved as a replay missing its later fields.
    private fun inflateRaw(compressed: ByteArray): ByteArray =
        CompactCompression.inflateRaw(compressed, maxOutputBytes = MAX_DECOMPRESSED_BYTES)
}
