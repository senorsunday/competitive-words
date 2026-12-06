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
 * Starts on a tight **5×5** board with a compact tile bag. Crossing fixed score thresholds
 * strictly **alternates** between tile-bag refills and outward board-size expansions (+1 ring on
 * all four sides), scaling from **5×5 all the way up to 51×51**.
 *
 * Supports three variants:
 * - [GrowingBoardMode.SOLO]: Single player climbing through milestones on one board.
 * - [GrowingBoardMode.COOPERATIVE]: 2–4 players sharing one board, one tile bag, and a combined
 *   team score, with an optional [GrowingBoardSession.showAllRacks] toggle.
 * - [GrowingBoardMode.COMPETITIVE]: 2–4 players competing on **one shared board**, where each
 *   player's playable boundary expands individually based on their own score thresholds.
 *
 * Optional **Hard Mode (Decaying Board)**:
 * - During a player's turn, a live countdown ticks down; every **1 point scored adds +1 second**
 *   before decay.
 * - When the countdown hits zero, the outer ring of the board disappears. Any tiles on that outer
 *   ring fall off the edge and become **permanently unusable** (never returned to the bag and never
 *   restored if the board expands back to that size later).
 *
 * No hints or coaching are provided in Growing Board mode. The game ends automatically when no
 * legal moves remain (or if the board decays below playable size).
 */
object GrowingBoardEngine {

    enum class GrowingBoardMode {
        SOLO,
        COOPERATIVE,
        COMPETITIVE
    }

    enum class StageRewardType {
        START,
        TILES,
        BOARD_SIZE
    }

    data class ExpansionStage(
        val stageIndex: Int,
        val boardSize: Int,
        val scoreThreshold: Int,
        val bagTilesAdded: Int,
        val rewardType: StageRewardType
    )

    data class ExpansionEvent(
        val seatIndex: Int,
        val boardSlotKey: Int,
        val fromSize: Int,
        val toSize: Int,
        val tilesAdded: Int,
        val stageIndex: Int,
        val rewardType: StageRewardType = if (toSize > fromSize) StageRewardType.BOARD_SIZE else StageRewardType.TILES
    )

    data class DecayEvent(
        val fromSize: Int,
        val toSize: Int,
        val fallenTilesCount: Int,
        val collapsed: Boolean = false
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
        val isFinished: Boolean = false,
        val hardModeDecay: Boolean = false,
        val decaySecondsRemaining: Int = 0,
        val decayRingsLost: Int = 0,
        val voidedTilesCount: Int = 0,
        val lastDecayEvent: DecayEvent? = null,
        val peakBoardSize: Int = INITIAL_BOARD_SIZE
    ) {
        /** Unique persistence slot key so users can pause one Growing Board type and start another. */
        val slotKey: String get() = storageSlotKey(mode, hardModeDecay)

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

        fun unlockedSizeForSeat(seatIndex: Int): Int =
            minOf(currentStageForSeat(seatIndex).boardSize, sharedSlot().board.width)

        fun activeRack(): List<Tile> = racks[activeSeatIndex].orEmpty()

        fun teamScore(): Int = scores.values.sum()

        fun maxBoardSizeReached(): Int = maxOf(peakBoardSize, sharedSlot().board.width)

        /**
         * Challenge victory benchmark: crossing [CHALLENGE_VICTORY_STAGE_INDEX] (11×11 board / Stage 6).
         * Tuned so AI below Level 9 loses most of the time while Level 9+ and skilled humans clear it
         * and continue pushing toward 51×51.
         */
        fun didClearChallenge(): Boolean {
            val highestStage = when (mode) {
                GrowingBoardMode.COMPETITIVE -> playerStages.values.maxOrNull() ?: 0
                else -> sharedSlot().stageIndex
            }
            return highestStage >= CHALLENGE_VICTORY_STAGE_INDEX
        }
    }

    const val SHARED_SLOT_KEY: Int = 0
    const val MAX_CONSECUTIVE_SWAPS: Int = 2
    const val INITIAL_BOARD_SIZE: Int = 5
    const val MAX_BOARD_SIZE: Int = 51
    const val MIN_DECAY_BOARD_SIZE: Int = 3
    const val INITIAL_DECAY_SECONDS: Int = 45
    const val DECAY_RESET_SECONDS: Int = 30
    const val MAX_DECAY_SECONDS: Int = 300

