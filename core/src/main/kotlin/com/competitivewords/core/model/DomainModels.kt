package com.competitivewords.core.model

import kotlin.math.roundToInt

/**
 * Canonical domain models for Competitive Words.
 * Naming follows GLOSSARY.md strictly.
 */

data class Coord(val x: Int, val y: Int) : Comparable<Coord> {
    override fun compareTo(other: Coord): Int {
        val yc = y.compareTo(other.y)
        return if (yc != 0) yc else x.compareTo(other.x)
    }
}

enum class Axis { HORIZONTAL, VERTICAL }

enum class ShiftKind { LINE, RING }

enum class ShiftDirection(val axis: Axis, val delta: Int, val arrowGlyph: String) {
    LEFT(Axis.HORIZONTAL, -1, "←"),
    RIGHT(Axis.HORIZONTAL, 1, "→"),
    UP(Axis.VERTICAL, -1, "↑"),
    DOWN(Axis.VERTICAL, 1, "↓"),
    CLOCKWISE(Axis.HORIZONTAL, 1, "↻"),
    COUNTER_CLOCKWISE(Axis.HORIZONTAL, -1, "↺");

    val isRingDirection: Boolean get() = this == CLOCKWISE || this == COUNTER_CLOCKWISE
}

data class ScheduledBoardShift(
    val axis: Axis,
    val index: Int,
    val direction: ShiftDirection,
    val triggerAfterTurnNumber: Int,
    val kind: ShiftKind = ShiftKind.LINE,
    val ringMinX: Int = 0,
    val ringMinY: Int = 0,
    val ringSize: Int = 0
) {
    val isRing: Boolean get() = kind == ShiftKind.RING && ringSize >= 2
}

data class ExecutedBoardShift(
    val axis: Axis,
    val index: Int,
    val direction: ShiftDirection,
    val executedAfterTurnNumber: Int,
    val movedTileCoords: Set<Coord> = emptySet(),
    val kind: ShiftKind = ShiftKind.LINE,
    val ringMinX: Int = 0,
    val ringMinY: Int = 0,
    val ringSize: Int = 0
) {
    val isRing: Boolean get() = kind == ShiftKind.RING && ringSize >= 2
}

data class BoardTopology(
    val wrapHorizontal: Boolean = false,
    val wrapVertical: Boolean = false
) {
    val label: String
        get() = when {
            wrapHorizontal && wrapVertical -> "Torus"
            wrapHorizontal -> "Horizontal Wrap"
            wrapVertical -> "Vertical Wrap"
            else -> "Flat"
        }

    fun normalize(x: Int, y: Int, width: Int, height: Int): Coord? {
        val nx = if (wrapHorizontal) x.mod(width) else if (x in 0 until width) x else return null
        val ny = if (wrapVertical) y.mod(height) else if (y in 0 until height) y else return null
        return Coord(nx, ny)
    }

    fun step(coord: Coord, axis: Axis, delta: Int, width: Int, height: Int): Coord? {
        val tx = if (axis == Axis.HORIZONTAL) coord.x + delta else coord.x
        val ty = if (axis == Axis.VERTICAL) coord.y + delta else coord.y
        return normalize(tx, ty, width, height)
    }
}

data class StartZone(
    val xRange: IntRange,
    val yRange: IntRange,
    val excluded: Set<Coord> = emptySet()
) {
    fun contains(coord: Coord): Boolean =
        coord.x in xRange && coord.y in yRange && coord !in excluded

    fun squares(): List<Coord> = buildList {
        for (y in yRange) {
            for (x in xRange) {
                val c = Coord(x, y)
                if (c !in excluded) add(c)
            }
        }
    }

    companion object {
        fun forDimensions(width: Int, height: Int): StartZone {
            val xr = if (width % 2 == 1) (width / 2)..(width / 2) else (width / 2 - 1)..(width / 2)
            val yr = if (height % 2 == 1) (height / 2)..(height / 2) else (height / 2 - 1)..(height / 2)
            return StartZone(xr, yr)
        }
    }
}

enum class BonusSquareType(
    val code: String,
    val letterMultiplier: Int,
    val wordMultiplier: Int
) {
    NONE("", 1, 1),
    DOUBLE_LETTER("2L", 2, 1),
    TRIPLE_LETTER("3L", 3, 1),
    QUADRUPLE_LETTER("4L", 4, 1),
    DOUBLE_WORD("2W", 1, 2),
    TRIPLE_WORD("3W", 1, 3),
    BLOCKED("■", 1, 1);

    val isBlocked: Boolean get() = this == BLOCKED
}

