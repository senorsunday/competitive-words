package com.competitivewords.core.engine

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Daily Bridge (Word Ladder / Crossword Bridge) single-player daily challenge.
 *
 * Places two deterministic dictionary anchor words on opposite sides of an 11×11 board
 * (North anchor on row 1, South anchor on row 9) and gives the player a fixed deterministic
 * tile pool. Connect the two anchor islands using valid crosswords in as few plays and
 * highest score as possible!
 */
object DailyBridgeEngine {

    const val BOARD_SIZE = 11
    const val NORTH_ROW = 1
    const val SOUTH_ROW = 9
    const val POOL_SIZE = 32
    const val RACK_SIZE = 7
    const val INITIAL_SWAPS = 2
    const val CONNECT_BASE_BONUS = 100
    const val PAR_PLAYS = 5

    data class BridgeSession(
        val isoDate: String,
        val languageCode: String,
        val seed: Long,
        val matchState: MatchState,
        val remainingPool: List<Tile>,
        val initialBoard: Board,
        val initialRack: List<Tile>,
        val initialPool: List<Tile>,
        val northAnchorWord: String,
        val southAnchorWord: String,
        val northAnchorCoords: Set<Coord>,
        val southAnchorCoords: Set<Coord>,
        val playsMade: Int = 0,
        val swapsRemaining: Int = INITIAL_SWAPS,
        val isConnected: Boolean = false,
        val isFinished: Boolean = false,
        val connectionBonusAwarded: Int = 0,
        val wordsPlayed: List<String> = emptyList()
    ) {
        val totalScore: Int get() = (matchState.scores[0] ?: 0) + connectionBonusAwarded
        val rack: List<Tile> get() = matchState.racks[0].orEmpty()
        val tilesLeft: Int get() = rack.size + remainingPool.size

        fun starsEarned(): Int = when {
            !isConnected -> 0
            playsMade <= 4 || totalScore >= 220 -> 3
            playsMade <= 6 -> 2
            else -> 1
        }
    }

    fun seedForDate(isoDate: String, languageCode: String): Long {
        var h = -3750763034362895579L
        for (ch in "cw-daily-bridge|$isoDate|${languageCode.lowercase()}") {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return h
    }

    fun generateDaily(
        isoDate: String,
        languageCode: String,
        lexicon: CompositeLexicon,
        lexiconRefs: List<LexiconRef> = emptyList()
    ): BridgeSession {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val seed = seedForDate(isoDate, cleanLang)
        val rng = Random(seed)
        val profile = LanguageRegistry.get(cleanLang)
        val pointMap = profile.distribution.specs
            .filter { !it.isBlank && it.symbol.isNotBlank() }
            .associate { it.symbol.uppercase() to it.points }

        val (northWord, southWord) = pickAnchorPair(lexicon, rng)

        val ruleset = Ruleset(
            id = "daily-bridge-$isoDate",
            name = "Daily Bridge $isoDate",
            boardWidth = BOARD_SIZE,
            boardHeight = BOARD_SIZE,
            topology = BoardTopology(false, false),
            bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed),
            languageCodes = listOf(cleanLang),
            lexiconRefs = lexiconRefs,
            rackSize = RACK_SIZE,
            fullRackBonus = 35,
            minBagSizeForSwap = 1
        )

        var nextTileId = 1
        val anchorPlacements = ArrayList<PlacedTile>()
        val northCoords = HashSet<Coord>()
        val southCoords = HashSet<Coord>()

        val northStartX = ((BOARD_SIZE - northWord.length) / 2).coerceIn(1, BOARD_SIZE - northWord.length)
        northWord.forEachIndexed { idx, ch ->
            val sym = ch.toString()
            val c = Coord(northStartX + idx, NORTH_ROW)
            northCoords.add(c)
            anchorPlacements.add(
                PlacedTile(
                    coord = c,
                    tile = Tile(id = nextTileId++, symbol = sym, points = pointMap[sym] ?: 1),
                    placedOnTurn = 0
                )
            )
        }

        val southStartX = ((BOARD_SIZE - southWord.length) / 2).coerceIn(1, BOARD_SIZE - southWord.length)
        southWord.forEachIndexed { idx, ch ->
            val sym = ch.toString()
            val c = Coord(southStartX + idx, SOUTH_ROW)
            southCoords.add(c)
            anchorPlacements.add(
                PlacedTile(
                    coord = c,
                    tile = Tile(id = nextTileId++, symbol = sym, points = pointMap[sym] ?: 1),
                    placedOnTurn = 0
                )
            )
        }

        val baseBoard = MatchEngine.createBoard(ruleset).withPlacements(anchorPlacements)

        // Build deterministic tile pool of POOL_SIZE tiles with 2 guaranteed blanks + balanced letters
        val allBag = profile.distribution.expandToBagTiles()
        val nonBlanks = allBag.filter { !it.isBlank }.shuffled(rng)
        val poolTiles = ArrayList<Tile>(POOL_SIZE)
        for (i in 0 until (POOL_SIZE - 2).coerceAtMost(nonBlanks.size)) {
            val t = nonBlanks[i]
            poolTiles.add(Tile(id = nextTileId++, symbol = t.symbol, points = t.points, isBlank = false))
        }
        repeat(2) {
            poolTiles.add(Tile(id = nextTileId++, symbol = "", points = 0, isBlank = true))
        }
        poolTiles.shuffle(rng)

        val initialRack = poolTiles.take(RACK_SIZE)
        val remainingPool = poolTiles.drop(RACK_SIZE)
        val seats = listOf(PlayerSeat(0, "solo-bridge", "You", PlayerKind.HUMAN))
        val initialState = MatchEngine.createInitialState(
            matchId = "bridge-$isoDate",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to initialRack),
            initialRackCounts = mapOf(0 to initialRack.size),
            remainingBagCount = remainingPool.size
        ).copy(board = baseBoard)