    /** Reaching Stage 7 (13×13 board unlocked) counts as clearing the core Growing Board challenge. */
    const val CHALLENGE_VICTORY_STAGE_INDEX: Int = 7

    fun storageSlotKey(mode: GrowingBoardMode, hardModeDecay: Boolean): String =
        "${mode.name.lowercase()}_${if (hardModeDecay) "hard" else "normal"}"

    /**
     * Play-tested expansion progression from **5×5 up to 51×51** (47 stages, indices 0..46).
     *
     * Rewards strictly alternate after Stage 0 (`5×5` start):
     * - Odd stages (1, 3, 5, ..., 45): [StageRewardType.BOARD_SIZE] — expands board by +2 (+1 ring) up to 51×51.
     * - Even stages (2, 4, 6, ..., 46): [StageRewardType.TILES] — adds fresh tiles to the bag.
     *
     * Starting with a Board Size expansion first prevents 5×5 congestion before the first tile refill,
     * while tight efficiency thresholds (~6.2–7.8 pts/tile) ensure AI below Level 9 runs out of legal
     * moves before clearing Stage 7 (13×13) most of the time, whereas Level 9+ and skilled humans
     * break through and climb toward 51×51.
     */
    val STAGES: List<ExpansionStage> = buildList {
        // Stage 0: Starting 5x5 with 22 tiles (7 on rack + 15 in bag for solo)
        add(
            ExpansionStage(
                stageIndex = 0,
                boardSize = INITIAL_BOARD_SIZE,
                scoreThreshold = 0,
                bagTilesAdded = 22,
                rewardType = StageRewardType.START
            )
        )
        // Early curated alternating milestones (BOARD_SIZE -> TILES -> BOARD_SIZE -> TILES ...)
        val curatedEarly = listOf(
            // Stage 1: 7x7 board
            Triple(StageRewardType.BOARD_SIZE, 54, 0),
            // Stage 2: +16 tiles (7x7)
            Triple(StageRewardType.TILES, 118, 16),
            // Stage 3: 9x9 board
            Triple(StageRewardType.BOARD_SIZE, 198, 0),
            // Stage 4: +18 tiles (9x9)
            Triple(StageRewardType.TILES, 294, 18),
            // Stage 5: 11x11 board
            Triple(StageRewardType.BOARD_SIZE, 405, 0),
            // Stage 6: +20 tiles (11x11)
            Triple(StageRewardType.TILES, 525, 20),
            // Stage 7: 13x13 board (Challenge Victory Gate)
            Triple(StageRewardType.BOARD_SIZE, 655, 0),
            // Stage 8: +22 tiles (13x13)
            Triple(StageRewardType.TILES, 800, 22),
            // Stage 9: 15x15 board
            Triple(StageRewardType.BOARD_SIZE, 960, 0),
            // Stage 10: +24 tiles (15x15)
            Triple(StageRewardType.TILES, 1135, 24)
        )

        var currentSize = INITIAL_BOARD_SIZE
        var stageIdx = 1
        var lastThreshold = 0
        for ((type, threshold, tiles) in curatedEarly) {
            if (type == StageRewardType.BOARD_SIZE) currentSize += 2
            add(
                ExpansionStage(
                    stageIndex = stageIdx++,
                    boardSize = currentSize,
                    scoreThreshold = threshold,
                    bagTilesAdded = tiles,
                    rewardType = type
                )
            )
            lastThreshold = threshold
        }

        // Continue strictly alternating BOARD_SIZE and TILES up to 51x51 (stage 45 = 51x51, stage 46 = final tile refill)
        var stepDelta = 205
        var tileBatch = 26
        while (currentSize < MAX_BOARD_SIZE) {
            // Odd stage: BOARD_SIZE (+2)
            currentSize += 2
            lastThreshold += stepDelta
            add(
                ExpansionStage(
                    stageIndex = stageIdx++,
                    boardSize = currentSize,
                    scoreThreshold = lastThreshold,
                    bagTilesAdded = 0,
                    rewardType = StageRewardType.BOARD_SIZE
                )
            )
            stepDelta += 14

            // Even stage: TILES refill
            lastThreshold += stepDelta
            add(
                ExpansionStage(
                    stageIndex = stageIdx++,
                    boardSize = currentSize,
                    scoreThreshold = lastThreshold,
                    bagTilesAdded = tileBatch,
                    rewardType = StageRewardType.TILES
                )
            )
            stepDelta += 14
            tileBatch = (tileBatch + 2).coerceAtMost(54)
        }
    }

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
        hardModeDecay: Boolean = false,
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
            id = "growing_board_${storageSlotKey(mode, hardModeDecay)}",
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
                board = createInitialFiveByFiveBoard(),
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
            playerStages = effectiveSeats.associate { it.seatIndex to 0 },
            hardModeDecay = hardModeDecay,
            decaySecondsRemaining = if (hardModeDecay) INITIAL_DECAY_SECONDS else 0,
            peakBoardSize = INITIAL_BOARD_SIZE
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

