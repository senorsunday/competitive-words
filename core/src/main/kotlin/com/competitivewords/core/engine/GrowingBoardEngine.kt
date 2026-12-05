package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Pure-Kotlin **Growing Board** game mode engine.
 *
 * Starts on a compact 7x7 board with a small tile bag. Crossing fixed point thresholds expands
 * the playable boundary outward by +1 ring on all four sides (7x7 -> 9x9 -> 11x11 -> ... -> 21x21)
 * while injecting a balanced batch of fresh tiles into the shared tile bag.
 *
 * Supports three variants:
 * - [GrowingBoardMode.SOLO]: Single player climbing through all stages on one board.
 * - [GrowingBoardMode.COOPERATIVE]: 2-4 players sharing one board, one tile bag, and a combined
 *   team score, with an optional [GrowingBoardSession.showAllRacks] toggle.
 * - [GrowingBoardMode.COMPETITIVE]: 2-4 players competing on **one shared board**, where each
 *   player's playable boundary expands individually based on their own score thresholds.
 *
 * No hints or coaching are provided in Growing Board mode. The game ends automatically when no
 * legal moves remain.
 */
object GrowingBoardEngine {

    enum class GrowingBoardMode {
        SOLO,
        COOPERATIVE,
        COMPETITIVE
    }

    data class ExpansionStage(
        val stageIndex: Int,
        val boardSize: Int,
        val scoreThreshold: Int,
        val bagTilesAdded: Int
    )

    data class ExpansionEvent(
        val seatIndex: Int,
        val boardSlotKey: Int,
        val fromSize: Int,
        val toSize: Int,
        val tilesAdded: Int,
        val stageIndex: Int
    )

    data class BoardSlotState(
        val board: Board,
        val stageIndex: Int,
        val tileBag: List<Tile>,
        val nextTileId: Int,
        val turnHistory: List<TurnRecord> = emptyList(),
        val consecutiveSwaps: Int = 0,
        val isFinished: Boolean = false
    ) {
        val currentStage: ExpansionStage get() = STAGES[stageIndex.coerceIn(0, STAGES.lastIndex)]
        val nextStage: ExpansionStage? get() = STAGES.getOrNull(stageIndex + 1)
    }

    data class GrowingBoardSession(
        val sessionId: String,
        val mode: GrowingBoardMode,
        val ruleset: Ruleset,
        val seats: List<PlayerSeat>,
        val showAllRacks: Boolean,
        val racks: Map<Int, List<Tile>>,
        val scores: Map<Int, Int>,
        val activeSeatIndex: Int,
        val turnNumber: Int,
        val slots: Map<Int, BoardSlotState>,
        val playerStages: Map<Int, Int> = seats.associate { it.seatIndex to 0 },
        val lastExpansionEvent: ExpansionEvent? = null,
        val activePlayerHasWordPlay: Boolean = true,
        val isFinished: Boolean = false
    ) {
        /** Combined team score in COOPERATIVE mode, or individual seat score otherwise. */
        fun effectiveScoreForSeat(seatIndex: Int): Int = when (mode) {
            GrowingBoardMode.COOPERATIVE -> scores.values.sum()
            else -> scores[seatIndex] ?: 0
        }

        fun effectiveScoreForSlot(slotKey: Int): Int = effectiveScoreForSeat(slotKey)

        fun slotKeyForSeat(seatIndex: Int): Int = SHARED_SLOT_KEY

        fun sharedSlot(): BoardSlotState = slots.getValue(SHARED_SLOT_KEY)

        fun activeSlot(): BoardSlotState = sharedSlot()

        fun stageIndexForSeat(seatIndex: Int): Int = when (mode) {
            GrowingBoardMode.COMPETITIVE -> (playerStages[seatIndex] ?: 0).coerceIn(0, STAGES.lastIndex)
            GrowingBoardMode.SOLO, GrowingBoardMode.COOPERATIVE -> sharedSlot().stageIndex.coerceIn(0, STAGES.lastIndex)
        }

        fun currentStageForSeat(seatIndex: Int): ExpansionStage = STAGES[stageIndexForSeat(seatIndex)]

        fun nextStageForSeat(seatIndex: Int): ExpansionStage? = STAGES.getOrNull(stageIndexForSeat(seatIndex) + 1)

        fun unlockedSizeForSeat(seatIndex: Int): Int = currentStageForSeat(seatIndex).boardSize

        fun activeRack(): List<Tile> = racks[activeSeatIndex].orEmpty()

        fun teamScore(): Int = scores.values.sum()

        fun maxBoardSizeReached(): Int = sharedSlot().board.width
    }

