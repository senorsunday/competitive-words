package com.competitivewords.core.ai

import com.competitivewords.core.board.BoardGeometry
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.ShiftyBoardEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.TrieNode
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.platform.PlatformAtomicRef
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

/**
 * 12-level strategic AI Player Engine (see [AiDifficulty] for what each level does).
 *
 * - Supports any Board size 4x4..100x100 and all 4 Board Topologies (Flat, H-Wrap, V-Wrap, Torus)
 *   via sparse anchor discovery, cached cross-checks, fast inline scoring, and fair (anchor × axis)
 *   interleaved search so no busy spot starves vertical plays, bonus-square offsets, or bingos.
 * - Strictly honors active multi-language Lexicons and Word Overrides (Added & Banned Words).
 * - Strictly bounded by a per-turn wall-clock compute budget (default 2,000 ms).
 * - Evaluates moves by "equity": points + value of the tiles kept + board defense + playstyle,
 *   adapting to the score, the bag, and the endgame.
 * - Fair play: only uses the public board, public scores/rack counts, its own rack and the dictionary.
 *   Opponent look-ahead samples racks from the *unseen* tiles; it never reads hidden racks or bag order.
 */
object AiPlayerEngine {
    /**
     * Clock for search deadlines. Tests that check what the AI plays (rather than how it copes
     * with a deadline) freeze it, so the search always completes and the result doesn't depend on
     * machine speed. Every deadline loop is also bounded by its candidate list, so a frozen clock
     * can't make a search run forever.
     */
    private val searchClockNsRef = PlatformAtomicRef<() -> Long>({ CorePlatform.nanoTime() })

    internal var searchClockNs: () -> Long
        get() = searchClockNsRef.value
        set(value) {
            searchClockNsRef.value = value
        }

    /** The search clock as deadlines see it: frozen inside [withDeterministicSearch]. */
    internal fun searchNowNs(): Long = if (CorePlatform.getDeterministicSearchFlag()) 0L else searchClockNs()

    /**
     * Runs [block] on this thread with search deadlines switched off, so every search completes and
     * the result depends only on the inputs and seeds, never on device speed. For content that must
     * come out the same on every device, such as the Daily Puzzle.
     */
    fun <T> withDeterministicSearch(block: () -> T): T {
        val previous = CorePlatform.getDeterministicSearchFlag()
        CorePlatform.setDeterministicSearchFlag(true)
        try {
            return block()
        } finally {
            CorePlatform.setDeterministicSearchFlag(previous)
        }
    }

    class ScoredCandidate internal constructor(
        val action: TurnAction.PlayWords,
        val rawScore: Int,
        val words: List<String>,
        internal val formedWords: List<FormedWord>,
        val tilesUsed: Int,
        val leave: List<Tile>,
        val maxWordRank: Int,
        internal val placedTiles: List<PlacedTile>
    ) {
        var leaveValue: Double = 0.0
            internal set
        var defenseValue: Double = 0.0
            internal set
        var styleValue: Double = 0.0
            internal set
        var endgameValue: Double = 0.0
            internal set
        var modeBonusValue: Double = 0.0
            internal set
        var opponentReply: Double = 0.0
            internal set
        var equity: Double = 0.0
            internal set
        internal var defenseEvaluated = false
        internal var simulated = false
        val usesBlank: Boolean get() = placedTiles.any { it.tile.isBlank }
        val displayWords: List<String> get() = formedWords.map { it.displayLabel() }.ifEmpty { words }
        val hasHouseRuleBonus: Boolean get() = formedWords.any { it.bidirectionalBonus != BidirectionalWordBonus.NONE }
        val primaryFormedWord: FormedWord? get() = formedWords.firstOrNull()
    }

    enum class DecisionKind { PLAY, STRATEGIC_SWAP, FORCED_SWAP, PASS, CLOSE_OUT_PASS }

    /**
     * Explicit, auditable public (or legally revealed-by-game-mechanic) context for mode-specific
     * AI decisions. Keeps [AiPlayerEngine] strictly fair across Standard, Shifty, Item Mode,
     * Growing Board, Free-for-All, and Duplicate Mode.
     */
    data class AiTurnContext(
        /** True for Growing Board / Growing FFA where bag tiles are added in batches as the board expands. */
        val dynamicBag: Boolean = false,
        /** True in cooperative modes where the AI must not defensively block teammates. */
        val cooperative: Boolean = false,
        /** True in Duplicate Mode where both players play simultaneously on the identical pre-move board. */
        val simultaneousDuplicate: Boolean = false,
        /** Prevents premature CLOSE_OUT_PASS in modes where legal plays should always be taken. */
        val avoidPassOrSwapWhenPlayable: Boolean = false,
        /** Legally revealed opponent rack (e.g., Item Mode PEEK_RACK active for this AI seat). */
        val knownOpponentRack: Pair<Int, List<Tile>>? = null,
        /** Legally revealed bag composition (e.g., Item Mode REVEAL_BAG); order is never read. */
        val revealedBagTiles: List<Tile>? = null,
        /**
         * True where effects can turn rack letters into zero-point tiles outside the distribution (Item
         * Mode's Wildcard Forge), so the unseen-tile inventory can't bound opponents' rack points.
         */
        val rackTilesCanChange: Boolean = false,
        /** Evaluates public mode-specific bonuses/penalties (Item Drops, Word Stealer, Growing bonuses). */
        val bonusScoreEvaluator: ((List<TilePlacementInput>, List<FormedWord>, Int) -> Double)? = null
    )

    /** Full decision with a plain-English reason (handy for tests, logs and future "why?" UI). */
    data class AiDecision(
        val action: TurnAction,
        val kind: DecisionKind,
        val chosen: ScoredCandidate?,
        val candidatesConsidered: Int,
        val explanation: String
    )

    /**
     * Masks every unrevealed empty bonus square (keeping [BonusSquareType.BLOCKED] intact) so
     * neither AI players nor live previews can inspect hidden Mystery Bonus Square types before
     * a tile is committed onto the square.
     */
    fun maskUnrevealedMysteryBonuses(board: Board): Board {
        if (board.bonusSquares.isEmpty()) return board
        val filtered = LinkedHashMap<Coord, BonusSquareType>(board.bonusSquares.size)
        for ((coord, bonus) in board.bonusSquares) {
            if (bonus == BonusSquareType.BLOCKED || board.tileAt(coord) != null) {
                filtered[coord] = bonus
            }
        }
        return board.copy(bonusSquares = filtered)
    }

    /**
     * Produces a strictly fair public view of [state] for [seatIndex]:
     * - Strips all other seats' private racks so opponent rack peeking is structurally impossible.
     * - Masks unrevealed Mystery Bonus Squares when [Ruleset.mysteryBonusSquares] is enabled.
     */
    fun sanitizeStateForSeat(state: MatchState, seatIndex: Int): MatchState {
        val ownRack = state.racks[seatIndex]
        val safeRacks = if (ownRack != null) mapOf(seatIndex to ownRack) else emptyMap()
        val safeBoard = if (state.ruleset.mysteryBonusSquares) {
            maskUnrevealedMysteryBonuses(state.board)
        } else {
            state.board
        }
        return state.copy(board = safeBoard, racks = safeRacks)
    }

    fun chooseTurn(
        state: MatchState,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        tier: Int,
        activeSymbols: List<String>,
        budgetMs: Long = 2_000L,
        rng: Random = Random.Default,
        style: AiStyle = AiStyle.BALANCED,
        context: AiTurnContext = AiTurnContext()
    ): TurnAction = decide(state, seatIndex, lexicon, tier, activeSymbols, budgetMs, rng, style, context = context).action

    /**
     * Fast check for whether [seatIndex] has at least one legal word placement on [state.board] using their
     * current rack. Does not expose move details or hints. When the time budget runs out before any move is
     * found the answer is unknown; [timeoutMeansPlayable] decides how that is reported. Callers that would end
     * the match on `false` pass `true` so an unfinished search never ends a game.
     */
    fun hasAnyLegalPlay(
        state: MatchState,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        activeSymbols: List<String>,
        budgetMs: Long = 900L,
        timeoutMeansPlayable: Boolean = false
    ): Boolean = when (searchLegalPlay(state, seatIndex, lexicon, activeSymbols, budgetMs)) {
        LegalPlaySearch.FOUND -> true
        LegalPlaySearch.NONE -> false
        LegalPlaySearch.UNKNOWN -> timeoutMeansPlayable
    }

    /** Outcome of a legal-move search: [UNKNOWN] means the deadline stopped it before any move was found. */
    enum class LegalPlaySearch { FOUND, NONE, UNKNOWN }

    fun searchLegalPlay(
        state: MatchState,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        activeSymbols: List<String>,
        budgetMs: Long = 900L
    ): LegalPlaySearch {
        val publicState = sanitizeStateForSeat(state, seatIndex)
        val rack = publicState.racks[seatIndex].orEmpty()
        if (rack.isEmpty()) return LegalPlaySearch.NONE
        lexicon.root
        val allAnchors = BoardGeometry.findAnchorSquares(publicState.board)
        if (allAnchors.isEmpty()) return LegalPlaySearch.NONE
        val first = searchLegalPlayOnce(publicState, seatIndex, lexicon, activeSymbols, allAnchors, budgetMs)
        if (first == LegalPlaySearch.FOUND || !publicState.ruleset.allowStealBlank) return first
        // The only word left may need a blank taken from the board.
        val stealable = MatchEngine.findStealableBlanks(publicState.board, rack)
        if (stealable.isEmpty()) return first
        val (stolenBoard, stolenRack) = MatchEngine.applyBlankExchanges(publicState.board, rack, stealable) ?: return first
        val stolenState = publicState.copy(board = stolenBoard, racks = mapOf(seatIndex to stolenRack))
        val withSteal = searchLegalPlayOnce(stolenState, seatIndex, lexicon, activeSymbols, allAnchors, budgetMs)
        return if (withSteal == LegalPlaySearch.NONE) first else withSteal
    }

    private fun searchLegalPlayOnce(
        publicState: MatchState,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        activeSymbols: List<String>,
        allAnchors: List<Coord>,
        budgetMs: Long
    ): LegalPlaySearch {
        val deadlineNs = AiPlayerEngine.searchNowNs() + budgetMs * 1_000_000L
        val blankChoices = prioritizeBlankSymbols(activeSymbols)
        val genResult = MoveGenerator(
            state = publicState,
            seatIndex = seatIndex,
            rack = publicState.racks[seatIndex].orEmpty(),
            lexicon = lexicon,
            blankChoices = blankChoices,
            limits = MoveGenerator.Limits.UNLIMITED,
            deadlineNs = deadlineNs,
            perOffsetCap = 120,
            rawGlobalCap = 2_000,
            englishValues = false,
            leaveWeightHint = 0.0,
            preferLongerFirst = false,
            flipAxes = false
        ).generate(
            anchors = allAnchors,
            allAnchors = allAnchors,
            stratifiedForTarget = false,
            preferWordsmith = false,
            maxFinalists = 16
        )
        if (genResult.candidates.isNotEmpty()) return LegalPlaySearch.FOUND
        // No move found: conclusive only if the deadline did not stop the search.
        return if (genResult.timedOut) LegalPlaySearch.UNKNOWN else LegalPlaySearch.NONE
    }

