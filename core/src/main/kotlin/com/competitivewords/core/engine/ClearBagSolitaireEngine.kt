package com.competitivewords.core.engine

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Clear-the-Bag Solitaire challenge.
 *
 * Play solo on an isolated 15×15 classic board with a compact, balanced 50-tile deterministic bag
 * and a 3-swap limit. Empty every single tile in as few turns as possible while maximizing score!
 */
object ClearBagSolitaireEngine {

    const val BOARD_SIZE = 15
    const val BAG_SIZE = 50
    const val RACK_SIZE = 7
    const val INITIAL_SWAPS = 3

    data class ClearBagSession(
        val seed: Long,
        val languageCode: String,
        val matchState: MatchState,
        val remainingBag: List<Tile>,
        val initialRack: List<Tile>,
        val initialBag: List<Tile>,
        val turnsTaken: Int = 0,
        val swapsRemaining: Int = INITIAL_SWAPS,
        val fullRackBingos: Int = 0,
        val wordsPlayed: List<String> = emptyList(),
        val efficiencyBonusAwarded: Int = 0,
        val remainingPenalty: Int = 0,
        val isBagCleared: Boolean = false,
        val isFinished: Boolean = false
    ) {
        val rack: List<Tile> get() = matchState.racks[0].orEmpty()
        val tilesRemaining: Int get() = rack.size + remainingBag.size
        val totalScore: Int get() = ((matchState.scores[0] ?: 0) + efficiencyBonusAwarded - remainingPenalty).coerceAtLeast(0)

        fun starsEarned(): Int = when {
            !isBagCleared -> 0
            turnsTaken <= 11 -> 3
            turnsTaken <= 14 -> 2
            else -> 1
        }
    }

    fun startNew(
        languageCode: String,
        lexiconRefs: List<LexiconRef> = emptyList(),
        seed: Long = CorePlatform.currentTimeMillis()
    ): ClearBagSession {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val rng = Random(seed)
        val profile = LanguageRegistry.get(cleanLang)
        val ruleset = Ruleset(
            id = "clear-bag-solitaire",
            name = "Clear the Bag",
            boardWidth = BOARD_SIZE,
            boardHeight = BOARD_SIZE,
            topology = BoardTopology(false, false),
            bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed),
            languageCodes = listOf(cleanLang),
            lexiconRefs = lexiconRefs,
            rackSize = RACK_SIZE,
            fullRackBonus = 50,
            minBagSizeForSwap = 1
        )

        val expanded = profile.distribution.expandToBagTiles()
        val nonBlanks = expanded.filter { !it.isBlank }.shuffled(rng)
        val selected = ArrayList<Tile>(BAG_SIZE)
        var nextId = 1
        val nonBlankTarget = (BAG_SIZE - 2).coerceAtMost(nonBlanks.size)
        for (i in 0 until nonBlankTarget) {
            val t = nonBlanks[i]
            selected.add(Tile(id = nextId++, symbol = t.symbol, points = t.points, isBlank = false))
        }
        repeat(2) {
            selected.add(Tile(id = nextId++, symbol = "", points = 0, isBlank = true))
        }
        selected.shuffle(rng)

        val rack = selected.take(RACK_SIZE)
        val bag = selected.drop(RACK_SIZE)
        val seats = listOf(PlayerSeat(0, "solo-clearbag", "You", PlayerKind.HUMAN))
        val initialState = MatchEngine.createInitialState(
            matchId = "clearbag-$seed",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack),
            initialRackCounts = mapOf(0 to rack.size),
            remainingBagCount = bag.size
        )

        return ClearBagSession(
            seed = seed,
            languageCode = cleanLang,
            matchState = initialState,
            remainingBag = bag,
            initialRack = rack,
            initialBag = bag
        )
    }

    fun previewPlay(
        session: ClearBagSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid("Session finished", code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS)
        }
        return MatchEngine.previewPlay(session.matchState, 0, TurnAction.PlayWords(placements), lexicon)
    }

    fun applyPlay(
        session: ClearBagSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): ClearBagSession {
        if (session.isFinished) return session
        val action = TurnAction.PlayWords(placements)
        val preview = MatchEngine.previewPlay(session.matchState, 0, action, lexicon)
        if (preview !is MatchEngine.MovePreviewResult.Valid) return session

        val drawCount = placements.size.coerceAtMost(session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        val nextState = MatchEngine.applyPlayWords(
            state = session.matchState,
            seatIndex = 0,
            action = action,
            lexicon = lexicon,
            drawnReplacementTiles = drawn
        )
        val nextTurns = session.turnsTaken + 1
        val nextBingos = session.fullRackBingos + if (preview.fullRackBonusAwarded > 0) 1 else 0
        val cleared = nextState.racks[0].isNullOrEmpty() && nextBag.isEmpty()
        val bonus = if (cleared) {
            when {
                nextTurns <= 10 -> 150
                nextTurns <= 13 -> 100
                else -> 50
            }
        } else 0

        return session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            turnsTaken = nextTurns,
            fullRackBingos = nextBingos,
            wordsPlayed = session.wordsPlayed + preview.formedWords.map { it.word },
            efficiencyBonusAwarded = bonus,
            isBagCleared = cleared,
            isFinished = cleared
        )
    }

    fun swapTiles(session: ClearBagSession, tileIds: List<Int>): ClearBagSession {
        if (session.isFinished || session.swapsRemaining <= 0 || tileIds.isEmpty() || session.remainingBag.isEmpty()) {
            return session
        }
        val swapSet = tileIds.toSet()
        val returned = session.rack.filter { it.id in swapSet }
        if (returned.isEmpty()) return session
        val drawCount = returned.size.coerceAtMost(session.remainingBag.size)
        val actualReturned = returned.take(drawCount)
        val actualSwapIds = actualReturned.map { it.id }.toSet()
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = (session.remainingBag.drop(drawCount) + actualReturned).shuffled(Random(session.seed + session.turnsTaken * 37L + session.swapsRemaining))
        val nextRack = session.rack.filter { it.id !in actualSwapIds } + drawn
        val nextState = session.matchState.copy(
            racks = mapOf(0 to nextRack),
            rackCounts = mapOf(0 to nextRack.size),
            remainingBagCount = nextBag.size
        )
        return session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            swapsRemaining = session.swapsRemaining - 1
        )
    }

    fun finishEarly(session: ClearBagSession): ClearBagSession {
        if (session.isFinished) return session
        val penalty = (session.rack.sumOf { it.points } + session.remainingBag.size * 2)
        return session.copy(
            remainingPenalty = penalty,
            isBagCleared = false,
            isFinished = true
        )
    }

    fun retrySameBag(session: ClearBagSession): ClearBagSession {
        val emptyBoard = session.matchState.board.copy(placedTiles = emptyMap())
        val resetState = session.matchState.copy(
            board = emptyBoard,
            scores = mapOf(0 to 0),
            racks = mapOf(0 to session.initialRack),
            rackCounts = mapOf(0 to session.initialRack.size),
            remainingBagCount = session.initialBag.size,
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
            remainingBag = session.initialBag,
            turnsTaken = 0,
            swapsRemaining = INITIAL_SWAPS,
            fullRackBingos = 0,
            wordsPlayed = emptyList(),
            efficiencyBonusAwarded = 0,
            remainingPenalty = 0,
            isBagCleared = false,
            isFinished = false
        )
    }
}
