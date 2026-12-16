package com.competitivewords.core.board

import com.competitivewords.core.model.BonusLayoutSpec
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.StartZone
import com.competitivewords.core.util.ProtoWire
import com.competitivewords.core.util.RulesetCodec
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.roundToInt

/**
 * Symmetry modes available when painting custom bonus squares manually.
 */
enum class PaintSymmetryMode {
    NONE,
    HORIZONTAL,
    VERTICAL,
    FOUR_WAY,
    EIGHT_WAY,
    ROTATIONAL_180
}

/**
 * Strategy when importing a board pattern whose dimensions differ from the current board.
 */
enum class PatternFitMode {
    RESIZE_TO_PATTERN,
    CENTER_ON_BOARD,
    SCALE_TO_FIT
}

/**
 * Standalone, portable representation of a board bonus layout pattern.
 */
data class BoardPattern(
    val name: String = "Custom Pattern",
    val width: Int,
    val height: Int,
    val bonuses: Map<Coord, BonusSquareType>
) {
    init {
        require(width in 4..100) { "Board pattern width must be in 4..100, got $width" }
        require(height in 4..100) { "Board pattern height must be in 4..100, got $height" }
    }

    /** Normalized sparse map excluding NONE and out-of-bounds entries, and never blocking Start Zone. */
    fun normalizedBonuses(): Map<Coord, BonusSquareType> {
        val sz = StartZone.forDimensions(width, height)
        return buildMap {
            for ((coord, bonus) in bonuses) {
                if (coord.x !in 0 until width || coord.y !in 0 until height) continue
                if (bonus == BonusSquareType.NONE) continue
                if (bonus == BonusSquareType.BLOCKED && sz.contains(coord)) continue
                put(coord, bonus)
            }
        }
    }

    /**
     * Converts this pattern into a full override map for [BonusLayoutKind.CUSTOM].
     * Explicitly marks Start Zone squares as NONE if the pattern intentionally cleared them
     * so [BonusLayoutGenerator] does not force 2W back onto cleared Start Zone squares.
     */
    fun toCustomOverrides(): Map<Coord, BonusSquareType> {
        val normalized = normalizedBonuses().toMutableMap()
        val sz = StartZone.forDimensions(width, height)
        for (c in sz.squares()) {
            if (c !in normalized) {
                normalized[c] = BonusSquareType.NONE
            }
        }
        return normalized
    }
}

/**
 * Pure geometric transforms and symmetry helpers for manual board pattern editing.
 */
object BoardPatternTransforms {

    fun symmetryTargets(
        coord: Coord,
        width: Int,
        height: Int,
        mode: PaintSymmetryMode
    ): List<Coord> {
        if (coord.x !in 0 until width || coord.y !in 0 until height) return emptyList()
        val mx = width - 1 - coord.x
        val my = height - 1 - coord.y
        val raw = when (mode) {
            PaintSymmetryMode.NONE -> listOf(coord)
            PaintSymmetryMode.HORIZONTAL -> listOf(coord, Coord(mx, coord.y))
            PaintSymmetryMode.VERTICAL -> listOf(coord, Coord(coord.x, my))
            PaintSymmetryMode.ROTATIONAL_180 -> listOf(coord, Coord(mx, my))
            PaintSymmetryMode.FOUR_WAY -> listOf(
                coord,
                Coord(mx, coord.y),
                Coord(coord.x, my),
                Coord(mx, my)
            )
            PaintSymmetryMode.EIGHT_WAY -> {
                val base4 = listOf(
                    coord,
                    Coord(mx, coord.y),
                    Coord(coord.x, my),
                    Coord(mx, my)
                )
                if (width == height) {
                    base4 + listOf(
                        Coord(coord.y, coord.x),
                        Coord(my, coord.x),
                        Coord(coord.y, mx),
                        Coord(my, mx)
                    )
                } else {
                    base4
                }
            }
        }
        return raw.filter { it.x in 0 until width && it.y in 0 until height }.distinct()
    }

