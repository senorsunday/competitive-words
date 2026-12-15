package com.competitivewords.core.ai

import com.competitivewords.core.board.BoardGeometry
import com.competitivewords.core.engine.ShiftyBoardEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.FormedWord
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.ScheduledBoardShift

/**
 * Public-board analysis used by stronger AI levels to judge what a move gives away.
 * Only looks at the board and dictionary — never at anyone's hidden tiles.
 */
internal object BoardDefense {

    private const val MAX_REACH = 4

    /**
     * Returns a defense score for a move: negative when it opens bonus squares, sets up easy
     * hooks onto Triple/Double Word squares or puts vowels beside letter bonuses; positive when
     * it closes/claims previously reachable hot spots.
     *
     * When [imminentShift] is non-null (a telegraphed Shifty Mode shift fires immediately after
     * this turn), defense is evaluated on the post-shift board the opponent will actually face.
     */
    fun evaluate(
        before: Board,
        placed: List<PlacedTile>,
        formedWords: List<FormedWord>,
        lexicon: CompositeLexicon,
        hookSymbols: List<String>,
        hookFactor: Double,
        imminentShift: ScheduledBoardShift? = null,
        shiftTurnNumber: Int = 0
    ): Double {
        if (placed.isEmpty()) return 0.0
        val rawAfter = before.withPlacements(placed)
        val evalBefore: Board
        val after: Board
        val evalPlaced: List<PlacedTile>
        if (imminentShift != null) {
            evalBefore = ShiftyBoardEngine.applyShift(before, imminentShift, shiftTurnNumber).first
            after = ShiftyBoardEngine.applyShift(rawAfter, imminentShift, shiftTurnNumber).first
            evalPlaced = placed.map { pt ->
                val dst = ShiftyBoardEngine.previewDestination(rawAfter, pt.coord, imminentShift) ?: pt.coord
                if (dst == pt.coord) pt else pt.copy(coord = dst)
            }
        } else {
            evalBefore = before
            after = rawAfter
            evalPlaced = placed
        }
        var value = 0.0

        // 1) Hot-spot openness: how much more (or less) reachable are nearby bonus squares now?
        val touched = HashSet<Coord>()
        for (p in evalPlaced) {
            if (evalBefore.bonusAt(p.coord) != BonusSquareType.NONE) touched.add(p.coord)
            collectNearbyPremiumSquares(after, p.coord, touched)
        }
        val isOpeningTurn = evalBefore.isEmpty()
        var opennessDelta = 0.0
        for (sq in touched) {
            val type = after.bonusAt(sq)
            val weight = premiumWeight(type)
            if (weight == 0.0) continue
            val wBefore = if (evalBefore.tileAt(sq) != null) 0.0 else reachWeight(type, reach(evalBefore, sq))
            val wAfter = if (after.tileAt(sq) != null) 0.0 else reachWeight(type, reach(after, sq))
            // On Turn 1, ignore normal center-distance 2L/3L openings; only care about 3W/2W exposure
            if (isOpeningTurn && type != BonusSquareType.TRIPLE_WORD && type != BonusSquareType.DOUBLE_WORD) continue
            opennessDelta += weight * (wAfter - wBefore)
        }
        value -= opennessDelta

        // 2) Vowels beside empty letter-bonus squares invite two-way high-value plays (like XI or ZA)
        for (p in evalPlaced) {
            if (p.tile.isBlank || !RackLeaveEvaluator.isVowel(p.tile.effectiveSymbol)) continue
            for (n in BoardGeometry.orthogonalNeighbors(after, p.coord)) {
                if (after.tileAt(n) != null) continue
                value -= when (after.bonusAt(n)) {
                    BonusSquareType.QUADRUPLE_LETTER -> 3.2
                    BonusSquareType.TRIPLE_LETTER -> 2.2
                    BonusSquareType.DOUBLE_LETTER -> 0.8
                    else -> 0.0
                }
            }
        }

        // 3) Easy front/back hooks (plurals, -ED, RE-…) that reach a Triple or Double Word square
        val mainWord = formedWords.maxByOrNull { it.coords.size }
        if (mainWord != null && !mainWord.isClosedLoop && mainWord.coords.size >= 2) {
            val shiftedCoords = if (imminentShift != null) {
                mainWord.coords.map { c -> ShiftyBoardEngine.previewDestination(rawAfter, c, imminentShift) ?: c }
            } else {
                mainWord.coords
            }
            // Coords are in reading order; a reversed word steps against the axis.
            val readDir = if (mainWord.isReversed) -1 else 1
            // Only evaluate linear hook geometry if the word stayed intact after any shift
            val intact = imminentShift == null || shiftedCoords.zipWithNext().all { (a, b) ->
                after.topology.step(a, mainWord.axis, readDir, after.width, after.height) == b
            }
            if (intact) {
                val first = shiftedCoords.first()
                val last = shiftedCoords.last()
                val beforeStart = after.topology.step(first, mainWord.axis, -readDir, after.width, after.height)
                val afterEnd = after.topology.step(last, mainWord.axis, readDir, after.width, after.height)
                if (afterEnd != null && after.tileAt(afterEnd) == null) {
                    val penalty = hookPenalty(after.bonusAt(afterEnd))
                    if (penalty > 0.0 && hookSymbols.any { lexicon.isValidWord(mainWord.word + it) }) {
                        value -= penalty * hookFactor
                    }
                }
                if (beforeStart != null && after.tileAt(beforeStart) == null) {
                    val penalty = hookPenalty(after.bonusAt(beforeStart))
                    if (penalty > 0.0 && hookSymbols.any { lexicon.isValidWord(it + mainWord.word) }) {
                        value -= penalty * hookFactor
                    }
                }
            }
        }
        return value
    }