    const val SHARED_SLOT_KEY: Int = 0
    const val MAX_CONSECUTIVE_SWAPS: Int = 2

    /**
     * Fixed, play-tested balanced expansion curve from 7x7 up to 21x21 (8 stages).
     * Cumulative tile-to-square density stays right around ~57-60% at every stage,
     * giving tight tactical openings early and dramatic high-scoring mid/late-game expansions.
     */
    val STAGES: List<ExpansionStage> = listOf(
        ExpansionStage(stageIndex = 0, boardSize = 7, scoreThreshold = 0, bagTilesAdded = 28),
        ExpansionStage(stageIndex = 1, boardSize = 9, scoreThreshold = 45, bagTilesAdded = 20),
        ExpansionStage(stageIndex = 2, boardSize = 11, scoreThreshold = 110, bagTilesAdded = 24),
        ExpansionStage(stageIndex = 3, boardSize = 13, scoreThreshold = 195, bagTilesAdded = 28),
        ExpansionStage(stageIndex = 4, boardSize = 15, scoreThreshold = 300, bagTilesAdded = 32),
        ExpansionStage(stageIndex = 5, boardSize = 17, scoreThreshold = 430, bagTilesAdded = 36),
        ExpansionStage(stageIndex = 6, boardSize = 19, scoreThreshold = 585, bagTilesAdded = 40),
        ExpansionStage(stageIndex = 7, boardSize = 21, scoreThreshold = 765, bagTilesAdded = 44)
    )

    /**
     * Returns whether [coord] lies inside a centered [unlockedSize] x [unlockedSize] boundary
     * on a shared board of size [boardSize] x [boardSize].
     */
    fun isCoordInSeatBoundary(boardSize: Int, unlockedSize: Int, coord: Coord): Boolean {
        if (unlockedSize >= boardSize) {
            return coord.x in 0 until boardSize && coord.y in 0 until boardSize
        }
        val margin = ((boardSize - unlockedSize) / 2).coerceAtLeast(0)
        return coord.x in margin until (boardSize - margin) &&
            coord.y in margin until (boardSize - margin)
    }

    /**
     * Returns a view of the shared board masked to [seatIndex]'s personal unlocked boundary.
     * Any unoccupied square outside [seatIndex]'s boundary is marked [BonusSquareType.BLOCKED]
     * so placement validation, AI search, and board rendering automatically enforce individual
     * boundaries while preserving existing tiles placed by higher-stage players on the shared board.
     */
    fun boardMaskedForSeat(session: GrowingBoardSession, seatIndex: Int): Board {
        val sharedBoard = session.sharedSlot().board
        if (session.mode != GrowingBoardMode.COMPETITIVE) return sharedBoard
        val unlockedSize = session.unlockedSizeForSeat(seatIndex)
        if (unlockedSize >= sharedBoard.width) return sharedBoard

        val maskedBonuses = LinkedHashMap<Coord, BonusSquareType>(sharedBoard.width * sharedBoard.height)
        maskedBonuses.putAll(sharedBoard.bonusSquares)
        for (y in 0 until sharedBoard.height) {
            for (x in 0 until sharedBoard.width) {
                val c = Coord(x, y)
                if (!isCoordInSeatBoundary(sharedBoard.width, unlockedSize, c) && !sharedBoard.placedTiles.containsKey(c)) {
                    maskedBonuses[c] = BonusSquareType.BLOCKED
                }
            }
        }
        return sharedBoard.copy(bonusSquares = maskedBonuses)
    }