enum class BonusLayoutKind {
    SCALED_CLASSIC,
    REPEATING_GEOMETRIC,
    SYMMETRIC_RANDOM,
    FULLY_RANDOM,
    CUSTOM
}

enum class GeometricPattern {
    RINGS,
    GRID,
    DIAGONALS,
    CHECKERBOARD
}

data class BonusDensityConfig(
    val doubleLetterRatio: Double = 0.107,  // Classic 24/225
    val tripleLetterRatio: Double = 0.053,  // Classic 12/225
    val doubleWordRatio: Double = 0.076,    // Classic 17/225
    val tripleWordRatio: Double = 0.036     // Classic 8/225
) {
    init {
        require(doubleLetterRatio >= 0.0 && tripleLetterRatio >= 0.0 && doubleWordRatio >= 0.0 && tripleWordRatio >= 0.0) {
            "Bonus densities must be non-negative"
        }
        require(doubleLetterRatio + tripleLetterRatio + doubleWordRatio + tripleWordRatio <= 1.0) {
            "Sum of bonus densities must not exceed 1.0"
        }
    }
}

data class BonusLayoutSpec(
    val kind: BonusLayoutKind = BonusLayoutKind.SCALED_CLASSIC,
    val geometricPattern: GeometricPattern = GeometricPattern.RINGS,
    val density: BonusDensityConfig = BonusDensityConfig(),
    val seed: Long = 42L,
    val customOverrides: Map<Coord, BonusSquareType> = emptyMap()
)

data class TileSpec(
    val symbol: String, // Empty string "" represents a Blank
    val count: Int,
    val points: Int,
    val isBlank: Boolean = false
) {
    init {
        require(count >= 0) { "Tile count must be non-negative" }
        require(points >= 0) { "Tile points must be non-negative" }
        if (isBlank) {
            require(points == 0) { "Blank tiles must be worth 0 points" }
        } else {
            require(symbol.isNotEmpty()) { "Non-blank tiles must have a Symbol" }
        }
    }
}

data class TileDistribution(
    val specs: List<TileSpec>
) {
    val totalTiles: Int get() = specs.sumOf { it.count }
    val nonBlankSymbols: List<String> get() = specs.filter { !it.isBlank && it.count > 0 }.map { it.symbol }

    fun expandToBagTiles(): List<Tile> {
        var nextId = 0
        return buildList {
            for (spec in specs) {
                repeat(spec.count) {
                    add(
                        Tile(
                            id = nextId++,
                            symbol = if (spec.isBlank) "" else spec.symbol,
                            points = spec.points,
                            isBlank = spec.isBlank
                        )
                    )
                }
            }
        }
    }
}

data class Tile(
    val id: Int,
    val symbol: String,
    val points: Int,
    val isBlank: Boolean = false,
    val assignedBlankSymbol: String? = null
) {
    val effectiveSymbol: String
        get() = if (isBlank) (assignedBlankSymbol ?: "") else symbol

    fun withBlankAssignment(chosenSymbol: String): Tile {
        require(isBlank) { "Only Blank tiles can be assigned a Symbol" }
        require(chosenSymbol.isNotEmpty()) { "Assigned Symbol must not be empty" }
        return copy(assignedBlankSymbol = chosenSymbol)
    }
}

data class PlacedTile(
    val coord: Coord,
    val tile: Tile,
    val placedOnTurn: Int
)

data class Board(
    val width: Int,
    val height: Int,
    val topology: BoardTopology,
    val startZone: StartZone,
    val bonusSquares: Map<Coord, BonusSquareType>,
    val placedTiles: Map<Coord, PlacedTile> = emptyMap()
) {
    init {
        require(width in 4..100) { "Board width must be in 4..100, got $width" }
        require(height in 4..100) { "Board height must be in 4..100, got $height" }
    }

    fun isEmpty(): Boolean = placedTiles.isEmpty()
    fun tileAt(coord: Coord): PlacedTile? = placedTiles[coord]
    fun bonusAt(coord: Coord): BonusSquareType = bonusSquares[coord] ?: BonusSquareType.NONE
    fun isBlocked(coord: Coord): Boolean = bonusAt(coord) == BonusSquareType.BLOCKED

    fun withPlacements(placements: List<PlacedTile>): Board {
        val updated = placedTiles.toMutableMap()
        for (p in placements) {
            updated[p.coord] = p
        }
        return copy(placedTiles = updated)
    }

    fun withoutPlacements(coords: Collection<Coord>): Board {
        val updated = placedTiles.toMutableMap()
        for (c in coords) {
            updated.remove(c)
        }
        return copy(placedTiles = updated)
    }
}