        val startUnlockedSize = session.unlockedSizeForSeat(seatIndex)
        var seatStageIdx = session.stageIndexForSeat(seatIndex)
        var totalTilesAdded = 0
        var lastRewardType: StageRewardType? = null
        var boardExpanded = false

        // Check point thresholds — supports multi-stage jumps on huge plays!
        while (true) {
            val nextStage = STAGES.getOrNull(seatStageIdx + 1) ?: break
            if (effectiveScore < nextStage.scoreThreshold) break
            seatStageIdx = nextStage.stageIndex
            lastRewardType = nextStage.rewardType

            if (seatStageIdx > slot.stageIndex) {
                when (nextStage.rewardType) {
                    StageRewardType.BOARD_SIZE -> {
                        // Expand physical shared board outward by +1 ring (+2 width/height)
                        // Note: If Hard Mode previously decayed an outer ring, expanding restores
                        // empty squares — any tiles that fell off remain permanently unusable!
                        val expandedBoard = if (slot.board.width < MAX_BOARD_SIZE) {
                            expandBoardRing(slot.board, nextStage.stageIndex)
                        } else {
                            slot.board
                        }
                        val shiftedHistory = if (expandedBoard.width > slot.board.width) {
                            slot.turnHistory.map { shiftTurnRecord(it, 1, 1) }
                        } else {
                            slot.turnHistory
                        }
                        slot = slot.copy(
                            board = expandedBoard,
                            stageIndex = nextStage.stageIndex,
                            turnHistory = shiftedHistory
                        )
                        boardExpanded = true
                    }
                    StageRewardType.TILES -> {
                        val (addedBatch, nextId) = generateTileBatch(
                            distribution = baseDist,
                            count = nextStage.bagTilesAdded,
                            startTileId = slot.nextTileId,
                            rng = rng
                        )
                        val combinedBag = (slot.tileBag + addedBatch).shuffled(rng)
                        slot = slot.copy(
                            stageIndex = nextStage.stageIndex,
                            tileBag = combinedBag,
                            nextTileId = nextId
                        )
                        totalTilesAdded += nextStage.bagTilesAdded
                    }
                    StageRewardType.START -> {
                        slot = slot.copy(stageIndex = nextStage.stageIndex)
                    }
                }
            } else {
                // Competitive catch-up milestone: physical board/stage already reached by a leader;
                // unlock boundary if BOARD_SIZE, or add proportional refill if TILES.
                if (nextStage.rewardType == StageRewardType.TILES && nextStage.bagTilesAdded > 0) {
                    val catchUpTiles = (nextStage.bagTilesAdded / 2).coerceAtLeast(4)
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
                } else if (nextStage.rewardType == StageRewardType.BOARD_SIZE) {
                    boardExpanded = true
                }
            }
        }

        val updatedPlayerStages = when (session.mode) {
            GrowingBoardMode.COMPETITIVE -> session.playerStages + (seatIndex to seatStageIdx)
            GrowingBoardMode.SOLO, GrowingBoardMode.COOPERATIVE ->
                session.seats.associate { it.seatIndex to slot.stageIndex }
        }