    fun startSession(
        sessionId: String,
        mode: GrowingBoardMode,
        baseRuleset: Ruleset,
        seats: List<PlayerSeat>,
        showAllRacks: Boolean = false,
        lexicon: CompositeLexicon? = null,
        rng: Random = Random.Default
    ): GrowingBoardSession {
        require(seats.isNotEmpty()) { "Growing Board requires at least 1 seat" }
        val effectiveSeats = when (mode) {
            GrowingBoardMode.SOLO -> listOf(seats.first().copy(seatIndex = 0))
            GrowingBoardMode.COOPERATIVE, GrowingBoardMode.COMPETITIVE -> {
                require(seats.size in 2..4) { "$mode requires 2 to 4 players" }
                seats.mapIndexed { idx, s -> s.copy(seatIndex = idx) }
            }
        }

        val initialStage = STAGES.first()
        val cleanRuleset = baseRuleset.copy(
            id = "growing_board_${mode.name.lowercase()}",
            boardWidth = initialStage.boardSize,
            boardHeight = initialStage.boardSize,
            topology = BoardTopology(),
            autoScaleTileBag = false,
            targetTileBagSize = null,
            allowStealBlank = false,
            minBagSizeForSwap = 1,
            matchClock = MatchClockConfig(mode = MatchClockMode.NONE)
        )

        val baseDist = LanguageRegistry.mergeLanguages(
            languageCodes = cleanRuleset.languageCodes,
            splitDigraphs = cleanRuleset.splitDigraphsInMixedLanguage && cleanRuleset.languageCodes.size > 1
        )

        // All three modes share one board and one tile bag; add +rackSize per additional player so
        // every player starts with a full rack plus a healthy 21-tile spare bag.
        val initialTileCount = initialStage.bagTilesAdded + (effectiveSeats.size - 1) * cleanRuleset.rackSize
        val (allTiles, nextId) = generateTileBatch(baseDist, initialTileCount, startTileId = 1, rng = rng)
        var bag = allTiles
        val racks = LinkedHashMap<Int, List<Tile>>()
        for (seat in effectiveSeats) {
            val drawn = bag.take(cleanRuleset.rackSize)
            bag = bag.drop(cleanRuleset.rackSize)
            racks[seat.seatIndex] = drawn
        }
        val slots = mapOf(
            SHARED_SLOT_KEY to BoardSlotState(
                board = createInitialSevenBySevenBoard(),
                stageIndex = 0,
                tileBag = bag,
                nextTileId = nextId
            )
        )

        val initialSession = GrowingBoardSession(
            sessionId = sessionId,
            mode = mode,
            ruleset = cleanRuleset,
            seats = effectiveSeats,
            showAllRacks = mode == GrowingBoardMode.COOPERATIVE && showAllRacks,
            racks = racks,
            scores = effectiveSeats.associate { it.seatIndex to 0 },
            activeSeatIndex = 0,
            turnNumber = 1,
            slots = slots,
            playerStages = effectiveSeats.associate { it.seatIndex to 0 }
        )
        return if (lexicon != null) {
            refreshLegalMoveState(initialSession, lexicon)
        } else {
            initialSession
        }
    }

    fun toggleShowAllRacks(session: GrowingBoardSession): GrowingBoardSession {
        if (session.mode != GrowingBoardMode.COOPERATIVE) return session
        return session.copy(showAllRacks = !session.showAllRacks)
    }

