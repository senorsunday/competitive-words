package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Pure-Kotlin **Item Mode** engine supporting 14 single-use tactical items:
 * - [ItemType.ROTATE_90]: rotates entire board (tiles, bonuses, start zone) 90° clockwise
 * - [ItemType.OVERWRITE_TILE]: arms placing 1 tile directly on top of an existing board tile
 * - [ItemType.PEEK_RACK]: reveals an opponent's rack for 2 turns
 * - [ItemType.OVERFLOW_RACK]: immediately draws +3 tiles and raises rack cap by +3 for 2 turns
 * - [ItemType.REVEAL_BAG]: reveals the exact remaining tile bag to everyone for 4 turns
 * - [ItemType.BAN_LETTER] / [ItemType.UNBAN_LETTER]: bans/unbans a letter; banned tiles on any rack can be exchanged for FREE without spending a turn
 * - [ItemType.EXTRA_TURN]: grants +1 extra consecutive turn
 * - [ItemType.SCRAMBLE_RACK]: replaces ANY seat's rack with the exact same number of fresh tiles from the bag
 * - [ItemType.EXPAND_BOARD] / [ItemType.SHRINK_BOARD]: grows (+2) or shrinks (-2) the board ring
 * - [ItemType.BLITZ_FRENZY]: 30-second real-time frenzy with UNLIMITED TURNS for everyone (bots use fair word-length-scaled delays + spot-taken reconsideration!)
 * - [ItemType.DOUBLE_WORD_BLESSING]: doubles the score of the seat's next word play
 * - [ItemType.WILDCARD_FORGE]: turns a chosen rack tile into a wildcard Blank tile
 */
object ItemModeEngine {

    const val STARTING_ITEMS_PER_SEAT: Int = 2
    const val MAX_HELD_ITEMS: Int = 4
    const val OVERFLOW_EXTRA_SLOTS: Int = 3
    const val OVERFLOW_DURATION_TURNS: Int = 2
    const val PEEK_DURATION_TURNS: Int = 2
    const val REVEAL_BAG_DURATION_TURNS: Int = 4
    const val BLITZ_FRENZY_DURATION_MS: Long = 30_000L
    const val MIN_BOARD_SIZE: Int = 7
    const val MAX_BOARD_SIZE: Int = 21
    const val ENDGAME_RACK_PENALTY_CAP: Int = 20
    const val MAX_RECENT_EVENTS: Int = 10

    data class PeekEffect(
        val targetSeatIndex: Int,
        val turnsRemaining: Int
    )

