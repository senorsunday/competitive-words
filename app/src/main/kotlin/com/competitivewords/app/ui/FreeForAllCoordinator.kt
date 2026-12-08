package com.competitivewords.app.ui

import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import java.util.UUID

/**
 * Coordinates real-time **Free-for-All (No Turns)** sessions outside [AppViewModel]:
 * manages lexicon caching, real-time bot ticks, draft-vs-bot collision recovery, Steal the Blank,
 * optional Growing Board coordinate shifts, and Match History saving for full Replay & GIF export.
 */
internal class FreeForAllCoordinator(
    private val storage: LocalStorageRepository,
    private val lexiconRepo: LexiconPackRepository
) {
    private var cachedLexicon: CompositeLexicon? = null
    private var cachedLangKey: String? = null

    data class StepOutcome(
        val session: FreeForAllSession,
        val savedHistory: List<MatchHistoryEntry>? = null,
        val finishedEntry: MatchHistoryEntry? = null
    )

    data class TickDraftUpdate(
        val drafts: List<DraftPlacement>,
        val blankExchanges: List<BlankExchange>,
        val preview: MatchEngine.MovePreviewResult?,
        val collidedDraftCount: Int = 0,
        val botsCommittedPlay: List<Int> = emptyList(),
        val botsForcedToReconsider: List<Int> = emptyList(),
        val boardExpandedByOneRing: Boolean = false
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
        growingBoard: Boolean,
        boardSizeOverride: Int? = null
    ): StepOutcome {
        ensureLexicon(baseRuleset)
        val session = FreeForAllEngine.startSession(
            sessionId = "ffa-${UUID.randomUUID().toString().take(8)}",
            baseRuleset = baseRuleset,
            humanName = humanName,
            botCount = botCount,
            aiTier = aiTier,
            growingBoard = growingBoard,
            boardSizeOverride = boardSizeOverride
        )
        return StepOutcome(session = session)
    }

    fun evaluatePreview(
        session: FreeForAllSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList()
    ): MatchEngine.MovePreviewResult? {
        if (drafts.isEmpty() || session.isFinished) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        return FreeForAllEngine.previewHumanPlay(session, placements, lex, blankExchanges)
    }

    fun placeDraft(
        session: FreeForAllSession,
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
        session: FreeForAllSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>,
        coord: Coord
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord }
        return next to evaluatePreview(session, next, currentBlankExchanges)
    }

    fun undoLastDraft(
        session: FreeForAllSession,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>
    ): Triple<List<DraftPlacement>, MatchEngine.MovePreviewResult?, Coord?> {
        if (currentDrafts.isEmpty()) return Triple(emptyList(), null, null)
        val removed = currentDrafts.last()
        val next = currentDrafts.dropLast(1)
        return Triple(next, evaluatePreview(session, next, currentBlankExchanges), removed.coord)
    }

    fun submitHumanPlay(
        session: FreeForAllSession,
        drafts: List<DraftPlacement>,
        blankExchanges: List<BlankExchange> = emptyList()
    ): StepOutcome? {
        if (session.isFinished || drafts.isEmpty()) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        val result = FreeForAllEngine.applyHumanPlay(
            session = session,
            placements = placements,
            lexicon = lex,
            blankExchanges = blankExchanges
        ) ?: return null
        return finalizeIfNeeded(result.session)
    }

    fun submitHumanSwap(
        session: FreeForAllSession,
        tileIds: List<Int>
    ): StepOutcome? {
        if (session.isFinished || tileIds.isEmpty()) return null
        val next = FreeForAllEngine.applyHumanSwap(session, tileIds) ?: return null
        return StepOutcome(session = next)
    }

    fun tickRealTime(
        session: FreeForAllSession,
        deltaMs: Long,
        currentDrafts: List<DraftPlacement>,
        currentBlankExchanges: List<BlankExchange>
    ): Pair<StepOutcome, TickDraftUpdate> {
        if (session.isFinished) {
            return StepOutcome(session) to TickDraftUpdate(currentDrafts, currentBlankExchanges, null)
        }
        val lex = ensureLexicon(session.ruleset)
        val tickRes = FreeForAllEngine.tick(session, deltaMs, lex)
        val next = tickRes.session
        if (next.isFinished) {
            return finalizeIfNeeded(next) to TickDraftUpdate(
                drafts = emptyList(),
                blankExchanges = emptyList(),
                preview = null,
                botsCommittedPlay = tickRes.botsCommittedPlay,
                botsForcedToReconsider = tickRes.botsForcedToReconsider,
                boardExpandedByOneRing = tickRes.boardExpandedByOneRing
            )
        }

        // Shift human draft coordinates by (+1, +1) if Growing Board expanded by 1 ring during this tick
        var shiftedExchanges = if (tickRes.boardExpandedByOneRing) {
            currentBlankExchanges.map { it.copy(boardCoord = Coord(it.boardCoord.x + 1, it.boardCoord.y + 1)) }
        } else {
            currentBlankExchanges
        }
        var shiftedDrafts = if (tickRes.boardExpandedByOneRing) {
            currentDrafts.map { it.copy(coord = Coord(it.coord.x + 1, it.coord.y + 1)) }
        } else {
            currentDrafts
        }

        val boardChanged = tickRes.newlyOccupiedCoords.isNotEmpty() || tickRes.boardExpandedByOneRing
        var collided = 0
        if (boardChanged) {
            val validEx = shiftedExchanges.filter { ex ->
                ex.boardCoord.x in 0 until next.board.width &&
                    ex.boardCoord.y in 0 until next.board.height &&
                    next.board.tileAt(ex.boardCoord)?.tile?.isBlank == true
            }
            if (validEx.size != shiftedExchanges.size) {
                shiftedExchanges = emptyList()
            }
            val effectiveRackIds = if (shiftedExchanges.isEmpty()) {
                next.humanRack().map { it.id }.toSet()
            } else {
                MatchEngine.applyBlankExchanges(next.board, next.humanRack(), shiftedExchanges)
                    ?.second?.map { it.id }?.toSet()
                    ?: next.humanRack().map { it.id }.toSet()
            }
            val keptDrafts = shiftedDrafts.filter { d ->
                d.tile.id in effectiveRackIds &&
                    d.coord.x in 0 until next.board.width &&
                    d.coord.y in 0 until next.board.height &&
                    next.board.tileAt(d.coord) == null &&
                    !next.board.isBlocked(d.coord)
            }
            collided = (shiftedDrafts.size - keptDrafts.size).coerceAtLeast(0)
            shiftedDrafts = keptDrafts
        }

        val preview = if (shiftedDrafts.isNotEmpty() && boardChanged) {
            evaluatePreview(next, shiftedDrafts, shiftedExchanges)
        } else if (shiftedDrafts.isNotEmpty()) {
            evaluatePreview(next, shiftedDrafts, shiftedExchanges)
        } else {
            null
        }
        val outcome = finalizeIfNeeded(next)
        return outcome to TickDraftUpdate(
            drafts = shiftedDrafts,
            blankExchanges = shiftedExchanges,
            preview = preview,
            collidedDraftCount = collided,
            botsCommittedPlay = tickRes.botsCommittedPlay,
            botsForcedToReconsider = tickRes.botsForcedToReconsider,
            boardExpandedByOneRing = tickRes.boardExpandedByOneRing
        )
    }

    fun finishSession(session: FreeForAllSession): StepOutcome {
        val finished = FreeForAllEngine.finishSession(session, "Match ended by player")
        return finalizeIfNeeded(finished)
    }

    fun buildHistoryEntry(session: FreeForAllSession): MatchHistoryEntry {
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
        val variantTag = if (session.growingBoard) "Free-for-All · Growing" else "Free-for-All"
        return MatchHistoryEntry(
            matchId = session.sessionId,
            rulesetName = variantTag,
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

    private fun finalizeIfNeeded(session: FreeForAllSession): StepOutcome {
        if (!session.isFinished) return StepOutcome(session)
        val entry = buildHistoryEntry(session)
        val updatedHistory = storage.saveMatchHistoryEntry(entry)
        return StepOutcome(
            session = session,
            savedHistory = updatedHistory,
            finishedEntry = entry
        )
    }
}
