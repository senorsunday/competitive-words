package com.competitivewords.core.engine

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Coord
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.math.floor
import kotlin.random.Random

/**
 * Deterministic Single-Player Daily Gridlock Engine (15×15 letter matrix).
 *
 * Every player on the same ISO date (`YYYY-MM-DD`) and language receives the exact same
 * 15×15 grid completely filled with letter tiles (225 tiles, no blanks).
 * Players can only cyclically shift rows (left/right) and columns (up/down) within a fixed
 * move budget to align the highest-scoring set of non-overlapping horizontal and vertical
 * words (3+ letters) and earn crossword intersection bonuses.
 *
 * Isolated game mode: carries over only the player's language/dictionary selection and never
 * inherits modifiers from other rulesets.
 */
object GridlockEngine {

    const val GRID_SIZE = 15
    const val TOTAL_CELLS = GRID_SIZE * GRID_SIZE
    const val MIN_WORD_LENGTH = 3
    const val UNLIMITED_SHIFTS = 0
    const val MAX_SHIFTS = UNLIMITED_SHIFTS
    const val INTERSECTION_BONUS_POINTS = 5
    const val LONG_WORD_MASTERY_BONUS = 25 // 8+ letters

    enum class GridSizePreset(
        val size: Int,
        val oneStarGain: Int,
        val twoStarGain: Int,
        val threeStarGain: Int
    ) {
        SMALL(size = 5, oneStarGain = 20, twoStarGain = 45, threeStarGain = 80),
        MEDIUM(size = 10, oneStarGain = 55, twoStarGain = 125, threeStarGain = 210),
        LARGE(size = 15, oneStarGain = 80, twoStarGain = 180, threeStarGain = 300);

        val totalCells: Int get() = size * size
    }

    enum class ShiftAxis { ROW, COLUMN }

    data class GridCell(
        val id: Int,
        val symbol: String,
        val points: Int
    )

    data class ShiftMove(
        val axis: ShiftAxis,
        val index: Int, // 0..14 (row y for ROW, column x for COLUMN)
        val delta: Int  // +1 (right/down) or -1 (left/up)
    )

    data class FoundWord(
        val word: String,
        val axis: Axis,
        val start: Coord,
        val length: Int,
        val basePoints: Int,
        val lengthMultiplier: Int,
        val bonusPoints: Int,
        val totalScore: Int
    ) {
        fun coords(): List<Coord> = List(length) { i ->
            if (axis == Axis.HORIZONTAL) Coord(start.x + i, start.y)
            else Coord(start.x, start.y + i)
        }
    }

    data class BoardEvaluation(
        val words: List<FoundWord>,
        val horizontalWordCells: Set<Coord>,
        val verticalWordCells: Set<Coord>,
        val intersectionCells: Set<Coord>,
        val wordScoreSum: Int,
        val intersectionBonus: Int,
        val totalScore: Int
    ) {
        val wordCount: Int get() = words.size
        val bestWord: FoundWord? get() = words.maxWithOrNull(
            compareBy<FoundWord> { it.totalScore }.thenBy { it.length }.thenBy { it.word }
        )
        val longestWord: FoundWord? get() = words.maxWithOrNull(
            compareBy<FoundWord> { it.length }.thenBy { it.totalScore }.thenBy { it.word }
        )
    }

    data class GridlockSession(
        val isoDate: String,
        val languageCode: String,
        val initialGrid: List<List<GridCell>>,
        val currentGrid: List<List<GridCell>>,
        val initialEvaluation: BoardEvaluation,
        val currentEvaluation: BoardEvaluation,
        val moveHistory: List<ShiftMove> = emptyList(),
        val maxShifts: Int = UNLIMITED_SHIFTS,
        val oneStarThreshold: Int,
        val twoStarThreshold: Int,
        val threeStarThreshold: Int,
        val isSubmitted: Boolean = false,
        val gridSizePreset: GridSizePreset = GridSizePreset.LARGE
    ) {
        val gridSize: Int get() = currentGrid.size.coerceAtLeast(gridSizePreset.size)
        val hasShiftLimit: Boolean get() = maxShifts > 0
        val shiftsUsed: Int get() = moveHistory.size
        val shiftsRemaining: Int
            get() = if (hasShiftLimit) (maxShifts - moveHistory.size).coerceAtLeast(0) else Int.MAX_VALUE
        val scoreDeltaFromStart: Int get() = currentEvaluation.totalScore - initialEvaluation.totalScore
        val wordsDeltaFromStart: Int get() = currentEvaluation.wordCount - initialEvaluation.wordCount

        fun storageKey(): String = storageKeyFor(isoDate, gridSizePreset, languageCode)

        fun starsForScore(score: Int = currentEvaluation.totalScore): Int = when {
            score >= threeStarThreshold -> 3
            score >= twoStarThreshold -> 2
            score >= oneStarThreshold -> 1
            else -> 0
        }
    }