    data class ItemEvent(
        val sequenceNumber: Int,
        val seatIndex: Int,
        val actorName: String,
        val message: String,
        val itemType: ItemType? = null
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
        val overwriteArmedSeat: Int? = null,
        val doubleWordArmedSeat: Int? = null,
        val stackedCoords: Set<Coord> = emptySet(),
        val bannedLetters: Set<String> = emptySet(),
        val peekEffectsBySeat: Map<Int, PeekEffect> = emptyMap(),
        val extraRackSlotsBySeat: Map<Int, Int> = emptyMap(),
        val extraRackTurnsLeftBySeat: Map<Int, Int> = emptyMap(),
        val extraTurnsQueuedBySeat: Map<Int, Int> = emptyMap(),
        val bagRevealedTurnsLeft: Int = 0,
        val frenzyRemainingMs: Long = 0L,
        val frenzyBotStates: Map<Int, FreeForAllEngine.BotThinkState> = emptyMap(),
        val recentEvents: List<ItemEvent> = emptyList(),
        val totalItemsUsedByHuman: Int = 0,
        val totalWordsPlayedByHuman: Int = 0,
        val lastAwardedItem: ItemType? = null
    ) {
        val isFrenzyActive: Boolean get() = frenzyRemainingMs > 0L && !isFinished
        fun humanSeatIndex(): Int = seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0
        fun activeSeat(): PlayerSeat = seats.firstOrNull { it.seatIndex == activeSeatIndex } ?: seats.first()
        fun effectiveRackLimit(seatIndex: Int): Int =
            ruleset.rackSize + (extraRackSlotsBySeat[seatIndex] ?: 0)
        fun isBagRevealed(): Boolean = bagRevealedTurnsLeft > 0
        fun heldItems(seatIndex: Int): List<ItemInstance> = inventories[seatIndex].orEmpty()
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

        val board = MatchEngine.createBoard(cleanRuleset)
        val dist = LanguageRegistry.resolveTileDistribution(cleanRuleset)
        val expanded = dist.expandToBagTiles().mapIndexed { idx, t -> t.copy(id = idx + 1) }
        val bag = expanded.shuffled(rng).toMutableList()
        val nextId = expanded.size + 1

        val racks = LinkedHashMap<Int, List<Tile>>()
        val inventories = LinkedHashMap<Int, List<ItemInstance>>()
        var itemId = 1
        for (seat in seats) {
            racks[seat.seatIndex] = drawFromBag(bag, cleanRuleset.rackSize)
            val starting = List(STARTING_ITEMS_PER_SEAT) {
                ItemInstance(itemId++, pool[rng.nextInt(pool.size)])
            }
            inventories[seat.seatIndex] = starting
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
            nextItemInstanceId = itemId
        )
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
        if (basePreview is MatchEngine.MovePreviewResult.Valid && session.doubleWordArmedSeat == seatIndex) {
            return basePreview.copy(totalScore = basePreview.totalScore * 2)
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
        var landedOnBigBonus = false

        for (p in placements) {
            val tile = rackById[p.tileId] ?: return null
            val effTile = if (tile.isBlank) tile.copy(assignedBlankSymbol = p.assignedBlankSymbol) else tile
            val wasOccupied = updatedTiles.containsKey(p.coord)
            if (wasOccupied) newStacked.add(p.coord)
            val bonus = boardAfterSteals.bonusAt(p.coord)
            if (!wasOccupied && (bonus == BonusSquareType.TRIPLE_WORD || bonus == BonusSquareType.TRIPLE_LETTER || bonus == BonusSquareType.DOUBLE_WORD)) {
                landedOnBigBonus = true
            }
            updatedTiles[p.coord] = PlacedTile(p.coord, effTile, session.turnNumber)
            usedIds.add(tile.id)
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
        events.add(
            ItemEvent(
                sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                seatIndex = seatIndex,
                actorName = actorName,
                message = "$actorName played $wordStr (+${preview.totalScore})"
            )
        )

        // Award a fresh single-use item for strong plays (20+ pts, 5+ letter word, or major bonus square)
        val maxWordLen = preview.formedWords.maxOfOrNull { it.coords.size } ?: placements.size
        val qualifiesForItemDrop = preview.totalScore >= 20 || maxWordLen >= 5 || landedOnBigBonus
        var updatedInventories = session.inventories
        var nextItemId = session.nextItemInstanceId
        var awardedType: ItemType? = null
        if (qualifiesForItemDrop && session.availablePool.isNotEmpty()) {
            val currentItems = updatedInventories[seatIndex].orEmpty()
            if (currentItems.size < MAX_HELD_ITEMS) {
                val dropped = pickRandomPoolItem(session.availablePool, session.bannedLetters, rng)
                awardedType = dropped
                updatedInventories = updatedInventories + (seatIndex to (currentItems + ItemInstance(nextItemId++, dropped)))
                events.add(
                    ItemEvent(
                        sequenceNumber = (events.lastOrNull()?.sequenceNumber ?: 0) + 1,
                        seatIndex = seatIndex,
                        actorName = actorName,
                        message = "$actorName earned an item!",
                        itemType = dropped
                    )
                )
            }
        }

        val nextOverwriteArmed = if (session.overwriteArmedSeat == seatIndex) null else session.overwriteArmedSeat
        val nextDoubleWordArmed = if (session.doubleWordArmedSeat == seatIndex) null else session.doubleWordArmedSeat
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
            stackedCoords = newStacked,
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
        if (session.isFinished) return null
        if (!session.isFrenzyActive && session.activeSeatIndex != seatIndex) return null
        val held = session.inventories[seatIndex].orEmpty()
        val instance = held.firstOrNull { it.instanceId == itemInstanceId } ?: return null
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
                itemType = instance.type
            )).takeLast(MAX_RECENT_EVENTS)
            return updated.copy(
                inventories = updated.inventories + (seatIndex to remainingHeld),
                recentEvents = evs,
                totalItemsUsedByHuman = updated.totalItemsUsedByHuman + humanItemDelta
            )
        }

