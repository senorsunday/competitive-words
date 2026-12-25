package com.competitivewords.core.engine

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Daily Board Clear (Reverse Crossword) single-player daily challenge.
 *
 * Starts with a deterministically generated, pre-filled crossword board of interlocking valid
 * dictionary words. Each turn, select one or more tiles in a straight line to peel/remove
 * from the board — every remaining contiguous run of 2+ tiles must STILL be a valid dictionary word!
 */
object DailyBoardClearEngine {

    const val BOARD_SIZE = 11
    const val MAX_MOVES = 14
    const val PERFECT_CLEAR_BONUS = 100

    sealed class PeelPreview {
        data class Valid(
            val removedWord: String,
            val scoreDelta: Int,
            val remainingTilesCount: Int
        ) : PeelPreview()

        data class Invalid(
            val reason: String,
            val invalidFragments: List<String> = emptyList()
        ) : PeelPreview()
    }

    data class PeelMove(
        val removedTiles: List<PlacedTile>,
        val removedText: String,
        val scoreDelta: Int
    )

    data class BoardClearSession(
        val isoDate: String,
        val languageCode: String,
        val seed: Long,
        val initialBoard: Board,
        val board: Board,
        val initialTileCount: Int,
        val score: Int = 0,
        val perfectClearBonus: Int = 0,
        val moveHistory: List<PeelMove> = emptyList(),
        val isSubmitted: Boolean = false
    ) {
        val movesUsed: Int get() = moveHistory.size
        val movesRemaining: Int get() = (MAX_MOVES - movesUsed).coerceAtLeast(0)
        val remainingTiles: Int get() = board.placedTiles.size
        val clearedTiles: Int get() = (initialTileCount - remainingTiles).coerceAtLeast(0)
        val clearedPercent: Int
            get() = if (initialTileCount <= 0) 100 else ((clearedTiles * 100) / initialTileCount).coerceIn(0, 100)
        val totalScore: Int get() = score + perfectClearBonus
        val isFullyCleared: Boolean get() = remainingTiles == 0

        fun starsEarned(): Int = when {
            isFullyCleared -> 3
            clearedPercent >= 75 -> 2
            clearedPercent >= 40 -> 1
            else -> 0
        }
    }