    /**
     * Rotates the bonus layout 90 degrees clockwise. Returns `(rotatedBonuses, newWidth, newHeight)`.
     */
    fun rotateClockwise90(
        bonuses: Map<Coord, BonusSquareType>,
        width: Int,
        height: Int
    ): Triple<Map<Coord, BonusSquareType>, Int, Int> {
        val newW = height
        val newH = width
        val out = LinkedHashMap<Coord, BonusSquareType>(bonuses.size)
        for ((c, b) in bonuses) {
            if (c.x !in 0 until width || c.y !in 0 until height) continue
            val nx = height - 1 - c.y
            val ny = c.x
            out[Coord(nx, ny)] = b
        }
        return Triple(out, newW, newH)
    }

    fun flipHorizontal(
        bonuses: Map<Coord, BonusSquareType>,
        width: Int,
        height: Int
    ): Map<Coord, BonusSquareType> = buildMap {
        for ((c, b) in bonuses) {
            if (c.x !in 0 until width || c.y !in 0 until height) continue
            put(Coord(width - 1 - c.x, c.y), b)
        }
    }

    fun flipVertical(
        bonuses: Map<Coord, BonusSquareType>,
        width: Int,
        height: Int
    ): Map<Coord, BonusSquareType> = buildMap {
        for ((c, b) in bonuses) {
            if (c.x !in 0 until width || c.y !in 0 until height) continue
            put(Coord(c.x, height - 1 - c.y), b)
        }
    }

    fun applyBorder(
        bonuses: Map<Coord, BonusSquareType>,
        width: Int,
        height: Int,
        brush: BonusSquareType
    ): Map<Coord, BonusSquareType> {
        val sz = StartZone.forDimensions(width, height)
        val out = bonuses.toMutableMap()
        for (x in 0 until width) {
            setSquare(out, Coord(x, 0), brush, sz)
            setSquare(out, Coord(x, height - 1), brush, sz)
        }
        for (y in 1 until height - 1) {
            setSquare(out, Coord(0, y), brush, sz)
            setSquare(out, Coord(width - 1, y), brush, sz)
        }
        return out
    }

    fun applyCorners(
        bonuses: Map<Coord, BonusSquareType>,
        width: Int,
        height: Int,
        brush: BonusSquareType
    ): Map<Coord, BonusSquareType> {
        val sz = StartZone.forDimensions(width, height)
        val out = bonuses.toMutableMap()
        listOf(
            Coord(0, 0),
            Coord(width - 1, 0),
            Coord(0, height - 1),
            Coord(width - 1, height - 1)
        ).distinct().forEach { setSquare(out, it, brush, sz) }
        return out
    }

    fun applyDiagonals(
        bonuses: Map<Coord, BonusSquareType>,
        width: Int,
        height: Int,
        brush: BonusSquareType
    ): Map<Coord, BonusSquareType> {
        val sz = StartZone.forDimensions(width, height)
        val out = bonuses.toMutableMap()
        val steps = maxOf(width, height)
        for (i in 0 until steps) {
            val x = if (steps <= 1) 0 else ((i.toDouble() / (steps - 1)) * (width - 1)).roundToInt().coerceIn(0, width - 1)
            val y1 = if (steps <= 1) 0 else ((i.toDouble() / (steps - 1)) * (height - 1)).roundToInt().coerceIn(0, height - 1)
            val y2 = height - 1 - y1
            setSquare(out, Coord(x, y1), brush, sz)
            setSquare(out, Coord(x, y2), brush, sz)
        }
        return out
    }