    fun asSyntheticMatchState(session: GrowingBoardSession, seatIndex: Int): MatchState {
        val slot = session.sharedSlot()
        val maskedBoard = boardMaskedForSeat(session, seatIndex)
        val boardRuleset = session.ruleset.copy(
            boardWidth = maskedBoard.width,
            boardHeight = maskedBoard.height
        )
        return MatchState(
            matchId = session.sessionId,
            ruleset = boardRuleset,
            board = maskedBoard,
            seats = session.seats,
            scores = session.scores,
            racks = session.racks,
            rackCounts = session.racks.mapValues { it.value.size },
            remainingBagCount = slot.tileBag.size,
            activeSeatIndex = seatIndex,
            turnNumber = session.turnNumber,
            consecutiveScorelessTurns = slot.consecutiveSwaps,
            status = if (session.isFinished || slot.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS
        )
    }

    fun previewPlay(
        session: GrowingBoardSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid(
                reason = "Growing Board game is finished",
                code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS
            )
        }
        if (seatIndex != session.activeSeatIndex) {
            return MatchEngine.MovePreviewResult.Invalid(
                reason = "It is not seat $seatIndex's turn",
                code = MatchEngine.InvalidMoveCode.NOT_YOUR_TURN
            )
        }
        val synthetic = asSyntheticMatchState(session, seatIndex)
        return MatchEngine.previewPlay(synthetic, seatIndex, TurnAction.PlayWords(placements), lexicon)
    }

    fun applyPlay(
        session: GrowingBoardSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default
    ): Pair<GrowingBoardSession, TurnRecord>? {
        val preview = previewPlay(session, seatIndex, placements, lexicon) as? MatchEngine.MovePreviewResult.Valid
            ?: return null

        var slot = session.sharedSlot()
        val rack = session.racks[seatIndex].orEmpty()
        val rackById = rack.associateBy { it.id }

        val updatedTiles = slot.board.placedTiles.toMutableMap()
        val usedIds = HashSet<Int>()
        for (p in placements) {
            val tile = rackById[p.tileId] ?: return null
            val effectiveTile = if (tile.isBlank) tile.copy(assignedBlankSymbol = p.assignedBlankSymbol) else tile
            updatedTiles[p.coord] = PlacedTile(
                coord = p.coord,
                tile = effectiveTile,
                placedOnTurn = session.turnNumber
            )
            usedIds += p.tileId
        }

        val actorId = session.seats.getOrNull(seatIndex)?.playerId ?: "seat-$seatIndex"
        val record = TurnRecord(
            turnNumber = session.turnNumber,
            seatIndex = seatIndex,
            playerId = actorId,
            action = TurnAction.PlayWords(placements),
            formedWords = preview.formedWords,
            scoreDelta = preview.totalScore,
            timestampEpochMs = System.currentTimeMillis()
        )

        slot = slot.copy(
            board = slot.board.copy(placedTiles = updatedTiles),
            turnHistory = slot.turnHistory + record,
            consecutiveSwaps = 0
        )

        val updatedScores = session.scores + (seatIndex to ((session.scores[seatIndex] ?: 0) + preview.totalScore))
        val effectiveScore = when (session.mode) {
            GrowingBoardMode.COOPERATIVE -> updatedScores.values.sum()
            else -> updatedScores[seatIndex] ?: 0
        }

        val baseDist = LanguageRegistry.mergeLanguages(
            languageCodes = session.ruleset.languageCodes,
            splitDigraphs = session.ruleset.splitDigraphsInMixedLanguage && session.ruleset.languageCodes.size > 1
        )

        var updatedPlayerStages = session.playerStages
        val startUnlockedSize = session.unlockedSizeForSeat(seatIndex)
        var seatStageIdx = session.stageIndexForSeat(seatIndex)
        var totalTilesAdded = 0

        // Check point thresholds — supports multi-stage jumps on big plays!
        while (true) {
            val nextStage = STAGES.getOrNull(seatStageIdx + 1) ?: break
            if (effectiveScore < nextStage.scoreThreshold) break
            seatStageIdx = nextStage.stageIndex

            if (seatStageIdx > slot.stageIndex) {
                // Physical shared board expands outward by +1 ring and injects full stage tile batch
                val expandedBoard = expandBoardRing(slot.board, nextStage.stageIndex)
                val shiftedHistory = slot.turnHistory.map { shiftTurnRecord(it, 1, 1) }
                val (addedBatch, nextId) = generateTileBatch(
                    distribution = baseDist,
                    count = nextStage.bagTilesAdded,
                    startTileId = slot.nextTileId,
                    rng = rng
                )
                val combinedBag = (slot.tileBag + addedBatch).shuffled(rng)
                slot = slot.copy(
                    board = expandedBoard,
                    stageIndex = nextStage.stageIndex,
                    tileBag = combinedBag,
                    nextTileId = nextId,
                    turnHistory = shiftedHistory
                )
                totalTilesAdded += nextStage.bagTilesAdded
            } else {
                // Competitive catch-up expansion: physical shared board already reached this ring;
                // unlock it for this player and add a smaller proportional refill to the shared bag.
                val catchUpTiles = (nextStage.bagTilesAdded / 3).coerceAtLeast(6)
                val (addedBatch, nextId) = generateTileBatch(
                    distribution = baseDist,
                    count = catchUpTiles,
                    startTileId = slot.nextTileId,
                    rng = rng
                )
                val combinedBag = (slot.tileBag + addedBatch).shuffled(rng)
                slot = slot.copy(
                    tileBag = combinedBag,
                    nextTileId = nextId
                )
                totalTilesAdded += catchUpTiles
            }
        }

        updatedPlayerStages = when (session.mode) {
            GrowingBoardMode.COMPETITIVE -> updatedPlayerStages + (seatIndex to seatStageIdx)
            GrowingBoardMode.SOLO, GrowingBoardMode.COOPERATIVE ->
                session.seats.associate { it.seatIndex to slot.stageIndex }
        }

        val endUnlockedSize = STAGES[seatStageIdx].boardSize
        val expansionEvent = if (endUnlockedSize > startUnlockedSize) {
            ExpansionEvent(
                seatIndex = seatIndex,
                boardSlotKey = SHARED_SLOT_KEY,
                fromSize = startUnlockedSize,
                toSize = endUnlockedSize,
                tilesAdded = totalTilesAdded,
                stageIndex = seatStageIdx
            )
        } else {
            null
        }

        // Refill rack from the (possibly freshly expanded!) shared tile bag
        val keptRack = rack.filter { it.id !in usedIds }
        val drawCount = (session.ruleset.rackSize - keptRack.size).coerceAtMost(slot.tileBag.size)
        val drawn = slot.tileBag.take(drawCount)
        slot = slot.copy(tileBag = slot.tileBag.drop(drawCount))
        val updatedRacks = session.racks + (seatIndex to (keptRack + drawn))
        val updatedSlots = mapOf(SHARED_SLOT_KEY to slot)

        val nextSession = advanceTurnAndCheckLegalMoves(
            session = session.copy(
                racks = updatedRacks,
                scores = updatedScores,
                slots = updatedSlots,
                playerStages = updatedPlayerStages,
                turnNumber = session.turnNumber + 1,
                lastExpansionEvent = expansionEvent
            ),
            previousSeatIndex = seatIndex,
            lexicon = lexicon
        )
        return nextSession to record
    }