        val endUnlockedSize = minOf(STAGES[seatStageIdx].boardSize, slot.board.width)
        val expansionEvent = if (boardExpanded || totalTilesAdded > 0) {
            ExpansionEvent(
                seatIndex = seatIndex,
                boardSlotKey = SHARED_SLOT_KEY,
                fromSize = startUnlockedSize,
                toSize = endUnlockedSize,
                tilesAdded = totalTilesAdded,
                stageIndex = seatStageIdx,
                rewardType = when {
                    boardExpanded && totalTilesAdded > 0 -> StageRewardType.BOARD_SIZE
                    boardExpanded -> StageRewardType.BOARD_SIZE
                    else -> lastRewardType ?: StageRewardType.TILES
                }
            )
        } else {
            null
        }

        // Refill rack from the (possibly freshly refilled!) shared tile bag
        val keptRack = rack.filter { it.id !in usedIds }
        val drawCount = (session.ruleset.rackSize - keptRack.size).coerceAtMost(slot.tileBag.size)
        val drawn = slot.tileBag.take(drawCount)
        slot = slot.copy(tileBag = slot.tileBag.drop(drawCount))
        val updatedRacks = session.racks + (seatIndex to (keptRack + drawn))
        val updatedSlots = mapOf(SHARED_SLOT_KEY to slot)

        // Hard Mode Decay: every point scored adds +1 second before the outer ring decays!
        val updatedDecaySec = if (session.hardModeDecay) {
            (session.decaySecondsRemaining + preview.totalScore).coerceIn(1, MAX_DECAY_SECONDS)
        } else {
            0
        }