        return when (instance.type) {
            ItemType.ROTATE_90 -> {
                val rotated = rotateBoard90Clockwise(session.board)
                val rotatedStacked = session.stackedCoords.map { c ->
                    Coord(session.board.height - 1 - c.y, c.x)
                }.toSet()
                val base = session.copy(
                    board = rotated,
                    ruleset = session.ruleset.copy(boardWidth = rotated.width, boardHeight = rotated.height),
                    stackedCoords = rotatedStacked
                )
                withConsumed(base, "$actorName rotated the board 90°!")
            }

            ItemType.OVERWRITE_TILE -> {
                if (session.board.placedTiles.isEmpty() || session.overwriteArmedSeat == seatIndex) return null
                withConsumed(
                    session.copy(overwriteArmedSeat = seatIndex),
                    "$actorName armed Tile Stacker (place on top of any tile)!"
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
                val bagMutable = session.tileBag.toMutableList()
                val drawn = drawFromBag(bagMutable, OVERFLOW_EXTRA_SLOTS)
                val currentRack = session.racks[seatIndex].orEmpty()
                val updatedExtra = (session.extraRackSlotsBySeat[seatIndex] ?: 0) + OVERFLOW_EXTRA_SLOTS
                val base = session.copy(
                    racks = session.racks + (seatIndex to (currentRack + drawn)),
                    tileBag = bagMutable.toList(),
                    extraRackSlotsBySeat = session.extraRackSlotsBySeat + (seatIndex to updatedExtra),
                    extraRackTurnsLeftBySeat = session.extraRackTurnsLeftBySeat + (seatIndex to OVERFLOW_DURATION_TURNS)
                )
                withConsumed(base, "$actorName expanded rack (+${drawn.size} tiles, max ${base.effectiveRackLimit(seatIndex)})!")
            }

            ItemType.REVEAL_BAG -> {
                withConsumed(
                    session.copy(bagRevealedTurnsLeft = maxOf(session.bagRevealedTurnsLeft, REVEAL_BAG_DURATION_TURNS)),
                    "$actorName revealed the tile bag to everyone!"
                )
            }

            ItemType.BAN_LETTER -> {
                val letter = (target as? ItemTarget.Letter)?.symbol?.trim()?.uppercase()
                    ?.takeIf { it.isNotEmpty() } ?: return null
                if (letter in session.bannedLetters) return null
                withConsumed(
                    session.copy(bannedLetters = session.bannedLetters + letter),
                    "$actorName banned the letter '$letter'! (Free swap enabled)"
                )
            }

            ItemType.UNBAN_LETTER -> {
                if (session.bannedLetters.isEmpty()) return null
                val chosen = (target as? ItemTarget.Letter)?.symbol?.trim()?.uppercase()
                val toRemove = if (chosen != null && chosen in session.bannedLetters) chosen else session.bannedLetters.first()
                withConsumed(
                    session.copy(bannedLetters = session.bannedLetters - toRemove),
                    "$actorName unbanned the letter '$toRemove'!"
                )
            }

            ItemType.EXTRA_TURN -> {
                val queued = (session.extraTurnsQueuedBySeat[seatIndex] ?: 0) + 1
                withConsumed(
                    session.copy(extraTurnsQueuedBySeat = session.extraTurnsQueuedBySeat + (seatIndex to queued)),
                    "$actorName gained +1 extra turn!"
                )
            }

            ItemType.SCRAMBLE_RACK -> {
                val targetSeat = (target as? ItemTarget.Seat)?.seatIndex ?: seatIndex
                if (session.seats.none { it.seatIndex == targetSeat }) return null
                val oldRack = session.racks[targetSeat].orEmpty()
                if (oldRack.isEmpty() || session.tileBag.isEmpty()) return null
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
                        tileBag = bagMutable.toList()
                    ),
                    "$actorName replaced $targetName's rack (${replacement.size} fresh tiles)!"
                )
            }

            ItemType.EXPAND_BOARD -> {
                if (session.board.width >= MAX_BOARD_SIZE || session.board.height >= MAX_BOARD_SIZE) return null
                val expanded = expandBoardByOneRing(session.board)
                val shiftedStacked = session.stackedCoords.map { Coord(it.x + 1, it.y + 1) }.toSet()
                withConsumed(
                    session.copy(
                        board = expanded,
                        ruleset = session.ruleset.copy(boardWidth = expanded.width, boardHeight = expanded.height),
                        stackedCoords = shiftedStacked
                    ),
                    "$actorName expanded the board to ${expanded.width}×${expanded.height}!"
                )
            }