    fun applySwap(
        session: GrowingBoardSession,
        seatIndex: Int,
        tileIds: List<Int>,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default
    ): Pair<GrowingBoardSession, TurnRecord>? {
        if (session.isFinished || seatIndex != session.activeSeatIndex) return null
        val slot = session.sharedSlot()
        if (tileIds.isEmpty() || slot.tileBag.isEmpty() || slot.consecutiveSwaps >= MAX_CONSECUTIVE_SWAPS) {
            return null
        }

        val rack = session.racks[seatIndex].orEmpty()
        val idSet = tileIds.toSet()
        val toReturn = rack.filter { it.id in idSet }
        if (toReturn.isEmpty() || toReturn.size > slot.tileBag.size) return null

        val kept = rack.filter { it.id !in idSet }
        val drawn = slot.tileBag.take(toReturn.size)
        val newBag = (slot.tileBag.drop(toReturn.size) + toReturn).shuffled(rng)

        val actorId = session.seats.getOrNull(seatIndex)?.playerId ?: "seat-$seatIndex"
        val record = TurnRecord(
            turnNumber = session.turnNumber,
            seatIndex = seatIndex,
            playerId = actorId,
            action = TurnAction.TileSwap(toReturn.map { it.id }),
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = System.currentTimeMillis()
        )

        val updatedSlot = slot.copy(
            tileBag = newBag,
            turnHistory = slot.turnHistory + record,
            consecutiveSwaps = slot.consecutiveSwaps + 1
        )

        val nextSession = advanceTurnAndCheckLegalMoves(
            session = session.copy(
                racks = session.racks + (seatIndex to (kept + drawn)),
                slots = mapOf(SHARED_SLOT_KEY to updatedSlot),
                turnNumber = session.turnNumber + 1,
                lastExpansionEvent = null
            ),
            previousSeatIndex = seatIndex,
            lexicon = lexicon
        )
        return nextSession to record
    }

