package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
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
        val isFinished: Boolean = false
    ) {
        val efficiencyPercent: Int
            get() = if (aiTotalScore <= 0) 100 else ((humanTotalScore * 100.0) / aiTotalScore).toInt().coerceIn(0, 999)
    }

    fun startSession(
        sessionId: String,
        ruleset: Ruleset,
        aiTier: Int = 6,
        rng: Random = Random.Default
    ): DuplicateSession {
        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val bag = dist.expandToBagTiles().shuffled(rng)
        val initialRack = bag.take(ruleset.rackSize)
        val restBag = bag.drop(ruleset.rackSize)
        return DuplicateSession(
            sessionId = sessionId,
            ruleset = ruleset,
            aiTier = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL),
            board = MatchEngine.createBoard(ruleset),
            sharedRack = initialRack,
            remainingBag = restBag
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
            status = if (session.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS
        )
    }

    fun previewHumanPlay(
        session: DuplicateSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid(
                reason = "Duplicate match is already finished",
                code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS
            )
        }
        val synthetic = asSyntheticMatchState(session)
        return MatchEngine.previewPlay(synthetic, 0, TurnAction.PlayWords(placements), lexicon)
    }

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
        val humanPreview = when (humanAction) {
            is TurnAction.PlayWords -> MatchEngine.previewPlay(syntheticHuman, 0, humanAction, lexicon)
            else -> null
        }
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
        val aiValid = (aiAction as? TurnAction.PlayWords)?.let { play ->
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
            useHumanOnMaster && humanAction is TurnAction.PlayWords -> humanAction
            !useHumanOnMaster && aiValid != null -> aiAction
            else -> null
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

        // Apply chosenPlay to the shared board
        val rackById = session.sharedRack.associateBy { it.id }
        val placedTiles = chosenPlay.placements.map { inp ->
            val orig = rackById.getValue(inp.tileId)
            val placedTile = if (orig.isBlank) orig.copy(assignedBlankSymbol = inp.assignedBlankSymbol) else orig
            PlacedTile(inp.coord, placedTile, placedOnTurn = session.roundNumber)
        }
        val usedIds = chosenPlay.placements.map { it.tileId }.toSet()
        val keptRack = session.sharedRack.filterNot { it.id in usedIds }
        val drawCount = minOf(session.ruleset.rackSize - keptRack.size, session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        val nextRack = keptRack + drawn
        val nextBoard = session.board.withPlacements(placedTiles)
        val finished = nextRack.isEmpty()

        return session.copy(
            board = nextBoard,
            sharedRack = nextRack,
            remainingBag = nextBag,
            humanTotalScore = session.humanTotalScore + humanScore,
            aiTotalScore = session.aiTotalScore + aiScore,
            roundNumber = session.roundNumber + 1,
            consecutiveNoPlayRounds = 0,
            history = session.history + outcome,
            isFinished = finished
        ) to outcome
    }
}
