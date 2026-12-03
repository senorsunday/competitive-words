package com.competitivewords.core.engine

import com.competitivewords.core.model.*

/**
 * Per-letter contribution inside a single formed word's score breakdown.
 */
data class LetterScorePart(
    val coord: Coord,
    val symbol: String,
    val basePoints: Int,
    val letterMultiplier: Int,
    val effectivePoints: Int,
    val isBlank: Boolean,
    val isNewlyPlaced: Boolean,
    val wordMultiplierOnSquare: Int
)

/**
 * Complete audit of how one word was scored on a specific turn, including
 * who played it, letter-by-letter multipliers, word multipliers, and any full-rack bonus.
 */
data class WordScoreBreakdown(
    val turnNumber: Int,
    val seatIndex: Int,
    val playerName: String,
    val word: String,
    val axis: Axis,
    val isClosedLoop: Boolean,
    val letterParts: List<LetterScorePart>,
    val letterSum: Int,
    val wordMultiplier: Int,
    val wordMultipliersApplied: List<Int>,
    val totalWordScore: Int,
    val turnFullRackBonus: Int,
    val turnTotalScore: Int,
    val bidirectionalBonus: BidirectionalWordBonus = BidirectionalWordBonus.NONE,
    val reverseWord: String? = null,
    val rawWord: String = word,
    val isReversed: Boolean = false
) {
    /**
     * Plain-English equation explaining how this word's score was calculated,
     * e.g. "H(4) + A(1) + V(4×2L=8) + E(1) + S(1) = 15 × 2W = 30 pts".
     */
    fun formulaText(): String {
        val lettersExpr = letterParts.joinToString(" + ") { part ->
            when {
                part.isBlank -> "${part.symbol}(0, blank)"
                part.letterMultiplier > 1 ->
                    "${part.symbol}(${part.basePoints}×${part.letterMultiplier}L=${part.effectivePoints})"
                else -> "${part.symbol}(${part.basePoints})"
            }
        }
        val multTokens = buildList {
            for (m in wordMultipliersApplied) add("${m}W")
            when (bidirectionalBonus) {
                BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE -> add("×2 ↔")
                BidirectionalWordBonus.PALINDROME_TRIPLE -> add("×3 ↔")
                BidirectionalWordBonus.NONE -> Unit
            }
        }
        return if (multTokens.isNotEmpty()) {
            val multExpr = multTokens.joinToString(" × ")
            "$lettersExpr = $letterSum × $multExpr = $totalWordScore pts"
        } else {
            "$lettersExpr = $totalWordScore pts"
        }
    }
}

/**
 * Full inspection snapshot for a committed (played) tile tapped on the board.
 */
data class PlayedTileInspection(
    val coord: Coord,
    val symbol: String,
    val points: Int,
    val isBlank: Boolean,
    val placedOnTurn: Int,
    val placedBySeatIndex: Int?,
    val placedByName: String,
    val words: List<WordScoreBreakdown>
)

/**
 * Deterministic score breakdown reconstructor for played tiles.
 * Works on both live [MatchState] instances and archived board + turn history snapshots.
 */
object TileInspector {

    fun inspectPlayedTile(state: MatchState, coord: Coord): PlayedTileInspection? {
        val namesBySeat = state.seats.associate { it.seatIndex to it.displayName }
        return inspectPlayedTile(
            board = state.board,
            turnHistory = state.turnHistory,
            playerNamesBySeat = namesBySeat,
            rackSize = state.ruleset.rackSize,
            fullRackBonus = state.ruleset.fullRackBonus,
            coord = coord
        )
    }

    /**
     * Computes itemized per-word score breakdowns for an uncommitted draft move so players
     * can tap the floating score pill before playing to inspect every letter, bonus square,
     * bidirectional/palindrome multiplier, and full-rack bonus.
     */
    fun buildDraftBreakdowns(
        state: MatchState,
        draftPlacements: Map<Coord, Tile>,
        preview: MatchEngine.MovePreviewResult.Valid,
        blankExchanges: List<BlankExchange> = emptyList()
    ): List<WordScoreBreakdown> {
        val baseBoard = if (blankExchanges.isNotEmpty()) {
            val activeRack = state.racks[state.activeSeatIndex].orEmpty()
            MatchEngine.applyBlankExchanges(state.board, activeRack, blankExchanges)?.first ?: state.board
        } else {
            state.board
        }
        val placedDraft = draftPlacements.map { (c, t) ->
            PlacedTile(coord = c, tile = t, placedOnTurn = state.turnNumber)
        }
        val virtualBoard = baseBoard.withPlacements(placedDraft)
        val newlyPlacedCoords = draftPlacements.keys
        val actorName = state.seats.getOrNull(state.activeSeatIndex)?.displayName ?: "You"
        return preview.formedWords.map { fw ->
            buildWordBreakdown(
                board = virtualBoard,
                turnNumber = state.turnNumber,
                seatIndex = state.activeSeatIndex,
                playerName = actorName,
                formedWord = fw,
                newlyPlacedCoords = newlyPlacedCoords,
                turnFullRackBonus = preview.fullRackBonusAwarded,
                turnTotalScore = preview.totalScore
            )
        }
    }