enum class MatchClockMode {
    NONE,
    PER_TURN,
    CHESS_CLOCK
}

enum class ChessOvertimePolicy {
    POINT_PENALTY_PER_MINUTE,
    FORFEIT_ON_EXPIRY
}

/**
 * Optional tournament word-challenge policy (Issue #17).
 * - [NONE]: strict automatic dictionary check (or Honor Rules when `freePlayHonorRules` is true).
 * - [DOUBLE_CHALLENGE]: unverified plays are placed provisionally; valid challenge retracts the play,
 *   while an unsuccessful challenge costs the challenger their turn.
 * - [FIVE_POINT_PENALTY]: valid challenge retracts the play; unsuccessful challenge awards +5 pts
 *   to the mover and lets the challenger still take their turn.
 */
enum class ChallengePolicy {
    NONE,
    DOUBLE_CHALLENGE,
    FIVE_POINT_PENALTY
}

data class MatchClockConfig(
    val mode: MatchClockMode = MatchClockMode.NONE,
    val perTurnSeconds: Int = 60,
    val chessTotalSeconds: Int = 1500, // 25 minutes
    val overtimePolicy: ChessOvertimePolicy = ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE,
    val overtimePenaltyPerMinute: Int = 10
)

data class WordOverrideList(
    val id: String,
    val name: String,
    val addedWords: Set<String> = emptySet(),
    val bannedWords: Set<String> = emptySet()
)

data class LexiconRef(
    val id: String,
    val languageCode: String,
    val displayName: String,
    val sha256: String,
    val isUserImported: Boolean = false
)