    fun seedForDate(isoDate: String, languageCode: String): Long {
        var h = -3750763034362895579L
        for (ch in "cw-board-clear|$isoDate|${languageCode.lowercase()}") {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return h
    }

    fun generateDaily(
        isoDate: String,
        languageCode: String,
        lexicon: CompositeLexicon
    ): BoardClearSession {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val seed = seedForDate(isoDate, cleanLang)
        val rng = Random(seed)
        val profile = LanguageRegistry.get(cleanLang)
        val pointMap = profile.distribution.specs
            .filter { !it.isBlank && it.symbol.isNotBlank() }
            .associate { it.symbol.uppercase() to it.points }

        val grid = buildDeterministicCrossword(lexicon, rng)
        var nextId = 1
        val placed = HashMap<Coord, PlacedTile>(grid.size)
        for ((coord, ch) in grid) {
            val sym = ch.toString()
            placed[coord] = PlacedTile(
                coord = coord,
                tile = Tile(id = nextId++, symbol = sym, points = pointMap[sym] ?: 1),
                placedOnTurn = 0
            )
        }
        val board = Board(
            width = BOARD_SIZE,
            height = BOARD_SIZE,
            topology = BoardTopology(false, false),
            startZone = StartZone.forDimensions(BOARD_SIZE, BOARD_SIZE),
            bonusSquares = emptyMap(),
            placedTiles = placed
        )
        return BoardClearSession(
            isoDate = isoDate,
            languageCode = cleanLang,
            seed = seed,
            initialBoard = board,
            board = board,
            initialTileCount = placed.size
        )
    }

    private class LoadedWord(val word: String, val rank: Int)

    private fun buildDeterministicCrossword(lexicon: CompositeLexicon, rng: Random): Map<Coord, Char> {
        // Hash maps iterate in a different order on Android and web, so the words are put in a fixed
        // order before any are left out, and the grid below keeps insertion order.
        fun poolOf(limit: Int, accepts: (LoadedWord) -> Boolean): List<String> =
            lexicon.lexicons
                .flatMap { single ->
                    val useRank = single.hasFamiliarityRanks
                    single.words.map { LoadedWord(it, if (useRank) single.rankOf(it) else 0) }
                }
                .filter { it.word.length in 3..7 && it.word.all { ch -> ch.isLetter() } && accepts(it) }
                .sortedWith(compareBy({ it.rank }, { it.word }))
                .map { it.word }
                .distinct()
                .take(limit)
                .sorted()
        val wordPool = poolOf(4500) { it.rank <= 15_000 }.ifEmpty { poolOf(1500) { true } }
        if (wordPool.isEmpty()) {
            // Minimal fallback grid if lexicon is completely empty in unit tests
            val fallback = HashMap<Coord, Char>()
            "WORDS".forEachIndexed { i, ch -> fallback[Coord(3 + i, 5)] = ch }
            return fallback
        }

        val grid = LinkedHashMap<Coord, Char>()
        val usedWords = HashSet<String>()

        // Place seed word horizontally across the center row
        val medium = wordPool.filter { it.length in 5..7 }.ifEmpty { wordPool }
        val firstWord = medium[rng.nextInt(medium.size)]
        val startX = (BOARD_SIZE - firstWord.length) / 2
        firstWord.forEachIndexed { idx, ch -> grid[Coord(startX + idx, BOARD_SIZE / 2)] = ch }
        usedWords.add(firstWord)

        // Greedily intersect up to 8 additional words with zero unintended parallel adjacencies
        val shuffledPool = wordPool.shuffled(rng).take(700)
        var targetWords = 9
        for (pass in 0 until 2) {
            if (usedWords.size >= targetWords) break
            for (candidate in shuffledPool) {
                if (usedWords.size >= targetWords) break
                if (candidate in usedWords) continue
                val placedOk = tryPlaceIntersecting(grid, candidate, lexicon)
                if (placedOk) {
                    usedWords.add(candidate)
                }
            }
        }
        return grid
    }

    private fun tryPlaceIntersecting(
        grid: MutableMap<Coord, Char>,
        word: String,
        lexicon: CompositeLexicon
    ): Boolean {
        val existingEntries = grid.entries.toList()
        for ((anchorCoord, anchorChar) in existingEntries) {
            for (i in word.indices) {
                if (word[i] != anchorChar) continue
                for (axis in Axis.entries) {
                    val sx = if (axis == Axis.HORIZONTAL) anchorCoord.x - i else anchorCoord.x
                    val sy = if (axis == Axis.VERTICAL) anchorCoord.y - i else anchorCoord.y
                    if (canPlaceCleanly(grid, word, sx, sy, axis, lexicon)) {
                        for (k in word.indices) {
                            val cx = if (axis == Axis.HORIZONTAL) sx + k else sx
                            val cy = if (axis == Axis.VERTICAL) sy + k else sy
                            grid[Coord(cx, cy)] = word[k]
                        }
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun canPlaceCleanly(
        grid: Map<Coord, Char>,
        word: String,
        sx: Int,
        sy: Int,
        axis: Axis,
        lexicon: CompositeLexicon
    ): Boolean {
        val dx = if (axis == Axis.HORIZONTAL) 1 else 0
        val dy = if (axis == Axis.VERTICAL) 1 else 0
        val ex = sx + dx * (word.length - 1)
        val ey = sy + dy * (word.length - 1)
        if (sx < 0 || sy < 0 || ex >= BOARD_SIZE || ey >= BOARD_SIZE) return false

        // Must have empty cells immediately before start and after end
        if (Coord(sx - dx, sy - dy) in grid) return false
        if (Coord(ex + dx, ey + dy) in grid) return false

        var overlaps = 0
        var newCells = 0
        val proposed = HashMap<Coord, Char>(word.length)
        for (k in word.indices) {
            val c = Coord(sx + dx * k, sy + dy * k)
            val existing = grid[c]
            if (existing != null) {
                if (existing != word[k]) return false
                overlaps++
            } else {
                // Avoid crowding parallel sides unless forming a valid perpendicular word
                val perp1 = Coord(c.x - dy, c.y - dx)
                val perp2 = Coord(c.x + dy, c.y + dx)
                if (perp1 in grid || perp2 in grid) return false
                proposed[c] = word[k]
                newCells++
            }
        }
        if (overlaps == 0 || newCells == 0) return false
        // Verify all runs remain valid in lexicon
        val merged = HashMap(grid).apply { putAll(proposed) }
        return findInvalidRuns(merged, lexicon).isEmpty()
    }

    fun evaluateRemoval(
        session: BoardClearSession,
        selectedCoords: Set<Coord>,
        lexicon: CompositeLexicon
    ): PeelPreview {
        if (session.isSubmitted || session.movesRemaining <= 0) {
            return PeelPreview.Invalid("Challenge already finished")
        }
        if (selectedCoords.isEmpty()) {
            return PeelPreview.Invalid("Select at least one tile to peel")
        }
        val tiles = selectedCoords.mapNotNull { session.board.placedTiles[it] }
        if (tiles.size != selectedCoords.size) {
            return PeelPreview.Invalid("Only occupied tiles can be peeled")
        }

        // Must lie on a single row or single column and be contiguous among selected tiles
        val sameRow = selectedCoords.all { it.y == selectedCoords.first().y }
        val sameCol = selectedCoords.all { it.x == selectedCoords.first().x }
        if (!sameRow && !sameCol) {
            return PeelPreview.Invalid("Select tiles along a single row or column")
        }
        val sorted = if (sameRow) {
            tiles.sortedBy { it.coord.x }
        } else {
            tiles.sortedBy { it.coord.y }
        }
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1].coord
            val cur = sorted[i].coord
            val gap = if (sameRow) cur.x - prev.x else cur.y - prev.y
            if (gap != 1) {
                return PeelPreview.Invalid("Selected tiles must be contiguous")
            }
        }

        val remainingMap = HashMap<Coord, Char>(session.board.placedTiles.size)
        for ((c, pt) in session.board.placedTiles) {
            if (c !in selectedCoords) {
                val ch = pt.tile.effectiveSymbol.firstOrNull() ?: continue
                remainingMap[c] = ch
            }
        }

        val invalid = findInvalidRuns(remainingMap, lexicon)
        if (invalid.isNotEmpty()) {
            return PeelPreview.Invalid(
                reason = "Leaves invalid word: ${invalid.joinToString(", ")}",
                invalidFragments = invalid
            )
        }

        val removedText = sorted.joinToString("") { it.tile.effectiveSymbol }
        val rawPts = sorted.sumOf { it.tile.points.coerceAtLeast(1) }
        val lengthBonus = when {
            sorted.size >= 6 -> 30
            sorted.size >= 4 -> 15
            sorted.size >= 2 -> 5
            else -> 0
        }
        val scoreDelta = rawPts * sorted.size + lengthBonus
        return PeelPreview.Valid(
            removedWord = removedText,
            scoreDelta = scoreDelta,
            remainingTilesCount = remainingMap.size
        )
    }

    fun applyRemoval(
        session: BoardClearSession,
        selectedCoords: Set<Coord>,
        lexicon: CompositeLexicon
    ): BoardClearSession {
        val preview = evaluateRemoval(session, selectedCoords, lexicon)
        if (preview !is PeelPreview.Valid) return session
        val removed = selectedCoords.mapNotNull { session.board.placedTiles[it] }
        val nextBoard = session.board.withoutPlacements(selectedCoords)
        val move = PeelMove(removedTiles = removed, removedText = preview.removedWord, scoreDelta = preview.scoreDelta)
        val nextMoves = session.moveHistory + move
        val fullyCleared = nextBoard.placedTiles.isEmpty()
        val outOfMoves = nextMoves.size >= MAX_MOVES
        return session.copy(
            board = nextBoard,
            score = session.score + preview.scoreDelta,
            perfectClearBonus = if (fullyCleared) PERFECT_CLEAR_BONUS else 0,
            moveHistory = nextMoves,
            isSubmitted = fullyCleared || outOfMoves
        )
    }

    fun undoLastRemoval(session: BoardClearSession): BoardClearSession {
        // A submitted attempt is final; Reset starts a new one. Undoing would let the last peel be recorded twice.
        if (session.isSubmitted || session.moveHistory.isEmpty()) return session
        val last = session.moveHistory.last()
        val restored = session.board.withPlacements(last.removedTiles)
        return session.copy(
            board = restored,
            score = (session.score - last.scoreDelta).coerceAtLeast(0),
            perfectClearBonus = 0,
            moveHistory = session.moveHistory.dropLast(1),
            isSubmitted = false
        )
    }

    fun resetSession(session: BoardClearSession): BoardClearSession =
        session.copy(
            board = session.initialBoard,
            score = 0,
            perfectClearBonus = 0,
            moveHistory = emptyList(),
            isSubmitted = false
        )

    fun submitSession(session: BoardClearSession): BoardClearSession =
        session.copy(isSubmitted = true)

    private fun findInvalidRuns(grid: Map<Coord, Char>, lexicon: CompositeLexicon): List<String> {
        val invalid = ArrayList<String>()
        // Horizontal runs
        for (y in 0 until BOARD_SIZE) {
            var x = 0
            while (x < BOARD_SIZE) {
                if (Coord(x, y) !in grid) { x++; continue }
                val sb = StringBuilder()
                while (x < BOARD_SIZE) {
                    val ch = grid[Coord(x, y)] ?: break
                    sb.append(ch)
                    x++
                }
                if (sb.length >= 2) {
                    val w = sb.toString()
                    if (!lexicon.isValidWord(w)) invalid.add(w)
                }
            }
        }
        // Vertical runs
        for (x in 0 until BOARD_SIZE) {
            var y = 0
            while (y < BOARD_SIZE) {
                if (Coord(x, y) !in grid) { y++; continue }
                val sb = StringBuilder()
                while (y < BOARD_SIZE) {
                    val ch = grid[Coord(x, y)] ?: break
                    sb.append(ch)
                    y++
                }
                if (sb.length >= 2) {
                    val w = sb.toString()
                    if (!lexicon.isValidWord(w)) invalid.add(w)
                }
            }
        }
        return invalid.distinct()
    }

    fun formatShareCard(session: BoardClearSession): String {
        val stars = session.starsEarned()
        val starRow = "★".repeat(stars) + "☆".repeat((3 - stars).coerceAtLeast(0))
        return buildString {
            appendLine("Daily Board Clear — ${session.isoDate}")
            appendLine("$starRow  Score: ${session.totalScore}")
            appendLine("Cleared: ${session.clearedPercent}% (${session.clearedTiles}/${session.initialTileCount} tiles in ${session.movesUsed} peels)")
        }.trimEnd()
    }
}
