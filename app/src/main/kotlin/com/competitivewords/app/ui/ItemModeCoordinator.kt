package com.competitivewords.app.ui

import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
import com.competitivewords.core.engine.ItemModeEngine.ItemTarget
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import java.util.UUID

/**
 * Coordinates **Item Mode** sessions outside [AppViewModel]:
 * manages lexicon caching, item activation, real-time Blitz Frenzy ticks, AI turns,
 * gameplay-based item unlock persistence, and Match History saving for Replay & GIF export.
 */
internal class ItemModeCoordinator(
    private val storage: LocalStorageRepository,
    private val lexiconRepo: LexiconPackRepository
) {
    private var cachedLexicon: CompositeLexicon? = null
    private var cachedLangKey: String? = null

    data class StepOutcome(
        val session: ItemModeSession,
        val updatedProgress: ItemUnlockProgress? = null,
        val newlyUnlocked: List<ItemType> = emptyList(),
        val savedHistory: List<MatchHistoryEntry>? = null,
        val finishedEntry: MatchHistoryEntry? = null
    )

    data class FrenzyDraftUpdate(
        val drafts: List<DraftPlacement>,
        val blankExchanges: List<BlankExchange>,
        val preview: MatchEngine.MovePreviewResult?,
        val frenzyJustEnded: Boolean = false
    )

    private fun ensureLexicon(ruleset: Ruleset): CompositeLexicon {
        val key = ruleset.lexiconRefs.joinToString(",") { it.id }
        val existing = cachedLexicon
        if (existing != null && cachedLangKey == key) return existing
        val loaded = lexiconRepo.buildCompositeLexicon(
            lexiconIds = ruleset.lexiconRefs.map { it.id },
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = ruleset.wordOverrides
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

    fun evaluatePreview(
        session: ItemModeSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList()
    ): MatchEngine.MovePreviewResult? {
        if (drafts.isEmpty() || session.isFinished) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        return ItemModeEngine.previewPlay(
            session = session,
            seatIndex = session.humanSeatIndex(),
            placements = placements,
            lexicon = lex,
            blankExchanges = blankExchanges
        )
    }

    fun placeDraft(
        session: ItemModeSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>,
        coord: Coord,
        tile: Tile,
        blankSymbol: String?
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord || it.tile.id == tile.id } +
            DraftPlacement(coord, tile, blankSymbol)
        return next to evaluatePreview(session, next, currentBlankExchanges)
    }

    fun removeDraftAt(
        session: ItemModeSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>,
        coord: Coord
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord }
        return next to evaluatePreview(session, next, currentBlankExchanges)
    }

    fun submitHumanPlay(
        session: ItemModeSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList(),
        currentProgress: ItemUnlockProgress
    ): StepOutcome? {
        if (session.isFinished || drafts.isEmpty()) return null
        val lex = ensureLexicon(session.ruleset)
        val humanSeat = session.humanSeatIndex()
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
        val bestWordScoreObserved = lastRecord?.scoreDelta ?: scoreDelta
        val longestWordLengthObserved = lastRecord?.formedWords?.maxOfOrNull { it.word.length } ?: 0
        val itemDropsClaimedDelta = (session.itemDropCoords.size - next.itemDropCoords.size).coerceAtLeast(0)
        val stackedTilesPlayedDelta = (next.stackedCoords.size - session.stackedCoords.size).coerceAtLeast(0)
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
            wordsDelta = 1,
            pointsDelta = scoreDelta,
            itemsUsedDelta = 0,
            bestWordScoreObserved = bestWordScoreObserved,
            longestWordLengthObserved = longestWordLengthObserved,
            itemDropsClaimedDelta = itemDropsClaimedDelta,
            stackedTilesPlayedDelta = stackedTilesPlayedDelta
        )
    }

    fun submitHumanSwap(
        session: ItemModeSession,
        tileIds: List<Int>
    ): StepOutcome? {
        if (session.isFinished || tileIds.isEmpty()) return null
        val next = ItemModeEngine.applySwap(session, session.humanSeatIndex(), tileIds) ?: return null
        return StepOutcome(session = next)
    }

    fun freeExchangeBannedTiles(session: ItemModeSession): StepOutcome? {
        if (session.isFinished) return null
        val next = ItemModeEngine.freeExchangeBannedTiles(session, session.humanSeatIndex()) ?: return null
        return StepOutcome(session = next)
    }

    fun applyPass(session: ItemModeSession, currentProgress: ItemUnlockProgress): StepOutcome? {
        if (session.isFinished) return null
        val next = ItemModeEngine.applyPass(session, session.humanSeatIndex()) ?: return null
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
            wordsDelta = 0,
            pointsDelta = 0,
            itemsUsedDelta = 0
        )
    }

    fun useItem(
        session: ItemModeSession,
        instanceId: Int,
        target: ItemTarget,
        currentProgress: ItemUnlockProgress
    ): StepOutcome? {
        if (session.isFinished) return null
        val humanSeat = session.humanSeatIndex()
        val usedType = session.heldItems(humanSeat).firstOrNull { it.instanceId == instanceId }?.type
        val next = ItemModeEngine.useItem(
            session = session,
            seatIndex = humanSeat,
            itemInstanceId = instanceId,
            target = target
        ) ?: return null
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
            wordsDelta = 0,
            pointsDelta = 0,
            itemsUsedDelta = 1,
            usedItemType = usedType
        )
    }

    fun runAiTurn(
        session: ItemModeSession,
        currentProgress: ItemUnlockProgress
    ): StepOutcome {
        if (session.isFinished || session.isFrenzyActive) return StepOutcome(session)
        val active = session.activeSeat()
        if (active.kind != PlayerKind.AI) return StepOutcome(session)
        val lex = ensureLexicon(session.ruleset)
        val next = ItemModeEngine.applyAiTurn(session, active.seatIndex, lex)
        return recordActivityAndFinalize(
            session = next,
            currentProgress = currentProgress,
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
        currentProgress: ItemUnlockProgress
    ): Pair<StepOutcome, FrenzyDraftUpdate> {
        if (!session.isFrenzyActive) {
            return StepOutcome(session) to FrenzyDraftUpdate(currentDrafts, currentBlankExchanges, null)
        }
        val lex = ensureLexicon(session.ruleset)
        val tickRes = ItemModeEngine.tickFrenzy(session, deltaMs, lex)
        val next = tickRes.session
        if (next.isFinished) {
            val outcome = recordActivityAndFinalize(next, currentProgress, 0, 0, 0)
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
            val humanSeat = next.humanSeatIndex()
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
            evaluatePreview(next, keptDrafts, keptExchanges)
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

    fun finishSession(session: ItemModeSession, currentProgress: ItemUnlockProgress): StepOutcome {
        val finished = ItemModeEngine.finishSession(session, "Match ended by player")
        return recordActivityAndFinalize(finished, currentProgress, 0, 0, 0)
    }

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
            rackSize = session.ruleset.rackSize,
            fullRackBonus = session.ruleset.fullRackBonus,
            usedHints = false
        )
    }

    private fun recordActivityAndFinalize(
        session: ItemModeSession,
        currentProgress: ItemUnlockProgress,
        wordsDelta: Int,
        pointsDelta: Int,
        itemsUsedDelta: Int,
        bestWordScoreObserved: Int = 0,
        longestWordLengthObserved: Int = 0,
        itemDropsClaimedDelta: Int = 0,
        stackedTilesPlayedDelta: Int = 0,
        usedItemType: ItemType? = null
    ): StepOutcome {
        val matchesPlayedDelta = if (session.isFinished) 1 else 0
        val humanSeat = session.humanSeatIndex()
        val humanScore = session.scores[humanSeat] ?: 0
        val topScore = session.scores.values.maxOrNull() ?: 0
        val humanWon = session.isFinished && humanScore >= topScore && humanScore > 0
        val matchesWonDelta = if (humanWon) 1 else 0

        val hasDelta = wordsDelta > 0 || pointsDelta > 0 || itemsUsedDelta > 0 || matchesPlayedDelta > 0 ||
            bestWordScoreObserved > 0 || longestWordLengthObserved > 0 ||
            itemDropsClaimedDelta > 0 || stackedTilesPlayedDelta > 0 || usedItemType != null
        var updatedProgress: ItemUnlockProgress? = null
        var newlyUnlocked: List<ItemType> = emptyList()
        var finalSession = session

        if (hasDelta) {
            val (nextProg, unlocked) = currentProgress.withRecordedActivity(
                matchesPlayedDelta = matchesPlayedDelta,
                matchesWonDelta = matchesWonDelta,
                pointsDelta = pointsDelta,
                wordsDelta = wordsDelta,
                itemsUsedDelta = itemsUsedDelta,
                bestWordScoreObserved = bestWordScoreObserved,
                longestWordLengthObserved = longestWordLengthObserved,
                itemDropsClaimedDelta = itemDropsClaimedDelta,
                stackedTilesPlayedDelta = stackedTilesPlayedDelta,
                usedItemType = usedItemType
            )
            storage.saveItemUnlockProgress(nextProg)
            updatedProgress = nextProg
            newlyUnlocked = unlocked
            finalSession = session.copy(
                availablePool = if (unlocked.isNotEmpty()) nextProg.unlockedItems() else session.availablePool,
                playerItemUsageCounts = nextProg.itemUsageCounts
            )
        }

        if (!finalSession.isFinished) {
            return StepOutcome(
                session = finalSession,
                updatedProgress = updatedProgress,
                newlyUnlocked = newlyUnlocked
            )
        }
        val entry = buildHistoryEntry(finalSession)
        val updatedHistory = storage.saveMatchHistoryEntry(entry)
        return StepOutcome(
            session = finalSession,
            updatedProgress = updatedProgress,
            newlyUnlocked = newlyUnlocked,
            savedHistory = updatedHistory,
            finishedEntry = entry
        )
    }
}
