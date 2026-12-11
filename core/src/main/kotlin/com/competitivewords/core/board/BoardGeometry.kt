package com.competitivewords.core.board

import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.Tile

/**
 * Pure board geometry & word extraction across 4x4..100x100 Flat, Horizontal Wrap,
 * Vertical Wrap, and Torus boards, including closed-loop cyclic reading support.
 */
object BoardGeometry {

    data class ExtractedSpan(
        val spanKey: String, // e.g. "H:0" or "V:3"
        val axis: Axis,
        val coords: List<Coord>,
        val symbols: List<String>,
        val isClosedLoop: Boolean
    ) {
        /**
         * Returns all valid reading candidates as (startIndexInCoords, wordString, orderedCoords).
         * For non-closed-loop spans, returns the standard forward reading (left-to-right / top-to-bottom),
         * plus the reverse reading (right-to-left / bottom-to-top) when [allowReverse] is enabled.
         * For closed-loop wrapped spans (where every square along the axis is filled),
         * returns all cyclic rotations in forward reading order, plus reverse cyclic rotations when [allowReverse] is enabled.
         */
        fun readingCandidates(allowReverse: Boolean = false): List<ReadingCandidate> {
            if (!isClosedLoop) {
                val forward = ReadingCandidate(0, symbols.joinToString(""), coords, isReversed = false)
                if (!allowReverse) return listOf(forward)
                val reversed = ReadingCandidate(-1, symbols.asReversed().joinToString(""), coords.asReversed(), isReversed = true)
                return listOf(forward, reversed)
            }
            val n = coords.size
            val forward = (0 until n).map { start ->
                val rotatedCoords = (0 until n).map { i -> coords[(start + i) % n] }
                val rotatedSymbols = (0 until n).map { i -> symbols[(start + i) % n] }
                ReadingCandidate(start, rotatedSymbols.joinToString(""), rotatedCoords, isReversed = false)
            }
            if (!allowReverse) return forward
            val reversed = (0 until n).map { start ->
                val rotatedCoords = (0 until n).map { i -> coords[(start - i + n) % n] }
                val rotatedSymbols = (0 until n).map { i -> symbols[(start - i + n) % n] }
                ReadingCandidate(n + start, rotatedSymbols.joinToString(""), rotatedCoords, isReversed = true)
            }
            return forward + reversed
        }
    }

    data class ReadingCandidate(
        val rotationStart: Int,
        val word: String,
        val coords: List<Coord>,
        val isReversed: Boolean = false
    )

    enum class PlacementGeometryError {
        EMPTY_PLACEMENT,
        OUT_OF_BOUNDS,
        SQUARE_OCCUPIED,
        BLANK_NEEDS_SYMBOL,
        NOT_SINGLE_LINE,
        OPENING_START_ZONE,
        OPENING_MIN_TWO,
        MUST_CONNECT_EXISTING,
        NOT_CONTIGUOUS,
        NO_WORD_FORMED,
        SQUARE_BLOCKED
    }

    sealed class PlacementGeometryResult {
        data class Valid(
            val primaryAxis: Axis,
            val spans: List<ExtractedSpan>
        ) : PlacementGeometryResult()

        data class Invalid(
            val reason: String,
            val error: PlacementGeometryError = PlacementGeometryError.EMPTY_PLACEMENT
        ) : PlacementGeometryResult()
    }