    fun inspectPlayedTile(
        board: Board,
        turnHistory: List<TurnRecord>,
        playerNamesBySeat: Map<Int, String>,
        rackSize: Int,
        fullRackBonus: Int,
        coord: Coord
    ): PlayedTileInspection? {
        val placed = board.tileAt(coord) ?: return null

        val placingRecord = turnHistory.firstOrNull { rec ->
            rec.turnNumber == placed.placedOnTurn &&
                rec.action is TurnAction.PlayWords &&
                rec.action.placements.any { it.coord == coord }
        } ?: turnHistory.firstOrNull { rec ->
            rec.action is TurnAction.PlayWords &&
                rec.action.placements.any { it.coord == coord }
        }

        val placedBySeat = placingRecord?.seatIndex
        val placedByName = placedBySeat?.let { playerNamesBySeat[it] ?: "Seat ${it + 1}" } ?: "Unknown player"

        val matchingBreakdowns = mutableListOf<WordScoreBreakdown>()

        for (rec in turnHistory) {
            val playAction = rec.action as? TurnAction.PlayWords ?: continue
            val newlyPlacedCoords = playAction.placements.map { it.coord }.toSet()
            val turnFullRack = if (playAction.placements.size == rackSize) fullRackBonus else 0
            val actorName = playerNamesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"

            for (fw in rec.formedWords) {
                if (coord !in fw.coords) continue
                val breakdown = buildWordBreakdown(
                    board = board,
                    turnNumber = rec.turnNumber,
                    seatIndex = rec.seatIndex,
                    playerName = actorName,
                    formedWord = fw,
                    newlyPlacedCoords = newlyPlacedCoords,
                    turnFullRackBonus = turnFullRack,
                    turnTotalScore = rec.scoreDelta
                )
                matchingBreakdowns.add(breakdown)
            }
        }

        return PlayedTileInspection(
            coord = coord,
            symbol = placed.tile.effectiveSymbol,
            points = placed.tile.points,
            isBlank = placed.tile.isBlank,
            placedOnTurn = placed.placedOnTurn,
            placedBySeatIndex = placedBySeat,
            placedByName = placedByName,
            words = matchingBreakdowns.sortedBy { it.turnNumber }
        )
    }

    fun buildWordBreakdown(
        board: Board,
        turnNumber: Int,
        seatIndex: Int,
        playerName: String,
        formedWord: FormedWord,
        newlyPlacedCoords: Set<Coord>,
        turnFullRackBonus: Int,
        turnTotalScore: Int
    ): WordScoreBreakdown {
        val parts = mutableListOf<LetterScorePart>()
        var letterSum = 0
        var wordMultiplier = 1
        val wordMultipliersApplied = mutableListOf<Int>()

        for (c in formedWord.coords) {
            val placedTile = board.tileAt(c)?.tile
            val symbol = placedTile?.effectiveSymbol ?: "?"
            val basePts = placedTile?.points ?: 0
            val isBlank = placedTile?.isBlank ?: false
            val isNew = c in newlyPlacedCoords
            val bonus = if (isNew) board.bonusAt(c) else BonusSquareType.NONE
            val letterMult = bonus.letterMultiplier
            val wordMult = bonus.wordMultiplier
            val effectivePts = basePts * letterMult

            letterSum += effectivePts
            if (wordMult > 1) {
                wordMultiplier *= wordMult
                wordMultipliersApplied.add(wordMult)
            }

            parts.add(
                LetterScorePart(
                    coord = c,
                    symbol = symbol,
                    basePoints = basePts,
                    letterMultiplier = letterMult,
                    effectivePoints = effectivePts,
                    isBlank = isBlank,
                    isNewlyPlaced = isNew,
                    wordMultiplierOnSquare = wordMult
                )
            )
        }

        return WordScoreBreakdown(
            turnNumber = turnNumber,
            seatIndex = seatIndex,
            playerName = playerName,
            word = formedWord.displayLabel(),
            axis = formedWord.axis,
            isClosedLoop = formedWord.isClosedLoop,
            letterParts = parts,
            letterSum = letterSum,
            wordMultiplier = wordMultiplier * formedWord.bidirectionalBonus.multiplier,
            wordMultipliersApplied = wordMultipliersApplied,
            totalWordScore = formedWord.score,
            turnFullRackBonus = turnFullRackBonus,
            turnTotalScore = turnTotalScore,
            bidirectionalBonus = formedWord.bidirectionalBonus,
            reverseWord = formedWord.reverseWord,
            rawWord = formedWord.word,
            isReversed = formedWord.isReversed
        )
    }
}
