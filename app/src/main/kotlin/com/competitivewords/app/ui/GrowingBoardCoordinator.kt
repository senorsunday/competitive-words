package com.competitivewords.app.ui

import com.competitivewords.app.data.GrowingBoardStatsSummary
import com.competitivewords.app.data.GrowingBoardStorage
import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.data.SavedGrowingBoardSummary
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import java.util.UUID

/**
 * Coordinates Growing Board sessions cleanly outside [AppViewModel], managing lexicon caching,
 * multi-slot save/resume, Hard Mode decay ticks, single-step undo, draft placement validation,
 * human/AI turn resolution, and saving finished runs to Match History for full replay & GIF export.
 * Strictly excludes tips and coaching.
 */
internal class GrowingBoardCoordinator(
    private val storage: LocalStorageRepository,
    private val lexiconRepo: LexiconPackRepository
) {
    private val slotStorage = GrowingBoardStorage(storage.storageRootDir())
    private var cachedLexicon: CompositeLexicon? = null
    private var cachedLangKey: String? = null

    data class StepOutcome(
        val session: GrowingBoardSession,
        val savedHistory: List<MatchHistoryEntry>? = null,
        val finishedEntry: MatchHistoryEntry? = null,
        val savedSlots: List<SavedGrowingBoardSummary> = emptyList(),
        val stats: GrowingBoardStatsSummary? = null,
        /** True when the local save of this step failed; the previous save is still on disk. */
        val saveFailed: Boolean = false,
        /** False when this step skipped the local save, so it says nothing about the last save's result. */
        val saveAttempted: Boolean = false
    )

    fun listSavedSlots(): List<SavedGrowingBoardSummary> = slotStorage.listSavedSummaries()

    fun resumeSavedSlot(slotKey: String): GrowingBoardSession? = slotStorage.loadSession(slotKey)

    fun deleteSavedSlot(slotKey: String): List<SavedGrowingBoardSummary> {
        slotStorage.deleteSlot(slotKey)
        return slotStorage.listSavedSummaries()
    }

    fun clearAllSavedSlots(): List<SavedGrowingBoardSummary> {
        slotStorage.clearAllSlots()
        // Whatever couldn't be deleted is still listed, so the UI doesn't claim it's gone.
        return slotStorage.listSavedSummaries()
    }

    data class PersistResult(val saved: Boolean, val savedSlots: List<SavedGrowingBoardSummary>)

    fun persistSession(session: GrowingBoardSession): PersistResult {
        val saved = slotStorage.saveSession(session)
        return PersistResult(saved, slotStorage.listSavedSummaries())
    }

    /**
     * Word lists the ruleset names that this device doesn't have. Play stays blocked while any are
     * missing, so the bundled-English fallback never judges a game saved with another pack.
     */
    fun missingLexiconPacks(ruleset: Ruleset): List<com.competitivewords.core.model.LexiconRef> =
        ruleset.lexiconRefs.filter { localLexiconId(it) == null }

    /**
     * The local ID for [ref]: its own ID if that pack is present with the saved content, else an installed
     * pack with the same content and language. A different list that happens to share the ID doesn't count.
     */
    private fun localLexiconId(ref: com.competitivewords.core.model.LexiconRef): String? =
        if (lexiconRepo.isLexiconAvailable(ref.id) &&
            lexiconRepo.installedPackMatches(ref.id, ref.sha256, ref.languageCode)
        ) {
            ref.id
        } else {
            lexiconRepo.installedIdForChecksum(ref.sha256, ref.languageCode)
        }

    private fun hasAllLexicons(ruleset: Ruleset): Boolean = missingLexiconPacks(ruleset).isEmpty()

    private fun ensureLexicon(ruleset: Ruleset): CompositeLexicon {
        val splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1
        // The split setting changes tokenization, so it is part of the cache key.
        val localIds = ruleset.lexiconRefs.map { localLexiconId(it) ?: it.id }
        val key = localIds.joinToString(",") + "|split=" + splitDigraphs
        val existing = cachedLexicon
        if (existing != null && cachedLangKey == key) return existing
        val loaded = lexiconRepo.buildCompositeLexicon(
            lexiconIds = localIds,
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = WordOverrideList(id = "default", name = "Default")
        )
        cachedLexicon = loaded
        cachedLangKey = key
        return loaded
    }

    fun startSession(
        mode: GrowingBoardMode,
        baseRuleset: Ruleset,
        localPlayerName: String,
        playerCount: Int,
        humanCount: Int,
        aiTier: Int,
        showAllRacks: Boolean,
        hardModeDecay: Boolean = false,
        decayStyle: GrowingBoardEngine.DecayStyle? = null
    ): StepOutcome {
        val lex = ensureLexicon(baseRuleset)
        val cleanName = localPlayerName.trim().ifEmpty { "You" }
        val seats = when (mode) {
            GrowingBoardMode.SOLO -> listOf(
                PlayerSeat(0, "gb-human-0", cleanName, PlayerKind.HUMAN)
            )
            GrowingBoardMode.COOPERATIVE -> {
                val total = playerCount.coerceIn(2, 4)
                (0 until total).map { idx ->
                    val name = if (idx == 0) cleanName else "Player ${idx + 1}"
                    PlayerSeat(idx, "gb-human-$idx", name, PlayerKind.HUMAN)
                }
            }
            GrowingBoardMode.COMPETITIVE -> {
                val total = playerCount.coerceIn(2, 4)
                val humans = humanCount.coerceIn(1, total)
                (0 until total).map { idx ->
                    if (idx < humans) {
                        val name = if (idx == 0) cleanName else "Player ${idx + 1}"
                        PlayerSeat(idx, "gb-human-$idx", name, PlayerKind.HUMAN)
                    } else {
                        val aiIndex = idx - humans + 1
                        PlayerSeat(
                            seatIndex = idx,
                            playerId = "gb-ai-$idx",
                            displayName = "Bot $aiIndex (L$aiTier)",
                            kind = PlayerKind.AI,
                            aiTier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL)
                        )
                    }
                }
            }
        }
        val session = GrowingBoardEngine.startSession(
            sessionId = "gb-${UUID.randomUUID().toString().take(8)}",
            mode = mode,
            baseRuleset = baseRuleset,
            seats = seats,
            showAllRacks = showAllRacks,
            hardModeDecay = hardModeDecay,
            lexicon = lex,
            decayStyle = decayStyle
        )
        val saved = slotStorage.saveSession(session)
        return StepOutcome(
            session = session,
            savedSlots = slotStorage.listSavedSummaries(),
            saveFailed = !saved,
            saveAttempted = true
        )
    }

    /** Starts a multiplayer Growing Board session using explicit [PlayerSeat] identities (Cloud, Web Host, P2P, SMS, UHF, Hard Same-Room). */
    fun startMultiplayerSession(
        mode: GrowingBoardMode,
        baseRuleset: Ruleset,
        seats: List<PlayerSeat>,
        showAllRacks: Boolean = false,
        hardModeDecay: Boolean = false,
        sessionId: String = "gb-${UUID.randomUUID().toString().take(8)}",
        decayStyle: GrowingBoardEngine.DecayStyle? = null
    ): StepOutcome {
        val lex = ensureLexicon(baseRuleset)
        val normalizedSeats = seats.take(4).mapIndexed { idx, s -> s.copy(seatIndex = idx) }
        val resolvedMode = when {
            normalizedSeats.size <= 1 -> GrowingBoardMode.SOLO
            mode == GrowingBoardMode.SOLO -> GrowingBoardMode.COMPETITIVE
            else -> mode
        }
        val session = GrowingBoardEngine.startSession(
            sessionId = sessionId,
            mode = resolvedMode,
            baseRuleset = baseRuleset,
            seats = normalizedSeats,
            showAllRacks = showAllRacks && resolvedMode == GrowingBoardMode.COOPERATIVE,
            hardModeDecay = hardModeDecay,
            lexicon = lex,
            decayStyle = decayStyle
        )
        return StepOutcome(session = session, savedSlots = slotStorage.listSavedSummaries())
    }

    data class DraftUpdate(
        val drafts: List<DraftPlacement>,
        val blankExchanges: List<BlankExchange>,
        val preview: MatchEngine.MovePreviewResult?
    )

    fun placeDraft(
        session: GrowingBoardSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange> = emptyList(),
        coord: Coord,
        tile: Tile,
        blankSymbol: String?,
        seatIndex: Int = session.activeSeatIndex
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord || it.tile.id == tile.id } +
            DraftPlacement(coord, tile, blankSymbol)
        val preview = evaluatePreview(session, next, currentBlankExchanges, seatIndex)
        return next to preview
    }

    fun removeDraftAt(
        session: GrowingBoardSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange> = emptyList(),
        coord: Coord,
        seatIndex: Int = session.activeSeatIndex
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord }
        val preview = evaluatePreview(session, next, currentBlankExchanges, seatIndex)
        return next to preview
    }

    /** Undoes only the most recently placed draft tile and returns the removed placement's Coord. */
    fun undoLastDraft(
        session: GrowingBoardSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange> = emptyList(),
        seatIndex: Int = session.activeSeatIndex
    ): Triple<List<DraftPlacement>, MatchEngine.MovePreviewResult?, Coord?> {
        if (currentDrafts.isEmpty()) return Triple(emptyList(), null, null)
        val removed = currentDrafts.last()
        val next = currentDrafts.dropLast(1)
        val preview = evaluatePreview(session, next, currentBlankExchanges, seatIndex)
        return Triple(next, preview, removed.coord)
    }

    /** Ticks Hard Mode decay by 1 second; drops any draft placements sitting on a newly decayed blocking square. */
    /** A computed decay tick, not saved yet: [save] says whether [persistComputedSession] should write it. */
    data class DecayTick(val session: GrowingBoardSession, val save: Boolean, val drafts: DraftUpdate)

    /**
     * Applies [elapsedSeconds] of Hard Mode decay. Nothing is saved here: the caller confirms [session]
     * is still the game on screen, then saves with [persistComputedSession], so a stale result can't
     * replace a newer game's save.
     */
    fun tickDecaySecond(
        session: GrowingBoardSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange> = emptyList(),
        persistLocally: Boolean = true,
        elapsedSeconds: Int = 1
    ): DecayTick? {
        if (!session.hardModeDecay || session.isFinished || !hasAllLexicons(session.ruleset)) return null
        val prevRingsLost = session.decayRingsLost
        val lex = ensureLexicon(session.ruleset)
        val next = GrowingBoardEngine.tickDecayTimer(session, lex, elapsedSeconds = elapsedSeconds.coerceAtLeast(1))
        val maskedBoard = GrowingBoardEngine.boardMaskedForSeat(next, next.activeSeatIndex)
        val didDecay = next.decayRingsLost > prevRingsLost
        val adjustedExchanges = when {
            next.isFinished -> emptyList()
            didDecay -> {
                val validEx = currentBlankExchanges.filter { ex ->
                    ex.boardCoord.x in 0 until maskedBoard.width &&
                        ex.boardCoord.y in 0 until maskedBoard.height &&
                        !maskedBoard.isBlocked(ex.boardCoord) &&
                        maskedBoard.tileAt(ex.boardCoord)?.tile?.isBlank == true
                }
                if (validEx.size == currentBlankExchanges.size) validEx else emptyList()
            }
            else -> currentBlankExchanges
        }
        val effectiveRackIds = if (adjustedExchanges.isEmpty()) {
            next.activeRack().map { it.id }.toSet()
        } else {
            MatchEngine.applyBlankExchanges(maskedBoard, next.activeRack(), adjustedExchanges)
                ?.second?.map { it.id }?.toSet()
                ?: next.activeRack().map { it.id }.toSet()
        }
        val adjustedDrafts = when {
            next.isFinished -> emptyList()
            didDecay -> currentDrafts.filterNot { d ->
                d.tile.id !in effectiveRackIds ||
                    d.coord.x !in 0 until maskedBoard.width ||
                    d.coord.y !in 0 until maskedBoard.height ||
                    maskedBoard.isBlocked(d.coord)
            }
            else -> currentDrafts
        }
        val preview = if (adjustedDrafts.isNotEmpty() && !next.isFinished) {
            evaluatePreview(next, adjustedDrafts, adjustedExchanges)
        } else {
            null
        }
        val activeSec = next.decaySecondsForSeat(next.activeSeatIndex)
        return DecayTick(
            session = next,
            save = persistLocally && (didDecay || elapsedSeconds > 1 || activeSec % 5 == 0),
            drafts = DraftUpdate(adjustedDrafts, adjustedExchanges, preview)
        )
    }

    fun submitHumanPlay(
        session: GrowingBoardSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList(),
        seatIndex: Int = session.activeSeatIndex,
        persistLocally: Boolean = true
    ): StepOutcome? {
        if (session.isFinished || drafts.isEmpty() || !hasAllLexicons(session.ruleset)) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        val result = GrowingBoardEngine.applyPlay(
            session = session,
            seatIndex = seatIndex,
            placements = placements,
            lexicon = lex,
            blankExchanges = blankExchanges
        ) ?: return null
        return finalizeIfNeeded(result.first, persistEveryTick = persistLocally)
    }

    fun submitHumanSwap(
        session: GrowingBoardSession,
        tileIds: List<Int>,
        seatIndex: Int = session.activeSeatIndex,
        persistLocally: Boolean = true
    ): StepOutcome? {
        if (session.isFinished || tileIds.isEmpty() || !hasAllLexicons(session.ruleset)) return null
        val lex = ensureLexicon(session.ruleset)
        val result = GrowingBoardEngine.applySwap(
            session = session,
            seatIndex = seatIndex,
            tileIds = tileIds,
            lexicon = lex
        ) ?: return null
        return finalizeIfNeeded(result.first, persistEveryTick = persistLocally)
    }

    /**
     * The active human seat can't swap and its word search ran out of time when the turn began.
     * Searches again with a long budget and moves the turn on only once that proves there is no play.
     * Returns null when the seat keeps the turn.
     */
    /**
     * Searches again for a play by a stuck active seat. Returns the session with the turn moved on, or
     * null if the seat keeps it. Nothing is saved: the caller saves with [persistComputedSession]
     * once it has confirmed [session] is still the game on screen.
     */
    fun recheckStuckSeat(session: GrowingBoardSession): GrowingBoardSession? {
        if (session.isFinished || !hasAllLexicons(session.ruleset)) return null
        val lex = ensureLexicon(session.ruleset)
        return GrowingBoardEngine.recheckActiveSeatWithoutMoves(session, lex)
    }

    fun persistComputedSession(next: GrowingBoardSession, persistLocally: Boolean = true): StepOutcome =
        finalizeIfNeeded(next, persistEveryTick = persistLocally)

    /** Plays the computer's turn without saving it; null when it isn't a computer's turn to play here. */
    fun computeAiTurn(session: GrowingBoardSession): GrowingBoardSession? {
        if (session.isFinished) return null
        val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
        if (activeSeat == null || activeSeat.kind != PlayerKind.AI || !hasAllLexicons(session.ruleset)) {
            return null
        }
        val lex = ensureLexicon(session.ruleset)
        return GrowingBoardEngine.applyAiTurn(
            session = session,
            seatIndex = session.activeSeatIndex,
            lexicon = lex,
            budgetMs = 650L
        )
    }

    fun stepAiTurn(session: GrowingBoardSession): StepOutcome {
        val next = computeAiTurn(session)
            ?: return StepOutcome(session, savedSlots = slotStorage.listSavedSummaries())
        return finalizeIfNeeded(next)
    }

    fun buildHistoryEntryForSlot(
        session: GrowingBoardSession,
        @Suppress("UNUSED_PARAMETER") slotKey: Int = GrowingBoardEngine.SHARED_SLOT_KEY
    ): MatchHistoryEntry {
        val slot = session.sharedSlot()
        val modeTag = when (session.mode) {
            GrowingBoardMode.SOLO -> "Solo"
            GrowingBoardMode.COOPERATIVE -> "Co-op"
            GrowingBoardMode.COMPETITIVE -> "Competitive"
        }
        val hardTag = if (session.hardModeDecay) " · Hard Decay" else ""
        val namesBySeat = session.seats.associate { it.seatIndex to it.displayName }
        val scoresBySeat = session.scores
        val playRecords = slot.turnHistory.filter { it.action is TurnAction.PlayWords }
        val bestWord = playRecords.flatMap { it.formedWords }.maxByOrNull { it.score }
        val summaries = slot.turnHistory.map { rec ->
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
        val lastResign = slot.turnHistory.lastOrNull { it.action is TurnAction.Resign }
        val endReasonText = when {
            lastResign != null -> {
                val actor = session.seats.getOrNull(lastResign.seatIndex)?.displayName ?: "Player ${lastResign.seatIndex + 1}"
                "$actor resigned"
            }
            session.lastDecayEvent?.collapsed == true -> "Board collapsed from decay (${session.voidedTilesCount} tiles lost)"
            session.hardModeDecay && session.decayRingsLost > 0 -> "No legal moves (${session.decayRingsLost} rings decayed, ${session.voidedTilesCount} tiles lost)"
            else -> "No legal moves remaining"
        }
        return MatchHistoryEntry(
            matchId = session.sessionId,
            rulesetName = "Growing Board ($modeTag$hardTag)",
            boardSizeLabel = "${slot.board.width}×${slot.board.height}",
            topologyLabel = slot.board.topology.label,
            completedEpochMs = System.currentTimeMillis(),
            playerNamesBySeat = namesBySeat,
            playerIdsBySeat = session.seats.associate { it.seatIndex to it.playerId },
            finalScores = scoresBySeat,
            highestWord = bestWord?.word ?: "—",
            highestWordScore = bestWord?.score ?: 0,
            totalTurns = slot.turnHistory.size,
            endReason = endReasonText,
            finalBoard = slot.board,
            turnSummaries = summaries,
            playTurnRecords = playRecords,
            nonPlayTurnRecords = slot.turnHistory.filter { it.action !is TurnAction.PlayWords },
            rackSize = session.ruleset.rackSize,
            fullRackBonus = session.ruleset.fullRackBonus,
            usedHints = false
        )
    }

    fun finishSession(
        session: GrowingBoardSession,
        resigningSeatIndex: Int? = null,
        persistLocally: Boolean = true
    ): StepOutcome {
        if (session.isFinished) {
            return StepOutcome(session = session, savedSlots = slotStorage.listSavedSummaries())
        }
        val slot = session.sharedSlot()
        val updatedHistory = if (resigningSeatIndex != null) {
            val resignerId = session.seats.getOrNull(resigningSeatIndex)?.playerId ?: "seat-$resigningSeatIndex"
            slot.turnHistory + TurnRecord(
                turnNumber = session.turnNumber,
                seatIndex = resigningSeatIndex,
                playerId = resignerId,
                action = TurnAction.Resign,
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = System.currentTimeMillis()
            )
        } else {
            slot.turnHistory
        }
        val finishedSlot = slot.copy(turnHistory = updatedHistory, isFinished = true)
        val finishedSession = session.copy(
            slots = session.slots + (GrowingBoardEngine.SHARED_SLOT_KEY to finishedSlot),
            isFinished = true
        )
        return finalizeIfNeeded(finishedSession, persistEveryTick = persistLocally)
    }

    private fun finalizeIfNeeded(session: GrowingBoardSession, persistEveryTick: Boolean = true): StepOutcome {
        if (!session.isFinished) {
            val saved = !persistEveryTick || slotStorage.saveSession(session)
            return StepOutcome(
                session = session,
                savedSlots = slotStorage.listSavedSummaries(),
                saveFailed = !saved,
                saveAttempted = persistEveryTick
            )
        }
        val entry = buildHistoryEntryForSlot(session)
        // Save the replay first: if that write fails, the resume slot is still there.
        val updatedHistory = storage.saveMatchHistoryEntry(entry)
        // A slot holds one game per mode. When a game against others ends, a different one may be saved there.
        val savedGame = slotStorage.loadSession(session.slotKey)
        val slotHoldsAnotherGame = savedGame != null && savedGame.sessionId != session.sessionId
        if (!slotHoldsAnotherGame && !slotStorage.deleteSlot(session.slotKey)) {
            android.util.Log.w("GrowingBoardCoordinator", "Finished game's resume slot ${session.slotKey} could not be deleted")
        }
        val slot = session.sharedSlot()
        val finalScore = when (session.mode) {
            GrowingBoardMode.COOPERATIVE -> session.teamScore()
            else -> session.scores.values.maxOrNull() ?: 0
        }
        val peakSize = maxOf(session.peakBoardSize, slot.board.width)
        val highestStage = (session.playerStages.values.maxOrNull() ?: slot.stageIndex) + 1
        val updatedStats = storage.recordGrowingBoardProgress(
            modeName = session.mode.name,
            hardModeDecay = session.hardModeDecay,
            peakBoardSize = peakSize,
            highestStage = highestStage,
            score = finalScore,
            incrementGamesPlayed = true
        )
        return StepOutcome(
            session = session,
            savedHistory = updatedHistory,
            finishedEntry = entry,
            savedSlots = slotStorage.listSavedSummaries(),
            stats = updatedStats
        )
    }

    fun evaluatePreview(
        session: GrowingBoardSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList(),
        seatIndex: Int = session.activeSeatIndex
    ): MatchEngine.MovePreviewResult? {
        if (drafts.isEmpty() || !hasAllLexicons(session.ruleset)) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        return GrowingBoardEngine.previewPlay(
            session = session,
            seatIndex = seatIndex,
            placements = placements,
            lexicon = lex,
            blankExchanges = blankExchanges,
            maskMysteryBonuses = true
        )
    }
}
