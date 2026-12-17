package com.competitivewords.core.engine

import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.ExecutedBoardShift
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.ScheduledBoardShift
import com.competitivewords.core.model.ShiftDirection
import com.competitivewords.core.model.ShiftKind
import kotlin.random.Random

/**
 * Pure-Kotlin deterministic engine for **Shifty Mode**.
 *
 * Every [Ruleset.shiftyIntervalTurns] turns, a telegraphed shift executes:
 * - **Row / Column Shift** ([ShiftKind.LINE]): slides tiles along a row or column cyclically by
 *   1 non-blocked square in a telegraphed direction.
 * - **90° Ring Rotation** ([ShiftKind.RING]): rotates the hollow perimeter of an `N×N` square
 *   (`2×2` up to `min(width, height)×min(width, height)`) by 90° clockwise or counter-clockwise.
 *   Can be enabled independently of row/column shifts, and configured as either **center-only**
 *   (concentric rings around the board center) or **fully random** (any valid `N×N` ring within
 *   the board borders).
 *
 * Bonus squares stay anchored to the board while tiles move without collisions or loss.
 */
object ShiftyBoardEngine {

    const val DEFAULT_INTERVAL_TURNS: Int = 3
    val SUPPORTED_INTERVALS: List<Int> = listOf(2, 3, 4, 5, 6)

    fun recommendedIntervalForPlayerCount(playerCount: Int): Int =
        if (playerCount == 3) 4 else DEFAULT_INTERVAL_TURNS

    fun isTurnOrderBalanced(intervalTurns: Int, playerCount: Int): Boolean {
        if (intervalTurns <= 0 || playerCount <= 1) return true
        return gcd(intervalTurns, playerCount) == 1
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = kotlin.math.abs(a)
        var y = kotlin.math.abs(b)
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return x
    }

    /**
     * Returns all non-blocked coordinates along the specified row ([Axis.HORIZONTAL]) or column
     * ([Axis.VERTICAL]) in ascending coordinate order.
     */
    fun lineCoords(board: Board, axis: Axis, index: Int): List<Coord> = when (axis) {
        Axis.HORIZONTAL -> {
            if (index !in 0 until board.height) emptyList()
            else (0 until board.width).map { Coord(it, index) }.filterNot { board.isBlocked(it) }
        }
        Axis.VERTICAL -> {
            if (index !in 0 until board.width) emptyList()
            else (0 until board.height).map { Coord(index, it) }.filterNot { board.isBlocked(it) }
        }
    }

    /**
     * Returns all coordinates on the hollow perimeter of the `size × size` square anchored at
     * `(minX, minY)` in clockwise order, or empty if the ring falls outside [board].
     *
     * For `size = 2`, all 4 cells of the `2×2` square are on the perimeter.
     */
    fun ringPerimeterCoords(board: Board, minX: Int, minY: Int, size: Int): List<Coord> {
        if (size < 2) return emptyList()
        if (minX < 0 || minY < 0 || minX + size > board.width || minY + size > board.height) {
            return emptyList()
        }
        val maxX = minX + size - 1
        val maxY = minY + size - 1
        val out = ArrayList<Coord>(4 * (size - 1))
        for (x in minX..maxX) out += Coord(x, minY)
        for (y in (minY + 1)..maxY) out += Coord(maxX, y)
        for (x in (maxX - 1) downTo minX) out += Coord(x, maxY)
        for (y in (maxY - 1) downTo (minY + 1)) out += Coord(minX, y)
        return out
    }

    /** Returns true if every square on the ring's perimeter is within [board] and non-blocked. */
    fun isRingValid(board: Board, minX: Int, minY: Int, size: Int): Boolean {
        val cells = ringPerimeterCoords(board, minX, minY, size)
        return cells.isNotEmpty() && cells.none { board.isBlocked(it) }
    }