    fun decide(
        state: MatchState,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        tier: Int,
        activeSymbols: List<String>,
        budgetMs: Long = 2_000L,
        rng: Random = Random.Default,
        style: AiStyle = AiStyle.BALANCED,
        coachMode: RackLeaveEvaluator.CoachMode? = null,
        context: AiTurnContext = AiTurnContext()
    ): AiDecision {
        if (rng is AiDecisionTape) {
            return rng.decide { searchRng ->
                decide(state, seatIndex, lexicon, tier, activeSymbols, budgetMs, searchRng, style, coachMode, context)
            }
        }
        require(tier in AiDifficulty.MIN_LEVEL..AiDifficulty.MAX_LEVEL) {
            "AI level must be in ${AiDifficulty.MIN_LEVEL}..${AiDifficulty.MAX_LEVEL}"
        }
        val profile = AiDifficulty.profile(tier)
        // Strictly isolate the AI to public state + its own rack (never opponent racks or hidden mystery bonuses)
        val publicState = sanitizeStateForSeat(state, seatIndex)
        val rack = publicState.racks[seatIndex].orEmpty()
        if (rack.isEmpty()) return AiDecision(TurnAction.Pass, DecisionKind.PASS, null, 0, "Empty rack")

        // Ensure lazy prefix trie is built BEFORE starting the move-search clock;
        // otherwise first-turn trie construction on mobile CPUs can exhaust budgetMs before searching any moves!
        lexicon.root

        val startNs = AiPlayerEngine.searchNowNs()
        val deadlineNs = startNs + budgetMs * 1_000_000L
        val searchShare = when (coachMode) {
            RackLeaveEvaluator.CoachMode.MAX_POINTS,
            RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE,
            RackLeaveEvaluator.CoachMode.BINGO_HUNTER -> 1.0
            RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL -> 0.70
            null -> if (profile.lookaheadMoves > 0 || profile.endgameSkill >= 3) 0.55 else 0.85
        }
        val searchDeadlineNs = startNs + (budgetMs * searchShare * 1_000_000L).toLong()

        val englishValues = publicState.ruleset.languageCodes == listOf("en") &&
            activeSymbols.isNotEmpty() && activeSymbols.all { it.length == 1 && it[0] in 'A'..'Z' }
        val situation = Situation.build(publicState, seatIndex, profile, style, context)
        val blankChoices = prioritizeBlankSymbols(activeSymbols)
        // Public telegraphed Shifty Mode shift that will execute immediately after this turn
        val imminentShift = publicState.pendingBoardShift?.takeIf {
            publicState.ruleset.isShiftyMode && (it.triggerAfterTurnNumber - publicState.turnNumber + 1) <= 1
        }

        // ---- 1. Move generation (fast inline scoring + authoritative verification of finalists) ----
        val vocabLimit = if (lexicon.hasFamiliarityRanks) profile.vocabularyRankLimit else Int.MAX_VALUE
        val limits = MoveGenerator.Limits(
            vocabRank = vocabLimit,
            shortWordLength = if (vocabLimit == Int.MAX_VALUE) 0 else profile.knowsAllWordsUpToLength,
            maxTiles = profile.maxTilesPlaced,
            maxWordLength = profile.maxWordLength
        )
        val allAnchors = BoardGeometry.findAnchorSquares(publicState.board)
        val visibleAnchors = applyBoardVision(allAnchors, profile.boardVision, rng)
        val preferLongerFirst = tier >= 6
        val flipAxes = publicState.board.isEmpty() && rng.nextBoolean()
        // A limited search may need a full-vision retry; leave it a fifth of the turn when the first
        // search would otherwise take all of it. Unlimited searches keep the whole share.
        val mayNeedRetry = limits != MoveGenerator.Limits.UNLIMITED || visibleAnchors.size < allAnchors.size
        val firstSearchDeadlineNs = if (mayNeedRetry) {
            minOf(searchDeadlineNs, startNs + (budgetMs * 0.8 * 1_000_000L).toLong())
        } else {
            searchDeadlineNs
        }

        val firstWordGraceNs = minOf(budgetMs / 2L, 500L) * 1_000_000L
        var genResult = MoveGenerator(
            state = publicState,
            seatIndex = seatIndex,
            rack = rack,
            lexicon = lexicon,
            blankChoices = blankChoices,
            limits = limits,
            deadlineNs = firstSearchDeadlineNs,
            perOffsetCap = if (tier >= 7) 600 else 300,
            rawGlobalCap = if (tier >= 7) 18_000 else 8_000,
            englishValues = englishValues,
            leaveWeightHint = profile.leaveWeight,
            preferLongerFirst = preferLongerFirst,
            flipAxes = flipAxes,
            // A limited search has the retry below, which gets the extra time instead.
            firstWordGraceNs = if (mayNeedRetry) 0L else firstWordGraceNs
        ).generate(
            anchors = visibleAnchors,
            allAnchors = allAnchors,
            stratifiedForTarget = profile.targetScoreFraction != null,
            preferWordsmith = style == AiStyle.WORDSMITH,
            maxFinalists = if (tier >= 7) 240 else 200,
            verifyDeadlineNs = deadlineNs
        )

        val wasLimited = limits != MoveGenerator.Limits.UNLIMITED || visibleAnchors.size < allAnchors.size
        if (genResult.candidates.isEmpty() && wasLimited) {
            // An easy level couldn't "see" a word: retry with full vision & dictionary so it plays
            // a legal word instead of needlessly swapping/passing.
            // The retry shares the turn's overall deadline (the first search stopped at the earlier
            // search deadline), so a decision still arrives within budgetMs. Trie warm-up above
            // is excluded from that budget on purpose.
            val fallbackDeadlineNs = deadlineNs
            genResult = MoveGenerator(
                state = publicState,
                seatIndex = seatIndex,
                rack = rack,
                lexicon = lexicon,
                blankChoices = blankChoices,
                limits = MoveGenerator.Limits.UNLIMITED,
                deadlineNs = fallbackDeadlineNs,
                perOffsetCap = 120,
                rawGlobalCap = 1_200,
                englishValues = englishValues,
                leaveWeightHint = 0.0,
                preferLongerFirst = false,
                flipAxes = flipAxes,
                firstWordGraceNs = firstWordGraceNs
            ).generate(
                anchors = allAnchors,
                allAnchors = allAnchors,
                stratifiedForTarget = profile.targetScoreFraction != null,
                preferWordsmith = false,
                maxFinalists = 80,
                verifyDeadlineNs = deadlineNs
            )
        }

        val stolenCandidates = if (publicState.ruleset.allowStealBlank && tier >= 3) {
            val stealable = MatchEngine.findStealableBlanks(publicState.board, rack)
            if (stealable.isNotEmpty()) {
                val swapped = MatchEngine.applyBlankExchanges(publicState.board, rack, stealable)
                if (swapped != null) {
                    val (stolenBoard, stolenRack) = swapped
                    val stolenState = publicState.copy(
                        board = stolenBoard,
                        racks = mapOf(seatIndex to stolenRack)
                    )
                    val stealDeadlineNs = minOf(
                        deadlineNs,
                        AiPlayerEngine.searchNowNs() + minOf(budgetMs / 3L, 260L) * 1_000_000L
                    )
                    val stolenGen = MoveGenerator(
                        state = stolenState,
                        seatIndex = seatIndex,
                        rack = stolenRack,
                        lexicon = lexicon,
                        blankChoices = blankChoices,
                        limits = limits,
                        deadlineNs = stealDeadlineNs,
                        perOffsetCap = 200,
                        rawGlobalCap = 4_000,
                        englishValues = englishValues,
                        leaveWeightHint = profile.leaveWeight,
                        preferLongerFirst = preferLongerFirst,
                        flipAxes = flipAxes
                    ).generate(
                        anchors = visibleAnchors,
                        allAnchors = allAnchors,
                        stratifiedForTarget = profile.targetScoreFraction != null,
                        preferWordsmith = style == AiStyle.WORDSMITH,
                        maxFinalists = 80
                    )
                    stolenGen.candidates.map { c ->
                        ScoredCandidate(
                            action = c.action.copy(blankExchanges = stealable),
                            rawScore = c.rawScore,
                            words = c.words,
                            formedWords = c.formedWords,
                            tilesUsed = c.tilesUsed,
                            leave = c.leave,
                            maxWordRank = c.maxWordRank,
                            placedTiles = c.placedTiles
                        )
                    }
                } else emptyList()
            } else emptyList()
        } else emptyList()

        val candidates = genResult.candidates + stolenCandidates
        val totalFound = genResult.totalRawFound + stolenCandidates.size

        val canSwap = !context.simultaneousDuplicate &&
            publicState.remainingBagCount >= publicState.ruleset.minBagSizeForSwap &&
            publicState.remainingBagCount > 0
        if (candidates.isEmpty()) {
            if (canSwap && !situation.scorelessTurnWouldEndGameWhileTrailing) {
                val keep = bestKeep(rack, englishValues, situation.bingoAffinity, maxSwap = minOf(rack.size, publicState.remainingBagCount))
                val swap = rack.filter { t -> keep.none { it.id == t.id } }
                return AiDecision(TurnAction.TileSwap(swap.map { it.id }), DecisionKind.FORCED_SWAP, null, 0, "No playable word; swapped ${swap.size} tiles")
            }
            return AiDecision(TurnAction.Pass, DecisionKind.PASS, null, 0, "No playable word and swapping is not allowed")
        }

        // ---- 2. Static evaluation (points + leave + playstyle + endgame + public mode bonuses) ----
        val bag = publicState.remainingBagCount
        val bagFactor = when {
            context.simultaneousDuplicate -> 0.0
            bag == 0 -> 0.0
            bag <= 7 -> 0.55
            bag <= 20 -> 0.85
            else -> 1.0
        }
        val effectiveBingoAffinity = if (coachMode == RackLeaveEvaluator.CoachMode.BINGO_HUNTER) {
            maxOf(2.0, situation.bingoAffinity)
        } else {
            situation.bingoAffinity
        }
        val bonusEval = context.bonusScoreEvaluator
        for (c in candidates) {
            var leave = if (bag > 0 && bagFactor > 0.0) RackLeaveEvaluator.evaluate(c.leave, englishValues, effectiveBingoAffinity) * bagFactor else 0.0
            if (bag in 1..7 && bagFactor > 0.0 && profile.endgameSkill >= 1 && !context.dynamicBag) {
                // Pre-endgame: don't get stuck holding heavy tiles when the bag runs out
                leave -= c.leave.filter { !it.isBlank && it.points >= 8 }.sumOf { it.points * 0.6 }
            }
            c.leaveValue = leave
            c.styleValue = if (context.simultaneousDuplicate) 0.0 else styleBonus(c, style, profile, lexicon)
            c.endgameValue = if (bag == 0 && !context.simultaneousDuplicate && !context.dynamicBag && profile.endgameSkill >= 1) {
                endgameValue(c, situation, profile)
            } else 0.0
            c.modeBonusValue = bonusEval?.invoke(c.action.placements, c.formedWords, c.rawScore) ?: 0.0
            c.equity = when (coachMode) {
                RackLeaveEvaluator.CoachMode.MAX_POINTS -> c.rawScore + c.modeBonusValue
                RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE -> c.rawScore + c.modeBonusValue + 1.15 * c.leaveValue + c.endgameValue
                RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL -> c.rawScore + c.modeBonusValue + 0.75 * c.leaveValue + c.endgameValue
                RackLeaveEvaluator.CoachMode.BINGO_HUNTER -> {
                    val bingoLift = if (c.placedTiles.size >= publicState.ruleset.rackSize) 20.0 else 0.0
                    c.rawScore + c.modeBonusValue + 1.35 * c.leaveValue + bingoLift + c.endgameValue
                }
                null -> c.rawScore + c.modeBonusValue + profile.leaveWeight * c.leaveValue + c.styleValue + c.endgameValue
            }
        }

        if (coachMode == RackLeaveEvaluator.CoachMode.MAX_POINTS) {
            val bestRaw = candidates.maxWith(
                compareBy<ScoredCandidate> { it.rawScore + it.modeBonusValue }
                    .thenBy { it.leaveValue }
                    .thenBy { it.words.firstOrNull().orEmpty() }
                    .thenBy { it.action.placements.firstOrNull()?.coord?.y ?: 0 }
                    .thenBy { it.action.placements.firstOrNull()?.coord?.x ?: 0 }
            )
            return AiDecision(
                bestRaw.action,
                DecisionKind.PLAY,
                bestRaw,
                totalFound,
                "Max points play: ${bestRaw.words.joinToString("/")} for ${bestRaw.rawScore} pts"
            )
        }
        if (coachMode == RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE) {
            val bestStrategic = candidates.maxWith(
                compareBy<ScoredCandidate> { it.equity }
                    .thenBy { it.rawScore }
                    .thenBy { it.words.firstOrNull().orEmpty() }
                    .thenBy { it.action.placements.firstOrNull()?.coord?.y ?: 0 }
                    .thenBy { it.action.placements.firstOrNull()?.coord?.x ?: 0 }
            )
            return AiDecision(
                bestStrategic.action,
                DecisionKind.PLAY,
                bestStrategic,
                totalFound,
                "Strategic leave play: ${bestStrategic.words.joinToString("/")} for ${bestStrategic.rawScore} pts (leave ${CorePlatform.formatOneDecimal(bestStrategic.leaveValue)})"
            )
        }
        if (coachMode == RackLeaveEvaluator.CoachMode.BINGO_HUNTER) {
            val bestBingo = candidates.maxWith(
                compareBy<ScoredCandidate> { it.equity }.thenBy { it.placedTiles.size }.thenBy { it.rawScore }
            )
            return AiDecision(
                bestBingo.action,
                DecisionKind.PLAY,
                bestBingo,
                totalFound,
                "Bingo hunter play: ${bestBingo.words.joinToString("/")} for ${bestBingo.rawScore} pts (leave ${CorePlatform.formatOneDecimal(bestBingo.leaveValue)})"
            )
        }
        if (coachMode == RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL) {
            val defPool = candidates.sortedByDescending { it.equity }.take(40)
            for (c in defPool) {
                if (AiPlayerEngine.searchNowNs() >= deadlineNs) break
                c.defenseValue = BoardDefense.evaluate(
                    before = publicState.board,
                    placed = c.placedTiles,
                    formedWords = c.formedWords,
                    lexicon = lexicon,
                    hookSymbols = activeSymbols,
                    hookFactor = 1.5,
                    imminentShift = imminentShift,
                    shiftTurnNumber = publicState.turnNumber
                )
                c.defenseEvaluated = true
                c.equity += 1.45 * c.defenseValue
            }
            val bestDef = defPool.maxWith(
                compareBy<ScoredCandidate> { it.equity }.thenBy { it.defenseValue }.thenBy { it.rawScore }
            )
            return AiDecision(
                bestDef.action,
                DecisionKind.PLAY,
                bestDef,
                totalFound,
                "Defensive play: ${bestDef.words.joinToString("/")} for ${bestDef.rawScore} pts (defense ${CorePlatform.formatOneDecimal(bestDef.defenseValue)})"
            )
        }

        // ---- 3. Board defense on the most promising moves ----
        val defenseScale = if (context.cooperative || context.simultaneousDuplicate) 0.0 else profile.defenseWeight * situation.defenseMultiplier
        if (defenseScale > 0.0) {
            val pool = candidates.sortedByDescending { it.equity }.take(if (tier >= 7) 100 else 50)
            for (c in pool) {
                if (AiPlayerEngine.searchNowNs() >= deadlineNs) break
                c.defenseValue = BoardDefense.evaluate(
                    before = publicState.board,
                    placed = c.placedTiles,
                    formedWords = c.formedWords,
                    lexicon = lexicon,
                    hookSymbols = activeSymbols,
                    hookFactor = if (style == AiStyle.DEFENSIVE) 1.5 else 1.0,
                    imminentShift = imminentShift,
                    shiftTurnNumber = publicState.turnNumber
                )
                c.defenseEvaluated = true
                c.equity += defenseScale * c.defenseValue
            }
        }

        // Snapshot best 1-ply static move BEFORE look-ahead subtracts opponent reply scores,
        // so strategic-swap comparison stays on the exact same 1-ply scale (swapping also gives the opponent a turn!).
        val bestStatic = candidates.maxBy { it.equity }

        // ---- 4. Close out a won game: if one more scoreless turn ends the match while we're ahead, pass ----
        if (!context.simultaneousDuplicate &&
            !context.avoidPassOrSwapWhenPlayable &&
            !context.cooperative &&
            profile.endgameSkill >= 2 &&
            situation.scorelessTurnWouldEndGame &&
            situation.guaranteedFinalLead(rack) > 0
        ) {
            return AiDecision(TurnAction.Pass, DecisionKind.CLOSE_OUT_PASS, null, totalFound, "Passing ends the game with a win")
        }

        // ---- 5. Strategic tile swap on a poor rack (compared against 1-ply score + leave equity) ----
        if (!context.simultaneousDuplicate && profile.swapSkill >= 1 && canSwap && !situation.scorelessTurnWouldEndGameWhileTrailing && bag >= 7) {
            val keep = bestKeep(rack, englishValues, situation.bingoAffinity, maxSwap = minOf(rack.size, bag))
            val keepValue = RackLeaveEvaluator.evaluate(keep, englishValues, situation.bingoAffinity)
            // Swapping forfeits a scoring turn (~7.5 pts tempo cost relative to playing tiles and drawing)
            val swapEquity = profile.leaveWeight * keepValue * bagFactor - 7.5
            val playCoreEquity = bestStatic.rawScore + bestStatic.modeBonusValue + profile.leaveWeight * bestStatic.leaveValue
            val margin = when (style) {
                AiStyle.AGGRESSIVE -> 0.5
                AiStyle.DEFENSIVE -> 3.5
                else -> 2.0
            }
            val effectiveBestScore = bestStatic.rawScore + bestStatic.modeBonusValue
            val shouldSwap = if (profile.swapSkill == 1) {
                val fullRackValue = RackLeaveEvaluator.evaluate(rack, englishValues)
                effectiveBestScore < 10.0 && fullRackValue < -15.0 && swapEquity > playCoreEquity + 2.0
            } else {
                // Only swap when our best available play truly loses to keeping the best subset & redrawing
                effectiveBestScore < 20.0 && swapEquity > playCoreEquity + margin
            }
            if (shouldSwap) {
                val swap = rack.filter { t -> keep.none { it.id == t.id } }
                if (swap.isNotEmpty()) {
                    return AiDecision(
                        TurnAction.TileSwap(swap.map { it.id }), DecisionKind.STRATEGIC_SWAP, null, totalFound,
                        "Best play (${bestStatic.rawScore} pts) was worth less than swapping ${swap.size} poor tiles"
                    )
                }
            }
        }

        // ---- 6. Look-ahead: opponent's best reply (sampled mid-game, exact in a 2-player endgame or active PEEK_RACK) ----
        var shortlist: List<ScoredCandidate>? = null
        val opponentSeat = situation.nextOpponentSeat
        if (!context.cooperative && !context.simultaneousDuplicate && opponentSeat != null && AiPlayerEngine.searchNowNs() < deadlineNs) {
            val oppRackCount = publicState.rackCounts[opponentSeat] ?: publicState.ruleset.rackSize
            val peekedOppRack = context.knownOpponentRack?.takeIf { it.first == opponentSeat }?.second
            val isExact2pEndgame = bag == 0 &&
                !context.dynamicBag &&
                profile.endgameSkill >= 3 &&
                situation.activeOpponents.size == 1 &&
                situation.unseenMatchesState &&
                situation.unseen.size == oppRackCount
            if (isExact2pEndgame) {
                shortlist = simulateReplies(
                    candidates, 10, 1, 1.0, publicState, opponentSeat, lexicon, blankChoices, situation, rng, deadlineNs,
                    exactEndgame = true, knownOpponentRack = peekedOppRack, imminentShift = imminentShift
                )
            } else if (peekedOppRack != null && peekedOppRack.isNotEmpty() && (profile.lookaheadMoves > 0 || tier >= 4)) {
                val movesToCheck = maxOf(profile.lookaheadMoves, 6)
                val replyWeight = if (profile.lookaheadWeight > 0.0) profile.lookaheadWeight else 0.45
                shortlist = simulateReplies(
                    candidates, movesToCheck, 1, replyWeight, publicState, opponentSeat, lexicon, blankChoices, situation, rng, deadlineNs,
                    exactEndgame = false, knownOpponentRack = peekedOppRack, imminentShift = imminentShift
                )
            } else if (profile.lookaheadMoves > 0 && situation.unseen.isNotEmpty()) {
                shortlist = simulateReplies(
                    candidates, profile.lookaheadMoves, profile.lookaheadSamples, profile.lookaheadWeight,
                    publicState, opponentSeat, lexicon, blankChoices, situation, rng, deadlineNs,
                    exactEndgame = false, knownOpponentRack = null, imminentShift = imminentShift
                )
            }
        }

        // ---- 7. Level-appropriate choice ----
        val chosen = selectForProfile(shortlist ?: candidates, profile, rng)
        return AiDecision(
            chosen.action, DecisionKind.PLAY, chosen, totalFound,
            "Played ${chosen.words.joinToString("/")} for ${chosen.rawScore} pts"
        )
    }

