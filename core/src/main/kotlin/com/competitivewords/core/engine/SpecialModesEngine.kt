package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Isolated Multiplayer & Bot engine for 5 distinct strategic game modes:
 * 1. [SpecialModeKind.TERRITORY] — Area Control: claim squares & steal adjacent opponent cells; end-game territory bonus.
 * 2. [SpecialModeKind.DRAFT] — Open-Information Draft: pick replacement tiles from a shared 6-tile face-up market.
 * 3. [SpecialModeKind.BOMB_SQUARES] — Hot-Potato Bombs: defuse ticking squares for +15 pts before they blast a 3×3 crater (-10 pts).
 * 4. [SpecialModeKind.COOP_CROSSWORD] — Co-op Crossword: two players share a combined score goal with tactical tile gifting.
 * 5. [SpecialModeKind.KING_OF_THE_HILL] — Moving Crown Zone: a golden 3×3 multiplier zone relocates every 3 turns (+5/tile bonus).
 *
 * Every mode starts from an isolated, balanced 15×15 base ruleset carrying over ONLY the active
 * language & lexicon — never inheriting unrelated house rules from other modes.
 */
object SpecialModesEngine {

    const val BOARD_SIZE = 15
    const val RACK_SIZE = 7
    const val DRAFT_MARKET_SIZE = 6
    const val BOMB_DEFUSE_BONUS = 15
    const val BOMB_BLAST_PENALTY = 10
    const val MAX_ACTIVE_BOMBS = 4
    const val COOP_DEFAULT_TARGET = 350
    const val COOP_INITIAL_GIFTS = 3
    const val CROWN_MOVE_INTERVAL = 3
    const val CROWN_TILE_BONUS = 5

    enum class SpecialModeKind {
        TERRITORY,
        DRAFT,
        BOMB_SQUARES,
        COOP_CROSSWORD,
        KING_OF_THE_HILL,
        THEME_MODE
    }