    /**
     * Executes an AI player's turn on the shared board within their own unlocked boundary.
     */
    fun applyAiTurn(
        session: GrowingBoardSession,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default,
        budgetMs: Long = 750L
    ): GrowingBoardSession {
        if (session.isFinished || seatIndex != session.activeSeatIndex) return session
        val seat = session.seats.getOrNull(seatIndex) ?: return session
        val tier = (seat.aiTier ?: 6).coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        val synthetic = asSyntheticMatchState(session, seatIndex)
        val activeSymbols = LanguageRegistry.mergeLanguages(
            languageCodes = session.ruleset.languageCodes,
            splitDigraphs = session.ruleset.splitDigraphsInMixedLanguage && session.ruleset.languageCodes.size > 1
        ).nonBlankSymbols

        val decision = AiPlayerEngine.decide(
            state = synthetic,
            seatIndex = seatIndex,
            lexicon = lexicon,
            tier = tier,
            activeSymbols = activeSymbols,
            budgetMs = budgetMs,
            rng = rng,
            style = seat.aiStyle
        )

        when (val action = decision.action) {
            is TurnAction.PlayWords -> {
                applyPlay(session, seatIndex, action.placements, lexicon, rng)?.let { return it.first }
            }
            is TurnAction.TileSwap -> {
                applySwap(session, seatIndex, action.tileIds, lexicon, rng)?.let { return it.first }
            }
            else -> {
                // Prevent premature CLOSE_OUT_PASS in Growing Board: always play a legal word if one exists
                val fallback = AiPlayerEngine.decide(
                    state = synthetic,
                    seatIndex = seatIndex,
                    lexicon = lexicon,
                    tier = tier,
                    activeSymbols = activeSymbols,
                    budgetMs = budgetMs,
                    rng = rng,
                    style = seat.aiStyle,
                    coachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS
                )
                (fallback.action as? TurnAction.PlayWords)?.let { play ->
                    applyPlay(session, seatIndex, play.placements, lexicon, rng)?.let { return it.first }
                }
            }
        }

        val slot = session.sharedSlot()
        val rack = session.racks[seatIndex].orEmpty()
        if (slot.tileBag.isNotEmpty() && slot.consecutiveSwaps < MAX_CONSECUTIVE_SWAPS && rack.isNotEmpty()) {
            val swapIds = rack.take(minOf(rack.size, slot.tileBag.size)).map { it.id }
            applySwap(session, seatIndex, swapIds, lexicon, rng)?.let { return it.first }
        }

        return advanceTurnAndCheckLegalMoves(session, seatIndex, lexicon)
    }

    /**
     * Checks whether [seatIndex] has at least one legal word placement inside their unlocked boundary.
     */
    fun hasAnyLegalWordPlay(
        session: GrowingBoardSession,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        budgetMs: Long = 800L
    ): Boolean {
        val slot = session.sharedSlot()
        if (slot.isFinished) return false
        val rack = session.racks[seatIndex].orEmpty()
        if (rack.isEmpty()) return false
        if (!hasOpenSquareInBoundary(session, seatIndex)) return false
        val synthetic = asSyntheticMatchState(session, seatIndex)
        val activeSymbols = LanguageRegistry.mergeLanguages(
            languageCodes = session.ruleset.languageCodes,
            splitDigraphs = session.ruleset.splitDigraphsInMixedLanguage && session.ruleset.languageCodes.size > 1
        ).nonBlankSymbols
        return AiPlayerEngine.hasAnyLegalPlay(
            state = synthetic,
            seatIndex = seatIndex,
            lexicon = lexicon,
            activeSymbols = activeSymbols,
            budgetMs = budgetMs
        )
    }