    // ------------------------------------------------------------------------------------------
    // Selection
    // ------------------------------------------------------------------------------------------

    private fun selectForProfile(candidates: List<ScoredCandidate>, profile: AiDifficultyProfile, rng: Random): ScoredCandidate {
        val target = profile.targetScoreFraction
        val utilities: DoubleArray = if (target != null) {
            // Casual levels aim at a comfortable score rather than the maximum, like a relaxed human player
            val aim = candidates.maxOf { it.rawScore } * target
            DoubleArray(candidates.size) { i ->
                val c = candidates[i]
                (c.equity - c.rawScore) - abs(c.rawScore - aim)
            }
        } else {
            DoubleArray(candidates.size) { candidates[it].equity }
        }
        val temperature = profile.choiceTemperature
        if (temperature <= 0.0 || candidates.size == 1) {
            var bestU = Double.NEGATIVE_INFINITY
            for (u in utilities) if (u > bestU) bestU = u
            // Break near-identical ties (e.g. horizontal vs vertical Turn 1 mirror) naturally
            val tied = ArrayList<Int>(4)
            for (i in utilities.indices) if (bestU - utilities[i] <= 0.05) tied.add(i)
            return candidates[tied[rng.nextInt(tied.size)]]
        }
        val maxU = utilities.max()
        val weights = DoubleArray(utilities.size) { exp((utilities[it] - maxU) / temperature) }
        val total = weights.sum()
        var r = rng.nextDouble() * total
        for (i in weights.indices) {
            r -= weights[i]
            if (r <= 0.0) return candidates[i]
        }
        return candidates.last()
    }

