package com.competitivewords.core.engine

import com.competitivewords.core.tiles.LanguageRegistry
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
    val wordMultiplierOnSquare: Int,
    val tileId: Int? = null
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
                // The joiner supplies the "×"; a factor that carries its own renders as "× ×2".
                BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE -> add("2 ↔")
                BidirectionalWordBonus.PALINDROME_TRIPLE -> add("3 ↔")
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
    val words: List<WordScoreBreakdown>,
    val tileId: Int? = null
)

/**
 * Deterministic score breakdown reconstructor for played tiles.
 * Works on both live [MatchState] instances and archived board + turn history snapshots,
 * including boards whose tiles shifted, rotated, were zapped, or were overwritten after play.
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
            coord = coord,
            tileDistribution = LanguageRegistry.resolveTileDistribution(state.ruleset)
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
                turnTotalScore = preview.totalScore,
                tileDistribution = LanguageRegistry.resolveTileDistribution(state.ruleset)
            )
        }
    }

    fun inspectPlayedTile(
        board: Board,
        turnHistory: List<TurnRecord>,
        playerNamesBySeat: Map<Int, String>,
        rackSize: Int,
        fullRackBonus: Int,
        coord: Coord,
        tileDistribution: TileDistribution? = null
    ): PlayedTileInspection? {
        val placed = board.tileAt(coord) ?: return null
        val tappedTileId = placed.tile.id
        val tappedSymbol = placed.tile.effectiveSymbol

        // Prefer exact tileId match so shifted / rotated tiles still map to their true placement turn & square.
        val placingRecordById = turnHistory.firstOrNull { rec ->
            rec.turnNumber == placed.placedOnTurn &&
                rec.action is TurnAction.PlayWords &&
                rec.action.placements.any { it.tileId == tappedTileId }
        } ?: turnHistory.firstOrNull { rec ->
            rec.action is TurnAction.PlayWords &&
                rec.action.placements.any { it.tileId == tappedTileId }
        }

        // A tile swapped in for a blank was never "placed" in PlayWords.placements; it arrived through
        // that turn's blank exchange, so credit the exchanging player and turn.
        val exchangeRecord = if (placingRecordById == null) {
            turnHistory.lastOrNull { rec ->
                val action = rec.action
                action is TurnAction.PlayWords && action.blankExchanges.any { it.rackTileId == tappedTileId }
            }
        } else null

        val placingRecord = placingRecordById ?: exchangeRecord ?: turnHistory.firstOrNull { rec ->
            rec.turnNumber == placed.placedOnTurn &&
                rec.action is TurnAction.PlayWords &&
                rec.action.placements.any { it.coord == coord }
        } ?: turnHistory.firstOrNull { rec ->
            rec.action is TurnAction.PlayWords &&
                rec.action.placements.any { it.coord == coord }
        }

        val originCoord = (placingRecordById?.action as? TurnAction.PlayWords)
            ?.placements
            ?.firstOrNull { it.tileId == tappedTileId }
            ?.coord

        val placedBySeat = placingRecord?.seatIndex
        val placedByName = placedBySeat?.let { playerNamesBySeat[it] ?: "Seat ${it + 1}" } ?: "Unknown player"

        val tileHasShifted = originCoord != null && originCoord != coord
        val matchingBreakdowns = mutableListOf<WordScoreBreakdown>()

        for (rec in turnHistory) {
            val playAction = rec.action as? TurnAction.PlayWords ?: continue
            // A tile placed on turn T cannot belong to a word played strictly before turn T.
            if (placed.placedOnTurn > 0 && rec.turnNumber < placed.placedOnTurn) continue
            val newlyPlacedCoords = playAction.placements.map { it.coord }.toSet()
            val turnFullRack = if (playAction.placements.size == rackSize) fullRackBonus else 0
            val actorName = playerNamesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"

            for (fw in rec.formedWords) {
                val matched = wordContainsTappedTile(
                    fw = fw,
                    rec = rec,
                    playAction = playAction,
                    tappedCoord = coord,
                    originCoord = originCoord,
                    tileHasShifted = tileHasShifted,
                    tappedTileId = tappedTileId,
                    tappedSymbol = tappedSymbol
                )
                if (!matched) continue
                val breakdown = buildWordBreakdown(
                    board = board,
                    turnNumber = rec.turnNumber,
                    seatIndex = rec.seatIndex,
                    playerName = actorName,
                    formedWord = fw,
                    newlyPlacedCoords = newlyPlacedCoords,
                    turnFullRackBonus = turnFullRack,
                    turnTotalScore = rec.scoreDelta,
                    turnHistory = turnHistory,
                    playAction = playAction,
                    tileDistribution = tileDistribution
                )
                matchingBreakdowns.add(breakdown)
            }
        }

        return PlayedTileInspection(
            coord = coord,
            symbol = placed.tile.effectiveSymbol,
            points = placed.tile.points,
            isBlank = placed.tile.isBlank,
            placedOnTurn = exchangeRecord?.turnNumber ?: placed.placedOnTurn,
            placedBySeatIndex = placedBySeat,
            placedByName = placedByName,
            words = matchingBreakdowns.sortedBy { it.turnNumber },
            tileId = tappedTileId
        )
    }

    private fun wordContainsTappedTile(
        fw: FormedWord,
        rec: TurnRecord,
        playAction: TurnAction.PlayWords,
        tappedCoord: Coord,
        originCoord: Coord?,
        tileHasShifted: Boolean,
        tappedTileId: Int,
        tappedSymbol: String
    ): Boolean {
        // 1. Exact immutable tile snapshot match (immune to arbitrary shifts, rotations, zaps, overwrites)
        if (fw.tileSnapshots.isNotEmpty() && fw.tileSnapshots.any { it.tileId >= 0 }) {
            return fw.tileSnapshots.any { it.tileId == tappedTileId }
        }
        // 2. Fallback for legacy / un-snapshotted FormedWords:
        fun coordMatchesSymbol(c: Coord): Boolean {
            val idx = fw.coords.indexOf(c)
            if (idx < 0) return false
            if (fw.word.length == fw.coords.size && tappedSymbol.length == 1) {
                return fw.word[idx].toString().equals(tappedSymbol, ignoreCase = true)
            }
            return true
        }
        // Did this turn directly place our tile (by tileId) inside fw.coords?
        val placedHereCoord = playAction.placements.firstOrNull { it.tileId == tappedTileId }?.coord
        if (placedHereCoord != null && placedHereCoord in fw.coords) return true

        if (tileHasShifted && originCoord != null) {
            // Before shifting away from originCoord, this tile participated at originCoord.
            if (originCoord in fw.coords && coordMatchesSymbol(originCoord)) {
                val otherPlacedAtOrigin = playAction.placements.firstOrNull { it.coord == originCoord }
                if (otherPlacedAtOrigin == null || otherPlacedAtOrigin.tileId == tappedTileId) {
                    return true
                }
            }
            // After shifting onto tappedCoord, this tile may participate in later words at tappedCoord.
            if (tappedCoord in fw.coords && coordMatchesSymbol(tappedCoord)) {
                val otherPlacedAtTapped = playAction.placements.firstOrNull { it.coord == tappedCoord }
                if (otherPlacedAtTapped == null) {
                    // Only count if no different tile was originally placed at tappedCoord on or before rec.turnNumber
                    return rec.turnNumber > 0
                }
            }
            return false
        }
        return tappedCoord in fw.coords
    }

    fun buildWordBreakdown(
        board: Board,
        turnNumber: Int,
        seatIndex: Int,
        playerName: String,
        formedWord: FormedWord,
        newlyPlacedCoords: Set<Coord>,
        turnFullRackBonus: Int,
        turnTotalScore: Int,
        turnHistory: List<TurnRecord> = emptyList(),
        playAction: TurnAction.PlayWords? = null,
        tileDistribution: TileDistribution? = null
    ): WordScoreBreakdown {
        val parts = mutableListOf<LetterScorePart>()
        var letterSum = 0
        var wordMultiplier = 1
        val wordMultipliersApplied = mutableListOf<Int>()

        val hasSnapshots = formedWord.tileSnapshots.size == formedWord.coords.size &&
            formedWord.tileSnapshots.isNotEmpty()
        val tilesById: Map<Int, Tile> = if (hasSnapshots) {
            emptyMap()
        } else {
            board.placedTiles.values.associate { it.tile.id to it.tile }
        }
        val pointsBySymbol: Map<String, Int> = if (hasSnapshots) {
            emptyMap()
        } else {
            buildMap {
                tileDistribution?.specs?.filter { !it.isBlank }?.forEach { put(it.symbol.uppercase(), it.points) }
                board.placedTiles.values.forEach { pt ->
                    if (!pt.tile.isBlank && pt.tile.symbol.isNotEmpty()) {
                        val key = pt.tile.symbol.uppercase()
                        if (key !in this) put(key, pt.tile.points)
                    }
                }
            }
        }
        val canIndexWordChars = formedWord.word.length == formedWord.coords.size

        for (idx in formedWord.coords.indices) {
            val c = formedWord.coords[idx]
            val symbol: String
            val basePts: Int
            val isBlank: Boolean
            val resolvedTileId: Int?
            val snapshotBonus: BonusSquareType?

            if (hasSnapshots && formedWord.tileSnapshots[idx].coord == c) {
                val snap = formedWord.tileSnapshots[idx]
                symbol = snap.symbol.ifEmpty { "?" }
                basePts = snap.points
                isBlank = snap.isBlank
                resolvedTileId = snap.tileId
                snapshotBonus = snap.bonusApplied
            } else {
                val expectedChar = if (canIndexWordChars) formedWord.word[idx].toString() else null
                val resolved = resolveLegacyTileForCoord(
                    board = board,
                    coord = c,
                    turnNumber = turnNumber,
                    expectedSymbol = expectedChar,
                    tilesById = tilesById,
                    playAction = playAction,
                    turnHistory = turnHistory,
                    pointsBySymbol = pointsBySymbol
                )
                symbol = resolved.symbol
                basePts = resolved.points
                isBlank = resolved.isBlank
                resolvedTileId = resolved.tileId
                snapshotBonus = null
            }

            val isNew = c in newlyPlacedCoords
            val bonus = snapshotBonus ?: if (isNew) board.bonusAt(c) else BonusSquareType.NONE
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
                    wordMultiplierOnSquare = wordMult,
                    tileId = resolvedTileId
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

    private data class ResolvedLetter(
        val symbol: String,
        val points: Int,
        val isBlank: Boolean,
        val tileId: Int?
    )

    private fun resolveLegacyTileForCoord(
        board: Board,
        coord: Coord,
        turnNumber: Int,
        expectedSymbol: String?,
        tilesById: Map<Int, Tile>,
        playAction: TurnAction.PlayWords?,
        turnHistory: List<TurnRecord>,
        pointsBySymbol: Map<String, Int>
    ): ResolvedLetter {
        // 1. If this square was newly placed on turnNumber, recover the exact tile by tileId even if it shifted later.
        val directPlacement = playAction?.placements?.firstOrNull { it.coord == coord }
        if (directPlacement != null) {
            val movedTile = tilesById[directPlacement.tileId]
            if (movedTile != null &&
                (expectedSymbol == null || movedTile.effectiveSymbol.equals(expectedSymbol, ignoreCase = true))
            ) {
                return ResolvedLetter(
                    symbol = movedTile.effectiveSymbol.ifEmpty { expectedSymbol ?: "?" },
                    points = movedTile.points,
                    isBlank = movedTile.isBlank,
                    tileId = movedTile.id
                )
            }
            if (!directPlacement.assignedBlankSymbol.isNullOrEmpty()) {
                return ResolvedLetter(
                    symbol = directPlacement.assignedBlankSymbol,
                    points = 0,
                    isBlank = true,
                    tileId = directPlacement.tileId
                )
            }
        }

        // 2. Check current tile at coord ONLY if it was placed on or before turnNumber AND matches expectedSymbol.
        val currentPlaced = board.tileAt(coord)
        if (currentPlaced != null &&
            (currentPlaced.placedOnTurn <= 0 || currentPlaced.placedOnTurn <= turnNumber) &&
            (expectedSymbol == null || currentPlaced.tile.effectiveSymbol.equals(expectedSymbol, ignoreCase = true))
        ) {
            return ResolvedLetter(
                symbol = currentPlaced.tile.effectiveSymbol.ifEmpty { expectedSymbol ?: "?" },
                points = currentPlaced.tile.points,
                isBlank = currentPlaced.tile.isBlank,
                tileId = currentPlaced.tile.id
            )
        }

        // 3. Look back through earlier turn placements at coord (recovers pre-existing hook tiles that shifted away!).
        val priorPlacement = turnHistory
            .asReversed()
            .firstOrNull { rec ->
                rec.turnNumber <= turnNumber &&
                    rec.action is TurnAction.PlayWords &&
                    rec.action.placements.any { it.coord == coord }
            }
            ?.let { (it.action as TurnAction.PlayWords).placements.firstOrNull { p -> p.coord == coord } }
        if (priorPlacement != null) {
            val movedTile = tilesById[priorPlacement.tileId]
            if (movedTile != null &&
                (expectedSymbol == null || movedTile.effectiveSymbol.equals(expectedSymbol, ignoreCase = true))
            ) {
                return ResolvedLetter(
                    symbol = movedTile.effectiveSymbol.ifEmpty { expectedSymbol ?: "?" },
                    points = movedTile.points,
                    isBlank = movedTile.isBlank,
                    tileId = movedTile.id
                )
            }
            if (!priorPlacement.assignedBlankSymbol.isNullOrEmpty() &&
                (expectedSymbol == null || priorPlacement.assignedBlankSymbol.equals(expectedSymbol, ignoreCase = true))
            ) {
                return ResolvedLetter(
                    symbol = priorPlacement.assignedBlankSymbol,
                    points = 0,
                    isBlank = true,
                    tileId = priorPlacement.tileId
                )
            }
        }

        // 4. Final fallback: never show "?" when the word string itself tells us the exact letter!
        if (!expectedSymbol.isNullOrEmpty()) {
            val fallbackPts = pointsBySymbol[expectedSymbol.uppercase()] ?: 0
            return ResolvedLetter(
                symbol = expectedSymbol,
                points = fallbackPts,
                isBlank = false,
                tileId = null
            )
        }
        val fallbackTile = currentPlaced?.tile
        return ResolvedLetter(
            symbol = fallbackTile?.effectiveSymbol?.ifEmpty { "?" } ?: "?",
            points = fallbackTile?.points ?: 0,
            isBlank = fallbackTile?.isBlank ?: false,
            tileId = fallbackTile?.id
        )
    }
}
