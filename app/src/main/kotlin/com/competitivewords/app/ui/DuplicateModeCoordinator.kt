package com.competitivewords.app.ui

import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.model.TurnAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Focused coordinator extracted from [AppViewModel] (Issue #44) owning Duplicate Mode
 * lexicon caching, draft previews, round resolution, and persistent Duplicate stats (Issue #39).
 */
class DuplicateModeCoordinator(
    private val storage: LocalStorageRepository,
    private val lexiconRepo: LexiconPackRepository
) {
    private var lexicon: CompositeLexicon? = null

    data class StartResult(
        val session: DuplicateMatchEngine.DuplicateSession,
        val lexiconToWarm: CompositeLexicon
    )

    data class RoundResult(
        val nextSession: DuplicateMatchEngine.DuplicateSession,
        val outcome: DuplicateMatchEngine.RoundOutcome,
        val updatedStats: DuplicateMatchEngine.DuplicateStatsSummary?
    )

    fun startSession(ruleset: Ruleset, aiTier: Int): StartResult {
        val lex = lexiconRepo.buildCompositeLexicon(
            lexiconIds = ruleset.lexiconRefs.map { it.id },
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = com.competitivewords.core.model.WordOverrideList(id = "default", name = "Default")
        )
        lexicon = lex
        val session = DuplicateMatchEngine.startSession(
            sessionId = "dup-${UUID.randomUUID().toString().take(8)}",
            ruleset = ruleset,
            aiTier = aiTier
        )
        return StartResult(session = session, lexiconToWarm = lex)
    }

    fun startSessionFromBoard(
        ruleset: Ruleset,
        initialBoard: com.competitivewords.core.model.Board,
        aiTier: Int,
        initialTurnHistory: List<com.competitivewords.core.model.TurnRecord> = emptyList(),
        startingRoundNumber: Int = 1
    ): StartResult? {
        val lex = lexiconRepo.buildCompositeLexicon(
            lexiconIds = ruleset.lexiconRefs.map { it.id },
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = ruleset.wordOverrides
        )
        val session = DuplicateMatchEngine.startSessionFromBoard(
            sessionId = "dup-branch-${UUID.randomUUID().toString().take(8)}",
            ruleset = ruleset,
            initialBoard = initialBoard,
            aiTier = aiTier,
            initialTurnHistory = initialTurnHistory,
            startingRoundNumber = startingRoundNumber
        ) ?: return null
        lexicon = lex
        return StartResult(session = session, lexiconToWarm = lex)
    }

    fun placeDraft(
        session: DuplicateMatchEngine.DuplicateSession,
        currentDrafts: List<DraftPlacement>,
        coord: Coord,
        tile: Tile,
        assignedBlankSymbol: String?
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?>? {
        val lex = lexicon ?: return null
        if (session.board.tileAt(coord) != null || session.board.isBlocked(coord)) return null
        val nextDrafts = currentDrafts
            .filterNot { it.coord == coord || it.tile.id == tile.id } +
            DraftPlacement(coord, tile, assignedBlankSymbol)
        val preview = DuplicateMatchEngine.previewHumanPlay(
            session = session,
            placements = nextDrafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) },
            lexicon = lex
        )
        return nextDrafts to preview
    }

    fun removeDraftAt(
        session: DuplicateMatchEngine.DuplicateSession,
        currentDrafts: List<DraftPlacement>,
        coord: Coord
    ): Pair<List<DraftPlacement>, MatchEngine.MovePreviewResult?>? {
        val lex = lexicon ?: return null
        val nextDrafts = currentDrafts.filterNot { it.coord == coord }
        val preview = if (nextDrafts.isEmpty()) {
            null
        } else {
            DuplicateMatchEngine.previewHumanPlay(
                session = session,
                placements = nextDrafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) },
                lexicon = lex
            )
        }
        return nextDrafts to preview
    }

    suspend fun resolveRound(
        session: DuplicateMatchEngine.DuplicateSession,
        drafts: List<DraftPlacement>,
        isPass: Boolean
    ): RoundResult? {
        val lex = lexicon ?: return null
        val action: TurnAction = if (isPass) {
            TurnAction.Pass
        } else {
            TurnAction.PlayWords(
                drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
            )
        }
        val (nextSession, outcome) = withContext(Dispatchers.Default) {
            DuplicateMatchEngine.resolveRound(session, action, lex)
        }
        val stats = if (nextSession.isFinished && !session.isFinished && !nextSession.isSandboxBranch) {
            // The round is already resolved; a failed stats write must not lose it.
            runCatching { storage.recordDuplicateFinished(nextSession) }
                .onFailure { android.util.Log.w("DuplicateMode", "Could not save Duplicate stats", it) }
                .getOrNull()
        } else {
            null
        }
        return RoundResult(nextSession, outcome, stats)
    }
}