    fun extractPlacementSpans(
        board: Board,
        newPlacements: Map<Coord, Tile>,
        allowDisconnected: Boolean = false
    ): PlacementGeometryResult {
        if (newPlacements.isEmpty()) {
            return PlacementGeometryResult.Invalid("Must place at least one Tile", PlacementGeometryError.EMPTY_PLACEMENT)
        }

        // 1. Validate bounds, emptiness, and Blank assignments
        for ((coord, tile) in newPlacements) {
            if (coord.x !in 0 until board.width || coord.y !in 0 until board.height) {
                return PlacementGeometryResult.Invalid("Coordinate $coord is outside board ${board.width}×${board.height}", PlacementGeometryError.OUT_OF_BOUNDS)
            }
            if (board.isBlocked(coord)) {
                return PlacementGeometryResult.Invalid("Square $coord is blocked", PlacementGeometryError.SQUARE_BLOCKED)
            }
            if (board.tileAt(coord) != null) {
                return PlacementGeometryResult.Invalid("Square $coord is already occupied", PlacementGeometryError.SQUARE_OCCUPIED)
            }
            if (tile.effectiveSymbol.isEmpty()) {
                return PlacementGeometryResult.Invalid("Blank Tile at $coord must be assigned a Symbol", PlacementGeometryError.BLANK_NEEDS_SYMBOL)
            }
        }

        val coords = newPlacements.keys.toList()
        val sameRow = coords.all { it.y == coords.first().y }
        val sameCol = coords.all { it.x == coords.first().x }
        if (!sameRow && !sameCol) {
            return PlacementGeometryResult.Invalid("All placed Tiles must lie in a single row or column", PlacementGeometryError.NOT_SINGLE_LINE)
        }

        // 2. Validate Start Zone / Anchor connectivity
        if (board.isEmpty()) {
            val coversStartZone = coords.any { board.startZone.contains(it) }
            if (!coversStartZone && !allowDisconnected) {
                return PlacementGeometryResult.Invalid("Opening play must cover at least one square in the Start Zone", PlacementGeometryError.OPENING_START_ZONE)
            }
            if (coords.size < 2) {
                return PlacementGeometryResult.Invalid("Opening word must be at least 2 Tiles long", PlacementGeometryError.OPENING_MIN_TWO)
            }
        } else {
            val touchesExisting = coords.any { c ->
                orthogonalNeighbors(board, c).any { neighbor -> board.tileAt(neighbor) != null }
            }
            if (!touchesExisting) {
                if (!allowDisconnected) {
                    return PlacementGeometryResult.Invalid("Play must connect to at least one existing Tile on the Board", PlacementGeometryError.MUST_CONNECT_EXISTING)
                }
                if (coords.size < 2) {
                    return PlacementGeometryResult.Invalid("Island Anchor word must be at least 2 Tiles long", PlacementGeometryError.OPENING_MIN_TWO)
                }
            }
        }

        val symbolLookup: (Coord) -> String? = { c ->
            newPlacements[c]?.effectiveSymbol ?: board.tileAt(c)?.tile?.effectiveSymbol
        }

        // 3. Determine primary axis and verify contiguity (handling wrapped axes!)
        val candidateAxes = when {
            coords.size == 1 -> listOf(Axis.HORIZONTAL, Axis.VERTICAL)
            sameRow -> listOf(Axis.HORIZONTAL)
            else -> listOf(Axis.VERTICAL)
        }

        val primaryAxis = if (coords.size == 1) {
            val hSpan = extractSpanThrough(board, coords.first(), Axis.HORIZONTAL, symbolLookup)
            val vSpan = extractSpanThrough(board, coords.first(), Axis.VERTICAL, symbolLookup)
            if (hSpan.coords.size >= vSpan.coords.size) Axis.HORIZONTAL else Axis.VERTICAL
        } else {
            candidateAxes.first()
        }

        val mainSpan = extractSpanThrough(board, coords.first(), primaryAxis, symbolLookup)
        val mainCoordSet = mainSpan.coords.toSet()
        if (!coords.all { it in mainCoordSet }) {
            return PlacementGeometryResult.Invalid("Placed Tiles must form a single contiguous line without gaps", PlacementGeometryError.NOT_CONTIGUOUS)
        }

        val spans = mutableListOf<ExtractedSpan>()
        if (mainSpan.coords.size >= 2) {
            spans.add(mainSpan)
        }

        // 4. Extract perpendicular cross-words formed by every newly placed Tile
        val crossAxis = if (primaryAxis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
        val seenSpanKeys = spans.map { it.spanKey }.toMutableSet()
        for (coord in coords.sorted()) {
            val crossSpan = extractSpanThrough(board, coord, crossAxis, symbolLookup)
            if (crossSpan.coords.size >= 2 && seenSpanKeys.add(crossSpan.spanKey)) {
                spans.add(crossSpan)
            }
        }

        if (spans.isEmpty()) {
            return PlacementGeometryResult.Invalid("Play must form at least one word of length 2 or more", PlacementGeometryError.NO_WORD_FORMED)
        }

        return PlacementGeometryResult.Valid(primaryAxis = primaryAxis, spans = spans)
    }

    fun orthogonalNeighbors(board: Board, coord: Coord): List<Coord> {
        val list = mutableListOf<Coord>()
        board.topology.step(coord, Axis.HORIZONTAL, -1, board.width, board.height)?.takeIf { !board.isBlocked(it) }?.let(list::add)
        board.topology.step(coord, Axis.HORIZONTAL, 1, board.width, board.height)?.takeIf { !board.isBlocked(it) }?.let(list::add)
        board.topology.step(coord, Axis.VERTICAL, -1, board.width, board.height)?.takeIf { !board.isBlocked(it) }?.let(list::add)
        board.topology.step(coord, Axis.VERTICAL, 1, board.width, board.height)?.takeIf { !board.isBlocked(it) }?.let(list::add)
        return list.distinct()
    }

    fun extractSpanThrough(
        board: Board,
        anchor: Coord,
        axis: Axis,
        symbolLookup: (Coord) -> String?
    ): ExtractedSpan {
        val axisLength = if (axis == Axis.HORIZONTAL) board.width else board.height
        val wraps = if (axis == Axis.HORIZONTAL) board.topology.wrapHorizontal else board.topology.wrapVertical

        // Walk backward to find the start of the occupied run (stopping if we detect a full closed loop)
        var start = anchor
        var walkedBack = 0
        while (walkedBack < axisLength) {
            val prev = board.topology.step(start, axis, -1, board.width, board.height) ?: break
            if (symbolLookup(prev) == null) break
            if (prev == anchor) {
                // Every single cell along this wrapped axis is occupied -> Closed Loop!
                val loopCoords = (0 until axisLength).map { i ->
                    if (axis == Axis.HORIZONTAL) Coord(i, anchor.y) else Coord(anchor.x, i)
                }
                val loopSymbols = loopCoords.map { symbolLookup(it)!! }
                val key = if (axis == Axis.HORIZONTAL) "H:${anchor.y}" else "V:${anchor.x}"
                return ExtractedSpan(
                    spanKey = key,
                    axis = axis,
                    coords = loopCoords,
                    symbols = loopSymbols,
                    isClosedLoop = wraps
                )
            }
            start = prev
            walkedBack++
        }

        // Walk forward from start collecting contiguous occupied squares (capped at axisLength)
        val collectedCoords = mutableListOf<Coord>()
        val collectedSymbols = mutableListOf<String>()
        var curr: Coord? = start
        while (curr != null && collectedCoords.size < axisLength) {
            val sym = symbolLookup(curr) ?: break
            collectedCoords.add(curr)
            collectedSymbols.add(sym)
            val next = board.topology.step(curr, axis, 1, board.width, board.height)
            if (next == start) break
            curr = next
        }

        val closedLoop = wraps && collectedCoords.size == axisLength
        val orderedCoords = if (closedLoop) {
            (0 until axisLength).map { i ->
                if (axis == Axis.HORIZONTAL) Coord(i, anchor.y) else Coord(anchor.x, i)
            }
        } else {
            collectedCoords
        }
        val orderedSymbols = orderedCoords.map { symbolLookup(it)!! }
        val key = if (axis == Axis.HORIZONTAL) {
            "H:${anchor.y}:${orderedCoords.first().x}"
        } else {
            "V:${anchor.x}:${orderedCoords.first().y}"
        }

        return ExtractedSpan(
            spanKey = key,
            axis = axis,
            coords = orderedCoords,
            symbols = orderedSymbols,
            isClosedLoop = closedLoop
        )
    }

    /**
     * Returns all empty squares orthogonally adjacent to at least one placed Tile
     * (or the Start Zone squares if the Board is empty). Essential for keeping AI
     * move search fast on 100x100 boards.
     */
    fun findAnchorSquares(board: Board): List<Coord> {
        if (board.isEmpty()) {
            return board.startZone.squares().filter { !board.isBlocked(it) }
        }
        val anchors = LinkedHashSet<Coord>()
        for (coord in board.placedTiles.keys) {
            for (neighbor in orthogonalNeighbors(board, coord)) {
                if (board.tileAt(neighbor) == null && !board.isBlocked(neighbor)) {
                    anchors.add(neighbor)
                }
            }
        }
        return anchors.toList()
    }
}
