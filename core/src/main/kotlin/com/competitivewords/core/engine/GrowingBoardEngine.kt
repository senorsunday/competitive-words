package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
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

    enum class DecayStyle {
        NONE,
        OUTER_RING,
        CHASE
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
        val collapsed: Boolean = false,
        val isChase: Boolean = false
    )

    data class PlayBonusSummary(
        val edgeSaveScore: Int = 0,
        val edgeSaveSeconds: Int = 0,
        val underdogScore: Int = 0,
        val expansionBonusSeconds: Int = 0,
        val fullSpanScore: Int = 0,
        val wordLengthSeconds: Int = 0,
        val frontierBonusScore: Int = 0
    ) {
        val hasAnyBonus: Boolean
            get() = edgeSaveScore > 0 ||
                edgeSaveSeconds > 0 ||
                underdogScore > 0 ||
                expansionBonusSeconds > 0 ||
                fullSpanScore > 0 ||
                wordLengthSeconds > 0 ||
                frontierBonusScore > 0
    }

    data class BoardSlotState(
        val board: Board,
        val stageIndex: Int,
        val tileBag: List<Tile>,
        val nextTileId: Int,
        val turnHistory: List<TurnRecord> = emptyList(),
        val consecutiveSwaps: Int = 0,
        val seatConsecutiveSwaps: Map<Int, Int> = emptyMap(),
        val isFinished: Boolean = false,
        val decayedRingInset: Int = 0,
        val decayedCenterRadius: Int = 0,
        val decayedTileCoords: Set<Coord> = emptySet()
    ) {
        val currentStage: ExpansionStage get() = STAGES[stageIndex.coerceIn(0, STAGES.lastIndex)]
        val nextStage: ExpansionStage? get() = STAGES.getOrNull(stageIndex + 1)

        /** Width/height of the decayed center void in Chase mode (0 before first decay, then 1, 3, 5, ...). */
        val decayedCenterSize: Int
            get() = if (decayedCenterRadius <= 0) 0 else (decayedCenterRadius * 2 - 1).coerceAtMost(board.width)

        /** Active playable outer width/height after subtracting decayed outer rings (0 when collapsed). */
        val activePlayableSize: Int
            get() = if (decayedCenterRadius > board.width / 2) {
                0
            } else {
                (board.width - decayedRingInset * 2).coerceAtLeast(0)
            }

        /** Consecutive swaps taken by a specific seat without playing a word. */
        fun consecutiveSwapsForSeat(seatIndex: Int): Int = seatConsecutiveSwaps[seatIndex] ?: 0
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
        val decayStyle: DecayStyle = if (hardModeDecay) DecayStyle.OUTER_RING else DecayStyle.NONE,
        val decaySecondsRemaining: Int = 0,
        val decayGraceSecondsRemaining: Int = 0,
        val seatDecaySeconds: Map<Int, Int> = emptyMap(),
        val seatDecayGraceSeconds: Map<Int, Int> = emptyMap(),
        val seatDecayRingsLost: Map<Int, Int> = emptyMap(),
        val seatCenterDecayRadius: Map<Int, Int> = emptyMap(),
        val decayRingsLost: Int = 0,
        val voidedTilesCount: Int = 0,
        val lastDecayEvent: DecayEvent? = null,
        val lastPlayBonus: PlayBonusSummary? = null,
        val peakBoardSize: Int = INITIAL_BOARD_SIZE,
        val languageThresholdScale: Double = 1.0,
        val endgameRackPenalties: Map<Int, Int> = emptyMap()
    ) {
        /** Normalized effective decay style (ensures consistency with [hardModeDecay]). */
        val effectiveDecayStyle: DecayStyle
            get() = when {
                !hardModeDecay -> DecayStyle.NONE
                decayStyle == DecayStyle.NONE -> DecayStyle.OUTER_RING
                else -> decayStyle
            }

        /** True when this session uses Chase Hard Mode (center-outward decay). */
        val isChaseDecay: Boolean get() = effectiveDecayStyle == DecayStyle.CHASE

        /** Unique persistence slot key so users can pause one Growing Board type and start another. */
        val slotKey: String get() = storageSlotKey(mode, effectiveDecayStyle)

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

        /** Independent decay countdown for [seatIndex] in Competitive mode, or shared countdown otherwise. */
        fun decaySecondsForSeat(seatIndex: Int): Int = when (mode) {
            GrowingBoardMode.COMPETITIVE -> seatDecaySeconds[seatIndex] ?: decaySecondsRemaining
            else -> decaySecondsRemaining
        }

        /** Independent decay grace pause for [seatIndex] in Competitive mode, or shared grace pause otherwise. */
        fun decayGraceSecondsForSeat(seatIndex: Int): Int = when (mode) {
            GrowingBoardMode.COMPETITIVE -> seatDecayGraceSeconds[seatIndex] ?: decayGraceSecondsRemaining
            else -> decayGraceSecondsRemaining
        }

        /** Personal rings lost to decay for [seatIndex] in Competitive mode, or shared rings lost otherwise. */
        fun decayRingsLostForSeat(seatIndex: Int): Int = when (mode) {
            GrowingBoardMode.COMPETITIVE -> seatDecayRingsLost[seatIndex] ?: 0
            else -> decayRingsLost
        }

        /** Center-void decay radius for [seatIndex] in Chase mode (0 = none, 1 = 1×1 center, 2 = 3×3, ...). */
        fun centerDecayRadiusForSeat(seatIndex: Int): Int = when {
            !isChaseDecay -> 0
            mode == GrowingBoardMode.COMPETITIVE -> seatCenterDecayRadius[seatIndex] ?: 0
            else -> sharedSlot().decayedCenterRadius
        }

        /** Width/height of the decayed center void for [seatIndex] in Chase mode (0, 1, 3, 5, ...). */
        fun centerDecaySizeForSeat(seatIndex: Int): Int {
            val r = centerDecayRadiusForSeat(seatIndex)
            return if (r <= 0) 0 else (r * 2 - 1).coerceAtMost(sharedSlot().board.width)
        }

        /** Effective milestone threshold adjusted for Co-op team size, language tile points, and decay recovery. */
        fun effectiveThreshold(stage: ExpansionStage, seatIndex: Int = activeSeatIndex): Int {
            val inset = when {
                isChaseDecay -> centerDecayRadiusForSeat(seatIndex)
                mode == GrowingBoardMode.COMPETITIVE -> decayRingsLostForSeat(seatIndex)
                else -> sharedSlot().decayedRingInset
            }
            return effectiveStageThreshold(stage, mode, seats.size, inset, languageThresholdScale)
        }

        /** Effective tile refill batch adjusted for multi-player shared bags. */
        fun effectiveRefillTiles(stage: ExpansionStage): Int =
            effectiveTileRefillCount(stage.bagTilesAdded, mode, seats.size)

        fun unlockedSizeForSeat(seatIndex: Int): Int {
            val baseSize = currentStageForSeat(seatIndex).boardSize
            val personalSize = if (mode == GrowingBoardMode.COMPETITIVE) {
                if (isChaseDecay) {
                    val centerRadius = seatCenterDecayRadius[seatIndex] ?: 0
                    if (centerRadius > baseSize / 2) 0 else baseSize
                } else {
                    (baseSize - (seatDecayRingsLost[seatIndex] ?: 0) * 2).coerceAtLeast(0)
                }
            } else {
                baseSize
            }
            return minOf(personalSize, sharedSlot().activePlayableSize).coerceAtLeast(0)
        }

        fun activeSeat(): PlayerSeat = seats.getOrElse(activeSeatIndex) { seats.first() }

        fun activeRack(): List<Tile> = racks[activeSeatIndex].orEmpty()

        fun teamScore(): Int = scores.values.sum()

        fun maxBoardSizeReached(): Int = maxOf(peakBoardSize, sharedSlot().activePlayableSize)

        /**
         * Challenge victory benchmark: crossing [CHALLENGE_VICTORY_STAGE_INDEX] (13×13 board / Stage 7).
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
    /** An inconclusive legal-move search is retried once with this many times the budget. */
    const val INCONCLUSIVE_SEARCH_RETRY_FACTOR: Long = 5L
    const val INITIAL_BOARD_SIZE: Int = 5
    const val MAX_BOARD_SIZE: Int = 51
    const val MIN_DECAY_BOARD_SIZE: Int = 3
    const val INITIAL_DECAY_SECONDS: Int = 45
    const val DECAY_RESET_SECONDS: Int = 30
    const val DECAY_RESET_MAX_SECONDS: Int = 42
    const val DECAY_RESET_LARGE_BOARD_MIN_SIZE: Int = 17
    const val DECAY_RESET_EXTRA_PER_RING: Int = 2
    const val MAX_DECAY_SECONDS: Int = 120
    const val MAX_PLAY_DECAY_GAIN_SECONDS: Int = 25
    const val DECAY_GRACE_SECONDS: Int = 4
    const val HANDOFF_GRACE_SECONDS: Int = 3
    const val BOARD_EXPANSION_DECAY_BONUS_SECONDS: Int = 12
    const val EDGE_SAVE_DECAY_BONUS_SECONDS: Int = 4
    const val EDGE_SAVE_SCORE_BONUS: Int = 3
    const val SWAP_DECAY_BREATHER_SECONDS: Int = 5
    const val SWAP_BREATHER_MIN_TILES: Int = 3
    const val UNDERDOG_BONUS_PER_RING: Int = 2
    const val FRONTIER_UNLOCK_BONUS: Int = 4
    const val FIVE_BY_FIVE_FULL_SPAN_SCORE_BONUS: Int = 10
    const val WORD_LENGTH_TIME_BONUS_5: Int = 3
    const val WORD_LENGTH_TIME_BONUS_6_PLUS: Int = 6
    const val DECAY_RECOVERY_DISCOUNT: Double = 0.15
    const val COMPETITIVE_ENDGAME_RACK_PENALTY_CAP: Int = 20
    const val LANGUAGE_SCALE_MIN: Double = 0.88
    const val LANGUAGE_SCALE_MAX: Double = 1.15
    val ENGLISH_BASELINE_AVG_TILE_POINTS: Double = run {
        val enNonBlank = LanguageRegistry.mergeLanguages(listOf("en"), splitDigraphs = false)
            .expandToBagTiles()
            .filter { !it.isBlank }
        if (enNonBlank.isEmpty()) 187.0 / 98.0 else enNonBlank.sumOf { it.points }.toDouble() / enNonBlank.size.toDouble()
    }
    const val LATE_GAME_PILLAR_MIN_SIZE: Int = 17
    const val LATE_GAME_QUAD_LETTER_MIN_SIZE: Int = 21
    const val LATE_GAME_STEP_DELTA_CAP: Int = 360
    const val TARGET_BAG_VOWEL_RATIO: Double = 0.40

    /** Reaching Stage 7 (13×13 board unlocked) counts as clearing the core Growing Board challenge. */
    const val CHALLENGE_VICTORY_STAGE_INDEX: Int = 7

    fun storageSlotKey(mode: GrowingBoardMode, hardModeDecay: Boolean): String =
        storageSlotKey(mode, if (hardModeDecay) DecayStyle.OUTER_RING else DecayStyle.NONE)

    fun storageSlotKey(mode: GrowingBoardMode, decayStyle: DecayStyle): String {
        val suffix = when (decayStyle) {
            DecayStyle.NONE -> "normal"
            DecayStyle.OUTER_RING -> "hard"
            DecayStyle.CHASE -> "chase"
        }
        return "${mode.name.lowercase()}_$suffix"
    }

    fun resolveDecayStyle(hardModeDecay: Boolean, decayStyle: DecayStyle?): DecayStyle = when {
        decayStyle != null -> decayStyle
        hardModeDecay -> DecayStyle.OUTER_RING
        else -> DecayStyle.NONE
    }

    /**
     * Computes a gentle threshold multiplier (`0.88×–1.15×`) from [distribution]'s average non-blank
     * tile point value relative to English (`1.908` pts/tile) so non-English languages stay balanced.
     */
    fun languageThresholdMultiplier(distribution: TileDistribution): Double {
        val nonBlank = distribution.expandToBagTiles().filter { !it.isBlank }
        if (nonBlank.isEmpty()) return 1.0
        val avgPts = nonBlank.sumOf { it.points }.toDouble() / nonBlank.size.toDouble()
        return (avgPts / ENGLISH_BASELINE_AVG_TILE_POINTS).coerceIn(LANGUAGE_SCALE_MIN, LANGUAGE_SCALE_MAX)
    }

    /**
     * Simulated Hard Mode Decay think time deducted on AI turns so bots face realistic time pressure
     * instead of refilling their clock for free (`12s` at Lv1–2 down to `7s` at Lv11–12).
     */
    fun aiSimulatedThinkSeconds(aiTier: Int): Int {
        val clamped = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        return (12 - (clamped - 1) / 2).coerceIn(6, 12)
    }

    /**
     * Scales milestone score thresholds in Cooperative mode by team size (1.0x Solo, 1.25x 2p,
     * 1.50x 3p, 1.75x 4p), adjusts gently by [languageScale] for non-English tile distributions,
     * and applies a 15% incremental recovery discount on `BOARD_SIZE` milestones while shrunken by decay.
     */
    fun effectiveStageThreshold(
        stage: ExpansionStage,
        mode: GrowingBoardMode,
        seatCount: Int,
        decayedRingInset: Int = 0,
        languageScale: Double = 1.0
    ): Int {
        val clampedLangScale = languageScale.coerceIn(LANGUAGE_SCALE_MIN, LANGUAGE_SCALE_MAX)
        fun scaled(s: ExpansionStage): Int {
            if (s.scoreThreshold <= 0) return s.scoreThreshold
            val coopMult = if (mode == GrowingBoardMode.COOPERATIVE && seatCount > 1) {
                1.0 + (seatCount - 1) * 0.25
            } else {
                1.0
            }
            val combined = coopMult * clampedLangScale
            if (combined == 1.0) return s.scoreThreshold
            return kotlin.math.round(s.scoreThreshold * combined).toInt().coerceAtLeast(1)
        }

        val curr = scaled(stage)
        if (decayedRingInset > 0 && stage.rewardType == StageRewardType.BOARD_SIZE && stage.stageIndex > 0) {
            val prev = scaled(STAGES[stage.stageIndex - 1])
            val gap = (curr - prev).coerceAtLeast(1)
            val discountedGap = kotlin.math.round(gap * (1.0 - DECAY_RECOVERY_DISCOUNT)).toInt().coerceAtLeast(1)
            return prev + discountedGap
        }
        return curr
    }

    /** Scales tile refill batches gently when 2–4 seats share a single tile bag. */
    fun effectiveTileRefillCount(baseTiles: Int, mode: GrowingBoardMode, seatCount: Int): Int {
        if (baseTiles <= 0 || seatCount <= 1) return baseTiles
        return baseTiles + (seatCount - 1) * 4
    }

    /** Scales Competitive catch-up tile injections inversely with seat count to prevent 3–4p bag inflation. */
    fun effectiveCompetitiveCatchUpTiles(baseTiles: Int, seatCount: Int): Int {
        if (baseTiles <= 0) return 0
        return (baseTiles / seatCount.coerceAtLeast(2)).coerceAtLeast(3)
    }

    /**
     * Prevents swap-breather time farming: only a player's first consecutive swap qualifies,
     * and they must swap at least [SWAP_BREATHER_MIN_TILES] tiles (or the entire remaining bag if smaller).
     */
    fun swapQualifiesForDecayBreather(seatConsecutiveSwaps: Int, swappedCount: Int, bagSize: Int): Boolean =
        seatConsecutiveSwaps == 0 &&
            swappedCount > 0 &&
            (swappedCount >= SWAP_BREATHER_MIN_TILES || swappedCount >= bagSize)

    /**
     * Scales the post-decay countdown reset slightly for huge boards (17×17+) so panning and scanning
     * remain fair (+2s per ring above 15×15, capped at [DECAY_RESET_MAX_SECONDS]).
     */
    fun decayResetSecondsForSize(activePlayableSize: Int): Int {
        if (activePlayableSize < DECAY_RESET_LARGE_BOARD_MIN_SIZE) return DECAY_RESET_SECONDS
        val extraRings = ((activePlayableSize - 15) / 2).coerceAtLeast(0)
        return (DECAY_RESET_SECONDS + extraRings * DECAY_RESET_EXTRA_PER_RING)
            .coerceAtMost(DECAY_RESET_MAX_SECONDS)
    }

    /** Guarantees 1 blank tile in every second TILES refill past Stage 10 (Stages 12, 16, 20, ...). */
    fun shouldGuaranteeBlankOnRefill(stageIndex: Int): Boolean =
        stageIndex >= 12 && stageIndex % 4 == 0

    /** Counts how many of the 4 corners of a centered [unlockedSize] ring already hold placed tiles. */
    fun countClaimedCornersOnRing(board: Board, unlockedSize: Int): Int {
        if (unlockedSize <= 1 || unlockedSize > board.width) return 0
        val margin = ((board.width - unlockedSize) / 2).coerceAtLeast(0)
        val last = board.width - 1 - margin
        if (margin >= last) return 0
        val corners = listOf(
            Coord(margin, margin),
            Coord(last, margin),
            Coord(margin, last),
            Coord(last, last)
        )
        return corners.count { board.placedTiles.containsKey(it) }
    }

    /**
     * Computes Hard Mode decay seconds awarded from a word's score:
     * diminishes smoothly at higher stages (`1 + (stage / 6) * 0.35` pts/sec) and caps at
     * [MAX_PLAY_DECAY_GAIN_SECONDS] so late-game boards stay tense.
     */
    fun computePlayDecayTimeGain(score: Int, stageIndex: Int): Int {
        if (score <= 0) return 0
        val pointsPerSecond = 1.0 + (stageIndex.coerceAtLeast(0) / 6) * 0.35
        return (score / pointsPerSecond).toInt().coerceIn(1, MAX_PLAY_DECAY_GAIN_SECONDS)
    }

    /** Returns whether [coord] sits on the outer perimeter ring of a centered [unlockedSize] square. */
    fun isCoordOnSeatOuterRing(boardSize: Int, unlockedSize: Int, coord: Coord): Boolean {
        if (unlockedSize <= 0 || unlockedSize > boardSize) return false
        val margin = ((boardSize - unlockedSize) / 2).coerceAtLeast(0)
        val minIdx = margin
        val maxIdx = boardSize - 1 - margin
        if (minIdx > maxIdx) return false
        return coord.x in minIdx..maxIdx &&
            coord.y in minIdx..maxIdx &&
            (coord.x == minIdx || coord.x == maxIdx || coord.y == minIdx || coord.y == maxIdx)
    }

    /** Returns how many rings behind the Competitive leader [seatIndex] currently trails. */
    fun competitiveRingsBehindLeader(session: GrowingBoardSession, seatIndex: Int): Int {
        if (session.mode != GrowingBoardMode.COMPETITIVE) return 0
        val leaderSize = session.seats.maxOfOrNull { session.unlockedSizeForSeat(it.seatIndex) } ?: return 0
        val seatSize = session.unlockedSizeForSeat(seatIndex)
        return ((leaderSize - seatSize) / 2).coerceAtLeast(0)
    }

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
            Triple(StageRewardType.BOARD_SIZE, 60, 0),
            // Stage 2: +16 tiles (7x7)
            Triple(StageRewardType.TILES, 130, 16),
            // Stage 3: 9x9 board
            Triple(StageRewardType.BOARD_SIZE, 216, 0),
            // Stage 4: +18 tiles (9x9)
            Triple(StageRewardType.TILES, 320, 18),
            // Stage 5: 11x11 board
            Triple(StageRewardType.BOARD_SIZE, 440, 0),
            // Stage 6: +20 tiles (11x11)
            Triple(StageRewardType.TILES, 570, 20),
            // Stage 7: 13x13 board (Challenge Victory Gate)
            Triple(StageRewardType.BOARD_SIZE, 710, 0),
            // Stage 8: +22 tiles (13x13)
            Triple(StageRewardType.TILES, 865, 22),
            // Stage 9: 15x15 board
            Triple(StageRewardType.BOARD_SIZE, 1035, 0),
            // Stage 10: +24 tiles (15x15)
            Triple(StageRewardType.TILES, 1220, 24)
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
        // Soft-cap stepDelta past 25x25 so 27x27 -> 51x51 remains demanding yet achievable.
        var stepDelta = 205
        var tileBatch = 26
        while (currentSize < MAX_BOARD_SIZE) {
            val deltaStep = if (currentSize <= 25) 14 else 6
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
            stepDelta = (stepDelta + deltaStep).coerceAtMost(LATE_GAME_STEP_DELTA_CAP)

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
            stepDelta = (stepDelta + deltaStep).coerceAtMost(LATE_GAME_STEP_DELTA_CAP)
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
     * Returns a view of the shared board masked to [seatIndex]'s personal unlocked boundary
     * (and personal center-decay void in Competitive Chase mode).
     */
    fun boardMaskedForSeat(session: GrowingBoardSession, seatIndex: Int): Board {
        val sharedBoard = session.sharedSlot().board
        if (session.mode != GrowingBoardMode.COMPETITIVE) return sharedBoard
        val unlockedSize = session.unlockedSizeForSeat(seatIndex)
        val personalCenterRadius = if (session.isChaseDecay) (session.seatCenterDecayRadius[seatIndex] ?: 0) else 0
        if (unlockedSize >= sharedBoard.width && personalCenterRadius <= 0) return sharedBoard

        val maskedBonuses = LinkedHashMap<Coord, BonusSquareType>(sharedBoard.width * sharedBoard.height)
        maskedBonuses.putAll(sharedBoard.bonusSquares)
        val maskedTiles = LinkedHashMap<Coord, PlacedTile>(sharedBoard.placedTiles)
        val mid = sharedBoard.width / 2

        for (y in 0 until sharedBoard.height) {
            for (x in 0 until sharedBoard.width) {
                val c = Coord(x, y)
                if (unlockedSize < sharedBoard.width && !isCoordInSeatBoundary(sharedBoard.width, unlockedSize, c) && !sharedBoard.placedTiles.containsKey(c)) {
                    maskedBonuses[c] = BonusSquareType.BLOCKED
                }
                if (personalCenterRadius > 0) {
                    val dist = maxOf(kotlin.math.abs(x - mid), kotlin.math.abs(y - mid))
                    if (dist < personalCenterRadius) {
                        maskedBonuses[c] = BonusSquareType.BLOCKED
                        maskedTiles.remove(c)
                    }
                }
            }
        }
        val adjustedStartZone = if (personalCenterRadius > 0 && maskedTiles.isEmpty()) {
            chaseStartZone(sharedBoard.width, personalCenterRadius)
        } else {
            sharedBoard.startZone
        }
        return sharedBoard.copy(
            startZone = adjustedStartZone,
            bonusSquares = maskedBonuses,
            placedTiles = maskedTiles
        )
    }

    /**
     * Constructs Growing Board's own balanced ruleset. Growing Board is a distinct game mode
     * with calibrated board stages, scoring, and tile economy, so it intentionally does not
     * inherit mechanics from other rulesets (such as custom rack sizes, mystery bonuses,
     * opposite-direction words, challenge mode, honor rules, clocks, or shifty shifts) —
     * only the player's language/dictionary selection is carried over.
     */
    fun buildBalancedRuleset(
        mode: GrowingBoardMode,
        hardModeDecay: Boolean = false,
        languageCodes: List<String> = listOf("en"),
        lexiconRefs: List<LexiconRef> = emptyList(),
        splitDigraphsInMixedLanguage: Boolean = true,
        decayStyle: DecayStyle? = null
    ): Ruleset {
        val resolvedDecay = resolveDecayStyle(hardModeDecay, decayStyle)
        val initialStage = STAGES.first()
        val rulesetName = when (resolvedDecay) {
            DecayStyle.NONE -> "Growing Board"
            DecayStyle.OUTER_RING -> "Growing Board Hard"
            DecayStyle.CHASE -> "Growing Board Chase"
        }
        return Ruleset(
            id = "growing_board_${storageSlotKey(mode, resolvedDecay)}",
            name = rulesetName,
            boardWidth = initialStage.boardSize,
            boardHeight = initialStage.boardSize,
            topology = BoardTopology(),
            bonusLayout = BonusLayoutSpec(),
            languageCodes = languageCodes.ifEmpty { listOf("en") },
            lexiconRefs = lexiconRefs,
            splitDigraphsInMixedLanguage = splitDigraphsInMixedLanguage,
            autoScaleTileBag = false,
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
        mode: GrowingBoardMode,
        baseRuleset: Ruleset,
        seats: List<PlayerSeat>,
        showAllRacks: Boolean = false,
        hardModeDecay: Boolean = false,
        lexicon: CompositeLexicon? = null,
        rng: Random = Random.Default,
        decayStyle: DecayStyle? = null
    ): GrowingBoardSession {
        require(seats.isNotEmpty()) { "Growing Board requires at least 1 seat" }
        val resolvedDecay = resolveDecayStyle(hardModeDecay, decayStyle)
        val effectiveHardDecay = resolvedDecay != DecayStyle.NONE
        val effectiveSeats = when (mode) {
            GrowingBoardMode.SOLO -> listOf(seats.first().copy(seatIndex = 0))
            GrowingBoardMode.COOPERATIVE -> {
                require(seats.size in 2..4) { "COOPERATIVE requires 2 to 4 players" }
                require(seats.none { it.kind == PlayerKind.AI }) { "Bots are not allowed in Cooperative Growing Board" }
                seats.mapIndexed { idx, s -> s.copy(seatIndex = idx) }
            }
            GrowingBoardMode.COMPETITIVE -> {
                require(seats.size in 2..4) { "COMPETITIVE requires 2 to 4 players" }
                seats.mapIndexed { idx, s -> s.copy(seatIndex = idx) }
            }
        }

        val initialStage = STAGES.first()
        val cleanRuleset = buildBalancedRuleset(
            mode = mode,
            hardModeDecay = effectiveHardDecay,
            languageCodes = baseRuleset.languageCodes,
            lexiconRefs = baseRuleset.lexiconRefs,
            splitDigraphsInMixedLanguage = baseRuleset.splitDigraphsInMixedLanguage,
            decayStyle = resolvedDecay
        )

        val baseDist = LanguageRegistry.mergeLanguages(
            languageCodes = cleanRuleset.languageCodes,
            splitDigraphs = cleanRuleset.splitDigraphsInMixedLanguage && cleanRuleset.languageCodes.size > 1
        )
        val langScale = languageThresholdMultiplier(baseDist)

        // Scale initial shared bag gently with extra seats (+4 bag buffer per additional player)
        val initialTileCount = initialStage.bagTilesAdded + (effectiveSeats.size - 1) * (cleanRuleset.rackSize + 4)
        val (allTiles, nextId) = generateTileBatch(baseDist, initialTileCount, startTileId = 1, rng = rng)
        val remainingBag = allTiles.toMutableList()
        val racks = LinkedHashMap<Int, List<Tile>>()
        for (seat in effectiveSeats) {
            racks[seat.seatIndex] = drawBalancedOpeningRack(remainingBag, cleanRuleset.rackSize, rng)
        }
        val slots = mapOf(
            SHARED_SLOT_KEY to BoardSlotState(
                board = createInitialFiveByFiveBoard(),
                stageIndex = 0,
                tileBag = remainingBag.toList(),
                nextTileId = nextId
            )
        )

        val initSeatDecay = if (effectiveHardDecay) {
            effectiveSeats.associate { it.seatIndex to INITIAL_DECAY_SECONDS }
        } else {
            emptyMap()
        }
        val initSeatGrace = if (effectiveHardDecay) {
            effectiveSeats.associate { it.seatIndex to 0 }
        } else {
            emptyMap()
        }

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
            hardModeDecay = effectiveHardDecay,
            decayStyle = resolvedDecay,
            decaySecondsRemaining = if (effectiveHardDecay) INITIAL_DECAY_SECONDS else 0,
            seatDecaySeconds = initSeatDecay,
            seatDecayGraceSeconds = initSeatGrace,
            seatDecayRingsLost = effectiveSeats.associate { it.seatIndex to 0 },
            seatCenterDecayRadius = effectiveSeats.associate { it.seatIndex to 0 },
            peakBoardSize = INITIAL_BOARD_SIZE,
            languageThresholdScale = langScale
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
            turnHistory = slot.turnHistory,
            status = if (session.isFinished || slot.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS
        )
    }

    fun previewPlay(
        session: GrowingBoardSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        blankExchanges: List<BlankExchange> = emptyList(),
        maskMysteryBonuses: Boolean = false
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
        val raw = MatchEngine.previewPlay(
            synthetic,
            seatIndex,
            TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
            lexicon
        )
        if (raw is MatchEngine.MovePreviewResult.Valid) {
            val bonuses = computePlayBonuses(session, seatIndex, placements, raw.formedWords)
            val extraPts = bonuses.edgeSaveScore + bonuses.underdogScore + bonuses.fullSpanScore
            if (extraPts > 0) {
                return raw.copy(totalScore = raw.totalScore + extraPts)
            }
        }
        return raw
    }

    private fun computePlayBonuses(
        session: GrowingBoardSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        formedWords: List<FormedWord>
    ): PlayBonusSummary {
        val slot = session.sharedSlot()
        val touchedCoords = buildSet {
            placements.forEach { add(it.coord) }
            formedWords.forEach { fw -> fw.coords.forEach { add(it) } }
        }
        var edgeSaveScore = 0
        var edgeSaveSeconds = 0
        if (session.hardModeDecay) {
            val dangerRing = outerActiveRingCoordsForSeat(session, seatIndex)
            if (touchedCoords.any { it in dangerRing }) {
                edgeSaveScore = EDGE_SAVE_SCORE_BONUS
                edgeSaveSeconds = EDGE_SAVE_DECAY_BONUS_SECONDS
            }
        }
        var underdogScore = 0
        val ringsBehind = competitiveRingsBehindLeader(session, seatIndex)
        if (ringsBehind > 0) {
            val unlocked = session.unlockedSizeForSeat(seatIndex)
            if (touchedCoords.any { isCoordOnSeatOuterRing(slot.board.width, unlocked, it) }) {
                underdogScore = ringsBehind * UNDERDOG_BONUS_PER_RING
            }
        }
        val longestWordLen = formedWords.maxOfOrNull { it.coords.size } ?: 0
        val seatPlayableSize = if (session.mode == GrowingBoardMode.COMPETITIVE) {
            session.unlockedSizeForSeat(seatIndex)
        } else {
            slot.activePlayableSize
        }
        // 5×5 Full-Span mini-bingo: 7-letter bingos are physically impossible on 5×5
        val fullSpanScore = if (seatPlayableSize == INITIAL_BOARD_SIZE && longestWordLen >= INITIAL_BOARD_SIZE) {
            FIVE_BY_FIVE_FULL_SPAN_SCORE_BONUS
        } else {
            0
        }
        // Hard Mode Word-Length Time Bonus: reward spotting longer words over rapid 2-letter spam
        val wordLengthSeconds = if (session.hardModeDecay) {
            when {
                longestWordLen >= 6 -> WORD_LENGTH_TIME_BONUS_6_PLUS
                longestWordLen == 5 -> WORD_LENGTH_TIME_BONUS_5
                else -> 0
            }
        } else {
            0
        }
        return PlayBonusSummary(
            edgeSaveScore = edgeSaveScore,
            edgeSaveSeconds = edgeSaveSeconds,
            underdogScore = underdogScore,
            fullSpanScore = fullSpanScore,
            wordLengthSeconds = wordLengthSeconds
        )
    }

    fun applyPlay(
        session: GrowingBoardSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default,
        blankExchanges: List<BlankExchange> = emptyList()
    ): Pair<GrowingBoardSession, TurnRecord>? {
        val preview = previewPlay(session, seatIndex, placements, lexicon, blankExchanges) as? MatchEngine.MovePreviewResult.Valid
            ?: return null
        val playBonuses = computePlayBonuses(session, seatIndex, placements, preview.formedWords)

        var slot = session.sharedSlot()
        val baseRack = session.racks[seatIndex].orEmpty()
        val (boardAfterSteals, rack) = if (blankExchanges.isNotEmpty()) {
            MatchEngine.applyBlankExchanges(slot.board, baseRack, blankExchanges) ?: return null
        } else {
            slot.board to baseRack
        }
        val rackById = rack.associateBy { it.id }

        val updatedTiles = boardAfterSteals.placedTiles.toMutableMap()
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
            action = TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
            formedWords = preview.formedWords,
            scoreDelta = preview.totalScore,
            timestampEpochMs = CorePlatform.currentTimeMillis()
        )

        slot = slot.copy(
            board = boardAfterSteals.copy(placedTiles = updatedTiles),
            turnHistory = slot.turnHistory + record,
            consecutiveSwaps = 0,
            seatConsecutiveSwaps = slot.seatConsecutiveSwaps + (seatIndex to 0)
        )

        var updatedScores = session.scores + (seatIndex to ((session.scores[seatIndex] ?: 0) + preview.totalScore))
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
        var seatPersonalDecayLost = session.seatDecayRingsLost[seatIndex] ?: 0
        var totalTilesAdded = 0
        var lastRewardType: StageRewardType? = null
        var boardExpanded = false
        var boardSizeExpansions = 0
        var frontierBonusScore = 0

        // Check point thresholds — supports multi-stage jumps on huge plays!
        while (true) {
            val nextStage = STAGES.getOrNull(seatStageIdx + 1) ?: break
            val activeInset = when {
                session.isChaseDecay -> session.centerDecayRadiusForSeat(seatIndex)
                session.mode == GrowingBoardMode.COMPETITIVE -> seatPersonalDecayLost
                else -> slot.decayedRingInset
            }
            val threshold = effectiveStageThreshold(
                stage = nextStage,
                mode = session.mode,
                seatCount = session.seats.size,
                decayedRingInset = activeInset,
                languageScale = session.languageThresholdScale
            )
            if (effectiveScore < threshold) break
            seatStageIdx = nextStage.stageIndex
            lastRewardType = nextStage.rewardType

            if (seatStageIdx > slot.stageIndex) {
                when (nextStage.rewardType) {
                    StageRewardType.BOARD_SIZE -> {
                        if (session.mode == GrowingBoardMode.COMPETITIVE && !session.isChaseDecay && seatPersonalDecayLost > 0) {
                            seatPersonalDecayLost--
                        }
                        if (!session.isChaseDecay && slot.decayedRingInset > 0) {
                            // Reclaim the innermost decayed ring while keeping any coordinates where
                            // placed tiles decayed away permanently replaced by BLOCKED squares.
                            val reclaimedInset = slot.decayedRingInset - 1
                            val reclaimedBoard = reclaimDecayedRing(
                                board = slot.board,
                                ringInset = reclaimedInset,
                                permanentlyBlockedCoords = slot.decayedTileCoords,
                                stageIndex = nextStage.stageIndex
                            )
                            slot = slot.copy(
                                board = reclaimedBoard,
                                stageIndex = nextStage.stageIndex,
                                decayedRingInset = reclaimedInset
                            )
                        } else {
                            // Expand physical shared board outward by +1 ring (+2 width/height)
                            val expandedBoard = if (slot.board.width < MAX_BOARD_SIZE) {
                                expandBoardRing(slot.board, nextStage.stageIndex)
                            } else {
                                slot.board
                            }
                            val didGrow = expandedBoard.width > slot.board.width
                            val shiftedHistory = if (didGrow) {
                                slot.turnHistory.map { shiftTurnRecord(it, 1, 1) }
                            } else {
                                slot.turnHistory
                            }
                            val shiftedDecayedTiles = if (didGrow) {
                                slot.decayedTileCoords.mapTo(LinkedHashSet()) { c -> Coord(c.x + 1, c.y + 1) }
                            } else {
                                slot.decayedTileCoords
                            }
                            slot = slot.copy(
                                board = expandedBoard,
                                stageIndex = nextStage.stageIndex,
                                turnHistory = shiftedHistory,
                                decayedTileCoords = shiftedDecayedTiles
                            )
                        }
                        boardExpanded = true
                        boardSizeExpansions++
                    }
                    StageRewardType.TILES -> {
                        val refillCount = session.effectiveRefillTiles(nextStage)
                        val (addedBatch, nextId) = generateBalancedRefillBatch(
                            distribution = baseDist,
                            count = refillCount,
                            startTileId = slot.nextTileId,
                            existingBag = slot.tileBag,
                            guaranteeBlank = shouldGuaranteeBlankOnRefill(nextStage.stageIndex),
                            rng = rng
                        )
                        val combinedBag = (slot.tileBag + addedBatch).shuffled(rng)
                        slot = slot.copy(
                            stageIndex = nextStage.stageIndex,
                            tileBag = combinedBag,
                            nextTileId = nextId
                        )
                        totalTilesAdded += refillCount
                    }
                    StageRewardType.START -> {
                        slot = slot.copy(stageIndex = nextStage.stageIndex)
                    }
                }
            } else {
                // Competitive catch-up milestone: physical board/stage already reached by a leader;
                // unlock boundary if BOARD_SIZE, or add seat-scaled refill if TILES.
                if (nextStage.rewardType == StageRewardType.TILES && nextStage.bagTilesAdded > 0) {
                    val catchUpTiles = effectiveCompetitiveCatchUpTiles(nextStage.bagTilesAdded, session.seats.size)
                    val (addedBatch, nextId) = generateBalancedRefillBatch(
                        distribution = baseDist,
                        count = catchUpTiles,
                        startTileId = slot.nextTileId,
                        existingBag = slot.tileBag,
                        guaranteeBlank = false,
                        rng = rng
                    )
                    val combinedBag = (slot.tileBag + addedBatch).shuffled(rng)
                    slot = slot.copy(
                        tileBag = combinedBag,
                        nextTileId = nextId
                    )
                    totalTilesAdded += catchUpTiles
                } else if (nextStage.rewardType == StageRewardType.BOARD_SIZE) {
                    if (!session.isChaseDecay && seatPersonalDecayLost > 0) {
                        seatPersonalDecayLost--
                    }
                    boardExpanded = true
                    boardSizeExpansions++
                    if (countClaimedCornersOnRing(slot.board, nextStage.boardSize) >= 2) {
                        frontierBonusScore += FRONTIER_UNLOCK_BONUS
                    }
                }
            }
        }

        // Apply Frontier Unlock Bonus (when trailing player unlocks a ring whose corner bonuses were already claimed)
        val finalRecord = if (frontierBonusScore > 0) {
            updatedScores = updatedScores + (seatIndex to ((updatedScores[seatIndex] ?: 0) + frontierBonusScore))
            val updatedRec = record.copy(scoreDelta = record.scoreDelta + frontierBonusScore)
            if (slot.turnHistory.isNotEmpty()) {
                slot = slot.copy(turnHistory = slot.turnHistory.dropLast(1) + updatedRec)
            }
            updatedRec
        } else {
            record
        }

        val updatedPlayerStages = when (session.mode) {
            GrowingBoardMode.COMPETITIVE -> session.playerStages + (seatIndex to seatStageIdx)
            GrowingBoardMode.SOLO, GrowingBoardMode.COOPERATIVE ->
                session.seats.associate { it.seatIndex to slot.stageIndex }
        }
        val updatedSeatDecayRingsLost = if (session.mode == GrowingBoardMode.COMPETITIVE) {
            session.seatDecayRingsLost + (seatIndex to seatPersonalDecayLost)
        } else {
            session.seatDecayRingsLost
        }

        val endPersonalSize = if (session.mode == GrowingBoardMode.COMPETITIVE) {
            val stageSize = STAGES[seatStageIdx].boardSize
            if (session.isChaseDecay) {
                val centerRadius = session.seatCenterDecayRadius[seatIndex] ?: 0
                if (centerRadius > stageSize / 2) 0 else stageSize
            } else {
                (stageSize - seatPersonalDecayLost * 2).coerceAtLeast(0)
            }
        } else {
            STAGES[seatStageIdx].boardSize
        }
        val endUnlockedSize = minOf(endPersonalSize, slot.activePlayableSize).coerceAtLeast(0)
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

        // Hard Mode Decay: diminishing score time gain (capped at 25s) + word-length bonus + Edge Save (+4s) + Expansion (+12s), banked up to 120s
        val expansionBonusSec = if (session.hardModeDecay) boardSizeExpansions * BOARD_EXPANSION_DECAY_BONUS_SECONDS else 0
        val finalBonuses = playBonuses.copy(
            expansionBonusSeconds = expansionBonusSec,
            frontierBonusScore = frontierBonusScore
        )
        val prevActorDecaySec = session.decaySecondsForSeat(seatIndex)
        val updatedActorDecaySec = if (session.hardModeDecay) {
            val scoreTimeGain = computePlayDecayTimeGain(finalRecord.scoreDelta, seatStageIdx)
            val totalGain = scoreTimeGain +
                finalBonuses.wordLengthSeconds +
                finalBonuses.edgeSaveSeconds +
                finalBonuses.expansionBonusSeconds
            (prevActorDecaySec + totalGain).coerceIn(1, MAX_DECAY_SECONDS)
        } else {
            0
        }
        val updatedSeatDecaySec = if (session.hardModeDecay) {
            session.seatDecaySeconds + (seatIndex to updatedActorDecaySec)
        } else {
            session.seatDecaySeconds
        }
        val updatedSeatGraceSec = if (session.hardModeDecay) {
            session.seatDecayGraceSeconds + (seatIndex to 0)
        } else {
            session.seatDecayGraceSeconds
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
                lastPlayBonus = finalBonuses.takeIf { it.hasAnyBonus },
                decaySecondsRemaining = updatedActorDecaySec,
                decayGraceSecondsRemaining = 0,
                seatDecaySeconds = updatedSeatDecaySec,
                seatDecayGraceSeconds = updatedSeatGraceSec,
                seatDecayRingsLost = updatedSeatDecayRingsLost,
                peakBoardSize = maxOf(session.peakBoardSize, slot.activePlayableSize)
            ),
            previousSeatIndex = seatIndex,
            lexicon = lexicon
        )
        return nextSession to finalRecord
    }

    /**
     * Advances the Hard Mode decay timer by [elapsedSeconds] (typically 1 second per tick).
     * In Competitive mode, ticks only the active seat's independent personal timer and decays only
     * that seat's personal unlocked boundary on timeout. In Solo/Co-op, ticks the shared timer.
     */
    fun tickDecayTimer(
        session: GrowingBoardSession,
        lexicon: CompositeLexicon,
        elapsedSeconds: Int = 1
    ): GrowingBoardSession {
        if (!session.hardModeDecay || session.isFinished || elapsedSeconds <= 0) return session
        val activeSeat = session.activeSeatIndex
        val currentGrace = session.decayGraceSecondsForSeat(activeSeat)
        val currentSec = session.decaySecondsForSeat(activeSeat)

        if (currentGrace > 0) {
            if (elapsedSeconds <= currentGrace) {
                val nextGrace = currentGrace - elapsedSeconds
                return session.copy(
                    decayGraceSecondsRemaining = nextGrace,
                    seatDecayGraceSeconds = if (session.mode == GrowingBoardMode.COMPETITIVE) {
                        session.seatDecayGraceSeconds + (activeSeat to nextGrace)
                    } else {
                        session.seatDecayGraceSeconds
                    }
                )
            }
            val overflow = elapsedSeconds - currentGrace
            val clearedGrace = session.copy(
                decayGraceSecondsRemaining = 0,
                seatDecayGraceSeconds = if (session.mode == GrowingBoardMode.COMPETITIVE) {
                    session.seatDecayGraceSeconds + (activeSeat to 0)
                } else {
                    session.seatDecayGraceSeconds
                }
            )
            return tickDecayTimer(
                session = clearedGrace,
                lexicon = lexicon,
                elapsedSeconds = overflow
            )
        }

        val remaining = currentSec - elapsedSeconds
        if (remaining > 0) {
            return session.copy(
                decaySecondsRemaining = remaining,
                seatDecaySeconds = if (session.mode == GrowingBoardMode.COMPETITIVE) {
                    session.seatDecaySeconds + (activeSeat to remaining)
                } else {
                    session.seatDecaySeconds
                }
            )
        }
        val decayed = when {
            session.isChaseDecay && session.mode == GrowingBoardMode.COMPETITIVE ->
                decayCompetitiveSeatCenterRing(session, activeSeat, lexicon)
            session.isChaseDecay ->
                decayCenterRing(session, lexicon)
            session.mode == GrowingBoardMode.COMPETITIVE ->
                decayCompetitiveSeatRing(session, activeSeat, lexicon)
            else ->
                decayOuterRing(session, lexicon)
        }
        // Time past the ring decay still counts against the same seat's fresh timer, as one-second
        // ticks would. Stop when the turn passes or the match ends.
        val leftover = -remaining
        val timerAfter = decayed.decaySecondsForSeat(activeSeat) + decayed.decayGraceSecondsForSeat(activeSeat)
        if (leftover > 0 && !decayed.isFinished && decayed.activeSeatIndex == activeSeat && timerAfter > 0) {
            return tickDecayTimer(decayed, lexicon, leftover)
        }
        return decayed
    }

    /**
     * Decays only [seatIndex]'s independent outer boundary ring in Competitive Hard Mode so one
     * player's timeout never punishes opponents' timers or unlocked rings.
     */
    private fun decayCompetitiveSeatRing(
        session: GrowingBoardSession,
        seatIndex: Int,
        lexicon: CompositeLexicon
    ): GrowingBoardSession {
        if (session.isFinished) return session
        val oldPersonalSize = session.unlockedSizeForSeat(seatIndex)
        val prevLost = session.seatDecayRingsLost[seatIndex] ?: 0

        if (oldPersonalSize <= MIN_DECAY_BOARD_SIZE) {
            val baseSize = session.currentStageForSeat(seatIndex).boardSize
            val collapseLost = maxOf(prevLost + 1, (baseSize + 1) / 2)
            val collapsedSession = session.copy(
                decaySecondsRemaining = 0,
                decayGraceSecondsRemaining = 0,
                seatDecaySeconds = session.seatDecaySeconds + (seatIndex to 0),
                seatDecayGraceSeconds = session.seatDecayGraceSeconds + (seatIndex to 0),
                seatDecayRingsLost = session.seatDecayRingsLost + (seatIndex to collapseLost),
                decayRingsLost = session.decayRingsLost + 1,
                lastExpansionEvent = null,
                lastPlayBonus = null,
                lastDecayEvent = DecayEvent(
                    fromSize = oldPersonalSize,
                    toSize = 0,
                    fallenTilesCount = 0,
                    collapsed = true
                )
            )
            return advanceTurnAndCheckLegalMoves(collapsedSession, seatIndex, lexicon)
        }

        val newLost = prevLost + 1
        val newPersonalSize = (oldPersonalSize - 2).coerceAtLeast(0)
        val resetSec = decayResetSecondsForSize(newPersonalSize)
        val updatedSession = session.copy(
            decaySecondsRemaining = resetSec,
            decayGraceSecondsRemaining = DECAY_GRACE_SECONDS,
            seatDecaySeconds = session.seatDecaySeconds + (seatIndex to resetSec),
            seatDecayGraceSeconds = session.seatDecayGraceSeconds + (seatIndex to DECAY_GRACE_SECONDS),
            seatDecayRingsLost = session.seatDecayRingsLost + (seatIndex to newLost),
            decayRingsLost = session.decayRingsLost + 1,
            lastExpansionEvent = null,
            lastPlayBonus = null,
            lastDecayEvent = DecayEvent(
                fromSize = oldPersonalSize,
                toSize = newPersonalSize,
                fallenTilesCount = 0,
                collapsed = false
            )
        )
        return refreshLegalMoveState(updatedSession, lexicon)
    }

    /**
     * Decays only [seatIndex]'s personal center void outward by +1 ring in Competitive Chase mode,
     * leaving opponents' boards and timers untouched.
     */
    private fun decayCompetitiveSeatCenterRing(
        session: GrowingBoardSession,
        seatIndex: Int,
        lexicon: CompositeLexicon
    ): GrowingBoardSession {
        if (session.isFinished) return session
        val unlockedSize = session.unlockedSizeForSeat(seatIndex)
        val prevRadius = session.seatCenterDecayRadius[seatIndex] ?: 0
        val prevVoidSize = if (prevRadius <= 0) 0 else prevRadius * 2 - 1
        val prevLost = session.seatDecayRingsLost[seatIndex] ?: 0
        val maxRadius = (unlockedSize - 1) / 2

        if (unlockedSize <= 0 || prevRadius >= maxRadius) {
            val collapseRadius = maxOf(prevRadius + 1, maxRadius + 1)
            val collapsedSession = session.copy(
                decaySecondsRemaining = 0,
                decayGraceSecondsRemaining = 0,
                seatDecaySeconds = session.seatDecaySeconds + (seatIndex to 0),
                seatDecayGraceSeconds = session.seatDecayGraceSeconds + (seatIndex to 0),
                seatDecayRingsLost = session.seatDecayRingsLost + (seatIndex to (prevLost + 1)),
                seatCenterDecayRadius = session.seatCenterDecayRadius + (seatIndex to collapseRadius),
                decayRingsLost = session.decayRingsLost + 1,
                lastExpansionEvent = null,
                lastPlayBonus = null,
                lastDecayEvent = DecayEvent(
                    fromSize = prevVoidSize,
                    toSize = unlockedSize,
                    fallenTilesCount = 0,
                    collapsed = true,
                    isChase = true
                )
            )
            return advanceTurnAndCheckLegalMoves(collapsedSession, seatIndex, lexicon)
        }

        val newRadius = prevRadius + 1
        val newVoidSize = newRadius * 2 - 1
        val resetSec = decayResetSecondsForSize(unlockedSize)
        val updatedSession = session.copy(
            decaySecondsRemaining = resetSec,
            decayGraceSecondsRemaining = DECAY_GRACE_SECONDS,
            seatDecaySeconds = session.seatDecaySeconds + (seatIndex to resetSec),
            seatDecayGraceSeconds = session.seatDecayGraceSeconds + (seatIndex to DECAY_GRACE_SECONDS),
            seatDecayRingsLost = session.seatDecayRingsLost + (seatIndex to (prevLost + 1)),
            seatCenterDecayRadius = session.seatCenterDecayRadius + (seatIndex to newRadius),
            decayRingsLost = session.decayRingsLost + 1,
            lastExpansionEvent = null,
            lastPlayBonus = null,
            lastDecayEvent = DecayEvent(
                fromSize = prevVoidSize,
                toSize = newVoidSize,
                fallenTilesCount = 0,
                collapsed = false,
                isChase = true
            )
        )
        return refreshLegalMoveState(updatedSession, lexicon)
    }

    /**
     * Returns the coordinates at Chebyshev distance [radius] from the center of a square
     * [boardSize]×[boardSize] board (`radius = 0` is the 1×1 center square, `radius = 1` is the 3×3 ring, etc.).
     */
    fun centerRingCoords(boardSize: Int, radius: Int): Set<Coord> {
        if (boardSize <= 0 || radius < 0) return emptySet()
        val mid = boardSize / 2
        if (radius > mid) return emptySet()
        if (radius == 0) return setOf(Coord(mid, mid))
        val minIdx = mid - radius
        val maxIdx = mid + radius
        val coords = LinkedHashSet<Coord>()
        for (y in minIdx..maxIdx) {
            for (x in minIdx..maxIdx) {
                if (x == minIdx || x == maxIdx || y == minIdx || y == maxIdx) {
                    coords += Coord(x, y)
                }
            }
        }
        return coords
    }

    /**
     * Computes a [StartZone] covering the unblocked ring immediately outside a decayed center
     * of [decayedCenterRadius] so Turn 1 (or a reset empty board) remains playable in Chase mode.
     */
    fun chaseStartZone(boardSize: Int, decayedCenterRadius: Int): StartZone {
        val mid = boardSize / 2
        val r = decayedCenterRadius.coerceIn(0, mid)
        if (r == 0) return StartZone(mid..mid, mid..mid)
        val excluded = LinkedHashSet<Coord>()
        for (y in (mid - r + 1)..(mid + r - 1)) {
            for (x in (mid - r + 1)..(mid + r - 1)) {
                excluded += Coord(x, y)
            }
        }
        return StartZone((mid - r)..(mid + r), (mid - r)..(mid + r), excluded)
    }

    /**
     * Returns the next active ring scheduled to decay for [seatIndex]:
     * - In Outer-Ring Hard Mode: the outermost playable perimeter ring.
     * - In Chase Hard Mode: the innermost active ring immediately surrounding the center void.
     */
    fun outerActiveRingCoordsForSeat(session: GrowingBoardSession, seatIndex: Int): Set<Coord> {
        val slot = session.sharedSlot()
        if (session.isChaseDecay) {
            val unlocked = session.unlockedSizeForSeat(seatIndex)
            if (slot.isFinished || unlocked <= 0) return emptySet()
            val radius = session.centerDecayRadiusForSeat(seatIndex)
            val maxRadius = (unlocked - 1) / 2
            if (radius > maxRadius) return emptySet()
            return centerRingCoords(slot.board.width, radius)
        }
        if (session.mode != GrowingBoardMode.COMPETITIVE) {
            return outerActiveRingCoords(slot)
        }
        val unlocked = session.unlockedSizeForSeat(seatIndex)
        if (slot.isFinished || unlocked <= 0) return emptySet()
        val margin = ((slot.board.width - unlocked) / 2).coerceAtLeast(0)
        val minIdx = margin
        val maxIdx = slot.board.width - 1 - margin
        if (minIdx > maxIdx) return emptySet()
        val coords = LinkedHashSet<Coord>()
        for (y in minIdx..maxIdx) {
            for (x in minIdx..maxIdx) {
                if (x == minIdx || x == maxIdx || y == minIdx || y == maxIdx) {
                    coords += Coord(x, y)
                }
            }
        }
        return coords
    }

    /**
     * Returns the coordinates on the outermost active playable ring (the squares that will
     * decay into blocking tiles when the Hard Mode decay timer reaches 0).
     */
    fun outerActiveRingCoords(slot: BoardSlotState): Set<Coord> {
        if (slot.isFinished || slot.activePlayableSize <= 0) return emptySet()
        val inset = slot.decayedRingInset
        val minIdx = inset
        val maxIdx = slot.board.width - 1 - inset
        if (minIdx > maxIdx) return emptySet()
        val coords = LinkedHashSet<Coord>()
        for (y in minIdx..maxIdx) {
            for (x in minIdx..maxIdx) {
                if (x == minIdx || x == maxIdx || y == minIdx || y == maxIdx) {
                    coords += Coord(x, y)
                }
            }
        }
        return coords
    }

    /**
     * Returns every coordinate that has been turned into a decayed blocking square — outer decayed
     * rings, Chase center-void squares, and any coordinates where placed tiles decayed away permanently.
     */
    fun decayedBlockedCoords(slot: BoardSlotState): Set<Coord> {
        val board = slot.board
        val inset = slot.decayedRingInset
        val centerRadius = slot.decayedCenterRadius
        val coords = LinkedHashSet<Coord>(slot.decayedTileCoords)
        if (inset > 0) {
            val minIdx = inset
            val maxIdx = board.width - 1 - inset
            for (y in 0 until board.height) {
                for (x in 0 until board.width) {
                    if (x < minIdx || x > maxIdx || y < minIdx || y > maxIdx) {
                        val c = Coord(x, y)
                        if (board.isBlocked(c)) coords += c
                    }
                }
            }
        }
        if (centerRadius > 0) {
            val mid = board.width / 2
            for (y in 0 until board.height) {
                for (x in 0 until board.width) {
                    if (maxOf(kotlin.math.abs(x - mid), kotlin.math.abs(y - mid)) < centerRadius) {
                        val c = Coord(x, y)
                        if (board.isBlocked(c)) coords += c
                    }
                }
            }
        }
        return coords
    }

    /**
     * Seat-aware decayed blocking coordinates (includes personal Chase center void in Competitive mode).
     */
    fun decayedBlockedCoordsForSeat(session: GrowingBoardSession, seatIndex: Int): Set<Coord> {
        val slot = session.sharedSlot()
        val base = decayedBlockedCoords(slot)
        if (!session.isChaseDecay || session.mode != GrowingBoardMode.COMPETITIVE) return base
        val personalRadius = session.centerDecayRadiusForSeat(seatIndex)
        if (personalRadius <= 0) return base
        val coords = LinkedHashSet<Coord>(base)
        val board = slot.board
        val mid = board.width / 2
        for (y in 0 until board.height) {
            for (x in 0 until board.width) {
                if (maxOf(kotlin.math.abs(x - mid), kotlin.math.abs(y - mid)) < personalRadius) {
                    coords += Coord(x, y)
                }
            }
        }
        return coords
    }

    /**
     * Immediately expands the Chase center void outward by +1 ring (1×1 center -> 3×3 -> 5×5 -> ...).
     * Every square on that ring becomes [BonusSquareType.BLOCKED] and any tiles sitting on it are
     * permanently voided. Collapses the board when the center void swallows the outermost ring.
     */
    fun decayCenterRing(
        session: GrowingBoardSession,
        lexicon: CompositeLexicon
    ): GrowingBoardSession {
        if (session.isFinished) return session
        val slot = session.sharedSlot()
        val oldBoard = slot.board
        val mid = oldBoard.width / 2
        val radius = slot.decayedCenterRadius
        val prevVoidSize = slot.decayedCenterSize

        if (radius >= mid) {
            val lostCoords = oldBoard.placedTiles.keys.toSet()
            val lostCount = lostCoords.size
            val allBlockedBonuses = LinkedHashMap<Coord, BonusSquareType>(oldBoard.width * oldBoard.height)
            for (y in 0 until oldBoard.height) {
                for (x in 0 until oldBoard.width) {
                    allBlockedBonuses[Coord(x, y)] = BonusSquareType.BLOCKED
                }
            }
            val collapsedBoard = oldBoard.copy(
                bonusSquares = allBlockedBonuses,
                placedTiles = emptyMap()
            )
            val collapsedSlot = slot.copy(
                board = collapsedBoard,
                isFinished = true,
                decayedCenterRadius = mid + 1,
                decayedTileCoords = slot.decayedTileCoords + lostCoords
            )
            return session.copy(
                slots = mapOf(SHARED_SLOT_KEY to collapsedSlot),
                isFinished = true,
                activePlayerHasWordPlay = false,
                decaySecondsRemaining = 0,
                decayGraceSecondsRemaining = 0,
                decayRingsLost = session.decayRingsLost + 1,
                voidedTilesCount = session.voidedTilesCount + lostCount,
                lastExpansionEvent = null,
                lastPlayBonus = null,
                lastDecayEvent = DecayEvent(
                    fromSize = prevVoidSize,
                    toSize = oldBoard.width,
                    fallenTilesCount = lostCount,
                    collapsed = true,
                    isChase = true
                )
            )
        }

        val (rawDecayedBoard, fallenCount, fallenCoords) = decayBoardCenterRingInPlace(oldBoard, radius)
        val newRadius = radius + 1
        val decayedBoard = if (rawDecayedBoard.placedTiles.isEmpty()) {
            rawDecayedBoard.copy(startZone = chaseStartZone(rawDecayedBoard.width, newRadius))
        } else {
            rawDecayedBoard
        }
        val newVoidSize = newRadius * 2 - 1
        val updatedSlot = slot.copy(
            board = decayedBoard,
            decayedCenterRadius = newRadius,
            decayedTileCoords = slot.decayedTileCoords + fallenCoords
        )
        val updatedSession = session.copy(
            slots = mapOf(SHARED_SLOT_KEY to updatedSlot),
            decaySecondsRemaining = decayResetSecondsForSize(updatedSlot.activePlayableSize),
            decayGraceSecondsRemaining = DECAY_GRACE_SECONDS,
            decayRingsLost = session.decayRingsLost + 1,
            voidedTilesCount = session.voidedTilesCount + fallenCount,
            lastExpansionEvent = null,
            lastPlayBonus = null,
            lastDecayEvent = DecayEvent(
                fromSize = prevVoidSize,
                toSize = newVoidSize,
                fallenTilesCount = fallenCount,
                collapsed = false,
                isChase = true
            )
        )
        return refreshLegalMoveState(updatedSession, lexicon)
    }

    /**
     * Decays center ring [radius] in-place (`radius = 0` is 1×1 center, `radius = 1` is 3×3 ring, etc.)
     * by voiding any placed tiles on that ring and turning every square on that ring into [BonusSquareType.BLOCKED].
     */
    fun decayBoardCenterRingInPlace(board: Board, radius: Int = 0): Triple<Board, Int, Set<Coord>> {
        val ringCoords = centerRingCoords(board.width, radius)
        if (ringCoords.isEmpty()) return Triple(board, 0, emptySet())

        val fallenTileCoords = LinkedHashSet<Coord>()
        val keptTiles = LinkedHashMap<Coord, PlacedTile>(board.placedTiles.size)
        for ((coord, placed) in board.placedTiles) {
            if (coord in ringCoords) {
                fallenTileCoords += coord
            } else {
                keptTiles[coord] = placed
            }
        }

        val updatedBonuses = LinkedHashMap<Coord, BonusSquareType>(board.bonusSquares.size + ringCoords.size)
        updatedBonuses.putAll(board.bonusSquares)
        for (coord in ringCoords) {
            updatedBonuses[coord] = BonusSquareType.BLOCKED
        }

        val decayedBoard = board.copy(
            bonusSquares = updatedBonuses,
            placedTiles = keptTiles
        )
        return Triple(decayedBoard, fallenTileCoords.size, fallenTileCoords)
    }

    /**
     * Immediately decays the outermost active ring of the shared board (Hard Mode decay).
     * Every square on that ring becomes a [BonusSquareType.BLOCKED] obstacle tile, and any
     * letter tiles sitting on that ring are permanently voided (replaced by blocking tiles
     * and never returned to the bag). Physical board dimensions stay >= [INITIAL_BOARD_SIZE]
     * so decaying a 5×5 board down to a 3×3 playable center or collapsing it never crashes.
     */
    fun decayOuterRing(
        session: GrowingBoardSession,
        lexicon: CompositeLexicon
    ): GrowingBoardSession {
        if (session.isFinished) return session
        val slot = session.sharedSlot()
        val oldBoard = slot.board
        val oldPlayableSize = slot.activePlayableSize

        if (oldPlayableSize <= MIN_DECAY_BOARD_SIZE) {
            val lostCoords = oldBoard.placedTiles.keys.toSet()
            val lostCount = lostCoords.size
            val allBlockedBonuses = LinkedHashMap<Coord, BonusSquareType>(oldBoard.width * oldBoard.height)
            for (y in 0 until oldBoard.height) {
                for (x in 0 until oldBoard.width) {
                    allBlockedBonuses[Coord(x, y)] = BonusSquareType.BLOCKED
                }
            }
            val collapsedBoard = oldBoard.copy(
                bonusSquares = allBlockedBonuses,
                placedTiles = emptyMap()
            )
            val collapsedSlot = slot.copy(
                board = collapsedBoard,
                isFinished = true,
                decayedRingInset = (oldBoard.width + 1) / 2,
                decayedTileCoords = slot.decayedTileCoords + lostCoords
            )
            return session.copy(
                slots = mapOf(SHARED_SLOT_KEY to collapsedSlot),
                isFinished = true,
                activePlayerHasWordPlay = false,
                decaySecondsRemaining = 0,
                decayGraceSecondsRemaining = 0,
                decayRingsLost = session.decayRingsLost + 1,
                voidedTilesCount = session.voidedTilesCount + lostCount,
                lastExpansionEvent = null,
                lastPlayBonus = null,
                lastDecayEvent = DecayEvent(
                    fromSize = oldPlayableSize,
                    toSize = 0,
                    fallenTilesCount = lostCount,
                    collapsed = true
                )
            )
        }

        val (decayedBoard, fallenCount, fallenCoords) = decayBoardRingInPlace(oldBoard, slot.decayedRingInset)
        val newInset = slot.decayedRingInset + 1
        val updatedSlot = slot.copy(
            board = decayedBoard,
            decayedRingInset = newInset,
            decayedTileCoords = slot.decayedTileCoords + fallenCoords
        )
        val updatedSession = session.copy(
            slots = mapOf(SHARED_SLOT_KEY to updatedSlot),
            decaySecondsRemaining = decayResetSecondsForSize(updatedSlot.activePlayableSize),
            decayGraceSecondsRemaining = DECAY_GRACE_SECONDS,
            decayRingsLost = session.decayRingsLost + 1,
            voidedTilesCount = session.voidedTilesCount + fallenCount,
            lastExpansionEvent = null,
            lastPlayBonus = null,
            lastDecayEvent = DecayEvent(
                fromSize = oldPlayableSize,
                toSize = updatedSlot.activePlayableSize,
                fallenTilesCount = fallenCount,
                collapsed = false
            )
        )
        return refreshLegalMoveState(updatedSession, lexicon)
    }

    /**
     * Decays ring [ringInset] in-place by removing any placed tiles on that ring (permanently
     * voiding them) and replacing every square on that ring with [BonusSquareType.BLOCKED].
     * Physical board dimensions remain untouched (>= 5×5), avoiding invalid < 4×4 boards.
     */
    fun decayBoardRingInPlace(board: Board, ringInset: Int = 0): Triple<Board, Int, Set<Coord>> {
        val minIdx = ringInset.coerceAtLeast(0)
        val maxIdx = board.width - 1 - minIdx
        if (minIdx > maxIdx) return Triple(board, 0, emptySet())

        val ringCoords = LinkedHashSet<Coord>()
        for (y in minIdx..maxIdx) {
            for (x in minIdx..maxIdx) {
                if (x == minIdx || x == maxIdx || y == minIdx || y == maxIdx) {
                    ringCoords += Coord(x, y)
                }
            }
        }

        val fallenTileCoords = LinkedHashSet<Coord>()
        val keptTiles = LinkedHashMap<Coord, PlacedTile>(board.placedTiles.size)
        for ((coord, placed) in board.placedTiles) {
            if (coord in ringCoords) {
                fallenTileCoords += coord
            } else {
                keptTiles[coord] = placed
            }
        }

        val updatedBonuses = LinkedHashMap<Coord, BonusSquareType>(board.bonusSquares.size + ringCoords.size)
        updatedBonuses.putAll(board.bonusSquares)
        for (coord in ringCoords) {
            updatedBonuses[coord] = BonusSquareType.BLOCKED
        }

        val decayedBoard = board.copy(
            bonusSquares = updatedBonuses,
            placedTiles = keptTiles
        )
        return Triple(decayedBoard, fallenTileCoords.size, fallenTileCoords)
    }

    /**
     * Reclaims a previously decayed outer ring at [ringInset] during a [StageRewardType.BOARD_SIZE]
     * expansion. Empty decayed squares reopen with fresh ring bonuses, while coordinates in
     * [permanentlyBlockedCoords] (where placed tiles decayed away) remain [BonusSquareType.BLOCKED].
     */
    private fun reclaimDecayedRing(
        board: Board,
        ringInset: Int,
        permanentlyBlockedCoords: Set<Coord>,
        stageIndex: Int
    ): Board {
        val minIdx = ringInset.coerceAtLeast(0)
        val maxIdx = board.width - 1 - minIdx
        if (minIdx > maxIdx) return board

        val updatedBonuses = LinkedHashMap<Coord, BonusSquareType>(board.bonusSquares)
        for (y in minIdx..maxIdx) {
            for (x in minIdx..maxIdx) {
                if (x == minIdx || x == maxIdx || y == minIdx || y == maxIdx) {
                    val c = Coord(x, y)
                    if (c in permanentlyBlockedCoords) {
                        updatedBonuses[c] = BonusSquareType.BLOCKED
                    } else {
                        updatedBonuses.remove(c)
                    }
                }
            }
        }

        val ringSize = maxIdx - minIdx + 1
        val ringBonuses = LinkedHashMap<Coord, BonusSquareType>()
        addOuterRingBonuses(ringBonuses, ringSize, stageIndex)
        for ((localCoord, bonus) in ringBonuses) {
            val boardCoord = Coord(localCoord.x + minIdx, localCoord.y + minIdx)
            if (boardCoord !in permanentlyBlockedCoords) {
                updatedBonuses[boardCoord] = bonus
            }
        }

        return board.copy(bonusSquares = updatedBonuses)
    }

    /**
     * Decays the outer active ring into blocking tiles (`S×S` playable -> `(S-2)×(S-2)` playable)
     * while preserving physical board bounds (>= 5×5). Returns the updated board and fallen tile count.
     */
    fun shrinkBoardRing(board: Board, ringInset: Int = 0): Pair<Board, Int> {
        val (decayed, fallenCount, _) = decayBoardRingInPlace(board, ringInset)
        return decayed to fallenCount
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
        val seatSwaps = slot.consecutiveSwapsForSeat(seatIndex)
        val tableSwapCap = MAX_CONSECUTIVE_SWAPS * session.seats.size.coerceAtLeast(1)
        if (tileIds.isEmpty() ||
            slot.tileBag.isEmpty() ||
            seatSwaps >= MAX_CONSECUTIVE_SWAPS ||
            slot.consecutiveSwaps >= tableSwapCap
        ) {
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
            timestampEpochMs = CorePlatform.currentTimeMillis()
        )

        val updatedSlot = slot.copy(
            tileBag = newBag,
            turnHistory = slot.turnHistory + record,
            consecutiveSwaps = slot.consecutiveSwaps + 1,
            seatConsecutiveSwaps = slot.seatConsecutiveSwaps + (seatIndex to (seatSwaps + 1))
        )

        val getsBreather = session.hardModeDecay &&
            swapQualifiesForDecayBreather(seatSwaps, toReturn.size, slot.tileBag.size)
        val prevActorDecaySec = session.decaySecondsForSeat(seatIndex)
        val updatedActorDecaySec = if (getsBreather) {
            (prevActorDecaySec + SWAP_DECAY_BREATHER_SECONDS).coerceIn(1, MAX_DECAY_SECONDS)
        } else {
            prevActorDecaySec
        }
        val updatedSeatDecaySec = if (session.hardModeDecay) {
            session.seatDecaySeconds + (seatIndex to updatedActorDecaySec)
        } else {
            session.seatDecaySeconds
        }

        val nextSession = advanceTurnAndCheckLegalMoves(
            session = session.copy(
                racks = session.racks + (seatIndex to (kept + drawn)),
                slots = mapOf(SHARED_SLOT_KEY to updatedSlot),
                turnNumber = session.turnNumber + 1,
                decaySecondsRemaining = updatedActorDecaySec,
                seatDecaySeconds = updatedSeatDecaySec,
                lastExpansionEvent = null,
                lastDecayEvent = null,
                lastPlayBonus = null
            ),
            previousSeatIndex = seatIndex,
            lexicon = lexicon
        )
        return nextSession to record
    }

    /**
     * Builds the strictly fair public context for Growing Board AI:
     * - [AiPlayerEngine.AiTurnContext.dynamicBag] = true (tiles are generated in batches on expansion).
     * - [AiPlayerEngine.AiTurnContext.cooperative] = true in Cooperative mode.
     * - [AiPlayerEngine.AiTurnContext.bonusScoreEvaluator] evaluates the exact public Edge Save,
     *   Underdog, 5×5 Full-Span, and Hard Mode word-length time bonuses shown to human players.
     */
    internal fun buildAiContext(
        session: GrowingBoardSession,
        seatIndex: Int
    ): AiPlayerEngine.AiTurnContext {
        val decayUrgency = if (session.hardModeDecay) {
            val secLeft = session.decaySecondsForSeat(seatIndex)
            when {
                secLeft <= 20 -> 1.1
                secLeft <= 45 -> 0.6
                else -> 0.3
            }
        } else {
            0.0
        }
        return AiPlayerEngine.AiTurnContext(
            dynamicBag = true,
            cooperative = session.mode == GrowingBoardMode.COOPERATIVE,
            avoidPassOrSwapWhenPlayable = true,
            bonusScoreEvaluator = { placements, formedWords, _ ->
                val bonuses = computePlayBonuses(session, seatIndex, placements, formedWords)
                val pts = bonuses.edgeSaveScore + bonuses.underdogScore + bonuses.fullSpanScore
                val timeBonus = if (session.hardModeDecay) {
                    (bonuses.edgeSaveSeconds + bonuses.wordLengthSeconds) * decayUrgency
                } else {
                    0.0
                }
                pts + timeBonus
            }
        )
    }

    /**
     * Executes an AI player's turn on the shared board within their own unlocked boundary.
     * In Hard Mode Decay, deducts realistic simulated AI think time before playing so bots
     * cannot refill the clock for free.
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

        var working = session
        if (working.hardModeDecay && seat.kind == PlayerKind.AI) {
            val thinkSec = aiSimulatedThinkSeconds(tier)
            working = tickDecayTimer(working, lexicon, elapsedSeconds = thinkSec)
            if (working.isFinished || working.activeSeatIndex != seatIndex) {
                return working
            }
        }

        val synthetic = asSyntheticMatchState(working, seatIndex)
        val activeSymbols = LanguageRegistry.mergeLanguages(
            languageCodes = working.ruleset.languageCodes,
            splitDigraphs = working.ruleset.splitDigraphsInMixedLanguage && working.ruleset.languageCodes.size > 1
        ).nonBlankSymbols
        val aiContext = buildAiContext(working, seatIndex)

        val decision = AiPlayerEngine.decide(
            state = synthetic,
            seatIndex = seatIndex,
            lexicon = lexicon,
            tier = tier,
            activeSymbols = activeSymbols,
            budgetMs = budgetMs,
            rng = rng,
            style = seat.aiStyle,
            context = aiContext
        )

        when (val action = decision.action) {
            is TurnAction.PlayWords ->
                applyPlay(working, seatIndex, action.placements, lexicon, rng, action.blankExchanges)?.let { return it.first }
            is TurnAction.TileSwap ->
                applySwap(working, seatIndex, action.tileIds, lexicon, rng)?.let { return it.first }
            else -> Unit
        }

        // A pass, or a swap the swap limit refuses, must not end the turn while a legal word exists: when no
        // one else can move, the turn would come straight back to this seat, forever. The top level finds any
        // legal play, including one that steals a blank, which the easiest levels never look for.
        val fallback = AiPlayerEngine.decide(
            state = synthetic,
            seatIndex = seatIndex,
            lexicon = lexicon,
            tier = AiDifficulty.MAX_LEVEL,
            activeSymbols = activeSymbols,
            budgetMs = budgetMs,
            rng = rng,
            style = seat.aiStyle,
            coachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS,
            context = aiContext
        )
        (fallback.action as? TurnAction.PlayWords)?.let { play ->
            applyPlay(working, seatIndex, play.placements, lexicon, rng, play.blankExchanges)?.let { return it.first }
        }

        val slot = working.sharedSlot()
        val rack = working.racks[seatIndex].orEmpty()
        if (canSeatSwap(working, seatIndex) && rack.isNotEmpty()) {
            val swapIds = rack.take(minOf(rack.size, slot.tileBag.size)).map { it.id }
            applySwap(working, seatIndex, swapIds, lexicon, rng)?.let { return it.first }
        }

        val next = advanceTurnAndCheckLegalMoves(working, seatIndex, lexicon)
        return if (!next.isFinished && next.activeSeatIndex == seatIndex) {
            advanceTurnAndCheckLegalMoves(working, seatIndex, lexicon, knownNoPlaySeat = seatIndex)
        } else {
            next
        }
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
        // "No word play" can skip the seat or end the game, so it must be established: an inconclusive
        // search is retried with a longer budget, and if that also runs out the seat stays eligible.
        val first = AiPlayerEngine.searchLegalPlay(synthetic, seatIndex, lexicon, activeSymbols, budgetMs)
        if (first != AiPlayerEngine.LegalPlaySearch.UNKNOWN) return first == AiPlayerEngine.LegalPlaySearch.FOUND
        val retry = AiPlayerEngine.searchLegalPlay(
            synthetic, seatIndex, lexicon, activeSymbols, budgetMs * INCONCLUSIVE_SEARCH_RETRY_FACTOR
        )
        return retry != AiPlayerEngine.LegalPlaySearch.NONE
    }

    /**
     * The active seat was chosen because its word search ran out of time, but it can't swap either.
     * Searches again with a long budget; if that proves there is no word play, the turn moves on as
     * it would have. Returns null when the seat keeps the turn (it has a play, can swap, or the
     * search is still inconclusive).
     */
    fun recheckActiveSeatWithoutMoves(
        session: GrowingBoardSession,
        lexicon: CompositeLexicon,
        budgetMs: Long = 800L * INCONCLUSIVE_SEARCH_RETRY_FACTOR * 2
    ): GrowingBoardSession? {
        if (session.isFinished) return null
        val seatIndex = session.activeSeatIndex
        if (canSeatSwap(session, seatIndex)) return null
        val rack = session.racks[seatIndex].orEmpty()
        val noPlay = rack.isEmpty() || !hasOpenSquareInBoundary(session, seatIndex) || run {
            val activeSymbols = LanguageRegistry.mergeLanguages(
                languageCodes = session.ruleset.languageCodes,
                splitDigraphs = session.ruleset.splitDigraphsInMixedLanguage && session.ruleset.languageCodes.size > 1
            ).nonBlankSymbols
            AiPlayerEngine.searchLegalPlay(
                asSyntheticMatchState(session, seatIndex), seatIndex, lexicon, activeSymbols, budgetMs
            ) == AiPlayerEngine.LegalPlaySearch.NONE
        }
        if (!noPlay) return null
        // The long search proved this seat has no play; don't let a shorter, inconclusive search
        // pick it again while the board is unchanged.
        // Moving the turn on is a new state that peers must accept, so it counts as a turn: the sync
        // revision is built from turnNumber, and an unchanged one would be rejected as stale.
        return advanceTurnAndCheckLegalMoves(
            session.copy(turnNumber = session.turnNumber + 1),
            seatIndex,
            lexicon,
            knownNoPlaySeat = seatIndex
        )
    }

    fun canSeatSwap(session: GrowingBoardSession, seatIndex: Int): Boolean {
        val slot = session.sharedSlot()
        val rack = session.racks[seatIndex].orEmpty()
        val tableSwapCap = MAX_CONSECUTIVE_SWAPS * session.seats.size.coerceAtLeast(1)
        return !slot.isFinished &&
            rack.isNotEmpty() &&
            slot.tileBag.isNotEmpty() &&
            slot.consecutiveSwapsForSeat(seatIndex) < MAX_CONSECUTIVE_SWAPS &&
            slot.consecutiveSwaps < tableSwapCap &&
            hasOpenSquareInBoundary(session, seatIndex)
    }

    private fun hasOpenSquareInBoundary(session: GrowingBoardSession, seatIndex: Int): Boolean {
        val board = boardMaskedForSeat(session, seatIndex)
        val unlocked = session.unlockedSizeForSeat(seatIndex)
        if (unlocked <= 0) return false
        val margin = ((board.width - unlocked) / 2).coerceAtLeast(0)
        for (y in margin until (board.height - margin)) {
            for (x in margin until (board.width - margin)) {
                val c = Coord(x, y)
                if (!board.placedTiles.containsKey(c) && !board.isBlocked(c)) return true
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
        val midBonus = when {
            size >= LATE_GAME_QUAD_LETTER_MIN_SIZE && ringNumber % 2 == 0 -> BonusSquareType.QUADRUPLE_LETTER
            ringNumber % 2 == 0 -> BonusSquareType.DOUBLE_WORD
            else -> BonusSquareType.TRIPLE_LETTER
        }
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

        // Late-game strategic variety (17×17+): add 4 rotational-symmetric blocking pillars
        // on non-bonus perimeter squares so huge boards require creative word routing.
        if (size >= LATE_GAME_PILLAR_MIN_SIZE) {
            val candidateOffsets = listOf(
                if (ringNumber % 2 == 0) 2 else 3,
                (mid - 2).coerceAtLeast(2),
                (mid - 1).coerceAtLeast(2)
            )
            val pillarOffset = candidateOffsets.firstOrNull { p ->
                p in 1 until mid &&
                    Coord(p, 0) !in bonuses &&
                    Coord(last - p, last) !in bonuses &&
                    Coord(0, last - p) !in bonuses &&
                    Coord(last, p) !in bonuses
            }
            if (pillarOffset != null) {
                bonuses[Coord(pillarOffset, 0)] = BonusSquareType.BLOCKED
                bonuses[Coord(last - pillarOffset, last)] = BonusSquareType.BLOCKED
                bonuses[Coord(0, last - pillarOffset)] = BonusSquareType.BLOCKED
                bonuses[Coord(last, pillarOffset)] = BonusSquareType.BLOCKED
            }
        }
    }

    /**
     * Draws an opening rack of [rackSize] tiles from [bag], guaranteeing at least 2 vowels
     * and 2 consonants when available so early 5×5 runs never brick on Turn 1 to pure RNG.
     */
    private fun drawBalancedOpeningRack(
        bag: MutableList<Tile>,
        rackSize: Int,
        rng: Random
    ): List<Tile> {
        if (bag.size <= rackSize) {
            val all = bag.toList()
            bag.clear()
            return all
        }
        val rack = ArrayList<Tile>(rackSize)
        val minVowels = minOf(2, rackSize / 2)
        val minConsonants = minOf(2, rackSize / 2)

        repeat(minVowels) {
            val idx = bag.indexOfFirst { isVowelTile(it) }
            if (idx >= 0) rack += bag.removeAt(idx)
        }
        repeat(minConsonants) {
            val idx = bag.indexOfFirst { !it.isBlank && !isVowelTile(it) }
            if (idx >= 0) rack += bag.removeAt(idx)
        }
        while (rack.size < rackSize && bag.isNotEmpty()) {
            rack += bag.removeAt(0)
        }
        return rack.shuffled(rng)
    }

    private fun isVowelTile(tile: Tile): Boolean {
        if (tile.isBlank || tile.symbol.isEmpty()) return false
        val ch = tile.symbol.first().uppercaseChar()
        return ch in VOWEL_CHARS
    }

    private val VOWEL_CHARS: Set<Char> = setOf(
        'A', 'E', 'I', 'O', 'U',
        'À', 'Á', 'Â', 'Ã', 'Ä', 'Å', 'Æ',
        'È', 'É', 'Ê', 'Ë', 'Ì', 'Í', 'Î', 'Ï',
        'Ò', 'Ó', 'Ô', 'Õ', 'Ö', 'Ø', 'Œ',
        'Ù', 'Ú', 'Û', 'Ü', 'Ą', 'Ę', 'Ó',
        'Α', 'Ε', 'Η', 'Ι', 'Ο', 'Υ', 'Ω',
        'А', 'Е', 'Ё', 'И', 'О', 'У', 'Ы', 'Э', 'Ю', 'Я', 'Є', 'І', 'Ї'
    )

    private fun shiftTurnRecord(record: TurnRecord, dx: Int, dy: Int): TurnRecord {
        val shiftedAction = when (val a = record.action) {
            is TurnAction.PlayWords -> a.copy(
                placements = a.placements.map { p -> p.copy(coord = Coord(p.coord.x + dx, p.coord.y + dy)) },
                blankExchanges = a.blankExchanges.map { bx -> bx.copy(boardCoord = Coord(bx.boardCoord.x + dx, bx.boardCoord.y + dy)) }
            )
            else -> a
        }
        val shiftedWords = record.formedWords.map { fw ->
            fw.copy(
                coords = fw.coords.map { c -> Coord(c.x + dx, c.y + dy) },
                // Snapshots move with the word; their stored points and bonuses stay as played.
                tileSnapshots = fw.tileSnapshots.map { t -> t.copy(coord = Coord(t.coord.x + dx, t.coord.y + dy)) }
            )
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

    /**
     * Generates a smart `TILES` refill batch that gently nudges the shared tile bag back toward
     * [TARGET_BAG_VOWEL_RATIO] (~40% vowels) when the remaining bag has drifted toward leftover
     * consonants or vowels, and optionally guarantees 1 blank tile on late-game milestones.
     */
    internal fun generateBalancedRefillBatch(
        distribution: TileDistribution,
        count: Int,
        startTileId: Int,
        existingBag: List<Tile>,
        guaranteeBlank: Boolean,
        rng: Random
    ): Pair<List<Tile>, Int> {
        if (count <= 0) return emptyList<Tile>() to startTileId
        val result = ArrayList<Tile>(count)
        var nextId = startTileId

        // Build a generous shuffled pool so we can draw balanced vowel/consonant ratios cleanly
        val pool = ArrayList<Tile>()
        val decksNeeded = ((count / 35) + 2).coerceAtLeast(2)
        repeat(decksNeeded) {
            pool.addAll(distribution.expandToBagTiles())
        }
        if (pool.isEmpty()) return emptyList<Tile>() to startTileId
        pool.shuffle(rng)

        // 1. Optional guaranteed blank tile on alternating late-game refills
        if (guaranteeBlank && result.size < count) {
            val blankIdx = pool.indexOfFirst { it.isBlank }
            if (blankIdx >= 0) {
                result += pool.removeAt(blankIdx).copy(id = nextId++)
            }
        }

        // 2. Compute desired vowel count for the remaining refill slots so combined bag approaches ~40% vowels
        val remainingSlots = count - result.size
        if (remainingSlots > 0) {
            val existingNonBlank = existingBag.count { !it.isBlank }
            val existingVowels = existingBag.count { isVowelTile(it) }
            val totalProjected = existingNonBlank + remainingSlots
            val idealTotalVowels = kotlin.math.round(totalProjected * TARGET_BAG_VOWEL_RATIO).toInt()
            val minVowelsInBatch = kotlin.math.floor(remainingSlots * 0.25).toInt()
            val maxVowelsInBatch = kotlin.math.ceil(remainingSlots * 0.55).toInt()
            val targetBatchVowels = (idealTotalVowels - existingVowels)
                .coerceIn(minVowelsInBatch, maxVowelsInBatch)
                .coerceIn(0, remainingSlots)

            var vowelsAdded = 0
            while (vowelsAdded < targetBatchVowels && result.size < count) {
                val idx = pool.indexOfFirst { isVowelTile(it) }
                if (idx < 0) break
                result += pool.removeAt(idx).copy(id = nextId++)
                vowelsAdded++
            }
            while (result.size < count) {
                val idx = pool.indexOfFirst { !isVowelTile(it) }
                if (idx < 0) break
                result += pool.removeAt(idx).copy(id = nextId++)
            }
            while (result.size < count && pool.isNotEmpty()) {
                result += pool.removeAt(0).copy(id = nextId++)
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
        lexicon: CompositeLexicon,
        knownNoPlaySeat: Int? = null
    ): GrowingBoardSession {
        val n = session.seats.size

        fun selectSeat(candidate: Int, hasWordPlay: Boolean): GrowingBoardSession {
            if (!session.hardModeDecay) {
                return session.copy(activeSeatIndex = candidate, activePlayerHasWordPlay = hasWordPlay)
            }
            if (session.mode == GrowingBoardMode.COMPETITIVE) {
                return session.copy(
                    activeSeatIndex = candidate,
                    activePlayerHasWordPlay = hasWordPlay,
                    decaySecondsRemaining = session.decaySecondsForSeat(candidate),
                    decayGraceSecondsRemaining = session.decayGraceSecondsForSeat(candidate)
                )
            }
            // All timed human-to-human handoffs are manually unpaused via the handoff cover
            return session.copy(
                activeSeatIndex = candidate,
                activePlayerHasWordPlay = hasWordPlay
            )
        }

        // Step clockwise to find the next player with a legal word play inside their boundary
        for (offset in 1..n) {
            val candidate = (previousSeatIndex + offset) % n
            if (candidate != knownNoPlaySeat && hasAnyLegalWordPlay(session, candidate, lexicon)) {
                return selectSeat(candidate, hasWordPlay = true)
            }
        }
        // Nobody has a direct word play — see if anyone can swap while bag has tiles
        for (offset in 1..n) {
            val candidate = (previousSeatIndex + offset) % n
            if (canSeatSwap(session, candidate)) {
                return selectSeat(candidate, hasWordPlay = false)
            }
        }
        // No player has any legal move or swap left -> Game ends!
        // In Competitive mode, subtract unplayed rack points (capped at 20 pts) to reward clean endgame play.
        val finishedSlot = session.sharedSlot().copy(isFinished = true)
        val penalties = if (session.mode == GrowingBoardMode.COMPETITIVE) {
            session.seats.associate { s ->
                val rackPts = session.racks[s.seatIndex].orEmpty().sumOf { it.points }
                s.seatIndex to rackPts.coerceAtMost(COMPETITIVE_ENDGAME_RACK_PENALTY_CAP)
            }
        } else {
            emptyMap()
        }
        val finalScores = if (penalties.isNotEmpty()) {
            session.scores.mapValues { (seatIdx, score) ->
                (score - (penalties[seatIdx] ?: 0)).coerceAtLeast(0)
            }
        } else {
            session.scores
        }
        return session.copy(
            slots = mapOf(SHARED_SLOT_KEY to finishedSlot),
            scores = finalScores,
            endgameRackPenalties = penalties,
            activePlayerHasWordPlay = false,
            isFinished = true
        )
    }
}
