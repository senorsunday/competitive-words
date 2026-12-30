package com.competitivewords.web

import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry

/**
 * Serializes any [ActiveSession] into a unified JSON snapshot for the browser UI.
 * When [viewerSeatIndex] is provided (multiplayer host -> remote guest), strictly redacts
 * opponent racks and private inventories so guests only see their own hidden information.
 */
internal object WasmStateSerializer {

    fun hasSeat(active: ActiveSession, seatIndex: Int): Boolean = when (active) {
        is ActiveSession.Standard -> active.state.seats.any { it.seatIndex == seatIndex }
        is ActiveSession.Duplicate -> seatIndex == 0 || seatIndex == 1
        is ActiveSession.Special -> active.session.matchState.seats.any { it.seatIndex == seatIndex }
        is ActiveSession.ItemMode -> active.session.seats.any { it.seatIndex == seatIndex }
        is ActiveSession.FreeForAll -> active.session.seats.any { it.seatIndex == seatIndex }
        is ActiveSession.GrowingBoard -> active.session.seats.any { it.seatIndex == seatIndex }
        is ActiveSession.ClearBag,
        is ActiveSession.SpeedBlitz,
        is ActiveSession.DailyPuzzle,
        is ActiveSession.DailyBoardClear,
        is ActiveSession.DailyBridge,
        is ActiveSession.Gridlock,
        is ActiveSession.RackPractice -> seatIndex == 0
    }

    fun serialize(active: ActiveSession, viewerSeatIndex: Int? = null): String = when (active) {
        is ActiveSession.Standard -> serializeStandard(active, viewerSeatIndex)
        is ActiveSession.Duplicate -> serializeDuplicate(active)
        is ActiveSession.Special -> serializeSpecial(active, viewerSeatIndex)
        is ActiveSession.ItemMode -> serializeItemMode(active, viewerSeatIndex)
        is ActiveSession.FreeForAll -> serializeFreeForAll(active, viewerSeatIndex)
        is ActiveSession.GrowingBoard -> serializeGrowingBoard(active, viewerSeatIndex)
        is ActiveSession.ClearBag -> serializeClearBag(active)
        is ActiveSession.SpeedBlitz -> serializeSpeedBlitz(active)
        is ActiveSession.DailyPuzzle -> serializeDailyPuzzle(active)
        is ActiveSession.DailyBoardClear -> serializeBoardClear(active)
        is ActiveSession.DailyBridge -> serializeBridge(active)
        is ActiveSession.Gridlock -> serializeGridlock(active)
        is ActiveSession.RackPractice -> serializeRackPractice(active)
    }

    /** Whose Item Mode move this is when no seat is named: everyone plays at once in Hyper Blitz. */
    fun defaultItemModeSeat(s: ItemModeEngine.ItemModeSession): Int =
        if (s.isFrenzyActive) resolveViewerSeat(s.seats, s.activeSeatIndex, null) else s.activeSeatIndex

    private fun resolveViewerSeat(
        seats: List<PlayerSeat>,
        activeSeatIndex: Int,
        requestedViewer: Int?
    ): Int {
        if (requestedViewer != null && seats.any { it.seatIndex == requestedViewer }) {
            return requestedViewer
        }
        val active = seats.firstOrNull { it.seatIndex == activeSeatIndex }
        return if (active?.kind == PlayerKind.HUMAN) {
            activeSeatIndex
        } else {
            seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: activeSeatIndex
        }
    }

    private fun WasmJson.ObjBuilder.writeBoard(
        board: Board,
        lastTurnCoords: Set<Coord> = emptySet(),
        ghostTiles: Map<Coord, Tile> = emptyMap(),
        lastTurnTileIds: Set<Int> = emptySet()
    ) {
        obj("board") {
            int("width", board.width)
            int("height", board.height)
            arr("startZone") {
                for (c in board.startZone.squares()) {
                    obj {
                        int("x", c.x)
                        int("y", c.y)
                    }
                }
            }
            arr("bonuses") {
                for ((coord, bonus) in board.bonusSquares) {
                    if (bonus != BonusSquareType.NONE) {
                        obj {
                            int("x", coord.x)
                            int("y", coord.y)
                            str("type", bonus.name)
                            str("code", bonus.code)
                        }
                    }
                }
            }
            arr("tiles") {
                for ((coord, placed) in board.placedTiles) {
                    obj {
                        int("x", coord.x)
                        int("y", coord.y)
                        int("tileId", placed.tile.id)
                        str("symbol", placed.tile.effectiveSymbol)
                        int("points", placed.tile.points)
                        bool("isBlank", placed.tile.isBlank)
                        int("placedOnTurn", placed.placedOnTurn)
                        bool(
                            "isLastTurn",
                            if (lastTurnTileIds.isNotEmpty()) placed.tile.id in lastTurnTileIds else coord in lastTurnCoords
                        )
                    }
                }
            }
            if (ghostTiles.isNotEmpty()) {
                arr("ghostTiles") {
                    for ((coord, tile) in ghostTiles) {
                        obj {
                            int("x", coord.x)
                            int("y", coord.y)
                            str("symbol", tile.effectiveSymbol)
                            int("points", tile.points)
                            bool("isBlank", tile.isBlank)
                        }
                    }
                }
            }
        }
    }

    private fun WasmJson.ObjBuilder.writeRack(tiles: List<Tile>) {
        arr("rack") {
            for (tile in tiles) {
                obj {
                    int("id", tile.id)
                    str("symbol", tile.symbol)
                    int("points", tile.points)
                    bool("isBlank", tile.isBlank)
                }
            }
        }
    }