    data class SpecialModeSession(
        val sessionId: String,
        val modeKind: SpecialModeKind,
        val seed: Long,
        val matchState: MatchState,
        val remainingBag: List<Tile>,
        // Territory state
        val territoryOwnerByCoord: Map<Coord, Int> = emptyMap(),
        val territoryBonusBySeat: Map<Int, Int> = emptyMap(),
        // Draft state
        val marketTiles: List<Tile> = emptyList(),
        val pendingDraftSeatIndex: Int? = null,
        val pendingDraftCount: Int = 0,
        // Bomb Squares state
        val bombsByCoord: Map<Coord, Int> = emptyMap(),
        val lastBlastCoords: Set<Coord> = emptySet(),
        val bombsDefusedBySeat: Map<Int, Int> = emptyMap(),
        // Co-op Crossword state
        val coopTargetScore: Int = COOP_DEFAULT_TARGET,
        val giftsRemainingBySeat: Map<Int, Int> = emptyMap(),
        val giftedThisTurn: Boolean = false,
        val coopVictory: Boolean = false,
        // King of the Hill state
        val crownCenter: Coord? = null,
        val turnsUntilCrownMoves: Int = CROWN_MOVE_INTERVAL,
        // Theme Mode state
        val themeCategory: ThemeModeEngine.ThemeCategory? = null,
        val customTheme: ThemeModeEngine.CustomThemeDictionary? = null,
        val themeRackSize: Int = ThemeModeEngine.DEFAULT_RACK_SIZE,
        // Event feedback
        val lastEventMessage: String? = null
    ) {
        val isFinished: Boolean get() = matchState.status == MatchStatus.FINISHED

        /** The shared result of a finished co-op game; null in modes where players compete. */
        fun teamResult(): Boolean? = coopVictory.takeIf { isFinished && modeKind == SpecialModeKind.COOP_CROSSWORD }

        val activeSeatIndex: Int get() = matchState.activeSeatIndex
        val activeSeat: PlayerSeat get() = matchState.activePlayerSeat
        val awaitingDraftPick: Boolean get() = modeKind == SpecialModeKind.DRAFT && pendingDraftSeatIndex != null && pendingDraftCount > 0 && !isFinished

        fun combinedTeamScore(): Int = matchState.scores.values.sum()

        fun crownZoneCoords(): Set<Coord> {
            val center = crownCenter ?: return emptySet()
            val set = HashSet<Coord>(9)
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val nx = center.x + dx
                    val ny = center.y + dy
                    if (nx in 0 until matchState.board.width && ny in 0 until matchState.board.height) {
                        set.add(Coord(nx, ny))
                    }
                }
            }
            return set
        }

        fun claimedCountFor(seatIndex: Int): Int = territoryOwnerByCoord.values.count { it == seatIndex }

        fun largestClusterFor(seatIndex: Int): Int {
            val owned = territoryOwnerByCoord.filterValues { it == seatIndex }.keys
            if (owned.isEmpty()) return 0
            val visited = HashSet<Coord>()
            var best = 0
            val dirs = arrayOf(Coord(1, 0), Coord(-1, 0), Coord(0, 1), Coord(0, -1))
            for (start in owned) {
                if (!visited.add(start)) continue
                var count = 0
                val q = ArrayDeque<Coord>()
                q.add(start)
                while (q.isNotEmpty()) {
                    val cur = q.removeFirst()
                    count++
                    for (d in dirs) {
                        val nxt = Coord(cur.x + d.x, cur.y + d.y)
                        if (nxt in owned && visited.add(nxt)) q.add(nxt)
                    }
                }
                if (count > best) best = count
            }
            return best
        }
    }

    fun createSession(
        modeKind: SpecialModeKind,
        seats: List<PlayerSeat>,
        languageCode: String,
        lexiconRefs: List<LexiconRef> = emptyList(),
        coopTargetScore: Int = COOP_DEFAULT_TARGET,
        themeCategory: ThemeModeEngine.ThemeCategory = ThemeModeEngine.ThemeCategory.FOODS,
        customTheme: ThemeModeEngine.CustomThemeDictionary? = null,
        themeRackSize: Int = ThemeModeEngine.DEFAULT_RACK_SIZE,
        seed: Long = CorePlatform.currentTimeMillis()
    ): SpecialModeSession {
        val cleanLang = if (modeKind == SpecialModeKind.THEME_MODE) {
            "en"
        } else if (languageCode in LanguageRegistry.ALL_LANGUAGES) {
            languageCode
        } else {
            "en"
        }
        val rng = Random(seed)
        val profile = LanguageRegistry.get(cleanLang)
        val effectiveBoardSize = if (modeKind == SpecialModeKind.THEME_MODE) ThemeModeEngine.BOARD_SIZE else BOARD_SIZE
        val effectiveRackSize = if (modeKind == SpecialModeKind.THEME_MODE) {
            themeRackSize.coerceIn(ThemeModeEngine.MIN_RACK_SIZE, ThemeModeEngine.MAX_RACK_SIZE)
        } else {
            RACK_SIZE
        }

        val bonusSpec = when (modeKind) {
            SpecialModeKind.KING_OF_THE_HILL -> BonusLayoutSpec(
                kind = BonusLayoutKind.CUSTOM,
                customOverrides = emptyMap()
            )
            else -> BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed)
        }

        val modeTitle = when (modeKind) {
            SpecialModeKind.TERRITORY -> "Territory Control"
            SpecialModeKind.DRAFT -> "Draft Mode"
            SpecialModeKind.BOMB_SQUARES -> "Bomb Squares"
            SpecialModeKind.COOP_CROSSWORD -> "Co-op Crossword"
            SpecialModeKind.KING_OF_THE_HILL -> "King of the Hill"
            SpecialModeKind.THEME_MODE -> if (customTheme != null) "Theme: ${customTheme.name}" else "Theme Mode"
        }

        val normalizedSeats = seats.mapIndexed { idx, s -> s.copy(seatIndex = idx) }
            .let { if (modeKind == SpecialModeKind.COOP_CROSSWORD) it.take(2) else it.take(4) }
            .ifEmpty { listOf(PlayerSeat(0, "p1", "Player 1", PlayerKind.HUMAN)) }

        val ruleset = Ruleset(
            id = "special-${modeKind.name.lowercase()}",
            name = modeTitle,
            boardWidth = effectiveBoardSize,
            boardHeight = effectiveBoardSize,
            topology = BoardTopology(false, false),
            bonusLayout = bonusSpec,
            languageCodes = listOf(cleanLang),
            lexiconRefs = lexiconRefs,
            rackSize = effectiveRackSize,
            fullRackBonus = 50,
            minBagSizeForSwap = if (modeKind == SpecialModeKind.DRAFT || modeKind == SpecialModeKind.THEME_MODE) 1 else 7
        )

        val distribution = if (modeKind == SpecialModeKind.THEME_MODE) {
            if (customTheme != null) {
                ThemeModeEngine.buildBalancedTileDistribution(customTheme)
            } else {
                ThemeModeEngine.buildBalancedTileDistribution(themeCategory)
            }
        } else {
            profile.distribution
        }
        val shuffledBag = distribution.expandToBagTiles().shuffled(rng)
        val bagQueue = ArrayDeque(shuffledBag)
        val themeLexicon = if (modeKind == SpecialModeKind.THEME_MODE) {
            if (customTheme != null) {
                ThemeModeEngine.buildThemeLexicon(customTheme)
            } else {
                ThemeModeEngine.buildThemeLexicon(themeCategory)
            }
        } else null
        val initialRacks = HashMap<Int, List<Tile>>()
        val initialCounts = HashMap<Int, Int>()
        for (seat in normalizedSeats) {
            val drawn = if (themeLexicon != null) {
                ThemeModeEngine.drawPlayableOpeningRack(bagQueue, effectiveRackSize, themeLexicon, rng)
            } else {
                drawFromQueue(bagQueue, effectiveRackSize)
            }
            initialRacks[seat.seatIndex] = drawn
            initialCounts[seat.seatIndex] = drawn.size
        }

        val market = if (modeKind == SpecialModeKind.DRAFT) {
            drawFromQueue(bagQueue, DRAFT_MARKET_SIZE)
        } else {
            emptyList()
        }

        val remainingBagList = bagQueue.toList()
        val sessionId = "${modeKind.name.lowercase()}-${seed.toString(16).takeLast(8)}"
        var state = MatchEngine.createInitialState(
            matchId = sessionId,
            ruleset = ruleset,
            seats = normalizedSeats,
            initialRacks = initialRacks,
            initialRackCounts = initialCounts,
            remainingBagCount = remainingBagList.size + market.size
        )

        val initialCrown = if (modeKind == SpecialModeKind.KING_OF_THE_HILL) {
            Coord(effectiveBoardSize / 2, effectiveBoardSize / 2)
        } else null

        if (initialCrown != null) {
            state = state.copy(board = state.board.copy(bonusSquares = buildCrownBonuses(initialCrown)))
        }

        val initialBombs = if (modeKind == SpecialModeKind.BOMB_SQUARES) {
            spawnInitialBombs(state.board, rng)
        } else emptyMap()

        val initialGifts = if (modeKind == SpecialModeKind.COOP_CROSSWORD) {
            normalizedSeats.associate { it.seatIndex to COOP_INITIAL_GIFTS }
        } else emptyMap()

        return SpecialModeSession(
            sessionId = sessionId,
            modeKind = modeKind,
            seed = seed,
            matchState = state,
            remainingBag = remainingBagList,
            marketTiles = market,
            bombsByCoord = initialBombs,
            bombsDefusedBySeat = normalizedSeats.associate { it.seatIndex to 0 },
            coopTargetScore = coopTargetScore.coerceIn(150, 1200),
            giftsRemainingBySeat = initialGifts,
            crownCenter = initialCrown,
            turnsUntilCrownMoves = CROWN_MOVE_INTERVAL,
            themeCategory = if (modeKind == SpecialModeKind.THEME_MODE && customTheme == null) themeCategory else null,
            customTheme = if (modeKind == SpecialModeKind.THEME_MODE) customTheme else null,
            themeRackSize = effectiveRackSize
        )
    }

    fun previewPlay(
        session: SpecialModeSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid("Match finished", code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS)
        }
        if (session.awaitingDraftPick) {
            return MatchEngine.MovePreviewResult.Invalid("Pick your replacement tiles from the Draft Market first", code = MatchEngine.InvalidMoveCode.NOT_YOUR_TURN)
        }
        return MatchEngine.previewPlay(
            state = session.matchState,
            seatIndex = session.activeSeatIndex,
            action = TurnAction.PlayWords(placements),
            lexicon = lexicon
        )
    }

    fun applyPlay(
        session: SpecialModeSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): SpecialModeSession {
        if (session.isFinished || session.awaitingDraftPick) return session
        val seat = session.activeSeatIndex
        val action = TurnAction.PlayWords(placements)
        val preview = MatchEngine.previewPlay(session.matchState, seat, action, lexicon)
        if (preview !is MatchEngine.MovePreviewResult.Valid) return session

        return when (session.modeKind) {
            SpecialModeKind.TERRITORY -> applyTerritoryPlay(session, seat, action, lexicon)
            SpecialModeKind.DRAFT -> applyDraftPlay(session, seat, action, lexicon)
            SpecialModeKind.BOMB_SQUARES -> applyBombPlay(session, seat, action, lexicon)
            SpecialModeKind.COOP_CROSSWORD -> applyCoopPlay(session, seat, action, lexicon)
            SpecialModeKind.KING_OF_THE_HILL -> applyKingOfTheHillPlay(session, seat, action, lexicon)
            SpecialModeKind.THEME_MODE -> applyThemePlay(session, seat, action, lexicon)
        }
    }

    private fun applyThemePlay(
        session: SpecialModeSession,
        seat: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): SpecialModeSession {
        val drawCount = action.placements.size.coerceAtMost(session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        var nextState = MatchEngine.applyPlayWords(session.matchState, seat, action, lexicon, drawn)

        val longestWord = nextState.turnHistory.lastOrNull()?.formedWords?.map { it.word }?.maxByOrNull { it.length }
        val lengthBonus = when {
            longestWord != null && longestWord.length >= 8 -> ThemeModeEngine.LONG_THEME_WORD_BONUS_8
            longestWord != null && longestWord.length >= 6 -> ThemeModeEngine.LONG_THEME_WORD_BONUS_6
            else -> 0
        }
        if (lengthBonus > 0) {
            nextState = withModeScoreAdjustment(nextState, seat, lengthBonus)
        }

        val eventMsg = if (lengthBonus > 0 && longestWord != null) {
            "Theme Mastery! $longestWord (+$lengthBonus pts)"
        } else null

        return session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            lastEventMessage = eventMsg
        )
    }

    private fun applyTerritoryPlay(
        session: SpecialModeSession,
        seat: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): SpecialModeSession {
        val drawCount = action.placements.size.coerceAtMost(session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        var nextState = MatchEngine.applyPlayWords(session.matchState, seat, action, lexicon, drawn)

        val owners = session.territoryOwnerByCoord.toMutableMap()
        val dirs = arrayOf(Coord(1, 0), Coord(-1, 0), Coord(0, 1), Coord(0, -1))
        var stolenCount = 0
        for (p in action.placements) {
            owners[p.coord] = seat
            for (d in dirs) {
                val neighbor = Coord(p.coord.x + d.x, p.coord.y + d.y)
                val existingOwner = owners[neighbor]
                if (existingOwner != null && existingOwner != seat) {
                    owners[neighbor] = seat
                    stolenCount++
                }
            }
        }

        var updated = session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            territoryOwnerByCoord = owners,
            lastEventMessage = if (stolenCount > 0) "Claimed ${action.placements.size} & stole $stolenCount opponent squares!" else null
        )
        if (nextState.status == MatchStatus.FINISHED) {
            updated = finalizeTerritoryBonuses(updated)
        }
        return updated
    }

    private fun finalizeTerritoryBonuses(session: SpecialModeSession): SpecialModeSession {
        val bonuses = HashMap<Int, Int>()
        val finalScores = session.matchState.scores.toMutableMap()
        for (seat in session.matchState.seats) {
            val claimed = session.claimedCountFor(seat.seatIndex)
            val cluster = session.largestClusterFor(seat.seatIndex)
            val bonus = claimed + cluster * 3
            bonuses[seat.seatIndex] = bonus
            finalScores[seat.seatIndex] = (finalScores[seat.seatIndex] ?: 0) + bonus
        }
        return session.copy(
            matchState = session.matchState.copy(scores = finalScores),
            territoryBonusBySeat = bonuses
        )
    }

    private fun applyDraftPlay(
        session: SpecialModeSession,
        seat: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): SpecialModeSession {
        // Apply play with ZERO immediate blind draw; let player pick from face-up market
        val needed = action.placements.size.coerceAtMost(session.marketTiles.size + session.remainingBag.size)
        val nextStateRaw = MatchEngine.applyPlayWords(
            state = session.matchState,
            seatIndex = seat,
            action = action,
            lexicon = lexicon,
            drawnReplacementTiles = emptyList()
        )
        val bagTotal = session.remainingBag.size + session.marketTiles.size
        if (needed <= 0 || nextStateRaw.status == MatchStatus.FINISHED) {
            return session.copy(
                matchState = nextStateRaw.copy(remainingBagCount = bagTotal),
                pendingDraftSeatIndex = null,
                pendingDraftCount = 0
            )
        }
        // Hold activeSeatIndex on the mover until they finish drafting their `needed` market tiles
        val heldState = nextStateRaw.copy(
            activeSeatIndex = seat,
            remainingBagCount = bagTotal,
            status = MatchStatus.IN_PROGRESS,
            endReason = null,
            endCode = null
        )
        return session.copy(
            matchState = heldState,
            pendingDraftSeatIndex = seat,
            pendingDraftCount = needed,
            lastEventMessage = "Draft $needed tile${if (needed == 1) "" else "s"} from the open Market"
        )
    }

    fun pickDraftTile(session: SpecialModeSession, tileId: Int): SpecialModeSession {
        if (!session.awaitingDraftPick) return session
        val seat = session.pendingDraftSeatIndex ?: return session
        val tileIdx = session.marketTiles.indexOfFirst { it.id == tileId }
        if (tileIdx < 0) return session

        val picked = session.marketTiles[tileIdx]
        val nextMarket = session.marketTiles.toMutableList()
        nextMarket.removeAt(tileIdx)
        var nextBag = session.remainingBag
        if (nextBag.isNotEmpty() && nextMarket.size < DRAFT_MARKET_SIZE) {
            nextMarket.add(nextBag.first())
            nextBag = nextBag.drop(1)
        }

        val currentRack = session.matchState.racks[seat].orEmpty()
        val updatedRack = currentRack + picked
        val updatedRacks = session.matchState.racks.toMutableMap().apply { put(seat, updatedRack) }
        val updatedCounts = session.matchState.rackCounts.toMutableMap().apply { put(seat, updatedRack.size) }
        val remainingDraft = (session.pendingDraftCount - 1).coerceAtLeast(0)
        val doneDrafting = remainingDraft == 0 || nextMarket.isEmpty()

        val nextActiveSeat = if (doneDrafting) nextActiveSeatIndex(session.matchState, seat) else seat
        var nextState = session.matchState.copy(
            racks = updatedRacks,
            rackCounts = updatedCounts,
            remainingBagCount = nextBag.size + nextMarket.size,
            activeSeatIndex = nextActiveSeat
        )
        if (doneDrafting) nextState = endIfScorelessLimitReached(nextState)
        return session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            marketTiles = nextMarket,
            pendingDraftSeatIndex = if (doneDrafting) null else seat,
            pendingDraftCount = if (doneDrafting) 0 else remainingDraft,
            lastEventMessage = if (doneDrafting) null else "Draft $remainingDraft more tile${if (remainingDraft == 1) "" else "s"}"
        )
    }

    /** A completed Draft swap may be the scoreless turn that ends the match (as MatchEngine's swap does). */
    private fun endIfScorelessLimitReached(state: MatchState): MatchState {
        if (state.status != MatchStatus.IN_PROGRESS) return state
        val activePlayerCount = state.seats.size - state.resignedSeats.size
        val threshold = state.ruleset.scorelessTurnsMultiplier * activePlayerCount
        if (state.consecutiveScorelessTurns < threshold) return state
        return MatchEngine.finalizeEndGame(
            state = state,
            wentOutSeatIndex = null,
            reason = "Ended after ${state.consecutiveScorelessTurns} consecutive scoreless Turns",
            endCode = MatchEndCode.CONSECUTIVE_SCORELESS_TURNS
        )
    }

    fun autoPickRemainingDraft(session: SpecialModeSession): SpecialModeSession {
        var cur = session
        while (cur.awaitingDraftPick && cur.marketTiles.isNotEmpty()) {
            val seat = cur.pendingDraftSeatIndex ?: break
            val rack = cur.matchState.racks[seat].orEmpty()
            val bestTile = chooseSmartDraftTile(cur.marketTiles, rack)
            cur = pickDraftTile(cur, bestTile.id)
        }
        return cur
    }

    private fun chooseSmartDraftTile(market: List<Tile>, currentRack: List<Tile>): Tile {
        val vowels = setOf("A", "E", "I", "O", "U")
        val vowelCount = currentRack.count { !it.isBlank && it.symbol.uppercase() in vowels }
        val wantVowel = vowelCount < 2
        return market.maxBy { tile ->
            when {
                tile.isBlank -> 100.0
                tile.symbol.equals("S", ignoreCase = true) -> 42.0
                else -> {
                    val isV = tile.symbol.uppercase() in vowels
                    val balanceBonus = if (wantVowel && isV) 16.0 else if (!wantVowel && !isV) 8.0 else 0.0
                    tile.points * 3.0 + balanceBonus
                }
            }
        }
    }

    private fun applyBombPlay(
        session: SpecialModeSession,
        seat: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): SpecialModeSession {
        val drawCount = action.placements.size.coerceAtMost(session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        var nextState = MatchEngine.applyPlayWords(session.matchState, seat, action, lexicon, drawn)

        val placedSet = action.placements.map { it.coord }.toSet()
        val bombs = session.bombsByCoord.toMutableMap()
        var defusedNow = 0
        for (c in placedSet) {
            if (bombs.remove(c) != null) {
                defusedNow++
            }
        }

        if (defusedNow > 0) {
            nextState = withModeScoreAdjustment(nextState, seat, defusedNow * BOMB_DEFUSE_BONUS)
        }
        val defusedCounts = session.bombsDefusedBySeat.toMutableMap()
        defusedCounts[seat] = (defusedCounts[seat] ?: 0) + defusedNow

        // The match is over once a play goes out, so the remaining bombs stop ticking.
        val tick = if (nextState.status == MatchStatus.FINISHED) {
            BombTickOutcome(nextState.board, bombs, emptySet(), detonatedCount = 0)
        } else {
            tickAndDetonateBombs(
                board = nextState.board,
                bombs = bombs,
                turnNumber = nextState.turnNumber,
                seed = session.seed
            )
        }
        val (afterBoard, afterBombs, blastedCoords, detonatedCount, removedTileCount) = tick
        if (detonatedCount > 0) {
            nextState = withModeScoreAdjustment(nextState, seat, -detonatedCount * BOMB_BLAST_PENALTY)
        }
        nextState = nextState.copy(board = afterBoard, removedTiles = withRemovals(nextState, tick.removedTiles))

        val msg = buildList {
            if (defusedNow > 0) add("Defused $defusedNow bomb${if (defusedNow > 1) "s" else ""}! (+${defusedNow * BOMB_DEFUSE_BONUS} pts)")
            if (detonatedCount > 0) add("BOOM! $detonatedCount bomb${if (detonatedCount > 1) "s" else ""} blasted $removedTileCount tile${if (removedTileCount == 1) "" else "s"} (-${detonatedCount * BOMB_BLAST_PENALTY} pts)")
        }.joinToString(" • ").ifBlank { null }

        return session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            bombsByCoord = afterBombs,
            lastBlastCoords = blastedCoords,
            bombsDefusedBySeat = defusedCounts,
            lastEventMessage = msg
        )
    }

    /**
     * Applies a mode bonus or penalty to [seat]'s score (never below zero) and adds the applied
     * amount to that seat's latest turn record, so replays rebuild the same running score.
     */
    private fun withModeScoreAdjustment(state: MatchState, seat: Int, delta: Int): MatchState {
        val before = state.scores[seat] ?: 0
        val after = (before + delta).coerceAtLeast(0)
        val applied = after - before
        if (applied == 0) return state
        val history = state.turnHistory
        val last = history.lastOrNull()
        val nextHistory = if (last != null && last.seatIndex == seat) {
            history.dropLast(1) + last.copy(scoreDelta = last.scoreDelta + applied)
        } else history
        return state.copy(scores = state.scores + (seat to after), turnHistory = nextHistory)
    }

    /** Records tiles a blast removed at the end of the turn that just finished (state.turnNumber - 1). */
    private fun withRemovals(state: MatchState, removed: List<PlacedTile>): List<RemovedTileRecord> =
        if (removed.isEmpty()) state.removedTiles
        else state.removedTiles + removed.map { RemovedTileRecord(state.turnNumber - 1, it) }

    private data class BombTickOutcome(
        val board: Board,
        val remainingBombs: Map<Coord, Int>,
        val blastedCoords: Set<Coord>,
        val detonatedCount: Int,
        val removedTileCount: Int = 0,
        val removedTiles: List<PlacedTile> = emptyList()
    )

    private fun tickAndDetonateBombs(
        board: Board,
        bombs: MutableMap<Coord, Int>,
        turnNumber: Int,
        seed: Long
    ): BombTickOutcome {
        val explodedCenters = ArrayList<Coord>()
        val updatedBombs = LinkedHashMap<Coord, Int>()
        for ((coord, timer) in bombs) {
            val nextTimer = timer - 1
            if (nextTimer <= 0) {
                explodedCenters.add(coord)
            } else if (board.placedTiles[coord] == null) {
                updatedBombs[coord] = nextTimer
            }
        }

        val blastedTiles = LinkedHashSet<Coord>()
        val blastAreaCoords = HashSet<Coord>()
        var updatedBoard = board
        if (explodedCenters.isNotEmpty()) {
            for (center in explodedCenters) {
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val nx = center.x + dx
                        val ny = center.y + dy
                        if (nx in 0 until board.width && ny in 0 until board.height) {
                            val c = Coord(nx, ny)
                            blastAreaCoords.add(c)
                            if (c in updatedBoard.placedTiles) {
                                blastedTiles.add(c)
                            }
                        }
                    }
                }
            }
            if (blastedTiles.isNotEmpty()) {
                updatedBoard = updatedBoard.withoutPlacements(blastedTiles)
            }
        }

        // Spawn fresh bomb every 2 turns up to MAX_ACTIVE_BOMBS
        if (turnNumber % 2 == 0 && updatedBombs.size < MAX_ACTIVE_BOMBS) {
            val rng = Random(seed + turnNumber * 97L)
            val candidate = pickBombSpawnCoord(updatedBoard, updatedBombs.keys, rng)
            if (candidate != null) {
                updatedBombs[candidate] = rng.nextInt(4, 7)
            }
        }

        return BombTickOutcome(
            updatedBoard, updatedBombs, blastAreaCoords, explodedCenters.size, blastedTiles.size,
            removedTiles = blastedTiles.mapNotNull { board.placedTiles[it] }
        )
    }

    private fun spawnInitialBombs(board: Board, rng: Random): Map<Coord, Int> {
        val center = BOARD_SIZE / 2
        val ring = buildList {
            for (y in (center - 3)..(center + 3)) {
                for (x in (center - 3)..(center + 3)) {
                    val dist = kotlin.math.abs(x - center) + kotlin.math.abs(y - center)
                    if (dist in 2..4) add(Coord(x, y))
                }
            }
        }.shuffled(rng)
        val bombs = LinkedHashMap<Coord, Int>()
        val timers = listOf(4, 5, 6)
        for (i in timers.indices) {
            val c = ring.getOrNull(i) ?: break
            bombs[c] = timers[i]
        }
        return bombs
    }

    private fun pickBombSpawnCoord(board: Board, existingBombs: Set<Coord>, rng: Random): Coord? {
        val candidates = ArrayList<Coord>()
        val occupied = board.placedTiles.keys
        if (occupied.isNotEmpty()) {
            for (c in occupied) {
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val nx = c.x + dx
                        val ny = c.y + dy
                        if (nx in 1 until BOARD_SIZE - 1 && ny in 1 until BOARD_SIZE - 1) {
                            val cand = Coord(nx, ny)
                            if (cand !in occupied && cand !in existingBombs) {
                                candidates.add(cand)
                            }
                        }
                    }
                }
            }
        }
        if (candidates.isEmpty()) {
            for (y in 2 until BOARD_SIZE - 2) {
                for (x in 2 until BOARD_SIZE - 2) {
                    val cand = Coord(x, y)
                    if (cand !in occupied && cand !in existingBombs) candidates.add(cand)
                }
            }
        }
        return candidates.distinct().takeIf { it.isNotEmpty() }?.let { it[rng.nextInt(it.size)] }
    }

    private fun applyCoopPlay(
        session: SpecialModeSession,
        seat: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): SpecialModeSession {
        val drawCount = action.placements.size.coerceAtMost(session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        var nextState = MatchEngine.applyPlayWords(session.matchState, seat, action, lexicon, drawn)
        val teamTotal = nextState.scores.values.sum()
        val won = teamTotal >= session.coopTargetScore
        if (won && nextState.status != MatchStatus.FINISHED) {
            nextState = nextState.copy(
                status = MatchStatus.FINISHED,
                endCode = MatchEndCode.FINISHED,
                endReason = "Team reached ${session.coopTargetScore} points!"
            )
        }
        return session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            giftedThisTurn = false,
            coopVictory = won,
            lastEventMessage = if (won) "TEAM VICTORY! Combined score: $teamTotal / ${session.coopTargetScore}" else null
        )
    }

    /**
     * Free tactical action in Co-op Crossword: send one tile from the active seat's rack to their
     * partner and draw a replacement from the bag (up to 3 gifts per player, max 1 per turn).
     */
    fun giftTileToPartner(session: SpecialModeSession, tileId: Int): SpecialModeSession {
        if (session.modeKind != SpecialModeKind.COOP_CROSSWORD || session.isFinished || session.giftedThisTurn) {
            return session
        }
        val giver = session.activeSeatIndex
        val remainingGifts = session.giftsRemainingBySeat[giver] ?: 0
        if (remainingGifts <= 0 || session.matchState.seats.size < 2) return session
        val receiver = (giver + 1) % session.matchState.seats.size

        val giverRack = session.matchState.racks[giver].orEmpty()
        val tile = giverRack.firstOrNull { it.id == tileId } ?: return session
        val receiverRack = session.matchState.racks[receiver].orEmpty()
        if (receiverRack.size >= RACK_SIZE + 2) return session

        val drawn = session.remainingBag.take(1)
        val nextBag = session.remainingBag.drop(drawn.size)
        val newGiverRack = giverRack.filterNot { it.id == tileId } + drawn
        val newReceiverRack = receiverRack + tile

        val updatedRacks = session.matchState.racks.toMutableMap().apply {
            put(giver, newGiverRack)
            put(receiver, newReceiverRack)
        }
        val updatedCounts = session.matchState.rackCounts.toMutableMap().apply {
            put(giver, newGiverRack.size)
            put(receiver, newReceiverRack.size)
        }
        val updatedGifts = session.giftsRemainingBySeat.toMutableMap().apply {
            put(giver, remainingGifts - 1)
        }
        val symLabel = if (tile.isBlank) "★" else tile.symbol
        val partnerName = session.matchState.seats[receiver].displayName
        return session.copy(
            matchState = session.matchState.copy(
                racks = updatedRacks,
                rackCounts = updatedCounts,
                remainingBagCount = nextBag.size
            ),
            remainingBag = nextBag,
            giftsRemainingBySeat = updatedGifts,
            giftedThisTurn = true,
            lastEventMessage = "Gifted '$symLabel' to $partnerName!"
        )
    }

    private fun applyKingOfTheHillPlay(
        session: SpecialModeSession,
        seat: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): SpecialModeSession {
        val drawCount = action.placements.size.coerceAtMost(session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = session.remainingBag.drop(drawCount)
        var nextState = MatchEngine.applyPlayWords(session.matchState, seat, action, lexicon, drawn)

        val crownCoords = session.crownZoneCoords()
        val tilesInCrown = action.placements.count { it.coord in crownCoords }
        val crownBonus = tilesInCrown * CROWN_TILE_BONUS
        if (crownBonus > 0) {
            nextState = withModeScoreAdjustment(nextState, seat, crownBonus)
        }

        var nextTurnsUntil = session.turnsUntilCrownMoves - 1
        var nextCrown = session.crownCenter
        var movedMsg: String? = null
        if (nextTurnsUntil <= 0 && nextState.status == MatchStatus.IN_PROGRESS) {
            val rng = Random(session.seed + nextState.turnNumber * 131L)
            nextCrown = pickNextCrownCenter(nextState.board, session.crownCenter, rng)
            nextState = nextState.copy(board = nextState.board.copy(bonusSquares = buildCrownBonuses(nextCrown)))
            nextTurnsUntil = CROWN_MOVE_INTERVAL
            movedMsg = "Crown Zone relocated!"
        }

        val banner = buildList {
            if (crownBonus > 0) add("King's Bonus +$crownBonus pts ($tilesInCrown in Crown Zone)")
            if (movedMsg != null) add(movedMsg)
        }.joinToString(" • ").ifBlank { null }

        return session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            crownCenter = nextCrown,
            turnsUntilCrownMoves = nextTurnsUntil,
            lastEventMessage = banner
        )
    }

    fun buildCrownBonuses(center: Coord): Map<Coord, BonusSquareType> {
        val map = LinkedHashMap<Coord, BonusSquareType>(9)
        for (dy in -1..1) {
            for (dx in -1..1) {
                val nx = center.x + dx
                val ny = center.y + dy
                if (nx in 0 until BOARD_SIZE && ny in 0 until BOARD_SIZE) {
                    val type = when {
                        dx == 0 && dy == 0 -> BonusSquareType.TRIPLE_WORD
                        dx == 0 || dy == 0 -> BonusSquareType.DOUBLE_WORD
                        else -> BonusSquareType.DOUBLE_LETTER
                    }
                    map[Coord(nx, ny)] = type
                }
            }
        }
        return map
    }

    private fun pickNextCrownCenter(board: Board, previous: Coord?, rng: Random): Coord {
        val occupied = board.placedTiles.keys
        val candidates = ArrayList<Coord>()
        for (y in 2 until BOARD_SIZE - 2) {
            for (x in 2 until BOARD_SIZE - 2) {
                val c = Coord(x, y)
                if (previous != null && kotlin.math.abs(c.x - previous.x) + kotlin.math.abs(c.y - previous.y) < 4) continue
                // Prefer zones with at least 5 empty cells near active board play
                var emptyInZone = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (Coord(x + dx, y + dy) !in occupied) emptyInZone++
                    }
                }
                if (emptyInZone >= 5) {
                    val nearPlay = occupied.isEmpty() || occupied.any { kotlin.math.abs(it.x - x) + kotlin.math.abs(it.y - y) in 2..5 }
                    if (nearPlay) candidates.add(c)
                }
            }
        }
        return candidates.takeIf { it.isNotEmpty() }?.let { it[rng.nextInt(it.size)] }
            ?: Coord(rng.nextInt(2, BOARD_SIZE - 2), rng.nextInt(2, BOARD_SIZE - 2))
    }

    /**
     * Bomb and crown timers tick once per completed turn. Plays handle this in their own mode
     * handlers; passes and swaps share this path.
     */
    private fun advanceModeTimersAfterNonPlay(
        session: SpecialModeSession,
        seat: Int,
        afterTurn: SpecialModeSession
    ): SpecialModeSession {
        var updated = afterTurn
        val turnState = afterTurn.matchState
        if (session.modeKind == SpecialModeKind.BOMB_SQUARES && !updated.isFinished) {
            val tick = tickAndDetonateBombs(
                board = turnState.board,
                bombs = session.bombsByCoord.toMutableMap(),
                turnNumber = turnState.turnNumber,
                seed = session.seed
            )
            val (boardAfter, bombsAfter, blasted, detonated) = tick
            val penalized = if (detonated > 0) {
                withModeScoreAdjustment(turnState, seat, -detonated * BOMB_BLAST_PENALTY)
            } else turnState
            updated = updated.copy(
                matchState = penalized.copy(board = boardAfter, removedTiles = withRemovals(penalized, tick.removedTiles)),
                bombsByCoord = bombsAfter,
                lastBlastCoords = blasted,
                lastEventMessage = if (detonated > 0) "BOOM! $detonated bomb detonated (-${detonated * BOMB_BLAST_PENALTY} pts)" else null
            )
        }
        if (session.modeKind == SpecialModeKind.KING_OF_THE_HILL && !updated.isFinished) {
            var nextTurnsUntil = session.turnsUntilCrownMoves - 1
            var nextCrown = session.crownCenter
            var nextBoard = updated.matchState.board
            var movedMsg: String? = null
            if (nextTurnsUntil <= 0) {
                val rng = Random(session.seed + turnState.turnNumber * 131L)
                nextCrown = pickNextCrownCenter(nextBoard, session.crownCenter, rng)
                nextBoard = nextBoard.copy(bonusSquares = buildCrownBonuses(nextCrown))
                nextTurnsUntil = CROWN_MOVE_INTERVAL
                movedMsg = "Crown Zone relocated!"
            }
            updated = updated.copy(
                matchState = updated.matchState.copy(board = nextBoard),
                crownCenter = nextCrown,
                turnsUntilCrownMoves = nextTurnsUntil,
                lastEventMessage = movedMsg
            )
        }
        return updated
    }

    fun applyPass(session: SpecialModeSession): SpecialModeSession {
        if (session.isFinished || session.awaitingDraftPick) return session
        val seat = session.activeSeatIndex
        var nextState = MatchEngine.applyPass(session.matchState, seat)
        var updated = session.copy(matchState = nextState, giftedThisTurn = false, lastEventMessage = null)
        updated = advanceModeTimersAfterNonPlay(session, seat, updated)
        if (session.modeKind == SpecialModeKind.TERRITORY && updated.isFinished) {
            updated = finalizeTerritoryBonuses(updated)
        }
        return updated
    }

    fun applySwap(session: SpecialModeSession, tileIds: List<Int>): SpecialModeSession {
        if (session.isFinished || session.awaitingDraftPick || tileIds.isEmpty()) return session
        val seat = session.activeSeatIndex
        val rack = session.matchState.racks[seat].orEmpty()
        val swapSet = tileIds.toSet()
        val toReturn = rack.filter { it.id in swapSet }
        if (toReturn.isEmpty()) return session

        if (session.modeKind == SpecialModeKind.DRAFT) {
            val poolSize = session.marketTiles.size + session.remainingBag.size
            if (poolSize < toReturn.size) return session
            val nextBag = (session.remainingBag + toReturn).shuffled(Random(session.seed + session.matchState.turnNumber * 43L))
            val nextRack = rack.filterNot { it.id in swapSet }
            val updatedRacks = session.matchState.racks.toMutableMap().apply { put(seat, nextRack) }
            val updatedCounts = session.matchState.rackCounts.toMutableMap().apply { put(seat, nextRack.size) }
            // The swap is a scoreless turn: record it once and count it now. The end-of-match check
            // waits until the replacement picks settle (pickDraftTile), so rack penalties use full racks.
            val swapRecord = TurnRecord(
                turnNumber = session.matchState.turnNumber,
                seatIndex = seat,
                playerId = session.matchState.seats[seat].playerId,
                action = TurnAction.TileSwap(toReturn.map { it.id }),
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = CorePlatform.currentTimeMillis()
            )
            return session.copy(
                matchState = session.matchState.copy(
                    racks = updatedRacks,
                    rackCounts = updatedCounts,
                    remainingBagCount = nextBag.size + session.marketTiles.size,
                    turnNumber = session.matchState.turnNumber + 1,
                    consecutiveScorelessTurns = session.matchState.consecutiveScorelessTurns + 1,
                    turnHistory = session.matchState.turnHistory + swapRecord
                ),
                remainingBag = nextBag,
                pendingDraftSeatIndex = seat,
                pendingDraftCount = toReturn.size.coerceAtMost(session.marketTiles.size + nextBag.size),
                lastEventMessage = "Swapped ${toReturn.size} tiles — draft replacements from the Market"
            )
        }

        if (session.remainingBag.size < session.matchState.ruleset.minBagSizeForSwap) return session
        val drawCount = toReturn.size.coerceAtMost(session.remainingBag.size)
        val drawn = session.remainingBag.take(drawCount)
        val nextBag = (session.remainingBag.drop(drawCount) + toReturn).shuffled(Random(session.seed + session.matchState.turnNumber * 41L))
        val nextState = MatchEngine.applyTileSwap(
            state = session.matchState,
            seatIndex = seat,
            swappedTileIds = toReturn.map { it.id },
            replacementTiles = drawn
        )
        val swapped = session.copy(
            matchState = nextState,
            remainingBag = nextBag,
            giftedThisTurn = false,
            lastEventMessage = null
        )
        return advanceModeTimersAfterNonPlay(session, seat, swapped)
    }

    fun applyAiTurn(
        session: SpecialModeSession,
        lexicon: CompositeLexicon,
        rng: Random = Random.Default
    ): SpecialModeSession {
        if (session.isFinished) return session
        if (session.awaitingDraftPick) {
            val draftSeat = session.pendingDraftSeatIndex ?: return session
            if (session.matchState.seats.getOrNull(draftSeat)?.kind == PlayerKind.AI) {
                return autoPickRemainingDraft(session)
            }
            return session
        }
        val active = session.activeSeat
        if (active.kind != PlayerKind.AI) return session

        val lang = session.matchState.ruleset.languageCodes.firstOrNull() ?: "en"
        val symbols = when {
            session.modeKind == SpecialModeKind.THEME_MODE && session.customTheme != null ->
                ThemeModeEngine.buildBalancedTileDistribution(session.customTheme).nonBlankSymbols
            session.modeKind == SpecialModeKind.THEME_MODE && session.themeCategory != null ->
                ThemeModeEngine.buildBalancedTileDistribution(session.themeCategory).nonBlankSymbols
            else ->
                LanguageRegistry.get(lang).distribution.nonBlankSymbols
        }
        val action = AiPlayerEngine.chooseTurn(
            state = session.matchState,
            seatIndex = active.seatIndex,
            lexicon = lexicon,
            tier = active.aiTier ?: 5,
            activeSymbols = symbols,
            budgetMs = if (session.modeKind == SpecialModeKind.THEME_MODE) 1100L else 900L,
            rng = rng,
            style = active.aiStyle
        )
        var afterAction = when (action) {
            is TurnAction.PlayWords -> applyPlay(session, action.placements, lexicon)
            is TurnAction.TileSwap -> applySwap(session, action.tileIds)
            else -> applyPass(session)
        }
        // If Draft mode and AI now needs to draft tiles, pick them immediately
        if (afterAction.awaitingDraftPick && afterAction.pendingDraftSeatIndex == active.seatIndex) {
            afterAction = autoPickRemainingDraft(afterAction)
        }
        return afterAction
    }

    private fun drawFromQueue(queue: ArrayDeque<Tile>, count: Int): List<Tile> {
        val out = ArrayList<Tile>(count)
        repeat(count) {
            if (queue.isNotEmpty()) out.add(queue.removeFirst())
        }
        return out
    }

    private fun nextActiveSeatIndex(state: MatchState, currentSeat: Int): Int {
        val n = state.seats.size
        for (offset in 1..n) {
            val idx = (currentSeat + offset) % n
            if (idx !in state.resignedSeats) return idx
        }
        return currentSeat
    }
}