    fun fitOntoDimensions(
        pattern: BoardPattern,
        targetWidth: Int,
        targetHeight: Int,
        mode: PatternFitMode
    ): BoardPattern {
        val clean = pattern.normalizedBonuses()
        if (mode == PatternFitMode.RESIZE_TO_PATTERN ||
            (pattern.width == targetWidth && pattern.height == targetHeight)
        ) {
            return pattern.copy(bonuses = clean)
        }
        val sz = StartZone.forDimensions(targetWidth, targetHeight)
        val mapped = LinkedHashMap<Coord, BonusSquareType>()
        when (mode) {
            PatternFitMode.CENTER_ON_BOARD -> {
                val dx = (targetWidth - pattern.width) / 2
                val dy = (targetHeight - pattern.height) / 2
                for ((c, b) in clean) {
                    val nx = c.x + dx
                    val ny = c.y + dy
                    if (nx in 0 until targetWidth && ny in 0 until targetHeight) {
                        val nc = Coord(nx, ny)
                        if (b == BonusSquareType.BLOCKED && sz.contains(nc)) continue
                        mapped[nc] = b
                    }
                }
            }
            PatternFitMode.SCALE_TO_FIT -> {
                // Layer from lowest priority to highest so key multipliers survive downscaling cleanly
                val priority = listOf(
                    BonusSquareType.DOUBLE_LETTER,
                    BonusSquareType.TRIPLE_LETTER,
                    BonusSquareType.QUADRUPLE_LETTER,
                    BonusSquareType.DOUBLE_WORD,
                    BonusSquareType.TRIPLE_WORD,
                    BonusSquareType.BLOCKED
                )
                for (bonusType in priority) {
                    for ((c, b) in clean) {
                        if (b != bonusType) continue
                        val nx = if (pattern.width <= 1) 0 else {
                            ((c.x.toDouble() / (pattern.width - 1)) * (targetWidth - 1))
                                .roundToInt().coerceIn(0, targetWidth - 1)
                        }
                        val ny = if (pattern.height <= 1) 0 else {
                            ((c.y.toDouble() / (pattern.height - 1)) * (targetHeight - 1))
                                .roundToInt().coerceIn(0, targetHeight - 1)
                        }
                        val nc = Coord(nx, ny)
                        if (b == BonusSquareType.BLOCKED && sz.contains(nc)) continue
                        mapped[nc] = b
                    }
                }
            }
            PatternFitMode.RESIZE_TO_PATTERN -> Unit
        }
        return BoardPattern(
            name = pattern.name,
            width = targetWidth,
            height = targetHeight,
            bonuses = mapped
        )
    }

