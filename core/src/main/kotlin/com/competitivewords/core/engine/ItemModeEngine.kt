package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Pure-Kotlin **Item Mode** engine supporting 27 single-use tactical items:
 * - No classic letter/word multiplier squares at start — sparse Item Drop squares (<= 10% of board)
 *   and player-planted Hotspot Seeds (2L/3L/2W/3W) drive tactical board control!
 * - Capacity is capped at 2 held items per player, and only 1 item may be used per turn.
 */
object ItemModeEngine {

    const val STARTING_ITEMS_PER_SEAT: Int = 1
    const val MAX_HELD_ITEMS: Int = 2
    const val MAX_ITEMS_PER_TURN: Int = 1
    const val ITEM_DROP_TARGET_RATIO: Double = 0.085
    const val ITEM_DROP_MAX_RATIO: Double = 0.10
    const val OVERFLOW_EXTRA_SLOTS: Int = 3
    const val OVERFLOW_DURATION_TURNS: Int = 2
    const val PEEK_DURATION_TURNS: Int = 2
    const val REVEAL_BAG_DURATION_TURNS: Int = 4
    const val BAN_DURATION_TURNS: Int = 6
    const val MAX_BANNED_LETTERS: Int = 2
    const val UNBAN_AMNESTY_BONUS: Int = 5
    const val MAX_DOUBLE_WORD_BONUS: Int = 40
    const val BLITZ_FRENZY_DURATION_MS: Long = 25_000L
    const val FRENZY_COOLDOWN_TURNS: Int = 4
    const val FRENZY_HUMAN_GRACE_MS: Long = 2_000L
    const val MIN_BAG_FOR_SCRAMBLE: Int = 3
    const val SCRAMBLE_IMMUNITY_TURNS: Int = 2
    const val MAX_SHRINK_DROPPED_TILES: Int = 6
    const val COMEBACK_DEFICIT_PTS: Int = 25
    const val LEADER_CAP_MARGIN_PTS: Int = 40
    const val COMEBACK_DROP_MULTIPLIER: Double = 1.75
    const val USAGE_DECAY_PIVOT: Double = 4.0
    const val MIN_USAGE_WEIGHT_MULTIPLIER: Double = 0.20
    const val MIN_BOARD_SIZE: Int = 7
    const val MAX_BOARD_SIZE: Int = 21
    const val ENDGAME_RACK_PENALTY_CAP: Int = 20
    const val FULL_INVENTORY_DROP_BONUS_PTS: Int = 6
    const val FREE_MULLIGAN_MAX_TILES: Int = 3
    const val BALANCED_DRAFT_MAX_TILES: Int = 2
    const val CAGE_BREAKER_BONUS: Int = 4
    const val DROP_BEACON_SPAWN_COUNT: Int = 2
    const val DROP_BEACON_MAX_RATIO: Double = 0.14
    const val GILD_TILE_BONUS_PTS: Int = 4
    const val MAX_GILDED_TILE_POINTS: Int = 14
    const val MAX_RECENT_EVENTS: Int = 12

    private val VOWEL_SYMBOLS: Set<String> = setOf(
        "A", "E", "I", "O", "U",
        "Á", "É", "Í", "Ó", "Ú", "Ä", "Ö", "Ü", "Å", "Ø", "Æ", "Œ",
        "Α", "Ε", "Η", "Ι", "Ο", "Υ", "Ω",
        "А", "Е", "Ё", "И", "О", "У", "Ы", "Э", "Ю", "Я", "Є", "І", "Ї"
    )

    fun isVowelSymbol(symbol: String): Boolean = symbol.trim().uppercase() in VOWEL_SYMBOLS

    /** Caps how many board tiles may be permanently caged so small boards never deadlock. */
    fun maxCagedTilesForBoard(board: Board): Int = maxOf(6, (board.width * board.height) / 14)

    /** Caps how many seeded Hotspot bonus squares may be active simultaneously on [board]. */
    fun maxHotspotsForBoard(board: Board): Int = maxOf(4, (board.width * board.height) / 25)

    /** Caps total Item Drop squares allowed when using Drop Beacon. */
    fun maxDropBeaconCount(board: Board): Int =
        kotlin.math.ceil(board.width * board.height * DROP_BEACON_MAX_RATIO).toInt().coerceAtLeast(3)

    /** Scales multi-player timed durations so 3–4 player matches keep consistent per-round pacing. */
    fun scaledBanDuration(seatCount: Int): Int = maxOf(BAN_DURATION_TURNS, seatCount.coerceAtLeast(2) * 2)
    fun scaledRevealBagDuration(seatCount: Int): Int = maxOf(REVEAL_BAG_DURATION_TURNS, seatCount.coerceAtLeast(2) * 2)
    fun scaledFrenzyCooldown(seatCount: Int): Int = maxOf(FRENZY_COOLDOWN_TURNS, seatCount.coerceAtLeast(2) * 2)
    fun scaledScrambleImmunity(seatCount: Int): Int = maxOf(SCRAMBLE_IMMUNITY_TURNS, seatCount.coerceAtLeast(2))

    data class PeekEffect(
        val targetSeatIndex: Int,
        val turnsRemaining: Int
    )

    data class ShrinkBoardResult(
        val board: Board,
        val recycledTiles: List<Tile>
    )

    data class ItemEvent(
        val sequenceNumber: Int,
        val seatIndex: Int,
        val actorName: String,
        val message: String,
        val itemType: ItemType? = null,
        val isItemActivation: Boolean = false
    )

    data class BoardWordCandidate(
        val word: String,
        val coords: List<Coord>,
        val horizontal: Boolean
    )

    sealed class ItemTarget {
        data object None : ItemTarget()
        data class Seat(val seatIndex: Int) : ItemTarget()
        data class Letter(val symbol: String) : ItemTarget()
        data class RackTile(val tileId: Int) : ItemTarget()
        data class RackTiles(val tileIds: List<Int>) : ItemTarget()
        data class DraftPreference(val wantVowels: Boolean) : ItemTarget()
        data class BoardCoord(val coord: Coord) : ItemTarget()
        data class BoardWord(val coords: List<Coord>) : ItemTarget()
    }

    data class ItemModeSession(
        val sessionId: String,
        val ruleset: Ruleset,
        val board: Board,
        val seats: List<PlayerSeat>,
        val racks: Map<Int, List<Tile>>,
        val scores: Map<Int, Int>,
        val tileBag: List<Tile>,
        val nextTileId: Int,
        val activeSeatIndex: Int = 0,
        val turnNumber: Int = 1,
        val turnHistory: List<TurnRecord> = emptyList(),
        val consecutiveScorelessTurns: Int = 0,
        val isFinished: Boolean = false,
        val endReason: String? = null,
        val endgameRackPenalties: Map<Int, Int> = emptyMap(),

        // ---- Item Mode Inventory & Active Effects ----
        val availablePool: List<ItemType>,
        val inventories: Map<Int, List<ItemInstance>>,
        val nextItemInstanceId: Int = 1,
        val itemsUsedThisTurn: Int = 0,
        val isOnBonusTurn: Boolean = false,
        val overwriteArmedSeat: Int? = null,
        val doubleWordArmedSeat: Int? = null,
        val cagedWordsArmedSeat: Int? = null,
        val islandAnchorArmedSeat: Int? = null,
        /** Maps victimSeatIndex -> thiefSeatIndex when Word Stealer is armed on a player's next word. */
        val wordStealTargetToThief: Map<Int, Int> = emptyMap(),
        val stackedCoords: Set<Coord> = emptySet(),
        val cagedCoords: Set<Coord> = emptySet(),
        val itemDropCoords: Set<Coord> = emptySet(),
        val bannedLetterTurnsLeft: Map<String, Int> = emptyMap(),
        val peekEffectsBySeat: Map<Int, PeekEffect> = emptyMap(),
        val extraRackSlotsBySeat: Map<Int, Int> = emptyMap(),
        val extraRackTurnsLeftBySeat: Map<Int, Int> = emptyMap(),
        val extraTurnsQueuedBySeat: Map<Int, Int> = emptyMap(),
        val scrambleImmunityTurnsBySeat: Map<Int, Int> = emptyMap(),
        val bagRevealedTurnsLeft: Int = 0,
        val frenzyCooldownTurns: Int = 0,
        val frenzyRemainingMs: Long = 0L,
        val frenzyBotStates: Map<Int, FreeForAllEngine.BotThinkState> = emptyMap(),
        val recentEvents: List<ItemEvent> = emptyList(),
        val recentActivatedItems: List<Pair<Int, ItemType>> = emptyList(),
        val scoreEntries: List<ScoreBreakdownEntry> = emptyList(),
        val totalItemsUsedByHuman: Int = 0,
        val totalWordsPlayedByHuman: Int = 0,
        val playerItemUsageCounts: Map<String, Int> = emptyMap(),
        val lastAwardedItem: ItemType? = null,
        val pendingBoardShift: ScheduledBoardShift? = null,
        val lastBoardShift: ExecutedBoardShift? = null
    ) {
        val bannedLetters: Set<String> get() = bannedLetterTurnsLeft.keys
        val isFrenzyActive: Boolean get() = frenzyRemainingMs > 0L && !isFinished
        fun isMultiHuman(): Boolean = seats.count { it.kind == PlayerKind.HUMAN } > 1
        fun humanSeatIndex(): Int = seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0
        fun activeSeat(): PlayerSeat = seats.firstOrNull { it.seatIndex == activeSeatIndex } ?: seats.first()
        fun turnsUntilShift(): Int? {
            if (!ruleset.isShiftyMode || isFinished) return null
            val pending = pendingBoardShift ?: return null
            return (pending.triggerAfterTurnNumber - turnNumber + 1).coerceAtLeast(1)
        }
        fun effectiveRackLimit(seatIndex: Int): Int =
            ruleset.rackSize + (extraRackSlotsBySeat[seatIndex] ?: 0)
        fun isBagRevealed(): Boolean = bagRevealedTurnsLeft > 0
        fun heldItems(seatIndex: Int): List<ItemInstance> = inventories[seatIndex].orEmpty()
        fun hasScrambleImmunity(seatIndex: Int): Boolean = (scrambleImmunityTurnsBySeat[seatIndex] ?: 0) > 0
        fun hasUncagedBoardTiles(): Boolean = board.placedTiles.keys.any { it !in cagedCoords }
        fun activeHotspotCount(): Int =
            board.bonusSquares.values.count { it != BonusSquareType.NONE && it != BonusSquareType.BLOCKED }
        fun lastMirrorableItemForSeat(seatIndex: Int): ItemType? =
            recentActivatedItems.lastOrNull { it.first != seatIndex && it.second != ItemType.MIRROR_CHARM }?.second
        fun canUseMoreItemsThisTurn(): Boolean = !isFrenzyActive && itemsUsedThisTurn < MAX_ITEMS_PER_TURN
        fun hasBannedTilesOnRack(seatIndex: Int): Boolean {
            if (bannedLetters.isEmpty()) return false
            return racks[seatIndex].orEmpty().any { !it.isBlank && it.symbol.uppercase() in bannedLetters }
        }
    }

    data class FrenzyTickResult(
        val session: ItemModeSession,
        val newlyOccupiedCoords: Set<Coord> = emptySet(),
        val frenzyJustEnded: Boolean = false
    )

    fun startSession(
        sessionId: String,
        baseRuleset: Ruleset,
        humanName: String,
        botCount: Int = 1,
        aiTier: Int = 6,
        boardSize: Int = 11,
        unlockedPool: List<ItemType> = ItemType.entries.filter { it.rarity == ItemRarity.STARTER },
        playerItemUsageCounts: Map<String, Int> = emptyMap(),
        rng: Random = Random.Default
    ): ItemModeSession {
        val clampedBots = botCount.coerceIn(1, 3)
        val clampedTier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL)
        val clampedSize = boardSize.coerceIn(MIN_BOARD_SIZE, MAX_BOARD_SIZE)
        val cleanName = humanName.trim().ifEmpty { "You" }
        val pool = unlockedPool.ifEmpty { ItemType.entries.filter { it.rarity == ItemRarity.STARTER } }

        val seats = buildList {
            add(PlayerSeat(0, "item-human-0", cleanName, PlayerKind.HUMAN))
            val styles = listOf(AiStyle.BALANCED, AiStyle.AGGRESSIVE, AiStyle.WORDSMITH)
            for (i in 1..clampedBots) {
                add(
                    PlayerSeat(
                        seatIndex = i,
                        playerId = "item-bot-$i",
                        displayName = "Bot $i (L$clampedTier)",
                        kind = PlayerKind.AI,
                        aiTier = clampedTier,
                        aiStyle = styles[(i - 1) % styles.size]
                    )
                )
            }
        }

        val cleanRuleset = baseRuleset.copy(
            id = "item_mode_${clampedSize}x${clampedSize}",
            boardWidth = clampedSize,
            boardHeight = clampedSize,
            allowStealBlank = true,
            minBagSizeForSwap = 1,
            matchClock = MatchClockConfig(mode = MatchClockMode.NONE)
        )

        val rawBoard = MatchEngine.createBoard(cleanRuleset)
        // Item Mode replaces all letter/word multiplier squares with sparse Item Drop bonus squares!
        val board = rawBoard.copy(
            bonusSquares = rawBoard.bonusSquares.filterValues { it == BonusSquareType.BLOCKED }
        )
        val itemDrops = generateSparseItemDropCoords(board, rng)

        val dist = LanguageRegistry.resolveTileDistribution(cleanRuleset)
        val expanded = dist.expandToBagTiles().mapIndexed { idx, t -> t.copy(id = idx + 1) }
        val bag = expanded.shuffled(rng).toMutableList()
        val nextId = expanded.size + 1

        val racks = LinkedHashMap<Int, List<Tile>>()
        val inventories = LinkedHashMap<Int, List<ItemInstance>>()
        var itemId = 1
        for (seat in seats) {
            racks[seat.seatIndex] = drawFromBag(bag, cleanRuleset.rackSize)
            val startingTypes = pickStartingItems(pool, STARTING_ITEMS_PER_SEAT, playerItemUsageCounts, rng)
            inventories[seat.seatIndex] = startingTypes.map { ItemInstance(itemId++, it) }
        }