data class Ruleset(
    val id: String,
    val name: String,
    val boardWidth: Int = 15,
    val boardHeight: Int = 15,
    val topology: BoardTopology = BoardTopology(),
    val bonusLayout: BonusLayoutSpec = BonusLayoutSpec(),
    val languageCodes: List<String> = listOf("en"),
    val lexiconRefs: List<LexiconRef> = emptyList(),
    val splitDigraphsInMixedLanguage: Boolean = true,
    val autoScaleTileBag: Boolean = true,
    val targetTileBagSize: Int? = null, // null = auto-scale (~0.44 * W * H, clamped 20..2500)
    val customTileDistribution: TileDistribution? = null,
    val rackSize: Int = 7,
    val fullRackBonus: Int = 50,
    val minBagSizeForSwap: Int = 7,
    val scorelessTurnsMultiplier: Int = 2, // 2 * playerCount consecutive scoreless turns
    val matchClock: MatchClockConfig = MatchClockConfig(),
    val wordOverrides: WordOverrideList = WordOverrideList(id = "default", name = "Default"),
    val overrideLock: Boolean = false,
    val freePlayHonorRules: Boolean = false,
    val challengePolicy: ChallengePolicy = ChallengePolicy.NONE,
    val allowReverseHorizontal: Boolean = false,
    val allowReverseVertical: Boolean = false,
    val doubleBidirectionalWords: Boolean = false,
    val triplePalindromeWords: Boolean = false,
    val allowStealBlank: Boolean = false,
    val mysteryBonusSquares: Boolean = false,
    val handicapBlankDeficit: Int = 0, // e.g. 50 => +1 extra blank tile when >=50 pts behind every other active player (No Elo)
    val shiftyIntervalTurns: Int = 0, // 0 = off; 2..12 = shift every X turns
    val shiftyLineShiftsEnabled: Boolean = true, // Row/column cyclic shifts (independent of ring rotation)
    val shiftyRingRotationEnabled: Boolean = false, // 90° square ring rotations (2x2 up to board border)
    val shiftyRingCenterOnly: Boolean = false // true = centered on board center only; false = fully random
) {
    val isBuiltIn: Boolean get() = id == CLASSIC_ID
    val isShiftyMode: Boolean get() = shiftyIntervalTurns > 0
    val effectiveShiftyLineShifts: Boolean get() = shiftyLineShiftsEnabled || !shiftyRingRotationEnabled
    val effectiveShiftyRingRotation: Boolean get() = shiftyRingRotationEnabled
    val hasOppositeDirections: Boolean get() = allowReverseHorizontal || allowReverseVertical
    fun hasOppositeDirectionsOn(axis: Axis): Boolean =
        if (axis == Axis.HORIZONTAL) allowReverseHorizontal else allowReverseVertical
    fun isBidirectionalDoubleEffective(): Boolean = hasOppositeDirections && doubleBidirectionalWords
    fun isPalindromeTripleEffective(): Boolean = hasOppositeDirections && triplePalindromeWords

    init {
        require(name.isNotBlank()) { "Ruleset name must not be blank" }
        require('\n' !in name && '\r' !in name) { "Ruleset name must not contain line breaks" }
        require(boardWidth in 4..100) { "Board width must be in 4..100" }
        require(boardHeight in 4..100) { "Board height must be in 4..100" }
        require(rackSize in 3..12) { "Rack size must be in 3..12" }
        require(fullRackBonus >= 0) { "Full-Rack Bonus must be non-negative" }
        require(minBagSizeForSwap >= 1) { "Minimum bag size for Tile Swap must be >= 1" }
        require(languageCodes.isNotEmpty()) { "At least one language must be selected" }
        require(shiftyIntervalTurns == 0 || shiftyIntervalTurns in 2..12) {
            "Shifty interval must be 0 (off) or in 2..12, got $shiftyIntervalTurns"
        }
        if (targetTileBagSize != null) {
            require(targetTileBagSize in 12..10_000) { "Target Tile Bag size must be in 12..10000" }
        }
    }

    companion object {
        const val CLASSIC_ID = "classic-15x15"

        fun sanitizeName(raw: String): String =
            raw.replace("\r", "").replace("\n", " ").trim()

        fun autoGeneratedName(
            width: Int,
            height: Int,
            topology: BoardTopology,
            bonusKind: BonusLayoutKind,
            languageCodes: List<String>
        ): String {
            val bonusLabel = when (bonusKind) {
                BonusLayoutKind.SCALED_CLASSIC -> "Standard"
                BonusLayoutKind.REPEATING_GEOMETRIC -> "Geometric"
                BonusLayoutKind.SYMMETRIC_RANDOM -> "Sym-Random"
                BonusLayoutKind.FULLY_RANDOM -> "Random"
                BonusLayoutKind.CUSTOM -> "Custom"
            }
            val langs = languageCodes.distinct().joinToString("+") { it.uppercase() }.ifEmpty { "EN" }
            return "${width}×${height} ${topology.label} $bonusLabel ($langs)"
        }

        fun defaultRackSizeFor(width: Int, height: Int): Int {
            val maxDim = maxOf(width, height)
            return minOf(7, maxDim).coerceIn(3, 12)
        }

        /**
         * [ruleset] with a bag that can fill every rack. A small board's automatic bag holds as few as 20
         * tiles, which leaves the last of three or four players short. The size is set in the rules
         * themselves, so every device that receives them deals from the same bag.
         */
        fun withBagForSeats(ruleset: Ruleset, seatCount: Int): Ruleset {
            val needed = ruleset.rackSize * seatCount
            val autoSized = ruleset.targetTileBagSize == null && ruleset.autoScaleTileBag &&
                (ruleset.boardWidth != 15 || ruleset.boardHeight != 15)
            if (!autoSized || autoScaledBagSize(ruleset.boardWidth, ruleset.boardHeight) >= needed) return ruleset
            return ruleset.copy(targetTileBagSize = needed + ruleset.rackSize, autoScaleTileBag = false)
        }

        fun autoScaledBagSize(width: Int, height: Int): Int {
            val raw = (width * height * 0.44).roundToInt()
            return raw.coerceIn(20, 2500)
        }

        fun classic(lexiconRefs: List<LexiconRef> = emptyList()): Ruleset = Ruleset(
            id = CLASSIC_ID,
            name = "Standard 15×15",
            boardWidth = 15,
            boardHeight = 15,
            lexiconRefs = lexiconRefs
        )
    }
}

data class PlayerProfile(
    val displayName: String,
    val avatarColorHex: Long,
    val publicKeyHex: String,
    val privateKeyHex: String
)

enum class PlayerKind { HUMAN, AI }

