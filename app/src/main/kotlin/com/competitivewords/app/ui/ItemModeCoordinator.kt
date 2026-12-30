package com.competitivewords.app.ui

import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.core.engine.AchievementProgress
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
import com.competitivewords.core.engine.ItemModeEngine.ItemTarget
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockFeatDetector
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayUnlockObservation
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import java.util.UUID

/**
 * Coordinates **Item Mode** sessions outside [AppViewModel]:
 * manages lexicon caching, item activation, real-time Blitz Frenzy ticks, AI turns,
 * gameplay-based item unlock & achievement persistence, and Match History saving for Replay & GIF export.
 */
internal class ItemModeCoordinator(
    private val storage: LocalStorageRepository,
    private val lexiconRepo: LexiconPackRepository
) {
    /** Achievement updates whose write failed, by update key, retried in order before the next one. */
    private val pendingAchievementUpdates = LinkedHashMap<String, () -> Unit>()

    /**
     * Held while queued achievement updates are retried and while local data is cleared, so a retry
     * already running finishes before the clear, and none starts after it with pre-clear progress.
     */
    private val achievementRetryLock = Any()

    private fun retryPendingAchievementUpdates() = synchronized(achievementRetryLock) {
        val pending = synchronized(pendingAchievementUpdates) { pendingAchievementUpdates.entries.map { it.key to it.value } }
        for ((key, retry) in pending) {
            if (runCatching { retry() }.isFailure) return@synchronized
            synchronized(pendingAchievementUpdates) { pendingAchievementUpdates.remove(key) }
        }
    }

    /**
     * Drops queued achievement updates and runs [clear] (the local-data wipe) with no retry running, so
     * cleared progress can't come back. Updates queued afterwards come from new plays and stay valid.
     */
    fun <T> clearingPendingAchievementUpdates(clear: () -> T): T = synchronized(achievementRetryLock) {
        synchronized(pendingAchievementUpdates) { pendingAchievementUpdates.clear() }
        clear()
    }

    private var cachedLexicon: CompositeLexicon? = null
    private var cachedLangKey: String? = null

    data class StepOutcome(
        val session: ItemModeSession,
        val updatedProgress: ItemUnlockProgress? = null,
        val newlyUnlocked: List<ItemType> = emptyList(),
        val updatedAchievements: List<AchievementProgress>? = null,
        val newlyUnlockedAchievements: List<AchievementProgress> = emptyList(),
        val savedHistory: List<MatchHistoryEntry>? = null,
        val finishedEntry: MatchHistoryEntry? = null,
        /**
         * Set when the finished match could not be written to history. The game result still
         * stands; the caller retries [retryHistorySave] with this entry (the write is idempotent).
         */
        val unsavedHistoryEntry: MatchHistoryEntry? = null,
        /** True when some progress could not be written this step; the in-memory result is kept. */
        val persistenceFailed: Boolean = false
    )

    data class FrenzyDraftUpdate(
        val drafts: List<DraftPlacement>,
        val blankExchanges: List<BlankExchange>,
        val preview: MatchEngine.MovePreviewResult?,
        val frenzyJustEnded: Boolean = false
    )

    private fun ensureLexicon(ruleset: Ruleset): CompositeLexicon {
        val splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1
        // The split setting changes tokenization, so it is part of the cache key.
        val key = ruleset.lexiconRefs.joinToString(",") { it.id } + "|split=" + splitDigraphs
        val existing = cachedLexicon
        if (existing != null && cachedLangKey == key) return existing
        val loaded = lexiconRepo.buildCompositeLexicon(
            lexiconIds = ruleset.lexiconRefs.map { it.id },
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = WordOverrideList(id = "default", name = "Default")
        )
        cachedLexicon = loaded
        cachedLangKey = key
        return loaded
    }

    fun startSession(
        baseRuleset: Ruleset,
        humanName: String,
        botCount: Int,
        aiTier: Int,
        boardSize: Int,
        progress: ItemUnlockProgress
    ): StepOutcome {
        ensureLexicon(baseRuleset)
        val session = ItemModeEngine.startSession(
            sessionId = "item-${UUID.randomUUID().toString().take(8)}",
            baseRuleset = baseRuleset,
            humanName = humanName,
            botCount = botCount,
            aiTier = aiTier,
            boardSize = boardSize,
            unlockedPool = progress.unlockedItems(),
            playerItemUsageCounts = progress.itemUsageCounts
        )
        return StepOutcome(session = session)
    }

    fun startMultiplayerSession(
        baseRuleset: Ruleset,
        seats: List<PlayerSeat>,
        progress: ItemUnlockProgress,
        sessionId: String = "item-${UUID.randomUUID().toString().take(8)}"
    ): StepOutcome {
        ensureLexicon(baseRuleset)
        val session = ItemModeEngine.startMultiplayerSession(
            sessionId = sessionId,
            baseRuleset = baseRuleset,
            seats = seats,
            unlockedPool = progress.unlockedItems(),
            playerItemUsageCounts = progress.itemUsageCounts
        )
        return StepOutcome(session = session)
    }

    fun evaluatePreview(
        session: ItemModeSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList(),
        seatIndex: Int = session.humanSeatIndex()
    ): MatchEngine.MovePreviewResult? {
        if (drafts.isEmpty() || session.isFinished) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        return ItemModeEngine.previewPlay(
            session = session,
            seatIndex = seatIndex,
            placements = placements,
            lexicon = lex,
            blankExchanges = blankExchanges,
            maskMysteryBonuses = true
        )
    }

    fun placeDraft(
        session: ItemModeSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>,
        coord: Coord,
        tile: Tile,
        blankSymbol: String?,
        seatIndex: Int = session.humanSeatIndex()
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord || it.tile.id == tile.id } +
            DraftPlacement(coord, tile, blankSymbol)
        return next to evaluatePreview(session, next, currentBlankExchanges, seatIndex)
    }

    fun removeDraftAt(
        session: ItemModeSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>,
        coord: Coord,
        seatIndex: Int = session.humanSeatIndex()
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord }
        return next to evaluatePreview(session, next, currentBlankExchanges, seatIndex)
    }

    fun submitHumanPlay(
        session: ItemModeSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList(),
        currentProgress: ItemUnlockProgress,
        localPlayerId: String = "",
        seatIndex: Int = session.humanSeatIndex(),
        progressSeat: Int = seatIndex,
        creditActor: Boolean = true
    ): StepOutcome? {
        if (session.isFinished || drafts.isEmpty()) return null
        val lex = ensureLexicon(session.ruleset)
        val humanSeat = seatIndex
        val prevScore = session.scores[humanSeat] ?: 0
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        val next = ItemModeEngine.applyPlay(
            session = session,
            seatIndex = humanSeat,
            placements = placements,
            lexicon = lex,
            blankExchanges = blankExchanges
        ) ?: return null
        val scoreDelta = ((next.scores[humanSeat] ?: prevScore) - prevScore).coerceAtLeast(0)
        val lastRecord = next.turnHistory.lastOrNull()
        val placedCoords = placements.map { it.coord }.toSet()
        val featObservation = ItemUnlockFeatDetector.inspectPlay(
            boardAfterPlay = next.board,
            turnRecord = lastRecord,
            placedCoords = placedCoords,
            fallbackScoreDelta = scoreDelta,
            isWord = { lex.isValidWord(it) }
        )
        val isFullRackBingo = next.ruleset.fullRackBonus > 0 && placements.size >= next.ruleset.rackSize
        val itemDropsClaimedDelta = (session.itemDropCoords.size - next.itemDropCoords.size).coerceAtLeast(0)
        val stackedTilesPlayedDelta = (next.stackedCoords.size - session.stackedCoords.size).coerceAtLeast(0)
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
            localPlayerId = localPlayerId,
            progressSeat = progressSeat,
            creditActor = creditActor,
            wordsDelta = maxOf(1, featObservation.wordsFormedInTurn),
            pointsDelta = scoreDelta,
            itemsUsedDelta = 0,
            bestWordScoreObserved = featObservation.bestWordScore,
            longestWordLengthObserved = featObservation.longestWordLength,
            itemDropsClaimedDelta = itemDropsClaimedDelta,
            stackedTilesPlayedDelta = stackedTilesPlayedDelta,
            fullRackBingosDelta = if (isFullRackBingo) 1 else 0,
            playObservation = featObservation
        )
    }

    fun submitHumanSwap(
        session: ItemModeSession,
        tileIds: List<Int>,
        seatIndex: Int = session.humanSeatIndex()
    ): StepOutcome? {
        if (session.isFinished || tileIds.isEmpty()) return null
        val next = ItemModeEngine.applySwap(session, seatIndex, tileIds) ?: return null
        return StepOutcome(session = next)
    }

    fun freeExchangeBannedTiles(
        session: ItemModeSession,
        seatIndex: Int = session.humanSeatIndex()
    ): StepOutcome? {
        if (session.isFinished) return null
        val next = ItemModeEngine.freeExchangeBannedTiles(session, seatIndex) ?: return null
        return StepOutcome(session = next)
    }

    fun applyPass(
        session: ItemModeSession,
        currentProgress: ItemUnlockProgress,
        localPlayerId: String = "",
        seatIndex: Int = session.humanSeatIndex(),
        progressSeat: Int = seatIndex
    ): StepOutcome? {
        if (session.isFinished) return null
        val next = ItemModeEngine.applyPass(session, seatIndex) ?: return null
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
            localPlayerId = localPlayerId,
            progressSeat = progressSeat,
            wordsDelta = 0,
            pointsDelta = 0,
            itemsUsedDelta = 0
        )
    }

    fun useItem(
        session: ItemModeSession,
        instanceId: Int,
        target: ItemTarget,
        currentProgress: ItemUnlockProgress,
        localPlayerId: String = "",
        seatIndex: Int = session.humanSeatIndex(),
        progressSeat: Int = seatIndex,
        creditActor: Boolean = true
    ): StepOutcome? {
        if (session.isFinished) return null
        val usedType = session.heldItems(seatIndex).firstOrNull { it.instanceId == instanceId }?.type
        val next = ItemModeEngine.useItem(
            session = session,
            seatIndex = seatIndex,
            itemInstanceId = instanceId,
            target = target
        ) ?: return null
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
            localPlayerId = localPlayerId,
            progressSeat = progressSeat,
            creditActor = creditActor,
            wordsDelta = 0,
            pointsDelta = 0,
            itemsUsedDelta = 1,
            usedItemType = usedType
        )
    }

    fun runAiTurn(
        session: ItemModeSession,
        currentProgress: ItemUnlockProgress,
        localPlayerId: String = "",
        /** The local player's seat: an AI turn that ends the match is scored for them, not the AI. */
        progressSeat: Int = session.humanSeatIndex()
    ): StepOutcome {
        if (session.isFinished || session.isFrenzyActive) return StepOutcome(session)
        val active = session.activeSeat()
        if (active.kind != PlayerKind.AI) return StepOutcome(session)
        val lex = ensureLexicon(session.ruleset)
        val next = ItemModeEngine.applyAiTurn(session, active.seatIndex, lex)
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
            localPlayerId = localPlayerId,
            progressSeat = progressSeat,
            wordsDelta = 0,
            pointsDelta = 0,
            itemsUsedDelta = 0
        )
    }

    fun tickFrenzy(
        session: ItemModeSession,
        deltaMs: Long,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>,
        currentProgress: ItemUnlockProgress,
        localPlayerId: String = "",
        /** The seat whose rack the local drafts come from. Both reconciliation and preview use it. */
        viewingSeat: Int = session.humanSeatIndex(),
        progressSeat: Int = viewingSeat
    ): Pair<StepOutcome, FrenzyDraftUpdate> {
        if (!session.isFrenzyActive) {
            return StepOutcome(session) to FrenzyDraftUpdate(currentDrafts, currentBlankExchanges, null)
        }
        val lex = ensureLexicon(session.ruleset)
        val tickRes = ItemModeEngine.tickFrenzy(session, deltaMs, lex)
        val next = tickRes.session
        if (next.isFinished) {
            val outcome = recordActivityAndFinalize(
                session = next,
                currentProgress = currentProgress,
                localPlayerId = localPlayerId,
                progressSeat = progressSeat,
                wordsDelta = 0,
                pointsDelta = 0,
                itemsUsedDelta = 0
            )
            return outcome to FrenzyDraftUpdate(emptyList(), emptyList(), null, tickRes.frenzyJustEnded)
        }

        val boardChanged = tickRes.newlyOccupiedCoords.isNotEmpty()
        var keptExchanges = currentBlankExchanges
        var keptDrafts = currentDrafts
        if (boardChanged) {
            val validEx = keptExchanges.filter { ex ->
                ex.boardCoord.x in 0 until next.board.width &&
                    ex.boardCoord.y in 0 until next.board.height &&
                    next.board.tileAt(ex.boardCoord)?.tile?.isBlank == true
            }
            if (validEx.size != keptExchanges.size) keptExchanges = emptyList()
            val humanSeat = viewingSeat
            val humanRack = next.racks[humanSeat].orEmpty()
            val effectiveRackIds = if (keptExchanges.isEmpty()) {
                humanRack.map { it.id }.toSet()
            } else {
                MatchEngine.applyBlankExchanges(next.board, humanRack, keptExchanges)
                    ?.second?.map { it.id }?.toSet()
                    ?: humanRack.map { it.id }.toSet()
            }
            val overwriteAllowed = next.overwriteArmedSeat == humanSeat
            var usedStack = false
            keptDrafts = keptDrafts.filter { d ->
                val inBounds = d.coord.x in 0 until next.board.width && d.coord.y in 0 until next.board.height
                val tileValid = d.tile.id in effectiveRackIds
                if (!inBounds || !tileValid || next.board.isBlocked(d.coord)) return@filter false
                val occ = next.board.tileAt(d.coord) != null
                if (!occ) {
                    true
                } else if (overwriteAllowed && !usedStack && d.coord !in next.stackedCoords && d.coord !in next.cagedCoords) {
                    usedStack = true
                    true
                } else {
                    false
                }
            }
        }

        val preview = if (keptDrafts.isNotEmpty()) {
            evaluatePreview(next, keptDrafts, keptExchanges, seatIndex = viewingSeat)
        } else {
            null
        }
        return StepOutcome(session = next) to FrenzyDraftUpdate(
            drafts = keptDrafts,
            blankExchanges = keptExchanges,
            preview = preview,
            frenzyJustEnded = tickRes.frenzyJustEnded
        )
    }

    fun finishSession(
        session: ItemModeSession,
        currentProgress: ItemUnlockProgress,
        localPlayerId: String = "",
        progressSeat: Int = session.humanSeatIndex()
    ): StepOutcome {
        val finished = ItemModeEngine.finishSession(session, ENDED_BY_PLAYER)
        return recordActivityAndFinalize(
            session = finished,
            currentProgress = currentProgress,
            localPlayerId = localPlayerId,
            progressSeat = progressSeat,
            wordsDelta = 0,
            pointsDelta = 0,
            itemsUsedDelta = 0,
            endedEarlyByPlayer = true
        )
    }

    /** Records a game whose last move was made on another device: its history entry and the match result. */
    fun recordRemotelyFinishedSession(
        session: ItemModeSession,
        currentProgress: ItemUnlockProgress,
        localPlayerId: String,
        progressSeat: Int
    ): StepOutcome = recordActivityAndFinalize(
        session = session,
        currentProgress = currentProgress,
        localPlayerId = localPlayerId,
        progressSeat = progressSeat,
        wordsDelta = 0,
        pointsDelta = 0,
        itemsUsedDelta = 0,
        endedEarlyByPlayer = session.endReason == ENDED_BY_PLAYER
    )

    fun buildHistoryEntry(session: ItemModeSession): MatchHistoryEntry {
        val namesBySeat = session.seats.associate { it.seatIndex to it.displayName }
        val playRecords = session.turnHistory.filter { it.action is TurnAction.PlayWords }
        val bestWord = playRecords.flatMap { it.formedWords }.maxByOrNull { it.score }
        val summaries = session.turnHistory.map { rec ->
            val actor = session.seats.getOrNull(rec.seatIndex)?.displayName ?: "Player ${rec.seatIndex + 1}"
            when (val a = rec.action) {
                is TurnAction.PlayWords -> {
                    val words = rec.formedWords.joinToString(" + ") { it.displayLabel() }
                    "#${rec.turnNumber} $actor: $words (+${rec.scoreDelta})"
                }
                is TurnAction.TileSwap -> "#${rec.turnNumber} $actor: Swapped ${a.tileIds.size}"
                is TurnAction.Pass -> "#${rec.turnNumber} $actor: Pass"
                is TurnAction.Resign -> "#${rec.turnNumber} $actor: Resigned"
            }
        }
        return MatchHistoryEntry(
            matchId = session.sessionId,
            rulesetName = "Item Mode",
            boardSizeLabel = "${session.board.width}×${session.board.height}",
            topologyLabel = session.board.topology.label,
            completedEpochMs = System.currentTimeMillis(),
            playerNamesBySeat = namesBySeat,
            playerIdsBySeat = session.seats.associate { it.seatIndex to it.playerId },
            finalScores = session.scores,
            highestWord = bestWord?.word ?: "—",
            highestWordScore = bestWord?.score ?: 0,
            totalTurns = session.turnHistory.size,
            endReason = session.endReason ?: "Match finished",
            finalBoard = session.board,
            turnSummaries = summaries,
            playTurnRecords = playRecords,
            nonPlayTurnRecords = session.turnHistory.filter { it.action !is TurnAction.PlayWords },
            rackSize = session.ruleset.rackSize,
            fullRackBonus = session.ruleset.fullRackBonus,
            usedHints = false
        )
    }

    /**
     * Records unlock and achievement progress for the player who owns this device's progress, at
     * [progressSeat]. The match result is judged for that seat, whoever acted last. When the turn
     * was taken by someone else on this device's session (a browser guest of the web host),
     * [creditActor] is false and only the match result counts.
     */
    private fun recordActivityAndFinalize(
        session: ItemModeSession,
        currentProgress: ItemUnlockProgress,
        localPlayerId: String = "",
        progressSeat: Int,
        creditActor: Boolean = true,
        wordsDelta: Int,
        pointsDelta: Int,
        itemsUsedDelta: Int,
        bestWordScoreObserved: Int = 0,
        longestWordLengthObserved: Int = 0,
        itemDropsClaimedDelta: Int = 0,
        stackedTilesPlayedDelta: Int = 0,
        fullRackBingosDelta: Int = 0,
        playObservation: PlayUnlockObservation? = null,
        usedItemType: ItemType? = null,
        endedEarlyByPlayer: Boolean = false
    ): StepOutcome {
        if (!creditActor) {
            return recordActivityAndFinalize(
                session = session,
                currentProgress = currentProgress,
                localPlayerId = localPlayerId,
                progressSeat = progressSeat,
                wordsDelta = 0,
                pointsDelta = 0,
                itemsUsedDelta = 0,
                endedEarlyByPlayer = endedEarlyByPlayer
            )
        }
        // Prevent 1-word quit-farming of match/win unlock milestones while crediting genuine games.
        val meetsEarlyFinishThreshold = !endedEarlyByPlayer ||
            (session.turnHistory.size >= MIN_TURNS_FOR_EARLY_MATCH_CREDIT &&
                session.totalWordsPlayedByHuman >= MIN_HUMAN_WORDS_FOR_EARLY_MATCH_CREDIT)
        val matchesPlayedDelta = if (session.isFinished && meetsEarlyFinishThreshold) 1 else 0
        val humanSeat = progressSeat
        val humanScore = session.scores[humanSeat] ?: 0
        val bestOpponentScore = session.scores.filterKeys { it != humanSeat }.values.maxOrNull() ?: 0
        val humanWon = session.isFinished &&
            meetsEarlyFinishThreshold &&
            humanScore > 0 &&
            if (endedEarlyByPlayer) humanScore > bestOpponentScore else humanScore >= bestOpponentScore
        val matchesWonDelta = if (humanWon) 1 else 0
        val highestAiTierBeaten = if (humanWon) {
            session.seats
                .filter { it.seatIndex != humanSeat && it.kind == PlayerKind.AI }
                .mapNotNull { it.aiTier }
                .maxOrNull() ?: 0
        } else {
            0
        }

        val hasDelta = wordsDelta > 0 || pointsDelta > 0 || itemsUsedDelta > 0 || matchesPlayedDelta > 0 ||
            bestWordScoreObserved > 0 || longestWordLengthObserved > 0 ||
            itemDropsClaimedDelta > 0 || stackedTilesPlayedDelta > 0 ||
            fullRackBingosDelta > 0 || playObservation != null || usedItemType != null
        var updatedProgress: ItemUnlockProgress? = null
        var newlyUnlocked: List<ItemType> = emptyList()
        var updatedAchievements: List<AchievementProgress>? = null
        var newlyUnlockedAchievements: List<AchievementProgress> = emptyList()
        var finalSession = session
        var persistenceFailed = false

        if (hasDelta) {
            val (baseNextProg, directUnlocked) = currentProgress.withRecordedActivity(
                matchesPlayedDelta = matchesPlayedDelta,
                matchesWonDelta = matchesWonDelta,
                pointsDelta = pointsDelta,
                wordsDelta = wordsDelta,
                itemsUsedDelta = itemsUsedDelta,
                bestWordScoreObserved = bestWordScoreObserved,
                longestWordLengthObserved = longestWordLengthObserved,
                itemDropsClaimedDelta = itemDropsClaimedDelta,
                stackedTilesPlayedDelta = stackedTilesPlayedDelta,
                wordsFormedInTurnObserved = playObservation?.wordsFormedInTurn ?: 0,
                palindromesPlayedDelta = playObservation?.palindromesPlayed ?: 0,
                grid2x2Delta = if (playObservation?.grid2x2Formed == true) 1 else 0,
                grid3x3Delta = if (playObservation?.grid3x3Formed == true) 1 else 0,
                doubleLetterWordsDelta = if (playObservation?.doubleLetterWordPlayed == true) 1 else 0,
                highValueTileWordsDelta = if (playObservation?.highValueTilePlayed == true) 1 else 0,
                blankTileWordsDelta = if (playObservation?.blankTilePlayed == true) 1 else 0,
                edgeTilesDelta = if (playObservation?.edgeTilePlayed == true) 1 else 0,
                cornerTilesDelta = if (playObservation?.cornerTilePlayed == true) 1 else 0,
                playedWordsUpper = playObservation?.playedWordsUpper ?: emptySet(),
                usedItemType = usedItemType
            )
            var nextProg = baseNextProg
            var allNewlyUnlocked = directUnlocked

            if (localPlayerId.isNotBlank()) {
                // Each turn's achievement update carries a key, so a failed one is kept and retried on later
                // turns; the key stops a write that did commit (but reported failure) from counting twice.
                retryPendingAchievementUpdates()
                // Unique per update; its retries reuse it.
                val updateKey = "item:${session.sessionId}:${UUID.randomUUID()}"
                val achEval = runCatching { storage.recordItemModeActivityForAchievements(
                    updateKey = updateKey,
                    localPlayerId = localPlayerId,
                    observation = playObservation,
                    wordsPlayedDelta = wordsDelta,
                    pointsDelta = pointsDelta,
                    fullRackBingosDelta = fullRackBingosDelta,
                    itemDropsClaimedDelta = itemDropsClaimedDelta,
                    stackedTilesPlayedDelta = stackedTilesPlayedDelta,
                    matchesPlayedDelta = matchesPlayedDelta,
                    matchesWonDelta = matchesWonDelta,
                    highestAiTierBeaten = highestAiTierBeaten
                ) }.onFailure {
                    persistenceFailed = true
                    val retry = {
                        storage.recordItemModeActivityForAchievements(
                            updateKey = updateKey,
                            localPlayerId = localPlayerId,
                            observation = playObservation,
                            wordsPlayedDelta = wordsDelta,
                            pointsDelta = pointsDelta,
                            fullRackBingosDelta = fullRackBingosDelta,
                            itemDropsClaimedDelta = itemDropsClaimedDelta,
                            stackedTilesPlayedDelta = stackedTilesPlayedDelta,
                            matchesPlayedDelta = matchesPlayedDelta,
                            matchesWonDelta = matchesWonDelta,
                            highestAiTierBeaten = highestAiTierBeaten
                        )
                        Unit
                    }
                    synchronized(pendingAchievementUpdates) {
                        pendingAchievementUpdates[updateKey] = retry
                        while (pendingAchievementUpdates.size > MAX_PENDING_ACHIEVEMENT_UPDATES) {
                            pendingAchievementUpdates.remove(pendingAchievementUpdates.keys.first())
                        }
                    }
                }.getOrNull()
                if (achEval != null) {
                    updatedAchievements = achEval.items
                    newlyUnlockedAchievements = achEval.newlyUnlocked
                    val (syncedProg, achUnlockedItems) = nextProg.withSyncedAchievements(achEval.updatedUnlockMap.keys)
                    nextProg = syncedProg
                    if (achUnlockedItems.isNotEmpty()) {
                        allNewlyUnlocked = (allNewlyUnlocked + achUnlockedItems).distinct()
                    }
                }
            }

            // Progress is cumulative: if this write fails, the returned progress is written by the next save.
            runCatching { storage.saveItemUnlockProgress(nextProg) }.onFailure { persistenceFailed = true }
            updatedProgress = nextProg
            newlyUnlocked = allNewlyUnlocked
            finalSession = session.copy(
                availablePool = if (allNewlyUnlocked.isNotEmpty()) nextProg.unlockedItems() else session.availablePool,
                playerItemUsageCounts = nextProg.itemUsageCounts
            )
        }

        if (!finalSession.isFinished) {
            return StepOutcome(
                session = finalSession,
                updatedProgress = updatedProgress,
                newlyUnlocked = newlyUnlocked,
                updatedAchievements = updatedAchievements,
                newlyUnlockedAchievements = newlyUnlockedAchievements,
                persistenceFailed = persistenceFailed
            )
        }
        val entry = buildHistoryEntry(finalSession)
        // The accepted move stands even if history can't be written now; the caller retries it.
        val updatedHistory = runCatching { storage.saveMatchHistoryEntry(entry) }.getOrNull()
        return StepOutcome(
            session = finalSession,
            updatedProgress = updatedProgress,
            newlyUnlocked = newlyUnlocked,
            updatedAchievements = updatedAchievements,
            newlyUnlockedAchievements = newlyUnlockedAchievements,
            savedHistory = updatedHistory,
            finishedEntry = entry,
            unsavedHistoryEntry = if (updatedHistory == null) entry else null,
            persistenceFailed = persistenceFailed || updatedHistory == null
        )
    }

    /** Writes a finished match the coordinator could not save earlier. Safe to repeat. */
    fun retryHistorySave(entry: MatchHistoryEntry): List<MatchHistoryEntry>? =
        runCatching { storage.saveMatchHistoryEntry(entry) }.getOrNull()

    companion object {
        const val MIN_TURNS_FOR_EARLY_MATCH_CREDIT: Int = 6
        const val MIN_HUMAN_WORDS_FOR_EARLY_MATCH_CREDIT: Int = 3
        private const val ENDED_BY_PLAYER = "Match ended by player"
        private const val MAX_PENDING_ACHIEVEMENT_UPDATES = 32
    }
}