        val nextSession = advanceTurnAndCheckLegalMoves(
            session = session.copy(
                racks = updatedRacks,
                scores = updatedScores,
                slots = updatedSlots,
                playerStages = updatedPlayerStages,
                turnNumber = session.turnNumber + 1,
                lastExpansionEvent = expansionEvent,
                lastDecayEvent = null,
                decaySecondsRemaining = updatedDecaySec,
                peakBoardSize = maxOf(session.peakBoardSize, slot.board.width)
            ),
            previousSeatIndex = seatIndex,
            lexicon = lexicon
        )
        return nextSession to record
    }

    /**
     * Advances the Hard Mode decay timer by [elapsedSeconds] (typically 1 second per tick).
     * When the timer reaches 0, the outer ring disappears and any tiles on that ring fall off
     * and become permanently unusable (never returned to the bag and never restored if the ring
     * later reappears).
     */
    fun tickDecayTimer(
        session: GrowingBoardSession,
        lexicon: CompositeLexicon,
        elapsedSeconds: Int = 1
    ): GrowingBoardSession {
        if (!session.hardModeDecay || session.isFinished || elapsedSeconds <= 0) return session
        val remaining = session.decaySecondsRemaining - elapsedSeconds
        if (remaining > 0) {
            return session.copy(decaySecondsRemaining = remaining)
        }
        return decayOuterRing(session, lexicon)
    }

    /**
     * Immediately removes the outer ring of the shared board (Hard Mode decay).
     * Tiles on the outer ring fall off and are permanently lost/unusable.
     */
    fun decayOuterRing(
        session: GrowingBoardSession,
        lexicon: CompositeLexicon
    ): GrowingBoardSession {
        if (session.isFinished) return session
        val slot = session.sharedSlot()
        val oldBoard = slot.board
        val oldSize = oldBoard.width

        if (oldSize <= MIN_DECAY_BOARD_SIZE) {
            val lostCount = oldBoard.placedTiles.size
            val collapsedSlot = slot.copy(isFinished = true)
            return session.copy(
                slots = mapOf(SHARED_SLOT_KEY to collapsedSlot),
                isFinished = true,
                activePlayerHasWordPlay = false,
                decaySecondsRemaining = 0,
                decayRingsLost = session.decayRingsLost + 1,
                voidedTilesCount = session.voidedTilesCount + lostCount,
                lastExpansionEvent = null,
                lastDecayEvent = DecayEvent(
                    fromSize = oldSize,
                    toSize = 0,
                    fallenTilesCount = lostCount,
                    collapsed = true
                )
            )
        }

        val (shrunkBoard, fallenCount) = shrinkBoardRing(oldBoard)
        val shiftedHistory = slot.turnHistory.map { shiftTurnRecord(it, -1, -1) }
        val updatedSlot = slot.copy(
            board = shrunkBoard,
            turnHistory = shiftedHistory
        )
        val updatedSession = session.copy(
            slots = mapOf(SHARED_SLOT_KEY to updatedSlot),
            decaySecondsRemaining = DECAY_RESET_SECONDS,
            decayRingsLost = session.decayRingsLost + 1,
            voidedTilesCount = session.voidedTilesCount + fallenCount,
            lastExpansionEvent = null,
            lastDecayEvent = DecayEvent(
                fromSize = oldSize,
                toSize = shrunkBoard.width,
                fallenTilesCount = fallenCount,
                collapsed = false
            )
        )
        return refreshLegalMoveState(updatedSession, lexicon)
    }

    /**
     * Shrinks a square board by removing its outer ring on all 4 sides (`S×S -> (S-2)×(S-2)`).
     * Returns the new board and the number of tiles that fell off the edge (permanently voided).
     */
    fun shrinkBoardRing(board: Board): Pair<Board, Int> {
        require(board.width >= 5 && board.height >= 5) { "Cannot shrink board smaller than 5x5" }
        val newWidth = board.width - 2
        val newHeight = board.height - 2
        var fallenCount = 0
        val keptTiles = LinkedHashMap<Coord, PlacedTile>()
        for ((coord, placed) in board.placedTiles) {
            val nx = coord.x - 1
            val ny = coord.y - 1
            if (nx in 0 until newWidth && ny in 0 until newHeight) {
                val shifted = Coord(nx, ny)
                keptTiles[shifted] = placed.copy(coord = shifted)
            } else {
                fallenCount++
            }
        }
        val keptBonuses = LinkedHashMap<Coord, BonusSquareType>()
        for ((coord, bonus) in board.bonusSquares) {
            val nx = coord.x - 1
            val ny = coord.y - 1
            if (nx in 0 until newWidth && ny in 0 until newHeight) {
                keptBonuses[Coord(nx, ny)] = bonus
            }
        }
        val center = Coord(newWidth / 2, newHeight / 2)
        keptBonuses.putIfAbsent(center, BonusSquareType.DOUBLE_WORD)
        return Board(
            width = newWidth,
            height = newHeight,
            topology = board.topology,
            startZone = StartZone.forDimensions(newWidth, newHeight),
            bonusSquares = keptBonuses,
            placedTiles = keptTiles
        ) to fallenCount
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
                lastExpansionEvent = null,
                lastDecayEvent = null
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
     * Expands a square board by +1 ring on all four sides (`S×S -> (S+2)×(S+2)`).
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

    internal fun createInitialFiveByFiveBoard(): Board {
        val size = INITIAL_BOARD_SIZE
        val bonuses = LinkedHashMap<Coord, BonusSquareType>()
        // Center star
        bonuses[Coord(2, 2)] = BonusSquareType.DOUBLE_WORD
        // Inner diagonals
        for (c in listOf(Coord(1, 1), Coord(3, 1), Coord(1, 3), Coord(3, 3))) {
            bonuses[c] = BonusSquareType.DOUBLE_LETTER
        }
        // Edge midpoints
        for (c in listOf(Coord(2, 0), Coord(2, 4), Coord(0, 2), Coord(4, 2))) {
            bonuses[c] = BonusSquareType.DOUBLE_WORD
        }
        // Corners
        for (c in listOf(Coord(0, 0), Coord(4, 0), Coord(0, 4), Coord(4, 4))) {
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
        val ringNumber = (size - INITIAL_BOARD_SIZE) / 2
        val cornerBonus = if (ringNumber % 2 == 1) BonusSquareType.TRIPLE_WORD else BonusSquareType.DOUBLE_WORD
        val midBonus = if (ringNumber % 2 == 0) BonusSquareType.DOUBLE_WORD else BonusSquareType.TRIPLE_LETTER
        val quarterBonus = if (stageIndex >= 6) BonusSquareType.TRIPLE_LETTER else BonusSquareType.DOUBLE_LETTER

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