/**
 * Personality layered on top of an AI Player's difficulty level.
 * It nudges move preferences without changing raw strength much.
 */
enum class AiStyle {
    /** Plays the best all-round move. */
    BALANCED,
    /** Opens the board, keeps bingo-friendly letters and chases big plays (shown as "Bold"). */
    AGGRESSIVE,
    /** Closes bonus squares, avoids giving hooks, protects a lead (shown as "Careful"). */
    DEFENSIVE,
    /** Prefers long and unusual words. */
    WORDSMITH
}

/**
 * Where a human player's turns are entered during a match.
 */
enum class SeatControlScope {
    THIS_DEVICE,
    SAME_ROOM,
    REMOTE
}

/**
 * Pending mid-match request to switch a human player's control scope.
 * Remote or same-room human players may approve or veto the change.
 */
data class SeatChangeProposal(
    val proposalId: String,
    val targetSeatIndex: Int,
    val newScope: SeatControlScope,
    val proposerSeatIndex: Int,
    val approvedBySeats: Set<Int> = emptySet(),
    val vetoedBySeat: Int? = null
)

data class PlayerSeat(
    val seatIndex: Int,
    val playerId: String, // Public key hex for humans, deterministic ID for AI
    val displayName: String,
    val kind: PlayerKind,
    val aiTier: Int? = null, // AI difficulty level 1..MAX_AI_LEVEL when kind == AI
    val aiRunnerPeerId: String? = null, // Transparently indicates which peer hosts an AI seat in P2P
    val aiStyle: AiStyle = AiStyle.BALANCED,
    val controlScope: SeatControlScope = SeatControlScope.THIS_DEVICE
) {
    init {
        if (kind == PlayerKind.AI) {
            require(aiTier != null && aiTier in 1..MAX_AI_LEVEL) { "AI Player must have level in 1..$MAX_AI_LEVEL" }
        }
    }

    companion object {
        /** Highest AI difficulty level (Level 12 — Grandmaster). */
        const val MAX_AI_LEVEL = 12
    }
}

data class TilePlacementInput(
    val coord: Coord,
    val tileId: Int,
    val assignedBlankSymbol: String? = null
)

data class BlankExchange(
    val boardCoord: Coord,
    val rackTileId: Int
)

sealed class TurnAction {
    data class PlayWords(
        val placements: List<TilePlacementInput>,
        val chosenLoopStarts: Map<String, Int> = emptyMap(), // Optional disambiguation for closed-loop wrapped words
        val blankExchanges: List<BlankExchange> = emptyList() // Optional "Steal the Blank" swaps executed on this turn
    ) : TurnAction()

    data class TileSwap(val tileIds: List<Int>) : TurnAction()
    object Pass : TurnAction()
    object Resign : TurnAction()
}

enum class BidirectionalWordBonus(val multiplier: Int) {
    NONE(1),
    BIDIRECTIONAL_DOUBLE(2),
    PALINDROME_TRIPLE(3)
}

data class FormedWordTile(
    val coord: Coord,
    val tileId: Int,
    val symbol: String,
    val points: Int,
    val isBlank: Boolean = false,
    val bonusApplied: BonusSquareType? = null
)

data class FormedWord(
    val word: String,
    val axis: Axis,
    val coords: List<Coord>,
    val score: Int,
    val isClosedLoop: Boolean = false,
    val isReversed: Boolean = false,
    val bidirectionalBonus: BidirectionalWordBonus = BidirectionalWordBonus.NONE,
    val reverseWord: String? = null,
    val tileSnapshots: List<FormedWordTile> = emptyList()
) {
    val directionArrow: String
        get() = when {
            axis == Axis.HORIZONTAL && !isReversed -> "→"
            axis == Axis.HORIZONTAL && isReversed -> "←"
            axis == Axis.VERTICAL && !isReversed -> "↓"
            else -> "↑"
        }

    fun displayLabel(): String = when (bidirectionalBonus) {
        BidirectionalWordBonus.PALINDROME_TRIPLE -> "$word ×3"
        BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE -> {
            val rev = reverseWord
            if (!rev.isNullOrEmpty() && rev != word) "$word/$rev ×2" else "$word ×2"
        }
        BidirectionalWordBonus.NONE -> if (isReversed) "$word $directionArrow" else word
    }
}

/**
 * A score change made outside any turn record, such as a chess-clock overtime penalty, kept so
 * replays can show it on the turn where it happened. [turnNumber] is the turn in progress.
 */