        return BridgeSession(
            isoDate = isoDate,
            languageCode = cleanLang,
            seed = seed,
            matchState = initialState,
            remainingPool = remainingPool,
            initialBoard = baseBoard,
            initialRack = initialRack,
            initialPool = remainingPool,
            northAnchorWord = northWord,
            southAnchorWord = southWord,
            northAnchorCoords = northCoords,
            southAnchorCoords = southCoords
        )
    }

    private fun pickAnchorPair(lexicon: CompositeLexicon, rng: Random): Pair<String, String> {
        val candidates = ArrayList<String>(2048)
        for (single in lexicon.lexicons) {
            val useRankFilter = single.hasFamiliarityRanks
            for ((w, rank) in single.wordRanks) {
                if (w.length in 4..6 && w.all { it.isLetter() } && (!useRankFilter || rank <= 12_000)) {
                    candidates.add(w)
                    // Maps iterate in a different order on Android and web, so ranked words (already limited
                    // by rank) are all taken; stopping early would give each platform another puzzle.
                    if (!useRankFilter && candidates.size >= 4000) break
                }
            }
        }
        if (candidates.size < 2) {
            for (single in lexicon.lexicons) {
                for (w in single.words) {
                    if (w.length in 3..6 && w.all { it.isLetter() }) {
                        candidates.add(w)
                        if (candidates.size >= 1000) break
                    }
                }
            }
        }
        if (candidates.size < 2) {
            // Tiny dictionaries: any real word (even two letters) beats a hard-coded anchor the
            // dictionary can't connect to, because every move must cross an anchor.
            for (single in lexicon.lexicons) {
                for (w in single.words) {
                    if (w.length in 2 until BOARD_SIZE && w.all { it.isLetter() } && w !in candidates) {
                        candidates.add(w)
                        if (candidates.size >= 1000) break
                    }
                }
            }
        }
        if (candidates.size == 1) return candidates[0] to candidates[0]
        if (candidates.size >= 2) {
            candidates.sort()
            val first = candidates[rng.nextInt(candidates.size)]
            var second = candidates[rng.nextInt(candidates.size)]
            var tries = 0
            while (second == first && tries++ < 10) {
                second = candidates[rng.nextInt(candidates.size)]
            }
            return first to second
        }
        // Empty dictionary: nothing is playable whatever the anchors are.
        return "NORTH" to "SOUTH"
    }

    fun previewPlay(
        session: BridgeSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid("Bridge challenge already completed", code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS)
        }
        return MatchEngine.previewPlay(
            state = session.matchState,
            seatIndex = 0,
            action = TurnAction.PlayWords(placements),
            lexicon = lexicon
        )
    }

    fun applyPlay(
        session: BridgeSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): BridgeSession {
        if (session.isFinished) return session
        val action = TurnAction.PlayWords(placements)
        val preview = MatchEngine.previewPlay(session.matchState, 0, action, lexicon)
        if (preview !is MatchEngine.MovePreviewResult.Valid) return session

        val drawCount = placements.size.coerceAtMost(session.remainingPool.size)
        val drawn = session.remainingPool.take(drawCount)
        val nextPool = session.remainingPool.drop(drawCount)

        val nextMatch = MatchEngine.applyPlayWords(
            state = session.matchState,
            seatIndex = 0,
            action = action,
            lexicon = lexicon,
            drawnReplacementTiles = drawn
        )
        val nextPlays = session.playsMade + 1
        val connected = isBridgeConnected(nextMatch.board, session.northAnchorCoords, session.southAnchorCoords)
        val bonus = if (connected && !session.isConnected) {
            CONNECT_BASE_BONUS + maxOf(0, PAR_PLAYS - nextPlays) * 20
        } else {
            session.connectionBonusAwarded
        }
        val noTilesLeft = nextMatch.racks[0].isNullOrEmpty() && nextPool.isEmpty()
        return session.copy(
            matchState = nextMatch,
            remainingPool = nextPool,
            playsMade = nextPlays,
            isConnected = connected,
            isFinished = connected || noTilesLeft,
            connectionBonusAwarded = bonus,
            wordsPlayed = session.wordsPlayed + preview.formedWords.map { it.word }
        )
    }

    fun swapTiles(session: BridgeSession, tileIds: List<Int>): BridgeSession {
        if (session.isFinished || session.swapsRemaining <= 0 || tileIds.isEmpty() || session.remainingPool.isEmpty()) {
            return session
        }
        val rack = session.rack
        val swapSet = tileIds.toSet()
        val toReturn = rack.filter { it.id in swapSet }
        if (toReturn.isEmpty()) return session
        val drawCount = toReturn.size.coerceAtMost(session.remainingPool.size)
        val actualReturned = toReturn.take(drawCount)
        val actualSwapIds = actualReturned.map { it.id }.toSet()
        val drawn = session.remainingPool.take(drawCount)
        val remaining = (session.remainingPool.drop(drawCount) + actualReturned).shuffled(Random(session.seed + session.playsMade * 31L + session.swapsRemaining))
        val newRack = rack.filter { it.id !in actualSwapIds } + drawn
        val updatedState = session.matchState.copy(
            racks = mapOf(0 to newRack),
            rackCounts = mapOf(0 to newRack.size),
            remainingBagCount = remaining.size
        )
        return session.copy(
            matchState = updatedState,
            remainingPool = remaining,
            swapsRemaining = session.swapsRemaining - 1
        )
    }

    fun resetSession(session: BridgeSession): BridgeSession {
        val resetState = session.matchState.copy(
            board = session.initialBoard,
            scores = mapOf(0 to 0),
            racks = mapOf(0 to session.initialRack),
            rackCounts = mapOf(0 to session.initialRack.size),
            remainingBagCount = session.initialPool.size,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            turnHistory = emptyList(),
            status = MatchStatus.IN_PROGRESS,
            // A finished attempt left its end metadata behind; a retry starts clean.
            endReason = null,
            endCode = null,
            endActorName = null
        )
        return session.copy(
            matchState = resetState,
            remainingPool = session.initialPool,
            playsMade = 0,
            swapsRemaining = INITIAL_SWAPS,
            isConnected = false,
            isFinished = false,
            connectionBonusAwarded = 0,
            wordsPlayed = emptyList()
        )
    }

    fun giveUp(session: BridgeSession): BridgeSession =
        session.copy(isFinished = true)

    fun isBridgeConnected(
        board: Board,
        northCoords: Set<Coord>,
        southCoords: Set<Coord>
    ): Boolean {
        val occupied = board.placedTiles.keys
        val visited = HashSet<Coord>()
        val queue = ArrayDeque<Coord>()
        for (c in northCoords) {
            if (c in occupied && visited.add(c)) {
                queue.add(c)
            }
        }
        val dirs = arrayOf(Coord(1, 0), Coord(-1, 0), Coord(0, 1), Coord(0, -1))
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur in southCoords) return true
            for (d in dirs) {
                val nxt = Coord(cur.x + d.x, cur.y + d.y)
                if (nxt in occupied && visited.add(nxt)) {
                    queue.add(nxt)
                }
            }
        }
        return false
    }

    fun formatShareCard(session: BridgeSession): String {
        val stars = session.starsEarned()
        val starRow = "★".repeat(stars) + "☆".repeat((3 - stars).coerceAtLeast(0))
        val status = if (session.isConnected) "Bridge Connected in ${session.playsMade} plays!" else "Bridge Incomplete (${session.playsMade} plays)"
        return buildString {
            appendLine("Daily Bridge — ${session.isoDate}")
            appendLine("$starRow  Score: ${session.totalScore}")
            appendLine(status)
            appendLine("Anchors: ${session.northAnchorWord} ↕ ${session.southAnchorWord}")
        }.trimEnd()
    }
}