    /**
     * Progress key for one daily puzzle. Each language has its own grid, so non-English puzzles
     * carry a language suffix. English keeps the original key so earlier results stay attached to it.
     */
    fun storageKeyFor(isoDate: String, sizePreset: GridSizePreset, languageCode: String = "en"): String {
        val base = if (sizePreset == GridSizePreset.LARGE) isoDate else "${isoDate}_${sizePreset.size}"
        val lang = languageCode.lowercase()
        return if (lang == "en") base else "${base}_$lang"
    }

    fun seedForDate(
        isoDate: String,
        languageCode: String = "en",
        sizePreset: GridSizePreset = GridSizePreset.LARGE
    ): Long {
        val sizeSuffix = if (sizePreset == GridSizePreset.LARGE) "" else "|${sizePreset.size}"
        val input = "cw-gridlock-daily-v2|$isoDate|${languageCode.lowercase()}$sizeSuffix"
        var hash = -3750763034362895579L
        for (ch in input) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    fun lengthMultiplier(length: Int): Int = when {
        length <= 3 -> 1
        length == 4 -> 2
        length == 5 -> 3
        length == 6 -> 4
        length == 7 -> 5
        else -> 6
    }

    fun longWordBonus(length: Int): Int = if (length >= 8) LONG_WORD_MASTERY_BONUS else 0

    /**
     * Generates today's deterministic Gridlock session for [isoDate], [languageCode], and [sizePreset]
     * (Small 5×5, Medium 10×10, or Large 15×15).
     * Uses largest-remainder proportional scaling of the language's non-blank tile distribution
     * to fill all squares fairly, then deterministically shuffles and swaps tiles until the
     * starting board has zero valid 3+ letter words in any row or column.
     * Returns null when the tiles can't be arranged without words for [lexicon].
     */
    fun generateDailySession(
        isoDate: String = CorePlatform.todayIsoDate(),
        languageCode: String = "en",
        lexicon: CompositeLexicon,
        sizePreset: GridSizePreset = GridSizePreset.LARGE
    ): GridlockSession? {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val seed = seedForDate(isoDate, cleanLang, sizePreset)
        val rng = Random(seed)

        val cells = buildDeterministicCellPool(cleanLang, rng, totalCells = sizePreset.totalCells)
        val grid = buildZeroWordStartingGrid(cells, lexicon, rng, gridSize = sizePreset.size)
        val initialEval = evaluateGrid(grid, lexicon)
        // The puzzle promises a start with no words; some tile-and-dictionary combinations
        // (a dictionary accepting most 3-letter strings) can't be arranged that way.
        if (initialEval.words.isNotEmpty()) return null
        val base = initialEval.totalScore
        val oneStar = base + sizePreset.oneStarGain
        val twoStar = base + sizePreset.twoStarGain
        val threeStar = base + sizePreset.threeStarGain

        return GridlockSession(
            isoDate = isoDate,
            languageCode = cleanLang,
            initialGrid = grid,
            currentGrid = grid,
            initialEvaluation = initialEval,
            currentEvaluation = initialEval,
            moveHistory = emptyList(),
            maxShifts = UNLIMITED_SHIFTS,
            oneStarThreshold = oneStar,
            twoStarThreshold = twoStar,
            threeStarThreshold = threeStar,
            isSubmitted = false,
            gridSizePreset = sizePreset
        )
    }

    /**
     * Deterministically rearranges [baseCells] (preserving the exact tile multiset) until
     * zero valid 3+ letter words appear in any row (left->right) or column (top->bottom).
     */
    internal fun buildZeroWordStartingGrid(
        baseCells: List<GridCell>,
        lexicon: CompositeLexicon,
        rng: Random,
        gridSize: Int = GRID_SIZE
    ): List<List<GridCell>> {
        val n = gridSize
        val sb = StringBuilder(n * 2)

        fun countRowWords(arr: Array<Array<GridCell>>, y: Int): Int {
            var count = 0
            val row = arr[y]
            for (start in 0 until n) {
                sb.setLength(0)
                for (end in start until n) {
                    sb.append(row[end].symbol)
                    if (sb.length >= MIN_WORD_LENGTH && lexicon.isValidWord(sb.toString())) {
                        count++
                    }
                }
            }
            return count
        }

        fun countColWords(arr: Array<Array<GridCell>>, x: Int): Int {
            var count = 0
            for (start in 0 until n) {
                sb.setLength(0)
                for (end in start until n) {
                    sb.append(arr[end][x].symbol)
                    if (sb.length >= MIN_WORD_LENGTH && lexicon.isValidWord(sb.toString())) {
                        count++
                    }
                }
            }
            return count
        }

        fun firstWordCellsInRow(arr: Array<Array<GridCell>>, y: Int): IntRange? {
            val row = arr[y]
            for (start in 0 until n) {
                sb.setLength(0)
                for (end in start until n) {
                    sb.append(row[end].symbol)
                    if (sb.length >= MIN_WORD_LENGTH && lexicon.isValidWord(sb.toString())) {
                        return start..end
                    }
                }
            }
            return null
        }

        fun firstWordCellsInCol(arr: Array<Array<GridCell>>, x: Int): IntRange? {
            for (start in 0 until n) {
                sb.setLength(0)
                for (end in start until n) {
                    sb.append(arr[end][x].symbol)
                    if (sb.length >= MIN_WORD_LENGTH && lexicon.isValidWord(sb.toString())) {
                        return start..end
                    }
                }
            }
            return null
        }

        var bestGrid: List<List<GridCell>>? = null
        var bestTotalSpans = Int.MAX_VALUE

        val maxRestarts = 6
        for (attempt in 0 until maxRestarts) {
            val workingList = baseCells.toMutableList()
            if (attempt > 0) workingList.shuffle(rng)
            val arr = Array(n) { y -> Array(n) { x -> workingList[y * n + x] } }
            val rowCounts = IntArray(n) { y -> countRowWords(arr, y) }
            val colCounts = IntArray(n) { x -> countColWords(arr, x) }
            var totalSpans = rowCounts.sum() + colCounts.sum()

            if (totalSpans == 0) {
                return arr.map { it.toList() }
            }

            var stagnantSteps = 0
            val maxSteps = 450
            for (step in 0 until maxSteps) {
                if (totalSpans == 0) {
                    return arr.map { it.toList() }
                }

                // Choose a target cell inside an offending word (prefer intersecting row+col offenses)
                var targetX = -1
                var targetY = -1
                val badRows = (0 until n).filter { rowCounts[it] > 0 }
                val badCols = (0 until n).filter { colCounts[it] > 0 }

                if (badRows.isNotEmpty()) {
                    val y = badRows[rng.nextInt(badRows.size)]
                    val span = firstWordCellsInRow(arr, y)
                    if (span != null) {
                        // Prefer a cell in this span whose column also has a word
                        val interX = span.firstOrNull { colCounts[it] > 0 }
                        targetX = interX ?: (span.first + rng.nextInt(span.last - span.first + 1))
                        targetY = y
                    }
                }
                if (targetX < 0 && badCols.isNotEmpty()) {
                    val x = badCols[rng.nextInt(badCols.size)]
                    val span = firstWordCellsInCol(arr, x)
                    if (span != null) {
                        val interY = span.firstOrNull { rowCounts[it] > 0 }
                        targetX = x
                        targetY = interY ?: (span.first + rng.nextInt(span.last - span.first + 1))
                    }
                }
                if (targetX < 0) break

                val cellA = arr[targetY][targetX]
                var bestBx = -1
                var bestBy = -1
                var bestDelta = Int.MAX_VALUE

                val samples = 56
                for (s in 0 until samples) {
                    val bx = rng.nextInt(n)
                    val by = rng.nextInt(n)
                    if (bx == targetX && by == targetY) continue
                    val cellB = arr[by][bx]
                    if (cellB.symbol == cellA.symbol) continue

                    // Compute exact span delta across affected rows & columns
                    var before = rowCounts[targetY] + colCounts[targetX]
                    if (by != targetY) before += rowCounts[by]
                    if (bx != targetX) before += colCounts[bx]

                    arr[targetY][targetX] = cellB
                    arr[by][bx] = cellA

                    var after = countRowWords(arr, targetY) + countColWords(arr, targetX)
                    if (by != targetY) after += countRowWords(arr, by)
                    if (bx != targetX) after += countColWords(arr, bx)

                    // Revert
                    arr[targetY][targetX] = cellA
                    arr[by][bx] = cellB

                    val delta = after - before
                    if (delta < bestDelta) {
                        bestDelta = delta
                        bestBx = bx
                        bestBy = by
                        if (totalSpans + delta == 0) break
                    }
                }

                if (bestBx >= 0 && (bestDelta < 0 || (bestDelta == 0 && stagnantSteps >= 6))) {
                    val cellB = arr[bestBy][bestBx]
                    arr[targetY][targetX] = cellB
                    arr[bestBy][bestBx] = cellA

                    val oldSum = rowCounts[targetY] + colCounts[targetX] +
                        (if (bestBy != targetY) rowCounts[bestBy] else 0) +
                        (if (bestBx != targetX) colCounts[bestBx] else 0)

                    rowCounts[targetY] = countRowWords(arr, targetY)
                    colCounts[targetX] = countColWords(arr, targetX)
                    if (bestBy != targetY) rowCounts[bestBy] = countRowWords(arr, bestBy)
                    if (bestBx != targetX) colCounts[bestBx] = countColWords(arr, bestBx)

                    val newSum = rowCounts[targetY] + colCounts[targetX] +
                        (if (bestBy != targetY) rowCounts[bestBy] else 0) +
                        (if (bestBx != targetX) colCounts[bestBx] else 0)

                    totalSpans += (newSum - oldSum)
                    stagnantSteps = if (bestDelta < 0) 0 else stagnantSteps + 1
                } else {
                    // Small deterministic perturbation to escape local minimum
                    val bx = rng.nextInt(n)
                    val by = rng.nextInt(n)
                    if (bx != targetX || by != targetY) {
                        val cellB = arr[by][bx]
                        arr[targetY][targetX] = cellB
                        arr[by][bx] = cellA
                        rowCounts[targetY] = countRowWords(arr, targetY)
                        colCounts[targetX] = countColWords(arr, targetX)
                        if (by != targetY) rowCounts[by] = countRowWords(arr, by)
                        if (bx != targetX) colCounts[bx] = countColWords(arr, bx)
                        totalSpans = rowCounts.sum() + colCounts.sum()
                    }
                    stagnantSteps++
                }

                if (totalSpans < bestTotalSpans) {
                    bestTotalSpans = totalSpans
                    bestGrid = arr.map { it.toList() }
                }
            }
        }

        return bestGrid ?: List(n) { y -> List(n) { x -> baseCells[y * n + x] } }
    }

    internal fun buildDeterministicCellPool(
        languageCode: String,
        rng: Random,
        totalCells: Int = TOTAL_CELLS
    ): List<GridCell> {
        val profile = LanguageRegistry.get(languageCode)
        val letterSpecs = profile.distribution.specs.filter { !it.isBlank && it.count > 0 && it.symbol.isNotBlank() }
        val baseTotal = letterSpecs.sumOf { it.count }.coerceAtLeast(1)
        // Only guarantee >= 1 of every letter when totalCells comfortably exceeds the alphabet size
        val enforceMinimumOne = totalCells >= letterSpecs.size * 2

        data class Quota(val symbol: String, val points: Int, val whole: Int, val remainder: Double, val weight: Int)
        val quotas = letterSpecs.map { spec ->
            val exact = (spec.count.toDouble() * totalCells.toDouble()) / baseTotal.toDouble()
            val whole = if (enforceMinimumOne) floor(exact).toInt().coerceAtLeast(1) else floor(exact).toInt()
            Quota(spec.symbol, spec.points, whole, exact - floor(exact), spec.count)
        }.toMutableList()

        var sum = quotas.sumOf { it.whole }
        while (sum < totalCells) {
            val bestIdx = quotas.indices.maxWithOrNull(
                compareBy<Int> { quotas[it].remainder }.thenBy { quotas[it].weight }
            ) ?: break
            val q = quotas[bestIdx]
            quotas[bestIdx] = q.copy(whole = q.whole + 1, remainder = -1.0)
            sum++
        }
        val minKeep = if (enforceMinimumOne) 1 else 0
        while (sum > totalCells) {
            val trimIdx = quotas.indices
                .filter { quotas[it].whole > minKeep }
                .minByOrNull { quotas[it].remainder } ?: break
            val q = quotas[trimIdx]
            quotas[trimIdx] = q.copy(whole = q.whole - 1, remainder = 2.0)
            sum--
        }

        val pool = ArrayList<GridCell>(totalCells)
        var nextId = 1
        for (q in quotas) {
            repeat(q.whole) {
                pool.add(GridCell(id = nextId++, symbol = q.symbol, points = q.points))
            }
        }
        pool.shuffle(rng)
        return pool
    }

    /**
     * Cyclically shifts a single row (left/right) or column (up/down) by [delta] steps.
     * Enforces [GridlockSession.maxShifts] unless the session is already submitted.
     */
    fun applyShift(
        session: GridlockSession,
        axis: ShiftAxis,
        index: Int,
        delta: Int,
        lexicon: CompositeLexicon
    ): GridlockSession {
        if (session.isSubmitted) return session
        if (index !in 0 until session.gridSize) return session
        val normalizedStep = when {
            delta > 0 -> 1
            delta < 0 -> -1
            else -> return session
        }
        if (session.hasShiftLimit && session.shiftsRemaining <= 0) return session

        val nextGrid = shiftGrid(session.currentGrid, axis, index, normalizedStep)
        val nextEval = evaluateGrid(nextGrid, lexicon)
        val move = ShiftMove(axis = axis, index = index, delta = normalizedStep)
        return session.copy(
            currentGrid = nextGrid,
            currentEvaluation = nextEval,
            moveHistory = session.moveHistory + move
        )
    }

    /**
     * Reverts the most recent shift and restores the previous board & move count.
     */
    fun undoLastShift(
        session: GridlockSession,
        lexicon: CompositeLexicon
    ): GridlockSession {
        if (session.moveHistory.isEmpty()) return session
        val last = session.moveHistory.last()
        val prevGrid = shiftGrid(session.currentGrid, last.axis, last.index, -last.delta)
        val prevEval = evaluateGrid(prevGrid, lexicon)
        return session.copy(
            currentGrid = prevGrid,
            currentEvaluation = prevEval,
            moveHistory = session.moveHistory.dropLast(1),
            isSubmitted = false
        )
    }

    /**
     * Resets today's Gridlock board back to shift 0.
     */
    fun resetSession(session: GridlockSession): GridlockSession = session.copy(
        currentGrid = session.initialGrid,
        currentEvaluation = session.initialEvaluation,
        moveHistory = emptyList(),
        isSubmitted = false
    )

    /**
     * Locks in the current board state as the player's submitted daily result.
     */
    fun submitSession(session: GridlockSession): GridlockSession =
        session.copy(isSubmitted = true)

    fun shiftGrid(
        grid: List<List<GridCell>>,
        axis: ShiftAxis,
        index: Int,
        delta: Int
    ): List<List<GridCell>> {
        val n = grid.size
        if (n == 0 || index !in 0 until n) return grid
        val shift = ((delta % n) + n) % n
        if (shift == 0) return grid

        return when (axis) {
            ShiftAxis.ROW -> {
                val mutable = grid.toMutableList()
                val row = grid[index]
                val shiftedRow = List(n) { x ->
                    row[(x - shift + n) % n]
                }
                mutable[index] = shiftedRow
                mutable
            }
            ShiftAxis.COLUMN -> {
                List(n) { y ->
                    val row = grid[y].toMutableList()
                    val srcY = (y - shift + n) % n
                    row[index] = grid[srcY][index]
                    row
                }
            }
        }
    }

    /**
     * Evaluates all 15 rows (left→right) and all 15 columns (top→bottom) using optimal
     * non-overlapping dynamic programming per line so nested substrings (like "CAT" inside
     * "CATS") are never double-counted, while crossword intersections between a horizontal
     * word and a vertical word award an intersection bonus.
     */
    fun evaluateGrid(
        grid: List<List<GridCell>>,
        lexicon: CompositeLexicon
    ): BoardEvaluation {
        val n = grid.size
        val allWords = ArrayList<FoundWord>(32)
        val horizCells = HashSet<Coord>(64)
        val vertCells = HashSet<Coord>(64)

        // 1. Rows (left -> right)
        for (y in 0 until n) {
            val line = grid[y]
            val rowWords = extractOptimalNonOverlappingWords(
                line = line,
                axis = Axis.HORIZONTAL,
                fixedCoord = y,
                lexicon = lexicon
            )
            for (w in rowWords) {
                allWords.add(w)
                for (i in 0 until w.length) {
                    horizCells.add(Coord(w.start.x + i, y))
                }
            }
        }

        // 2. Columns (top -> bottom)
        val colBuffer = ArrayList<GridCell>(n)
        for (x in 0 until n) {
            colBuffer.clear()
            for (y in 0 until n) colBuffer.add(grid[y][x])
            val colWords = extractOptimalNonOverlappingWords(
                line = colBuffer,
                axis = Axis.VERTICAL,
                fixedCoord = x,
                lexicon = lexicon
            )
            for (w in colWords) {
                allWords.add(w)
                for (i in 0 until w.length) {
                    vertCells.add(Coord(x, w.start.y + i))
                }
            }
        }

        val intersections = HashSet<Coord>()
        for (c in horizCells) {
            if (c in vertCells) intersections.add(c)
        }

        val sortedWords = allWords.sortedWith(
            compareByDescending<FoundWord> { it.totalScore }
                .thenByDescending { it.length }
                .thenBy { it.word }
        )
        val wordScoreSum = sortedWords.sumOf { it.totalScore }
        val intersectionBonus = intersections.size * INTERSECTION_BONUS_POINTS

        return BoardEvaluation(
            words = sortedWords,
            horizontalWordCells = horizCells,
            verticalWordCells = vertCells,
            intersectionCells = intersections,
            wordScoreSum = wordScoreSum,
            intersectionBonus = intersectionBonus,
            totalScore = wordScoreSum + intersectionBonus
        )
    }

    /**
     * Finds the highest-scoring set of non-overlapping valid words (length >= [MIN_WORD_LENGTH])
     * along a single 15-cell row or column in O(N^2) time.
     * Tie-breaks prefer more words, then more covered letters.
     */
    private fun extractOptimalNonOverlappingWords(
        line: List<GridCell>,
        axis: Axis,
        fixedCoord: Int,
        lexicon: CompositeLexicon
    ): List<FoundWord> {
        val n = line.size
        if (n == 0) return emptyList()

        val dpScore = IntArray(n + 1)
        val dpWords = IntArray(n + 1)
        val dpCovered = IntArray(n + 1)
        val chosenWord = arrayOfNulls<FoundWord>(n + 1)
        val prevIndex = IntArray(n + 1) { -1 }

        val sb = StringBuilder(n)
        for (end in 1..n) {
            // Option 1: skip cell (end - 1)
            dpScore[end] = dpScore[end - 1]
            dpWords[end] = dpWords[end - 1]
            dpCovered[end] = dpCovered[end - 1]
            prevIndex[end] = end - 1
            chosenWord[end] = null

            // Option 2: match a valid word ending at (end - 1) starting at start
            var basePoints = 0
            // The minimum is in letters, not cells: a digraph tile such as "CH" counts as two.
            for (start in 0 until end) {
                sb.setLength(0)
                basePoints = 0
                for (k in start until end) {
                    val cell = line[k]
                    sb.append(cell.symbol)
                    basePoints += cell.points
                }
                val candidate = sb.toString()
                if (candidate.length >= MIN_WORD_LENGTH && lexicon.isValidWord(candidate)) {
                    val cellLen = end - start
                    val mult = lengthMultiplier(cellLen)
                    val bonus = longWordBonus(cellLen)
                    val wordScore = basePoints * mult + bonus

                    val candScore = dpScore[start] + wordScore
                    val candWords = dpWords[start] + 1
                    val candCovered = dpCovered[start] + cellLen

                    val isBetter = when {
                        candScore != dpScore[end] -> candScore > dpScore[end]
                        candWords != dpWords[end] -> candWords > dpWords[end]
                        else -> candCovered > dpCovered[end]
                    }
                    if (isBetter) {
                        dpScore[end] = candScore
                        dpWords[end] = candWords
                        dpCovered[end] = candCovered
                        prevIndex[end] = start
                        val startCoord = if (axis == Axis.HORIZONTAL) Coord(start, fixedCoord) else Coord(fixedCoord, start)
                        chosenWord[end] = FoundWord(
                            word = candidate,
                            axis = axis,
                            start = startCoord,
                            length = cellLen,
                            basePoints = basePoints,
                            lengthMultiplier = mult,
                            bonusPoints = bonus,
                            totalScore = wordScore
                        )
                    }
                }
            }
        }

        val result = ArrayList<FoundWord>()
        var cursor = n
        while (cursor > 0) {
            val w = chosenWord[cursor]
            if (w != null) {
                result.add(w)
            }
            val prev = prevIndex[cursor]
            if (prev < 0 || prev >= cursor) break
            cursor = prev
        }
        result.reverse()
        return result
    }

    /**
     * Generates a spoiler-free shareable text summary for today's Daily Gridlock run.
     */
    fun formatShareCard(session: GridlockSession): String {
        val eval = session.currentEvaluation
        val stars = session.starsForScore()
        val starBar = "★".repeat(stars) + "☆".repeat((3 - stars).coerceAtLeast(0))
        val bestWord = eval.bestWord?.let { "${it.word} (+${it.totalScore})" } ?: "—"
        val patch = (session.gridSize / 5).coerceAtLeast(1)
        val greenThreshold = (patch * patch + 1) / 2
        val miniRows = (0 until 5).joinToString("\n") { by ->
            (0 until 5).joinToString("") { bx ->
                var inter = 0
                var matched = 0
                for (dy in 0 until patch) {
                    for (dx in 0 until patch) {
                        val c = Coord(bx * patch + dx, by * patch + dy)
                        if (c in eval.intersectionCells) inter++
                        else if (c in eval.horizontalWordCells || c in eval.verticalWordCells) matched++
                    }
                }
                when {
                    inter > 0 -> "🟨"
                    matched >= greenThreshold && matched > 0 -> "🟩"
                    matched >= 1 -> "🟦"
                    else -> "⬜"
                }
            }
        }
        val shiftsLine = if (session.hasShiftLimit) {
            "Shifts: ${session.shiftsUsed}/${session.maxShifts}"
        } else {
            "Shifts: ${session.shiftsUsed}"
        }
        val topWords = eval.words.take(4).joinToString(", ") { "${it.word} (+${it.totalScore})" }
        val sizeTag = "${session.gridSize}×${session.gridSize}"
        return buildString {
            appendLine("Daily Gridlock $sizeTag (${session.isoDate} • ${session.languageCode.uppercase()})")
            appendLine("$starBar  ${eval.totalScore} pts • ${eval.wordCount} words")
            appendLine("$shiftsLine • Best: $bestWord")
            if (topWords.isNotEmpty()) {
                appendLine("Top words: $topWords")
            }
            append(miniRows)
        }
    }
}