    /** Formats a column index (0-based) as A..Z, AA..CV. */
    fun columnLabel(x: Int): String {
        var n = x
        val sb = StringBuilder()
        do {
            sb.append(('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        } while (n >= 0)
        return sb.reverse().toString()
    }

    /** Formats a board coordinate as human-readable e.g. `H8` (1-based row). */
    fun coordLabel(coord: Coord): String = "${columnLabel(coord.x)}${coord.y + 1}"

    private fun setSquare(
        target: MutableMap<Coord, BonusSquareType>,
        coord: Coord,
        brush: BonusSquareType,
        startZone: StartZone
    ) {
        if (brush == BonusSquareType.BLOCKED && startZone.contains(coord)) return
        if (brush == BonusSquareType.NONE) {
            if (startZone.contains(coord)) target[coord] = BonusSquareType.NONE else target.remove(coord)
        } else {
            target[coord] = brush
        }
    }
}

/**
 * Pure-Kotlin codec for exporting and importing standalone [BoardPattern] layouts in three
 * interoperable formats:
 *
 * 1. **Compact Code** (`CWB1:<base64url(raw-deflate(proto-bytes))>`) — tiny, QR-friendly share code.
 * 2. **JSON Pattern** (`{"format":"cw-board-pattern","version":1,...}`) — clean file format (`.json`).
 * 3. **ASCII Grid** — human-editable text grid (`.` `d` `t` `D` `T` `#`, or space-separated `2L`/`3L`/`2W`/`3W`).
 *
 * [decode] auto-detects all three formats and can also extract the board layout from a full
 * `CW2:` / `CW1:` ruleset share code.
 */
object BoardPatternCodec {

    const val PREFIX_V1 = "CWB1:"
    const val JSON_FORMAT_ID = "cw-board-pattern"
    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024

    // -------------------------------------------------------------------------
    // 1. Compact Share Code (CWB1:)
    // -------------------------------------------------------------------------

    fun encodeCompact(pattern: BoardPattern): String {
        val clean = pattern.normalizedBonuses()
        val w = pattern.width
        val h = pattern.height
        val totalCells = w * h
        // Pack 2 cells per byte (4 bits per cell, the BonusSquareType ordinal: 0=NONE, 1=2L, 2=3L, 3=4L, 4=2W, 5=3W, 6=BLOCKED).
        // The ordinal is part of the wire format, so new BonusSquareType entries must be appended.
        val nibbleGrid = ByteArray((totalCells + 1) / 2)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val code = (clean[Coord(x, y)] ?: BonusSquareType.NONE).ordinal and 0x0F
                val byteIdx = idx / 2
                if (idx % 2 == 0) {
                    nibbleGrid[byteIdx] = (nibbleGrid[byteIdx].toInt() or (code shl 4)).toByte()
                } else {
                    nibbleGrid[byteIdx] = (nibbleGrid[byteIdx].toInt() or code).toByte()
                }
            }
        }
        val protoBytes = ProtoWire.encode {
            val trimmedName = pattern.name.trim().take(60)
            if (trimmedName.isNotEmpty()) writeString(1, trimmedName)
            writeUInt32(2, w)
            writeUInt32(3, h)
            writeBytes(4, nibbleGrid)
        }
        val compressed = deflateRaw(protoBytes)
        return PREFIX_V1 + Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
    }

    fun decodeCompact(code: String): BoardPattern {
        val trimmed = code.trim()
        require(trimmed.startsWith(PREFIX_V1)) { "Board pattern code must start with $PREFIX_V1" }
        val payload = trimmed.removePrefix(PREFIX_V1).replace("\\s+".toRegex(), "")
        val compressed = Base64.getUrlDecoder().decode(payload)
        val raw = inflateRaw(compressed)
        val reader = ProtoWire.ProtoReader(raw)
        var name = "Imported Pattern"
        var w = 15
        var h = 15
        var gridBytes = ByteArray(0)
        while (reader.hasRemaining()) {
            val tag = reader.readTag()
            when (reader.fieldNumber(tag)) {
                1 -> name = reader.readString().trim().ifEmpty { "Imported Pattern" }
                2 -> w = reader.readUInt32()
                3 -> h = reader.readUInt32()
                4 -> gridBytes = reader.readBytes()
                else -> reader.skipField(reader.wireType(tag))
            }
        }
        require(w in 4..100 && h in 4..100) { "Invalid board pattern dimensions ${w}x${h}" }
        val expectedBytes = (w * h + 1) / 2
        require(gridBytes.size >= expectedBytes) { "Board pattern payload truncated" }
        val entries = BonusSquareType.entries
        val bonuses = LinkedHashMap<Coord, BonusSquareType>()
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val b = gridBytes[idx / 2].toInt() and 0xFF
                val nibble = if (idx % 2 == 0) (b ushr 4) and 0x0F else b and 0x0F
                val type = entries.getOrElse(nibble) { BonusSquareType.NONE }
                if (type != BonusSquareType.NONE) {
                    bonuses[Coord(x, y)] = type
                }
            }
        }
        return BoardPattern(name = name, width = w, height = h, bonuses = bonuses)
            .let { it.copy(bonuses = it.normalizedBonuses()) }
    }

    // -------------------------------------------------------------------------
    // 2. Human-Readable ASCII Grid
    // -------------------------------------------------------------------------

    fun encodeAsciiGrid(pattern: BoardPattern, includeHeader: Boolean = true): String {
        val clean = pattern.normalizedBonuses()
        val sb = StringBuilder()
        if (includeHeader) {
            sb.append("# Competitive Words Board Pattern\n")
            sb.append("# Name: ").append(pattern.name.replace("\n", " ").trim()).append('\n')
            sb.append("# Size: ").append(pattern.width).append('x').append(pattern.height).append('\n')
            sb.append("# Legend: . = Normal, d = 2L, t = 3L, D = 2W, T = 3W, # = Blocked\n")
        }
        for (y in 0 until pattern.height) {
            for (x in 0 until pattern.width) {
                sb.append(bonusToChar(clean[Coord(x, y)] ?: BonusSquareType.NONE))
            }
            if (y < pattern.height - 1) sb.append('\n')
        }
        return sb.toString()
    }

    fun decodeAsciiGrid(text: String): BoardPattern {
        var name = "Imported Pattern"
        val gridLines = ArrayList<String>()
        for (rawLine in text.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("//")) {
                val meta = trimmed.removePrefix("//").trim()
                if (meta.startsWith("Name:", ignoreCase = true)) {
                    meta.substringAfter(':').trim().takeIf { it.isNotEmpty() }?.let { name = it }
                }
                continue
            }
            if (trimmed.startsWith("#")) {
                // Distinguish comment headers ("# Name: Foo", "# Competitive Words...")
                // from real grid rows starting with a Blocked square ("###..###" or "# . 2W . #").
                val isTokenGridRow = (trimmed.contains(' ') || trimmed.contains('\t') || trimmed.contains(',')) &&
                    !trimmed.contains(':') &&
                    run {
                        val tokens = trimmed.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
                        tokens.size in 4..100 && tokens.all { tryParseToken(it) != null }
                    }
                val isCompactGridRow = !trimmed.contains(' ') && !trimmed.contains('\t') &&
                    !trimmed.contains(',') && !trimmed.contains(':') &&
                    trimmed.length in 4..100 && trimmed.all { tryParseChar(it) != null }
                if (!isTokenGridRow && !isCompactGridRow) {
                    val meta = trimmed.removePrefix("#").trim()
                    if (meta.startsWith("Name:", ignoreCase = true)) {
                        meta.substringAfter(':').trim().takeIf { it.isNotEmpty() }?.let { name = it }
                    }
                    continue
                }
            }
            gridLines.add(trimmed)
        }
        require(gridLines.size in 4..100) {
            "Board grid must have between 4 and 100 rows (found ${gridLines.size})"
        }

        // Detect whether rows are whitespace/comma-separated tokens ("3W 2L . .") or compact single-char ("Td..D")
        val parsedRows = gridLines.map { line ->
            if (line.contains(' ') || line.contains('\t') || line.contains(',')) {
                line.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { parseToken(it) }
            } else {
                line.map { parseChar(it) }
            }
        }
        val width = parsedRows.first().size
        require(width in 4..100) { "Board grid width must be in 4..100 (found $width)" }
        require(parsedRows.all { it.size == width }) {
            "All board grid rows must have the same number of columns ($width)"
        }
        val height = parsedRows.size
        val bonuses = LinkedHashMap<Coord, BonusSquareType>()
        for (y in 0 until height) {
            val row = parsedRows[y]
            for (x in 0 until width) {
                val b = row[x]
                if (b != BonusSquareType.NONE) {
                    bonuses[Coord(x, y)] = b
                }
            }
        }
        return BoardPattern(name = name, width = width, height = height, bonuses = bonuses)
            .let { it.copy(bonuses = it.normalizedBonuses()) }
    }

    // -------------------------------------------------------------------------
    // 3. Portable JSON File Format (.json)
    // -------------------------------------------------------------------------

    fun encodeJson(pattern: BoardPattern): String {
        val clean = pattern.normalizedBonuses()
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"format\": \"").append(JSON_FORMAT_ID).append("\",\n")
        sb.append("  \"version\": 1,\n")
        sb.append("  \"name\": \"").append(escapeJsonString(pattern.name.trim())).append("\",\n")
        sb.append("  \"width\": ").append(pattern.width).append(",\n")
        sb.append("  \"height\": ").append(pattern.height).append(",\n")
        sb.append("  \"legend\": {\".\": \"NONE\", \"d\": \"2L\", \"t\": \"3L\", \"D\": \"2W\", \"T\": \"3W\", \"#\": \"BLOCKED\"},\n")
        sb.append("  \"rows\": [\n")
        for (y in 0 until pattern.height) {
            sb.append("    \"")
            for (x in 0 until pattern.width) {
                sb.append(bonusToChar(clean[Coord(x, y)] ?: BonusSquareType.NONE))
            }
            sb.append('"')
            if (y < pattern.height - 1) sb.append(',')
            sb.append('\n')
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    fun decodeJson(jsonText: String): BoardPattern {
        val trimmed = jsonText.trim()
        require(trimmed.startsWith("{") && trimmed.endsWith("}")) { "Invalid JSON board pattern" }
        val name = extractJsonStringField(trimmed, "name")?.takeIf { it.isNotBlank() } ?: "Imported Pattern"
        val declaredW = extractJsonIntField(trimmed, "width")
        val declaredH = extractJsonIntField(trimmed, "height")
        val rows = extractJsonStringArrayField(trimmed, "rows")
        require(rows != null && rows.size in 4..100) { "JSON board pattern must contain 4..100 rows" }
        // Every entry is a board row: no blank or comment rows, and all the same width.
        val cleanedRows = rows.map { it.trim() }
        require(cleanedRows.none { it.isEmpty() || it.startsWith("//") || it.startsWith("#!") }) { "JSON board pattern rows must not be blank" }
        val gridPattern = decodeAsciiGrid(cleanedRows.joinToString("\n"))
        require(gridPattern.height == rows.size) { "JSON board pattern has rows that are not board rows" }
        if (declaredW != null) require(declaredW == gridPattern.width) { "JSON width mismatch" }
        if (declaredH != null) require(declaredH in 4..100) { "JSON height must be in 4..100" }
        if (declaredH != null) require(declaredH == gridPattern.height) { "JSON height mismatch" }
        return gridPattern.copy(name = name)
    }

    // -------------------------------------------------------------------------
    // Auto-Detect Decoder (CWB1:, JSON, ASCII Grid, or CW2:/CW1: Ruleset)
    // -------------------------------------------------------------------------

    fun decode(rawInput: String): BoardPattern {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "Board pattern input is empty" }
        return when {
            trimmed.startsWith(PREFIX_V1) -> decodeCompact(trimmed)
            trimmed.startsWith(RulesetCodec.PREFIX_V2) || trimmed.startsWith(RulesetCodec.PREFIX_V1) -> {
                val ruleset = RulesetCodec.decode(trimmed)
                val bonuses = BonusLayoutGenerator.generate(
                    width = ruleset.boardWidth,
                    height = ruleset.boardHeight,
                    spec = ruleset.bonusLayout
                )
                BoardPattern(
                    name = ruleset.name,
                    width = ruleset.boardWidth,
                    height = ruleset.boardHeight,
                    bonuses = bonuses
                )
            }
            trimmed.startsWith("{") -> decodeJson(trimmed)
            else -> decodeAsciiGrid(trimmed)
        }
    }

    /** Convenience helper to snapshot any [BonusLayoutSpec] into a portable [BoardPattern]. */
    fun fromLayoutSpec(
        name: String,
        width: Int,
        height: Int,
        spec: BonusLayoutSpec
    ): BoardPattern = BoardPattern(
        name = name,
        width = width,
        height = height,
        bonuses = BonusLayoutGenerator.generate(width, height, spec)
    )

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    fun bonusToChar(type: BonusSquareType): Char = when (type) {
        BonusSquareType.NONE -> '.'
        BonusSquareType.DOUBLE_LETTER -> 'd'
        BonusSquareType.TRIPLE_LETTER -> 't'
        BonusSquareType.QUADRUPLE_LETTER -> 'q'
        BonusSquareType.DOUBLE_WORD -> 'D'
        BonusSquareType.TRIPLE_WORD -> 'T'
        BonusSquareType.BLOCKED -> '#'
    }

    private fun tryParseChar(ch: Char): BonusSquareType? = when (ch) {
        '.', '-', '_', '0', ' ' -> BonusSquareType.NONE
        'd', '2', 'l' -> BonusSquareType.DOUBLE_LETTER
        't', '3', 'L' -> BonusSquareType.TRIPLE_LETTER
        'q', '4' -> BonusSquareType.QUADRUPLE_LETTER
        'D', 'w', '*' -> BonusSquareType.DOUBLE_WORD
        'T', 'W' -> BonusSquareType.TRIPLE_WORD
        '#', 'X', 'x', '■' -> BonusSquareType.BLOCKED
        else -> null
    }

    private fun parseChar(ch: Char): BonusSquareType =
        tryParseChar(ch) ?: throw IllegalArgumentException("Unknown board pattern symbol: '$ch'")

    private fun tryParseToken(token: String): BonusSquareType? {
        if (token.length == 1) return tryParseChar(token[0])
        return when (token.uppercase()) {
            ".", "-", "NONE", "N", "0" -> BonusSquareType.NONE
            "2L", "DL" -> BonusSquareType.DOUBLE_LETTER
            "3L", "TL" -> BonusSquareType.TRIPLE_LETTER
            "4L", "QL" -> BonusSquareType.QUADRUPLE_LETTER
            "2W", "DW", "START", "✦", "★" -> BonusSquareType.DOUBLE_WORD
            "3W", "TW" -> BonusSquareType.TRIPLE_WORD
            "BLOCK", "BLOCKED", "WALL", "##", "■" -> BonusSquareType.BLOCKED
            else -> null
        }
    }

    private fun parseToken(token: String): BonusSquareType =
        tryParseToken(token) ?: throw IllegalArgumentException("Unknown board pattern token: '$token'")

    private fun escapeJsonString(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(' ') else append(ch)
            }
        }
    }

    private fun unescapeJsonString(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (val next = s[i + 1]) {
                    '"' -> append('"')
                    '\\' -> append('\\')
                    '/' -> append('/')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    'u' -> if (i + 5 < s.length) {
                        val hex = s.substring(i + 2, i + 6).toIntOrNull(16)
                        if (hex != null) {
                            append(hex.toChar())
                            i += 6
                            continue
                        }
                    }
                    else -> append(next)
                }
                i += 2
            } else {
                append(ch)
                i++
            }
        }
    }

    private fun extractJsonStringField(json: String, field: String): String? {
        val regex = Regex("\"$field\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        val match = regex.find(json) ?: return null
        return unescapeJsonString(match.groupValues[1])
    }

    /**
     * Returns the integer value of [field], or null when the field is absent. A field that is present
     * with anything other than a plain integer (negative, fractional, quoted, …) is rejected.
     */
    private fun extractJsonIntField(json: String, field: String): Int? {
        val keyRegex = Regex("\"$field\"\\s*:\\s*([^,}\\s]+)")
        val raw = keyRegex.find(json)?.groupValues?.get(1) ?: return null
        require(Regex("-?\\d{1,9}").matches(raw)) { "JSON $field must be an integer" }
        return raw.toInt()
    }

    private fun extractJsonStringArrayField(json: String, field: String): List<String>? {
        val arrayRegex = Regex("\"$field\"\\s*:\\s*\\[(.*?)]", setOf(RegexOption.DOT_MATCHES_ALL))
        val inner = arrayRegex.find(json)?.groupValues?.get(1) ?: return null
        val itemRegex = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        return itemRegex.findAll(inner).map { unescapeJsonString(it.groupValues[1]) }.toList()
    }

    private fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) out.write(buf, 0, count)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflateRaw(input: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            var total = 0
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    total += count
                    require(total <= MAX_DECOMPRESSED_BYTES) { "Board pattern exceeds size limit" }
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                } else {
                    break
                }
            }
            require(inflater.finished()) { "Incomplete or malformed board pattern payload" }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
