package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Pure-Kotlin **Item Mode** engine supporting 15 single-use tactical items:
 * - No classic letter/word multiplier squares — sparse Item Drop squares (<= 10% of board) are the bonuses!
 * - Capacity is capped at 2 held items per player, and only 1 item may be used per turn.
 * - Includes [ItemType.CAGED_WORDS], locking the next tiles a player places so nobody can play off of them.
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
    const val MAX_RECENT_EVENTS: Int = 12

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

    sealed class ItemTarget {
        data object None : ItemTarget()
        data class Seat(val seatIndex: Int) : ItemTarget()
        data class Letter(val symbol: String) : ItemTarget()
        data class RackTile(val tileId: Int) : ItemTarget()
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
        val totalItemsUsedByHuman: Int = 0,
        val totalWordsPlayedByHuman: Int = 0,
        val playerItemUsageCounts: Map<String, Int> = emptyMap(),
        val lastAwardedItem: ItemType? = null
    ) {
        val bannedLetters: Set<String> get() = bannedLetterTurnsLeft.keys
        val isFrenzyActive: Boolean get() = frenzyRemainingMs > 0L && !isFinished
        fun humanSeatIndex(): Int = seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0
        fun activeSeat(): PlayerSeat = seats.firstOrNull { it.seatIndex == activeSeatIndex } ?: seats.first()
        fun effectiveRackLimit(seatIndex: Int): Int =
            ruleset.rackSize + (extraRackSlotsBySeat[seatIndex] ?: 0)
        fun isBagRevealed(): Boolean = bagRevealedTurnsLeft > 0
        fun heldItems(seatIndex: Int): List<ItemInstance> = inventories[seatIndex].orEmpty()
        fun hasScrambleImmunity(seatIndex: Int): Boolean = (scrambleImmunityTurnsBySeat[seatIndex] ?: 0) > 0
        fun hasUncagedBoardTiles(): Boolean = board.placedTiles.keys.any { it !in cagedCoords }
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
            playerItemUsageCounts = playerItemUsageCounts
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
            status = if (session.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS
        )
    }

    /**
     * AI-facing synthetic board view that marks empty orthogonal neighbors of [ItemModeSession.cagedCoords]
     * as temporarily BLOCKED so the bot cleanly searches only valid uncaged anchors.
     */
    private fun asSyntheticMatchStateForAi(session: ItemModeSession, seatIndex: Int): MatchState {
        if (session.cagedCoords.isEmpty()) return asSyntheticMatchState(session, seatIndex)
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
        val aiBoard = session.board.copy(bonusSquares = blockedBonuses.toMap())
        return asSyntheticMatchState(session, seatIndex, boardOverride = aiBoard)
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
        val basePreview = MatchEngine.previewPlay(
            synthetic,
            seatIndex,
            TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
            lexicon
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
        val targetLimit = session.effectiveRackLimit(seatIndex)
        val drawCount = (targetLimit - remainingRack.size).coerceAtLeast(0)
        val drawn = drawFromBag(bagMutable, drawCount)
        val newRack = remainingRack + drawn

        val updatedBoard = boardAfterSteals.copy(placedTiles = updatedTiles.toMap())
        val updatedRacks = session.racks + (seatIndex to newRack)
        val updatedScores = session.scores + (seatIndex to ((session.scores[seatIndex] ?: 0) + preview.totalScore))
        val actorSeat = session.seats.firstOrNull { it.seatIndex == seatIndex }
        val actorName = actorSeat?.displayName ?: "Player ${seatIndex + 1}"

        val record = TurnRecord(
            turnNumber = session.turnNumber,
            seatIndex = seatIndex,
            playerId = actorSeat?.playerId ?: "item-p-$seatIndex",
            action = TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
            formedWords = preview.formedWords,
            scoreDelta = preview.totalScore,
            timestampEpochMs = System.currentTimeMillis()
        )

        val events = session.recentEvents.toMutableList()
        val wordStr = preview.formedWords.joinToString(" + ") { it.word }
        val cageSuffix = if (didCageThisPlay) " (CAGED!)" else ""
        events.add(
            ItemEvent(
                sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                seatIndex = seatIndex,
                actorName = actorName,
                message = "$actorName played $wordStr (+${preview.totalScore})$cageSuffix"
            )
        )

        // Sparse Item Drop bonus squares award items when covered (strictly capped at MAX_HELD_ITEMS = 2)
        val myScoreBefore = session.scores[seatIndex] ?: 0
        val bestOtherScore = session.scores.filterKeys { it != seatIndex }.values.maxOrNull() ?: 0
        val isTrailing = (bestOtherScore - myScoreBefore) >= COMEBACK_DEFICIT_PTS
        val isBigLeader = (myScoreBefore - bestOtherScore) >= LEADER_CAP_MARGIN_PTS

        var updatedInventories = session.inventories
        var nextItemId = session.nextItemInstanceId
        var awardedType: ItemType? = null
        if (!session.isFrenzyActive && session.availablePool.isNotEmpty() && coveredDropSquares > 0) {
            val currentItems = updatedInventories[seatIndex].orEmpty().toMutableList()
            var gained = 0
            repeat(coveredDropSquares) {
                if (currentItems.size < MAX_HELD_ITEMS) {
                    val dropped = pickBalancedPoolItem(
                        pool = session.availablePool,
                        bannedLetters = session.bannedLetters,
                        isTrailing = isTrailing,
                        isBigLeader = isBigLeader,
                        isOnBonusTurn = session.isOnBonusTurn,
                        playerItemUsageCounts = session.playerItemUsageCounts,
                        rng = rng
                    )
                    awardedType = dropped
                    currentItems.add(ItemInstance(nextItemId++, dropped))
                    gained++
                }
            }
            if (gained > 0) {
                updatedInventories = updatedInventories + (seatIndex to currentItems.toList())
                events.add(
                    ItemEvent(
                        sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                        seatIndex = seatIndex,
                        actorName = actorName,
                        message = if (gained == 1) "$actorName claimed an Item Drop!" else "$actorName claimed $gained Item Drops!",
                        itemType = awardedType,
                        isItemActivation = false
                    )
                )
            }
        }

        val nextOverwriteArmed = if (session.overwriteArmedSeat == seatIndex) null else session.overwriteArmedSeat
        val nextDoubleWordArmed = if (session.doubleWordArmedSeat == seatIndex) null else session.doubleWordArmedSeat
        val nextCagedArmed = if (didCageThisPlay) null else session.cagedWordsArmedSeat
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
            stackedCoords = newStacked,
            cagedCoords = newCaged,
            itemDropCoords = remainingItemDrops.toSet(),
            recentEvents = events.takeLast(MAX_RECENT_EVENTS),
            totalWordsPlayedByHuman = session.totalWordsPlayedByHuman + humanWordsDelta,
            lastAwardedItem = if (seatIndex == session.humanSeatIndex()) awardedType else session.lastAwardedItem
        )

        // Check out-of-tiles win
        if (newRack.isEmpty() && bagMutable.isEmpty()) {
            return finalizeSession(next, "$actorName went out!")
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
                session.cagedWordsArmedSeat != seatIndex && session.hasUncagedBoardTiles()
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
        }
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

        val remainingHeld = held.filterNot { it.instanceId == itemInstanceId }
        val actorName = session.seats.firstOrNull { it.seatIndex == seatIndex }?.displayName ?: "Player ${seatIndex + 1}"
        val humanItemDelta = if (seatIndex == session.humanSeatIndex()) 1 else 0

        fun withConsumed(
            updated: ItemModeSession,
            eventMsg: String
        ): ItemModeSession {
            val evs = (updated.recentEvents + ItemEvent(
                sequenceNumber = (updated.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
                seatIndex = seatIndex,
                actorName = actorName,
                message = eventMsg,
                itemType = instance.type,
                isItemActivation = true
            )).takeLast(MAX_RECENT_EVENTS)
            val nextUsageCounts = if (humanItemDelta > 0) {
                val prev = (updated.playerItemUsageCounts[instance.type.id] ?: 0).coerceAtLeast(0)
                updated.playerItemUsageCounts + (instance.type.id to (prev + 1))
            } else {
                updated.playerItemUsageCounts
            }
            return updated.copy(
                inventories = updated.inventories + (seatIndex to remainingHeld),
                itemsUsedThisTurn = updated.itemsUsedThisTurn + 1,
                recentEvents = evs,
                totalItemsUsedByHuman = updated.totalItemsUsedByHuman + humanItemDelta,
                playerItemUsageCounts = nextUsageCounts
            )
        }

        return when (instance.type) {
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
                withConsumed(
                    session.copy(bagRevealedTurnsLeft = maxOf(session.bagRevealedTurnsLeft, REVEAL_BAG_DURATION_TURNS)),
                    "$actorName revealed the tile bag to everyone!"
                )
            }

            ItemType.CAGED_WORDS -> {
                if (session.cagedWordsArmedSeat == seatIndex || !session.hasUncagedBoardTiles()) return null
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
                nextBans[letter] = BAN_DURATION_TURNS
                val replaceNote = if (replaced != null) " (lifted '$replaced')" else ""
                withConsumed(
                    session.copy(bannedLetterTurnsLeft = nextBans.toMap()),
                    "$actorName banned '$letter' for ${BAN_DURATION_TURNS}t$replaceNote! (Free swap enabled)"
                )
            }

            ItemType.UNBAN_LETTER -> {
                if (session.bannedLetters.isEmpty()) return null
                val chosen = (target as? ItemTarget.Letter)?.symbol?.trim()?.uppercase()
                val toRemove = if (chosen != null && chosen in session.bannedLetters) chosen else session.bannedLetters.first()
                val updatedScores = session.scores + (seatIndex to ((session.scores[seatIndex] ?: 0) + UNBAN_AMNESTY_BONUS))
                withConsumed(
                    session.copy(
                        bannedLetterTurnsLeft = session.bannedLetterTurnsLeft - toRemove,
                        scores = updatedScores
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
                withConsumed(
                    session.copy(
                        racks = session.racks + (targetSeat to replacement),
                        tileBag = bagMutable.toList(),
                        scrambleImmunityTurnsBySeat = session.scrambleImmunityTurnsBySeat + (targetSeat to SCRAMBLE_IMMUNITY_TURNS)
                    ),
                    "$actorName replaced $targetName's rack (${replacement.size} fresh tiles; ${SCRAMBLE_IMMUNITY_TURNS}t shield)!"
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
            val evs = (session.recentEvents + ItemEvent(
                sequenceNumber = (session.recentEvents.lastOrNull()?.sequenceNumber ?: 0) + 1,
                seatIndex = session.activeSeatIndex,
                actorName = "Blitz",
                message = "Hyper Blitz ended — back to turns (${FRENZY_COOLDOWN_TURNS}t cooldown)!"
            )).takeLast(MAX_RECENT_EVENTS)
            return FrenzyTickResult(
                session = session.copy(
                    frenzyRemainingMs = 0L,
                    frenzyBotStates = emptyMap(),
                    frenzyCooldownTurns = FRENZY_COOLDOWN_TURNS,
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
                        style = seat.aiStyle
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
        if (usableHeld.isNotEmpty() && rng.nextDouble() < aiItemChance) {
            val chosenItem = usableHeld[rng.nextInt(usableHeld.size)]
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

        // 3. Play best legal word (respecting banned letters & caged words)
        val syn = asSyntheticMatchStateForAi(working, seatIndex)
        val symbols = LanguageRegistry.resolveTileDistribution(working.ruleset).nonBlankSymbols
            .filterNot { it.uppercase() in working.bannedLetters }
        val decision = AiPlayerEngine.decide(
            state = syn,
            seatIndex = seatIndex,
            lexicon = lexicon,
            tier = seat.aiTier ?: 6,
            activeSymbols = symbols,
            budgetMs = budgetMs,
            rng = rng,
            style = seat.aiStyle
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

    /** Expands the board by 1 ring on all 4 sides (`W×H -> (W+2)×(H+2)`), shifting tiles & blocked squares by `(+1, +1)` with no letter/word multipliers. */
    fun expandBoardByOneRing(board: Board): Board {
        val newW = board.width + 2
        val newH = board.height + 2
        val newStart = StartZone.forDimensions(newW, newH)
        val shiftedBlocked = LinkedHashMap<Coord, BonusSquareType>()
        for ((c, b) in board.bonusSquares) {
            if (b == BonusSquareType.BLOCKED) {
                shiftedBlocked[Coord(c.x + 1, c.y + 1)] = b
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
            bonusSquares = shiftedBlocked.toMap(),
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

        return session.copy(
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
            frenzyCooldownTurns = nextFrenzyCooldown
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
                val common = listOf("S", "E", "A", "R", "T", "N").filterNot { it in session.bannedLetters }
                if (common.isEmpty()) null else ItemTarget.Letter(common[rng.nextInt(common.size)])
            }
            ItemType.UNBAN_LETTER -> {
                val banned = session.bannedLetters.firstOrNull() ?: return null
                ItemTarget.Letter(banned)
            }
            ItemType.EXTRA_TURN ->
                if (!session.isOnBonusTurn && (session.extraTurnsQueuedBySeat[seatIndex] ?: 0) == 0) ItemTarget.None else null
            ItemType.SCRAMBLE_RACK -> {
                if (session.tileBag.size < MIN_BAG_FOR_SCRAMBLE) return null
                val eligible = session.seats.filter {
                    !session.hasScrambleImmunity(it.seatIndex) && session.racks[it.seatIndex].orEmpty().isNotEmpty()
                }
                if (eligible.isEmpty()) return null
                ItemTarget.Seat(eligible[rng.nextInt(eligible.size)].seatIndex)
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
                val worst = session.racks[seatIndex].orEmpty()
                    .filterNot { it.isBlank }
                    .maxByOrNull { it.points } ?: return null
                ItemTarget.RackTile(worst.id)
            }
        }
    }

    private val comebackBoostItems: Set<ItemType> = setOf(
        ItemType.EXTRA_TURN,
        ItemType.DOUBLE_WORD_BLESSING,
        ItemType.WILDCARD_FORGE,
        ItemType.OVERFLOW_RACK,
        ItemType.SCRAMBLE_RACK,
        ItemType.BLITZ_FRENZY
    )

    private val leaderSnowballItems: Set<ItemType> = setOf(
        ItemType.EXTRA_TURN,
        ItemType.BLITZ_FRENZY,
        ItemType.DOUBLE_WORD_BLESSING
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
        isOnBonusTurn: Boolean = false
    ): Map<ItemType, Double> {
        if (pool.isEmpty()) return emptyMap()
        val candidates = filterEligibleCandidates(pool, bannedLetters, isBigLeader, isOnBonusTurn)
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
        isOnBonusTurn: Boolean
    ): List<ItemType> {
        var candidates = pool
        if (bannedLetters.isEmpty()) {
            candidates = candidates.filterNot { it == ItemType.UNBAN_LETTER }.ifEmpty { candidates }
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
        val eligible = pool.filterNot { it == ItemType.UNBAN_LETTER }.ifEmpty { pool }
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
        rng: Random
    ): ItemType {
        val candidates = filterEligibleCandidates(pool, bannedLetters, isBigLeader, isOnBonusTurn)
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

    private fun finalizeSession(session: ItemModeSession, reason: String): ItemModeSession {
        val penalties = session.seats.associate { s ->
            val pts = session.racks[s.seatIndex].orEmpty().sumOf { it.points }
            s.seatIndex to pts.coerceAtMost(ENDGAME_RACK_PENALTY_CAP)
        }
        val finalScores = session.scores.mapValues { (seatIdx, sc) ->
            (sc - (penalties[seatIdx] ?: 0)).coerceAtLeast(0)
        }
        return session.copy(
            scores = finalScores,
            endgameRackPenalties = penalties,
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