    fun canSeatSwap(session: GrowingBoardSession, seatIndex: Int): Boolean {
        val slot = session.sharedSlot()
        val rack = session.racks[seatIndex].orEmpty()
        return !slot.isFinished &&
            rack.isNotEmpty() &&
            slot.tileBag.isNotEmpty() &&
            slot.consecutiveSwaps < MAX_CONSECUTIVE_SWAPS &&
            hasOpenSquareInBoundary(session, seatIndex)
    }

    private fun hasOpenSquareInBoundary(session: GrowingBoardSession, seatIndex: Int): Boolean {
        val board = session.sharedSlot().board
        val unlocked = session.unlockedSizeForSeat(seatIndex)
        val margin = ((board.width - unlocked) / 2).coerceAtLeast(0)
        for (y in margin until (board.height - margin)) {
            for (x in margin until (board.width - margin)) {
                if (!board.placedTiles.containsKey(Coord(x, y))) return true
            }
        }
        return false
    }

    /**
     * Expands a square board by +1 ring on all four sides (S x S -> (S+2) x (S+2)).
     * Every existing tile and inner bonus square shifts by (+1, +1), preserving the exact board state,
     * and fresh symmetric bonus squares are placed along the new outer perimeter.
     */
    fun expandBoardRing(board: Board, newStageIndex: Int): Board {
        val newWidth = board.width + 2
        val newHeight = board.height + 2
        val shiftedTiles = board.placedTiles.entries.associate { (coord, placed) ->
            val shifted = Coord(coord.x + 1, coord.y + 1)
            shifted to placed.copy(coord = shifted)
        }
        val shiftedBonuses = LinkedHashMap<Coord, BonusSquareType>(board.bonusSquares.size + newWidth * 2)
        for ((coord, bonus) in board.bonusSquares) {
            shiftedBonuses[Coord(coord.x + 1, coord.y + 1)] = bonus
        }
        addOuterRingBonuses(shiftedBonuses, newWidth, newStageIndex)
        return Board(
            width = newWidth,
            height = newHeight,
            topology = board.topology,
            startZone = StartZone.forDimensions(newWidth, newHeight),
            bonusSquares = shiftedBonuses,
            placedTiles = shiftedTiles
        )
    }

    internal fun createInitialSevenBySevenBoard(): Board {
        val size = 7
        val bonuses = LinkedHashMap<Coord, BonusSquareType>()
        bonuses[Coord(3, 3)] = BonusSquareType.DOUBLE_WORD
        for (c in listOf(Coord(1, 1), Coord(5, 1), Coord(1, 5), Coord(5, 5))) {
            bonuses[c] = BonusSquareType.DOUBLE_LETTER
        }
        for (c in listOf(Coord(3, 0), Coord(3, 6), Coord(0, 3), Coord(6, 3))) {
            bonuses[c] = BonusSquareType.DOUBLE_WORD
        }
        for (c in listOf(Coord(0, 0), Coord(6, 0), Coord(0, 6), Coord(6, 6))) {
            bonuses[c] = BonusSquareType.TRIPLE_LETTER
        }
        return Board(
            width = size,
            height = size,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(size, size),
            bonusSquares = bonuses
        )
    }