    /** Returns the set of all affected coordinates for [shift] (either line cells or ring perimeter). */
    fun affectedLineCoords(board: Board, shift: ScheduledBoardShift): Set<Coord> =
        if (shift.isRing) {
            ringPerimeterCoords(board, shift.ringMinX, shift.ringMinY, shift.ringSize).toSet()
        } else {
            lineCoords(board, shift.axis, shift.index).toSet()
        }

    /**
     * Returns the destination coordinate for [coord] under [shift], or null if [coord] is not
     * affected by [shift].
     */
    fun previewDestination(board: Board, coord: Coord, shift: ScheduledBoardShift): Coord? {
        if (shift.isRing) {
            val size = shift.ringSize
            val minX = shift.ringMinX
            val minY = shift.ringMinY
            if (!isRingValid(board, minX, minY, size)) return null
            val rx = coord.x - minX
            val ry = coord.y - minY
            if (rx !in 0 until size || ry !in 0 until size) return null
            val onPerimeter = rx == 0 || rx == size - 1 || ry == 0 || ry == size - 1
            if (!onPerimeter) return null
            return when (shift.direction) {
                ShiftDirection.COUNTER_CLOCKWISE -> Coord(minX + ry, minY + (size - 1 - rx))
                else -> Coord(minX + (size - 1 - ry), minY + rx) // CLOCKWISE
            }
        }
        val cells = lineCoords(board, shift.axis, shift.index)
        if (cells.size < 2) return null
        val idx = cells.indexOf(coord)
        if (idx < 0) return null
        val dstIdx = Math.floorMod(idx + shift.direction.delta, cells.size)
        return cells[dstIdx]
    }

    /**
     * Executes [shift] on [board], keeping bonus squares anchored and preserving each tile's
     * `placedOnTurn`.
     */
    fun applyShift(
        board: Board,
        shift: ScheduledBoardShift,
        executedAfterTurnNumber: Int
    ): Pair<Board, ExecutedBoardShift> {
        if (shift.isRing) {
            return applyRingRotation(board, shift, executedAfterTurnNumber)
        }
        val cells = lineCoords(board, shift.axis, shift.index)
        if (cells.size < 2) {
            return board to ExecutedBoardShift(
                axis = shift.axis,
                index = shift.index,
                direction = shift.direction,
                executedAfterTurnNumber = executedAfterTurnNumber,
                movedTileCoords = emptySet(),
                kind = ShiftKind.LINE
            )
        }

        val lineSet = cells.toHashSet()
        val updatedTiles = LinkedHashMap<Coord, PlacedTile>(board.placedTiles.size)
        for ((coord, placed) in board.placedTiles) {
            if (coord !in lineSet) {
                updatedTiles[coord] = placed
            }
        }

        val movedDestinations = LinkedHashSet<Coord>()
        for (i in cells.indices) {
            val src = cells[i]
            val existing = board.tileAt(src) ?: continue
            val dst = cells[Math.floorMod(i + shift.direction.delta, cells.size)]
            updatedTiles[dst] = existing.copy(coord = dst)
            movedDestinations += dst
        }

        val shiftedBoard = board.copy(placedTiles = updatedTiles)
        val event = ExecutedBoardShift(
            axis = shift.axis,
            index = shift.index,
            direction = shift.direction,
            executedAfterTurnNumber = executedAfterTurnNumber,
            movedTileCoords = movedDestinations,
            kind = ShiftKind.LINE
        )
        return shiftedBoard to event
    }