        val initialShift = ShiftyBoardEngine.pickInitialShift(board, sessionId, cleanRuleset)
        return ItemModeSession(
            sessionId = sessionId,
            ruleset = cleanRuleset,
            board = board,
            seats = seats,
            racks = racks,
            scores = seats.associate { it.seatIndex to 0 },
            tileBag = bag.toList(),
            nextTileId = nextId,
            activeSeatIndex = 0,
            turnNumber = 1,
            availablePool = pool,
            inventories = inventories,
            nextItemInstanceId = itemId,
            itemDropCoords = itemDrops,
            playerItemUsageCounts = playerItemUsageCounts,
            pendingBoardShift = initialShift
        )
    }

    /**
     * Starts an Item Mode match with an explicit 2–4 player seat roster (Pass & Play, LAN,
     * Local Web Host, Nearby Offline, USB Direct, UHF Radio, Firebase Cloud, WebRTC, or SMS).
     * Supports any mix of human and AI seats, plus optional Shifty Board rules.
     */
    fun startMultiplayerSession(
        sessionId: String,
        baseRuleset: Ruleset,
        seats: List<PlayerSeat>,
        unlockedPool: List<ItemType> = ItemType.entries.filter { it.rarity == ItemRarity.STARTER },
        playerItemUsageCounts: Map<String, Int> = emptyMap(),
        rng: Random = Random.Default
    ): ItemModeSession {
        require(seats.size in 2..4) { "Item Mode multiplayer requires 2..4 seats, got ${seats.size}" }
        val normalizedSeats = seats.mapIndexed { idx, seat -> seat.copy(seatIndex = idx) }
        val clampedW = baseRuleset.boardWidth.coerceIn(MIN_BOARD_SIZE, MAX_BOARD_SIZE)
        val clampedH = baseRuleset.boardHeight.coerceIn(MIN_BOARD_SIZE, MAX_BOARD_SIZE)
        val pool = unlockedPool.ifEmpty { ItemType.entries.filter { it.rarity == ItemRarity.STARTER } }

        val cleanRuleset = baseRuleset.copy(
            id = if (baseRuleset.id.startsWith("item_mode_")) baseRuleset.id else "item_mode_${clampedW}x${clampedH}",
            boardWidth = clampedW,
            boardHeight = clampedH,
            allowStealBlank = true,
            minBagSizeForSwap = 1,
            matchClock = MatchClockConfig(mode = MatchClockMode.NONE)
        )

        val rawBoard = MatchEngine.createBoard(cleanRuleset)
        val board = rawBoard.copy(
            bonusSquares = rawBoard.bonusSquares.filterValues { it == BonusSquareType.BLOCKED }
        )
        val itemDrops = generateSparseItemDropCoords(board, rng)

        val dist = LanguageRegistry.resolveTileDistribution(cleanRuleset)
        val expanded = dist.expandToBagTiles().mapIndexed { idx, t -> t.copy(id = idx + 1) }
        val bag = expanded.shuffled(rng).toMutableList()
        val nextId = expanded.size + 1

        val racks = LinkedHashMap<Int, List<Tile>>()
        val inventories = LinkedHashMap<Int, List<ItemInstance>>()
        var itemId = 1
        for (seat in normalizedSeats) {
            racks[seat.seatIndex] = drawFromBag(bag, cleanRuleset.rackSize)
            val startingTypes = pickStartingItems(pool, STARTING_ITEMS_PER_SEAT, playerItemUsageCounts, rng)
            inventories[seat.seatIndex] = startingTypes.map { ItemInstance(itemId++, it) }
        }

        val initialShift = ShiftyBoardEngine.pickInitialShift(board, sessionId, cleanRuleset)
        return ItemModeSession(
            sessionId = sessionId,
            ruleset = cleanRuleset,
            board = board,
            seats = normalizedSeats,
            racks = racks,
            scores = normalizedSeats.associate { it.seatIndex to 0 },
            tileBag = bag.toList(),
            nextTileId = nextId,
            activeSeatIndex = 0,
            turnNumber = 1,
            availablePool = pool,
            inventories = inventories,
            nextItemInstanceId = itemId,
            itemDropCoords = itemDrops,
            playerItemUsageCounts = playerItemUsageCounts,
            pendingBoardShift = initialShift
        )
    }

    /**
     * Generates sparse, evenly distributed Item Drop bonus squares across [board].
     * Strictly guarantees count <= 10% of total board squares (~8.5% target), never overlapping
     * the start zone, blocked squares, or existing placed tiles.
     */
    fun generateSparseItemDropCoords(board: Board, rng: Random = Random.Default): Set<Coord> {
        val totalCells = board.width * board.height
        val maxAllowed = kotlin.math.floor(totalCells * ITEM_DROP_MAX_RATIO).toInt().coerceAtLeast(1)
        val targetCount = kotlin.math.floor(totalCells * ITEM_DROP_TARGET_RATIO).toInt().coerceIn(1, maxAllowed)

        val candidates = ArrayList<Coord>(totalCells)
        for (y in 0 until board.height) {
            for (x in 0 until board.width) {
                val c = Coord(x, y)
                if (board.startZone.contains(c)) continue
                if (board.isBlocked(c)) continue
                if (board.tileAt(c) != null) continue
                candidates.add(c)
            }
        }
        if (candidates.isEmpty()) return emptySet()

        val chosen = LinkedHashSet<Coord>()
        val midX = board.width / 2
        val midY = board.height / 2
        val quadrants = listOf(
            candidates.filter { it.x < midX && it.y < midY }.shuffled(rng),
            candidates.filter { it.x >= midX && it.y < midY }.shuffled(rng),
            candidates.filter { it.x < midX && it.y >= midY }.shuffled(rng),
            candidates.filter { it.x >= midX && it.y >= midY }.shuffled(rng)
        )

        fun isWellSpaced(c: Coord, minDist: Int): Boolean {
            return chosen.all { other ->
                kotlin.math.abs(other.x - c.x) + kotlin.math.abs(other.y - c.y) >= minDist
            }
        }

        // Round-robin through quadrants for balanced, sparse coverage
        for (minDist in listOf(3, 2, 1)) {
            if (chosen.size >= targetCount) break
            var madeProgress = true
            while (chosen.size < targetCount && madeProgress) {
                madeProgress = false
                for (q in quadrants) {
                    if (chosen.size >= targetCount) break
                    val pick = q.firstOrNull { it !in chosen && isWellSpaced(it, minDist) }
                    if (pick != null) {
                        chosen.add(pick)
                        madeProgress = true
                    }
                }
            }
        }
        return chosen.toSet()
    }

    fun asSyntheticMatchState(session: ItemModeSession, seatIndex: Int, boardOverride: Board = session.board): MatchState {
        return MatchState(
            matchId = session.sessionId,
            ruleset = session.ruleset.copy(
                boardWidth = boardOverride.width,
                boardHeight = boardOverride.height
            ),
            board = boardOverride,
            seats = session.seats,
            racks = session.racks,
            rackCounts = session.racks.mapValues { it.value.size },
            scores = session.scores,
            remainingBagCount = session.tileBag.size,
            activeSeatIndex = seatIndex,
            turnNumber = session.turnNumber,
            turnHistory = session.turnHistory,
            consecutiveScorelessTurns = session.consecutiveScorelessTurns,
            status = if (session.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS,
            pendingBoardShift = session.pendingBoardShift,
            lastBoardShift = session.lastBoardShift
        )
    }

    /**
     * AI-facing synthetic board view that:
     * 1. Marks empty orthogonal neighbors of [ItemModeSession.cagedCoords] as temporarily BLOCKED
     *    so the bot cleanly searches only valid uncaged anchors.
     * 2. Marks caged blanks on the board as non-stealable so the bot never wastes turns trying to
     *    exchange a caged blank (forbidden by [previewPlay]).
     * 3. Filters any currently banned letters out of the AI's playable rack (when the bag is empty
     *    and free-swap couldn't exchange them) so the AI still finds legal plays with its other tiles.
     * 4. Exposes ONLY [seatIndex]'s own rack (never other seats' private racks).
     */
    private fun asSyntheticMatchStateForAi(session: ItemModeSession, seatIndex: Int): MatchState {
        val aiBoard = if (session.cagedCoords.isEmpty()) {
            session.board
        } else {
            val blockedBonuses = session.board.bonusSquares.toMutableMap()
            val dirs = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
            for (c in session.cagedCoords) {
                for ((dx, dy) in dirs) {
                    val n = Coord(c.x + dx, c.y + dy)
                    if (n.x in 0 until session.board.width &&
                        n.y in 0 until session.board.height &&
                        session.board.tileAt(n) == null
                    ) {
                        blockedBonuses[n] = BonusSquareType.BLOCKED
                    }
                }
            }
            val updatedTiles = session.board.placedTiles.mapValues { (coord, placed) ->
                if (coord in session.cagedCoords && placed.tile.isBlank) {
                    placed.copy(
                        tile = placed.tile.copy(
                            symbol = placed.tile.effectiveSymbol,
                            isBlank = false,
                            assignedBlankSymbol = null
                        )
                    )
                } else {
                    placed
                }
            }
            session.board.copy(bonusSquares = blockedBonuses.toMap(), placedTiles = updatedTiles)
        }
        val baseRack = session.racks[seatIndex].orEmpty()
        val playableRack = if (session.bannedLetters.isEmpty()) {
            baseRack
        } else {
            baseRack.filter { it.isBlank || it.symbol.uppercase() !in session.bannedLetters }
        }
        return asSyntheticMatchState(session, seatIndex, boardOverride = aiBoard).copy(
            racks = mapOf(seatIndex to playableRack)
        )
    }

    /**
     * Builds the strictly fair public (plus legally active item-effect) context for Item Mode AI.
     * - Only passes [AiPlayerEngine.AiTurnContext.knownOpponentRack] when this AI seat holds an
     *   active [ItemType.PEEK_RACK] effect.
     * - Only passes [AiPlayerEngine.AiTurnContext.revealedBagTiles] when [ItemType.REVEAL_BAG] is
     *   publicly active (unordered multiset; draw order is never inspected).
     * - Evaluates public Item Drop squares, armed 2× Golden Word, and incoming Word Stealer warnings.
     */
    internal fun buildAiContext(
        session: ItemModeSession,
        seatIndex: Int,
        tier: Int
    ): AiPlayerEngine.AiTurnContext {
        val peek = session.peekEffectsBySeat[seatIndex]?.takeIf { it.turnsRemaining > 0 }
        val knownOppRack = peek?.let { effect ->
            effect.targetSeatIndex to session.racks[effect.targetSeatIndex].orEmpty()
        }
        val revealedBag = if (session.isBagRevealed()) session.tileBag else null
        val heldCount = session.heldItems(seatIndex).size
        val isWordStealTarget = seatIndex in session.wordStealTargetToThief
        val isDoubleWordArmed = session.doubleWordArmedSeat == seatIndex
        val dropCoords = if (session.isFrenzyActive) emptySet() else session.itemDropCoords
        val dropSlotValue = when {
            tier <= 2 -> 4.0
            tier <= 5 -> 6.5
            else -> 8.5
        }
        val hasModeModifier = dropCoords.isNotEmpty() || isWordStealTarget || isDoubleWordArmed
        val evaluator: ((List<TilePlacementInput>, List<FormedWord>, Int) -> Double)? = if (!hasModeModifier) {
            null
        } else {
            { placements, _, rawScore ->
                var delta = 0.0
                val effectiveWordScore = if (isDoubleWordArmed) {
                    rawScore + minOf(rawScore, MAX_DOUBLE_WORD_BONUS)
                } else {
                    rawScore
                }
                if (isDoubleWordArmed) {
                    delta += minOf(rawScore, MAX_DOUBLE_WORD_BONUS).toDouble()
                }
                if (isWordStealTarget && tier >= 4) {
                    // Opponent will steal all word points: net swing is -effectiveWordScore instead of +effectiveWordScore.
                    // Prefer playing a cheap dump word to waste the thief's Word Stealer, just like a human.
                    delta -= 2.0 * effectiveWordScore
                }
                if (dropCoords.isNotEmpty()) {
                    val dropsHit = placements.count { it.coord in dropCoords && session.board.tileAt(it.coord) == null }
                    if (dropsHit > 0) {
                        val openSlots = (MAX_HELD_ITEMS - heldCount).coerceAtLeast(0)
                        val asItems = minOf(dropsHit, openSlots)
                        val asOverflowBonus = (dropsHit - asItems).coerceAtLeast(0)
                        delta += asItems * dropSlotValue + asOverflowBonus * FULL_INVENTORY_DROP_BONUS_PTS
                    }
                }
                delta
            }
        }
        return AiPlayerEngine.AiTurnContext(
            knownOpponentRack = knownOppRack,
            revealedBagTiles = revealedBag,
            bonusScoreEvaluator = evaluator
        )
    }

    // ---- Move Validation & Execution (supports Overwrite Tile, Banned Letters, 2x Word, Extra Turn, Frenzy!) ----

    fun previewPlay(
        session: ItemModeSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        blankExchanges: List<BlankExchange> = emptyList()
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid("Match is finished", code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS)
        }
        if (!session.isFrenzyActive && session.activeSeatIndex != seatIndex) {
            return MatchEngine.MovePreviewResult.Invalid("Not your turn", code = MatchEngine.InvalidMoveCode.NOT_YOUR_TURN)
        }
        if (placements.isEmpty()) {
            return MatchEngine.MovePreviewResult.Invalid("Place at least one tile", code = MatchEngine.InvalidMoveCode.NO_TILES_PLACED)
        }

        val rack = session.racks[seatIndex].orEmpty()
        val effectiveRack = if (blankExchanges.isNotEmpty()) {
            MatchEngine.applyBlankExchanges(session.board, rack, blankExchanges)?.second ?: rack
        } else {
            rack
        }
        val rackById = effectiveRack.associateBy { it.id }

        // Enforce Letter Embargo (banned letters cannot be newly placed, including via blank assignment)
        if (session.bannedLetters.isNotEmpty()) {
            for (p in placements) {
                val tile = rackById[p.tileId] ?: continue
                val sym = if (tile.isBlank) p.assignedBlankSymbol.orEmpty().uppercase() else tile.symbol.uppercase()
                if (sym.isNotEmpty() && sym in session.bannedLetters) {
                    return MatchEngine.MovePreviewResult.Invalid(
                        reason = "Letter '$sym' is banned! Swap banned tiles for free first.",
                        code = MatchEngine.InvalidMoveCode.WORDS_BANNED
                    )
                }
            }
        }

        // Enforce Caged Words: cannot steal blanks from, overwrite, or play adjacent to / off of caged tiles
        if (session.cagedCoords.isNotEmpty()) {
            if (blankExchanges.any { it.boardCoord in session.cagedCoords }) {
                return MatchEngine.MovePreviewResult.Invalid(
                    reason = "Cannot exchange a blank inside a caged word",
                    code = MatchEngine.InvalidMoveCode.SQUARE_BLOCKED
                )
            }
            val dirs = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
            for (p in placements) {
                if (p.coord in session.cagedCoords) {
                    return MatchEngine.MovePreviewResult.Invalid(
                        reason = "Caged tiles cannot be overwritten or played off of",
                        code = MatchEngine.InvalidMoveCode.SQUARE_BLOCKED
                    )
                }
                val touchesCaged = dirs.any { (dx, dy) ->
                    Coord(p.coord.x + dx, p.coord.y + dy) in session.cagedCoords
                }
                if (touchesCaged) {
                    return MatchEngine.MovePreviewResult.Invalid(
                        reason = "Cannot play off caged words!",
                        code = MatchEngine.InvalidMoveCode.SQUARE_BLOCKED
                    )
                }
            }
        }

        // Handle Tile Stacker (OVERWRITE_TILE): allow at most 1 placement on an already-occupied square
        val occupiedTargets = placements.filter { session.board.tileAt(it.coord) != null }
        val syntheticBoard = if (occupiedTargets.isNotEmpty()) {
            if (session.overwriteArmedSeat != seatIndex || occupiedTargets.size > 1) {
                return MatchEngine.MovePreviewResult.Invalid(
                    reason = "Square is already occupied",
                    code = MatchEngine.InvalidMoveCode.SQUARE_OCCUPIED
                )
            }
            val stackCoord = occupiedTargets.first().coord
            if (stackCoord in session.stackedCoords) {
                return MatchEngine.MovePreviewResult.Invalid(
                    reason = "Tile is already stacked and locked",
                    code = MatchEngine.InvalidMoveCode.SQUARE_OCCUPIED
                )
            }
            if (stackCoord in session.cagedCoords) {
                return MatchEngine.MovePreviewResult.Invalid(
                    reason = "Caged tile cannot be overwritten",
                    code = MatchEngine.InvalidMoveCode.SQUARE_BLOCKED
                )
            }
            if (session.board.bonusAt(stackCoord) == BonusSquareType.BLOCKED) {
                return MatchEngine.MovePreviewResult.Invalid(
                    reason = "Square is blocked",
                    code = MatchEngine.InvalidMoveCode.SQUARE_BLOCKED
                )
            }
            // Temporarily lift the underlying tile so MatchEngine validates every new main & cross word
            session.board.copy(placedTiles = session.board.placedTiles - stackCoord)
        } else {
            session.board
        }

        val synthetic = asSyntheticMatchState(session, seatIndex, boardOverride = syntheticBoard)
        val allowDisconnected = session.islandAnchorArmedSeat == seatIndex && occupiedTargets.isEmpty()
        val basePreview = MatchEngine.previewPlay(
            synthetic,
            seatIndex,
            TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
            lexicon,
            allowDisconnected = allowDisconnected
        )
        if (basePreview is MatchEngine.MovePreviewResult.Valid) {
            // Double-check no formed word passes through any caged coordinate
            if (session.cagedCoords.isNotEmpty() &&
                basePreview.formedWords.any { w -> w.coords.any { it in session.cagedCoords } }
            ) {
                return MatchEngine.MovePreviewResult.Invalid(
                    reason = "Cannot play off caged words!",
                    code = MatchEngine.InvalidMoveCode.SQUARE_BLOCKED
                )
            }
            if (session.doubleWordArmedSeat == seatIndex) {
                val cappedBonus = minOf(basePreview.totalScore, MAX_DOUBLE_WORD_BONUS)
                return basePreview.copy(totalScore = basePreview.totalScore + cappedBonus)
            }
        }
        return basePreview
    }

    fun applyPlay(
        session: ItemModeSession,
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon,
        blankExchanges: List<BlankExchange> = emptyList(),
        rng: Random = Random.Default
    ): ItemModeSession? {
        val preview = previewPlay(session, seatIndex, placements, lexicon, blankExchanges) as? MatchEngine.MovePreviewResult.Valid
            ?: return null

        val baseRack = session.racks[seatIndex].orEmpty()
        val (boardAfterSteals, effectiveRack) = if (blankExchanges.isNotEmpty()) {
            MatchEngine.applyBlankExchanges(session.board, baseRack, blankExchanges) ?: return null
        } else {
            session.board to baseRack
        }
        val rackById = effectiveRack.associateBy { it.id }
        val updatedTiles = boardAfterSteals.placedTiles.toMutableMap()
        val updatedBonuses = boardAfterSteals.bonusSquares.toMutableMap()
        val usedIds = HashSet<Int>()
        val newStacked = session.stackedCoords.toMutableSet()
        val newCaged = session.cagedCoords.toMutableSet()
        val remainingItemDrops = session.itemDropCoords.toMutableSet()
        var coveredDropSquares = 0

        for (p in placements) {
            val tile = rackById[p.tileId] ?: return null
            val effTile = if (tile.isBlank) tile.copy(assignedBlankSymbol = p.assignedBlankSymbol) else tile
            val wasOccupied = updatedTiles.containsKey(p.coord)
            if (wasOccupied) newStacked.add(p.coord)
            if (!wasOccupied && remainingItemDrops.remove(p.coord)) {
                coveredDropSquares++
            }
            // Consume any seeded Hotspot multiplier square once a tile lands on it so Tile Stacker can't double-dip
            val existingBonus = updatedBonuses[p.coord]
            if (existingBonus != null && existingBonus != BonusSquareType.BLOCKED) {
                updatedBonuses.remove(p.coord)
            }
            updatedTiles[p.coord] = PlacedTile(p.coord, effTile, session.turnNumber)
            usedIds.add(tile.id)
        }

        val didCageThisPlay = session.cagedWordsArmedSeat == seatIndex
        if (didCageThisPlay) {
            for (p in placements) {
                newCaged.add(p.coord)
            }
        }

        val bagMutable = session.tileBag.toMutableList()
        val remainingRack = effectiveRack.filterNot { it.id in usedIds }
        // On the final turn of Overflow Rack (turnsLeft == 1), refill only to base rackSize
        // so the +3 rack expansion lasts strictly OVERFLOW_DURATION_TURNS instead of leaking into turn 3.
        val expiringOverflow = !session.isFrenzyActive && (session.extraRackTurnsLeftBySeat[seatIndex] ?: 0) == 1
        val targetLimit = if (expiringOverflow) session.ruleset.rackSize else session.effectiveRackLimit(seatIndex)
        val drawCount = (targetLimit - remainingRack.size).coerceAtLeast(0)
        val drawn = drawFromBag(bagMutable, drawCount)
        val newRack = remainingRack + drawn

        val updatedBoard = boardAfterSteals.copy(
            placedTiles = updatedTiles.toMap(),
            bonusSquares = updatedBonuses.toMap()
        )
        val updatedRacks = session.racks + (seatIndex to newRack)
        val actorSeat = session.seats.firstOrNull { it.seatIndex == seatIndex }
        val actorName = actorSeat?.displayName ?: "Player ${seatIndex + 1}"

        // Sparse Item Drop bonus squares award items when covered (capped at MAX_HELD_ITEMS = 2);
        // covering extra drops with a full inventory converts each excess drop into a +6 pt consolation bonus.
        val myScoreBefore = session.scores[seatIndex] ?: 0
        val bestOtherScore = session.scores.filterKeys { it != seatIndex }.values.maxOrNull() ?: 0
        val isTrailing = (bestOtherScore - myScoreBefore) >= COMEBACK_DEFICIT_PTS
        val isBigLeader = (myScoreBefore - bestOtherScore) >= LEADER_CAP_MARGIN_PTS

        var updatedInventories = session.inventories
        var nextItemId = session.nextItemInstanceId
        var awardedType: ItemType? = null
        var overflowDropBonusPts = 0
        var gainedDrops = 0
        if (!session.isFrenzyActive && session.availablePool.isNotEmpty() && coveredDropSquares > 0) {
            val currentItems = updatedInventories[seatIndex].orEmpty().toMutableList()
            val boardHasWords = findZappableBoardWords(updatedBoard).isNotEmpty()
            repeat(coveredDropSquares) {
                if (currentItems.size < MAX_HELD_ITEMS) {
                    val dropped = pickBalancedPoolItem(
                        pool = session.availablePool,
                        bannedLetters = session.bannedLetters,
                        isTrailing = isTrailing,
                        isBigLeader = isBigLeader,
                        isOnBonusTurn = session.isOnBonusTurn,
                        playerItemUsageCounts = session.playerItemUsageCounts,
                        hasCagedTiles = newCaged.isNotEmpty(),
                        hasMirrorableHistory = session.recentActivatedItems.isNotEmpty(),
                        hasBoardWords = boardHasWords,
                        rng = rng
                    )
                    awardedType = dropped
                    currentItems.add(ItemInstance(nextItemId++, dropped))
                    gainedDrops++
                } else {
                    overflowDropBonusPts += FULL_INVENTORY_DROP_BONUS_PTS
                }
            }
            if (gainedDrops > 0) {
                updatedInventories = updatedInventories + (seatIndex to currentItems.toList())
            }
        }

        // Build detailed score components for this word play
        val wordParts = mutableListOf<ScorePart>()
        var formedWordsSum = 0
        for (fw in preview.formedWords) {
            wordParts.add(ScorePart(label = fw.displayLabel(), points = fw.score))
            formedWordsSum += fw.score
        }
        val fullRackBonusPts = if (placements.size >= session.ruleset.rackSize) session.ruleset.fullRackBonus else 0
        if (fullRackBonusPts > 0) {
            wordParts.add(ScorePart(label = "Full-Rack Bonus", points = fullRackBonusPts))
        }
        val doubleWordBonusPts = (preview.totalScore - formedWordsSum - fullRackBonusPts).coerceAtLeast(0)
        if (doubleWordBonusPts > 0) {
            wordParts.add(ScorePart(label = "2× Golden Word", points = doubleWordBonusPts))
        }

        val thiefSeat = session.wordStealTargetToThief[seatIndex]
        val thiefName = thiefSeat?.let { ts ->
            session.seats.firstOrNull { it.seatIndex == ts }?.displayName ?: "Player ${ts + 1}"
        }
        val wordScore = preview.totalScore
        val nextWordStealMap = if (thiefSeat != null) {
            session.wordStealTargetToThief - seatIndex
        } else {
            session.wordStealTargetToThief
        }

        val updatedScoresMutable = session.scores.toMutableMap()
        val newScoreEntries = session.scoreEntries.toMutableList()
        val wordStr = preview.formedWords.joinToString(" + ") { it.word }
        val actorScoreDelta: Int

        if (thiefSeat != null && thiefName != null) {
            // Word Stealer diverts ALL word points to the thief; actor gets 0 from the word itself
            actorScoreDelta = overflowDropBonusPts
            updatedScoresMutable[seatIndex] = (updatedScoresMutable[seatIndex] ?: 0) + overflowDropBonusPts
            updatedScoresMutable[thiefSeat] = (updatedScoresMutable[thiefSeat] ?: 0) + wordScore
            newScoreEntries.add(
                ScoreBreakdownEntry(
                    turnNumber = session.turnNumber,
                    seatIndex = seatIndex,
                    kind = ScoreEntryKind.STOLEN_WORD_LOSS,
                    title = wordStr,
                    totalDelta = 0,
                    parts = wordParts,
                    note = "Stolen by $thiefName (Word Stealer)"
                )
            )
            newScoreEntries.add(
                ScoreBreakdownEntry(
                    turnNumber = session.turnNumber,
                    seatIndex = thiefSeat,
                    kind = ScoreEntryKind.STOLEN_WORD_GAIN,
                    title = "Word Stealer: $wordStr",
                    totalDelta = wordScore,
                    parts = wordParts,
                    note = "Stolen from $actorName"
                )
            )
            if (overflowDropBonusPts > 0) {
                newScoreEntries.add(
                    ScoreBreakdownEntry(
                        turnNumber = session.turnNumber,
                        seatIndex = seatIndex,
                        kind = ScoreEntryKind.DROP_BONUS,
                        title = "Full-Bag Item Drop Bonus",
                        totalDelta = overflowDropBonusPts
                    )
                )
            }
        } else {
            actorScoreDelta = wordScore + overflowDropBonusPts
            updatedScoresMutable[seatIndex] = (updatedScoresMutable[seatIndex] ?: 0) + actorScoreDelta
            newScoreEntries.add(
                ScoreBreakdownEntry(
                    turnNumber = session.turnNumber,
                    seatIndex = seatIndex,
                    kind = ScoreEntryKind.WORD_PLAY,
                    title = wordStr,
                    totalDelta = wordScore,
                    parts = wordParts
                )
            )
            if (overflowDropBonusPts > 0) {
                newScoreEntries.add(
                    ScoreBreakdownEntry(
                        turnNumber = session.turnNumber,
                        seatIndex = seatIndex,
                        kind = ScoreEntryKind.DROP_BONUS,
                        title = "Full-Bag Item Drop Bonus",
                        totalDelta = overflowDropBonusPts
                    )
                )
            }
        }
        val updatedScores = updatedScoresMutable.toMap()

        val record = TurnRecord(
            turnNumber = session.turnNumber,
            seatIndex = seatIndex,
            playerId = actorSeat?.playerId ?: "item-p-$seatIndex",
            action = TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
            formedWords = preview.formedWords,
            scoreDelta = actorScoreDelta,
            timestampEpochMs = System.currentTimeMillis()
        )

        val events = session.recentEvents.toMutableList()
        val cageSuffix = if (didCageThisPlay) " (CAGED!)" else ""
        val dropBonusSuffix = if (overflowDropBonusPts > 0) " (+$overflowDropBonusPts full-bag drop bonus)" else ""
        val playMessage = if (thiefSeat != null && thiefName != null) {
            "$actorName played $wordStr — $thiefName STOLE +$wordScore pts with Word Stealer!$cageSuffix$dropBonusSuffix"
        } else {
            "$actorName played $wordStr (+$actorScoreDelta)$cageSuffix$dropBonusSuffix"
        }
        events.add(
            ItemEvent(
                sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                seatIndex = seatIndex,
                actorName = actorName,
                message = playMessage
            )
        )
        if (gainedDrops > 0) {
            events.add(
                ItemEvent(
                    sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                    seatIndex = seatIndex,
                    actorName = actorName,
                    message = if (gainedDrops == 1) "$actorName claimed an Item Drop!" else "$actorName claimed $gainedDrops Item Drops!",
                    itemType = awardedType,
                    isItemActivation = false
                )
            )
        }

        val nextOverwriteArmed = if (session.overwriteArmedSeat == seatIndex) null else session.overwriteArmedSeat
        val nextDoubleWordArmed = if (session.doubleWordArmedSeat == seatIndex) null else session.doubleWordArmedSeat
        val nextCagedArmed = if (didCageThisPlay) null else session.cagedWordsArmedSeat
        val nextIslandArmed = if (session.islandAnchorArmedSeat == seatIndex) null else session.islandAnchorArmedSeat
        val humanWordsDelta = if (seatIndex == session.humanSeatIndex()) 1 else 0

        var next = session.copy(
            board = updatedBoard,
            racks = updatedRacks,
            scores = updatedScores,
            tileBag = bagMutable.toList(),
            turnNumber = session.turnNumber + 1,
            turnHistory = session.turnHistory + record,
            consecutiveScorelessTurns = 0,
            inventories = updatedInventories,
            nextItemInstanceId = nextItemId,
            overwriteArmedSeat = nextOverwriteArmed,
            doubleWordArmedSeat = nextDoubleWordArmed,
            cagedWordsArmedSeat = nextCagedArmed,
            islandAnchorArmedSeat = nextIslandArmed,
            wordStealTargetToThief = nextWordStealMap,
            stackedCoords = newStacked,
            cagedCoords = newCaged,
            itemDropCoords = remainingItemDrops.toSet(),
            recentEvents = events.takeLast(MAX_RECENT_EVENTS),
            scoreEntries = newScoreEntries.toList(),
            totalWordsPlayedByHuman = session.totalWordsPlayedByHuman + humanWordsDelta,
            lastAwardedItem = if (seatIndex == session.humanSeatIndex()) awardedType else session.lastAwardedItem
        )

        // Check out-of-tiles win
        if (newRack.isEmpty() && bagMutable.isEmpty()) {
            return finalizeSession(next, "$actorName went out!", wentOutSeatIndex = seatIndex)
        }

        if (next.isFrenzyActive) {
            // In Blitz Frenzy, update bots for spot collisions without changing turns!
            next = notifyFrenzyBotsOfBoardMutation(next, actorSeatIndex = seatIndex, lexicon = lexicon, rng = rng)
            return next
        }

        return advanceTurnAndDecayTimedEffects(next, finishingSeat = seatIndex)
    }

    /**
     * **FREE Banned-Letter Exchange**: Any player holding tiles matching [ItemModeSession.bannedLetters]
     * can swap all of them out for fresh tiles from the bag WITHOUT spending their turn!
     */
    fun freeExchangeBannedTiles(
        session: ItemModeSession,
        seatIndex: Int,
        rng: Random = Random.Default
    ): ItemModeSession? {
        if (session.isFinished || session.bannedLetters.isEmpty() || session.tileBag.isEmpty()) return null
        if (!session.isFrenzyActive && session.activeSeatIndex != seatIndex) return null
        val rack = session.racks[seatIndex].orEmpty()
        val bannedOnRack = rack.filter { !it.isBlank && it.symbol.uppercase() in session.bannedLetters }
        if (bannedOnRack.isEmpty()) return null

        val swapCount = minOf(bannedOnRack.size, session.tileBag.size)
        val toSwap = bannedOnRack.take(swapCount)
        val toSwapIds = toSwap.map { it.id }.toSet()

        val bagMutable = session.tileBag.toMutableList()
        val drawn = drawFromBag(bagMutable, swapCount)
        bagMutable.addAll(toSwap)
        bagMutable.shuffle(rng)

        val newRack = rack.filterNot { it.id in toSwapIds } + drawn
        val actorName = session.seats.firstOrNull { it.seatIndex == seatIndex }?.displayName ?: "Player ${seatIndex + 1}"
        val events = (session.recentEvents + ItemEvent(
            sequenceNumber = (session.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
            seatIndex = seatIndex,
            actorName = actorName,
            message = "$actorName exchanged $swapCount banned tile(s) for free!"
        )).takeLast(MAX_RECENT_EVENTS)

        return session.copy(
            racks = session.racks + (seatIndex to newRack),
            tileBag = bagMutable.toList(),
            recentEvents = events
        )
    }

    fun applySwap(
        session: ItemModeSession,
        seatIndex: Int,
        tileIds: List<Int>,
        rng: Random = Random.Default
    ): ItemModeSession? {
        if (session.isFinished || tileIds.isEmpty() || session.tileBag.isEmpty()) return null
        if (!session.isFrenzyActive && session.activeSeatIndex != seatIndex) return null
        val rack = session.racks[seatIndex].orEmpty()
        val idSet = tileIds.toSet()
        val toSwap = rack.filter { it.id in idSet }
        if (toSwap.isEmpty() || toSwap.size > session.tileBag.size) return null

        val bagMutable = session.tileBag.toMutableList()
        val drawn = drawFromBag(bagMutable, toSwap.size)
        bagMutable.addAll(toSwap.map { if (it.isBlank) it.copy(assignedBlankSymbol = null) else it })
        bagMutable.shuffle(rng)

        val newRack = rack.filterNot { it.id in idSet } + drawn
        val actorSeat = session.seats.firstOrNull { it.seatIndex == seatIndex }
        val actorName = actorSeat?.displayName ?: "Player ${seatIndex + 1}"
        val record = TurnRecord(
            turnNumber = session.turnNumber,
            seatIndex = seatIndex,
            playerId = actorSeat?.playerId ?: "item-p-$seatIndex",
            action = TurnAction.TileSwap(toSwap.map { it.id }),
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = System.currentTimeMillis()
        )
        val events = (session.recentEvents + ItemEvent(
            sequenceNumber = (session.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
            seatIndex = seatIndex,
            actorName = actorName,
            message = "$actorName swapped ${toSwap.size} tiles"
        )).takeLast(MAX_RECENT_EVENTS)

        val next = session.copy(
            racks = session.racks + (seatIndex to newRack),
            tileBag = bagMutable.toList(),
            turnNumber = session.turnNumber + 1,
            turnHistory = session.turnHistory + record,
            consecutiveScorelessTurns = session.consecutiveScorelessTurns + 1,
            recentEvents = events
        )
        if (next.isFrenzyActive) return next
        return advanceTurnAndDecayTimedEffects(next, finishingSeat = seatIndex)
    }

    fun applyPass(session: ItemModeSession, seatIndex: Int): ItemModeSession? {
        if (session.isFinished) return null
        if (!session.isFrenzyActive && session.activeSeatIndex != seatIndex) return null
        val actorSeat = session.seats.firstOrNull { it.seatIndex == seatIndex }
        val actorName = actorSeat?.displayName ?: "Player ${seatIndex + 1}"
        val record = TurnRecord(
            turnNumber = session.turnNumber,
            seatIndex = seatIndex,
            playerId = actorSeat?.playerId ?: "item-p-$seatIndex",
            action = TurnAction.Pass,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = System.currentTimeMillis()
        )
        val scoreless = session.consecutiveScorelessTurns + 1
        val events = (session.recentEvents + ItemEvent(
            sequenceNumber = (session.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
            seatIndex = seatIndex,
            actorName = actorName,
            message = "$actorName passed"
        )).takeLast(MAX_RECENT_EVENTS)

        val next = session.copy(
            turnNumber = session.turnNumber + 1,
            turnHistory = session.turnHistory + record,
            consecutiveScorelessTurns = scoreless,
            recentEvents = events
        )
        if (scoreless >= session.seats.size * 2) {
            return finalizeSession(next, "All players passed twice")
        }
        if (next.isFrenzyActive) return next
        return advanceTurnAndDecayTimedEffects(next, finishingSeat = seatIndex)
    }

    // ---- Single-Use Item Activation Engine ----

    /** Counts placed tiles currently sitting on the outer 1-tile ring of [board]. */
    fun outerRingTileCount(board: Board): Int {
        return board.placedTiles.keys.count { c ->
            c.x == 0 || c.x == board.width - 1 || c.y == 0 || c.y == board.height - 1
        }
    }

    /**
     * Returns all valid empty board squares where a Hotspot Seed (`2L`/`3L`/`2W`/`3W`) may be planted.
     * Squares must be empty, unblocked, not an Item Drop, not already a bonus square, and within
     * Chebyshev distance 2 of an existing uncaged tile (or board center on an empty board).
     */
    fun validHotspotCoords(session: ItemModeSession): Set<Coord> {
        val board = session.board
        if (session.activeHotspotCount() >= maxHotspotsForBoard(board)) return emptySet()
        val anchors = if (board.placedTiles.isNotEmpty()) {
            val uncaged = board.placedTiles.keys.filterNot { it in session.cagedCoords }
            uncaged.ifEmpty { board.placedTiles.keys.toList() }
        } else {
            listOf(Coord(board.width / 2, board.height / 2))
        }
        val cagedBlockedNeighbors = if (session.cagedCoords.isEmpty()) {
            emptySet()
        } else {
            val dirs = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
            session.cagedCoords.flatMap { c -> dirs.map { (dx, dy) -> Coord(c.x + dx, c.y + dy) } }.toSet()
        }
        val out = LinkedHashSet<Coord>()
        for (y in 0 until board.height) {
            for (x in 0 until board.width) {
                val c = Coord(x, y)
                if (board.tileAt(c) != null) continue
                if (board.isBlocked(c)) continue
                if (board.bonusAt(c) != BonusSquareType.NONE) continue
                if (c in session.itemDropCoords) continue
                if (c in cagedBlockedNeighbors) continue
                val nearAnchor = anchors.any { a ->
                    kotlin.math.abs(a.x - c.x) <= 2 && kotlin.math.abs(a.y - c.y) <= 2
                }
                if (nearAnchor) out.add(c)
            }
        }
        return out
    }

    /** Returns true when Drop Beacon can spawn at least 1 new Item Drop square on [session]'s board. */
    fun canSpawnDropBeacon(session: ItemModeSession): Boolean {
        val board = session.board
        if (session.itemDropCoords.size >= maxDropBeaconCount(board)) return false
        for (y in 0 until board.height) {
            for (x in 0 until board.width) {
                val c = Coord(x, y)
                if (board.startZone.contains(c)) continue
                if (board.isBlocked(c) || board.tileAt(c) != null) continue
                if (board.bonusAt(c) != BonusSquareType.NONE) continue
                if (c in session.itemDropCoords) continue
                return true
            }
        }
        return false
    }

    /**
     * Authoritative usability check shared by the engine, AI, and UI item belt.
     * Enforces 1 item per turn, no item chaining during Hyper Blitz, cooldowns, immunities,
     * and anti-exploit safeguards.
     */
    fun canUseItem(session: ItemModeSession, seatIndex: Int, type: ItemType): Boolean {
        if (session.isFinished || session.isFrenzyActive) return false
        if (session.activeSeatIndex != seatIndex) return false
        if (session.itemsUsedThisTurn >= MAX_ITEMS_PER_TURN) return false
        return when (type) {
            ItemType.ROTATE_90 -> session.board.placedTiles.isNotEmpty()
            ItemType.OVERWRITE_TILE ->
                session.overwriteArmedSeat != seatIndex &&
                    session.board.placedTiles.keys.any { it !in session.stackedCoords && it !in session.cagedCoords }
            ItemType.PEEK_RACK -> session.seats.any { it.seatIndex != seatIndex }
            ItemType.OVERFLOW_RACK ->
                (session.extraRackSlotsBySeat[seatIndex] ?: 0) == 0 && session.tileBag.isNotEmpty()
            ItemType.REVEAL_BAG -> session.tileBag.isNotEmpty()
            ItemType.CAGED_WORDS ->
                session.cagedWordsArmedSeat != seatIndex &&
                    session.hasUncagedBoardTiles() &&
                    session.cagedCoords.size < maxCagedTilesForBoard(session.board)
            ItemType.BAN_LETTER -> true
            ItemType.UNBAN_LETTER -> session.bannedLetters.isNotEmpty()
            ItemType.EXTRA_TURN ->
                !session.isOnBonusTurn && (session.extraTurnsQueuedBySeat[seatIndex] ?: 0) == 0
            ItemType.SCRAMBLE_RACK ->
                session.tileBag.size >= MIN_BAG_FOR_SCRAMBLE &&
                    session.seats.any { !session.hasScrambleImmunity(it.seatIndex) && session.racks[it.seatIndex].orEmpty().isNotEmpty() }
            ItemType.EXPAND_BOARD ->
                session.board.width < MAX_BOARD_SIZE && session.board.height < MAX_BOARD_SIZE
            ItemType.SHRINK_BOARD ->
                session.board.width > MIN_BOARD_SIZE &&
                    session.board.height > MIN_BOARD_SIZE &&
                    outerRingTileCount(session.board) <= MAX_SHRINK_DROPPED_TILES
            ItemType.BLITZ_FRENZY -> session.frenzyCooldownTurns == 0
            ItemType.DOUBLE_WORD_BLESSING -> session.doubleWordArmedSeat != seatIndex
            ItemType.WILDCARD_FORGE -> session.racks[seatIndex].orEmpty().any { !it.isBlank }
            ItemType.FREE_MULLIGAN ->
                session.tileBag.isNotEmpty() && session.racks[seatIndex].orEmpty().isNotEmpty()
            ItemType.BALANCED_DRAFT ->
                session.tileBag.isNotEmpty() && session.racks[seatIndex].orEmpty().any { !it.isBlank }
            ItemType.CAGE_BREAKER -> session.cagedCoords.isNotEmpty()
            ItemType.DROP_BEACON -> canSpawnDropBeacon(session)
            ItemType.HOTSPOT_DOUBLE_LETTER,
            ItemType.HOTSPOT_TRIPLE_LETTER,
            ItemType.HOTSPOT_DOUBLE_WORD,
            ItemType.HOTSPOT_TRIPLE_WORD -> validHotspotCoords(session).isNotEmpty()
            ItemType.ISLAND_ANCHOR ->
                session.islandAnchorArmedSeat != seatIndex && session.board.placedTiles.isNotEmpty()
            ItemType.GILD_TILE ->
                session.racks[seatIndex].orEmpty().any { !it.isBlank && it.points < MAX_GILDED_TILE_POINTS }
            ItemType.TILE_CLONE -> {
                val r = session.racks[seatIndex].orEmpty()
                r.any { !it.isBlank } && r.size < session.ruleset.rackSize + OVERFLOW_EXTRA_SLOTS + 1
            }
            ItemType.WORD_ZAPPER -> findZappableBoardWords(session.board).isNotEmpty()
            ItemType.WORD_STEALER ->
                session.seats.any { it.seatIndex != seatIndex && it.seatIndex !in session.wordStealTargetToThief }
            ItemType.MIRROR_CHARM -> {
                val mirrored = session.lastMirrorableItemForSeat(seatIndex)
                mirrored != null && mirrored != ItemType.MIRROR_CHARM && canUseItem(session, seatIndex, mirrored)
            }
        }
    }

    /**
     * Scans [board] for all contiguous horizontal and vertical words (length >= 2)
     * eligible to be removed by [ItemType.WORD_ZAPPER].
     */
    fun findZappableBoardWords(board: Board): List<BoardWordCandidate> {
        if (board.placedTiles.isEmpty()) return emptyList()
        val found = mutableListOf<BoardWordCandidate>()
        // Horizontal words
        for (y in 0 until board.height) {
            var x = 0
            while (x < board.width) {
                if (board.tileAt(Coord(x, y)) == null) {
                    x++
                    continue
                }
                val startX = x
                val coords = mutableListOf<Coord>()
                val sb = StringBuilder()
                while (x < board.width) {
                    val pt = board.tileAt(Coord(x, y)) ?: break
                    coords.add(Coord(x, y))
                    sb.append(pt.tile.effectiveSymbol.ifEmpty { "?" })
                    x++
                }
                if (coords.size >= 2) {
                    found.add(BoardWordCandidate(word = sb.toString(), coords = coords, horizontal = true))
                }
                if (x == startX) x++
            }
        }
        // Vertical words
        for (x in 0 until board.width) {
            var y = 0
            while (y < board.height) {
                if (board.tileAt(Coord(x, y)) == null) {
                    y++
                    continue
                }
                val startY = y
                val coords = mutableListOf<Coord>()
                val sb = StringBuilder()
                while (y < board.height) {
                    val pt = board.tileAt(Coord(x, y)) ?: break
                    coords.add(Coord(x, y))
                    sb.append(pt.tile.effectiveSymbol.ifEmpty { "?" })
                    y++
                }
                if (coords.size >= 2) {
                    found.add(BoardWordCandidate(word = sb.toString(), coords = coords, horizontal = false))
                }
                if (y == startY) y++
            }
        }
        return found.sortedWith(compareByDescending<BoardWordCandidate> { it.coords.size }.thenBy { it.word })
    }

    /**
     * Activates and permanently consumes the single-use [itemInstanceId] held by [seatIndex].
     * Returns null if the item is not owned, cannot currently be applied, or has an invalid target.
     */
    fun useItem(
        session: ItemModeSession,
        seatIndex: Int,
        itemInstanceId: Int,
        target: ItemTarget = ItemTarget.None,
        rng: Random = Random.Default
    ): ItemModeSession? {
        if (session.isFinished || session.isFrenzyActive) return null
        if (session.activeSeatIndex != seatIndex) return null
        if (session.itemsUsedThisTurn >= MAX_ITEMS_PER_TURN) return null
        val held = session.inventories[seatIndex].orEmpty()
        val instance = held.firstOrNull { it.instanceId == itemInstanceId } ?: return null
        if (!canUseItem(session, seatIndex, instance.type)) return null

        val effectiveType: ItemType
        val mirrorPrefix: String
        if (instance.type == ItemType.MIRROR_CHARM) {
            val mirrored = session.lastMirrorableItemForSeat(seatIndex) ?: return null
            if (mirrored == ItemType.MIRROR_CHARM || !canUseItem(session, seatIndex, mirrored)) return null
            effectiveType = mirrored
            mirrorPrefix = "Mirror Charm → "
        } else {
            effectiveType = instance.type
            mirrorPrefix = ""
        }

        val remainingHeld = held.filterNot { it.instanceId == itemInstanceId }
        val actorName = session.seats.firstOrNull { it.seatIndex == seatIndex }?.displayName ?: "Player ${seatIndex + 1}"
        val humanItemDelta = if (seatIndex == session.humanSeatIndex()) 1 else 0

        fun withConsumed(
            updated: ItemModeSession,
            eventMsg: String
        ): ItemModeSession {
            val finalMsg = if (mirrorPrefix.isNotEmpty()) "$mirrorPrefix$eventMsg" else eventMsg
            val evs = (updated.recentEvents + ItemEvent(
                sequenceNumber = (updated.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
                seatIndex = seatIndex,
                actorName = actorName,
                message = finalMsg,
                itemType = instance.type,
                isItemActivation = true
            )).takeLast(MAX_RECENT_EVENTS)
            val nextUsageCounts = if (humanItemDelta > 0) {
                val prev = (updated.playerItemUsageCounts[instance.type.id] ?: 0).coerceAtLeast(0)
                updated.playerItemUsageCounts + (instance.type.id to (prev + 1))
            } else {
                updated.playerItemUsageCounts
            }
            val nextHistory = if (effectiveType != ItemType.MIRROR_CHARM) {
                (updated.recentActivatedItems + (seatIndex to effectiveType)).takeLast(12)
            } else {
                updated.recentActivatedItems
            }
            return updated.copy(
                inventories = updated.inventories + (seatIndex to remainingHeld),
                itemsUsedThisTurn = updated.itemsUsedThisTurn + 1,
                recentEvents = evs,
                recentActivatedItems = nextHistory,
                totalItemsUsedByHuman = updated.totalItemsUsedByHuman + humanItemDelta,
                playerItemUsageCounts = nextUsageCounts
            )
        }

        return when (effectiveType) {
            ItemType.ROTATE_90 -> {
                if (session.board.placedTiles.isEmpty()) return null
                val rotated = rotateBoard90Clockwise(session.board)
                fun rot(c: Coord): Coord = Coord(session.board.height - 1 - c.y, c.x)
                val rotatedStacked = session.stackedCoords.map(::rot).toSet()
                val rotatedCaged = session.cagedCoords.map(::rot).toSet()
                val rotatedDrops = session.itemDropCoords.map(::rot).toSet()
                val base = session.copy(
                    board = rotated,
                    ruleset = session.ruleset.copy(boardWidth = rotated.width, boardHeight = rotated.height),
                    stackedCoords = rotatedStacked,
                    cagedCoords = rotatedCaged,
                    itemDropCoords = rotatedDrops
                )
                withConsumed(base, "$actorName rotated the board 90°!")
            }

            ItemType.OVERWRITE_TILE -> {
                if (session.overwriteArmedSeat == seatIndex ||
                    session.board.placedTiles.keys.none { it !in session.stackedCoords && it !in session.cagedCoords }
                ) {
                    return null
                }
                withConsumed(
                    session.copy(overwriteArmedSeat = seatIndex),
                    "$actorName armed Tile Stacker (place on an unstacked, uncaged tile)!"
                )
            }

            ItemType.PEEK_RACK -> {
                val targetSeat = (target as? ItemTarget.Seat)?.seatIndex
                    ?: session.seats.firstOrNull { it.seatIndex != seatIndex }?.seatIndex
                    ?: return null
                if (targetSeat == seatIndex || session.seats.none { it.seatIndex == targetSeat }) return null
                val targetName = session.seats.first { it.seatIndex == targetSeat }.displayName
                withConsumed(
                    session.copy(
                        peekEffectsBySeat = session.peekEffectsBySeat + (seatIndex to PeekEffect(targetSeat, PEEK_DURATION_TURNS))
                    ),
                    "$actorName peeked at $targetName's rack!"
                )
            }

            ItemType.OVERFLOW_RACK -> {
                if ((session.extraRackSlotsBySeat[seatIndex] ?: 0) > 0 || session.tileBag.isEmpty()) return null
                val bagMutable = session.tileBag.toMutableList()
                val drawn = drawFromBag(bagMutable, OVERFLOW_EXTRA_SLOTS)
                val currentRack = session.racks[seatIndex].orEmpty()
                val base = session.copy(
                    racks = session.racks + (seatIndex to (currentRack + drawn)),
                    tileBag = bagMutable.toList(),
                    extraRackSlotsBySeat = session.extraRackSlotsBySeat + (seatIndex to OVERFLOW_EXTRA_SLOTS),
                    extraRackTurnsLeftBySeat = session.extraRackTurnsLeftBySeat + (seatIndex to OVERFLOW_DURATION_TURNS)
                )
                withConsumed(base, "$actorName expanded rack (+${drawn.size} tiles, max ${base.effectiveRackLimit(seatIndex)})!")
            }

            ItemType.REVEAL_BAG -> {
                if (session.tileBag.isEmpty()) return null
                val duration = scaledRevealBagDuration(session.seats.size)
                withConsumed(
                    session.copy(bagRevealedTurnsLeft = maxOf(session.bagRevealedTurnsLeft, duration)),
                    "$actorName revealed the tile bag to everyone!"
                )
            }

            ItemType.CAGED_WORDS -> {
                if (session.cagedWordsArmedSeat == seatIndex ||
                    !session.hasUncagedBoardTiles() ||
                    session.cagedCoords.size >= maxCagedTilesForBoard(session.board)
                ) return null
                withConsumed(
                    session.copy(cagedWordsArmedSeat = seatIndex),
                    "$actorName armed Caged Words — their next played tiles cannot be played off of!"
                )
            }

            ItemType.BAN_LETTER -> {
                val letter = (target as? ItemTarget.Letter)?.symbol?.trim()?.uppercase()
                    ?.takeIf { it.isNotEmpty() } ?: return null
                if (letter in session.bannedLetters) return null
                val nextBans = session.bannedLetterTurnsLeft.toMutableMap()
                var replaced: String? = null
                if (nextBans.size >= MAX_BANNED_LETTERS) {
                    val oldest = nextBans.minByOrNull { it.value }?.key
                    if (oldest != null) {
                        nextBans.remove(oldest)
                        replaced = oldest
                    }
                }
                val banDuration = scaledBanDuration(session.seats.size)
                nextBans[letter] = banDuration
                val replaceNote = if (replaced != null) " (lifted '$replaced')" else ""
                withConsumed(
                    session.copy(bannedLetterTurnsLeft = nextBans.toMap()),
                    "$actorName banned '$letter' for ${banDuration}t$replaceNote! (Free swap enabled)"
                )
            }

            ItemType.UNBAN_LETTER -> {
                if (session.bannedLetters.isEmpty()) return null
                val chosen = (target as? ItemTarget.Letter)?.symbol?.trim()?.uppercase()
                val toRemove = if (chosen != null && chosen in session.bannedLetters) chosen else session.bannedLetters.first()
                val updatedScores = session.scores + (seatIndex to ((session.scores[seatIndex] ?: 0) + UNBAN_AMNESTY_BONUS))
                val entry = ScoreBreakdownEntry(
                    turnNumber = session.turnNumber,
                    seatIndex = seatIndex,
                    kind = ScoreEntryKind.ITEM_BONUS,
                    title = "Letter Amnesty ('$toRemove')",
                    totalDelta = UNBAN_AMNESTY_BONUS
                )
                withConsumed(
                    session.copy(
                        bannedLetterTurnsLeft = session.bannedLetterTurnsLeft - toRemove,
                        scores = updatedScores,
                        scoreEntries = session.scoreEntries + entry
                    ),
                    "$actorName unbanned '$toRemove' (+$UNBAN_AMNESTY_BONUS amnesty pts)!"
                )
            }

            ItemType.EXTRA_TURN -> {
                if (session.isOnBonusTurn || (session.extraTurnsQueuedBySeat[seatIndex] ?: 0) > 0) return null
                withConsumed(
                    session.copy(extraTurnsQueuedBySeat = session.extraTurnsQueuedBySeat + (seatIndex to 1)),
                    "$actorName gained +1 extra turn!"
                )
            }

            ItemType.SCRAMBLE_RACK -> {
                val targetSeat = (target as? ItemTarget.Seat)?.seatIndex ?: seatIndex
                if (session.seats.none { it.seatIndex == targetSeat }) return null
                if (session.hasScrambleImmunity(targetSeat)) return null
                val oldRack = session.racks[targetSeat].orEmpty()
                if (oldRack.isEmpty() || session.tileBag.size < MIN_BAG_FOR_SCRAMBLE) return null
                val targetCount = oldRack.size
                val bagMutable = session.tileBag.toMutableList()
                // Return target's tiles to bag, shuffle, and draw back the EXACT same number of tiles!
                bagMutable.addAll(oldRack.map { if (it.isBlank) it.copy(assignedBlankSymbol = null) else it })
                bagMutable.shuffle(rng)
                val replacement = drawFromBag(bagMutable, targetCount)
                val targetName = session.seats.first { it.seatIndex == targetSeat }.displayName
                val immunityTurns = scaledScrambleImmunity(session.seats.size)
                withConsumed(
                    session.copy(
                        racks = session.racks + (targetSeat to replacement),
                        tileBag = bagMutable.toList(),
                        scrambleImmunityTurnsBySeat = session.scrambleImmunityTurnsBySeat + (targetSeat to immunityTurns)
                    ),
                    "$actorName replaced $targetName's rack (${replacement.size} fresh tiles; ${immunityTurns}t shield)!"
                )
            }

            ItemType.EXPAND_BOARD -> {
                if (session.board.width >= MAX_BOARD_SIZE || session.board.height >= MAX_BOARD_SIZE) return null
                val expanded = expandBoardByOneRing(session.board)
                val shiftedStacked = session.stackedCoords.map { Coord(it.x + 1, it.y + 1) }.toSet()
                val shiftedCaged = session.cagedCoords.map { Coord(it.x + 1, it.y + 1) }.toSet()
                val shiftedDrops = session.itemDropCoords.map { Coord(it.x + 1, it.y + 1) }.toMutableSet()
                val maxAllowed = kotlin.math.floor(expanded.width * expanded.height * ITEM_DROP_MAX_RATIO).toInt().coerceAtLeast(1)
                if (shiftedDrops.size < maxAllowed) {
                    val outerRing = buildList {
                        for (x in 0 until expanded.width) {
                            add(Coord(x, 0))
                            add(Coord(x, expanded.height - 1))
                        }
                        for (y in 1 until (expanded.height - 1)) {
                            add(Coord(0, y))
                            add(Coord(expanded.width - 1, y))
                        }
                    }.filter { !expanded.isBlocked(it) && expanded.tileAt(it) == null }.shuffled(rng)
                    var added = 0
                    for (c in outerRing) {
                        if (added >= 2 || shiftedDrops.size >= maxAllowed) break
                        if (shiftedDrops.all { kotlin.math.abs(it.x - c.x) + kotlin.math.abs(it.y - c.y) >= 3 }) {
                            shiftedDrops.add(c)
                            added++
                        }
                    }
                }
                withConsumed(
                    session.copy(
                        board = expanded,
                        ruleset = session.ruleset.copy(boardWidth = expanded.width, boardHeight = expanded.height),
                        stackedCoords = shiftedStacked,
                        cagedCoords = shiftedCaged,
                        itemDropCoords = shiftedDrops.toSet()
                    ),
                    "$actorName expanded the board to ${expanded.width}×${expanded.height}!"
                )
            }

            ItemType.SHRINK_BOARD -> {
                if (session.board.width <= MIN_BOARD_SIZE || session.board.height <= MIN_BOARD_SIZE) return null
                if (outerRingTileCount(session.board) > MAX_SHRINK_DROPPED_TILES) return null
                val shrinkResult = shrinkBoardByOneRingWithRecycled(session.board)
                val shrunk = shrinkResult.board
                val bagMutable = session.tileBag.toMutableList()
                if (shrinkResult.recycledTiles.isNotEmpty()) {
                    bagMutable.addAll(shrinkResult.recycledTiles)
                    bagMutable.shuffle(rng)
                }
                fun shiftIn(coords: Set<Coord>): Set<Coord> = coords
                    .filter { it.x in 1 until (session.board.width - 1) && it.y in 1 until (session.board.height - 1) }
                    .map { Coord(it.x - 1, it.y - 1) }
                    .toSet()
                val shiftedStacked = shiftIn(session.stackedCoords)
                val shiftedCaged = shiftIn(session.cagedCoords)
                val shiftedDrops = shiftIn(session.itemDropCoords)
                val recycledNote = if (shrinkResult.recycledTiles.isNotEmpty()) {
                    " (${shrinkResult.recycledTiles.size} edge tile(s) recycled to bag)"
                } else ""
                withConsumed(
                    session.copy(
                        board = shrunk,
                        ruleset = session.ruleset.copy(boardWidth = shrunk.width, boardHeight = shrunk.height),
                        tileBag = bagMutable.toList(),
                        stackedCoords = shiftedStacked,
                        cagedCoords = shiftedCaged,
                        itemDropCoords = shiftedDrops
                    ),
                    "$actorName shrank the board to ${shrunk.width}×${shrunk.height}$recycledNote!"
                )
            }

            ItemType.BLITZ_FRENZY -> {
                if (session.frenzyCooldownTurns > 0) return null
                val bots = LinkedHashMap<Int, FreeForAllEngine.BotThinkState>()
                for (s in session.seats) {
                    if (s.kind == PlayerKind.AI) {
                        val stagger = FRENZY_HUMAN_GRACE_MS + (s.seatIndex - 1) * 700L + rng.nextLong(0L, 600L)
                        bots[s.seatIndex] = FreeForAllEngine.BotThinkState(
                            seatIndex = s.seatIndex,
                            phase = FreeForAllEngine.BotPhase.SCANNING,
                            remainingDelayMs = stagger,
                            totalPhaseDelayMs = stagger
                        )
                    }
                }
                withConsumed(
                    session.copy(
                        frenzyRemainingMs = BLITZ_FRENZY_DURATION_MS,
                        frenzyBotStates = bots
                    ),
                    "$actorName triggered 25s HYPER BLITZ — Unlimited Turns for Everyone!"
                )
            }

            ItemType.DOUBLE_WORD_BLESSING -> {
                if (session.doubleWordArmedSeat == seatIndex) return null
                withConsumed(
                    session.copy(doubleWordArmedSeat = seatIndex),
                    "$actorName activated 2× Golden Word (+$MAX_DOUBLE_WORD_BONUS cap)!"
                )
            }

            ItemType.WILDCARD_FORGE -> {
                val rack = session.racks[seatIndex].orEmpty()
                val chosenId = (target as? ItemTarget.RackTile)?.tileId
                    ?: rack.firstOrNull { !it.isBlank }?.id
                    ?: return null
                val idx = rack.indexOfFirst { it.id == chosenId && !it.isBlank }
                if (idx < 0) return null
                val oldTile = rack[idx]
                val forgedBlank = Tile(id = oldTile.id, symbol = "", points = 0, isBlank = true)
                val updatedRack = rack.toMutableList().apply { set(idx, forgedBlank) }
                withConsumed(
                    session.copy(racks = session.racks + (seatIndex to updatedRack)),
                    "$actorName forged '${oldTile.symbol}' into a Blank tile!"
                )
            }

            ItemType.FREE_MULLIGAN -> {
                val rack = session.racks[seatIndex].orEmpty()
                if (rack.isEmpty() || session.tileBag.isEmpty()) return null
                val maxSwap = minOf(FREE_MULLIGAN_MAX_TILES, session.tileBag.size)
                val requestedIds = when (target) {
                    is ItemTarget.RackTiles -> {
                        val unique = target.tileIds.distinct()
                        if (unique.isEmpty() || unique.size > maxSwap) return null
                        unique
                    }
                    ItemTarget.None -> rack.take(maxSwap).map { it.id }
                    else -> return null
                }
                val idSet = requestedIds.toSet()
                val toSwap = rack.filter { it.id in idSet }
                if (toSwap.size != idSet.size || toSwap.size > session.tileBag.size) return null
                val bagMutable = session.tileBag.toMutableList()
                val drawn = drawFromBag(bagMutable, toSwap.size)
                bagMutable.addAll(toSwap.map { if (it.isBlank) it.copy(assignedBlankSymbol = null) else it })
                bagMutable.shuffle(rng)
                val newRack = rack.filterNot { it.id in idSet } + drawn
                withConsumed(
                    session.copy(
                        racks = session.racks + (seatIndex to newRack),
                        tileBag = bagMutable.toList()
                    ),
                    "$actorName used Free Mulligan (${toSwap.size} tile(s) swapped with no turn cost)!"
                )
            }

            ItemType.BALANCED_DRAFT -> {
                val rack = session.racks[seatIndex].orEmpty()
                val nonBlank = rack.filterNot { it.isBlank }
                if (nonBlank.isEmpty() || session.tileBag.isEmpty()) return null
                val wantVowels = (target as? ItemTarget.DraftPreference)?.wantVowels ?: true
                val maxSwap = minOf(BALANCED_DRAFT_MAX_TILES, nonBlank.size, session.tileBag.size)
                // Swap opposite-class non-blank tiles first (e.g., consonants when drafting vowels), then fallback to duplicates/lowest pts
                val opposite = nonBlank.filter { isVowelSymbol(it.symbol) != wantVowels }
                val same = nonBlank.filter { isVowelSymbol(it.symbol) == wantVowels }.sortedBy { it.points }
                val toSwap = (opposite + same).take(maxSwap)
                val toSwapIds = toSwap.map { it.id }.toSet()

                val bagMutable = session.tileBag.toMutableList()
                val drawn = ArrayList<Tile>(toSwap.size)
                repeat(toSwap.size) {
                    val matchIdx = bagMutable.indexOfFirst { !it.isBlank && isVowelSymbol(it.symbol) == wantVowels }
                    val picked = if (matchIdx >= 0) bagMutable.removeAt(matchIdx) else bagMutable.removeAt(0)
                    drawn.add(picked)
                }
                bagMutable.addAll(toSwap)
                bagMutable.shuffle(rng)
                val newRack = rack.filterNot { it.id in toSwapIds } + drawn
                val kindLabel = if (wantVowels) "vowel(s)" else "consonant(s)"
                withConsumed(
                    session.copy(
                        racks = session.racks + (seatIndex to newRack),
                        tileBag = bagMutable.toList()
                    ),
                    "$actorName drafted ${drawn.size} $kindLabel via Balanced Draft!"
                )
            }

            ItemType.CAGE_BREAKER -> {
                if (session.cagedCoords.isEmpty()) return null
                val center = (target as? ItemTarget.BoardCoord)?.coord
                    ?.takeIf { it in session.cagedCoords }
                    ?: session.cagedCoords.first()
                val shattered = session.cagedCoords.filter { c ->
                    kotlin.math.abs(c.x - center.x) <= 1 && kotlin.math.abs(c.y - center.y) <= 1
                }.toSet()
                if (shattered.isEmpty()) return null
                val updatedScores = session.scores + (seatIndex to ((session.scores[seatIndex] ?: 0) + CAGE_BREAKER_BONUS))
                val entry = ScoreBreakdownEntry(
                    turnNumber = session.turnNumber,
                    seatIndex = seatIndex,
                    kind = ScoreEntryKind.ITEM_BONUS,
                    title = "Cage Breaker (${shattered.size} tile(s))",
                    totalDelta = CAGE_BREAKER_BONUS
                )
                withConsumed(
                    session.copy(
                        cagedCoords = session.cagedCoords - shattered,
                        scores = updatedScores,
                        scoreEntries = session.scoreEntries + entry
                    ),
                    "$actorName shattered ${shattered.size} caged tile(s) (+$CAGE_BREAKER_BONUS pts)!"
                )
            }

            ItemType.DROP_BEACON -> {
                val board = session.board
                val maxAllowed = maxDropBeaconCount(board)
                val needed = minOf(DROP_BEACON_SPAWN_COUNT, (maxAllowed - session.itemDropCoords.size).coerceAtLeast(0))
                if (needed <= 0) return null
                val openCandidates = buildList {
                    for (y in 0 until board.height) {
                        for (x in 0 until board.width) {
                            val c = Coord(x, y)
                            if (board.startZone.contains(c)) continue
                            if (board.isBlocked(c) || board.tileAt(c) != null) continue
                            if (board.bonusAt(c) != BonusSquareType.NONE) continue
                            if (c in session.itemDropCoords) continue
                            add(c)
                        }
                    }
                }.shuffled(rng)
                if (openCandidates.isEmpty()) return null
                val nextDrops = session.itemDropCoords.toMutableSet()
                var added = 0
                for (minDist in listOf(3, 2, 1)) {
                    for (c in openCandidates) {
                        if (added >= needed) break
                        if (c in nextDrops) continue
                        if (nextDrops.all { kotlin.math.abs(it.x - c.x) + kotlin.math.abs(it.y - c.y) >= minDist }) {
                            nextDrops.add(c)
                            added++
                        }
                    }
                }
                if (added == 0) return null
                withConsumed(
                    session.copy(itemDropCoords = nextDrops.toSet()),
                    "$actorName deployed Drop Beacon (+$added ★ Item Drop square(s))!"
                )
            }

            ItemType.HOTSPOT_DOUBLE_LETTER,
            ItemType.HOTSPOT_TRIPLE_LETTER,
            ItemType.HOTSPOT_DOUBLE_WORD,
            ItemType.HOTSPOT_TRIPLE_WORD -> {
                val bonusType = effectiveType.hotspotBonusType ?: return null
                val validCoords = validHotspotCoords(session)
                if (validCoords.isEmpty()) return null
                val chosen = (target as? ItemTarget.BoardCoord)?.coord
                    ?.takeIf { it in validCoords }
                    ?: return null
                val updatedBoard = session.board.copy(
                    bonusSquares = session.board.bonusSquares + (chosen to bonusType)
                )
                withConsumed(
                    session.copy(board = updatedBoard),
                    "$actorName planted a ${bonusType.code} Hotspot at (${chosen.x + 1}, ${chosen.y + 1})!"
                )
            }

            ItemType.ISLAND_ANCHOR -> {
                if (session.islandAnchorArmedSeat == seatIndex || session.board.placedTiles.isEmpty()) return null
                withConsumed(
                    session.copy(islandAnchorArmedSeat = seatIndex),
                    "$actorName armed Island Anchor — next word can start anywhere on the board!"
                )
            }

            ItemType.GILD_TILE -> {
                val rack = session.racks[seatIndex].orEmpty()
                val chosenId = (target as? ItemTarget.RackTile)?.tileId
                    ?: rack.firstOrNull { !it.isBlank && it.points < MAX_GILDED_TILE_POINTS }?.id
                    ?: return null
                val idx = rack.indexOfFirst { it.id == chosenId && !it.isBlank && it.points < MAX_GILDED_TILE_POINTS }
                if (idx < 0) return null
                val oldTile = rack[idx]
                val gildedPoints = (oldTile.points + GILD_TILE_BONUS_PTS).coerceAtMost(MAX_GILDED_TILE_POINTS)
                val gilded = oldTile.copy(points = gildedPoints)
                val updatedRack = rack.toMutableList().apply { set(idx, gilded) }
                withConsumed(
                    session.copy(racks = session.racks + (seatIndex to updatedRack)),
                    "$actorName gilded '${oldTile.symbol}' (${oldTile.points} → $gildedPoints pts)!"
                )
            }

            ItemType.TILE_CLONE -> {
                val rack = session.racks[seatIndex].orEmpty()
                if (rack.size >= session.ruleset.rackSize + OVERFLOW_EXTRA_SLOTS + 1) return null
                val chosenId = (target as? ItemTarget.RackTile)?.tileId
                    ?: rack.firstOrNull { !it.isBlank }?.id
                    ?: return null
                val oldTile = rack.firstOrNull { it.id == chosenId && !it.isBlank } ?: return null
                val cloned = oldTile.copy(id = session.nextTileId)
                withConsumed(
                    session.copy(
                        racks = session.racks + (seatIndex to (rack + cloned)),
                        nextTileId = session.nextTileId + 1
                    ),
                    "$actorName cloned '${oldTile.symbol}' onto their rack!"
                )
            }

            ItemType.WORD_ZAPPER -> {
                val words = findZappableBoardWords(session.board)
                if (words.isEmpty()) return null
                val requestedSet = (target as? ItemTarget.BoardWord)?.coords?.toSet()
                val chosen = if (requestedSet != null) {
                    words.firstOrNull { it.coords.toSet() == requestedSet } ?: return null
                } else {
                    words.first()
                }
                val removeSet = chosen.coords.toSet()
                val recycled = chosen.coords.mapNotNull { c ->
                    session.board.tileAt(c)?.tile?.let { t ->
                        if (t.isBlank) t.copy(assignedBlankSymbol = null) else t
                    }
                }
                val nextBag = session.tileBag.toMutableList()
                if (recycled.isNotEmpty()) {
                    nextBag.addAll(recycled)
                    nextBag.shuffle(rng)
                }
                val nextBoard = session.board.withoutPlacements(removeSet)
                withConsumed(
                    session.copy(
                        board = nextBoard,
                        tileBag = nextBag.toList(),
                        stackedCoords = session.stackedCoords - removeSet,
                        cagedCoords = session.cagedCoords - removeSet
                    ),
                    "$actorName zapped '${chosen.word}' off the board (scores kept)!"
                )
            }

            ItemType.WORD_STEALER -> {
                val targetSeat = (target as? ItemTarget.Seat)?.seatIndex
                    ?: session.seats.firstOrNull { it.seatIndex != seatIndex && it.seatIndex !in session.wordStealTargetToThief }?.seatIndex
                    ?: return null
                if (targetSeat == seatIndex || session.seats.none { it.seatIndex == targetSeat }) return null
                if (targetSeat in session.wordStealTargetToThief) return null
                val targetName = session.seats.first { it.seatIndex == targetSeat }.displayName
                withConsumed(
                    session.copy(
                        wordStealTargetToThief = session.wordStealTargetToThief + (targetSeat to seatIndex)
                    ),
                    "$actorName armed Word Stealer on $targetName — their next word's points go to $actorName!"
                )
            }

            ItemType.MIRROR_CHARM -> null
        }
    }

    // ---- Real-Time Blitz Frenzy Ticker (Unlimited Turns for Everyone!) ----

    fun tickFrenzy(
        session: ItemModeSession,
        deltaMs: Long,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default,
        aiBudgetMs: Long = 200L
    ): FrenzyTickResult {
        if (!session.isFrenzyActive || deltaMs <= 0L) {
            return FrenzyTickResult(session = session)
        }

        val nextRemMs = (session.frenzyRemainingMs - deltaMs).coerceAtLeast(0L)
        if (nextRemMs == 0L) {
            val cooldown = scaledFrenzyCooldown(session.seats.size)
            val evs = (session.recentEvents + ItemEvent(
                sequenceNumber = (session.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
                seatIndex = session.activeSeatIndex,
                actorName = "Blitz",
                message = "Hyper Blitz ended — back to turns (${cooldown}t cooldown)!"
            )).takeLast(MAX_RECENT_EVENTS)
            return FrenzyTickResult(
                session = session.copy(
                    frenzyRemainingMs = 0L,
                    frenzyBotStates = emptyMap(),
                    frenzyCooldownTurns = cooldown,
                    itemsUsedThisTurn = 0,
                    recentEvents = evs
                ),
                frenzyJustEnded = true
            )
        }

        var current = session.copy(frenzyRemainingMs = nextRemMs)
        val newlyOccupied = LinkedHashSet<Coord>()
        val botCount = current.seats.count { it.kind == PlayerKind.AI }.coerceAtLeast(1)

        val updatedBots = current.frenzyBotStates.toMutableMap()
        val readySeats = mutableListOf<Int>()
        for ((seatIdx, bot) in updatedBots) {
            if (bot.phase == FreeForAllEngine.BotPhase.STUCK) continue
            val rem = (bot.remainingDelayMs - deltaMs).coerceAtLeast(0L)
            updatedBots[seatIdx] = bot.copy(remainingDelayMs = rem)
            if (rem == 0L) readySeats.add(seatIdx)
        }
        current = current.copy(frenzyBotStates = updatedBots.toMap())

        for (seatIdx in readySeats.shuffled(rng)) {
            if (!current.isFrenzyActive) break
            val bot = current.frenzyBotStates[seatIdx] ?: continue
            if (bot.remainingDelayMs > 0L) continue
            val seat = current.seats.firstOrNull { it.seatIndex == seatIdx } ?: continue

            when (bot.phase) {
                FreeForAllEngine.BotPhase.SCANNING, FreeForAllEngine.BotPhase.RECONSIDERING -> {
                    // Free banned-tile swap for bot if needed
                    if (current.hasBannedTilesOnRack(seatIdx) && current.tileBag.isNotEmpty()) {
                        current = freeExchangeBannedTiles(current, seatIdx, rng) ?: current
                    }
                    val syn = asSyntheticMatchStateForAi(current, seatIdx)
                    val symbols = LanguageRegistry.resolveTileDistribution(current.ruleset).nonBlankSymbols
                        .filterNot { it.uppercase() in current.bannedLetters }
                    val tier = seat.aiTier ?: 6
                    val decision = AiPlayerEngine.decide(
                        state = syn,
                        seatIndex = seatIdx,
                        lexicon = lexicon,
                        tier = tier,
                        activeSymbols = symbols,
                        budgetMs = aiBudgetMs,
                        rng = rng,
                        style = seat.aiStyle,
                        context = buildAiContext(current, seatIdx, tier)
                    )
                    val action = decision.action
                    val nextBot = if (action is TurnAction.PlayWords) {
                        val pv = previewPlay(current, seatIdx, action.placements, lexicon, action.blankExchanges)
                        if (pv is MatchEngine.MovePreviewResult.Valid) {
                            val wordLen = pv.formedWords.maxOfOrNull { it.coords.size } ?: action.placements.size
                            val delay = FreeForAllEngine.computePlayDelayMs(
                                aiTier = tier,
                                wordLength = wordLen,
                                tilesPlaced = action.placements.size,
                                botCount = botCount,
                                rng = rng
                            )
                            bot.copy(
                                phase = FreeForAllEngine.BotPhase.PLACING,
                                remainingDelayMs = delay,
                                totalPhaseDelayMs = delay,
                                plannedPlacements = action.placements,
                                plannedBlankExchanges = action.blankExchanges,
                                plannedWordLength = wordLen
                            )
                        } else {
                            bot.copy(
                                phase = FreeForAllEngine.BotPhase.SCANNING,
                                remainingDelayMs = 2_000L,
                                totalPhaseDelayMs = 2_000L
                            )
                        }
                    } else {
                        bot.copy(
                            phase = FreeForAllEngine.BotPhase.STUCK,
                            remainingDelayMs = 0L,
                            totalPhaseDelayMs = 0L
                        )
                    }
                    current = current.copy(frenzyBotStates = current.frenzyBotStates + (seatIdx to nextBot))
                }

                FreeForAllEngine.BotPhase.PLACING -> {
                    val pv = previewPlay(current, seatIdx, bot.plannedPlacements, lexicon, bot.plannedBlankExchanges)
                    if (pv is MatchEngine.MovePreviewResult.Valid) {
                        val applied = applyPlay(current, seatIdx, bot.plannedPlacements, lexicon, bot.plannedBlankExchanges, rng)
                        if (applied != null) {
                            newlyOccupied.addAll(bot.plannedPlacements.map { it.coord })
                            current = applied
                        }
                    } else {
                        val directHit = bot.plannedPlacements.any { current.board.tileAt(it.coord) != null }
                        val delay = FreeForAllEngine.computeReconsiderDelayMs(
                            aiTier = seat.aiTier ?: 6,
                            plannedTilesCount = bot.plannedPlacements.size.coerceAtLeast(1),
                            directCollision = directHit,
                            botCount = botCount,
                            rng = rng
                        )
                        current = current.copy(
                            frenzyBotStates = current.frenzyBotStates + (
                                seatIdx to bot.copy(
                                    phase = FreeForAllEngine.BotPhase.RECONSIDERING,
                                    remainingDelayMs = delay,
                                    totalPhaseDelayMs = delay,
                                    plannedPlacements = emptyList(),
                                    plannedBlankExchanges = emptyList(),
                                    reconsiderCount = bot.reconsiderCount + 1
                                )
                                )
                        )
                    }
                }

                else -> Unit
            }
        }

        return FrenzyTickResult(
            session = current,
            newlyOccupiedCoords = newlyOccupied
        )
    }

    // ---- Turn-Based AI Turn (Uses Items Strategically!) ----

    fun applyAiTurn(
        session: ItemModeSession,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default,
        budgetMs: Long = 280L
    ): ItemModeSession {
        if (session.isFinished || session.activeSeatIndex != seatIndex || session.isFrenzyActive) return session
        val seat = session.seats.firstOrNull { it.seatIndex == seatIndex } ?: return session
        var working = session

        // 1. Free-swap any banned letters first
        if (working.hasBannedTilesOnRack(seatIndex) && working.tileBag.isNotEmpty()) {
            working = freeExchangeBannedTiles(working, seatIndex, rng) ?: working
        }

        // 2. Smartly consider using 1 held single-use item (probability scaled by AI difficulty tier)
        val tier = seat.aiTier ?: 6
        val aiItemChance = when {
            tier <= 3 -> 0.20
            tier <= 7 -> 0.35
            else -> 0.50
        }
        val usableHeld = working.heldItems(seatIndex).filter { canUseItem(working, seatIndex, it.type) }
        var aiOverwritePlay: List<TilePlacementInput>? = null
        var aiIslandPlay: List<TilePlacementInput>? = null
        if (usableHeld.isNotEmpty() && rng.nextDouble() < aiItemChance) {
            val chosenItem = usableHeld[rng.nextInt(usableHeld.size)]
            if (chosenItem.type == ItemType.OVERWRITE_TILE) {
                if (tier >= 4) {
                    val candidateOverwrite = findBestAiOverwritePlay(working, seatIndex, lexicon)
                    if (candidateOverwrite != null) {
                        val afterArm = useItem(working, seatIndex, chosenItem.instanceId, ItemTarget.None, rng)
                        if (afterArm != null) {
                            working = afterArm
                            aiOverwritePlay = candidateOverwrite
                        }
                    }
                }
            } else if (chosenItem.type == ItemType.ISLAND_ANCHOR) {
                val candidateIsland = findBestAiIslandPlay(working, seatIndex, lexicon, tier, rng)
                if (candidateIsland != null) {
                    val afterArm = useItem(working, seatIndex, chosenItem.instanceId, ItemTarget.None, rng)
                    if (afterArm != null) {
                        working = afterArm
                        aiIslandPlay = candidateIsland
                    }
                }
            } else if (chosenItem.type == ItemType.DOUBLE_WORD_BLESSING || chosenItem.type == ItemType.CAGED_WORDS) {
                // Pre-check that the bot actually has a worthwhile word before burning a play-modifier item
                val synPre = asSyntheticMatchStateForAi(working, seatIndex)
                val symPre = LanguageRegistry.resolveTileDistribution(working.ruleset).nonBlankSymbols
                    .filterNot { it.uppercase() in working.bannedLetters }
                val preDecision = AiPlayerEngine.decide(
                    state = synPre,
                    seatIndex = seatIndex,
                    lexicon = lexicon,
                    tier = tier,
                    activeSymbols = symPre,
                    budgetMs = (budgetMs / 2L).coerceAtLeast(80L),
                    rng = rng,
                    style = seat.aiStyle,
                    context = buildAiContext(working, seatIndex, tier)
                )
                val preAction = preDecision.action
                val prePreview = if (preAction is TurnAction.PlayWords) {
                    previewPlay(working, seatIndex, preAction.placements, lexicon, preAction.blankExchanges)
                        as? MatchEngine.MovePreviewResult.Valid
                } else null
                val worthUsing = prePreview != null && (
                    chosenItem.type == ItemType.CAGED_WORDS ||
                        tier <= 4 ||
                        prePreview.totalScore >= 10
                    ) && (chosenItem.type != ItemType.DOUBLE_WORD_BLESSING || seatIndex !in working.wordStealTargetToThief)
                if (worthUsing) {
                    val afterItem = useItem(working, seatIndex, chosenItem.instanceId, ItemTarget.None, rng)
                    if (afterItem != null) {
                        working = afterItem
                    }
                }
            } else {
                val target = chooseAiItemTarget(working, seatIndex, chosenItem.type, rng)
                if (target != null) {
                    val afterItem = useItem(working, seatIndex, chosenItem.instanceId, target, rng)
                    if (afterItem != null) {
                        working = afterItem
                        // If the bot triggered Blitz Frenzy, hand control to live frenzy ticker!
                        if (working.isFrenzyActive) return working
                    }
                }
            }
        }

        // 3. Execute Tile Stacker or Island Anchor play if armed, otherwise play best legal word
        if (aiOverwritePlay != null) {
            val applied = applyPlay(working, seatIndex, aiOverwritePlay, lexicon, emptyList(), rng)
            if (applied != null) return applied
        }
        if (aiIslandPlay != null) {
            val applied = applyPlay(working, seatIndex, aiIslandPlay, lexicon, emptyList(), rng)
            if (applied != null) return applied
        }
        val syn = asSyntheticMatchStateForAi(working, seatIndex)
        val symbols = LanguageRegistry.resolveTileDistribution(working.ruleset).nonBlankSymbols
            .filterNot { it.uppercase() in working.bannedLetters }
        val decision = AiPlayerEngine.decide(
            state = syn,
            seatIndex = seatIndex,
            lexicon = lexicon,
            tier = tier,
            activeSymbols = symbols,
            budgetMs = budgetMs,
            rng = rng,
            style = seat.aiStyle,
            context = buildAiContext(working, seatIndex, tier)
        )
        return when (val action = decision.action) {
            is TurnAction.PlayWords -> {
                applyPlay(working, seatIndex, action.placements, lexicon, action.blankExchanges, rng)
                    ?: applyPass(working, seatIndex)
                    ?: working
            }
            is TurnAction.TileSwap -> {
                applySwap(working, seatIndex, action.tileIds, rng)
                    ?: applyPass(working, seatIndex)
                    ?: working
            }
            else -> applyPass(working, seatIndex) ?: working
        }
    }

    fun finishSession(session: ItemModeSession, reason: String = "Match ended"): ItemModeSession {
        if (session.isFinished) return session
        return finalizeSession(session, reason)
    }

    // ---- Board Geometry Transformations ----

    /** Rotates the entire board (placed tiles, bonus squares, start zone) 90° clockwise. */
    fun rotateBoard90Clockwise(board: Board): Board {
        val oldW = board.width
        val oldH = board.height
        val newW = oldH
        val newH = oldW
        fun rot(c: Coord): Coord = Coord(oldH - 1 - c.y, c.x)

        val newTiles = board.placedTiles.entries.associate { (c, pt) ->
            val rc = rot(c)
            rc to pt.copy(coord = rc)
        }
        val newBonuses = board.bonusSquares.entries.associate { (c, b) -> rot(c) to b }
        val newStart = StartZone.forDimensions(newW, newH)
        return board.copy(
            width = newW,
            height = newH,
            startZone = newStart,
            bonusSquares = newBonuses,
            placedTiles = newTiles
        )
    }

    /** Expands the board by 1 ring on all 4 sides (`W×H -> (W+2)×(H+2)`), shifting tiles, blocked squares, and seeded hotspots by `(+1, +1)`. */
    fun expandBoardByOneRing(board: Board): Board {
        val newW = board.width + 2
        val newH = board.height + 2
        val newStart = StartZone.forDimensions(newW, newH)
        val shiftedBonuses = LinkedHashMap<Coord, BonusSquareType>()
        for ((c, b) in board.bonusSquares) {
            if (b != BonusSquareType.NONE) {
                shiftedBonuses[Coord(c.x + 1, c.y + 1)] = b
            }
        }
        val shiftedTiles = board.placedTiles.entries.associate { (c, pt) ->
            val nc = Coord(c.x + 1, c.y + 1)
            nc to pt.copy(coord = nc)
        }
        return board.copy(
            width = newW,
            height = newH,
            startZone = newStart,
            bonusSquares = shiftedBonuses.toMap(),
            placedTiles = shiftedTiles
        )
    }

    /** Shrinks the board by 1 outer ring (`W×H -> (W-2)×(H-2)`), returning new board and count of recycled edge tiles. */
    fun shrinkBoardByOneRing(board: Board): Pair<Board, Int> {
        val result = shrinkBoardByOneRingWithRecycled(board)
        return result.board to result.recycledTiles.size
    }

    /** Shrinks the board by 1 outer ring (`W×H -> (W-2)×(H-2)`), returning trimmed edge tiles ready to recycle into the bag. */
    fun shrinkBoardByOneRingWithRecycled(board: Board): ShrinkBoardResult {
        val newW = (board.width - 2).coerceAtLeast(MIN_BOARD_SIZE)
        val newH = (board.height - 2).coerceAtLeast(MIN_BOARD_SIZE)
        val newStart = StartZone.forDimensions(newW, newH)
        val newTiles = LinkedHashMap<Coord, PlacedTile>()
        val recycled = mutableListOf<Tile>()
        for ((c, pt) in board.placedTiles) {
            val nx = c.x - 1
            val ny = c.y - 1
            if (nx in 0 until newW && ny in 0 until newH) {
                val nc = Coord(nx, ny)
                newTiles[nc] = pt.copy(coord = nc)
            } else {
                val cleanTile = if (pt.tile.isBlank) pt.tile.copy(assignedBlankSymbol = null) else pt.tile
                recycled.add(cleanTile)
            }
        }
        val newBonuses = LinkedHashMap<Coord, BonusSquareType>()
        for ((c, b) in board.bonusSquares) {
            val nx = c.x - 1
            val ny = c.y - 1
            if (nx in 0 until newW && ny in 0 until newH) {
                newBonuses[Coord(nx, ny)] = b
            }
        }
        val shrunk = board.copy(
            width = newW,
            height = newH,
            startZone = newStart,
            bonusSquares = newBonuses.toMap(),
            placedTiles = newTiles.toMap()
        )
        return ShrinkBoardResult(board = shrunk, recycledTiles = recycled.toList())
    }

    // ---- Internal Helpers ----

    private fun advanceTurnAndDecayTimedEffects(session: ItemModeSession, finishingSeat: Int): ItemModeSession {
        // Decay seat-scoped timed buffs (Extra Rack & Peek) at the end of finishingSeat's turn
        val nextExtraTurns = session.extraRackTurnsLeftBySeat.toMutableMap()
        val nextExtraSlots = session.extraRackSlotsBySeat.toMutableMap()
        val curExtraLeft = nextExtraTurns[finishingSeat] ?: 0
        if (curExtraLeft > 1) {
            nextExtraTurns[finishingSeat] = curExtraLeft - 1
        } else if (curExtraLeft == 1) {
            nextExtraTurns.remove(finishingSeat)
            nextExtraSlots.remove(finishingSeat)
        }

        val nextPeeks = session.peekEffectsBySeat.toMutableMap()
        val curPeek = nextPeeks[finishingSeat]
        if (curPeek != null) {
            if (curPeek.turnsRemaining > 1) {
                nextPeeks[finishingSeat] = curPeek.copy(turnsRemaining = curPeek.turnsRemaining - 1)
            } else {
                nextPeeks.remove(finishingSeat)
            }
        }

        // Decay global timed effects (Bag X-Ray, Letter Bans, Blitz Cooldown, Scramble Immunity)
        val nextBagRevealed = (session.bagRevealedTurnsLeft - 1).coerceAtLeast(0)
        val nextFrenzyCooldown = (session.frenzyCooldownTurns - 1).coerceAtLeast(0)
        val nextBans = session.bannedLetterTurnsLeft
            .mapValues { (_, turns) -> turns - 1 }
            .filterValues { it > 0 }
        val nextImmunity = session.scrambleImmunityTurnsBySeat
            .mapValues { (_, turns) -> turns - 1 }
            .filterValues { it > 0 }

        // Check queued Extra Turn (+1 Turn item!)
        val queuedExtra = session.extraTurnsQueuedBySeat[finishingSeat] ?: 0
        val nextSeat: Int
        val nextQueuedMap: Map<Int, Int>
        val enteringBonusTurn: Boolean
        if (queuedExtra > 0) {
            nextSeat = finishingSeat
            enteringBonusTurn = true
            nextQueuedMap = if (queuedExtra == 1) {
                session.extraTurnsQueuedBySeat - finishingSeat
            } else {
                session.extraTurnsQueuedBySeat + (finishingSeat to (queuedExtra - 1))
            }
        } else {
            val curIdx = session.seats.indexOfFirst { it.seatIndex == finishingSeat }.coerceAtLeast(0)
            nextSeat = session.seats[(curIdx + 1) % session.seats.size].seatIndex
            nextQueuedMap = session.extraTurnsQueuedBySeat
            enteringBonusTurn = false
        }

        var updatedBoard = session.board
        var updatedStacked = session.stackedCoords
        var updatedCaged = session.cagedCoords
        var nextPendingShift = session.pendingBoardShift
        var nextLastShift = session.lastBoardShift
        val updatedEvents = session.recentEvents.toMutableList()

        if (session.ruleset.isShiftyMode && !session.isFinished) {
            val completedTurn = (session.turnNumber - 1).coerceAtLeast(1)
            val scheduled = nextPendingShift ?: ShiftyBoardEngine.pickInitialShift(
                board = updatedBoard,
                matchId = session.sessionId,
                ruleset = session.ruleset
            )
            if (scheduled != null && completedTurn >= scheduled.triggerAfterTurnNumber) {
                val prevBoard = updatedBoard
                val (shiftedBoard, executed) = ShiftyBoardEngine.applyShift(
                    board = prevBoard,
                    shift = scheduled,
                    executedAfterTurnNumber = completedTurn
                )
                updatedBoard = shiftedBoard
                updatedStacked = updatedStacked.map { c ->
                    ShiftyBoardEngine.previewDestination(prevBoard, c, scheduled) ?: c
                }.toSet()
                updatedCaged = updatedCaged.map { c ->
                    ShiftyBoardEngine.previewDestination(prevBoard, c, scheduled) ?: c
                }.toSet()
                nextLastShift = executed
                nextPendingShift = ShiftyBoardEngine.pickNextShift(
                    board = shiftedBoard,
                    matchId = session.sessionId,
                    ruleset = session.ruleset,
                    triggerAfterTurnNumber = completedTurn + session.ruleset.shiftyIntervalTurns,
                    previousShift = executed
                )
                val eventMsg = if (executed.isRing) {
                    "${executed.ringSize}×${executed.ringSize} ring rotated 90° ${executed.direction.arrowGlyph}!"
                } else {
                    val lineText = if (executed.axis == Axis.HORIZONTAL) "Row ${executed.index + 1}" else "Col ${('A'.code + executed.index).toChar()}"
                    "$lineText shifted ${executed.direction.arrowGlyph}!"
                }
                updatedEvents += ItemEvent(
                    sequenceNumber = (updatedEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
                    seatIndex = finishingSeat,
                    actorName = "Board",
                    message = eventMsg
                )
            } else if (nextPendingShift == null && scheduled != null) {
                nextPendingShift = scheduled
            }
        }

        return session.copy(
            board = updatedBoard,
            stackedCoords = updatedStacked,
            cagedCoords = updatedCaged,
            activeSeatIndex = nextSeat,
            itemsUsedThisTurn = 0,
            isOnBonusTurn = enteringBonusTurn,
            bannedLetterTurnsLeft = nextBans,
            extraRackSlotsBySeat = nextExtraSlots.toMap(),
            extraRackTurnsLeftBySeat = nextExtraTurns.toMap(),
            peekEffectsBySeat = nextPeeks.toMap(),
            extraTurnsQueuedBySeat = nextQueuedMap,
            scrambleImmunityTurnsBySeat = nextImmunity,
            bagRevealedTurnsLeft = nextBagRevealed,
            frenzyCooldownTurns = nextFrenzyCooldown,
            recentEvents = updatedEvents.takeLast(MAX_RECENT_EVENTS),
            pendingBoardShift = nextPendingShift,
            lastBoardShift = nextLastShift
        )
    }

    private fun notifyFrenzyBotsOfBoardMutation(
        session: ItemModeSession,
        actorSeatIndex: Int,
        lexicon: CompositeLexicon,
        rng: Random
    ): ItemModeSession {
        val botCount = session.seats.count { it.kind == PlayerKind.AI }.coerceAtLeast(1)
        val updated = LinkedHashMap<Int, FreeForAllEngine.BotThinkState>()
        for ((seatIdx, bot) in session.frenzyBotStates) {
            if (seatIdx == actorSeatIndex) {
                val scanMs = rng.nextLong(900L, 1_700L)
                updated[seatIdx] = bot.copy(
                    phase = FreeForAllEngine.BotPhase.SCANNING,
                    remainingDelayMs = scanMs,
                    totalPhaseDelayMs = scanMs,
                    plannedPlacements = emptyList(),
                    plannedBlankExchanges = emptyList()
                )
            } else if (bot.phase == FreeForAllEngine.BotPhase.PLACING) {
                val direct = bot.plannedPlacements.any { session.board.tileAt(it.coord) != null }
                val stillValid = !direct && previewPlay(session, seatIdx, bot.plannedPlacements, lexicon, bot.plannedBlankExchanges) is MatchEngine.MovePreviewResult.Valid
                if (!stillValid) {
                    val tier = session.seats.firstOrNull { it.seatIndex == seatIdx }?.aiTier ?: 6
                    val rethink = FreeForAllEngine.computeReconsiderDelayMs(
                        aiTier = tier,
                        plannedTilesCount = bot.plannedPlacements.size.coerceAtLeast(1),
                        directCollision = direct,
                        botCount = botCount,
                        rng = rng
                    )
                    updated[seatIdx] = bot.copy(
                        phase = FreeForAllEngine.BotPhase.RECONSIDERING,
                        remainingDelayMs = rethink,
                        totalPhaseDelayMs = rethink,
                        plannedPlacements = emptyList(),
                        plannedBlankExchanges = emptyList(),
                        reconsiderCount = bot.reconsiderCount + 1
                    )
                } else {
                    updated[seatIdx] = bot
                }
            } else {
                updated[seatIdx] = bot
            }
        }
        return session.copy(frenzyBotStates = updated)
    }

    private fun chooseAiItemTarget(
        session: ItemModeSession,
        seatIndex: Int,
        type: ItemType,
        rng: Random
    ): ItemTarget? {
        return when (type) {
            ItemType.ROTATE_90 -> if (session.board.placedTiles.size >= 4) ItemTarget.None else null
            ItemType.OVERWRITE_TILE -> null // Keep Tile Stacker primarily interactive for humans
            ItemType.PEEK_RACK -> {
                val opp = session.seats.firstOrNull { it.seatIndex != seatIndex }?.seatIndex ?: return null
                ItemTarget.Seat(opp)
            }
            ItemType.OVERFLOW_RACK ->
                if ((session.extraRackSlotsBySeat[seatIndex] ?: 0) == 0 && session.tileBag.size >= 3) ItemTarget.None else null
            ItemType.REVEAL_BAG -> if (session.tileBag.isNotEmpty() && !session.isBagRevealed()) ItemTarget.None else null
            ItemType.CAGED_WORDS ->
                if (session.cagedWordsArmedSeat != seatIndex && session.hasUncagedBoardTiles() && session.board.placedTiles.size >= 4) {
                    ItemTarget.None
                } else null
            ItemType.BAN_LETTER -> {
                val rackCounts = session.racks[seatIndex].orEmpty()
                    .filterNot { it.isBlank }
                    .groupingBy { it.symbol.uppercase() }
                    .eachCount()
                val common = listOf("S", "E", "A", "R", "T", "N").filterNot { it in session.bannedLetters }
                if (common.isEmpty()) return null
                // Prefer banning a common letter the bot holds the fewest copies of so it doesn't self-sabotage
                val minHeld = common.minOf { rackCounts[it] ?: 0 }
                val best = common.filter { (rackCounts[it] ?: 0) == minHeld }
                ItemTarget.Letter(best[rng.nextInt(best.size)])
            }
            ItemType.UNBAN_LETTER -> {
                val banned = session.bannedLetters.firstOrNull() ?: return null
                ItemTarget.Letter(banned)
            }
            ItemType.EXTRA_TURN ->
                if (!session.isOnBonusTurn && (session.extraTurnsQueuedBySeat[seatIndex] ?: 0) == 0) ItemTarget.None else null
            ItemType.SCRAMBLE_RACK -> {
                if (session.tileBag.size < MIN_BAG_FOR_SCRAMBLE) return null
                val ownRack = session.racks[seatIndex].orEmpty()
                val vowels = setOf("A", "E", "I", "O", "U")
                val ownHasBlank = ownRack.any { it.isBlank }
                val ownVowelCount = ownRack.count { !it.isBlank && it.symbol.uppercase() in vowels }
                val ownRackIsAwful = !ownHasBlank && ownRack.size >= 4 &&
                    (ownVowelCount == 0 || ownVowelCount == ownRack.size)
                if (ownRackIsAwful && !session.hasScrambleImmunity(seatIndex)) {
                    return ItemTarget.Seat(seatIndex)
                }
                // Otherwise target the highest-scoring non-immune opponent instead of dogpiling trailing players
                val opponents = session.seats.filter {
                    it.seatIndex != seatIndex &&
                        !session.hasScrambleImmunity(it.seatIndex) &&
                        session.racks[it.seatIndex].orEmpty().isNotEmpty()
                }
                val leaderOpp = opponents.maxByOrNull { session.scores[it.seatIndex] ?: 0 }
                if (leaderOpp != null) {
                    ItemTarget.Seat(leaderOpp.seatIndex)
                } else if (!session.hasScrambleImmunity(seatIndex) && ownRack.isNotEmpty()) {
                    ItemTarget.Seat(seatIndex)
                } else {
                    null
                }
            }
            ItemType.EXPAND_BOARD -> if (session.board.width < MAX_BOARD_SIZE) ItemTarget.None else null
            ItemType.SHRINK_BOARD ->
                if (session.board.width > MIN_BOARD_SIZE && outerRingTileCount(session.board) <= MAX_SHRINK_DROPPED_TILES) {
                    ItemTarget.None
                } else null
            ItemType.BLITZ_FRENZY ->
                if (session.frenzyCooldownTurns == 0 && session.board.placedTiles.size >= 3) ItemTarget.None else null
            ItemType.DOUBLE_WORD_BLESSING -> ItemTarget.None
            ItemType.WILDCARD_FORGE -> {
                val rack = session.racks[seatIndex].orEmpty().filterNot { it.isBlank }
                if (rack.isEmpty()) return null
                val hasU = rack.any { it.symbol.equals("U", ignoreCase = true) }
                val vowels = setOf("A", "E", "I", "O", "U")
                val vowelCount = rack.count { it.symbol.uppercase() in vowels }
                val symCounts = rack.groupingBy { it.symbol.uppercase() }.eachCount()
                val awkward = setOf("Q", "V", "W", "K", "Y", "J", "C", "F")
                val targetTile =
                    (if (!hasU) rack.firstOrNull { it.symbol.equals("Q", ignoreCase = true) } else null)
                        ?: rack.firstOrNull { (symCounts[it.symbol.uppercase()] ?: 0) >= 2 && it.symbol.uppercase() in awkward }
                        ?: (if (vowelCount >= 5) rack.firstOrNull { it.symbol.uppercase() in vowels } else null)
                        ?: rack.firstOrNull { it.symbol.uppercase() in setOf("V", "W", "K", "C") }
                        ?: rack.minByOrNull { it.points }
                        ?: rack.first()
                ItemTarget.RackTile(targetTile.id)
            }
            ItemType.FREE_MULLIGAN -> {
                val rack = session.racks[seatIndex].orEmpty()
                if (rack.size < 3 || session.tileBag.isEmpty()) return null
                val nonBlanks = rack.filterNot { it.isBlank }
                val vowelCount = nonBlanks.count { isVowelSymbol(it.symbol) }
                val symCounts = nonBlanks.groupingBy { it.symbol.uppercase() }.eachCount()
                val duplicates = nonBlanks.filter { (symCounts[it.symbol.uppercase()] ?: 0) >= 2 }
                val awkward = nonBlanks.filter { it.symbol.uppercase() in setOf("Q", "V", "W", "K", "Y", "J", "X") }
                val candidates = when {
                    vowelCount == 0 -> nonBlanks.sortedBy { it.points }
                    vowelCount >= nonBlanks.size - 1 -> nonBlanks.filter { isVowelSymbol(it.symbol) }
                    duplicates.size >= 2 -> duplicates
                    awkward.size >= 2 -> awkward
                    else -> emptyList()
                }.take(minOf(FREE_MULLIGAN_MAX_TILES, session.tileBag.size))
                if (candidates.isEmpty()) null else ItemTarget.RackTiles(candidates.map { it.id })
            }
            ItemType.BALANCED_DRAFT -> {
                val nonBlanks = session.racks[seatIndex].orEmpty().filterNot { it.isBlank }
                if (nonBlanks.size < 2 || session.tileBag.isEmpty()) return null
                val vowelCount = nonBlanks.count { isVowelSymbol(it.symbol) }
                when {
                    vowelCount <= 1 -> ItemTarget.DraftPreference(wantVowels = true)
                    vowelCount >= 5 -> ItemTarget.DraftPreference(wantVowels = false)
                    else -> null
                }
            }
            ItemType.CAGE_BREAKER -> {
                if (session.cagedCoords.isEmpty()) return null
                // Pick the caged tile whose 3x3 blast shatters the most caged tiles
                val best = session.cagedCoords.maxByOrNull { center ->
                    session.cagedCoords.count { c ->
                        kotlin.math.abs(c.x - center.x) <= 1 && kotlin.math.abs(c.y - center.y) <= 1
                    }
                } ?: return null
                ItemTarget.BoardCoord(best)
            }
            ItemType.DROP_BEACON -> if (canSpawnDropBeacon(session)) ItemTarget.None else null
            ItemType.HOTSPOT_DOUBLE_LETTER,
            ItemType.HOTSPOT_TRIPLE_LETTER,
            ItemType.HOTSPOT_DOUBLE_WORD,
            ItemType.HOTSPOT_TRIPLE_WORD -> {
                val valid = validHotspotCoords(session)
                if (valid.isEmpty()) return null
                val dirs = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
                // Prefer squares directly adjacent to an uncaged board tile so the bot can use it immediately
                val adjacent = valid.filter { c ->
                    dirs.any { (dx, dy) ->
                        val n = Coord(c.x + dx, c.y + dy)
                        session.board.tileAt(n) != null && n !in session.cagedCoords
                    }
                }
                val pickPool = adjacent.ifEmpty { valid.toList() }
                ItemTarget.BoardCoord(pickPool[rng.nextInt(pickPool.size)])
            }
            ItemType.ISLAND_ANCHOR -> null // Handled explicitly via findBestAiIslandPlay in applyAiTurn
            ItemType.GILD_TILE -> {
                val eligible = session.racks[seatIndex].orEmpty()
                    .filter { !it.isBlank && it.points < MAX_GILDED_TILE_POINTS }
                if (eligible.isEmpty()) return null
                val flexible = setOf("S", "E", "R", "A", "T", "N", "L")
                val targetTile = eligible.firstOrNull { it.symbol.uppercase() in flexible } ?: eligible.first()
                ItemTarget.RackTile(targetTile.id)
            }
            ItemType.TILE_CLONE -> {
                val rack = session.racks[seatIndex].orEmpty()
                if (rack.size >= session.ruleset.rackSize + OVERFLOW_EXTRA_SLOTS + 1) return null
                val nonBlanks = rack.filterNot { it.isBlank }
                if (nonBlanks.isEmpty()) return null
                val flexible = setOf("S", "E", "R", "A", "T", "N")
                val targetTile = nonBlanks.firstOrNull { it.symbol.uppercase() in flexible }
                    ?: nonBlanks.maxByOrNull { it.points }
                    ?: nonBlanks.first()
                ItemTarget.RackTile(targetTile.id)
            }
            ItemType.WORD_ZAPPER -> {
                val words = findZappableBoardWords(session.board)
                val targetWord = when {
                    words.size >= 2 -> words.first()
                    words.size == 1 && words.first().coords.size >= 4 -> words.first()
                    else -> null
                } ?: return null
                ItemTarget.BoardWord(targetWord.coords)
            }
            ItemType.WORD_STEALER -> {
                val targetSeat = session.seats
                    .filter { it.seatIndex != seatIndex && it.seatIndex !in session.wordStealTargetToThief }
                    .maxByOrNull { session.scores[it.seatIndex] ?: 0 }
                    ?: return null
                ItemTarget.Seat(targetSeat.seatIndex)
            }
            ItemType.MIRROR_CHARM -> {
                val mirrored = session.lastMirrorableItemForSeat(seatIndex) ?: return null
                if (mirrored == ItemType.MIRROR_CHARM || !canUseItem(session, seatIndex, mirrored)) return null
                chooseAiItemTarget(session, seatIndex, mirrored, rng)
            }
        }
    }

    /**
     * Evaluates fast single-tile Tile Stacker plays for AI bots (Lv4+) so bots holding the starter
     * item actively participate in early-game Item Mode instead of keeping dead inventory slots.
     */
    private fun findBestAiOverwritePlay(
        session: ItemModeSession,
        seatIndex: Int,
        lexicon: CompositeLexicon
    ): List<TilePlacementInput>? {
        val rack = session.racks[seatIndex].orEmpty()
            .filter { !it.isBlank && it.symbol.uppercase() !in session.bannedLetters }
            .distinctBy { it.symbol.uppercase() }
        if (rack.isEmpty()) return null
        val candidates = session.board.placedTiles.keys
            .filter { it !in session.stackedCoords && it !in session.cagedCoords && !session.board.isBlocked(it) }
            .take(18)
        if (candidates.isEmpty()) return null

        val armedPreviewSession = session.copy(overwriteArmedSeat = seatIndex)
        var bestScore = 8 // Require at least a solid play before consuming Tile Stacker
        var bestPlay: List<TilePlacementInput>? = null
        for (coord in candidates) {
            val existingSym = session.board.tileAt(coord)?.tile?.effectiveSymbol?.uppercase()
            for (tile in rack) {
                if (tile.symbol.uppercase() == existingSym) continue
                val placements = listOf(TilePlacementInput(coord, tile.id))
                val pv = previewPlay(armedPreviewSession, seatIndex, placements, lexicon)
                if (pv is MatchEngine.MovePreviewResult.Valid && pv.totalScore > bestScore) {
                    bestScore = pv.totalScore
                    bestPlay = placements
                }
            }
        }
        return bestPlay
    }

    /**
     * Evaluates disconnected Island Anchor plays on open public hotspot / item-drop / clear squares
     * using only the bot's own rack and public board state, so bots holding [ItemType.ISLAND_ANCHOR]
     * can start fresh islands just like human players.
     */
    internal fun findBestAiIslandPlay(
        session: ItemModeSession,
        seatIndex: Int,
        lexicon: CompositeLexicon,
        tier: Int,
        rng: Random = Random.Default
    ): List<TilePlacementInput>? {
        if (session.board.placedTiles.isEmpty()) return null
        val rack = session.racks[seatIndex].orEmpty()
            .filter { it.isBlank || it.symbol.uppercase() !in session.bannedLetters }
        if (rack.size < 2) return null

        val board = session.board
        val dirs = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        fun isIsolatedOpen(c: Coord): Boolean {
            if (c.x !in 0 until board.width || c.y !in 0 until board.height) return false
            if (board.tileAt(c) != null || board.isBlocked(c)) return false
            return dirs.none { (dx, dy) ->
                val n = Coord(c.x + dx, c.y + dy)
                n in session.cagedCoords || board.tileAt(n) != null
            }
        }

        // Prioritize public Hotspot squares and Item Drop squares, then open board interior squares
        val priorityAnchors = buildList {
            if (!session.ruleset.mysteryBonusSquares) {
                for ((c, b) in board.bonusSquares) {
                    if (b != BonusSquareType.NONE && b != BonusSquareType.BLOCKED && isIsolatedOpen(c)) {
                        add(c)
                    }
                }
            }
            for (c in session.itemDropCoords) {
                if (isIsolatedOpen(c) && c !in this) add(c)
            }
            if (size < 6) {
                for (y in 1 until (board.height - 1) step 2) {
                    for (x in 1 until (board.width - 1) step 2) {
                        val c = Coord(x, y)
                        if (isIsolatedOpen(c) && c !in this) {
                            add(c)
                            if (size >= 10) break
                        }
                    }
                    if (size >= 10) break
                }
            }
        }.take(10)
        if (priorityAnchors.isEmpty()) return null

        val previewBoard = if (session.ruleset.mysteryBonusSquares) {
            AiPlayerEngine.maskUnrevealedMysteryBonuses(session.board)
        } else {
            session.board
        }
        val armedPreviewSession = session.copy(board = previewBoard, islandAnchorArmedSeat = seatIndex)
        val nonBlankRack = rack.filterNot { it.isBlank }
        if (nonBlankRack.size < 2) return null

        // Build up to 24 valid 2..5-letter words directly from rack via trie walk
        val foundWords = ArrayList<List<Tile>>(24)
        val used = BooleanArray(nonBlankRack.size)
        val current = ArrayList<Tile>(5)
        fun walk(node: com.competitivewords.core.lexicon.TrieNode) {
            if (foundWords.size >= 24) return
            if (node.isTerminal && current.size >= 2) {
                foundWords.add(current.toList())
            }
            if (current.size >= minOf(5, nonBlankRack.size)) return
            val tried = HashSet<String>(8)
            for (i in nonBlankRack.indices) {
                if (used[i]) continue
                val tile = nonBlankRack[i]
                if (!tried.add(tile.symbol)) continue
                val next = node.children[tile.symbol] ?: continue
                used[i] = true
                current.add(tile)
                walk(next)
                current.removeAt(current.lastIndex)
                used[i] = false
                if (foundWords.size >= 24) return
            }
        }
        walk(lexicon.root)
        if (foundWords.isEmpty()) return null
        val orderedWords = foundWords.sortedByDescending { w -> w.sumOf { it.points } + w.size }.take(12)

        var bestScore = 9.0
        var bestPlay: List<TilePlacementInput>? = null
        val axes = if (rng.nextBoolean()) listOf(Axis.HORIZONTAL, Axis.VERTICAL) else listOf(Axis.VERTICAL, Axis.HORIZONTAL)
        for (anchor in priorityAnchors) {
            for (wordTiles in orderedWords) {
                for (axis in axes) {
                    val coords = ArrayList<Coord>(wordTiles.size)
                    var fits = true
                    for (idx in wordTiles.indices) {
                        val c = if (axis == Axis.HORIZONTAL) Coord(anchor.x + idx, anchor.y) else Coord(anchor.x, anchor.y + idx)
                        if (!isIsolatedOpen(c)) {
                            fits = false
                            break
                        }
                        coords.add(c)
                    }
                    if (!fits) continue
                    val placements = coords.indices.map { i -> TilePlacementInput(coords[i], wordTiles[i].id) }
                    val pv = previewPlay(armedPreviewSession, seatIndex, placements, lexicon)
                    if (pv is MatchEngine.MovePreviewResult.Valid) {
                        val dropBonus = placements.count { it.coord in session.itemDropCoords } * 7.0
                        val totalVal = pv.totalScore + dropBonus
                        if (totalVal > bestScore) {
                            bestScore = totalVal
                            bestPlay = placements
                        }
                    }
                }
            }
        }
        return bestPlay
    }

    private val comebackBoostItems: Set<ItemType> = setOf(
        ItemType.EXTRA_TURN,
        ItemType.DOUBLE_WORD_BLESSING,
        ItemType.WILDCARD_FORGE,
        ItemType.OVERFLOW_RACK,
        ItemType.SCRAMBLE_RACK,
        ItemType.BLITZ_FRENZY,
        ItemType.HOTSPOT_DOUBLE_WORD,
        ItemType.HOTSPOT_TRIPLE_WORD,
        ItemType.ISLAND_ANCHOR,
        ItemType.TILE_CLONE,
        ItemType.MIRROR_CHARM,
        ItemType.WORD_STEALER
    )

    private val leaderSnowballItems: Set<ItemType> = setOf(
        ItemType.EXTRA_TURN,
        ItemType.BLITZ_FRENZY,
        ItemType.DOUBLE_WORD_BLESSING,
        ItemType.HOTSPOT_TRIPLE_WORD,
        ItemType.WORD_STEALER
    )

    /**
     * Computes an item's effective drop weight from:
     * 1. **Benefit-calibrated base weight** ([ItemType.baseDropWeight]): weaker intel/utility items
     *    drop significantly more often than game-defining spikes like Extra Turn or Hyper Blitz.
     * 2. **Inverse player-usage factor**: items the player activates repeatedly are smoothly damped
     *    relative to the least-used eligible item (`USAGE_DECAY_PIVOT / (USAGE_DECAY_PIVOT + excessUses)`),
     *    floored at [MIN_USAGE_WEIGHT_MULTIPLIER] so no item is ever permanently banished and freshly
     *    unlocked or underused items naturally surface more often.
     * 3. **Comeback modifier**: trailing players get a boost on comeback items.
     */
    fun computeItemDropWeight(
        item: ItemType,
        playerItemUsageCounts: Map<String, Int> = emptyMap(),
        minUsageAmongCandidates: Int = 0,
        isTrailing: Boolean = false
    ): Double {
        val uses = (playerItemUsageCounts[item.id] ?: 0).coerceAtLeast(0)
        val excessUses = (uses - minUsageAmongCandidates).coerceAtLeast(0)
        val usageFactor = (USAGE_DECAY_PIVOT / (USAGE_DECAY_PIVOT + excessUses.toDouble()))
            .coerceAtLeast(MIN_USAGE_WEIGHT_MULTIPLIER)
        val comebackFactor = if (isTrailing && item in comebackBoostItems) COMEBACK_DROP_MULTIPLIER else 1.0
        return (item.baseDropWeight * usageFactor * comebackFactor).coerceAtLeast(0.01)
    }

    /**
     * Computes normalized drop probabilities (`0.0..1.0`, summing to `1.0`) for each eligible item
     * in [pool] given [playerItemUsageCounts] and optional match context.
     */
    fun computeNormalizedDropProbabilities(
        pool: List<ItemType>,
        playerItemUsageCounts: Map<String, Int> = emptyMap(),
        bannedLetters: Set<String> = emptySet(),
        isTrailing: Boolean = false,
        isBigLeader: Boolean = false,
        isOnBonusTurn: Boolean = false,
        hasCagedTiles: Boolean = true,
        hasMirrorableHistory: Boolean = true,
        hasBoardWords: Boolean = true
    ): Map<ItemType, Double> {
        if (pool.isEmpty()) return emptyMap()
        val candidates = filterEligibleCandidates(
            pool = pool,
            bannedLetters = bannedLetters,
            isBigLeader = isBigLeader,
            isOnBonusTurn = isOnBonusTurn,
            hasCagedTiles = hasCagedTiles,
            hasMirrorableHistory = hasMirrorableHistory,
            hasBoardWords = hasBoardWords
        )
        val minUsage = candidates.minOf { (playerItemUsageCounts[it.id] ?: 0).coerceAtLeast(0) }
        val rawWeights = candidates.associateWith { item ->
            computeItemDropWeight(
                item = item,
                playerItemUsageCounts = playerItemUsageCounts,
                minUsageAmongCandidates = minUsage,
                isTrailing = isTrailing
            )
        }
        val total = rawWeights.values.sum().coerceAtLeast(1e-9)
        return rawWeights.mapValues { (_, w) -> w / total }
    }

    private fun filterEligibleCandidates(
        pool: List<ItemType>,
        bannedLetters: Set<String>,
        isBigLeader: Boolean,
        isOnBonusTurn: Boolean,
        hasCagedTiles: Boolean = true,
        hasMirrorableHistory: Boolean = true,
        hasBoardWords: Boolean = true
    ): List<ItemType> {
        var candidates = pool
        if (bannedLetters.isEmpty()) {
            candidates = candidates.filterNot { it == ItemType.UNBAN_LETTER }.ifEmpty { candidates }
        }
        if (!hasCagedTiles) {
            candidates = candidates.filterNot { it == ItemType.CAGE_BREAKER }.ifEmpty { candidates }
        }
        if (!hasMirrorableHistory) {
            candidates = candidates.filterNot { it == ItemType.MIRROR_CHARM }.ifEmpty { candidates }
        }
        if (!hasBoardWords) {
            candidates = candidates.filterNot { it == ItemType.WORD_ZAPPER }.ifEmpty { candidates }
        }
        if (isOnBonusTurn) {
            candidates = candidates.filterNot { it == ItemType.EXTRA_TURN }.ifEmpty { candidates }
        }
        if (isBigLeader) {
            candidates = candidates.filterNot { it in leaderSnowballItems }.ifEmpty { candidates }
        }
        return candidates
    }

    private fun pickStartingItems(
        pool: List<ItemType>,
        count: Int,
        playerItemUsageCounts: Map<String, Int>,
        rng: Random
    ): List<ItemType> {
        val eligible = pool.filterNot {
            it == ItemType.UNBAN_LETTER ||
                it == ItemType.CAGE_BREAKER ||
                it == ItemType.MIRROR_CHARM ||
                it == ItemType.WORD_ZAPPER
        }.ifEmpty { pool }
        val result = mutableListOf<ItemType>()
        repeat(count) {
            val candidates = eligible.filterNot { it in result }.ifEmpty { eligible }
            result.add(
                pickBalancedPoolItem(
                    pool = candidates,
                    bannedLetters = emptySet(),
                    isTrailing = false,
                    isBigLeader = false,
                    isOnBonusTurn = false,
                    playerItemUsageCounts = playerItemUsageCounts,
                    hasCagedTiles = false,
                    hasMirrorableHistory = false,
                    hasBoardWords = false,
                    rng = rng
                )
            )
        }
        return result
    }

    internal fun pickBalancedPoolItem(
        pool: List<ItemType>,
        bannedLetters: Set<String>,
        isTrailing: Boolean,
        isBigLeader: Boolean,
        isOnBonusTurn: Boolean,
        playerItemUsageCounts: Map<String, Int> = emptyMap(),
        hasCagedTiles: Boolean = true,
        hasMirrorableHistory: Boolean = true,
        hasBoardWords: Boolean = true,
        rng: Random
    ): ItemType {
        val candidates = filterEligibleCandidates(
            pool = pool,
            bannedLetters = bannedLetters,
            isBigLeader = isBigLeader,
            isOnBonusTurn = isOnBonusTurn,
            hasCagedTiles = hasCagedTiles,
            hasMirrorableHistory = hasMirrorableHistory,
            hasBoardWords = hasBoardWords
        )
        val minUsage = candidates.minOf { (playerItemUsageCounts[it.id] ?: 0).coerceAtLeast(0) }
        val weights = candidates.map { item ->
            computeItemDropWeight(
                item = item,
                playerItemUsageCounts = playerItemUsageCounts,
                minUsageAmongCandidates = minUsage,
                isTrailing = isTrailing
            )
        }
        val totalWeight = weights.sum().coerceAtLeast(1e-9)
        var roll = rng.nextDouble() * totalWeight
        for (i in candidates.indices) {
            roll -= weights[i]
            if (roll <= 0.0) return candidates[i]
        }
        return candidates.last()
    }

    private fun finalizeSession(
        session: ItemModeSession,
        reason: String,
        wentOutSeatIndex: Int? = null
    ): ItemModeSession {
        val penalties = session.seats.associate { s ->
            val pts = session.racks[s.seatIndex].orEmpty().sumOf { it.points }
            s.seatIndex to pts.coerceAtMost(ENDGAME_RACK_PENALTY_CAP)
        }
        val goOutBonus = if (wentOutSeatIndex != null) {
            penalties.filterKeys { it != wentOutSeatIndex }.values.sum().coerceAtMost(ENDGAME_RACK_PENALTY_CAP)
        } else {
            0
        }
        val endgameEntries = mutableListOf<ScoreBreakdownEntry>()
        val finalScores = session.scores.mapValues { (seatIdx, sc) ->
            val rawDelta = if (seatIdx == wentOutSeatIndex) goOutBonus else -(penalties[seatIdx] ?: 0)
            val nextScore = (sc + rawDelta).coerceAtLeast(0)
            val appliedDelta = nextScore - sc
            if (appliedDelta > 0) {
                endgameEntries.add(
                    ScoreBreakdownEntry(
                        turnNumber = session.turnNumber,
                        seatIndex = seatIdx,
                        kind = ScoreEntryKind.ENDGAME_GO_OUT_BONUS,
                        title = "Go-Out Bonus",
                        totalDelta = appliedDelta,
                        note = "Emptied rack with empty bag"
                    )
                )
            } else if (appliedDelta < 0) {
                endgameEntries.add(
                    ScoreBreakdownEntry(
                        turnNumber = session.turnNumber,
                        seatIndex = seatIdx,
                        kind = ScoreEntryKind.ENDGAME_RACK_PENALTY,
                        title = "Unplayed Tiles Penalty",
                        totalDelta = appliedDelta
                    )
                )
            }
            nextScore
        }
        return session.copy(
            scores = finalScores,
            endgameRackPenalties = penalties,
            scoreEntries = session.scoreEntries + endgameEntries,
            frenzyRemainingMs = 0L,
            frenzyBotStates = emptyMap(),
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
}