            ItemType.SHRINK_BOARD -> {
                if (session.board.width <= MIN_BOARD_SIZE || session.board.height <= MIN_BOARD_SIZE) return null
                val (shrunk, droppedCount) = shrinkBoardByOneRing(session.board)
                val shiftedStacked = session.stackedCoords
                    .filter { it.x in 1 until (session.board.width - 1) && it.y in 1 until (session.board.height - 1) }
                    .map { Coord(it.x - 1, it.y - 1) }
                    .toSet()
                val dropNote = if (droppedCount > 0) " ($droppedCount edge tile(s) lost)" else ""
                withConsumed(
                    session.copy(
                        board = shrunk,
                        ruleset = session.ruleset.copy(boardWidth = shrunk.width, boardHeight = shrunk.height),
                        stackedCoords = shiftedStacked
                    ),
                    "$actorName shrank the board to ${shrunk.width}×${shrunk.height}$dropNote!"
                )
            }

            ItemType.BLITZ_FRENZY -> {
                val bots = LinkedHashMap<Int, FreeForAllEngine.BotThinkState>()
                for (s in session.seats) {
                    if (s.kind == PlayerKind.AI) {
                        val stagger = 900L + (s.seatIndex - 1) * 600L + rng.nextLong(0L, 600L)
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
                        frenzyRemainingMs = session.frenzyRemainingMs + BLITZ_FRENZY_DURATION_MS,
                        frenzyBotStates = bots
                    ),
                    "$actorName triggered 30s HYPER BLITZ — Unlimited Turns for Everyone!"
                )
            }