    private fun applyRingRotation(
        board: Board,
        shift: ScheduledBoardShift,
        executedAfterTurnNumber: Int
    ): Pair<Board, ExecutedBoardShift> {
        val cells = ringPerimeterCoords(board, shift.ringMinX, shift.ringMinY, shift.ringSize)
        if (cells.isEmpty() || cells.any { board.isBlocked(it) }) {
            return board to ExecutedBoardShift(
                axis = shift.axis,
                index = shift.index,
                direction = shift.direction,
                executedAfterTurnNumber = executedAfterTurnNumber,
                movedTileCoords = emptySet(),
                kind = ShiftKind.RING,
                ringMinX = shift.ringMinX,
                ringMinY = shift.ringMinY,
                ringSize = shift.ringSize
            )
        }

        val ringSet = cells.toHashSet()
        val updatedTiles = LinkedHashMap<Coord, PlacedTile>(board.placedTiles.size)
        for ((coord, placed) in board.placedTiles) {
            if (coord !in ringSet) {
                updatedTiles[coord] = placed
            }
        }

        val movedDestinations = LinkedHashSet<Coord>()
        for (src in cells) {
            val existing = board.tileAt(src) ?: continue
            val dst = previewDestination(board, src, shift) ?: src
            updatedTiles[dst] = existing.copy(coord = dst)
            movedDestinations += dst
        }

        val shiftedBoard = board.copy(placedTiles = updatedTiles)
        val event = ExecutedBoardShift(
            axis = shift.axis,
            index = shift.index,
            direction = shift.direction,
            executedAfterTurnNumber = executedAfterTurnNumber,
            movedTileCoords = movedDestinations,
            kind = ShiftKind.RING,
            ringMinX = shift.ringMinX,
            ringMinY = shift.ringMinY,
            ringSize = shift.ringSize
        )
        return shiftedBoard to event
    }

    private data class RingSpec(
        val minX: Int,
        val minY: Int,
        val size: Int,
        val tileCount: Int
    )

    /**
     * Lists all valid concentric square rings centered on the board's center (from smallest
     * symmetric size—`2×2` on even dimensions, `3×3` on odd dimensions—up to `min(W, H)`).
     */
    /** First valid ring (smallest size, top-left first) anywhere on [board], or null if none exists. */
    private fun anyValidRing(board: Board, maxSize: Int): Triple<Int, Int, Int>? {
        for (size in 2..maxSize) {
            for (minY in 0..(board.height - size)) {
                for (minX in 0..(board.width - size)) {
                    if (isRingValid(board, minX, minY, size)) return Triple(minX, minY, size)
                }
            }
        }
        return null
    }

    fun centerRingSpecs(board: Board): List<Triple<Int, Int, Int>> {
        val maxSize = minOf(board.width, board.height)
        if (maxSize < 2) return emptyList()
        val startSize = if (maxSize % 2 == 0) 2 else 3
        val out = mutableListOf<Triple<Int, Int, Int>>()
        var s = startSize
        while (s <= maxSize) {
            val minX = (board.width - s) / 2
            val minY = (board.height - s) / 2
            if (isRingValid(board, minX, minY, s)) {
                out += Triple(minX, minY, s)
            }
            s += 2
        }
        return out
    }

    private fun shouldPickRingKind(
        ruleset: Ruleset,
        previousShift: ExecutedBoardShift?,
        rng: Random
    ): Boolean {
        val allowLine = ruleset.effectiveShiftyLineShifts
        val allowRing = ruleset.effectiveShiftyRingRotation
        if (allowRing && !allowLine) return true
        if (!allowRing) return false
        // Both enabled: alternate favor (65% opposite kind, 35% same kind) for crisp variety
        return when (previousShift?.kind) {
            ShiftKind.LINE -> rng.nextDouble() < 0.65
            ShiftKind.RING -> rng.nextDouble() < 0.35
            null -> rng.nextBoolean()
        }
    }

    /**
     * Picks the opening telegraphed shift on Turn 1 when the board is still empty, targeting a
     * Start Zone line or ring so the opening play is guaranteed to interact with it.
     */
    fun pickInitialShift(
        board: Board,
        matchId: String,
        ruleset: Ruleset
    ): ScheduledBoardShift? {
        if (!ruleset.isShiftyMode) return null
        val seed = computeSeed(
            matchId = matchId,
            rulesetSeed = ruleset.bonusLayout.seed,
            triggerTurn = ruleset.shiftyIntervalTurns,
            tileCount = 0,
            lastAxisOrd = -1,
            lastIndex = -1
        )
        val rng = Random(seed)

        if (shouldPickRingKind(ruleset, previousShift = null, rng = rng)) {
            pickInitialRingShift(board, ruleset, ruleset.shiftyIntervalTurns, rng)?.let { return it }
            if (!ruleset.effectiveShiftyLineShifts) return null
        }

        return pickInitialLineShift(board, ruleset.shiftyIntervalTurns, rng)
    }