    private fun hookPenalty(type: BonusSquareType): Double = when (type) {
        BonusSquareType.TRIPLE_WORD -> 6.0
        BonusSquareType.DOUBLE_WORD -> 2.5
        else -> 0.0
    }

    private fun premiumWeight(type: BonusSquareType): Double = when (type) {
        BonusSquareType.TRIPLE_WORD -> 8.5
        BonusSquareType.DOUBLE_WORD -> 3.5
        BonusSquareType.QUADRUPLE_LETTER -> 3.0
        BonusSquareType.TRIPLE_LETTER -> 2.0
        BonusSquareType.DOUBLE_LETTER -> 0.6
        BonusSquareType.NONE, BonusSquareType.BLOCKED -> 0.0
    }

    private fun reachWeight(type: BonusSquareType, reach: Int?): Double {
        if (reach == null) return 0.0
        if (type == BonusSquareType.DOUBLE_LETTER) return if (reach <= 1) 1.0 else 0.0
        if (type == BonusSquareType.TRIPLE_LETTER || type == BonusSquareType.QUADRUPLE_LETTER) return when (reach) { 0, 1 -> 1.0; 2 -> 0.5; else -> 0.0 }
        return when (reach) {
            0, 1 -> 1.0
            2 -> 0.7
            3 -> 0.45
            4 -> 0.25
            else -> 0.0
        }
    }

    /** Collects empty bonus squares within MAX_REACH rows and columns of a coordinate (wrap-aware). */
    private fun collectNearbyPremiumSquares(board: Board, center: Coord, out: MutableSet<Coord>) {
        scanRow(board, center, out)
        for (dir in intArrayOf(-1, 1)) {
            var rowCoord: Coord? = center
            for (i in 1..MAX_REACH) {
                rowCoord = rowCoord?.let { board.topology.step(it, Axis.VERTICAL, dir, board.width, board.height) } ?: break
                if (rowCoord == center) break
                scanRow(board, rowCoord, out)
            }
        }
    }

    private fun scanRow(board: Board, rowCenter: Coord, out: MutableSet<Coord>) {
        consider(board, rowCenter, out)
        for (dir in intArrayOf(-1, 1)) {
            var c: Coord? = rowCenter
            for (i in 1..MAX_REACH) {
                c = c?.let { board.topology.step(it, Axis.HORIZONTAL, dir, board.width, board.height) } ?: break
                if (c == rowCenter) break
                consider(board, c, out)
            }
        }
    }

    private fun consider(board: Board, c: Coord, out: MutableSet<Coord>) {
        if (board.tileAt(c) == null && board.bonusAt(c) != BonusSquareType.NONE) out.add(c)
    }

    /**
     * Smallest number of tiles a straight play would need to cover [sq] while connecting to the
     * existing tiles (null if not reachable within MAX_REACH along its row or column).
     */
    private fun reach(board: Board, sq: Coord): Int? {
        if (board.isEmpty()) return null
        var best: Int? = null
        for (axis in arrayOf(Axis.HORIZONTAL, Axis.VERTICAL)) {
            for (dir in intArrayOf(-1, 1)) {
                var c: Coord? = sq
                for (k in 0 until MAX_REACH) {
                    if (c == null) break
                    // A blocked square can't be crossed, so nothing beyond it can connect.
                    if (board.isBlocked(c)) break
                    if (board.tileAt(c) != null) {
                        if (best == null || k < best) best = k
                        break
                    }
                    if (isAdjacentToTile(board, c)) {
                        val need = k + 1
                        if (best == null || need < best) best = need
                        break
                    }
                    c = board.topology.step(c, axis, dir, board.width, board.height)
                    if (c == sq) break
                }
            }
            if (best == 1) return 1
        }
        return best
    }

    private fun isAdjacentToTile(board: Board, c: Coord): Boolean {
        for (n in BoardGeometry.orthogonalNeighbors(board, c)) {
            if (board.tileAt(n) != null) return true
        }
        return false
    }
}