    private fun addOuterRingBonuses(
        bonuses: MutableMap<Coord, BonusSquareType>,
        size: Int,
        stageIndex: Int
    ) {
        val last = size - 1
        val mid = size / 2
        val cornerBonus = if (stageIndex % 2 == 1) BonusSquareType.TRIPLE_WORD else BonusSquareType.DOUBLE_WORD
        val midBonus = if (stageIndex % 2 == 0) BonusSquareType.DOUBLE_WORD else BonusSquareType.TRIPLE_LETTER
        val quarterBonus = if (stageIndex >= 4) BonusSquareType.TRIPLE_LETTER else BonusSquareType.DOUBLE_LETTER

        bonuses[Coord(0, 0)] = cornerBonus
        bonuses[Coord(last, 0)] = cornerBonus
        bonuses[Coord(0, last)] = cornerBonus
        bonuses[Coord(last, last)] = cornerBonus

        bonuses[Coord(mid, 0)] = midBonus
        bonuses[Coord(mid, last)] = midBonus
        bonuses[Coord(0, mid)] = midBonus
        bonuses[Coord(last, mid)] = midBonus

        val q = (last / 3).coerceAtLeast(2)
        if (q < mid) {
            val offsets = listOf(q, last - q)
            for (o in offsets) {
                bonuses[Coord(o, 0)] = quarterBonus
                bonuses[Coord(o, last)] = quarterBonus
                bonuses[Coord(0, o)] = quarterBonus
                bonuses[Coord(last, o)] = quarterBonus
            }
        }
    }

    private fun shiftTurnRecord(record: TurnRecord, dx: Int, dy: Int): TurnRecord {
        val shiftedAction = when (val a = record.action) {
            is TurnAction.PlayWords -> a.copy(
                placements = a.placements.map { p -> p.copy(coord = Coord(p.coord.x + dx, p.coord.y + dy)) },
                blankExchanges = a.blankExchanges.map { bx -> bx.copy(boardCoord = Coord(bx.boardCoord.x + dx, bx.boardCoord.y + dy)) }
            )
            else -> a
        }
        val shiftedWords = record.formedWords.map { fw ->
            fw.copy(coords = fw.coords.map { c -> Coord(c.x + dx, c.y + dy) })
        }
        return record.copy(action = shiftedAction, formedWords = shiftedWords)
    }

    private fun generateTileBatch(
        distribution: TileDistribution,
        count: Int,
        startTileId: Int,
        rng: Random
    ): Pair<List<Tile>, Int> {
        val result = ArrayList<Tile>(count)
        var nextId = startTileId
        while (result.size < count) {
            val deck = distribution.expandToBagTiles().shuffled(rng)
            if (deck.isEmpty()) break
            val takeNow = minOf(count - result.size, deck.size)
            for (i in 0 until takeNow) {
                result += deck[i].copy(id = nextId++)
            }
        }
        return result.shuffled(rng) to nextId
    }

    private fun refreshLegalMoveState(
        session: GrowingBoardSession,
        lexicon: CompositeLexicon
    ): GrowingBoardSession {
        val hasWord = hasAnyLegalWordPlay(session, session.activeSeatIndex, lexicon)
        if (hasWord || canSeatSwap(session, session.activeSeatIndex)) {
            return session.copy(activePlayerHasWordPlay = hasWord)
        }
        return advanceTurnAndCheckLegalMoves(session, session.activeSeatIndex, lexicon)
    }

    private fun advanceTurnAndCheckLegalMoves(
        session: GrowingBoardSession,
        previousSeatIndex: Int,
        lexicon: CompositeLexicon
    ): GrowingBoardSession {
        val n = session.seats.size
        // Step clockwise to find the next player with a legal word play inside their boundary
        for (offset in 1..n) {
            val candidate = (previousSeatIndex + offset) % n
            if (hasAnyLegalWordPlay(session, candidate, lexicon)) {
                return session.copy(activeSeatIndex = candidate, activePlayerHasWordPlay = true)
            }
        }
        // Nobody has a direct word play — see if anyone can swap while bag has tiles
        for (offset in 1..n) {
            val candidate = (previousSeatIndex + offset) % n
            if (canSeatSwap(session, candidate)) {
                return session.copy(activeSeatIndex = candidate, activePlayerHasWordPlay = false)
            }
        }
        // No player has any legal move or swap left -> Game ends!
        val finishedSlot = session.sharedSlot().copy(isFinished = true)
        return session.copy(
            slots = mapOf(SHARED_SLOT_KEY to finishedSlot),
            activePlayerHasWordPlay = false,
            isFinished = true
        )
    }
}