    // ------------------------------------------------------------------------------------------
    // Evaluation helpers
    // ------------------------------------------------------------------------------------------

    private fun styleBonus(c: ScoredCandidate, style: AiStyle, profile: AiDifficultyProfile, lexicon: CompositeLexicon): Double =
        when (style) {
            AiStyle.BALANCED, AiStyle.DEFENSIVE -> 0.0
            AiStyle.AGGRESSIVE -> 0.65 * c.tilesUsed // turnover: dig for Blanks, S's and bingos
            AiStyle.WORDSMITH -> {
                val longest = c.formedWords.maxOfOrNull { it.coords.size } ?: 0
                var bonus = if (longest > 4) 1.3 * (longest - 4) else 0.0
                if (lexicon.hasFamiliarityRanks && c.maxWordRank > 76_441) bonus += 2.5 // shows off an unusual word
                bonus - 0.15 * profile.leaveWeight * c.leaveValue
            }
        }

    /** Endgame (empty bag): going out wins the opponents' rack points; stuck tiles cost double. */
    private fun endgameValue(c: ScoredCandidate, situation: Situation, profile: AiDifficultyProfile): Double {
        val oppPoints = if (profile.endgameSkill >= 2) situation.estimatedOpponentsRackPoints else 10.0
        return if (c.leave.isEmpty()) {
            2.0 * oppPoints
        } else {
            -2.0 * c.leave.sumOf { it.points } - 1.0 * c.leave.size
        }
    }

    private fun simulateReplies(
        candidates: List<ScoredCandidate>,
        moves: Int,
        samples: Int,
        weight: Double,
        state: MatchState,
        opponentSeat: Int,
        lexicon: CompositeLexicon,
        blankChoices: List<String>,
        situation: Situation,
        rng: Random,
        deadlineNs: Long,
        exactEndgame: Boolean,
        knownOpponentRack: List<Tile>? = null,
        imminentShift: ScheduledBoardShift? = null
    ): List<ScoredCandidate>? {
        val top = candidates.sortedByDescending { it.equity }.take(moves)
        if (top.size <= 1) return null
        val oppRackSize = (state.rackCounts[opponentSeat] ?: state.ruleset.rackSize).coerceAtLeast(1)
        val sampledRacks: List<List<Tile>> = when {
            knownOpponentRack != null && knownOpponentRack.isNotEmpty() -> listOf(knownOpponentRack)
            exactEndgame -> listOf(situation.unseen) // 2-player, empty bag: unseen tiles ARE the opponent's exact rack
            else -> List(samples) { situation.unseen.shuffled(rng).take(minOf(oppRackSize, situation.unseen.size)) }
        }
        // Reply averages are applied only once at least two moves can be compared; otherwise the
        // caller falls back to static equity, which must not carry a partial penalty.
        val replies = ArrayList<Pair<ScoredCandidate, Double>>(top.size)
        val totalSims = top.size * sampledRacks.size
        var simsDone = 0
        for (c in top) {
            if (c.leave.isEmpty() && exactEndgame) {
                // Going out ends the game immediately: no reply possible
                replies.add(c to 0.0)
                continue
            }
            var sum = 0.0
            var count = 0
            // A move that reclaims a board blank leaves a real tile there; simulate replies on that board.
            val exchangedBoard = if (c.action.blankExchanges.isEmpty()) {
                state.board
            } else {
                state.racks.values
                    .firstOrNull { r -> c.action.blankExchanges.all { ex -> r.any { it.id == ex.rackTileId } } }
                    ?.let { ownRack -> MatchEngine.applyBlankExchanges(state.board, ownRack, c.action.blankExchanges)?.first }
                    ?: state.board
            }
            val boardAfterMove = exchangedBoard.withPlacements(c.placedTiles)
            val replyBoard = if (imminentShift != null) {
                ShiftyBoardEngine.applyShift(boardAfterMove, imminentShift, state.turnNumber).first
            } else {
                boardAfterMove
            }
            for (oppRack in sampledRacks) {
                val now = AiPlayerEngine.searchNowNs()
                if (now >= deadlineNs) break
                val remainingSims = (totalSims - simsDone).coerceAtLeast(1)
                val sliceNs = (deadlineNs - now) / remainingSims
                val simState = state.copy(
                    board = replyBoard,
                    activeSeatIndex = opponentSeat,
                    remainingBagCount = (state.remainingBagCount - c.tilesUsed).coerceAtLeast(0)
                )
                val best = MoveGenerator(
                    state = simState,
                    seatIndex = opponentSeat,
                    rack = oppRack,
                    lexicon = lexicon,
                    blankChoices = blankChoices,
                    limits = MoveGenerator.Limits.UNLIMITED,
                    deadlineNs = now + sliceNs,
                    perOffsetCap = 120,
                    rawGlobalCap = 4_000,
                    englishValues = false,
                    leaveWeightHint = 0.0,
                    preferLongerFirst = true,
                    flipAxes = false,
                    trackOnlyBest = true
                ).bestReplyScore(BoardGeometry.findAnchorSquares(simState.board))
                // A search that timed out before looking at any square compared nothing.
                if (!best.completed) break
                sum += best.score
                if (exactEndgame && best.usesAllTiles) {
                    // Opponent goes out next: they also collect our leftover tiles
                    sum += 2.0 * c.leave.sumOf { it.points }
                }
                count++
                simsDone++
            }
            if (count == 0) break
            replies.add(c to sum / count)
        }
        if (replies.size < 2) return null
        for ((c, reply) in replies) {
            c.opponentReply = reply
            c.equity -= weight * reply
            c.simulated = true
        }
        return replies.map { it.first }
    }

    private fun applyBoardVision(anchors: List<Coord>, vision: Double, rng: Random): List<Coord> {
        if (vision >= 0.999 || anchors.size <= 3) return anchors
        val keep = maxOf(3, (anchors.size * vision).toInt())
        return anchors.shuffled(rng).take(keep)
    }

    /** Chooses which tiles to keep when swapping: the subset with the best leave value. */
    internal fun bestKeep(rack: List<Tile>, englishValues: Boolean, bingoAffinity: Double, maxSwap: Int): List<Tile> {
        val n = rack.size
        if (n == 0 || maxSwap <= 0) return rack
        if (n > 12) {
            // Extremely large custom racks: keep Blanks and the best singles greedily
            return rack.sortedByDescending { RackLeaveEvaluator.evaluate(listOf(it), englishValues) }.take(n - minOf(maxSwap, n))
        }
        var bestMask = 0
        var bestValue = Double.NEGATIVE_INFINITY
        for (mask in 0 until (1 shl n)) {
            val keepCount = mask.countOneBits()
            val swapCount = n - keepCount
            if (swapCount == 0 || swapCount > maxSwap) continue
            val keep = ArrayList<Tile>(keepCount)
            for (i in 0 until n) if (mask and (1 shl i) != 0) keep.add(rack[i])
            val v = RackLeaveEvaluator.evaluate(keep, englishValues, bingoAffinity)
            if (v > bestValue) {
                bestValue = v
                bestMask = mask
            }
        }
        return (0 until n).filter { bestMask and (1 shl it) != 0 }.map { rack[it] }
    }

    /** Orders ALL active symbols from most common to rarest (never truncating rare letters like Q/Z/B/K). */
    private fun prioritizeBlankSymbols(activeSymbols: List<String>): List<String> {
        val preferred = listOf(
            "E", "A", "S", "R", "T", "I", "N", "O", "L", "D", "C", "U", "M", "P",
            "H", "G", "B", "F", "Y", "W", "K", "V", "X", "Z", "J", "Q"
        )
        val set = activeSymbols.toSet()
        return (preferred.filter { it in set } + activeSymbols.filterNot { it in preferred }).distinct()
    }

    // ------------------------------------------------------------------------------------------
    // Public situation: scores, bag, unseen tiles (distribution − board − own rack)
    // ------------------------------------------------------------------------------------------

