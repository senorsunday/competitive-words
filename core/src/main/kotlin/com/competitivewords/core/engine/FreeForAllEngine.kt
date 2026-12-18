package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Pure-Kotlin **Free-for-All (No Turns)** real-time game engine.
 *
 * All players share one live board and play simultaneously without waiting for turns:
 * - The local human player (seat 0) may play words, steal blanks, or swap tiles at any moment.
 * - Each AI bot runs an independent real-time [BotThinkState] state machine:
 *   1. [BotPhase.SCANNING] -> picks a concrete move and enters [BotPhase.PLACING].
 *   2. [BotPhase.PLACING] -> waits a human-calibrated delay that **scales strictly with word
 *      length and placed tile count**, plus skill-tier and multi-bot pace scaling.
 *   3. **Conflict & Reconsideration**: whenever another player places tiles that take any of
 *      the bot's planned squares (or invalidate its cross-words), the bot's plan is canceled
 *      and it enters [BotPhase.RECONSIDERING] with an extra reconsideration delay proportional
 *      to how complex its canceled plan was — just like a human player whose spot gets stolen.
 *   4. Supports both standard boards (active ruleset, 11×11 Blitz, 15×15 Classic) and optional
 *      **Growing Board** progression (5×5 → 51×51).
 */
object FreeForAllEngine {

    enum class BotPhase {
        SCANNING,
        PLACING,
        RECONSIDERING,
        SWAPPING,
        STUCK
    }

    data class BotThinkState(
        val seatIndex: Int,
        val phase: BotPhase = BotPhase.SCANNING,
        val remainingDelayMs: Long = 0L,
        val totalPhaseDelayMs: Long = 0L,
        val plannedPlacements: List<TilePlacementInput> = emptyList(),
        val plannedBlankExchanges: List<BlankExchange> = emptyList(),
        val plannedWordLength: Int = 0,
        val plannedWordPreview: String? = null,
        val plannedSwapTileIds: List<Int> = emptyList(),
        val planBoardVersion: Int = 0,
        val reconsiderCount: Int = 0
    )

    data class FreeForAllEvent(
        val sequenceNumber: Int,
        val seatIndex: Int,
        val actorName: String,
        val kind: EventKind,
        val summaryWord: String = "",
        val scoreDelta: Int = 0,
        val boardExpandedFrom: Int = 0,
        val boardExpandedTo: Int = 0
    )

    enum class EventKind {
        WORD_PLAYED,
        BOT_RECONSIDERING,
        TILES_SWAPPED,
        BOARD_EXPANDED,
        BAG_REFILLED
    }

    data class FreeForAllSession(
        val sessionId: String,
        val ruleset: Ruleset,
        val growingBoard: Boolean = false,
        val growingStageIndex: Int = 0,
        val board: Board,
        val seats: List<PlayerSeat>,
        val racks: Map<Int, List<Tile>>,
        val scores: Map<Int, Int>,
        val tileBag: List<Tile>,
        val nextTileId: Int,
        val turnHistory: List<TurnRecord> = emptyList(),
        val boardVersion: Int = 0,
        val elapsedMillis: Long = 0L,
        val botStates: Map<Int, BotThinkState> = emptyMap(),
        val recentEvents: List<FreeForAllEvent> = emptyList(),
        val isFinished: Boolean = false,
        val endReason: String? = null,
        val peakBoardSize: Int = board.width,
        val languageThresholdScale: Double = 1.0,
        val endgameRackPenalties: Map<Int, Int> = emptyMap(),
        val seatLastSwapEpochMs: Map<Int, Long> = emptyMap()
    ) {
        fun humanSeatIndex(): Int = seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0
        fun seatIndexForPlayer(playerId: String?): Int =
            seats.firstOrNull { !playerId.isNullOrBlank() && it.playerId == playerId }?.seatIndex ?: humanSeatIndex()
        fun humanRack(): List<Tile> = racks[humanSeatIndex()].orEmpty()
        fun rackForSeat(seatIndex: Int): List<Tile> = racks[seatIndex].orEmpty()
        fun botCount(): Int = seats.count { it.kind == PlayerKind.AI }
        fun isMultiHuman(): Boolean = seats.count { it.kind == PlayerKind.HUMAN } > 1
        fun totalCombinedScore(): Int = scores.values.sum()
        fun swapCooldownRemainingMs(seatIndex: Int, nowEpochMs: Long = CorePlatform.currentTimeMillis()): Long {
            val last = seatLastSwapEpochMs[seatIndex] ?: return 0L
            return (HUMAN_SWAP_COOLDOWN_MS - (nowEpochMs - last)).coerceAtLeast(0L)
        }
    }

    data class TickResult(
        val session: FreeForAllSession,
        val newlyOccupiedCoords: Set<Coord> = emptySet(),
        val boardExpandedByOneRing: Boolean = false,
        val botsCommittedPlay: List<Int> = emptyList(),
        val botsForcedToReconsider: List<Int> = emptyList(),
        /** Rings added during this step; several bot plays in one tick can each grow the board. */
        val ringsAdded: Int = if (boardExpandedByOneRing) 1 else 0
    )

    // ---- Tunable Real-Time AI Balance Constants ----
    const val OPENING_GRACE_MS: Long = 1_500L
    const val INITIAL_SCAN_MIN_MS: Long = 900L
    const val INITIAL_SCAN_MAX_MS: Long = 2_000L
    const val BOARD_GLANCE_DELAY_MS: Long = 400L
    const val SWAP_DELAY_BASE_MS: Long = 3_600L
    const val HUMAN_SWAP_COOLDOWN_MS: Long = 2_500L
    const val LONG_WORD_EXTRA_PER_LETTER_MS: Long = 900L
    const val RECONSIDER_EXTRA_PER_PLANNED_TILE_MS: Long = 500L
    const val ENDGAME_RACK_PENALTY_CAP: Int = 20
    const val MAX_RECENT_EVENTS: Int = 8

    /**
     * Multi-bot pace multiplier so facing 2–3 simultaneous bots stays exciting and fair
     * for one human player on a touchscreen.
     */
    fun multiBotPaceMultiplier(botCount: Int): Double = when {
        botCount <= 1 -> 1.00
        botCount == 2 -> 1.18
        else -> 1.35
    }

    /**
     * Computes how long an AI bot at [aiTier] (1..12) must wait before committing a word of
     * length [wordLength] placing [tilesPlaced] tiles from its rack.
     *
     * Strictly increases with [wordLength] and [tilesPlaced] so longer words and bingos give
     * the human player realistic time to spot plays or contest squares.
     */
    fun computePlayDelayMs(
        aiTier: Int,
        wordLength: Int,
        tilesPlaced: Int,
        botCount: Int = 1,
        rng: Random = Random.Default,
        applyJitter: Boolean = true
    ): Long {
        val tier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL)
        val effWordLen = wordLength.coerceAtLeast(tilesPlaced).coerceAtLeast(1)
        val effTiles = tilesPlaced.coerceAtLeast(1)

