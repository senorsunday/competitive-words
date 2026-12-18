package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Pure-Kotlin Duplicate Mode engine (zero-luck tournament variant).
 * Both Human and AI receive the exact same rack on the exact same shared board every round.
 * Each side scores their own play independently, while the higher-scoring move is committed
 * to the shared board before drawing identical replacement tiles for the next round.
 */
object DuplicateMatchEngine {

    data class RoundOutcome(
        val roundNumber: Int,
        val humanWords: List<String>,
        val humanScore: Int,
        val aiWords: List<String>,
        val aiScore: Int,
        val masterWinner: String // "HUMAN", "AI", or "TIE"
    )

    data class DuplicateStatsSummary(
        val matchesCompleted: Int = 0,
        val bestEfficiencyPercent: Int = 0,
        val bestHumanScore: Int = 0,
        val totalRoundsPlayed: Int = 0
    ) {
        fun recordFinishedSession(session: DuplicateSession): DuplicateStatsSummary = copy(
            matchesCompleted = matchesCompleted + 1,
            bestEfficiencyPercent = maxOf(bestEfficiencyPercent, session.efficiencyPercent),
            bestHumanScore = maxOf(bestHumanScore, session.humanTotalScore),
            totalRoundsPlayed = totalRoundsPlayed + session.history.size
        )
    }

    data class DuplicateSession(
        val sessionId: String,
        val ruleset: Ruleset,
        val aiTier: Int,
        val board: Board,
        val sharedRack: List<Tile>,
        val remainingBag: List<Tile>,
        val humanTotalScore: Int = 0,
        val aiTotalScore: Int = 0,
        val roundNumber: Int = 1,
        val consecutiveNoPlayRounds: Int = 0,
        val history: List<RoundOutcome> = emptyList(),
        val turnHistory: List<TurnRecord> = emptyList(),
        val isFinished: Boolean = false,
        val isSandboxBranch: Boolean = false
    ) {
        val efficiencyPercent: Int
            get() = if (aiTotalScore <= 0) 100 else ((humanTotalScore * 100.0) / aiTotalScore).toInt().coerceIn(0, 999)
    }