    internal class Situation(
        val lead: Int,
        val progress: Double,
        val defenseMultiplier: Double,
        val bingoAffinity: Double,
        val unseen: List<Tile>,
        val unseenPoints: Int,
        val unseenMatchesState: Boolean,
        val estimatedOpponentsRackPoints: Double,
        val activeOpponents: List<Int>,
        val nextOpponentSeat: Int?,
        val scorelessTurnWouldEndGame: Boolean,
        val scorelessTurnWouldEndGameWhileTrailing: Boolean,
        private val myScore: Int,
        private val opponentScores: Map<Int, Int>,
        private val opponentRackCounts: Map<Int, Int>,
        /** Handicap blanks granted so far: zero-point tiles outside the distribution that [unseen] can't see. */
        private val grantedBlankCount: Int = 0,
        /** False when opponents' racks may hold tiles the inventory doesn't know about; then no deduction. */
        private val inventoryBoundsRacks: Boolean = true
    ) {
        /** Estimated final margin if the game ended now (each player loses their own rack points). */
        /**
         * Worst-case final lead after a match-ending pass: each opponent is assumed to hold the lowest-value
         * unseen tiles, so a positive result proves the win. With no unseen-tile information, no deduction is assumed.
         */
        fun guaranteedFinalLead(myRack: List<Tile>): Int {
            val mine = myScore - myRack.sumOf { it.points }
            // Any granted blank could be in an opponent's rack, so count them as the cheapest tiles.
            val cheapestFirst = (List(grantedBlankCount) { 0 } + unseen.map { it.points }).sorted()
            val bestOpp = opponentScores.maxOfOrNull { (seat, score) ->
                val count = opponentRackCounts[seat] ?: 0
                if (inventoryBoundsRacks) score - cheapestFirst.take(count).sum() else score
            } ?: return 0
            return mine - bestOpp
        }

        fun projectedFinalLead(myRack: List<Tile>): Double {
            val avgUnseen = if (unseen.isNotEmpty()) unseenPoints.toDouble() / unseen.size else 1.7
            val mine = myScore - myRack.sumOf { it.points }
            val bestOpp = opponentScores.maxOfOrNull { (seat, score) -> score - avgUnseen * (opponentRackCounts[seat] ?: 0) } ?: return 0.0
            return mine - bestOpp
        }

        companion object {
            fun build(
                state: MatchState,
                seatIndex: Int,
                profile: AiDifficultyProfile,
                style: AiStyle,
                context: AiTurnContext = AiTurnContext()
            ): Situation {
                val active = state.seats.map { it.seatIndex }.filter { it !in state.resignedSeats }
                val opponents = active.filter { it != seatIndex }
                val myScore = state.scores[seatIndex] ?: 0
                val oppScores = opponents.associateWith { state.scores[it] ?: 0 }
                val bestOpp = oppScores.values.maxOrNull() ?: 0
                val lead = myScore - bestOpp

                val distribution = runCatching { LanguageRegistry.resolveTileDistribution(state.ruleset) }.getOrNull()
                val totalTiles = if (context.dynamicBag) {
                    (state.remainingBagCount + state.board.placedTiles.size + state.ruleset.rackSize * active.size).coerceAtLeast(1)
                } else {
                    distribution?.totalTiles ?: (state.remainingBagCount + state.board.placedTiles.size + 7 * active.size)
                }
                val inPlayAtStart = (totalTiles - state.ruleset.rackSize * state.seats.size).coerceAtLeast(1)
                val progress = (1.0 - state.remainingBagCount.toDouble() / inPlayAtStart).coerceIn(0.0, 1.0)

                val s = profile.scoreAwareness
                var defenseMult = if (context.cooperative || context.simultaneousDuplicate) 0.0 else 1.0
                if (defenseMult > 0.0) {
                    if (lead > 0) {
                        defenseMult += s * minOf(1.0, lead / 60.0) * (0.4 + progress)
                    } else if (lead < 0) {
                        defenseMult -= 1.2 * s * minOf(1.0, -lead / 45.0) * (0.4 + progress)
                    }
                    defenseMult += when (style) {
                        AiStyle.DEFENSIVE -> 0.8
                        AiStyle.AGGRESSIVE -> -0.7
                        else -> 0.0
                    }
                }

                var bingoAffinity = 1.0
                if (lead < -30) bingoAffinity += 0.6 * s
                if (style == AiStyle.AGGRESSIVE) bingoAffinity += 0.8

                val totalOtherRacks = state.seats
                    .filter { it.seatIndex != seatIndex }
                    .sumOf { state.rackCounts[it.seatIndex] ?: 0 }
                val expectedUnseen = state.remainingBagCount + totalOtherRacks

                val needsUnseen = profile.endgameSkill >= 2 || profile.lookaheadMoves > 0
                val unseen = if (needsUnseen && distribution != null) {
                    when {
                        context.dynamicBag -> {
                            // Dynamic-bag modes (Growing Board / Growing FFA) add batches on expansion:
                            // sample from the public language distribution rather than subtracting >100 board tiles.
                            distribution.expandToBagTiles().mapIndexed { idx, t -> t.copy(id = -(idx + 1)) }
                        }
                        context.revealedBagTiles != null -> {
                            // REVEAL_BAG publicly shows bag tile counts (unordered multiset); subtracting
                            // board + ownRack + revealedBag from the distribution deduces opponents' combined tiles.
                            val deducedOpp = computeUnseen(
                                distribution = distribution,
                                board = state.board,
                                ownRack = state.racks[seatIndex].orEmpty(),
                                extraKnownPublicTiles = context.revealedBagTiles
                            )
                            if (deducedOpp.isNotEmpty() && deducedOpp.size == totalOtherRacks) {
                                deducedOpp
                            } else {
                                computeUnseen(distribution, state.board, state.racks[seatIndex].orEmpty())
                            }
                        }
                        else -> computeUnseen(distribution, state.board, state.racks[seatIndex].orEmpty())
                    }
                } else emptyList()
                val unseenPoints = unseen.sumOf { it.points }

                val unseenMatches = !context.dynamicBag && unseen.isNotEmpty() && unseen.size == expectedUnseen
                val avgUnseen = if (unseen.isNotEmpty()) unseenPoints.toDouble() / unseen.size else 1.7
                val estOppPts = if (state.remainingBagCount == 0 && unseenMatches && state.resignedSeats.isEmpty()) {
                    unseenPoints.toDouble()
                } else {
                    avgUnseen * opponents.sumOf { state.rackCounts[it] ?: 0 }
                }

                val threshold = state.ruleset.scorelessTurnsMultiplier * active.size
                val endsOnScoreless = state.consecutiveScorelessTurns + 1 >= threshold

                val nextOpp = run {
                    val n = state.seats.size
                    (1 until n).map { (seatIndex + it) % n }.firstOrNull { it in opponents }
                }

                return Situation(
                    lead = lead,
                    progress = progress,
                    defenseMultiplier = defenseMult,
                    bingoAffinity = bingoAffinity,
                    unseen = unseen,
                    unseenPoints = unseenPoints,
                    unseenMatchesState = unseenMatches,
                    estimatedOpponentsRackPoints = estOppPts,
                    activeOpponents = opponents,
                    nextOpponentSeat = nextOpp,
                    scorelessTurnWouldEndGame = endsOnScoreless,
                    scorelessTurnWouldEndGameWhileTrailing = endsOnScoreless && lead <= 0,
                    myScore = myScore,
                    opponentScores = oppScores,
                    opponentRackCounts = opponents.associateWith { state.rackCounts[it] ?: 0 },
                    grantedBlankCount = (state.nextHandicapTileId - MatchState.FIRST_HANDICAP_TILE_ID).coerceAtLeast(0),
                    inventoryBoundsRacks = !context.rackTilesCanChange && !context.dynamicBag
                )
            }

            /**
             * Tiles not visible to this player: full distribution minus the board, their own rack,
             * and any publicly revealed tile multiset (such as Item Mode REVEAL_BAG counts).
             * Strictly order-independent: never inspects bag draw order.
             */
            fun computeUnseen(
                distribution: TileDistribution,
                board: Board,
                ownRack: List<Tile>,
                extraKnownPublicTiles: List<Tile> = emptyList()
            ): List<Tile> {
                val remaining = LinkedHashMap<String, Int>()
                val points = HashMap<String, Int>()
                for (spec in distribution.specs) {
                    if (spec.count <= 0) continue
                    val key = if (spec.isBlank) "?" else spec.symbol
                    remaining[key] = (remaining[key] ?: 0) + spec.count
                    points[key] = spec.points
                }
                fun remove(t: Tile) {
                    val key = if (t.isBlank) "?" else t.symbol
                    val c = remaining[key] ?: return
                    remaining[key] = c - 1
                }
                for (p in board.placedTiles.values) remove(p.tile)
                for (t in ownRack) remove(t)
                for (t in extraKnownPublicTiles) remove(t)
                var nextId = -1
                val out = ArrayList<Tile>()
                for ((key, count) in remaining) {
                    repeat(count.coerceAtLeast(0)) {
                        out.add(
                            if (key == "?") Tile(nextId--, "", points[key] ?: 0, isBlank = true)
                            else Tile(nextId--, key, points[key] ?: 0)
                        )
                    }
                }
                return out
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Fast anchor-based move generator with inline exact scoring + authoritative finalist check
    // ------------------------------------------------------------------------------------------

    internal class MoveGenerator(
        private val state: MatchState,
        private val seatIndex: Int,
        private val rack: List<Tile>,
        private val lexicon: CompositeLexicon,
        private val blankChoices: List<String>,
        private val limits: Limits,
        private val deadlineNs: Long,
        private val perOffsetCap: Int,
        private val rawGlobalCap: Int,
        englishValues: Boolean,
        private val leaveWeightHint: Double,
        private val preferLongerFirst: Boolean,
        private val flipAxes: Boolean,
        private val trackOnlyBest: Boolean = false,
        /** Extra time to look for a first word, given once, when the deadline passes before any was found. */
        private val firstWordGraceNs: Long = 0L
    ) {
        /**
         * Symbols this seat could put on a square: its rack tiles and, with a blank, every blank choice.
         * A ring cross-word can be a word only in a rotation that doesn't start with the placed symbol,
         * so candidates can't be limited to symbols that begin a word.
         */
        private val ringCandidateSymbols: Set<String> by lazy {
            val out = LinkedHashSet<String>()
            for (t in rack) if (!t.isBlank) out.add(t.symbol)
            if (rack.any { it.isBlank }) out.addAll(blankChoices)
            out
        }

        data class Limits(val vocabRank: Int, val shortWordLength: Int, val maxTiles: Int, val maxWordLength: Int) {
            companion object {
                val UNLIMITED = Limits(Int.MAX_VALUE, 0, 100, 100)
            }
        }

        data class GenerationResult(
            val candidates: List<ScoredCandidate>,
            val totalRawFound: Int,
            /** True when the deadline stopped the search, so an empty result is inconclusive. */
            val timedOut: Boolean = false
        )
        /** [completed] is false when the search ran out of time before it looked at any square. */
        data class BestReply(val score: Int, val usesAllTiles: Boolean, val completed: Boolean = true)

        private class CrossInfo(
            val allowed: Set<String>,
            val neighborPointSum: Int,
            val isClosedLoopRisk: Boolean
        )

        private class RawCandidate(
            val placements: List<TilePlacementInput>,
            val quickScore: Int,
            val quickKey: Double,
            val mainLength: Int,
            val mainRank: Int
        )

        private val board = state.board
        private val rackMap: Map<Int, Tile> = rack.associateBy { it.id }
        private val blankSymbolSet: Set<String> = blankChoices.toHashSet()
        private val singleTileLeave: DoubleArray = DoubleArray(rack.size) { i ->
            RackLeaveEvaluator.evaluate(listOf(rack[i]), englishValues)
        }
        private val totalSingleLeave: Double = singleTileLeave.sum()
        private val used = BooleanArray(rack.size)
        private val placed = ArrayList<TilePlacementInput>(rack.size)
        private val crossCacheH = HashMap<Coord, CrossInfo?>()
        private val crossCacheV = HashMap<Coord, CrossInfo?>()
        private val seen = HashSet<String>()
        private val rawResults = ArrayList<RawCandidate>(256)
        private var offsetAdded = 0
        private var bestScore = 0
        private var bestUsesAll = false
        private var allAnchorSet: Set<Coord> = emptySet()
        private val vocabLimited = limits.vocabRank != Int.MAX_VALUE
        private val maxTiles = minOf(limits.maxTiles, rack.size)
        private val rackSize = state.ruleset.rackSize
        private val fullRackBonus = state.ruleset.fullRackBonus
        private val allowReverseH = state.ruleset.allowReverseHorizontal
        private val allowReverseV = state.ruleset.allowReverseVertical
        private val doubleBidirectional = state.ruleset.doubleBidirectionalWords
        private val triplePalindrome = state.ruleset.triplePalindromeWords
        private val trackWordSymbols = (allowReverseH || allowReverseV) && (doubleBidirectional || triplePalindrome)
        private val wordSymbols = ArrayList<String>(16)
        private val axes = if (flipAxes) AXES_VH else AXES_HV

        fun generate(
            anchors: List<Coord>,
            allAnchors: List<Coord>,
            stratifiedForTarget: Boolean,
            preferWordsmith: Boolean,
            maxFinalists: Int,
            verifyDeadlineNs: Long = Long.MAX_VALUE
        ): GenerationResult {
            run(anchors, allAnchors)
            if (rawResults.isEmpty()) return GenerationResult(emptyList(), 0, timedOut = hitDeadline)
            val finalists = selectRawFinalists(rawResults, stratifiedForTarget, preferWordsmith, maxFinalists)
            val verified = ArrayList<ScoredCandidate>(finalists.size)
            for (raw in finalists) {
                // Past the turn deadline, stop once at least one legal move is verified.
                if (verified.isNotEmpty() && AiPlayerEngine.searchNowNs() >= verifyDeadlineNs) {
                    hitDeadline = true
                    break
                }
                materialize(raw)?.let { verified.add(it) }
            }
            return GenerationResult(verified, rawResults.size, timedOut = hitDeadline)
        }

        fun bestReplyScore(anchors: List<Coord>): BestReply {
            run(anchors, anchors)
            val nothingToSearch = anchors.isEmpty() || rack.isEmpty()
            return BestReply(bestScore, bestUsesAll, completed = nothingToSearch || anchorsSearched > 0)
        }

        private var anchorsSearched = 0

        private fun run(anchors: List<Coord>, allAnchors: List<Coord>) {
            if (anchors.isEmpty() || rack.isEmpty()) return
            allAnchorSet = HashSet(allAnchors)
            val prioritized = anchors.sortedByDescending { anchorBonusPotential(it) }
            for (anchor in prioritized) {
                for (axis in axes) {
                    if (timeUp() || (!trackOnlyBest && rawResults.size >= rawGlobalCap)) return
                    anchorsSearched++
                    generateAt(anchor, axis, stepDir = 1)
                    val allowRev = if (axis == Axis.HORIZONTAL) allowReverseH else allowReverseV
                    if (allowRev && !timeUp() && (trackOnlyBest || rawResults.size < rawGlobalCap)) {
                        generateAt(anchor, axis, stepDir = -1)
                    }
                }
            }
        }

        private var hitDeadline = false
        private var currentDeadlineNs = deadlineNs

        private fun timeUp(): Boolean {
            val now = AiPlayerEngine.searchNowNs()
            if (now >= currentDeadlineNs) {
                if (currentDeadlineNs == deadlineNs && firstWordGraceNs > 0L && rawResults.isEmpty()) {
                    // The device was busy elsewhere for most of the turn. Without a word yet, stopping here
                    // would look as if the rack had none.
                    currentDeadlineNs = now + firstWordGraceNs
                } else {
                    hitDeadline = true
                }
            }
            return hitDeadline
        }
        private fun offsetCapReached() = offsetAdded >= perOffsetCap || (!trackOnlyBest && rawResults.size >= rawGlobalCap)

        private fun generateAt(anchor: Coord, axis: Axis, stepDir: Int) {
            val axisLength = if (axis == Axis.HORIZONTAL) board.width else board.height
            val wraps = if (axis == Axis.HORIZONTAL) board.topology.wrapHorizontal else board.topology.wrapVertical
            // Ring completions don't depend on any linear prefix being in the trie (the prefix from
            // the line's first square may itself be banned), so search them on their own, once per line.
            if (wraps && stepDir == 1) searchRingCompletions(anchor, axis, axisLength)
            val backDir = -stepDir
            val prev = board.topology.step(anchor, axis, backDir, board.width, board.height)

            if (prev != null && board.tileAt(prev) != null) {
                // Existing tiles immediately before the anchor form a forced prefix
                val prefix = ArrayList<String>()
                var prefixSum = 0
                var start = anchor
                var walk: Coord? = prev
                var guard = 0
                while (walk != null && board.tileAt(walk) != null && guard < axisLength - 1) {
                    val t = board.tileAt(walk)!!.tile
                    prefix.add(0, t.effectiveSymbol)
                    prefixSum += t.points
                    start = walk
                    walk = board.topology.step(walk, axis, backDir, board.width, board.height)
                    guard++
                }
                var node: TrieNode? = lexicon.root
                for (sym in prefix) {
                    node = node?.children?.get(sym)
                    if (node == null) return
                }
                offsetAdded = 0
                extend(
                    axis, stepDir, axisLength, wraps, start, anchor, node!!, anchor, false, prefix.size,
                    prefixSum, 1, 0, totalSingleLeave, false
                )
                return
            }

            // Left/leading part: only empty, non-anchor squares (moves covering an earlier anchor are generated from it)
            val maxBack = minOf(maxTiles - 1, axisLength - 1)
            val starts = ArrayList<Coord>(maxBack + 1)
            starts.add(anchor)
            var probe = anchor
            while (starts.size <= maxBack) {
                val p = board.topology.step(probe, axis, backDir, board.width, board.height) ?: break
                if (p == anchor || board.tileAt(p) != null || board.isBlocked(p) || p in allAnchorSet) break
                starts.add(p)
                probe = p
            }
            for (start in starts) {
                if (timeUp() || (!trackOnlyBest && rawResults.size >= rawGlobalCap)) return
                offsetAdded = 0
                extend(
                    axis, stepDir, axisLength, wraps, start, start, lexicon.root, anchor, false, 0,
                    0, 1, 0, totalSingleLeave, false
                )
            }
        }

        private fun known(rank: Int, length: Int): Boolean =
            !vocabLimited || rank <= limits.vocabRank || length <= limits.shortWordLength

        private fun subtreeHasKnownWord(node: TrieNode, depth: Int): Boolean =
            !vocabLimited || node.minSubtreeRank <= limits.vocabRank || depth <= limits.shortWordLength

        private fun extend(
            axis: Axis,
            stepDir: Int,
            axisLength: Int,
            wraps: Boolean,
            startCoord: Coord,
            curr: Coord?,
            node: TrieNode,
            anchor: Coord,
            usedAnchor: Boolean,
            steps: Int,
            mainLetterSum: Int,
            mainWordMult: Int,
            crossWordTotal: Int,
            remainingLeaveHint: Double,
            closedLoopRisk: Boolean
        ) {
            if (timeUp() || offsetCapReached()) return

            val nextOccupied = curr != null && board.tileAt(curr) != null
            val canTerminate = node.isTerminal &&
                placed.isNotEmpty() &&
                usedAnchor &&
                !nextOccupied &&
                known(node.frequencyRank, steps)

            // For easy tiers, collect shorter words before going deeper; for strong tiers, explore
            // deeper first (post-order) so bingos and longer plays are always discovered before any cap.
            if (!preferLongerFirst && canTerminate) {
                recordRaw(axis, mainLetterSum, mainWordMult, crossWordTotal, remainingLeaveHint, steps, node.frequencyRank, closedLoopRisk || (wraps && steps == axisLength))
            }

            if (curr != null && steps < axisLength && !(wraps && steps > 0 && curr == startCoord) && steps + 1 <= limits.maxWordLength) {
                val existing = board.tileAt(curr)
                if (existing != null && wraps && steps + 1 == axisLength) {
                    // An existing tile closes the wrapped line into a ring: any rotation can be the word.
                    val lineStart = if (axis == Axis.HORIZONTAL) Coord(0, curr.y) else Coord(curr.x, 0)
                    val allowReverse = if (axis == Axis.HORIZONTAL) allowReverseH else allowReverseV
                    val ring = ringSymbols(axis, lineStart, axisLength, curr, existing.tile.effectiveSymbol)
                    val rank = ring?.let { ringWordRank(it, allowReverse) }
                    if (rank != null && placed.isNotEmpty() && (usedAnchor || curr == anchor)) {
                        recordRaw(
                            axis, mainLetterSum + existing.tile.points, mainWordMult, crossWordTotal,
                            remainingLeaveHint, axisLength, rank, true
                        )
                    }
                } else if (existing != null) {
                    val sym = existing.tile.effectiveSymbol
                    val next = node.children[sym]
                    if (next != null && subtreeHasKnownWord(next, steps + 1)) {
                        if (trackWordSymbols) wordSymbols.add(sym)
                        extend(
                            axis, stepDir, axisLength, wraps, startCoord,
                            board.topology.step(curr, axis, stepDir, board.width, board.height),
                            next, anchor, usedAnchor || curr == anchor, steps + 1,
                            mainLetterSum + existing.tile.points, mainWordMult, crossWordTotal,
                            remainingLeaveHint, closedLoopRisk
                        )
                        if (trackWordSymbols) wordSymbols.removeAt(wordSymbols.lastIndex)
                    }
                } else if (placed.size < maxTiles && !board.isBlocked(curr) && wraps && steps + 1 == axisLength) {
                    // This tile fills the whole wrapped line: it becomes a ring, and any rotation can
                    // be the word, so the forward trie path alone would miss it. Check the ring.
                    closeWrappedLine(
                        axis, startCoord, curr, axisLength, anchor, usedAnchor || curr == anchor,
                        mainLetterSum, mainWordMult, crossWordTotal, remainingLeaveHint
                    )
                } else if (placed.size < maxTiles && !board.isBlocked(curr)) {
                    val crossInfo = crossInfo(curr, axis)
                    if (crossInfo == null || crossInfo.allowed.isNotEmpty()) {
                        val nextCoord = board.topology.step(curr, axis, stepDir, board.width, board.height)
                        val nowUsesAnchor = usedAnchor || curr == anchor
                        val bonus = board.bonusAt(curr)
                        val letterMult = bonus.letterMultiplier
                        val wordMult = bonus.wordMultiplier
                        val nextClosedRisk = closedLoopRisk || (crossInfo?.isClosedLoopRisk == true)

                        var triedBlank = false
                        val triedSymbols = HashSet<String>(8)
                        for (i in rack.indices) {
                            if (used[i]) continue
                            if (timeUp() || offsetCapReached()) break
                            val tile = rack[i]
                            if (!tile.isBlank) {
                                val sym = tile.symbol
                                if (!triedSymbols.add(sym)) continue
                                if (crossInfo != null && sym !in crossInfo.allowed) continue
                                val next = node.children[sym] ?: continue
                                if (!subtreeHasKnownWord(next, steps + 1)) continue
                                val pts = tile.points * letterMult
                                val crossDelta = if (crossInfo != null) (crossInfo.neighborPointSum + pts) * wordMult else 0
                                used[i] = true
                                placed.add(TilePlacementInput(curr, tile.id))
                                if (trackWordSymbols) wordSymbols.add(sym)
                                extend(
                                    axis, stepDir, axisLength, wraps, startCoord, nextCoord, next, anchor, nowUsesAnchor, steps + 1,
                                    mainLetterSum + pts, mainWordMult * wordMult, crossWordTotal + crossDelta,
                                    remainingLeaveHint - singleTileLeave[i], nextClosedRisk
                                )
                                if (trackWordSymbols) wordSymbols.removeAt(wordSymbols.lastIndex)
                                placed.removeAt(placed.lastIndex)
                                used[i] = false
                            } else {
                                if (triedBlank) continue
                                triedBlank = true
                                val crossDelta = if (crossInfo != null) crossInfo.neighborPointSum * wordMult else 0
                                val nextLeave = remainingLeaveHint - singleTileLeave[i]
                                // Iterate whichever of node.children vs blankChoices is smaller:
                                // faster AND explores all 26 letters (including Q, Z, B, F, G, H, K).
                                if (node.children.size <= blankChoices.size) {
                                    for ((sym, next) in node.children) {
                                        if (timeUp() || offsetCapReached()) break
                                        if (sym !in blankSymbolSet) continue
                                        if (crossInfo != null && sym !in crossInfo.allowed) continue
                                        if (!subtreeHasKnownWord(next, steps + 1)) continue
                                        used[i] = true
                                        placed.add(TilePlacementInput(curr, tile.id, assignedBlankSymbol = sym))
                                        if (trackWordSymbols) wordSymbols.add(sym)
                                        extend(
                                            axis, stepDir, axisLength, wraps, startCoord, nextCoord, next, anchor, nowUsesAnchor, steps + 1,
                                            mainLetterSum, mainWordMult * wordMult, crossWordTotal + crossDelta,
                                            nextLeave, nextClosedRisk
                                        )
                                        if (trackWordSymbols) wordSymbols.removeAt(wordSymbols.lastIndex)
                                        placed.removeAt(placed.lastIndex)
                                        used[i] = false
                                    }
                                } else {
                                    for (sym in blankChoices) {
                                        if (timeUp() || offsetCapReached()) break
                                        if (crossInfo != null && sym !in crossInfo.allowed) continue
                                        val next = node.children[sym] ?: continue
                                        if (!subtreeHasKnownWord(next, steps + 1)) continue
                                        used[i] = true
                                        placed.add(TilePlacementInput(curr, tile.id, assignedBlankSymbol = sym))
                                        if (trackWordSymbols) wordSymbols.add(sym)
                                        extend(
                                            axis, stepDir, axisLength, wraps, startCoord, nextCoord, next, anchor, nowUsesAnchor, steps + 1,
                                            mainLetterSum, mainWordMult * wordMult, crossWordTotal + crossDelta,
                                            nextLeave, nextClosedRisk
                                        )
                                        if (trackWordSymbols) wordSymbols.removeAt(wordSymbols.lastIndex)
                                        placed.removeAt(placed.lastIndex)
                                        used[i] = false
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (preferLongerFirst && canTerminate && !timeUp() && !offsetCapReached()) {
                recordRaw(axis, mainLetterSum, mainWordMult, crossWordTotal, remainingLeaveHint, steps, node.frequencyRank, closedLoopRisk || (wraps && steps == axisLength))
            }
        }

        /**
         * The best (lowest) familiarity rank of a word read around [ring] from any starting square,
         * forwards or (when allowed) backwards, or null when no rotation is a known word.
         */
        private fun ringWordRank(ring: List<String>, allowReverse: Boolean): Int? {
            val n = ring.size
            var best: Int? = null
            val directions = if (allowReverse) listOf(1, -1) else listOf(1)
            for (dir in directions) {
                for (start in 0 until n) {
                    var node: TrieNode? = lexicon.root
                    for (k in 0 until n) {
                        node = node?.children?.get(ring[(start + dir * k).mod(n)])
                        if (node == null) break
                    }
                    if (node != null && node.isTerminal && known(node.frequencyRank, n)) {
                        best = minOf(best ?: Int.MAX_VALUE, node.frequencyRank)
                    }
                }
            }
            return best
        }

        /** Symbols of the wrapped line from [startCoord], with [last] holding [lastSymbol]. */
        private fun ringSymbols(axis: Axis, startCoord: Coord, axisLength: Int, last: Coord, lastSymbol: String): List<String>? {
            val placedSymbols = placed.associate { p ->
                p.coord to (p.assignedBlankSymbol ?: rack.firstOrNull { it.id == p.tileId }?.symbol ?: return null)
            }
            val out = ArrayList<String>(axisLength)
            var c: Coord? = startCoord
            repeat(axisLength) {
                val cell = c ?: return null
                out += when {
                    cell == last -> lastSymbol
                    board.tileAt(cell) != null -> board.tileAt(cell)!!.tile.effectiveSymbol
                    else -> placedSymbols[cell] ?: return null
                }
                c = board.topology.step(cell, axis, 1, board.width, board.height)
            }
            return out
        }

        private val ringLinesSearched = HashSet<Pair<Axis, Int>>()

        /**
         * Fills every empty square of [anchor]'s wrapped line (when there are few enough) with rack
         * tiles and keeps the fillings where some rotation of the whole ring is a word.
         */
        private fun searchRingCompletions(anchor: Coord, axis: Axis, axisLength: Int) {
            val lineIndex = if (axis == Axis.HORIZONTAL) anchor.y else anchor.x
            if (!ringLinesSearched.add(axis to lineIndex)) return
            val lineStart = if (axis == Axis.HORIZONTAL) Coord(0, lineIndex) else Coord(lineIndex, 0)
            val line = ArrayList<Coord>(axisLength)
            var c: Coord? = lineStart
            repeat(axisLength) {
                val cell = c ?: return
                line += cell
                c = board.topology.step(cell, axis, 1, board.width, board.height)
            }
            if (line.toSet().size != axisLength) return
            val empties = line.filter { board.tileAt(it) == null }
            if (empties.isEmpty() || empties.size > MAX_RING_FILL || empties.size > maxTiles || empties.size > rack.size) return
            if (empties.any { board.isBlocked(it) }) return
            if (anchor !in empties) return
            val allowReverse = if (axis == Axis.HORIZONTAL) allowReverseH else allowReverseV
            val existingSum = line.sumOf { board.tileAt(it)?.tile?.points ?: 0 }
            val crossByCoord = empties.associateWith { crossInfo(it, axis) }
            if (crossByCoord.values.any { it != null && it.allowed.isEmpty() }) return

            fun fill(idx: Int, letterSum: Int, wordMult: Int, crossTotal: Int, leaveHint: Double) {
                if (timeUp() || offsetCapReached()) return
                val cell = empties[idx]
                val crossInfo = crossByCoord[cell]
                val bonus = board.bonusAt(cell)
                val tried = HashSet<String>()
                for (i in rack.indices) {
                    if (used[i]) continue
                    val tile = rack[i]
                    val symbols = if (tile.isBlank) blankChoices else listOf(tile.symbol)
                    for (sym in symbols) {
                        if (!tried.add(if (tile.isBlank) "?$sym" else sym)) continue
                        if (crossInfo != null && sym !in crossInfo.allowed) continue
                        val pts = if (tile.isBlank) 0 else tile.points * bonus.letterMultiplier
                        val crossDelta = if (crossInfo != null) (crossInfo.neighborPointSum + pts) * bonus.wordMultiplier else 0
                        used[i] = true
                        placed.add(TilePlacementInput(cell, tile.id, assignedBlankSymbol = if (tile.isBlank) sym else null))
                        if (idx == empties.lastIndex) {
                            val ring = ringSymbols(axis, lineStart, axisLength, cell, sym)
                            val rank = ring?.let { ringWordRank(it, allowReverse) }
                            if (rank != null) {
                                // Closed loops are always checked by MatchEngine before they are kept.
                                recordRaw(
                                    axis, letterSum + pts, wordMult * bonus.wordMultiplier, crossTotal + crossDelta,
                                    leaveHint - singleTileLeave[i], axisLength, rank, true
                                )
                            }
                        } else {
                            fill(idx + 1, letterSum + pts, wordMult * bonus.wordMultiplier, crossTotal + crossDelta, leaveHint - singleTileLeave[i])
                        }
                        placed.removeAt(placed.lastIndex)
                        used[i] = false
                    }
                }
            }
            offsetAdded = 0
            fill(0, existingSum, 1, 0, totalSingleLeave)
        }

        /** Tries every rack tile on the square that closes a wrapped line into a ring. */
        private fun closeWrappedLine(
            axis: Axis,
            startCoord: Coord,
            curr: Coord,
            axisLength: Int,
            anchor: Coord,
            nowUsesAnchor: Boolean,
            mainLetterSum: Int,
            mainWordMult: Int,
            crossWordTotal: Int,
            remainingLeaveHint: Double
        ) {
            if (!nowUsesAnchor && curr != anchor) return
            val crossInfo = crossInfo(curr, axis)
            if (crossInfo != null && crossInfo.allowed.isEmpty()) return
            // The ring is read the same from any square, so build it from the line's first square.
            val lineStart = if (axis == Axis.HORIZONTAL) Coord(0, curr.y) else Coord(curr.x, 0)
            val allowReverse = if (axis == Axis.HORIZONTAL) allowReverseH else allowReverseV
            val bonus = board.bonusAt(curr)
            val tried = HashSet<String>()
            for (i in rack.indices) {
                if (used[i] || timeUp() || offsetCapReached()) continue
                val tile = rack[i]
                val symbols = if (tile.isBlank) blankChoices else listOf(tile.symbol)
                for (sym in symbols) {
                    if (!tried.add(if (tile.isBlank) "?$sym" else sym)) continue
                    if (crossInfo != null && sym !in crossInfo.allowed) continue
                    val ring = ringSymbols(axis, lineStart, axisLength, curr, sym) ?: continue
                    val rank = ringWordRank(ring, allowReverse) ?: continue
                    val pts = if (tile.isBlank) 0 else tile.points * bonus.letterMultiplier
                    val crossDelta = if (crossInfo != null) (crossInfo.neighborPointSum + pts) * bonus.wordMultiplier else 0
                    used[i] = true
                    placed.add(TilePlacementInput(curr, tile.id, assignedBlankSymbol = if (tile.isBlank) sym else null))
                    if (trackWordSymbols) wordSymbols.add(sym)
                    // Closed loops are always checked by MatchEngine before they are kept.
                    recordRaw(
                        axis, mainLetterSum + pts, mainWordMult * bonus.wordMultiplier, crossWordTotal + crossDelta,
                        remainingLeaveHint - singleTileLeave[i], axisLength, rank, true
                    )
                    if (trackWordSymbols) wordSymbols.removeAt(wordSymbols.lastIndex)
                    placed.removeAt(placed.lastIndex)
                    used[i] = false
                }
            }
        }

        private fun bidirectionalMultiplier(): Int {
            val n = wordSymbols.size
            if (n < 2) return 1
            var isPalin = true
            var i = 0
            var j = n - 1
            while (i < j) {
                if (wordSymbols[i] != wordSymbols[j]) {
                    isPalin = false
                    break
                }
                i++
                j--
            }
            if (isPalin) {
                if (triplePalindrome) return 3
                if (doubleBidirectional) return 2
                return 1
            }
            if (!doubleBidirectional) return 1
            val rev = buildString(n) {
                for (k in n - 1 downTo 0) append(wordSymbols[k])
            }
            return if (lexicon.isValidWord(rev)) 2 else 1
        }

        private fun recordRaw(
            axis: Axis,
            mainLetterSum: Int,
            mainWordMult: Int,
            crossWordTotal: Int,
            remainingLeaveHint: Double,
            mainLength: Int,
            mainRank: Int,
            isClosedLoop: Boolean
        ) {
            val bingo = if (placed.size >= rackSize) fullRackBonus else 0
            val axisHasOpposite = (axis == Axis.HORIZONTAL && allowReverseH) || (axis == Axis.VERTICAL && allowReverseV)
            val houseMult = if (trackWordSymbols && axisHasOpposite) bidirectionalMultiplier() else 1
            val quickScore = mainLetterSum * mainWordMult * houseMult + crossWordTotal + bingo

            if (trackOnlyBest) {
                offsetAdded++
                if (quickScore > bestScore && !isClosedLoop) {
                    bestScore = quickScore
                    bestUsesAll = placed.size == rack.size
                } else if (isClosedLoop && quickScore > bestScore) {
                    // Closed-loop wrapped word: verify via MatchEngine before updating bestScore
                    val preview = verifyPlacement(placed.sortedWith(compareBy({ it.coord.y }, { it.coord.x })))
                    if (preview != null && preview.second.totalScore > bestScore) {
                        bestScore = preview.second.totalScore
                        bestUsesAll = placed.size == rack.size
                    }
                }
                return
            }

            val sortedPlaced = placed.sortedWith(compareBy({ it.coord.y }, { it.coord.x }))
            val key = buildString(sortedPlaced.size * 8) {
                for (pl in sortedPlaced) {
                    append(pl.coord.x).append(',').append(pl.coord.y).append(':')
                    val t = rackMap[pl.tileId]
                    if (t != null) {
                        if (t.isBlank) append('?').append(pl.assignedBlankSymbol) else append(t.symbol)
                    }
                    append('|')
                }
            }
            if (!seen.add(key)) return

            val quickKey = quickScore + leaveWeightHint * remainingLeaveHint
            rawResults.add(RawCandidate(sortedPlaced, quickScore, quickKey, mainLength, mainRank))
            offsetAdded++
        }

        /**
         * Picks which raw candidates to verify through [MatchEngine.previewPlay]:
         * - Easy/Medium levels (with a score target) get a score-stratified sample across the whole
         *   range from lowest to highest, so their target score isn't skewed by candidate density.
         * - Strong levels get the top moves by estimated equity PLUS top raw-score plays (and top
         *   longest/rarest plays for Wordsmith), so no bingo or high-scoring gem is ever missed.
         */
        private fun selectRawFinalists(
            raw: List<RawCandidate>,
            stratified: Boolean,
            preferWordsmith: Boolean,
            maxFinalists: Int
        ): List<RawCandidate> {
            if (raw.size <= maxFinalists) return raw
            if (stratified) {
                val sorted = raw.sortedBy { it.quickScore }
                val out = ArrayList<RawCandidate>(maxFinalists)
                val step = (sorted.size - 1).toDouble() / (maxFinalists - 1)
                var lastIdx = -1
                for (i in 0 until maxFinalists) {
                    val idx = (i * step).toInt().coerceIn(0, sorted.lastIndex)
                    if (idx != lastIdx) {
                        out.add(sorted[idx])
                        lastIdx = idx
                    }
                }
                return out
            }
            val picked = LinkedHashSet<RawCandidate>(maxFinalists)
            val equityBudget = (maxFinalists * 3) / 4
            for (c in raw.sortedByDescending { it.quickKey }.take(equityBudget)) picked.add(c)
            for (c in raw.sortedByDescending { it.quickScore }.take(maxFinalists - equityBudget)) picked.add(c)
            if (preferWordsmith) {
                for (c in raw.sortedByDescending { it.mainLength * 10 + it.quickScore }.take(40)) picked.add(c)
                for (c in raw.sortedByDescending { it.mainRank }.take(25)) picked.add(c)
            }
            return picked.toList()
        }

        private fun verifyPlacement(sortedPlaced: List<TilePlacementInput>): Pair<TurnAction.PlayWords, MatchEngine.MovePreviewResult.Valid>? {
            var action = TurnAction.PlayWords(sortedPlaced)
            var preview = MatchEngine.previewPlay(state, seatIndex, action, lexicon, rackMap)
            if (preview is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop) {
                // Deterministically select the most familiar valid cyclic rotation
                val bestRotation = preview.validRotations.minByOrNull { lexicon.wordRank(it.word) }
                    ?: preview.validRotations.first()
                action = action.copy(chosenLoopStarts = mapOf(preview.spanKey to bestRotation.rotationStart))
                preview = MatchEngine.previewPlay(state, seatIndex, action, lexicon, rackMap)
            }
            return if (preview is MatchEngine.MovePreviewResult.Valid) action to preview else null
        }

        private fun materialize(raw: RawCandidate): ScoredCandidate? {
            val verified = verifyPlacement(raw.placements) ?: return null
            val (action, preview) = verified
            var maxRank = 0
            if (vocabLimited) {
                for (w in preview.formedWords) {
                    val r = lexicon.wordRank(w.word)
                    if (!known(r, w.coords.size)) return null
                    if (r > maxRank) maxRank = r
                }
            } else {
                for (w in preview.formedWords) {
                    val r = lexicon.wordRank(w.word)
                    if (r > maxRank) maxRank = r
                }
            }
            val usedIds = raw.placements.mapTo(HashSet()) { it.tileId }
            val placedTiles = raw.placements.map { input ->
                val t = rackMap.getValue(input.tileId)
                PlacedTile(input.coord, if (t.isBlank) t.withBlankAssignment(input.assignedBlankSymbol!!) else t, state.turnNumber)
            }
            return ScoredCandidate(
                action = action,
                rawScore = preview.totalScore,
                words = preview.formedWords.map { it.word },
                formedWords = preview.formedWords,
                tilesUsed = raw.placements.size,
                leave = rack.filterNot { it.id in usedIds },
                maxWordRank = maxRank,
                placedTiles = placedTiles
            )
        }

        private fun crossInfo(coord: Coord, axis: Axis): CrossInfo? {
            val cache = if (axis == Axis.HORIZONTAL) crossCacheH else crossCacheV
            if (cache.containsKey(coord)) return cache[coord]
            val crossAxis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
            val computed = computeCrossInfo(coord, crossAxis)
            cache[coord] = computed
            return computed
        }

        private fun computeCrossInfo(coord: Coord, crossAxis: Axis): CrossInfo? {
            val prev = board.topology.step(coord, crossAxis, -1, board.width, board.height)
            val next = board.topology.step(coord, crossAxis, 1, board.width, board.height)
            val hasPrev = prev != null && board.tileAt(prev) != null
            val hasNext = next != null && board.tileAt(next) != null
            if (!hasPrev && !hasNext) return null

            val axisLen = if (crossAxis == Axis.HORIZONTAL) board.width else board.height
            val crossWraps = if (crossAxis == Axis.HORIZONTAL) board.topology.wrapHorizontal else board.topology.wrapVertical
            val prefix = ArrayList<String>()
            var neighborSum = 0
            var p = prev
            var steps = 0
            while (p != null && p != coord && board.tileAt(p) != null && steps < axisLen - 1) {
                val t = board.tileAt(p)!!.tile
                prefix.add(0, t.effectiveSymbol)
                neighborSum += t.points
                p = board.topology.step(p, crossAxis, -1, board.width, board.height)
                steps++
            }
            val suffix = ArrayList<String>()
            var n = next
            steps = 0
            while (n != null && n != coord && board.tileAt(n) != null && steps < axisLen - 1) {
                val t = board.tileAt(n)!!.tile
                suffix.add(t.effectiveSymbol)
                neighborSum += t.points
                n = board.topology.step(n, crossAxis, 1, board.width, board.height)
                steps++
            }

            val allowReverseCross = if (crossAxis == Axis.HORIZONTAL) allowReverseH else allowReverseV
            if (crossWraps && prefix.size == axisLen - 1) {
                // Every other square of the wrapped cross line is filled, so the prefix walk went all
                // the way round (and the suffix walk saw the same tiles again). The cross word is a
                // ring: count each tile once, and accept a symbol if any rotation is a word.
                val ringNeighborSum = neighborSum / 2
                val ringAllowed = HashSet<String>()
                for (sym in ringCandidateSymbols) {
                    if (ringWordRank(prefix + sym, allowReverseCross) != null) ringAllowed.add(sym)
                }
                return CrossInfo(ringAllowed, ringNeighborSum, true)
            }
            val crossLength = prefix.size + 1 + suffix.size
            val isClosedLoopRisk = crossWraps && crossLength >= axisLen
            val allowed = HashSet<String>()

            // Forward cross-word: prefix + sym + suffix
            var fwdNode: TrieNode? = lexicon.root
            for (sym in prefix) {
                fwdNode = fwdNode?.children?.get(sym)
                if (fwdNode == null) break
            }
            if (fwdNode != null) {
                for ((sym, child) in fwdNode.children) {
                    var tail: TrieNode? = child
                    for (s in suffix) {
                        tail = tail?.children?.get(s)
                        if (tail == null) break
                    }
                    if (tail != null && tail.isTerminal && known(tail.frequencyRank, crossLength)) {
                        allowed.add(sym)
                    }
                }
            }

            // Reverse cross-word: suffix.reversed() + sym + prefix.reversed()
            if (allowReverseCross) {
                var revNode: TrieNode? = lexicon.root
                for (i in suffix.lastIndex downTo 0) {
                    revNode = revNode?.children?.get(suffix[i])
                    if (revNode == null) break
                }
                if (revNode != null) {
                    for ((sym, child) in revNode.children) {
                        if (sym in allowed) continue
                        var tail: TrieNode? = child
                        for (i in prefix.lastIndex downTo 0) {
                            tail = tail?.children?.get(prefix[i])
                            if (tail == null) break
                        }
                        if (tail != null && tail.isTerminal && known(tail.frequencyRank, crossLength)) {
                            allowed.add(sym)
                        }
                    }
                }
            }

            return CrossInfo(allowed, neighborSum, isClosedLoopRisk)
        }

        private fun anchorBonusPotential(coord: Coord): Int {
            if (state.ruleset.mysteryBonusSquares) return 1
            var score = bonusPotential(board.bonusAt(coord), 30, 18, 12, 6, 1)
            for (n in BoardGeometry.orthogonalNeighbors(board, coord)) {
                if (board.tileAt(n) == null) score += bonusPotential(board.bonusAt(n), 10, 6, 4, 2, 0)
            }
            return score
        }

        private fun bonusPotential(type: BonusSquareType, tw: Int, dw: Int, tl: Int, dl: Int, none: Int): Int = when (type) {
            BonusSquareType.TRIPLE_WORD -> tw
            BonusSquareType.DOUBLE_WORD -> dw
            BonusSquareType.QUADRUPLE_LETTER -> (tl * 3) / 2
            BonusSquareType.TRIPLE_LETTER -> tl
            BonusSquareType.DOUBLE_LETTER -> dl
            BonusSquareType.NONE, BonusSquareType.BLOCKED -> none
        }

        companion object {
            /** Most empty squares a ring completion fills in one move (keeps the search small). */
            private const val MAX_RING_FILL = 3
            private val AXES_HV = arrayOf(Axis.HORIZONTAL, Axis.VERTICAL)
            private val AXES_VH = arrayOf(Axis.VERTICAL, Axis.HORIZONTAL)
        }
    }
}
