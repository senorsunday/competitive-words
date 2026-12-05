package com.competitivewords.app.ui

import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import java.util.UUID

/**
 * Coordinates Growing Board sessions cleanly outside [AppViewModel], managing lexicon caching,
 * draft placement validation, human/AI turn resolution, and saving finished runs to Match History
 * so they can be replayed and exported. Strictly excludes tips and coaching.
 */
internal class GrowingBoardCoordinator(
    private val storage: LocalStorageRepository,
    private val lexiconRepo: LexiconPackRepository
) {
    private var cachedLexicon: CompositeLexicon? = null
    private var cachedLangKey: String? = null

    data class StepOutcome(
        val session: GrowingBoardSession,
        val savedHistory: List<MatchHistoryEntry>? = null,
        val finishedEntry: MatchHistoryEntry? = null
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
        mode: GrowingBoardMode,
        baseRuleset: Ruleset,
        localPlayerName: String,
        playerCount: Int,
        humanCount: Int,
        aiTier: Int,
        showAllRacks: Boolean
    ): GrowingBoardSession {
        val lex = ensureLexicon(baseRuleset)
        val cleanName = localPlayerName.trim().ifEmpty { "You" }
        val seats = when (mode) {
            GrowingBoardMode.SOLO -> listOf(
                PlayerSeat(0, "gb-human-0", cleanName, PlayerKind.HUMAN)
            )
            GrowingBoardMode.COOPERATIVE, GrowingBoardMode.COMPETITIVE -> {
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
        return GrowingBoardEngine.startSession(
            sessionId = "gb-${UUID.randomUUID().toString().take(8)}",
            mode = mode,
            baseRuleset = baseRuleset,
            seats = seats,
            showAllRacks = showAllRacks,
            lexicon = lex
        )
    }

    fun placeDraft(
        session: GrowingBoardSession,
        currentDrafts: List<DraftPlacement>,
        coord: Coord,
        tile: Tile,
        blankSymbol: String?
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord || it.tile.id == tile.id } +
            DraftPlacement(coord, tile, blankSymbol)
        val preview = evaluatePreview(session, next)
        return next to preview
    }

    fun removeDraftAt(
        session: GrowingBoardSession,
        currentDrafts: List<DraftPlacement>,
        coord: Coord
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?> {
        val next = currentDrafts.filterNot { it.coord == coord }
        val preview = evaluatePreview(session, next)
        return next to preview
    }

    fun submitHumanPlay(
        session: GrowingBoardSession,
        drafts: List<DraftPlacement>
    ): StepOutcome? {
        if (session.isFinished || drafts.isEmpty()) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        val result = GrowingBoardEngine.applyPlay(
            session = session,
            seatIndex = session.activeSeatIndex,
            placements = placements,
            lexicon = lex
        ) ?: return null
        return finalizeIfNeeded(result.first)
    }

    fun submitHumanSwap(
        session: GrowingBoardSession,
        tileIds: List<Int>
    ): StepOutcome? {
        if (session.isFinished || tileIds.isEmpty()) return null
        val lex = ensureLexicon(session.ruleset)
        val result = GrowingBoardEngine.applySwap(
            session = session,
            seatIndex = session.activeSeatIndex,
            tileIds = tileIds,
            lexicon = lex
        ) ?: return null
        return finalizeIfNeeded(result.first)
    }

    fun stepAiTurn(session: GrowingBoardSession): StepOutcome {
        if (session.isFinished) return StepOutcome(session)
        val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
        if (activeSeat == null || activeSeat.kind != PlayerKind.AI) {
            return StepOutcome(session)
        }
        val lex = ensureLexicon(session.ruleset)
        val next = GrowingBoardEngine.applyAiTurn(
            session = session,
            seatIndex = session.activeSeatIndex,
            lexicon = lex,
            budgetMs = 650L
        )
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
        return MatchHistoryEntry(
            matchId = session.sessionId,
            rulesetName = "Growing Board ($modeTag)",
            boardSizeLabel = "${slot.board.width}×${slot.board.height}",
            topologyLabel = slot.board.topology.label,
            completedEpochMs = System.currentTimeMillis(),
            playerNamesBySeat = namesBySeat,
            playerIdsBySeat = session.seats.associate { it.seatIndex to it.playerId },
            finalScores = scoresBySeat,
            highestWord = bestWord?.word ?: "—",
            highestWordScore = bestWord?.score ?: 0,
            totalTurns = slot.turnHistory.size,
            endReason = "No legal moves remaining",
            finalBoard = slot.board,
            turnSummaries = summaries,
            playTurnRecords = playRecords,
            rackSize = session.ruleset.rackSize,
            fullRackBonus = session.ruleset.fullRackBonus,
            usedHints = false
        )
    }

    private fun finalizeIfNeeded(session: GrowingBoardSession): StepOutcome {
        if (!session.isFinished) return StepOutcome(session)
        val entry = buildHistoryEntryForSlot(session)
        val updatedHistory = storage.saveMatchHistoryEntry(entry)
        return StepOutcome(session = session, savedHistory = updatedHistory, finishedEntry = entry)
    }

    private fun evaluatePreview(
        session: GrowingBoardSession,
        drafts: List<DraftPlacement>
    ): MatchEngine.MovePreviewResult? {
        if (drafts.isEmpty()) return null
        val lex = ensureLexicon(session.ruleset)
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        return GrowingBoardEngine.previewPlay(session, session.activeSeatIndex, placements, lex)
    }
}