            ItemType.DOUBLE_WORD_BLESSING -> {
                if (session.doubleWordArmedSeat == seatIndex) return null
                withConsumed(
                    session.copy(doubleWordArmedSeat = seatIndex),
                    "$actorName activated 2× Golden Word!"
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
                message = "Hyper Blitz ended — back to turns!"
            )).takeLast(MAX_RECENT_EVENTS)
            return FrenzyTickResult(
                session = session.copy(
                    frenzyRemainingMs = 0L,
                    frenzyBotStates = emptyMap(),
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
                    val syn = asSyntheticMatchState(current, seatIdx)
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

        // 2. Smartly consider using 1 held single-use item (~45% chance per turn when holding items)
        val held = working.heldItems(seatIndex)
        if (held.isNotEmpty() && rng.nextDouble() < 0.45) {
            val chosenItem = held[rng.nextInt(held.size)]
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

        // 3. Play best legal word (respecting banned letters)
        val syn = asSyntheticMatchState(working, seatIndex)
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

    /** Expands the board by 1 ring on all 4 sides (`W×H -> (W+2)×(H+2)`), shifting tiles by `(+1, +1)`. */
    fun expandBoardByOneRing(board: Board): Board {
        val newW = board.width + 2
        val newH = board.height + 2
        val newStart = StartZone.forDimensions(newW, newH)
        val freshBonuses = BonusLayoutGenerator.generate(
            width = newW,
            height = newH,
            spec = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC),
            startZone = newStart
        ).toMutableMap()
        // Preserve existing interior bonuses shifted by (+1, +1)
        for ((c, b) in board.bonusSquares) {
            freshBonuses[Coord(c.x + 1, c.y + 1)] = b
        }
        val shiftedTiles = board.placedTiles.entries.associate { (c, pt) ->
            val nc = Coord(c.x + 1, c.y + 1)
            nc to pt.copy(coord = nc)
        }
        return board.copy(
            width = newW,
            height = newH,
            startZone = newStart,
            bonusSquares = freshBonuses.toMap(),
            placedTiles = shiftedTiles
        )
    }

    /** Shrinks the board by 1 outer ring (`W×H -> (W-2)×(H-2)`), returning new board and count of fallen edge tiles. */
    fun shrinkBoardByOneRing(board: Board): Pair<Board, Int> {
        val newW = (board.width - 2).coerceAtLeast(MIN_BOARD_SIZE)
        val newH = (board.height - 2).coerceAtLeast(MIN_BOARD_SIZE)
        val newStart = StartZone.forDimensions(newW, newH)
        val newTiles = LinkedHashMap<Coord, PlacedTile>()
        var dropped = 0
        for ((c, pt) in board.placedTiles) {
            val nx = c.x - 1
            val ny = c.y - 1
            if (nx in 0 until newW && ny in 0 until newH) {
                val nc = Coord(nx, ny)
                newTiles[nc] = pt.copy(coord = nc)
            } else {
                dropped++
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
        return board.copy(
            width = newW,
            height = newH,
            startZone = newStart,
            bonusSquares = newBonuses.toMap(),
            placedTiles = newTiles.toMap()
        ) to dropped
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

        val nextBagRevealed = (session.bagRevealedTurnsLeft - 1).coerceAtLeast(0)

        // Check queued Extra Turn (+1 Turn item!)
        val queuedExtra = session.extraTurnsQueuedBySeat[finishingSeat] ?: 0
        val nextSeat: Int
        val nextQueuedMap: Map<Int, Int>
        if (queuedExtra > 0) {
            nextSeat = finishingSeat
            nextQueuedMap = if (queuedExtra == 1) {
                session.extraTurnsQueuedBySeat - finishingSeat
            } else {
                session.extraTurnsQueuedBySeat + (finishingSeat to (queuedExtra - 1))
            }
        } else {
            val curIdx = session.seats.indexOfFirst { it.seatIndex == finishingSeat }.coerceAtLeast(0)
            nextSeat = session.seats[(curIdx + 1) % session.seats.size].seatIndex
            nextQueuedMap = session.extraTurnsQueuedBySeat
        }

        return session.copy(
            activeSeatIndex = nextSeat,
            extraRackSlotsBySeat = nextExtraSlots.toMap(),
            extraRackTurnsLeftBySeat = nextExtraTurns.toMap(),
            peekEffectsBySeat = nextPeeks.toMap(),
            extraTurnsQueuedBySeat = nextQueuedMap,
            bagRevealedTurnsLeft = nextBagRevealed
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
            ItemType.OVERWRITE_TILE -> null // Keep Tile Stacker primarily interactive for humans; bots skip unless needed
            ItemType.PEEK_RACK -> {
                val opp = session.seats.firstOrNull { it.seatIndex != seatIndex }?.seatIndex ?: return null
                ItemTarget.Seat(opp)
            }
            ItemType.OVERFLOW_RACK -> if (session.tileBag.size >= 3) ItemTarget.None else null
            ItemType.REVEAL_BAG -> if (session.tileBag.isNotEmpty() && !session.isBagRevealed()) ItemTarget.None else null
            ItemType.BAN_LETTER -> {
                val common = listOf("S", "E", "A", "R", "T", "N").filterNot { it in session.bannedLetters }
                if (common.isEmpty()) null else ItemTarget.Letter(common[rng.nextInt(common.size)])
            }
            ItemType.UNBAN_LETTER -> {
                val banned = session.bannedLetters.firstOrNull() ?: return null
                ItemTarget.Letter(banned)
            }
            ItemType.EXTRA_TURN -> ItemTarget.None
            ItemType.SCRAMBLE_RACK -> {
                if (session.tileBag.isEmpty()) return null
                val target = session.seats[rng.nextInt(session.seats.size)].seatIndex
                ItemTarget.Seat(target)
            }
            ItemType.EXPAND_BOARD -> if (session.board.width < MAX_BOARD_SIZE) ItemTarget.None else null
            ItemType.SHRINK_BOARD -> if (session.board.width > MIN_BOARD_SIZE) ItemTarget.None else null
            ItemType.BLITZ_FRENZY -> if (session.board.placedTiles.size >= 3) ItemTarget.None else null
            ItemType.DOUBLE_WORD_BLESSING -> ItemTarget.None
            ItemType.WILDCARD_FORGE -> {
                val worst = session.racks[seatIndex].orEmpty()
                    .filterNot { it.isBlank }
                    .maxByOrNull { it.points } ?: return null
                ItemTarget.RackTile(worst.id)
            }
        }
    }

    private fun pickRandomPoolItem(
        pool: List<ItemType>,
        bannedLetters: Set<String>,
        rng: Random
    ): ItemType {
        // Avoid dropping UNBAN_LETTER when nothing is banned if other items exist
        val filtered = if (bannedLetters.isEmpty() && pool.size > 1) {
            pool.filterNot { it == ItemType.UNBAN_LETTER }.ifEmpty { pool }
        } else {
            pool
        }
        return filtered[rng.nextInt(filtered.size)]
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