        // Lv1: 5400ms base -> Lv12: 1605ms base
        val baseScanMs = (5_400L - (tier - 1) * 345L).coerceIn(1_600L, 5_400L)
        // Lv1: 1150ms/letter -> Lv12: 545ms/letter
        val perWordLetterMs = (1_150L - (tier - 1) * 55L).coerceIn(550L, 1_150L)
        // Lv1: 500ms/tile placed -> Lv12: 258ms/tile placed
        val perPlacedTileMs = (500L - (tier - 1) * 22L).coerceIn(260L, 500L)
        // Extra human-like cognitive time for 6+ letter words / 7-letter bingos
        val longWordExtraMs = if (effWordLen >= 6) {
            (effWordLen - 5).toLong() * LONG_WORD_EXTRA_PER_LETTER_MS
        } else {
            0L
        }

        val rawMs = baseScanMs +
            effWordLen.toLong() * perWordLetterMs +
            effTiles.toLong() * perPlacedTileMs +
            longWordExtraMs
        val pacedMs = (rawMs.toDouble() * multiBotPaceMultiplier(botCount)).roundToLong()
        if (!applyJitter) return pacedMs.coerceAtLeast(1_500L)
        val jitterFactor = 0.90 + rng.nextDouble() * 0.20 // 0.90 .. 1.10
        return (pacedMs.toDouble() * jitterFactor).roundToLong().coerceAtLeast(1_500L)
    }

    /**
     * Computes how much extra reconsideration time a bot must take when its planned spot is
     * taken or invalidated by another player.
     *
     * Direct collisions (target square occupied) hurt more than adjacent cross-word invalidations,
     * and losing a longer planned word takes longer to mentally reset from — just like a human!
     */
    fun computeReconsiderDelayMs(
        aiTier: Int,
        plannedTilesCount: Int,
        directCollision: Boolean,
        botCount: Int = 1,
        rng: Random = Random.Default,
        applyJitter: Boolean = true
    ): Long {
        val tier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL)
        // Lv1: 3600ms -> Lv12: 1785ms
        val baseReconsiderMs = (3_600L - (tier - 1) * 165L).coerceIn(1_800L, 3_600L)
        val extraFromPlanComplexity = (plannedTilesCount - 1).coerceAtLeast(0).toLong() *
            RECONSIDER_EXTRA_PER_PLANNED_TILE_MS
        val collisionWeight = if (directCollision) 1.0 else 0.80
        val rawMs = ((baseReconsiderMs + extraFromPlanComplexity).toDouble() *
            collisionWeight *
            multiBotPaceMultiplier(botCount)).roundToLong()
        if (!applyJitter) return rawMs.coerceAtLeast(1_200L)
        val jitterFactor = 0.92 + rng.nextDouble() * 0.16
        return (rawMs.toDouble() * jitterFactor).roundToLong().coerceAtLeast(1_200L)
    }

    /** Computes a natural swap hesitation delay when a bot has no good word to play. */
    fun computeSwapDelayMs(aiTier: Int, botCount: Int = 1, rng: Random = Random.Default): Long {
        val tier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL)
        val base = (SWAP_DELAY_BASE_MS - (tier - 1) * 140L).coerceIn(2_000L, 4_200L)
        val scaled = (base.toDouble() * multiBotPaceMultiplier(botCount)).roundToLong()
        return (scaled.toDouble() * (0.90 + rng.nextDouble() * 0.20)).roundToLong()
    }

    /**
     * Constructs Free-for-All's own dedicated balanced ruleset. Free-for-All is a distinct
     * real-time no-turns game mode, so it does not inherit mechanics from other rulesets (such as
     * mystery bonuses, opposite-direction words, wrap topologies, custom rack sizes, challenge mode,
     * honor rules, clocks, word overrides, or shifty shifts) — only the player's language/dictionary
     * selection and Free-for-All's own board choice carry over.
     */
    fun buildBalancedRuleset(
        growingBoard: Boolean = false,
        boardWidth: Int = 11,
        boardHeight: Int = boardWidth,
        multiplayer: Boolean = false,
        languageCodes: List<String> = listOf("en"),
        lexiconRefs: List<LexiconRef> = emptyList(),
        splitDigraphsInMixedLanguage: Boolean = true
    ): Ruleset {
        val targetW = if (growingBoard) GrowingBoardEngine.INITIAL_BOARD_SIZE else boardWidth.coerceIn(7, 21)
        val targetH = if (growingBoard) GrowingBoardEngine.INITIAL_BOARD_SIZE else boardHeight.coerceIn(7, 21)
        val idPrefix = if (multiplayer) "ffa_mp" else "ffa"
        return Ruleset(
            id = if (growingBoard) "${idPrefix}_growing" else "${idPrefix}_${targetW}x${targetH}",
            name = if (growingBoard) "Free-for-All Growing" else "Free-for-All ${targetW}×${targetH}",
            boardWidth = targetW,
            boardHeight = targetH,
            topology = BoardTopology(),
            bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC),
            languageCodes = languageCodes.ifEmpty { listOf("en") },
            lexiconRefs = lexiconRefs,
            splitDigraphsInMixedLanguage = splitDigraphsInMixedLanguage,
            autoScaleTileBag = !growingBoard,
            targetTileBagSize = null,
            customTileDistribution = null,
            rackSize = 7,
            fullRackBonus = 50,
            minBagSizeForSwap = 1,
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
            allowStealBlank = true,
            mysteryBonusSquares = false,
            handicapBlankDeficit = 0,
            shiftyIntervalTurns = 0,
            shiftyLineShiftsEnabled = true,
            shiftyRingRotationEnabled = false,
            shiftyRingCenterOnly = false
        )
    }

    fun startSession(
        sessionId: String,
        baseRuleset: Ruleset,
        humanName: String,
        botCount: Int = 1,
        aiTier: Int = 6,
        growingBoard: Boolean = false,
        boardSizeOverride: Int? = null,
        rng: Random = Random.Default
    ): FreeForAllSession {
        val clampedBots = botCount.coerceIn(1, 3)
        val clampedTier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL)
        val cleanName = humanName.trim().ifEmpty { "You" }

        val seats = buildList {
            add(PlayerSeat(0, "ffa-human-0", cleanName, PlayerKind.HUMAN))
            val styles = listOf(AiStyle.BALANCED, AiStyle.AGGRESSIVE, AiStyle.WORDSMITH)
            for (i in 1..clampedBots) {
                add(
                    PlayerSeat(
                        seatIndex = i,
                        playerId = "ffa-bot-$i",
                        displayName = "Bot $i (L$clampedTier)",
                        kind = PlayerKind.AI,
                        aiTier = clampedTier,
                        aiStyle = styles[(i - 1) % styles.size]
                    )
                )
            }
        }

        val targetW = when {
            growingBoard -> GrowingBoardEngine.INITIAL_BOARD_SIZE
            boardSizeOverride != null -> boardSizeOverride.coerceIn(7, 21)
            else -> baseRuleset.boardWidth.coerceIn(7, 21)
        }
        val targetH = when {
            growingBoard -> GrowingBoardEngine.INITIAL_BOARD_SIZE
            boardSizeOverride != null -> boardSizeOverride.coerceIn(7, 21)
            else -> baseRuleset.boardHeight.coerceIn(7, 21)
        }

        val cleanRuleset = buildBalancedRuleset(
            growingBoard = growingBoard,
            boardWidth = targetW,
            boardHeight = targetH,
            multiplayer = false,
            languageCodes = baseRuleset.languageCodes,
            lexiconRefs = baseRuleset.lexiconRefs,
            splitDigraphsInMixedLanguage = baseRuleset.splitDigraphsInMixedLanguage
        )

        val dist = LanguageRegistry.resolveTileDistribution(cleanRuleset)
        val langScale = GrowingBoardEngine.languageThresholdMultiplier(dist)

        val initialBoard: Board
        val remainingBag: MutableList<Tile>
        val nextId: Int
        if (growingBoard) {
            initialBoard = GrowingBoardEngine.createInitialFiveByFiveBoard()
            val startCount = GrowingBoardEngine.STAGES.first().bagTilesAdded +
                (seats.size - 1) * (cleanRuleset.rackSize + 5)
            val generated = generateGrowingBagBatch(dist, startCount, startTileId = 1, rng = rng)
            remainingBag = generated.first.toMutableList()
            nextId = generated.second
        } else {
            initialBoard = MatchEngine.createBoard(cleanRuleset)
            val expanded = dist.expandToBagTiles().mapIndexed { idx, t -> t.copy(id = idx + 1) }
            remainingBag = expanded.shuffled(rng).toMutableList()
            nextId = expanded.size + 1
        }

        val racks = LinkedHashMap<Int, List<Tile>>()
        for (seat in seats) {
            racks[seat.seatIndex] = drawFromBag(remainingBag, cleanRuleset.rackSize)
        }
        val scores = seats.associate { it.seatIndex to 0 }

        // Stagger initial bot scans with opening grace so human always gets a fair first look
        val botStates = LinkedHashMap<Int, BotThinkState>()
        for (seat in seats) {
            if (seat.kind == PlayerKind.AI) {
                val stagger = (seat.seatIndex - 1) * 650L
                val scanDelay = OPENING_GRACE_MS + INITIAL_SCAN_MIN_MS + stagger +
                    rng.nextLong(0L, (INITIAL_SCAN_MAX_MS - INITIAL_SCAN_MIN_MS).coerceAtLeast(1L))
                botStates[seat.seatIndex] = BotThinkState(
                    seatIndex = seat.seatIndex,
                    phase = BotPhase.SCANNING,
                    remainingDelayMs = scanDelay,
                    totalPhaseDelayMs = scanDelay,
                    planBoardVersion = 0
                )
            }
        }

        return FreeForAllSession(
            sessionId = sessionId,
            ruleset = cleanRuleset,
            growingBoard = growingBoard,
            growingStageIndex = 0,
            board = initialBoard,
            seats = seats,
            racks = racks,
            scores = scores,
            tileBag = remainingBag.toList(),
            nextTileId = nextId,
            turnHistory = emptyList(),
            boardVersion = 0,
            elapsedMillis = 0L,
            botStates = botStates,
            recentEvents = emptyList(),
            isFinished = false,
            peakBoardSize = initialBoard.width,
            languageThresholdScale = langScale
        )
    }

    /**
     * Starts a **Real-Time Multiplayer (Human vs Human)** Free-for-All session for 2–4 humans
     * sharing one live board with zero turns.
     */
    fun startMultiplayerSession(
        sessionId: String,
        baseRuleset: Ruleset,
        humanPlayers: List<Pair<String, String>>,
        growingBoard: Boolean = false,
        boardSizeOverride: Int? = null,
        rng: Random = Random.Default
    ): FreeForAllSession {
        val normalizedPlayers = humanPlayers
            .take(4)
            .mapIndexed { idx, (uid, name) ->
                val cleanUid = uid.trim().ifEmpty { "ffa-human-$idx" }
                val cleanName = name.trim().ifEmpty { "Player ${idx + 1}" }
                cleanUid to cleanName
            }
            .ifEmpty { listOf("ffa-human-0" to "Player 1", "ffa-human-1" to "Player 2") }

        val seats = normalizedPlayers.mapIndexed { idx, (uid, name) ->
            PlayerSeat(
                seatIndex = idx,
                playerId = uid,
                displayName = name,
                kind = PlayerKind.HUMAN
            )
        }

        val targetW = when {
            growingBoard -> GrowingBoardEngine.INITIAL_BOARD_SIZE
            boardSizeOverride != null -> boardSizeOverride.coerceIn(7, 21)
            else -> baseRuleset.boardWidth
        }
        val targetH = when {
            growingBoard -> GrowingBoardEngine.INITIAL_BOARD_SIZE
            boardSizeOverride != null -> boardSizeOverride.coerceIn(7, 21)
            else -> baseRuleset.boardHeight
        }

        val cleanRuleset = buildBalancedRuleset(
            growingBoard = growingBoard,
            boardWidth = targetW,
            boardHeight = targetH,
            multiplayer = true,
            languageCodes = baseRuleset.languageCodes,
            lexiconRefs = baseRuleset.lexiconRefs,
            splitDigraphsInMixedLanguage = baseRuleset.splitDigraphsInMixedLanguage
        )

        val dist = LanguageRegistry.resolveTileDistribution(cleanRuleset)
        val langScale = GrowingBoardEngine.languageThresholdMultiplier(dist)

        val initialBoard: Board
        val remainingBag: MutableList<Tile>
        val nextId: Int
        if (growingBoard) {
            initialBoard = GrowingBoardEngine.createInitialFiveByFiveBoard()
            val startCount = GrowingBoardEngine.STAGES.first().bagTilesAdded +
                (seats.size - 1) * (cleanRuleset.rackSize + 5)
            val generated = generateGrowingBagBatch(dist, startCount, startTileId = 1, rng = rng)
            remainingBag = generated.first.toMutableList()
            nextId = generated.second
        } else {
            initialBoard = MatchEngine.createBoard(cleanRuleset)
            val expanded = dist.expandToBagTiles().mapIndexed { idx, t -> t.copy(id = idx + 1) }
            remainingBag = expanded.shuffled(rng).toMutableList()
            nextId = expanded.size + 1
        }

        val racks = LinkedHashMap<Int, List<Tile>>()
        for (seat in seats) {
            racks[seat.seatIndex] = drawFromBag(remainingBag, cleanRuleset.rackSize)
        }
        val scores = seats.associate { it.seatIndex to 0 }

        return FreeForAllSession(
            sessionId = sessionId,
            ruleset = cleanRuleset,
            growingBoard = growingBoard,
            growingStageIndex = 0,
            board = initialBoard,
            seats = seats,
            racks = racks,
            scores = scores,
            tileBag = remainingBag.toList(),
            nextTileId = nextId,
            turnHistory = emptyList(),
            boardVersion = 0,
            elapsedMillis = 0L,
            botStates = emptyMap(),
            recentEvents = emptyList(),
            isFinished = false,
            peakBoardSize = initialBoard.width,
            languageThresholdScale = langScale
        )
    }

    /** Synthesizes a [MatchState] centered on [seatIndex] for [MatchEngine] / [AiPlayerEngine]. */
    fun asSyntheticMatchState(session: FreeForAllSession, seatIndex: Int): MatchState {
        return MatchState(
            matchId = session.sessionId,
            ruleset = session.ruleset.copy(
                boardWidth = session.board.width,
                boardHeight = session.board.height
            ),
            board = session.board,
            seats = session.seats,
            racks = session.racks,
            rackCounts = session.racks.mapValues { it.value.size },
            scores = session.scores,
            remainingBagCount = session.tileBag.size,
            activeSeatIndex = seatIndex,
            turnNumber = session.turnHistory.size + 1,
            turnHistory = session.turnHistory,
            consecutiveScorelessTurns = 0,
            status = if (session.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS
        )
    }

    /** Previews a play for any [seatIndex] at any time (no turn check!). */
    fun previewPlayForSeat(
        session: FreeForAllSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        blankExchanges: List<BlankExchange> = emptyList(),
        maskMysteryBonuses: Boolean = false
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid(
                reason = "Match is finished",
                code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS
            )
        }
        val synthetic = asSyntheticMatchState(session, seatIndex)
        val previewState = if (maskMysteryBonuses && session.ruleset.mysteryBonusSquares) {
            synthetic.copy(board = AiPlayerEngine.maskUnrevealedMysteryBonuses(synthetic.board))
        } else {
            synthetic
        }
        return MatchEngine.previewPlay(
            previewState,
            seatIndex,
            TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
            lexicon
        )
    }

    /** Previews a human play at any time (no turn check!). */
    fun previewHumanPlay(
        session: FreeForAllSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        blankExchanges: List<BlankExchange> = emptyList(),
        maskMysteryBonuses: Boolean = false
    ): MatchEngine.MovePreviewResult = previewPlayForSeat(
        session = session,
        seatIndex = session.humanSeatIndex(),
        placements = placements,
        lexicon = lexicon,
        blankExchanges = blankExchanges,
        maskMysteryBonuses = maskMysteryBonuses
    )

    /** Immediately commits a word play for [seatIndex] with zero turn waiting. */
    fun applyPlayForSeat(
        session: FreeForAllSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        blankExchanges: List<BlankExchange> = emptyList(),
        rng: Random = Random.Default
    ): TickResult? {
        if (session.isFinished || placements.isEmpty()) return null
        return commitWordPlay(
            session = session,
            seatIndex = seatIndex,
            placements = placements,
            blankExchanges = blankExchanges,
            lexicon = lexicon,
            rng = rng
        )
    }

    /**
     * Immediately commits the human player's word play with zero turn waiting,
     * then checks every bot's active plan for collisions and applies reconsideration delays.
     */
    fun applyHumanPlay(
        session: FreeForAllSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        blankExchanges: List<BlankExchange> = emptyList(),
        rng: Random = Random.Default
    ): TickResult? = applyPlayForSeat(
        session = session,
        seatIndex = session.humanSeatIndex(),
        placements = placements,
        lexicon = lexicon,
        blankExchanges = blankExchanges,
        rng = rng
    )

    /** Immediately swaps tiles for [seatIndex] while the bag has tiles (subject to anti-spam cooldown). */
    fun applySwapForSeat(
        session: FreeForAllSession,
        seatIndex: Int,
        tileIds: List<Int>,
        rng: Random = Random.Default,
        nowEpochMs: Long = CorePlatform.currentTimeMillis()
    ): FreeForAllSession? {
        if (session.isFinished || tileIds.isEmpty()) return null
        if (session.swapCooldownRemainingMs(seatIndex, nowEpochMs) > 0L) return null
        return commitSwap(session, seatIndex, tileIds, rng, nowEpochMs)
    }

    /** Immediately swaps tiles for the human player at any moment while the bag has tiles (subject to cooldown). */
    fun applyHumanSwap(
        session: FreeForAllSession,
        tileIds: List<Int>,
        rng: Random = Random.Default,
        nowEpochMs: Long = CorePlatform.currentTimeMillis()
    ): FreeForAllSession? = applySwapForSeat(session, session.humanSeatIndex(), tileIds, rng, nowEpochMs)

    /**
     * Advances the real-time simulation by [deltaMs] milliseconds:
     * - Decrements each bot's `remainingDelayMs`.
     * - When a `SCANNING` or `RECONSIDERING` bot's timer hits 0, it searches for its next play
     *   and enters `PLACING` with a **word-length-scaled delay** (or `SWAPPING` / `STUCK`).
     * - When a `PLACING` bot's timer hits 0, it re-verifies its planned play against the current
     *   board: if still valid, it commits the play and checks all other bots for collisions;
     *   if invalidated, it enters `RECONSIDERING` with a reconsideration penalty delay.
     */
    fun tick(
        session: FreeForAllSession,
        deltaMs: Long,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default,
        aiSearchBudgetMs: Long = 220L
    ): TickResult {
        if (session.isFinished || deltaMs <= 0L) {
            return TickResult(session = session)
        }

        var current = session.copy(elapsedMillis = session.elapsedMillis + deltaMs)
        val allNewCoords = LinkedHashSet<Coord>()
        var expanded = false
        var rings = 0
        val committedBots = mutableListOf<Int>()
        val reconsideredBots = mutableListOf<Int>()

        // Advance timers for every AI bot
        val updatedBots = current.botStates.toMutableMap()
        val readyBotSeats = mutableListOf<Int>()
        for ((seatIdx, bot) in updatedBots) {
            if (bot.phase == BotPhase.STUCK) continue
            val nextRem = (bot.remainingDelayMs - deltaMs).coerceAtLeast(0L)
            updatedBots[seatIdx] = bot.copy(remainingDelayMs = nextRem)
            if (nextRem == 0L) {
                readyBotSeats.add(seatIdx)
            }
        }
        current = current.copy(botStates = updatedBots.toMap())

        // Process ready bots in deterministic-yet-fair shuffled order so Bot 1 doesn't always win ties
        val orderedReady = if (readyBotSeats.size > 1) readyBotSeats.shuffled(rng) else readyBotSeats
        for (seatIdx in orderedReady) {
            if (current.isFinished) break
            val bot = current.botStates[seatIdx] ?: continue
            // Another bot earlier in this same tick might have bumped this bot into RECONSIDERING
            if (bot.remainingDelayMs > 0L) continue

            when (bot.phase) {
                BotPhase.SCANNING, BotPhase.RECONSIDERING -> {
                    val planned = planNextBotAction(current, seatIdx, lexicon, rng, aiSearchBudgetMs)
                    current = current.copy(botStates = current.botStates + (seatIdx to planned))
                }
                BotPhase.PLACING -> {
                    // Re-verify right before committing
                    val synthetic = asSyntheticMatchState(current, seatIdx)
                    val action = TurnAction.PlayWords(bot.plannedPlacements, blankExchanges = bot.plannedBlankExchanges)
                    val check = MatchEngine.previewPlay(synthetic, seatIdx, action, lexicon)
                    if (check is MatchEngine.MovePreviewResult.Valid) {
                        val res = commitWordPlay(
                            session = current,
                            seatIndex = seatIdx,
                            placements = bot.plannedPlacements,
                            blankExchanges = bot.plannedBlankExchanges,
                            lexicon = lexicon,
                            rng = rng
                        )
                        if (res != null) {
                            current = res.session
                            if (res.ringsAdded > 0) {
                                // Earlier coordinates from this tick move with the board.
                                val shifted = allNewCoords.map { Coord(it.x + res.ringsAdded, it.y + res.ringsAdded) }
                                allNewCoords.clear()
                                allNewCoords.addAll(shifted)
                                rings += res.ringsAdded
                                expanded = true
                            }
                            allNewCoords.addAll(res.newlyOccupiedCoords)
                            committedBots.add(seatIdx)
                            reconsideredBots.addAll(res.botsForcedToReconsider)
                        } else {
                            val nextBot = triggerBotReconsider(current, bot, directCollision = true, rng = rng)
                            current = current.copy(botStates = current.botStates + (seatIdx to nextBot))
                            reconsideredBots.add(seatIdx)
                        }
                    } else {
                        val directHit = bot.plannedPlacements.any { current.board.tileAt(it.coord) != null } ||
                            bot.plannedBlankExchanges.any { current.board.tileAt(it.boardCoord)?.tile?.isBlank != true }
                        val nextBot = triggerBotReconsider(current, bot, directCollision = directHit, rng = rng)
                        current = current.copy(botStates = current.botStates + (seatIdx to nextBot))
                        reconsideredBots.add(seatIdx)
                    }
                }
                BotPhase.SWAPPING -> {
                    val swapped = if (bot.plannedSwapTileIds.isNotEmpty() && current.tileBag.isNotEmpty()) {
                        commitSwap(current, seatIdx, bot.plannedSwapTileIds, rng)
                    } else {
                        null
                    }
                    if (swapped != null) {
                        current = swapped
                        val scanMs = rng.nextLong(INITIAL_SCAN_MIN_MS, INITIAL_SCAN_MAX_MS)
                        current = current.copy(
                            botStates = current.botStates + (
                                seatIdx to bot.copy(
                                    phase = BotPhase.SCANNING,
                                    remainingDelayMs = scanMs,
                                    totalPhaseDelayMs = scanMs,
                                    plannedSwapTileIds = emptyList()
                                )
                                )
                        )
                    } else {
                        current = current.copy(
                            botStates = current.botStates + (
                                seatIdx to bot.copy(
                                    phase = BotPhase.STUCK,
                                    remainingDelayMs = 0L,
                                    totalPhaseDelayMs = 0L,
                                    plannedSwapTileIds = emptyList()
                                )
                                )
                        )
                    }
                }
                BotPhase.STUCK -> Unit
            }
        }

        // Check global stalemate when tile bag is empty and every bot is stuck (checking ALL human seats)
        if (!current.isFinished && current.tileBag.isEmpty() && current.botStates.values.all { it.phase == BotPhase.STUCK }) {
            val symbols = LanguageRegistry.resolveTileDistribution(current.ruleset).nonBlankSymbols
            val humanSeats = current.seats.filter { it.kind == PlayerKind.HUMAN }
            val anyHumanCanPlay = humanSeats.any { seat ->
                val syn = asSyntheticMatchState(current, seat.seatIndex)
                AiPlayerEngine.hasAnyLegalPlay(syn, seat.seatIndex, lexicon, symbols, budgetMs = 250L, timeoutMeansPlayable = true)
            }
            if (!anyHumanCanPlay) {
                current = finalizeSession(current, "No legal moves remaining")
            }
        }

        return TickResult(
            session = current,
            newlyOccupiedCoords = allNewCoords,
            boardExpandedByOneRing = expanded,
            ringsAdded = rings,
            botsCommittedPlay = committedBots,
            botsForcedToReconsider = reconsideredBots
        )
    }

    /** Manually concludes a Free-for-All match (e.g., if human wants to stop or is stuck). */
    fun finishSession(session: FreeForAllSession, reason: String = "Match ended"): FreeForAllSession {
        if (session.isFinished) return session
        return finalizeSession(session, reason)
    }

    // ---- Internal Engine Logic ----

    private fun planNextBotAction(
        session: FreeForAllSession,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        rng: Random,
        budgetMs: Long
    ): BotThinkState {
        val prevBot = session.botStates[seatIndex] ?: BotThinkState(seatIndex)
        val seat = session.seats.firstOrNull { it.seatIndex == seatIndex }
        val tier = seat?.aiTier ?: 6
        val style = seat?.aiStyle ?: AiStyle.BALANCED
        val rack = session.racks[seatIndex].orEmpty()
        if (rack.isEmpty()) {
            return prevBot.copy(
                phase = BotPhase.STUCK,
                remainingDelayMs = 0L,
                totalPhaseDelayMs = 0L,
                plannedPlacements = emptyList(),
                plannedBlankExchanges = emptyList()
            )
        }
        val synthetic = asSyntheticMatchState(session, seatIndex)
        val symbols = LanguageRegistry.resolveTileDistribution(session.ruleset).nonBlankSymbols
        val decision = AiPlayerEngine.decide(
            state = synthetic,
            seatIndex = seatIndex,
            lexicon = lexicon,
            tier = tier,
            activeSymbols = symbols,
            budgetMs = budgetMs,
            rng = rng,
            style = style,
            context = AiPlayerEngine.AiTurnContext(dynamicBag = session.growingBoard)
        )
        return when (val action = decision.action) {
            is TurnAction.PlayWords -> {
                val preview = MatchEngine.previewPlay(synthetic, seatIndex, action, lexicon)
                if (preview is MatchEngine.MovePreviewResult.Valid) {
                    val primaryWord = preview.formedWords.maxByOrNull { it.coords.size }
                    val wordLen = primaryWord?.coords?.size ?: action.placements.size
                    val delayMs = computePlayDelayMs(
                        aiTier = tier,
                        wordLength = wordLen,
                        tilesPlaced = action.placements.size,
                        botCount = session.botCount(),
                        rng = rng
                    )
                    prevBot.copy(
                        phase = BotPhase.PLACING,
                        remainingDelayMs = delayMs,
                        totalPhaseDelayMs = delayMs,
                        plannedPlacements = action.placements,
                        plannedBlankExchanges = action.blankExchanges,
                        plannedWordLength = wordLen,
                        plannedWordPreview = primaryWord?.word,
                        plannedSwapTileIds = emptyList(),
                        planBoardVersion = session.boardVersion
                    )
                } else {
                    planSwapOrStuck(session, prevBot, tier, rack, rng)
                }
            }
            is TurnAction.TileSwap -> {
                if (action.tileIds.isNotEmpty() && session.tileBag.isNotEmpty()) {
                    val swapMs = computeSwapDelayMs(tier, session.botCount(), rng)
                    prevBot.copy(
                        phase = BotPhase.SWAPPING,
                        remainingDelayMs = swapMs,
                        totalPhaseDelayMs = swapMs,
                        plannedPlacements = emptyList(),
                        plannedBlankExchanges = emptyList(),
                        plannedSwapTileIds = action.tileIds.take(session.tileBag.size)
                    )
                } else {
                    planSwapOrStuck(session, prevBot, tier, rack, rng)
                }
            }
            else -> planSwapOrStuck(session, prevBot, tier, rack, rng)
        }
    }

    private fun planSwapOrStuck(
        session: FreeForAllSession,
        prevBot: BotThinkState,
        tier: Int,
        rack: List<Tile>,
        rng: Random
    ): BotThinkState {
        if (session.tileBag.isNotEmpty() && rack.isNotEmpty()) {
            val swapCount = minOf(rack.size, session.tileBag.size, 4)
            val swapIds = rack.sortedByDescending { it.points }.take(swapCount).map { it.id }
            val swapMs = computeSwapDelayMs(tier, session.botCount(), rng)
            return prevBot.copy(
                phase = BotPhase.SWAPPING,
                remainingDelayMs = swapMs,
                totalPhaseDelayMs = swapMs,
                plannedPlacements = emptyList(),
                plannedBlankExchanges = emptyList(),
                plannedSwapTileIds = swapIds
            )
        }
        return prevBot.copy(
            phase = BotPhase.STUCK,
            remainingDelayMs = 0L,
            totalPhaseDelayMs = 0L,
            plannedPlacements = emptyList(),
            plannedBlankExchanges = emptyList(),
            plannedSwapTileIds = emptyList()
        )
    }

    private fun triggerBotReconsider(
        session: FreeForAllSession,
        bot: BotThinkState,
        directCollision: Boolean,
        rng: Random
    ): BotThinkState {
        val tier = session.seats.firstOrNull { it.seatIndex == bot.seatIndex }?.aiTier ?: 6
        val delayMs = computeReconsiderDelayMs(
            aiTier = tier,
            plannedTilesCount = bot.plannedPlacements.size.coerceAtLeast(1),
            directCollision = directCollision,
            botCount = session.botCount(),
            rng = rng
        )
        return bot.copy(
            phase = BotPhase.RECONSIDERING,
            remainingDelayMs = delayMs,
            totalPhaseDelayMs = delayMs,
            plannedPlacements = emptyList(),
            plannedBlankExchanges = emptyList(),
            plannedWordLength = 0,
            plannedWordPreview = null,
            reconsiderCount = bot.reconsiderCount + 1
        )
    }

    private fun commitWordPlay(
        session: FreeForAllSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        blankExchanges: List<BlankExchange>,
        lexicon: CompositeLexicon,
        rng: Random
    ): TickResult? {
        val synthetic = asSyntheticMatchState(session, seatIndex)
        val action = TurnAction.PlayWords(placements, blankExchanges = blankExchanges)
        val preview = MatchEngine.previewPlay(synthetic, seatIndex, action, lexicon) as? MatchEngine.MovePreviewResult.Valid
            ?: return null

        val baseRack = session.racks[seatIndex].orEmpty()
        val (boardAfterSteals, effectiveRack) = if (blankExchanges.isNotEmpty()) {
            MatchEngine.applyBlankExchanges(session.board, baseRack, blankExchanges) ?: return null
        } else {
            session.board to baseRack
        }
        val rackById = effectiveRack.associateBy { it.id }
        val updatedTiles = boardAfterSteals.placedTiles.toMutableMap()
        val usedIds = HashSet<Int>()
        val nextTurnNumber = session.turnHistory.size + 1
        val newlyOccupied = LinkedHashSet<Coord>()

        for (p in placements) {
            val tile = rackById[p.tileId] ?: return null
            val effTile = if (tile.isBlank) tile.copy(assignedBlankSymbol = p.assignedBlankSymbol) else tile
            updatedTiles[p.coord] = PlacedTile(p.coord, effTile, nextTurnNumber)
            usedIds.add(tile.id)
            newlyOccupied.add(p.coord)
        }

        val bagMutable = session.tileBag.toMutableList()
        val remainingRack = effectiveRack.filterNot { it.id in usedIds }
        val drawCount = (session.ruleset.rackSize - remainingRack.size).coerceAtLeast(0)
        val drawn = drawFromBag(bagMutable, drawCount)
        val newRack = remainingRack + drawn

        var updatedBoard = boardAfterSteals.copy(placedTiles = updatedTiles.toMap())
        var updatedRacks = session.racks + (seatIndex to newRack)
        val newScore = (session.scores[seatIndex] ?: 0) + preview.totalScore
        val updatedScores = session.scores + (seatIndex to newScore)
        val actorSeat = session.seats.firstOrNull { it.seatIndex == seatIndex }
        val actorName = actorSeat?.displayName ?: "Player ${seatIndex + 1}"

        val record = TurnRecord(
            turnNumber = nextTurnNumber,
            seatIndex = seatIndex,
            playerId = actorSeat?.playerId ?: "p-$seatIndex",
            action = action,
            formedWords = preview.formedWords,
            scoreDelta = preview.totalScore,
            timestampEpochMs = CorePlatform.currentTimeMillis()
        )

        val events = session.recentEvents.toMutableList()
        val nextSeq = (events.lastOrNull()?.sequenceNumber ?: 0) + 1
        val wordLabel = preview.formedWords.joinToString(" + ") { it.word }
        events.add(
            FreeForAllEvent(
                sequenceNumber = nextSeq,
                seatIndex = seatIndex,
                actorName = actorName,
                kind = EventKind.WORD_PLAYED,
                summaryWord = wordLabel,
                scoreDelta = preview.totalScore
            )
        )

        var nextStageIdx = session.growingStageIndex
        var nextTileId = session.nextTileId
        var expandedByOneRing = false
        var finalNewCoords: Set<Coord> = newlyOccupied
        var workingBotStates = session.botStates

        // Optional Growing Board progression (shared board expands/refills as combined score climbs)
        if (session.growingBoard) {
            val dist = LanguageRegistry.resolveTileDistribution(session.ruleset)
            val combined = updatedScores.values.sum()
            while (nextStageIdx < GrowingBoardEngine.STAGES.lastIndex) {
                val nextStage = GrowingBoardEngine.STAGES[nextStageIdx + 1]
                val thresh = GrowingBoardEngine.effectiveStageThreshold(
                    stage = nextStage,
                    mode = GrowingBoardEngine.GrowingBoardMode.COOPERATIVE,
                    seatCount = session.seats.size,
                    decayedRingInset = 0,
                    languageScale = session.languageThresholdScale
                )
                if (combined < thresh) break
                nextStageIdx++
                if (nextStage.rewardType == GrowingBoardEngine.StageRewardType.BOARD_SIZE) {
                    val fromSize = updatedBoard.width
                    updatedBoard = GrowingBoardEngine.expandBoardRing(updatedBoard, nextStageIdx)
                    expandedByOneRing = true
                    finalNewCoords = finalNewCoords.map { Coord(it.x + 1, it.y + 1) }.toSet()
                    // Shift all bots' planned coordinates by (+1, +1) to stay aligned with expanded board!
                    workingBotStates = workingBotStates.mapValues { (_, b) ->
                        if (b.plannedPlacements.isEmpty() && b.plannedBlankExchanges.isEmpty()) {
                            b
                        } else {
                            b.copy(
                                plannedPlacements = b.plannedPlacements.map { pl ->
                                    pl.copy(coord = Coord(pl.coord.x + 1, pl.coord.y + 1))
                                },
                                plannedBlankExchanges = b.plannedBlankExchanges.map { ex ->
                                    ex.copy(boardCoord = Coord(ex.boardCoord.x + 1, ex.boardCoord.y + 1))
                                }
                            )
                        }
                    }
                    events.add(
                        FreeForAllEvent(
                            sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                            seatIndex = seatIndex,
                            actorName = actorName,
                            kind = EventKind.BOARD_EXPANDED,
                            boardExpandedFrom = fromSize,
                            boardExpandedTo = updatedBoard.width
                        )
                    )
                } else if (nextStage.bagTilesAdded > 0) {
                    val batchSize = GrowingBoardEngine.effectiveTileRefillCount(
                        nextStage.bagTilesAdded,
                        GrowingBoardEngine.GrowingBoardMode.COOPERATIVE,
                        session.seats.size
                    )
                    val guaranteeBlank = GrowingBoardEngine.shouldGuaranteeBlankOnRefill(nextStageIdx)
                    val (added, nid) = GrowingBoardEngine.generateBalancedRefillBatch(
                        distribution = dist,
                        count = batchSize,
                        startTileId = nextTileId,
                        existingBag = bagMutable,
                        guaranteeBlank = guaranteeBlank,
                        rng = rng
                    )
                    bagMutable.addAll(added)
                    bagMutable.shuffle(rng)
                    nextTileId = nid
                    events.add(
                        FreeForAllEvent(
                            sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                            seatIndex = seatIndex,
                            actorName = actorName,
                            kind = EventKind.BAG_REFILLED,
                            scoreDelta = added.size
                        )
                    )
                }
            }
        }

        // A milestone refill can add tiles after the rack was topped up from an empty bag: draw them now.
        val shortfall = session.ruleset.rackSize - newRack.size
        if (shortfall > 0 && bagMutable.isNotEmpty()) {
            updatedRacks = updatedRacks + (seatIndex to newRack + drawFromBag(bagMutable, shortfall))
        }

        val nextVersion = session.boardVersion + 1
        var nextSession = session.copy(
            ruleset = session.ruleset.copy(boardWidth = updatedBoard.width, boardHeight = updatedBoard.height),
            growingStageIndex = nextStageIdx,
            board = updatedBoard,
            racks = updatedRacks,
            scores = updatedScores,
            tileBag = bagMutable.toList(),
            nextTileId = nextTileId,
            turnHistory = session.turnHistory + record,
            boardVersion = nextVersion,
            botStates = workingBotStates,
            recentEvents = events.takeLast(MAX_RECENT_EVENTS),
            peakBoardSize = maxOf(session.peakBoardSize, updatedBoard.width)
        )

        // Check if the player emptied their rack with an empty bag -> instant out-of-tiles finish!
        if (updatedRacks[seatIndex].isNullOrEmpty() && bagMutable.isEmpty()) {
            nextSession = finalizeSession(nextSession, "$actorName went out!", wentOutSeatIndex = seatIndex)
            return TickResult(
                session = nextSession,
                newlyOccupiedCoords = finalNewCoords,
                boardExpandedByOneRing = expandedByOneRing
            )
        }

        // Update all bots in response to the board mutation!
        val forcedReconsider = mutableListOf<Int>()
        val finalBots = LinkedHashMap<Int, BotThinkState>()
        val finalEvents = nextSession.recentEvents.toMutableList()
        for ((botSeatIdx, bot) in nextSession.botStates) {
            if (botSeatIdx == seatIndex) {
                // This bot just committed its play -> brief breather before scanning again
                val nextScan = rng.nextLong(INITIAL_SCAN_MIN_MS, INITIAL_SCAN_MAX_MS)
                finalBots[botSeatIdx] = bot.copy(
                    phase = BotPhase.SCANNING,
                    remainingDelayMs = nextScan,
                    totalPhaseDelayMs = nextScan,
                    plannedPlacements = emptyList(),
                    plannedBlankExchanges = emptyList(),
                    plannedWordLength = 0,
                    plannedWordPreview = null,
                    planBoardVersion = nextVersion
                )
            } else if (bot.phase == BotPhase.PLACING) {
                // Check if this bot's target squares were taken OR cross-words invalidated!
                val directCollision = bot.plannedPlacements.any { updatedBoard.tileAt(it.coord) != null } ||
                    bot.plannedBlankExchanges.any { updatedBoard.tileAt(it.boardCoord)?.tile?.isBlank != true }
                val stillValid = if (directCollision) {
                    false
                } else {
                    val botSyn = asSyntheticMatchState(nextSession, botSeatIdx)
                    val res = MatchEngine.previewPlay(
                        botSyn,
                        botSeatIdx,
                        TurnAction.PlayWords(bot.plannedPlacements, blankExchanges = bot.plannedBlankExchanges),
                        lexicon
                    )
                    res is MatchEngine.MovePreviewResult.Valid
                }
                if (!stillValid) {
                    val reconsidered = triggerBotReconsider(nextSession, bot, directCollision = directCollision, rng = rng)
                    finalBots[botSeatIdx] = reconsidered
                    forcedReconsider.add(botSeatIdx)
                    val botName = nextSession.seats.firstOrNull { it.seatIndex == botSeatIdx }?.displayName ?: "Bot $botSeatIdx"
                    finalEvents.add(
                        FreeForAllEvent(
                            sequenceNumber = (finalEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
                            seatIndex = botSeatIdx,
                            actorName = botName,
                            kind = EventKind.BOT_RECONSIDERING
                        )
                    )
                } else {
                    // Unrelated play elsewhere: tiny human reaction glance so bot doesn't snap-fire identically
                    val nudged = maxOf(bot.remainingDelayMs, BOARD_GLANCE_DELAY_MS)
                    finalBots[botSeatIdx] = bot.copy(remainingDelayMs = nudged)
                }
            } else if (bot.phase == BotPhase.STUCK) {
                // New tiles on the board may have unlocked fresh anchors!
                val wakeMs = rng.nextLong(INITIAL_SCAN_MIN_MS, INITIAL_SCAN_MAX_MS)
                finalBots[botSeatIdx] = bot.copy(
                    phase = BotPhase.SCANNING,
                    remainingDelayMs = wakeMs,
                    totalPhaseDelayMs = wakeMs
                )
            } else {
                finalBots[botSeatIdx] = bot
            }
        }

        nextSession = nextSession.copy(
            botStates = finalBots,
            recentEvents = finalEvents.takeLast(MAX_RECENT_EVENTS)
        )

        return TickResult(
            session = nextSession,
            newlyOccupiedCoords = finalNewCoords,
            boardExpandedByOneRing = expandedByOneRing,
            botsForcedToReconsider = forcedReconsider
        )
    }

    private fun commitSwap(
        session: FreeForAllSession,
        seatIndex: Int,
        tileIds: List<Int>,
        rng: Random,
        nowEpochMs: Long = CorePlatform.currentTimeMillis()
    ): FreeForAllSession? {
        if (session.tileBag.isEmpty() || tileIds.isEmpty()) return null
        val rack = session.racks[seatIndex].orEmpty()
        val idSet = tileIds.toSet()
        val toReturn = rack.filter { it.id in idSet }
        if (toReturn.isEmpty() || toReturn.size > session.tileBag.size) return null

        val bagMutable = session.tileBag.toMutableList()
        val drawn = drawFromBag(bagMutable, toReturn.size)
        bagMutable.addAll(toReturn.map { if (it.isBlank) it.copy(assignedBlankSymbol = null) else it })
        bagMutable.shuffle(rng)

        val newRack = rack.filterNot { it.id in idSet } + drawn
        val actorSeat = session.seats.firstOrNull { it.seatIndex == seatIndex }
        val actorName = actorSeat?.displayName ?: "Player ${seatIndex + 1}"
        val record = TurnRecord(
            turnNumber = session.turnHistory.size + 1,
            seatIndex = seatIndex,
            playerId = actorSeat?.playerId ?: "p-$seatIndex",
            action = TurnAction.TileSwap(toReturn.map { it.id }),
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = nowEpochMs
        )
        val events = (session.recentEvents + FreeForAllEvent(
            sequenceNumber = (session.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
            seatIndex = seatIndex,
            actorName = actorName,
            kind = EventKind.TILES_SWAPPED,
            scoreDelta = toReturn.size
        )).takeLast(MAX_RECENT_EVENTS)

        return session.copy(
            racks = session.racks + (seatIndex to newRack),
            tileBag = bagMutable.toList(),
            turnHistory = session.turnHistory + record,
            boardVersion = session.boardVersion + 1,
            recentEvents = events,
            seatLastSwapEpochMs = session.seatLastSwapEpochMs + (seatIndex to nowEpochMs)
        )
    }

    private fun finalizeSession(
        session: FreeForAllSession,
        reason: String,
        wentOutSeatIndex: Int? = null
    ): FreeForAllSession {
        val penalties = session.seats.associate { s ->
            val pts = session.racks[s.seatIndex].orEmpty().sumOf { it.points }
            s.seatIndex to pts.coerceAtMost(ENDGAME_RACK_PENALTY_CAP)
        }
        val goOutBonus = if (wentOutSeatIndex != null) {
            penalties.filterKeys { it != wentOutSeatIndex }.values.sum().coerceAtMost(ENDGAME_RACK_PENALTY_CAP)
        } else {
            0
        }
        val finalScores = session.scores.mapValues { (seatIdx, sc) ->
            val delta = if (seatIdx == wentOutSeatIndex) goOutBonus else -(penalties[seatIdx] ?: 0)
            (sc + delta).coerceAtLeast(0)
        }
        return session.copy(
            scores = finalScores,
            endgameRackPenalties = penalties,
            boardVersion = session.boardVersion + 1,
            isFinished = true,
            endReason = reason
        )
    }

    private fun drawFromBag(bag: MutableList<Tile>, count: Int): List<Tile> {
        val actual = minOf(count, bag.size)
        val out = ArrayList<Tile>(actual)
        repeat(actual) { out.add(bag.removeAt(0)) }
        return out
    }

    private fun generateGrowingBagBatch(
        distribution: TileDistribution,
        count: Int,
        startTileId: Int,
        rng: Random
    ): Pair<List<Tile>, Int> {
        val template = distribution.expandToBagTiles()
        val out = ArrayList<Tile>(count)
        var id = startTileId
        var pool = template.shuffled(rng)
        var idx = 0
        while (out.size < count) {
            if (idx >= pool.size) {
                pool = template.shuffled(rng)
                idx = 0
            }
            val t = pool[idx++]
            out.add(t.copy(id = id++, assignedBlankSymbol = null))
        }
        return out.shuffled(rng) to id
    }
}