    private fun pickInitialLineShift(
        board: Board,
        triggerAfterTurnNumber: Int,
        rng: Random
    ): ScheduledBoardShift {
        val startRows = board.startZone.yRange.filter { lineCoords(board, Axis.HORIZONTAL, it).size >= 2 }
        val startCols = board.startZone.xRange.filter { lineCoords(board, Axis.VERTICAL, it).size >= 2 }
        val candidates = buildList {
            for (y in startRows) add(Axis.HORIZONTAL to y)
            for (x in startCols) add(Axis.VERTICAL to x)
        }
        val (axis, index) = if (candidates.isNotEmpty()) {
            candidates[rng.nextInt(candidates.size)]
        } else {
            Axis.HORIZONTAL to (board.height / 2).coerceIn(0, board.height - 1)
        }
        val dir = pickDirectionForLine(board, axis, index, rng)
        return ScheduledBoardShift(
            axis = axis,
            index = index,
            direction = dir,
            triggerAfterTurnNumber = triggerAfterTurnNumber,
            kind = ShiftKind.LINE
        )
    }

    private fun pickInitialRingShift(
        board: Board,
        ruleset: Ruleset,
        triggerAfterTurnNumber: Int,
        rng: Random
    ): ScheduledBoardShift? {
        val maxSize = minOf(board.width, board.height)
        if (maxSize < 2) return null
        val dir = if (rng.nextBoolean()) ShiftDirection.CLOCKWISE else ShiftDirection.COUNTER_CLOCKWISE

        if (ruleset.shiftyRingCenterOnly) {
            val centerRings = centerRingSpecs(board)
            if (centerRings.isEmpty()) return null
            // Opening turn: pick from the innermost 1..2 centered rings so opening words immediately hit it
            val pool = centerRings.take(2)
            val (minX, minY, size) = pool[rng.nextInt(pool.size)]
            return ScheduledBoardShift(
                axis = Axis.HORIZONTAL,
                index = minY,
                direction = dir,
                triggerAfterTurnNumber = triggerAfterTurnNumber,
                kind = ShiftKind.RING,
                ringMinX = minX,
                ringMinY = minY,
                ringSize = size
            )
        }

        // Fully random opening ring: prefer rings whose perimeter crosses the Start Zone so Turn 1 interacts with it
        val startSquares = board.startZone.squares().toSet()
        val bySize = LinkedHashMap<Int, MutableList<Pair<Int, Int>>>()
        for (size in 2..maxSize) {
            for (minY in 0..(board.height - size)) {
                for (minX in 0..(board.width - size)) {
                    val onBorderOfStart = startSquares.any { s ->
                        val rx = s.x - minX
                        val ry = s.y - minY
                        rx in 0 until size && ry in 0 until size &&
                            (rx == 0 || rx == size - 1 || ry == 0 || ry == size - 1)
                    }
                    if (!onBorderOfStart) continue
                    if (!isRingValid(board, minX, minY, size)) continue
                    bySize.getOrPut(size) { mutableListOf() }.add(minX to minY)
                }
            }
        }
        if (bySize.isEmpty()) {
            // Fallback: a centred ring, else any valid ring anywhere on the board
            val centerFallback = centerRingSpecs(board).firstOrNull() ?: anyValidRing(board, maxSize) ?: return null
            return ScheduledBoardShift(
                axis = Axis.HORIZONTAL,
                index = centerFallback.second,
                direction = dir,
                triggerAfterTurnNumber = triggerAfterTurnNumber,
                kind = ShiftKind.RING,
                ringMinX = centerFallback.first,
                ringMinY = centerFallback.second,
                ringSize = centerFallback.third
            )
        }
        val chosenSize = bySize.keys.elementAt(rng.nextInt(bySize.size))
        val positions = bySize.getValue(chosenSize)
        val (minX, minY) = positions[rng.nextInt(positions.size)]
        return ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = minY,
            direction = dir,
            triggerAfterTurnNumber = triggerAfterTurnNumber,
            kind = ShiftKind.RING,
            ringMinX = minX,
            ringMinY = minY,
            ringSize = chosenSize
        )
    }

    /**
     * Deterministically selects the next balanced telegraphed shift (row/column slide or 90° ring rotation).
     */
    fun pickNextShift(
        board: Board,
        matchId: String,
        ruleset: Ruleset,
        triggerAfterTurnNumber: Int,
        previousShift: ExecutedBoardShift?
    ): ScheduledBoardShift? {
        if (!ruleset.isShiftyMode) return null
        val seed = computeSeed(
            matchId = matchId,
            rulesetSeed = ruleset.bonusLayout.seed,
            triggerTurn = triggerAfterTurnNumber,
            tileCount = board.placedTiles.size,
            lastAxisOrd = if (previousShift?.isRing == true) 7 + previousShift.ringSize else (previousShift?.axis?.ordinal ?: -1),
            lastIndex = if (previousShift?.isRing == true) (previousShift.ringMinX * 31 + previousShift.ringMinY) else (previousShift?.index ?: -1)
        )
        val rng = Random(seed)

        val tryRingFirst = shouldPickRingKind(ruleset, previousShift, rng)
        if (tryRingFirst) {
            pickNextRingShift(board, ruleset, triggerAfterTurnNumber, previousShift, rng)?.let { return it }
            if (!ruleset.effectiveShiftyLineShifts) {
                return pickInitialRingShift(board, ruleset, triggerAfterTurnNumber, rng)
            }
        }

        val linePick = pickNextLineShift(board, matchId, ruleset, triggerAfterTurnNumber, previousShift, rng)
        if (linePick != null) return linePick
        if (ruleset.effectiveShiftyRingRotation) {
            return pickNextRingShift(board, ruleset, triggerAfterTurnNumber, previousShift, rng)
                ?: pickInitialRingShift(board, ruleset, triggerAfterTurnNumber, rng)
        }
        return null
    }

    /** Prefix counts of squares matching [predicate], by row and by column. */
    private class PerimeterCounter(width: Int, height: Int, predicate: (Coord) -> Boolean) {
        // rows[y][x] = matches in row y before column x; cols[x][y] = matches in column x before row y.
        private val rows = Array(height) { IntArray(width + 1) }
        private val cols = Array(width) { IntArray(height + 1) }

        init {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val hit = if (predicate(Coord(x, y))) 1 else 0
                    rows[y][x + 1] = rows[y][x] + hit
                    cols[x][y + 1] = cols[x][y] + hit
                }
            }
        }

        private fun row(y: Int, fromX: Int, toX: Int) = rows[y][toX + 1] - rows[y][fromX]
        private fun col(x: Int, fromY: Int, toY: Int) = if (toY < fromY) 0 else cols[x][toY + 1] - cols[x][fromY]

        /** Matches on the perimeter of the [size]x[size] square at ([minX], [minY]), each counted once. */
        fun onPerimeter(minX: Int, minY: Int, size: Int): Int {
            val maxX = minX + size - 1
            val maxY = minY + size - 1
            return row(minY, minX, maxX) + row(maxY, minX, maxX) +
                col(minX, minY + 1, maxY - 1) + col(maxX, minY + 1, maxY - 1)
        }
    }

    private fun pickNextRingShift(
        board: Board,
        ruleset: Ruleset,
        triggerAfterTurnNumber: Int,
        previousShift: ExecutedBoardShift?,
        rng: Random
    ): ScheduledBoardShift? {
        val maxSize = minOf(board.width, board.height)
        if (maxSize < 2) return null

        val allSpecs = mutableListOf<RingSpec>()
        val populatedBySize = LinkedHashMap<Int, MutableList<RingSpec>>()

        if (ruleset.shiftyRingCenterOnly) {
            for ((minX, minY, size) in centerRingSpecs(board)) {
                val count = countTilesOnRing(board, minX, minY, size)
                val spec = RingSpec(minX, minY, size, count)
                allSpecs += spec
                if (count > 0) {
                    populatedBySize.getOrPut(size) { mutableListOf() }.add(spec)
                }
            }
        } else {
            val placed = board.placedTiles.keys
            if (placed.isEmpty()) {
                return pickInitialRingShift(board, ruleset, triggerAfterTurnNumber, rng)
            }
            // Row and column prefix counts of occupied and blocked squares, so each candidate
            // perimeter is counted in O(1) instead of scanning every placed tile.
            val occupied = PerimeterCounter(board.width, board.height) { c -> c in placed }
            val blocked = PerimeterCounter(board.width, board.height) { c -> board.isBlocked(c) }
            for (size in 2..maxSize) {
                val listForSize = mutableListOf<RingSpec>()
                for (minY in 0..(board.height - size)) {
                    for (minX in 0..(board.width - size)) {
                        val count = occupied.onPerimeter(minX, minY, size)
                        if (count == 0) continue
                        if (blocked.onPerimeter(minX, minY, size) > 0) continue
                        listForSize += RingSpec(minX, minY, size, count)
                    }
                }
                if (listForSize.isNotEmpty()) {
                    populatedBySize[size] = listForSize
                }
            }
        }

        if (populatedBySize.isEmpty()) {
            // Board empty or no populated center rings yet
            if (allSpecs.isNotEmpty()) {
                val pick = allSpecs[rng.nextInt(allSpecs.size)]
                val dir = pickRingDirection(previousShift, rng)
                return ScheduledBoardShift(
                    axis = Axis.HORIZONTAL,
                    index = pick.minY,
                    direction = dir,
                    triggerAfterTurnNumber = triggerAfterTurnNumber,
                    kind = ShiftKind.RING,
                    ringMinX = pick.minX,
                    ringMinY = pick.minY,
                    ringSize = pick.size
                )
            }
            return null
        }

        // Remove exact repeat of previous ring whenever another populated candidate exists
        val totalPopulated = populatedBySize.values.sumOf { it.size }
        val filteredBySize = LinkedHashMap<Int, List<RingSpec>>()
        for ((size, specs) in populatedBySize) {
            val filtered = if (previousShift?.isRing == true && totalPopulated > 1) {
                specs.filterNot {
                    it.size == previousShift.ringSize &&
                        it.minX == previousShift.ringMinX &&
                        it.minY == previousShift.ringMinY
                }
            } else {
                specs
            }
            if (filtered.isNotEmpty()) filteredBySize[size] = filtered
        }
        val activeBySize = if (filteredBySize.isNotEmpty()) filteredBySize else populatedBySize

        // Sample ring size first so every ring size (2×2 up to border max) has fair representation
        // rather than small 2×2 rings drowning out larger rings by position count.
        val sizes = activeBySize.keys.toList()
        val chosenSize = sizes[rng.nextInt(sizes.size)]
        val candidatesForSize = activeBySize.getValue(chosenSize)

        var totalWeight = 0.0
        val weights = DoubleArray(candidatesForSize.size) { i ->
            val tc = candidatesForSize[i].tileCount
            val w = when {
                tc <= 4 -> 3.0
                tc <= 8 -> 1.8
                else -> 0.85
            }
            totalWeight += w
            w
        }
        var roll = rng.nextDouble() * totalWeight
        var chosen = candidatesForSize.last()
        for (i in candidatesForSize.indices) {
            roll -= weights[i]
            if (roll <= 0.0) {
                chosen = candidatesForSize[i]
                break
            }
        }

        val dir = pickRingDirection(previousShift, rng)
        return ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = chosen.minY,
            direction = dir,
            triggerAfterTurnNumber = triggerAfterTurnNumber,
            kind = ShiftKind.RING,
            ringMinX = chosen.minX,
            ringMinY = chosen.minY,
            ringSize = chosen.size
        )
    }

    private fun pickRingDirection(previousShift: ExecutedBoardShift?, rng: Random): ShiftDirection {
        return when (previousShift?.direction) {
            ShiftDirection.CLOCKWISE -> if (rng.nextDouble() < 0.60) ShiftDirection.COUNTER_CLOCKWISE else ShiftDirection.CLOCKWISE
            ShiftDirection.COUNTER_CLOCKWISE -> if (rng.nextDouble() < 0.60) ShiftDirection.CLOCKWISE else ShiftDirection.COUNTER_CLOCKWISE
            else -> if (rng.nextBoolean()) ShiftDirection.CLOCKWISE else ShiftDirection.COUNTER_CLOCKWISE
        }
    }

    private fun countTilesOnRing(board: Board, minX: Int, minY: Int, size: Int): Int {
        val maxX = minX + size - 1
        val maxY = minY + size - 1
        var count = 0
        for (c in board.placedTiles.keys) {
            if (c.x in minX..maxX && c.y in minY..maxY &&
                (c.x == minX || c.x == maxX || c.y == minY || c.y == maxY)
            ) {
                count++
            }
        }
        return count
    }

    private fun pickNextLineShift(
        board: Board,
        matchId: String,
        ruleset: Ruleset,
        triggerAfterTurnNumber: Int,
        previousShift: ExecutedBoardShift?,
        rng: Random
    ): ScheduledBoardShift? {
        data class LineCandidate(
            val axis: Axis,
            val index: Int,
            val tileCount: Int,
            val cellCount: Int
        )

        val occupied = mutableListOf<LineCandidate>()
        for (y in 0 until board.height) {
            val cells = lineCoords(board, Axis.HORIZONTAL, y)
            if (cells.size < 2) continue
            val count = cells.count { board.tileAt(it) != null }
            if (count > 0) occupied += LineCandidate(Axis.HORIZONTAL, y, count, cells.size)
        }
        for (x in 0 until board.width) {
            val cells = lineCoords(board, Axis.VERTICAL, x)
            if (cells.size < 2) continue
            val count = cells.count { board.tileAt(it) != null }
            if (count > 0) occupied += LineCandidate(Axis.VERTICAL, x, count, cells.size)
        }

        if (occupied.isEmpty()) {
            return pickInitialLineShift(board, triggerAfterTurnNumber, rng)
        }

        // Avoid shifting the exact same row/column twice in a row whenever another occupied line exists.
        val filtered = if (previousShift != null && !previousShift.isRing && occupied.size > 1) {
            occupied.filterNot { it.axis == previousShift.axis && it.index == previousShift.index }
                .ifEmpty { occupied }
        } else {
            occupied
        }

        var totalWeight = 0.0
        val weights = DoubleArray(filtered.size) { i ->
            val c = filtered[i]
            val densityWeight = when {
                c.tileCount == c.cellCount -> 0.85
                c.tileCount <= 4 -> 3.0
                c.tileCount <= 6 -> 1.5
                else -> 0.65
            }
            val axisWeight = if (previousShift != null && !previousShift.isRing && c.axis != previousShift.axis) 2.0 else 1.0
            val w = densityWeight * axisWeight
            totalWeight += w
            w
        }

        var roll = rng.nextDouble() * totalWeight
        var chosen = filtered.last()
        for (i in filtered.indices) {
            roll -= weights[i]
            if (roll <= 0.0) {
                chosen = filtered[i]
                break
            }
        }

        val dir = pickDirectionForLine(board, chosen.axis, chosen.index, rng)
        return ScheduledBoardShift(
            axis = chosen.axis,
            index = chosen.index,
            direction = dir,
            triggerAfterTurnNumber = triggerAfterTurnNumber,
            kind = ShiftKind.LINE
        )
    }

    private fun pickDirectionForLine(
        board: Board,
        axis: Axis,
        index: Int,
        rng: Random
    ): ShiftDirection {
        val neg = if (axis == Axis.HORIZONTAL) ShiftDirection.LEFT else ShiftDirection.UP
        val pos = if (axis == Axis.HORIZONTAL) ShiftDirection.RIGHT else ShiftDirection.DOWN
        val wrapsNaturally = if (axis == Axis.HORIZONTAL) board.topology.wrapHorizontal else board.topology.wrapVertical
        if (wrapsNaturally) {
            return if (rng.nextBoolean()) pos else neg
        }

        val cells = lineCoords(board, axis, index)
        if (cells.size < 2) return if (rng.nextBoolean()) pos else neg

        val firstHasTile = board.tileAt(cells.first()) != null
        val lastHasTile = board.tileAt(cells.last()) != null
        val negWeight = if (firstHasTile && !lastHasTile) 1.0 else if (!firstHasTile && lastHasTile) 2.2 else 1.0
        val posWeight = if (lastHasTile && !firstHasTile) 1.0 else if (!lastHasTile && firstHasTile) 2.2 else 1.0
        return if (rng.nextDouble() * (negWeight + posWeight) < posWeight) pos else neg
    }

    /**
     * Checks whether a scheduled board shift is due after [completedTurnNumber] and, if so,
     * executes the shift and telegraphs the next shift.
     */
    fun advanceShiftIfDue(state: MatchState, completedTurnNumber: Int): MatchState {
        if (!state.ruleset.isShiftyMode || state.status != MatchStatus.IN_PROGRESS) return state

        val scheduled = state.pendingBoardShift ?: pickInitialShift(
            board = state.board,
            matchId = state.matchId,
            ruleset = state.ruleset
        ) ?: return state

        if (completedTurnNumber < scheduled.triggerAfterTurnNumber) {
            return if (state.pendingBoardShift == null) state.copy(pendingBoardShift = scheduled) else state
        }

        // Defer a shift due on the currently challengeable turn, but allow an overdue shift from an
        // already-accepted earlier turn (after the opponent declined to challenge and played a word)
        // to execute cleanly instead of stalling across consecutive plays.
        val pendingChallenge = state.pendingChallenge
        if (pendingChallenge != null && scheduled.triggerAfterTurnNumber >= pendingChallenge.turnNumber) {
            return if (state.pendingBoardShift == null) state.copy(pendingBoardShift = scheduled) else state
        }

        val (shiftedBoard, executed) = applyShift(
            board = state.board,
            shift = scheduled,
            executedAfterTurnNumber = completedTurnNumber
        )
        val nextScheduled = pickNextShift(
            board = shiftedBoard,
            matchId = state.matchId,
            ruleset = state.ruleset,
            triggerAfterTurnNumber = completedTurnNumber + state.ruleset.shiftyIntervalTurns,
            previousShift = executed
        )
        return state.copy(
            board = shiftedBoard,
            pendingBoardShift = nextScheduled,
            lastBoardShift = executed,
            shiftHistory = state.shiftHistory + executed
        )
    }

    /**
     * Returns how many turns remain (inclusive of the current active turn) until the telegraphed
     * shift fires: `1` means the shift triggers immediately after this turn!
     */
    fun turnsUntilShift(state: MatchState): Int? {
        if (!state.ruleset.isShiftyMode || state.status != MatchStatus.IN_PROGRESS) return null
        val pending = state.pendingBoardShift ?: return null
        return (pending.triggerAfterTurnNumber - state.turnNumber + 1).coerceAtLeast(1)
    }

    private fun computeSeed(
        matchId: String,
        rulesetSeed: Long,
        triggerTurn: Int,
        tileCount: Int,
        lastAxisOrd: Int,
        lastIndex: Int
    ): Long {
        var h = 1125899906842597L xor rulesetSeed
        for (ch in matchId) {
            h = h * 31L + ch.code.toLong()
        }
        h = h * 6364136223846793005L + triggerTurn.toLong()
        h = h * 1442695040888963407L + tileCount.toLong()
        h = h * 31L + (lastAxisOrd + 7).toLong()
        h = h * 31L + (lastIndex + 19).toLong()
        return h
    }
}