data class ScoreAdjustmentRecord(
    val turnNumber: Int,
    val seatIndex: Int,
    val delta: Int
)

/**
 * A tile taken off the board by a mode event (a bomb blast) at the end of turn [removedOnTurn],
 * kept so replays still show it on the turns before it was removed.
 */
data class RemovedTileRecord(
    val removedOnTurn: Int,
    val placed: PlacedTile
)

data class TurnRecord(
    val turnNumber: Int,
    val seatIndex: Int,
    val playerId: String,
    val action: TurnAction,
    val formedWords: List<FormedWord>,
    val scoreDelta: Int,
    val timestampEpochMs: Long,
    val signatureHex: String = ""
)

enum class MatchStatus {
    IN_PROGRESS,
    PAUSED_DISCONNECTED,
    FINISHED,
    ABORTED
}

enum class MatchEndCode {
    PLAYER_EMPTIED_RACK,
    CONSECUTIVE_SCORELESS_TURNS,
    ALL_OPPONENTS_RESIGNED,
    CLOCK_EXPIRED,
    FINISHED
}

data class PendingChallenge(
    val turnNumber: Int,
    val moverSeatIndex: Int,
    val placedCoords: List<Coord>,
    val playedTiles: List<Tile>,
    val drawnReplacementTiles: List<Tile>,
    val scoreDelta: Int,
    val formedWords: List<String>,
    val unverifiedWords: List<String>,
    val boardBeforePlay: Board? = null,
    val moverRackBeforePlay: List<Tile>? = null,
    val moverRackCountBeforePlay: Int? = null,
    val pendingBoardShiftBeforePlay: ScheduledBoardShift? = null,
    val lastBoardShiftBeforePlay: ExecutedBoardShift? = null,
    val shiftHistorySizeBeforePlay: Int? = null,
    /** Seat that received a handicap blank right after this play, while its score was still provisional. */
    val handicapGrantSeatIndex: Int? = null,
    /** ID of that handicap blank, removed again if the challenge is upheld. */
    val handicapGrantTileId: Int? = null,
    /** The seat's handicap cooldown turn before the grant (null when it had never triggered). */
    val handicapPrevTriggeredTurn: Int? = null
)

data class MatchState(
    val matchId: String,
    val ruleset: Ruleset,
    val board: Board,
    val seats: List<PlayerSeat>,
    val scores: Map<Int, Int>,
    val racks: Map<Int, List<Tile>>, // In P2P, remote opponents' racks remain empty/concealed locally until revealed
    val rackCounts: Map<Int, Int>,
    val remainingBagCount: Int,
    val activeSeatIndex: Int,
    val turnNumber: Int,
    val consecutiveScorelessTurns: Int,
    val resignedSeats: Set<Int> = emptySet(),
    val turnHistory: List<TurnRecord> = emptyList(),
    val activeOverrides: WordOverrideList = ruleset.wordOverrides,
    val remainingClockMillis: Map<Int, Long> = emptyMap(),
    val status: MatchStatus = MatchStatus.IN_PROGRESS,
    val endReason: String? = null,
    val endCode: MatchEndCode? = null,
    val endActorName: String? = null,
    val pendingChallenge: PendingChallenge? = null,
    val bagSeed: Long? = null,
    val eloFrozen: Boolean = false,
    val eloFreezeReason: String? = null,
    val pendingSeatChangeProposal: SeatChangeProposal? = null,
    val handicapLastTriggeredTurnBySeat: Map<Int, Int> = emptyMap(),
    val nextHandicapTileId: Int = FIRST_HANDICAP_TILE_ID,
    val pendingBoardShift: ScheduledBoardShift? = null,
    val lastBoardShift: ExecutedBoardShift? = null,
    val shiftHistory: List<ExecutedBoardShift> = emptyList(),
    /** Score changes with no turn record of their own (clock penalties), for replays. */
    val scoreAdjustments: List<ScoreAdjustmentRecord> = emptyList(),
    /** Tiles removed by mode events (bomb blasts), for replays of the turns before removal. */
    val removedTiles: List<RemovedTileRecord> = emptyList()
) {
    val activePlayerSeat: PlayerSeat get() = seats[activeSeatIndex]

    companion object {
        /** ID given to the first handicap blank; later grants count up from here. */
        const val FIRST_HANDICAP_TILE_ID: Int = 100_000
    }
}