    private fun WasmJson.ObjBuilder.writeHistory(
        history: List<TurnRecord>,
        seats: List<PlayerSeat>
    ) {
        val names = seats.associate { it.seatIndex to it.displayName }
        arr("history") {
            for (rec in history.takeLast(20).reversed()) {
                obj {
                    int("turnNumber", rec.turnNumber)
                    int("seatIndex", rec.seatIndex)
                    str("playerName", names[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}")
                    str(
                        "action",
                        when (rec.action) {
                            is TurnAction.PlayWords -> "PLAY"
                            is TurnAction.TileSwap -> "SWAP"
                            is TurnAction.Pass -> "PASS"
                            is TurnAction.Resign -> "RESIGN"
                        }
                    )
                    int("scoreDelta", rec.scoreDelta)
                    arr("words") {
                        for (fw in rec.formedWords) {
                            obj {
                                str("word", fw.word)
                                int("score", fw.score)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun serializeStandard(active: ActiveSession.Standard, viewerSeatIndex: Int?): String {
        val state = active.state
        val board = state.board
        val activeSeat = state.seats.getOrNull(state.activeSeatIndex)
        val visibleRackSeat = resolveViewerSeat(state.seats, state.activeSeatIndex, viewerSeatIndex)
        val activeSymbols = LanguageRegistry.resolveTileDistribution(state.ruleset).nonBlankSymbols
        val lastTurn = state.turnHistory.lastOrNull()
        val lastTurnTileIds = (lastTurn?.action as? TurnAction.PlayWords)?.placements?.map { it.tileId }?.toSet().orEmpty()

        return WasmJson.obj {
            str("modeFamily", if (active.dailyIsoDate != null) "DAILY_MATCH" else GameCatalog.MODE_ID_STANDARD)
            str("modeKind", if (active.dailyIsoDate != null) "DAILY_MATCH" else GameCatalog.MODE_ID_STANDARD)
            str("matchId", state.matchId)
            str("status", state.status.name)
            str("endReason", state.endReason)
            int("turnNumber", state.turnNumber)
            int("activeSeatIndex", state.activeSeatIndex)
            bool("activeIsAi", activeSeat?.kind == PlayerKind.AI)
            bool("simultaneousPlay", false)
            int("remainingBagCount", state.remainingBagCount)
            int("minBagSizeForSwap", state.ruleset.minBagSizeForSwap)
            int("rackSize", state.ruleset.rackSize)
            int("fullRackBonus", state.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", state.ruleset.name)
            bool("wrapH", board.topology.wrapHorizontal)
            bool("wrapV", board.topology.wrapVertical)
            bool("shiftyEnabled", state.ruleset.isShiftyMode)
            bool("eloFrozen", state.eloFrozen)
            bool("allowStealBlank", state.ruleset.allowStealBlank)
            str("languageCode", active.languageCode)
            str("clockMode", state.ruleset.matchClock.mode.name)
            if (state.ruleset.matchClock.mode != MatchClockMode.NONE) {
                obj("matchClock") {
                    str("mode", state.ruleset.matchClock.mode.name)
                    int("perTurnSeconds", state.ruleset.matchClock.perTurnSeconds)
                    int("chessTotalSeconds", state.ruleset.matchClock.chessTotalSeconds)
                    str("overtimePolicy", state.ruleset.matchClock.overtimePolicy.name)
                    int("overtimePenaltyPerMinute", state.ruleset.matchClock.overtimePenaltyPerMinute)
                    long("activeRemainingMs", state.remainingClockMillis[state.activeSeatIndex] ?: 0L)
                }
            }
            str("challengePolicy", state.ruleset.challengePolicy.name)
            state.pendingChallenge?.let { pc ->
                obj("pendingChallenge") {
                    int("moverSeatIndex", pc.moverSeatIndex)
                    str("moverName", state.seats.getOrNull(pc.moverSeatIndex)?.displayName ?: "Player ${pc.moverSeatIndex + 1}")
                    int("turnNumber", pc.turnNumber)
                    int("scoreDelta", pc.scoreDelta)
                    arr("formedWords") { for (w in pc.formedWords) str(w) }
                    bool(
                        "canChallenge",
                        state.status == MatchStatus.IN_PROGRESS &&
                            visibleRackSeat == state.activeSeatIndex &&
                            visibleRackSeat != pc.moverSeatIndex
                    )
                }
            }
            if (active.dailyIsoDate != null) {
                str("dailyIsoDate", active.dailyIsoDate)
                str("dailyTheme", active.dailyTheme)
            }
            arr("blankChoices") { for (sym in activeSymbols) str(sym) }
            writeBoard(board, lastTurnTileIds = lastTurnTileIds)
            state.pendingBoardShift?.let { shift ->
                obj("pendingShift") {
                    str("axis", shift.axis.name)
                    int("index", shift.index)
                    str("direction", shift.direction.name)
                    str("kind", shift.kind.name)
                    int("triggerAfterTurn", shift.triggerAfterTurnNumber)
                    int("turnsUntil", (shift.triggerAfterTurnNumber - state.turnNumber + 1).coerceAtLeast(1))
                    int("ringMinX", shift.ringMinX)
                    int("ringMinY", shift.ringMinY)
                    int("ringSize", shift.ringSize)
                }
            }
            arr("seats") {
                for (seat in state.seats) {
                    obj {
                        int("seatIndex", seat.seatIndex)
                        str("displayName", seat.displayName)
                        str("kind", seat.kind.name)
                        int("aiTier", seat.aiTier)
                        int("score", state.scores[seat.seatIndex] ?: 0)
                        int("rackCount", state.rackCounts[seat.seatIndex] ?: state.racks[seat.seatIndex]?.size ?: 0)
                        bool("isActive", seat.seatIndex == state.activeSeatIndex && state.status == MatchStatus.IN_PROGRESS)
                        bool("resigned", seat.seatIndex in state.resignedSeats)
                        state.remainingClockMillis[seat.seatIndex]?.let { ms ->
                            long("remainingClockMs", ms)
                        }
                    }
                }
            }
            int("visibleRackSeat", visibleRackSeat)
            writeRack(state.racks[visibleRackSeat].orEmpty())
            writeHistory(state.turnHistory, state.seats)
        }
    }

    private fun serializeDuplicate(active: ActiveSession.Duplicate): String {
        val s = active.session
        val symbols = LanguageRegistry.resolveTileDistribution(s.ruleset).nonBlankSymbols
        val lastCoords = (s.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()
        return WasmJson.obj {
            str("modeFamily", "DUPLICATE")
            str("modeKind", "DUPLICATE")
            str("matchId", s.sessionId)
            str("status", if (s.isFinished) "FINISHED" else "IN_PROGRESS")
            str("endReason", if (s.isFinished) "Efficiency ${s.efficiencyPercent}% (${s.humanTotalScore} vs AI ${s.aiTotalScore})" else null)
            int("turnNumber", s.roundNumber)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", false)
            int("remainingBagCount", s.remainingBag.size)
            int("minBagSizeForSwap", 999)
            int("rackSize", s.ruleset.rackSize)
            int("fullRackBonus", s.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Duplicate Mode • AI Lv.${s.aiTier}")
            bool("wrapH", s.board.topology.wrapHorizontal)
            bool("wrapV", s.board.topology.wrapVertical)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(s.board, lastCoords)
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "You")
                    str("kind", "HUMAN")
                    int("score", s.humanTotalScore)
                    int("rackCount", s.sharedRack.size)
                    bool("isActive", !s.isFinished)
                    bool("resigned", false)
                }
                obj {
                    int("seatIndex", 1)
                    str("displayName", "AI Lv.${s.aiTier}")
                    str("kind", "AI")
                    int("aiTier", s.aiTier)
                    int("score", s.aiTotalScore)
                    int("rackCount", s.sharedRack.size)
                    bool("isActive", false)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            writeRack(s.sharedRack)
            writeHistory(
                s.turnHistory,
                listOf(
                    PlayerSeat(0, "dup-human", "You", PlayerKind.HUMAN),
                    PlayerSeat(1, "dup-ai", "AI Lv.${s.aiTier}", PlayerKind.AI, aiTier = s.aiTier)
                )
            )
            obj("duplicate") {
                int("roundNumber", s.roundNumber)
                int("efficiencyPercent", s.efficiencyPercent)
                int("humanTotalScore", s.humanTotalScore)
                int("aiTotalScore", s.aiTotalScore)
                int("aiTier", s.aiTier)
                active.lastOutcome?.let { o ->
                    obj("lastOutcome") {
                        int("roundNumber", o.roundNumber)
                        int("humanScore", o.humanScore)
                        int("aiScore", o.aiScore)
                        str("masterWinner", o.masterWinner)
                        arr("humanWords") { for (w in o.humanWords) str(w) }
                        arr("aiWords") { for (w in o.aiWords) str(w) }
                    }
                }
                arr("rounds") {
                    for (r in s.history.takeLast(12).reversed()) {
                        obj {
                            int("roundNumber", r.roundNumber)
                            int("humanScore", r.humanScore)
                            int("aiScore", r.aiScore)
                            str("masterWinner", r.masterWinner)
                            arr("humanWords") { for (w in r.humanWords) str(w) }
                            arr("aiWords") { for (w in r.aiWords) str(w) }
                        }
                    }
                }
            }
        }
    }

    private fun serializeSpecial(active: ActiveSession.Special, viewerSeatIndex: Int?): String {
        val s = active.session
        val state = s.matchState
        val visibleSeat = resolveViewerSeat(state.seats, state.activeSeatIndex, viewerSeatIndex)
        val symbols = when {
            s.modeKind == SpecialModesEngine.SpecialModeKind.THEME_MODE && s.customTheme != null ->
                ThemeModeEngine.buildBalancedTileDistribution(s.customTheme).nonBlankSymbols
            s.modeKind == SpecialModesEngine.SpecialModeKind.THEME_MODE && s.themeCategory != null ->
                ThemeModeEngine.buildBalancedTileDistribution(s.themeCategory).nonBlankSymbols
            else -> LanguageRegistry.resolveTileDistribution(state.ruleset).nonBlankSymbols
        }
        val lastCoords = (state.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()
        val activeSeat = state.seats.getOrNull(state.activeSeatIndex)

        return WasmJson.obj {
            str("modeFamily", "SPECIAL")
            str("modeKind", s.modeKind.name)
            str("matchId", s.sessionId)
            str("status", state.status.name)
            str("endReason", state.endReason ?: if (s.coopVictory) "Co-op Goal Reached!" else null)
            str("eventMessage", s.lastEventMessage)
            int("turnNumber", state.turnNumber)
            int("activeSeatIndex", state.activeSeatIndex)
            bool("activeIsAi", activeSeat?.kind == PlayerKind.AI)
            bool("simultaneousPlay", false)
            int("remainingBagCount", state.remainingBagCount)
            int("minBagSizeForSwap", state.ruleset.minBagSizeForSwap)
            int("rackSize", state.ruleset.rackSize)
            int("fullRackBonus", state.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", state.ruleset.name)
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(state.board, lastCoords)
            arr("seats") {
                for (seat in state.seats) {
                    obj {
                        int("seatIndex", seat.seatIndex)
                        str("displayName", seat.displayName)
                        str("kind", seat.kind.name)
                        int("aiTier", seat.aiTier)
                        int("score", state.scores[seat.seatIndex] ?: 0)
                        int("rackCount", state.racks[seat.seatIndex]?.size ?: 0)
                        bool("isActive", seat.seatIndex == state.activeSeatIndex && !s.isFinished)
                        bool("resigned", seat.seatIndex in state.resignedSeats)
                        int("claimedTerritory", s.claimedCountFor(seat.seatIndex))
                        int("bombsDefused", s.bombsDefusedBySeat[seat.seatIndex] ?: 0)
                        int("giftsRemaining", s.giftsRemainingBySeat[seat.seatIndex] ?: 0)
                    }
                }
            }
            int("visibleRackSeat", visibleSeat)
            writeRack(state.racks[visibleSeat].orEmpty())
            writeHistory(state.turnHistory, state.seats)
            obj("special") {
                str("kind", s.modeKind.name)
                str("themeCategory", s.themeCategory?.name)
                str("customThemeName", s.customTheme?.name)
                bool("awaitingDraftPick", s.awaitingDraftPick)
                int("pendingDraftSeatIndex", s.pendingDraftSeatIndex)
                int("pendingDraftCount", s.pendingDraftCount)
                arr("marketTiles") {
                    for (t in s.marketTiles) {
                        obj {
                            int("id", t.id)
                            str("symbol", t.symbol)
                            int("points", t.points)
                            bool("isBlank", t.isBlank)
                        }
                    }
                }
                arr("territory") {
                    for ((c, owner) in s.territoryOwnerByCoord) {
                        obj {
                            int("x", c.x)
                            int("y", c.y)
                            int("owner", owner)
                        }
                    }
                }
                arr("bombs") {
                    for ((c, fuse) in s.bombsByCoord) {
                        obj {
                            int("x", c.x)
                            int("y", c.y)
                            int("fuse", fuse)
                        }
                    }
                }
                arr("lastBlastCoords") {
                    for (c in s.lastBlastCoords) {
                        obj {
                            int("x", c.x)
                            int("y", c.y)
                        }
                    }
                }
                int("coopTargetScore", s.coopTargetScore)
                int("combinedTeamScore", s.combinedTeamScore())
                bool("coopVictory", s.coopVictory)
                bool("giftedThisTurn", s.giftedThisTurn)
                int("giftsForViewer", s.giftsRemainingBySeat[visibleSeat] ?: 0)
                s.crownCenter?.let { cc ->
                    obj("crownCenter") {
                        int("x", cc.x)
                        int("y", cc.y)
                    }
                }
                int("turnsUntilCrownMoves", s.turnsUntilCrownMoves)
                arr("crownZone") {
                    for (c in s.crownZoneCoords()) {
                        obj {
                            int("x", c.x)
                            int("y", c.y)
                        }
                    }
                }
            }
        }
    }

    private fun serializeItemMode(active: ActiveSession.ItemMode, viewerSeatIndex: Int?): String {
        val s = active.session
        val visibleSeat = resolveViewerSeat(s.seats, s.activeSeatIndex, viewerSeatIndex)
        val symbols = LanguageRegistry.resolveTileDistribution(s.ruleset).nonBlankSymbols
        val activeSeat = s.activeSeat()
        val lastCoords = (s.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()
        val peek = s.peekEffectsBySeat[visibleSeat]
        val zappableWords = if (!s.isFinished && s.heldItems(visibleSeat).any { it.type == ItemType.WORD_ZAPPER }) {
            ItemModeEngine.findZappableBoardWords(s.board)
        } else {
            emptyList()
        }
        val hotspotCoords = if (!s.isFinished && s.heldItems(visibleSeat).any { it.type.targetKind == ItemTargetKind.HOTSPOT_COORD }) {
            ItemModeEngine.validHotspotCoords(s)
        } else {
            emptySet()
        }

        return WasmJson.obj {
            str("modeFamily", "ITEM_MODE")
            str("modeKind", "ITEM_MODE")
            str("matchId", s.sessionId)
            str("status", if (s.isFinished) "FINISHED" else "IN_PROGRESS")
            str("endReason", s.endReason)
            str("eventMessage", s.recentEvents.lastOrNull()?.message)
            int("turnNumber", s.turnNumber)
            int("activeSeatIndex", s.activeSeatIndex)
            bool("activeIsAi", !s.isFrenzyActive && activeSeat.kind == PlayerKind.AI)
            bool("simultaneousPlay", s.isFrenzyActive)
            int("remainingBagCount", s.tileBag.size)
            int("minBagSizeForSwap", s.ruleset.minBagSizeForSwap)
            int("rackSize", s.effectiveRackLimit(visibleSeat))
            int("fullRackBonus", s.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", s.ruleset.name)
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            bool("allowStealBlank", s.ruleset.allowStealBlank)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(s.board, lastCoords)
            arr("seats") {
                for (seat in s.seats) {
                    obj {
                        int("seatIndex", seat.seatIndex)
                        str("displayName", seat.displayName)
                        str("kind", seat.kind.name)
                        int("aiTier", seat.aiTier)
                        int("score", s.scores[seat.seatIndex] ?: 0)
                        int("rackCount", s.racks[seat.seatIndex]?.size ?: 0)
                        int("itemCount", s.heldItems(seat.seatIndex).size)
                        bool("isActive", (s.isFrenzyActive || seat.seatIndex == s.activeSeatIndex) && !s.isFinished)
                        bool("resigned", false)
                    }
                }
            }
            int("visibleRackSeat", visibleSeat)
            writeRack(s.racks[visibleSeat].orEmpty())
            writeHistory(s.turnHistory, s.seats)
            obj("itemMode") {
                bool("canUseItemThisTurn", s.canUseMoreItemsThisTurn() && (s.isFrenzyActive || s.activeSeatIndex == visibleSeat))
                bool("isFrenzyActive", s.isFrenzyActive)
                long("frenzyRemainingMs", s.frenzyRemainingMs)
                bool("overwriteArmed", s.overwriteArmedSeat == visibleSeat)
                bool("doubleWordArmed", s.doubleWordArmedSeat == visibleSeat)
                bool("cagedWordsArmed", s.cagedWordsArmedSeat == visibleSeat)
                bool("islandAnchorArmed", s.islandAnchorArmedSeat == visibleSeat)
                bool("hasBannedTilesOnRack", s.hasBannedTilesOnRack(visibleSeat))
                bool("bagRevealed", s.isBagRevealed())
                if (s.isBagRevealed()) {
                    val grouped = s.tileBag
                        .groupBy { if (it.isBlank) "?" else it.symbol }
                        .entries
                        .sortedBy { it.key }
                    arr("revealedBagTiles") {
                        for ((sym, tiles) in grouped) {
                            val sample = tiles.first()
                            obj {
                                str("symbol", sym)
                                bool("isBlank", sample.isBlank)
                                int("points", sample.points)
                                int("count", tiles.size)
                            }
                        }
                    }
                }
                arr("inventory") {
                    for (inst in s.heldItems(visibleSeat)) {
                        val meta = GameCatalog.itemMetadata(inst.type)
                        obj {
                            int("instanceId", inst.instanceId)
                            str("id", inst.type.id)
                            str("type", inst.type.name)
                            str("name", meta.name)
                            str("description", meta.description)
                            str("glyph", inst.type.badgeGlyph)
                            str("rarity", inst.type.rarity.name)
                            str("targetKind", inst.type.targetKind.name)
                            bool("canUse", ItemModeEngine.canUseItem(s, visibleSeat, inst.type))
                        }
                    }
                }
                arr("itemDropCoords") {
                    for (c in s.itemDropCoords) obj { int("x", c.x); int("y", c.y) }
                }
                arr("stackedCoords") {
                    for (c in s.stackedCoords) obj { int("x", c.x); int("y", c.y) }
                }
                arr("cagedCoords") {
                    for (c in s.cagedCoords) obj { int("x", c.x); int("y", c.y) }
                }
                arr("bannedLetters") {
                    for ((letter, turns) in s.bannedLetterTurnsLeft) {
                        obj { str("letter", letter); int("turns", turns) }
                    }
                }
                arr("validHotspotCoords") {
                    for (c in hotspotCoords) obj { int("x", c.x); int("y", c.y) }
                }
                arr("zappableWords") {
                    for (w in zappableWords) {
                        obj {
                            str("word", w.word)
                            bool("horizontal", w.horizontal)
                            arr("coords") {
                                for (c in w.coords) obj { int("x", c.x); int("y", c.y) }
                            }
                        }
                    }
                }
                if (peek != null) {
                    obj("peekedSeat") {
                        int("seatIndex", peek.targetSeatIndex)
                        int("turnsRemaining", peek.turnsRemaining)
                        arr("tiles") {
                            for (t in s.racks[peek.targetSeatIndex].orEmpty()) {
                                obj {
                                    int("id", t.id)
                                    str("symbol", if (t.isBlank) "?" else t.symbol)
                                    int("points", t.points)
                                }
                            }
                        }
                    }
                }
                arr("events") {
                    for (ev in s.recentEvents.takeLast(8).reversed()) {
                        obj {
                            int("seq", ev.sequenceNumber)
                            str("actor", ev.actorName)
                            str("message", ev.message)
                            bool("isItem", ev.isItemActivation)
                        }
                    }
                }
            }
        }
    }

    private fun serializeFreeForAll(active: ActiveSession.FreeForAll, viewerSeatIndex: Int?): String {
        val s = active.session
        val visibleSeat = resolveViewerSeat(s.seats, s.humanSeatIndex(), viewerSeatIndex)
        val symbols = LanguageRegistry.resolveTileDistribution(s.ruleset).nonBlankSymbols
        val lastCoords = (s.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()
        val nowMs = CorePlatform.currentTimeMillis()
        return WasmJson.obj {
            str("modeFamily", "FREE_FOR_ALL")
            str("modeKind", if (s.growingBoard) "FFA_GROWING" else "FREE_FOR_ALL")
            str("matchId", s.sessionId)
            str("status", if (s.isFinished) "FINISHED" else "IN_PROGRESS")
            str("endReason", s.endReason)
            int("turnNumber", s.turnHistory.size + 1)
            int("activeSeatIndex", visibleSeat)
            bool("activeIsAi", false)
            bool("simultaneousPlay", true)
            int("remainingBagCount", s.tileBag.size)
            int("minBagSizeForSwap", s.ruleset.minBagSizeForSwap)
            int("rackSize", s.ruleset.rackSize)
            int("fullRackBonus", s.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", s.ruleset.name)
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            bool("allowStealBlank", s.ruleset.allowStealBlank)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(s.board, lastCoords)
            arr("seats") {
                for (seat in s.seats) {
                    val bot = s.botStates[seat.seatIndex]
                    obj {
                        int("seatIndex", seat.seatIndex)
                        str("displayName", seat.displayName)
                        str("kind", seat.kind.name)
                        int("aiTier", seat.aiTier)
                        int("score", s.scores[seat.seatIndex] ?: 0)
                        int("rackCount", s.racks[seat.seatIndex]?.size ?: 0)
                        bool("isActive", !s.isFinished)
                        bool("resigned", false)
                        str("botPhase", bot?.phase?.name)
                    }
                }
            }
            int("visibleRackSeat", visibleSeat)
            writeRack(s.racks[visibleSeat].orEmpty())
            writeHistory(s.turnHistory, s.seats)
            obj("ffa") {
                bool("growingBoard", s.growingBoard)
                int("growingStageIndex", s.growingStageIndex)
                int("boardVersion", s.boardVersion)
                long("elapsedMillis", s.elapsedMillis)
                long("swapCooldownMs", s.swapCooldownRemainingMs(visibleSeat, nowMs))
                arr("events") {
                    for (ev in s.recentEvents.takeLast(8).reversed()) {
                        obj {
                            int("seq", ev.sequenceNumber)
                            str("actor", ev.actorName)
                            str("kind", ev.kind.name)
                            str("word", ev.summaryWord)
                            int("scoreDelta", ev.scoreDelta)
                            int("expandedTo", ev.boardExpandedTo)
                        }
                    }
                }
            }
        }
    }

    private fun serializeGrowingBoard(active: ActiveSession.GrowingBoard, viewerSeatIndex: Int?): String {
        val s = active.session
        val slot = s.sharedSlot()
        val visibleSeat = resolveViewerSeat(s.seats, s.activeSeatIndex, viewerSeatIndex)
        val board = GrowingBoardEngine.boardMaskedForSeat(s, visibleSeat)
        val symbols = LanguageRegistry.resolveTileDistribution(s.ruleset).nonBlankSymbols
        val activeSeat = s.activeSeat()
        val nextStage = s.nextStageForSeat(visibleSeat)
        val lastCoords = (slot.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()

        return WasmJson.obj {
            str("modeFamily", "GROWING_BOARD")
            str("modeKind", "GROWING_${s.mode.name}")
            str("matchId", s.sessionId)
            str("status", if (s.isFinished) "FINISHED" else "IN_PROGRESS")
            str(
                "endReason",
                if (s.isFinished) {
                    val cause = when {
                        s.didClearChallenge() -> "Challenge Cleared!"
                        active.endedByPlayer -> "Ended early by player"
                        else -> "No Legal Plays Left"
                    }
                    "Peak ${s.maxBoardSizeReached()}×${s.maxBoardSizeReached()} • $cause"
                } else null
            )
            int("turnNumber", s.turnNumber)
            int("activeSeatIndex", s.activeSeatIndex)
            bool("activeIsAi", activeSeat.kind == PlayerKind.AI)
            bool("simultaneousPlay", false)
            int("remainingBagCount", slot.tileBag.size)
            int("minBagSizeForSwap", s.ruleset.minBagSizeForSwap)
            int("rackSize", s.ruleset.rackSize)
            int("fullRackBonus", s.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", s.ruleset.name)
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            bool("allowStealBlank", s.ruleset.allowStealBlank)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(board, lastCoords)
            arr("seats") {
                for (seat in s.seats) {
                    obj {
                        int("seatIndex", seat.seatIndex)
                        str("displayName", seat.displayName)
                        str("kind", seat.kind.name)
                        int("aiTier", seat.aiTier)
                        int("score", s.scores[seat.seatIndex] ?: 0)
                        int("rackCount", s.racks[seat.seatIndex]?.size ?: 0)
                        int("unlockedSize", s.unlockedSizeForSeat(seat.seatIndex))
                        bool("isActive", seat.seatIndex == s.activeSeatIndex && !s.isFinished)
                        bool("resigned", false)
                    }
                }
            }
            int("visibleRackSeat", visibleSeat)
            writeRack(s.racks[visibleSeat].orEmpty())
            writeHistory(slot.turnHistory, s.seats)
            obj("growing") {
                str("variant", s.mode.name)
                int("stageIndex", s.stageIndexForSeat(visibleSeat))
                int("currentSize", s.unlockedSizeForSeat(visibleSeat))
                int("peakBoardSize", s.maxBoardSizeReached())
                int("teamScore", s.teamScore())
                int("effectiveScore", s.effectiveScoreForSeat(visibleSeat))
                int("nextThreshold", nextStage?.let { s.effectiveThreshold(it, visibleSeat) })
                str("nextRewardType", nextStage?.rewardType?.name)
                int("nextBoardSize", nextStage?.boardSize)
                int("nextRefillTiles", nextStage?.let { s.effectiveRefillTiles(it) })
                bool("showAllRacks", s.showAllRacks)
                if (s.mode == GrowingBoardEngine.GrowingBoardMode.COOPERATIVE && s.showAllRacks) {
                    arr("teammateRacks") {
                        for (seat in s.seats) {
                            if (seat.seatIndex == visibleSeat) continue
                            obj {
                                int("seatIndex", seat.seatIndex)
                                str("displayName", seat.displayName)
                                arr("tiles") {
                                    for (t in s.racks[seat.seatIndex].orEmpty()) {
                                        obj {
                                            str("symbol", if (t.isBlank) "?" else t.symbol)
                                            int("points", t.points)
                                            bool("isBlank", t.isBlank)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                bool("canSwap", GrowingBoardEngine.canSeatSwap(s, visibleSeat))
                bool("hardModeDecay", s.hardModeDecay)
                str("decayStyle", s.effectiveDecayStyle.name)
                int("decaySeconds", s.decaySecondsForSeat(visibleSeat))
                int("decayGraceSeconds", s.decayGraceSecondsForSeat(visibleSeat))
                int("decayRingsLost", s.decayRingsLostForSeat(visibleSeat))
                int("decayedCenterRadius", s.centerDecayRadiusForSeat(visibleSeat))
                int("decayedCenterSize", s.centerDecaySizeForSeat(visibleSeat))
                arr("dangerRingCoords") {
                    if (s.hardModeDecay && !s.isFinished) {
                        for (c in GrowingBoardEngine.outerActiveRingCoordsForSeat(s, visibleSeat)) {
                            obj {
                                int("x", c.x)
                                int("y", c.y)
                            }
                        }
                    }
                }
                bool("clearedChallenge", s.didClearChallenge())
                s.lastDecayEvent?.let { ev ->
                    obj("lastDecay") {
                        int("fromSize", ev.fromSize)
                        int("toSize", ev.toSize)
                        int("fallenTilesCount", ev.fallenTilesCount)
                        bool("collapsed", ev.collapsed)
                        bool("isChase", ev.isChase)
                    }
                }
                s.lastExpansionEvent?.let { ev ->
                    obj("lastExpansion") {
                        int("fromSize", ev.fromSize)
                        int("toSize", ev.toSize)
                        int("tilesAdded", ev.tilesAdded)
                        str("rewardType", ev.rewardType.name)
                    }
                }
            }
        }
    }

    private fun serializeClearBag(active: ActiveSession.ClearBag): String {
        val s = active.session
        val st = s.matchState
        val symbols = LanguageRegistry.resolveTileDistribution(st.ruleset).nonBlankSymbols
        val lastCoords = (st.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()
        return WasmJson.obj {
            str("modeFamily", "CLEAR_BAG")
            str("modeKind", "CLEAR_BAG")
            str("matchId", st.matchId)
            str("status", if (s.isFinished) "FINISHED" else "IN_PROGRESS")
            str("endReason", if (s.isFinished) (if (s.isBagCleared) "Bag Cleared in ${s.turnsTaken} turns! (${s.starsEarned()}★)" else "Finished Early (-${s.remainingPenalty} tile penalty)") else null)
            int("turnNumber", s.turnsTaken + 1)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", false)
            int("remainingBagCount", s.remainingBag.size)
            int("minBagSizeForSwap", if (s.swapsRemaining > 0) 1 else 999)
            int("rackSize", st.ruleset.rackSize)
            int("fullRackBonus", st.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Clear the Bag Solitaire")
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(st.board, lastCoords)
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "You")
                    str("kind", "HUMAN")
                    int("score", s.totalScore)
                    int("rackCount", s.rack.size)
                    bool("isActive", !s.isFinished)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            writeRack(s.rack)
            writeHistory(st.turnHistory, st.seats)
            obj("clearBag") {
                int("turnsTaken", s.turnsTaken)
                int("swapsRemaining", s.swapsRemaining)
                int("tilesRemaining", s.tilesRemaining)
                int("fullRackBingos", s.fullRackBingos)
                int("efficiencyBonus", s.efficiencyBonusAwarded)
                int("remainingPenalty", s.remainingPenalty)
                bool("isBagCleared", s.isBagCleared)
                int("stars", s.starsEarned())
            }
        }
    }

    private fun serializeSpeedBlitz(active: ActiveSession.SpeedBlitz): String {
        val s = active.session
        val st = s.matchState
        val symbols = LanguageRegistry.resolveTileDistribution(st.ruleset).nonBlankSymbols
        val lastCoords = (st.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()
        return WasmJson.obj {
            str("modeFamily", "SPEED_BLITZ")
            str("modeKind", "SPEED_BLITZ")
            str("matchId", st.matchId)
            str("status", if (s.isFinished) "FINISHED" else "IN_PROGRESS")
            str(
                "endReason",
                if (s.isFinished) {
                    val prefix = if (active.endedByPlayer && s.remainingMillis > 0L) "Ended early by player!" else "Time Up!"
                    "$prefix ${s.score} pts • ${s.wordsPlayed.size} words • Best Streak ${s.bestStreak}×"
                } else null
            )
            int("turnNumber", s.wordsPlayed.size + 1)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", true)
            int("remainingBagCount", s.tileQueue.size)
            int("minBagSizeForSwap", 999)
            int("rackSize", st.ruleset.rackSize)
            int("fullRackBonus", st.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Speed Blitz (2-Min Time Attack)")
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(st.board, lastCoords)
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "You")
                    str("kind", "HUMAN")
                    int("score", s.score)
                    int("rackCount", s.rack.size)
                    bool("isActive", !s.isFinished)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            writeRack(s.rack)
            writeHistory(st.turnHistory, st.seats)
            obj("speedBlitz") {
                long("remainingMillis", s.remainingMillis)
                long("elapsedMillis", s.elapsedMillis)
                int("currentStreak", s.currentStreak)
                int("bestStreak", s.bestStreak)
                double("streakMultiplier", s.streakMultiplier)
                int("wordsCount", s.wordsPlayed.size)
                str("bestWord", s.bestWord)
                int("bestWordScore", s.bestWordScore)
                int("lastBonusSeconds", s.lastBonusSeconds)
                bool("isPaused", s.isPaused)
            }
        }
    }

    private fun serializeDailyPuzzle(active: ActiveSession.DailyPuzzle): String {
        val spec = active.spec
        val attempt = active.lastAttempt
        val symbols = LanguageRegistry.resolveTileDistribution(spec.ruleset).nonBlankSymbols
        val isDone = active.revealed || (attempt != null && attempt.isValid)
        return WasmJson.obj {
            str("modeFamily", "DAILY_PUZZLE")
            str("modeKind", "DAILY_PUZZLE")
            str("matchId", "daily-puzzle-${spec.isoDate}")
            str("status", if (isDone) "FINISHED" else "IN_PROGRESS")
            str(
                "endReason",
                when {
                    attempt != null && attempt.isValid -> "Scored ${attempt.score}/${spec.optimalScore} (${attempt.percentOfOptimal}%) • ${attempt.starsEarned}★"
                    active.revealed -> "Optimal: ${spec.optimalDisplayWords.joinToString(", ")} (${spec.optimalScore} pts)"
                    else -> null
                }
            )
            int("turnNumber", 1)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", false)
            int("remainingBagCount", 0)
            int("minBagSizeForSwap", 999)
            int("rackSize", spec.rack.size)
            int("fullRackBonus", spec.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Daily Puzzle • ${spec.isoDate}")
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(spec.board, ghostTiles = if (active.revealed) spec.optimalGhostTiles else emptyMap())
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "You")
                    str("kind", "HUMAN")
                    int("score", attempt?.score ?: 0)
                    int("rackCount", spec.rack.size)
                    bool("isActive", !isDone)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            writeRack(spec.rack)
            arr("history") {}
            obj("dailyPuzzle") {
                str("isoDate", spec.isoDate)
                str("theme", spec.theme.name)
                int("optimalScore", spec.optimalScore)
                int("oneStar", spec.oneStarThreshold)
                int("twoStar", spec.twoStarThreshold)
                int("threeStar", spec.threeStarThreshold)
                bool("revealed", active.revealed)
                if (active.revealed) {
                    arr("optimalWords") { for (w in spec.optimalDisplayWords) str(w) }
                }
                if (attempt != null) {
                    obj("attempt") {
                        bool("isValid", attempt.isValid)
                        int("score", attempt.score)
                        int("stars", attempt.starsEarned)
                        int("percentOfOptimal", attempt.percentOfOptimal)
                        arr("words") { for (w in attempt.displayWords) str(w) }
                        str("invalidReason", attempt.invalidReason)
                    }
                }
            }
        }
    }

    private fun serializeBoardClear(active: ActiveSession.DailyBoardClear): String {
        val s = active.session
        return WasmJson.obj {
            str("modeFamily", "DAILY_BOARD_CLEAR")
            str("modeKind", "DAILY_BOARD_CLEAR")
            str("matchId", "board-clear-${s.isoDate}")
            str("status", if (s.isSubmitted) "FINISHED" else "IN_PROGRESS")
            str("endReason", if (s.isSubmitted) "Cleared ${s.clearedPercent}% • Score ${s.totalScore} • ${s.starsEarned()}★" else null)
            int("turnNumber", s.movesUsed + 1)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", false)
            int("remainingBagCount", s.remainingTiles)
            int("minBagSizeForSwap", 999)
            int("rackSize", 0)
            int("fullRackBonus", 0)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Daily Board Clear • ${s.isoDate}")
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") {}
            writeBoard(s.board)
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "You")
                    str("kind", "HUMAN")
                    int("score", s.totalScore)
                    int("rackCount", s.remainingTiles)
                    bool("isActive", !s.isSubmitted)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            arr("rack") {}
            arr("history") {
                for ((idx, mv) in s.moveHistory.reversed().withIndex()) {
                    obj {
                        int("turnNumber", s.moveHistory.size - idx)
                        int("seatIndex", 0)
                        str("playerName", "Peel")
                        str("action", "PEEL")
                        int("scoreDelta", mv.scoreDelta)
                        arr("words") { obj { str("word", mv.removedText); int("score", mv.scoreDelta) } }
                    }
                }
            }
            obj("boardClear") {
                str("isoDate", s.isoDate)
                int("movesUsed", s.movesUsed)
                int("movesRemaining", s.movesRemaining)
                int("remainingTiles", s.remainingTiles)
                int("initialTileCount", s.initialTileCount)
                int("clearedPercent", s.clearedPercent)
                int("perfectClearBonus", s.perfectClearBonus)
                int("stars", s.starsEarned())
                bool("canUndo", !s.isSubmitted && s.moveHistory.isNotEmpty())
            }
        }
    }

    private fun serializeBridge(active: ActiveSession.DailyBridge): String {
        val s = active.session
        val st = s.matchState
        val symbols = LanguageRegistry.resolveTileDistribution(st.ruleset).nonBlankSymbols
        val lastCoords = (st.turnHistory.lastOrNull()?.action as? TurnAction.PlayWords)
            ?.placements?.map { it.coord }?.toSet().orEmpty()
        return WasmJson.obj {
            str("modeFamily", "DAILY_BRIDGE")
            str("modeKind", "DAILY_BRIDGE")
            str("matchId", "bridge-${s.isoDate}")
            str("status", if (s.isFinished) "FINISHED" else "IN_PROGRESS")
            str("endReason", if (s.isFinished) (if (s.isConnected) "Bridge Connected in ${s.playsMade} plays! (${s.starsEarned()}★)" else "Bridge Incomplete") else null)
            int("turnNumber", s.playsMade + 1)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", false)
            int("remainingBagCount", s.remainingPool.size)
            int("minBagSizeForSwap", if (s.swapsRemaining > 0) 1 else 999)
            int("rackSize", st.ruleset.rackSize)
            int("fullRackBonus", st.ruleset.fullRackBonus)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Daily Word Bridge • ${s.isoDate}")
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") { for (sym in symbols) str(sym) }
            writeBoard(st.board, lastCoords)
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "You")
                    str("kind", "HUMAN")
                    int("score", s.totalScore)
                    int("rackCount", s.rack.size)
                    bool("isActive", !s.isFinished)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            writeRack(s.rack)
            writeHistory(st.turnHistory, st.seats)
            obj("bridge") {
                str("isoDate", s.isoDate)
                str("northAnchorWord", s.northAnchorWord)
                str("southAnchorWord", s.southAnchorWord)
                int("playsMade", s.playsMade)
                int("swapsRemaining", s.swapsRemaining)
                bool("isConnected", s.isConnected)
                int("connectionBonus", s.connectionBonusAwarded)
                int("stars", s.starsEarned())
                arr("northCoords") { for (c in s.northAnchorCoords) obj { int("x", c.x); int("y", c.y) } }
                arr("southCoords") { for (c in s.southAnchorCoords) obj { int("x", c.x); int("y", c.y) } }
            }
        }
    }

    private fun serializeGridlock(active: ActiveSession.Gridlock): String {
        val s = active.session
        val eval = s.currentEvaluation
        val size = s.gridSize
        return WasmJson.obj {
            str("modeFamily", "GRIDLOCK")
            str("modeKind", "GRIDLOCK_${s.gridSizePreset.name}")
            str("matchId", "gridlock-${s.isoDate}-${size}")
            str("status", if (s.isSubmitted) "FINISHED" else "IN_PROGRESS")
            str("endReason", if (s.isSubmitted) "Score ${eval.totalScore} • ${eval.wordCount} words • ${s.starsForScore()}★" else null)
            int("turnNumber", s.shiftsUsed + 1)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", false)
            int("remainingBagCount", 0)
            int("minBagSizeForSwap", 999)
            int("rackSize", 0)
            int("fullRackBonus", 0)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Daily Gridlock ${size}×${size} • ${s.isoDate}")
            bool("wrapH", true)
            bool("wrapV", true)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") {}
            obj("board") {
                int("width", size)
                int("height", size)
                arr("startZone") {}
                arr("bonuses") {}
                arr("tiles") {
                    for (y in 0 until size) {
                        val row = s.currentGrid[y]
                        for (x in 0 until size) {
                            val cell = row[x]
                            obj {
                                int("x", x)
                                int("y", y)
                                int("tileId", cell.id)
                                str("symbol", cell.symbol)
                                int("points", cell.points)
                                bool("isBlank", false)
                                int("placedOnTurn", 0)
                                bool("isLastTurn", false)
                            }
                        }
                    }
                }
            }
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "You")
                    str("kind", "HUMAN")
                    int("score", eval.totalScore)
                    int("rackCount", 0)
                    bool("isActive", !s.isSubmitted)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            arr("rack") {}
            arr("history") {}
            obj("gridlock") {
                str("isoDate", s.isoDate)
                str("sizePreset", s.gridSizePreset.name)
                int("size", size)
                int("shiftsUsed", s.shiftsUsed)
                int("totalScore", eval.totalScore)
                int("wordScoreSum", eval.wordScoreSum)
                int("intersectionBonus", eval.intersectionBonus)
                int("wordCount", eval.wordCount)
                int("oneStar", s.oneStarThreshold)
                int("twoStar", s.twoStarThreshold)
                int("threeStar", s.threeStarThreshold)
                int("stars", s.starsForScore())
                bool("canUndo", !s.isSubmitted && s.moveHistory.isNotEmpty())
                arr("horizontalCells") { for (c in eval.horizontalWordCells) obj { int("x", c.x); int("y", c.y) } }
                arr("verticalCells") { for (c in eval.verticalWordCells) obj { int("x", c.x); int("y", c.y) } }
                arr("intersectionCells") { for (c in eval.intersectionCells) obj { int("x", c.x); int("y", c.y) } }
                arr("words") {
                    for (w in eval.words.sortedByDescending { it.totalScore }.take(25)) {
                        obj {
                            str("word", w.word)
                            str("axis", w.axis.name)
                            int("score", w.totalScore)
                            int("length", w.length)
                            int("startX", w.start.x)
                            int("startY", w.start.y)
                            arr("coords") {
                                for (c in w.coords()) obj { int("x", c.x); int("y", c.y) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun serializeRackPractice(active: ActiveSession.RackPractice): String {
        val ch = active.challenge
        val foundSet = active.foundWords.map { it.word }.toSet()
        return WasmJson.obj {
            str("modeFamily", "RACK_PRACTICE")
            str("modeKind", "RACK_PRACTICE_${active.subMode}")
            str("matchId", "practice-${active.languageCode}")
            str("status", "IN_PROGRESS")
            int("turnNumber", active.foundWords.size + 1)
            int("activeSeatIndex", 0)
            bool("activeIsAi", false)
            bool("simultaneousPlay", false)
            int("remainingBagCount", 0)
            int("minBagSizeForSwap", 999)
            int("rackSize", active.rackSize)
            int("fullRackBonus", 50)
            int("dictionaryWordCount", active.dictionaryWordCount())
            str("rulesetName", "Rack Practice & Word Trainer")
            bool("wrapH", false)
            bool("wrapV", false)
            bool("shiftyEnabled", false)
            str("languageCode", active.languageCode)
            arr("blankChoices") {}
            obj("board") {
                int("width", 0)
                int("height", 0)
                arr("startZone") {}
                arr("bonuses") {}
                arr("tiles") {}
            }
            arr("seats") {
                obj {
                    int("seatIndex", 0)
                    str("displayName", "Trainer")
                    str("kind", "HUMAN")
                    int("score", active.foundWords.sumOf { it.score })
                    int("rackCount", ch?.tiles?.size ?: 0)
                    bool("isActive", true)
                    bool("resigned", false)
                }
            }
            int("visibleRackSeat", 0)
            writeRack(ch?.tiles.orEmpty())
            arr("history") {}
            obj("rackPractice") {
                str("subMode", active.subMode)
                str("practiceMode", active.practiceMode.name)
                int("rackSize", active.rackSize)
                bool("includeBlank", active.includeBlank)
                bool("revealed", active.revealed)
                str("feedback", active.lastFeedback)
                if (ch != null) {
                    int("totalPossibleWords", ch.validWords.size)
                    int("bestScore", ch.bestScore)
                    bool("hasBingo", ch.hasBingo)
                    arr("foundWords") {
                        for (w in active.foundWords) {
                            obj {
                                str("word", w.word)
                                int("score", w.score)
                                bool("isBingo", w.isBingo)
                                bool("isPalindrome", w.isPalindrome)
                                str("reverseWord", w.reverseWord)
                            }
                        }
                    }
                    if (active.revealed) {
                        arr("allValidWords") {
                            for (w in ch.validWords.take(40)) {
                                obj {
                                    str("word", w.word)
                                    int("score", w.score)
                                    bool("isBingo", w.isBingo)
                                    bool("found", w.word in foundSet)
                                }
                            }
                        }
                    }
                }
                active.hookDrill?.let { hd ->
                    obj("hookDrill") {
                        str("baseWord", hd.baseWord)
                        str("direction", hd.direction.name)
                        bool("checked", active.hookChecked)
                        arr("candidates") { for (c in hd.candidateLetters) str(c) }
                        arr("guessed") { for (c in active.hookGuessed.sorted()) str(c) }
                        if (active.hookChecked) {
                            arr("validHooks") { for (c in hd.validHooks.sorted()) str(c) }
                        }
                    }
                }
                active.leaveQuiz?.let { lq ->
                    obj("leaveQuiz") {
                        int("chosenIndex", active.leaveChosenIndex)
                        int("bestIndex", if (active.leaveChosenIndex != null) lq.bestOptionIndex else null)
                        arr("rack") {
                            for (t in lq.rack) {
                                obj {
                                    int("id", t.id)
                                    str("symbol", t.symbol)
                                    int("points", t.points)
                                    bool("isBlank", t.isBlank)
                                }
                            }
                        }
                        arr("options") {
                            for ((idx, opt) in lq.options.withIndex()) {
                                obj {
                                    int("index", idx)
                                    str("word", opt.word)
                                    int("score", opt.score)
                                    arr("leave") { for (sym in opt.leaveSymbols) str(sym) }
                                    if (active.leaveChosenIndex != null) {
                                        str("leaveEquity", CorePlatform.formatOneDecimal(opt.leaveEquity))
                                        str("totalEquity", CorePlatform.formatOneDecimal(opt.totalEquity))
                                        str("reasonCode", opt.reasonCode.name)
                                    }
                                }
                            }
                        }
                    }
                }
                str("deckKind", active.deckKind.name)
                arr("deckWords") { for (w in active.deckWords.take(120)) str(w) }
            }
        }
    }
}