    /**
     * Constructs standalone Duplicate Mode's dedicated balanced 15×15 ruleset so Duplicate personal
     * bests and efficiency stats are always measured on a fair, isolated ruleset (carrying over
     * only the player's language/dictionary selection).
     */
    fun buildBalancedRuleset(
        languageCodes: List<String> = listOf("en"),
        lexiconRefs: List<LexiconRef> = emptyList(),
        splitDigraphsInMixedLanguage: Boolean = true
    ): Ruleset = Ruleset(
        id = "duplicate-15x15",
        name = "Duplicate 15×15",
        boardWidth = 15,
        boardHeight = 15,
        topology = BoardTopology(),
        bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC),
        languageCodes = languageCodes.ifEmpty { listOf("en") },
        lexiconRefs = lexiconRefs,
        splitDigraphsInMixedLanguage = splitDigraphsInMixedLanguage,
        autoScaleTileBag = true,
        targetTileBagSize = null,
        customTileDistribution = null,
        rackSize = 7,
        fullRackBonus = 50,
        minBagSizeForSwap = 7,
        scorelessTurnsMultiplier = 2,
        matchClock = MatchClockConfig(mode = MatchClockMode.NONE),
        wordOverrides = WordOverrideList(id = "default", name = "Default"),
        overrideLock = false,
        freePlayHonorRules = false,
        challengePolicy = ChallengePolicy.NONE,
        allowReverseHorizontal = false,
        allowReverseVertical = false,
        doubleBidirectionalWords = false,
        triplePalindromeWords = false,
        allowStealBlank = false,
        mysteryBonusSquares = false,
        handicapBlankDeficit = 0,
        shiftyIntervalTurns = 0,
        shiftyLineShiftsEnabled = true,
        shiftyRingRotationEnabled = false,
        shiftyRingCenterOnly = false
    )

    fun startSession(
        sessionId: String,
        ruleset: Ruleset,
        aiTier: Int = 6,
        rng: Random = Random.Default
    ): DuplicateSession {
        val cleanRuleset = buildBalancedRuleset(
            languageCodes = ruleset.languageCodes,
            lexiconRefs = ruleset.lexiconRefs,
            splitDigraphsInMixedLanguage = ruleset.splitDigraphsInMixedLanguage
        )
        val dist = LanguageRegistry.resolveTileDistribution(cleanRuleset)
        val bag = dist.expandToBagTiles().shuffled(rng)
        val initialRack = bag.take(cleanRuleset.rackSize)
        val restBag = bag.drop(cleanRuleset.rackSize)
        return DuplicateSession(
            sessionId = sessionId,
            ruleset = cleanRuleset,
            aiTier = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL),
            board = MatchEngine.createBoard(cleanRuleset),
            sharedRack = initialRack,
            remainingBag = restBag
        )
    }

    /**
     * Starts a Duplicate Mode session from an existing mid-game [initialBoard] (e.g. branched
     * from Game Review). Subtracts tiles already on [initialBoard] from the ruleset's tile bag,
     * guarantees non-colliding tile IDs, and deals the first shared rack. Returns `null` if no
     * tiles remain to deal.
     */
    fun startSessionFromBoard(
        sessionId: String,
        ruleset: Ruleset,
        initialBoard: Board,
        aiTier: Int = 6,
        initialTurnHistory: List<TurnRecord> = emptyList(),
        startingRoundNumber: Int = 1,
        rng: Random = Random.Default
    ): DuplicateSession? {
        val cleanRuleset = ruleset.copy(
            boardWidth = initialBoard.width,
            boardHeight = initialBoard.height,
            topology = initialBoard.topology,
            matchClock = MatchClockConfig(mode = MatchClockMode.NONE),
            freePlayHonorRules = false,
            challengePolicy = ChallengePolicy.NONE,
            handicapBlankDeficit = 0,
            shiftyIntervalTurns = 0,
            allowStealBlank = false
        )
        val fullBag = LanguageRegistry.resolveTileDistribution(cleanRuleset)
            .expandToBagTiles()
            .toMutableList()
        var nextFreshId = (fullBag.maxOfOrNull { it.id } ?: 1000) + 1000
        for (placed in initialBoard.placedTiles.values) {
            val idx = if (placed.tile.isBlank) {
                fullBag.indexOfFirst { it.isBlank }
            } else {
                fullBag.indexOfFirst { !it.isBlank && it.symbol.equals(placed.tile.symbol, ignoreCase = true) }
            }
            if (idx >= 0) fullBag.removeAt(idx)
        }
        val usedBoardIds = initialBoard.placedTiles.values.map { it.tile.id }.toSet()
        val cleanPool = fullBag.map { tile ->
            if (tile.id in usedBoardIds) tile.copy(id = nextFreshId++) else tile
        }.shuffled(rng)
        val initialRack = cleanPool.take(cleanRuleset.rackSize)
        if (initialRack.isEmpty()) return null
        val restBag = cleanPool.drop(initialRack.size)
        val maxExistingTurn = initialBoard.placedTiles.values.maxOfOrNull { it.placedOnTurn } ?: 0
        val effectiveRound = maxOf(startingRoundNumber, maxExistingTurn + 1).coerceAtLeast(1)
        return DuplicateSession(
            sessionId = sessionId,
            ruleset = cleanRuleset,
            aiTier = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL),
            board = initialBoard,
            sharedRack = initialRack,
            remainingBag = restBag,
            roundNumber = effectiveRound,
            turnHistory = initialTurnHistory,
            isSandboxBranch = true
        )
    }

    /**
     * Wraps a [DuplicateSession] into a synthetic [MatchState] so [MatchEngine.previewPlay]
     * and [AiPlayerEngine.decide] can evaluate the exact same shared rack and board.
     */
    fun asSyntheticMatchState(session: DuplicateSession): MatchState {
        val seats = listOf(
            PlayerSeat(0, "dup-human", "You", PlayerKind.HUMAN),
            PlayerSeat(1, "dup-ai", "AI", PlayerKind.AI, aiTier = session.aiTier)
        )
        return MatchState(
            matchId = session.sessionId,
            ruleset = session.ruleset,
            board = session.board,
            seats = seats,
            scores = mapOf(0 to session.humanTotalScore, 1 to session.aiTotalScore),
            racks = mapOf(0 to session.sharedRack, 1 to session.sharedRack),
            rackCounts = mapOf(0 to session.sharedRack.size, 1 to session.sharedRack.size),
            remainingBagCount = session.remainingBag.size,
            activeSeatIndex = 0,
            turnNumber = session.roundNumber,
            consecutiveScorelessTurns = session.consecutiveNoPlayRounds,
            status = if (session.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS,
            turnHistory = session.turnHistory
        )
    }

    fun previewHumanPlay(
        session: DuplicateSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        maskMysteryBonuses: Boolean = true
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid(
                reason = "Duplicate match is already finished",
                code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS
            )
        }
        val synthetic = asSyntheticMatchState(session)
        val previewState = if (maskMysteryBonuses && session.ruleset.mysteryBonusSquares) {
            synthetic.copy(board = AiPlayerEngine.maskUnrevealedMysteryBonuses(synthetic.board))
        } else {
            synthetic
        }
        return withResolvedLoops(previewState, TurnAction.PlayWords(placements), lexicon).second
    }

    /**
     * Duplicate has no rotation picker, so a wrapped word with several valid readings is resolved
     * the same way the AI does it: the most familiar reading, then the lowest start. Preview and
     * resolution both call this, so the scored play is the one the player was shown.
     */
    internal fun withResolvedLoops(
        state: MatchState,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): Pair<TurnAction.PlayWords, MatchEngine.MovePreviewResult> {
        var current = action
        var preview = MatchEngine.previewPlay(state, 0, current, lexicon)
        repeat(MAX_LOOP_RESOLUTIONS) {
            val ambiguous = preview as? MatchEngine.MovePreviewResult.AmbiguousCyclicLoop ?: return current to preview
            if (current.chosenLoopStarts.containsKey(ambiguous.spanKey)) return current to preview
            val pick = ambiguous.validRotations
                .sortedWith(compareBy({ lexicon.wordRank(it.word) }, { it.rotationStart }))
                .firstOrNull() ?: return current to preview
            current = current.copy(chosenLoopStarts = current.chosenLoopStarts + (ambiguous.spanKey to pick.rotationStart))
            preview = MatchEngine.previewPlay(state, 0, current, lexicon)
        }
        return current to preview
    }

    private const val MAX_LOOP_RESOLUTIONS = 4

    /**
     * Resolves a full Duplicate round: validates human action (PlayWords or Pass), computes AI's
     * play on the identical rack & pre-move board, awards each player their own score, commits
     * the higher-scoring move onto the shared board, and replenishes the shared rack.
     */
    fun resolveRound(
        session: DuplicateSession,
        humanAction: TurnAction,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default
    ): Pair<DuplicateSession, RoundOutcome> {
        require(!session.isFinished) { "Duplicate session is already finished" }
        val syntheticHuman = asSyntheticMatchState(session)
        val resolvedHuman = (humanAction as? TurnAction.PlayWords)?.let { withResolvedLoops(syntheticHuman, it, lexicon) }
        val humanPlay: TurnAction.PlayWords? = resolvedHuman?.first
        val humanPreview = resolvedHuman?.second
        val humanValid = humanPreview as? MatchEngine.MovePreviewResult.Valid
        val humanScore = humanValid?.totalScore ?: 0
        val humanWords = humanValid?.formedWords?.map { it.word } ?: emptyList()

        // Evaluate AI on the exact same pre-move board & identical rack
        val syntheticAi = syntheticHuman.copy(activeSeatIndex = 1)
        val activeSymbols = LanguageRegistry.resolveTileDistribution(session.ruleset).nonBlankSymbols
        val aiDecision = AiPlayerEngine.decide(
            state = syntheticAi,
            seatIndex = 1,
            lexicon = lexicon,
            tier = session.aiTier,
            activeSymbols = activeSymbols,
            budgetMs = 900L,
            rng = rng,
            context = AiPlayerEngine.AiTurnContext(
                simultaneousDuplicate = true,
                avoidPassOrSwapWhenPlayable = true
            )
        )
        val aiAction = aiDecision.action
        val aiPlay = aiAction as? TurnAction.PlayWords
        val aiValid = aiPlay?.let { play ->
            MatchEngine.previewPlay(syntheticAi, 1, play, lexicon) as? MatchEngine.MovePreviewResult.Valid
        }
        val aiScore = aiValid?.totalScore ?: 0
        val aiWords = aiValid?.formedWords?.map { it.word } ?: emptyList()

        // Choose winning move to place on the shared master board (human wins ties)
        val useHumanOnMaster = when {
            humanValid != null && aiValid == null -> true
            humanValid == null && aiValid != null -> false
            humanValid != null && aiValid != null -> humanScore >= aiScore
            else -> false
        }
        val masterWinner = when {
            humanScore > aiScore -> "HUMAN"
            aiScore > humanScore -> "AI"
            else -> "TIE"
        }

        val chosenPlay: TurnAction.PlayWords? = when {
            useHumanOnMaster && humanPlay != null -> humanPlay
            !useHumanOnMaster && aiValid != null -> aiPlay
            else -> null
        }
        val chosenValid: MatchEngine.MovePreviewResult.Valid? = when {
            useHumanOnMaster -> humanValid
            else -> aiValid
        }

        val outcome = RoundOutcome(
            roundNumber = session.roundNumber,
            humanWords = humanWords,
            humanScore = humanScore,
            aiWords = aiWords,
            aiScore = aiScore,
            masterWinner = masterWinner
        )

        if (chosenPlay == null) {
            val nextNoPlay = session.consecutiveNoPlayRounds + 1
            val finished = nextNoPlay >= 2 || session.remainingBag.isEmpty()
            // On a double-pass with tiles left in bag, refresh the shared rack from bag
            val (nextRack, nextBag) = if (!finished && session.remainingBag.isNotEmpty()) {
                val combined = (session.remainingBag + session.sharedRack).shuffled(rng)
                combined.take(session.ruleset.rackSize) to combined.drop(session.ruleset.rackSize)
            } else {
                session.sharedRack to session.remainingBag
            }
            return session.copy(
                sharedRack = nextRack,
                remainingBag = nextBag,
                roundNumber = session.roundNumber + 1,
                consecutiveNoPlayRounds = nextNoPlay,
                history = session.history + outcome,
                isFinished = finished
            ) to outcome
        }

        // Apply chosenPlay (including any blank exchanges defensively) to the shared board
        val (boardBeforePlay, effectiveRack) = if (chosenPlay.blankExchanges.isNotEmpty()) {
            MatchEngine.applyBlankExchanges(session.board, session.sharedRack, chosenPlay.blankExchanges)
                ?: (session.board to session.sharedRack)
        } else {
            session.board to session.sharedRack
        }
        val rackById = effectiveRack.associateBy { it.id }
        val placedTiles = chosenPlay.placements.map { inp ->
            val orig = rackById.getValue(inp.tileId)
            val placedTile = if (orig.isBlank) orig.copy(assignedBlankSymbol = inp.assignedBlankSymbol) else orig
            PlacedTile(inp.coord, placedTile, placedOnTurn = session.roundNumber)
        }
        val usedIds = chosenPlay.placements.map { it.tileId }.toSet()
        val keptRack = effectiveRack.filterNot { it.id in usedIds }
        val drawCount = minOf(session.ruleset.rackSize - keptRack.size, session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        val nextRack = keptRack + drawn
        val nextBoard = boardBeforePlay.withPlacements(placedTiles)
        val finished = nextRack.isEmpty()

        val masterTurnRecord = TurnRecord(
            turnNumber = session.roundNumber,
            seatIndex = if (useHumanOnMaster) 0 else 1,
            playerId = if (useHumanOnMaster) "dup-human" else "dup-ai",
            action = chosenPlay,
            formedWords = chosenValid?.formedWords.orEmpty(),
            scoreDelta = chosenValid?.totalScore ?: 0,
            timestampEpochMs = CorePlatform.currentTimeMillis()
        )
        return session.copy(
            board = nextBoard,
            sharedRack = nextRack,
            remainingBag = nextBag,
            humanTotalScore = session.humanTotalScore + humanScore,
            aiTotalScore = session.aiTotalScore + aiScore,
            roundNumber = session.roundNumber + 1,
            consecutiveNoPlayRounds = 0,
            history = session.history + outcome,
            turnHistory = session.turnHistory + masterTurnRecord,
            isFinished = finished
        ) to outcome
    }
}
