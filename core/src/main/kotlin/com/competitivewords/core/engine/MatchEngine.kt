package com.competitivewords.core.engine

import com.competitivewords.core.board.BoardGeometry
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry

/**
 * Deterministic core Match Engine.
 * Handles placement validation, cyclic closed-loop disambiguation, Bonus Square scoring,
 * Full-Rack Bonus, Tile Swap, Pass, Resign, Match Clocks, mid-Match Word Override voting,
 * End-Game rack scoring, and Ed25519 Turn signing/verification.
 */
object MatchEngine {
    /** Upper bound for one play's score; keeps cumulative Int scores far from overflow. */
    const val MAX_SINGLE_PLAY_SCORE = 1_000_000

    /** Points the mover gains when a challenge fails under [ChallengePolicy.FIVE_POINT_PENALTY]. */
    private const val FAILED_CHALLENGE_BONUS = 5

    enum class InvalidMoveCode {
        MATCH_NOT_IN_PROGRESS,
        NOT_YOUR_TURN,
        NO_TILES_PLACED,
        RACK_UNAVAILABLE,
        DUPLICATE_TILE,
        TILE_NOT_IN_RACK,
        BLANK_NEEDS_SYMBOL,
        SQUARE_CONFLICT,
        OUT_OF_BOUNDS,
        SQUARE_OCCUPIED,
        NOT_SINGLE_LINE,
        FIRST_PLAY_START_ZONE,
        FIRST_PLAY_MIN_TWO,
        MUST_CONNECT_EXISTING,
        MUST_BE_CONTIGUOUS,
        NO_WORDS_FORMED,
        WORDS_NOT_IN_DICTIONARY,
        WORDS_BANNED,
        STEAL_BLANK_INVALID,
        SQUARE_BLOCKED,
        UNKNOWN
    }

    sealed class MovePreviewResult {
        data class Valid(
            val formedWords: List<FormedWord>,
            val fullRackBonusAwarded: Int,
            val totalScore: Int,
            val unverifiedWords: List<String> = emptyList(),
            /**
             * Points removed by the single-play cap after the whole rack bonus was dropped (zero, or
             * negative when the word points alone exceed the cap). Word scores + awarded bonus + this = total.
             */
            val scoreCapAdjustment: Int = 0
        ) : MovePreviewResult()

        data class AmbiguousCyclicLoop(
            val spanKey: String,
            val validRotations: List<BoardGeometry.ReadingCandidate>
        ) : MovePreviewResult()

        data class Invalid(
            val reason: String,
            val invalidWords: List<String> = emptyList(),
            val code: InvalidMoveCode = InvalidMoveCode.UNKNOWN
        ) : MovePreviewResult()
    }

    data class ChallengeOutcome(
        val newState: MatchState,
        val upheld: Boolean,
        val invalidWords: List<String>,
        val returnedDrawnTilesToBag: List<Tile>
    )

    data class OverrideProposal(
        val proposalId: String,
        val word: String,
        val isBan: Boolean, // false = Add Word, true = Ban Word
        val proposedByPlayerId: String,
        val approvals: Set<String> = emptySet(),
        val rejectedBy: String? = null
    ) {
        fun isUnanimouslyApproved(humanPlayerIds: Set<String>): Boolean =
            rejectedBy == null && humanPlayerIds.isNotEmpty() && approvals.containsAll(humanPlayerIds)
    }

    fun createBoard(ruleset: Ruleset): Board {
        val startZone = StartZone.forDimensions(ruleset.boardWidth, ruleset.boardHeight)
        val bonuses = BonusLayoutGenerator.generate(
            width = ruleset.boardWidth,
            height = ruleset.boardHeight,
            spec = ruleset.bonusLayout,
            startZone = startZone
        )
        return Board(
            width = ruleset.boardWidth,
            height = ruleset.boardHeight,
            topology = ruleset.topology,
            startZone = startZone,
            bonusSquares = bonuses
        )
    }

    fun createInitialState(
        matchId: String,
        ruleset: Ruleset,
        seats: List<PlayerSeat>,
        initialRacks: Map<Int, List<Tile>>,
        initialRackCounts: Map<Int, Int>,
        remainingBagCount: Int
    ): MatchState {
        require(seats.size in 1..4) { "Match requires 1 to 4 Players, got ${seats.size}" }
        val board = createBoard(ruleset)
        val clockMillis = when (ruleset.matchClock.mode) {
            MatchClockMode.NONE -> emptyMap()
            MatchClockMode.PER_TURN -> seats.associate { it.seatIndex to ruleset.matchClock.perTurnSeconds * 1000L }
            MatchClockMode.CHESS_CLOCK -> seats.associate { it.seatIndex to ruleset.matchClock.chessTotalSeconds * 1000L }
        }
        val handicapActive = ruleset.handicapBlankDeficit > 0
        val initialShift = ShiftyBoardEngine.pickInitialShift(board, matchId, ruleset)
        return MatchState(
            matchId = matchId,
            ruleset = ruleset,
            board = board,
            seats = seats,
            scores = seats.associate { it.seatIndex to 0 },
            racks = initialRacks,
            rackCounts = initialRackCounts,
            remainingBagCount = remainingBagCount,
            activeSeatIndex = 0,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            activeOverrides = ruleset.wordOverrides,
            remainingClockMillis = clockMillis,
            status = MatchStatus.IN_PROGRESS,
            eloFrozen = handicapActive,
            eloFreezeReason = if (handicapActive) "Handicap enabled (No Elo)" else null,
            pendingBoardShift = initialShift
        )
    }

    /**
     * Grants +1 bonus blank tile to the newly active player if handicap mode is enabled
     * (`ruleset.handicapBlankDeficit > 0`) and their score trails EVERY other active player
     * by at least `handicapBlankDeficit` points. Freezes Elo for the match.
     */
    fun applyHandicapBlankIfEligible(state: MatchState): MatchState {
        val deficit = state.ruleset.handicapBlankDeficit
        if (deficit <= 0 || state.status != MatchStatus.IN_PROGRESS) return state
        val seatIdx = state.activeSeatIndex
        if (seatIdx in state.resignedSeats) return state
        val otherActiveSeats = state.seats.indices.filter { it != seatIdx && it !in state.resignedSeats }
        if (otherActiveSeats.isEmpty()) return state

        val myScore = state.scores[seatIdx] ?: 0
        val minOtherScore = otherActiveSeats.minOf { state.scores[it] ?: 0 }
        if (minOtherScore - myScore < deficit) return state

        val currentRack = state.racks[seatIdx] ?: return state
        // Cap bonus rack size to rackSize + 1 so repeated triggers don't flood a rack.
        // Count from rackCounts: in a live match each phone sees only its own rack, and all must agree.
        val heldCount = state.rackCounts[seatIdx] ?: currentRack.size
        if (heldCount > state.ruleset.rackSize) return state
        val cooldownTurns = maxOf(2, otherActiveSeats.size + 1)
        val lastTriggered = state.handicapLastTriggeredTurnBySeat[seatIdx]
        if (lastTriggered != null && (state.turnNumber - lastTriggered) < cooldownTurns) return state

        val bonusBlank = Tile(
            id = state.nextHandicapTileId,
            symbol = "",
            points = 0,
            isBlank = true
        )
        val updatedRacks = state.racks.toMutableMap().apply {
            put(seatIdx, currentRack + bonusBlank)
        }
        val updatedCounts = state.rackCounts.toMutableMap().apply {
            put(seatIdx, heldCount + 1)
        }
        return state.copy(
            racks = updatedRacks,
            rackCounts = updatedCounts,
            eloFrozen = true,
            eloFreezeReason = state.eloFreezeReason ?: "Handicap enabled (No Elo)",
            handicapLastTriggeredTurnBySeat = state.handicapLastTriggeredTurnBySeat + (seatIdx to state.turnNumber),
            nextHandicapTileId = state.nextHandicapTileId + 1
        )
    }

    /**
     * Switches a human seat's control scope mid-match, enforcing at least one THIS_DEVICE human seat
     * and freezing Elo rating updates for the remainder of the match.
     */
    fun applySeatScopeChange(
        state: MatchState,
        targetSeatIndex: Int,
        newScope: SeatControlScope
    ): MatchState {
        val target = state.seats.getOrNull(targetSeatIndex)
            ?: throw IllegalArgumentException("Invalid seat index $targetSeatIndex")
        require(target.kind == PlayerKind.HUMAN) { "Only human seats can switch control scope" }
        val updatedSeats = state.seats.map { seat ->
            if (seat.seatIndex == targetSeatIndex) seat.copy(controlScope = newScope) else seat
        }
        val localHumanCount = updatedSeats.count {
            it.kind == PlayerKind.HUMAN && it.controlScope == SeatControlScope.THIS_DEVICE
        }
        require(localHumanCount >= 1) { "At least one human player must stay on This Device" }
        return state.copy(
            seats = updatedSeats,
            eloFrozen = true,
            eloFreezeReason = "Player control switched mid-match (No Elo)",
            pendingSeatChangeProposal = null
        )
    }

    /**
     * Returns every blank tile currently on [board] that can be legally reclaimed ("stolen")
     * using a distinct matching non-blank letter tile from [rack].
     */
    fun findStealableBlanks(board: Board, rack: List<Tile>): List<BlankExchange> {
        val usedRackIds = HashSet<Int>()
        val result = mutableListOf<BlankExchange>()
        val sortedBlanks = board.placedTiles.values
            .filter { it.tile.isBlank && !it.tile.assignedBlankSymbol.isNullOrEmpty() }
            .sortedWith(compareBy<PlacedTile> { it.coord.y }.thenBy { it.coord.x })
        for (placed in sortedBlanks) {
            val neededSymbol = placed.tile.assignedBlankSymbol ?: continue
            val match = rack.firstOrNull { !it.isBlank && it.id !in usedRackIds && it.symbol.equals(neededSymbol, ignoreCase = true) }
            if (match != null) {
                usedRackIds += match.id
                result += BlankExchange(boardCoord = placed.coord, rackTileId = match.id)
            }
        }
        return result
    }

    /**
     * Applies one or more "Steal the Blank" exchanges to [board] and [rack], preserving tile ordering
     * in the rack (replacing the spent letter tile with the reclaimed unassigned blank) and preserving
     * `placedOnTurn` on the board so the square's bonus multiplier never triggers twice.
     */
    fun applyBlankExchanges(
        board: Board,
        rack: List<Tile>,
        exchanges: List<BlankExchange>
    ): Pair<Board, List<Tile>>? {
        if (exchanges.isEmpty()) return board to rack
        val usedCoords = HashSet<Coord>()
        val usedRackIds = HashSet<Int>()
        val updatedBoardTiles = board.placedTiles.toMutableMap()
        val updatedRack = rack.toMutableList()
        for (ex in exchanges) {
            if (!usedCoords.add(ex.boardCoord) || !usedRackIds.add(ex.rackTileId)) return null
            val placed = updatedBoardTiles[ex.boardCoord] ?: return null
            val assigned = placed.tile.assignedBlankSymbol?.takeIf { placed.tile.isBlank && it.isNotEmpty() } ?: return null
            val rackIdx = updatedRack.indexOfFirst { it.id == ex.rackTileId }
            if (rackIdx < 0) return null
            val rackTile = updatedRack[rackIdx]
            if (rackTile.isBlank || !rackTile.symbol.equals(assigned, ignoreCase = true)) return null
            updatedBoardTiles[ex.boardCoord] = placed.copy(tile = rackTile)
            updatedRack[rackIdx] = placed.tile.copy(assignedBlankSymbol = null)
        }
        return board.copy(placedTiles = updatedBoardTiles) to updatedRack
    }

    private fun applyBlankExchangesToMap(
        board: Board,
        tileMap: Map<Int, Tile>,
        exchanges: List<BlankExchange>
    ): Pair<Board, Map<Int, Tile>>? {
        if (exchanges.isEmpty()) return board to tileMap
        val usedCoords = HashSet<Coord>()
        val usedRackIds = HashSet<Int>()
        val updatedBoardTiles = board.placedTiles.toMutableMap()
        val updatedMap = tileMap.toMutableMap()
        for (ex in exchanges) {
            if (!usedCoords.add(ex.boardCoord) || !usedRackIds.add(ex.rackTileId)) return null
            val placed = updatedBoardTiles[ex.boardCoord] ?: return null
            val assigned = placed.tile.assignedBlankSymbol?.takeIf { placed.tile.isBlank && it.isNotEmpty() } ?: return null
            val rackTile = updatedMap[ex.rackTileId] ?: return null
            if (rackTile.isBlank || !rackTile.symbol.equals(assigned, ignoreCase = true)) return null
            updatedBoardTiles[ex.boardCoord] = placed.copy(tile = rackTile)
            updatedMap.remove(ex.rackTileId)
            val reclaimedBlank = placed.tile.copy(assignedBlankSymbol = null)
            updatedMap[reclaimedBlank.id] = reclaimedBlank
        }
        return board.copy(placedTiles = updatedBoardTiles) to updatedMap
    }

    private fun mapGeometryError(err: BoardGeometry.PlacementGeometryError): InvalidMoveCode = when (err) {
        BoardGeometry.PlacementGeometryError.EMPTY_PLACEMENT -> InvalidMoveCode.NO_TILES_PLACED
        BoardGeometry.PlacementGeometryError.OUT_OF_BOUNDS -> InvalidMoveCode.OUT_OF_BOUNDS
        BoardGeometry.PlacementGeometryError.SQUARE_OCCUPIED -> InvalidMoveCode.SQUARE_OCCUPIED
        BoardGeometry.PlacementGeometryError.BLANK_NEEDS_SYMBOL -> InvalidMoveCode.BLANK_NEEDS_SYMBOL
        BoardGeometry.PlacementGeometryError.NOT_SINGLE_LINE -> InvalidMoveCode.NOT_SINGLE_LINE
        BoardGeometry.PlacementGeometryError.OPENING_START_ZONE -> InvalidMoveCode.FIRST_PLAY_START_ZONE
        BoardGeometry.PlacementGeometryError.OPENING_MIN_TWO -> InvalidMoveCode.FIRST_PLAY_MIN_TWO
        BoardGeometry.PlacementGeometryError.MUST_CONNECT_EXISTING -> InvalidMoveCode.MUST_CONNECT_EXISTING
        BoardGeometry.PlacementGeometryError.NOT_CONTIGUOUS -> InvalidMoveCode.MUST_BE_CONTIGUOUS
        BoardGeometry.PlacementGeometryError.NO_WORD_FORMED -> InvalidMoveCode.NO_WORDS_FORMED
        BoardGeometry.PlacementGeometryError.SQUARE_BLOCKED -> InvalidMoveCode.SQUARE_BLOCKED
    }

    /**
     * Evaluates a proposed PlayWords placement without mutating state.
     * Used both for live UI score/validity preview and for authoritative Turn application.
     */
    fun previewPlay(
        state: MatchState,
        seatIndex: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon,
        explicitTiles: Map<Int, Tile>? = null, // Used when verifying a remote peer's revealed tiles
        allowDisconnected: Boolean = false
    ): MovePreviewResult {
        if (state.status != MatchStatus.IN_PROGRESS) {
            return MovePreviewResult.Invalid("Match is not in progress (${state.status})", code = InvalidMoveCode.MATCH_NOT_IN_PROGRESS)
        }
        if (seatIndex != state.activeSeatIndex) {
            return MovePreviewResult.Invalid("It is not seat $seatIndex's turn", code = InvalidMoveCode.NOT_YOUR_TURN)
        }
        if (action.placements.isEmpty()) {
            return MovePreviewResult.Invalid("Must place at least one Tile", code = InvalidMoveCode.NO_TILES_PLACED)
        }

        val baseRackList: List<Tile>? = state.racks[seatIndex]
        val baseTileMap: Map<Int, Tile> = explicitTiles
            ?: baseRackList?.associateBy { it.id }
            ?: return MovePreviewResult.Invalid("Rack not available for seat $seatIndex", code = InvalidMoveCode.RACK_UNAVAILABLE)

        val effectiveBoard: Board
        val tileSource: Map<Int, Tile>
        if (action.blankExchanges.isNotEmpty()) {
            if (!state.ruleset.allowStealBlank) {
                return MovePreviewResult.Invalid(
                    "Steal the Blank house rule is disabled in this ruleset",
                    code = InvalidMoveCode.STEAL_BLANK_INVALID
                )
            }
            val swapped = applyBlankExchangesToMap(state.board, baseTileMap, action.blankExchanges)
                ?: return MovePreviewResult.Invalid(
                    "Invalid blank tile exchange",
                    code = InvalidMoveCode.STEAL_BLANK_INVALID
                )
            effectiveBoard = swapped.first
            tileSource = swapped.second
        } else {
            effectiveBoard = state.board
            tileSource = baseTileMap
        }

        val usedIds = HashSet<Int>()
        val newPlacements = LinkedHashMap<Coord, Tile>()
        // Tile symbols this ruleset deals, looked up only when a blank names more than one letter.
        val multiLetterSymbols: Set<String> by lazy(LazyThreadSafetyMode.NONE) {
            LanguageRegistry.resolveTileDistribution(state.ruleset).nonBlankSymbols
                .map { it.uppercase() }
                .filter { !isSingleLetter(it) }
                .toSet()
        }
        for (input in action.placements) {
            if (!usedIds.add(input.tileId)) {
                return MovePreviewResult.Invalid("Duplicate Tile ID ${input.tileId} in placement", code = InvalidMoveCode.DUPLICATE_TILE)
            }
            val baseTile = tileSource[input.tileId]
                ?: return MovePreviewResult.Invalid("Tile ID ${input.tileId} is not in Player's Rack", code = InvalidMoveCode.TILE_NOT_IN_RACK)
            val resolvedTile = if (baseTile.isBlank) {
                val chosen = input.assignedBlankSymbol?.uppercase()
                if (chosen.isNullOrEmpty()) {
                    return MovePreviewResult.Invalid("Blank Tile at ${input.coord} requires a Symbol", code = InvalidMoveCode.BLANK_NEEDS_SYMBOL)
                }
                // A blank stands for one tile: a single letter, or a multi-letter tile such as a digraph
                // that this ruleset actually deals. "ING" on one blank would play three letters for one tile.
                if (!isSingleLetter(chosen) && chosen !in multiLetterSymbols) {
                    return MovePreviewResult.Invalid(
                        "Blank Tile at ${input.coord} can't stand for \"$chosen\"",
                        code = InvalidMoveCode.BLANK_NEEDS_SYMBOL
                    )
                }
                baseTile.withBlankAssignment(chosen)
            } else {
                baseTile
            }
            if (newPlacements.put(input.coord, resolvedTile) != null) {
                return MovePreviewResult.Invalid("Multiple Tiles placed on ${input.coord}", code = InvalidMoveCode.SQUARE_CONFLICT)
            }
        }

        val geom = BoardGeometry.extractPlacementSpans(effectiveBoard, newPlacements, allowDisconnected = allowDisconnected)
        if (geom is BoardGeometry.PlacementGeometryResult.Invalid) {
            return MovePreviewResult.Invalid(geom.reason, code = mapGeometryError(geom.error))
        }
        val validGeom = geom as BoardGeometry.PlacementGeometryResult.Valid

        val freePlay = state.ruleset.freePlayHonorRules
        // Same predicate as applyPlayWords: challenge mode only relaxes validation when someone can challenge.
        val challengeMode = !freePlay && state.ruleset.challengePolicy != ChallengePolicy.NONE && state.seats.size >= 2
        fun acceptsWord(word: String): Boolean = when {
            freePlay || challengeMode -> word.length >= 2 && !lexicon.isBannedWord(word)
            else -> lexicon.isValidWord(word)
        }

        val formedWords = mutableListOf<FormedWord>()
        val invalidWords = mutableListOf<String>()
        val unverifiedWords = mutableListOf<String>()

        for (span in validGeom.spans) {
            val allowReverse = if (span.axis == Axis.HORIZONTAL) {
                state.ruleset.allowReverseHorizontal
            } else {
                state.ruleset.allowReverseVertical
            }
            val candidates = span.readingCandidates(allowReverse = allowReverse)
            val chosenCandidate = if (!span.isClosedLoop) {
                val validCandidates = candidates.filter { acceptsWord(it.word) }
                if (validCandidates.isEmpty()) {
                    invalidWords.add(candidates.first().word)
                    continue
                }
                if (freePlay || challengeMode) {
                    validCandidates.firstOrNull { lexicon.isValidWord(it.word) } ?: validCandidates.first()
                } else {
                    validCandidates.first()
                }
            } else {
                // Closed-loop wrapped row/column: check all cyclic rotations (deduplicating identical readings)
                val validRotations = candidates
                    .filter { acceptsWord(it.word) }
                    .distinctBy { it.word }
                if (validRotations.isEmpty()) {
                    invalidWords.add(candidates.first().word)
                    continue
                }
                val explicitChoice = action.chosenLoopStarts[span.spanKey]
                if (explicitChoice != null) {
                    val picked = validRotations.firstOrNull { it.rotationStart == explicitChoice }
                        ?: candidates.firstOrNull { it.rotationStart == explicitChoice && acceptsWord(it.word) }
                    if (picked == null) {
                        val fallback = candidates.firstOrNull { it.rotationStart == explicitChoice } ?: candidates.first()
                        invalidWords.add(fallback.word)
                        continue
                    }
                    picked
                } else if (validRotations.size == 1) {
                    validRotations.first()
                } else {
                    return MovePreviewResult.AmbiguousCyclicLoop(
                        spanKey = span.spanKey,
                        validRotations = validRotations
                    )
                }
            }

            if (challengeMode && !lexicon.isValidWord(chosenCandidate.word)) {
                unverifiedWords.add(chosenCandidate.word)
            }
            val oppositeWord = if (allowReverse) {
                chosenCandidate.coords.asReversed().joinToString("") { c ->
                    newPlacements[c]?.effectiveSymbol ?: effectiveBoard.tileAt(c)?.tile?.effectiveSymbol.orEmpty()
                }
            } else {
                null
            }
            val bidirectionalBonus = if (allowReverse && oppositeWord != null) {
                val isPalindrome = chosenCandidate.word == oppositeWord
                val bothValid = isPalindrome || (lexicon.isValidWord(chosenCandidate.word) && lexicon.isValidWord(oppositeWord))
                when {
                    isPalindrome && state.ruleset.triplePalindromeWords -> BidirectionalWordBonus.PALINDROME_TRIPLE
                    bothValid && state.ruleset.doubleBidirectionalWords -> BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE
                    else -> BidirectionalWordBonus.NONE
                }
            } else {
                BidirectionalWordBonus.NONE
            }
            val baseWordScore = scoreWord(effectiveBoard, newPlacements, chosenCandidate.coords)
            val wordScore = baseWordScore * bidirectionalBonus.multiplier
            val tileSnapshots = chosenCandidate.coords.mapNotNull { c ->
                val t = newPlacements[c] ?: effectiveBoard.tileAt(c)?.tile ?: return@mapNotNull null
                FormedWordTile(
                    coord = c,
                    tileId = t.id,
                    symbol = t.effectiveSymbol,
                    points = t.points,
                    isBlank = t.isBlank,
                    bonusApplied = if (c in newPlacements) effectiveBoard.bonusAt(c) else BonusSquareType.NONE
                )
            }
            formedWords.add(
                FormedWord(
                    word = chosenCandidate.word,
                    axis = span.axis,
                    coords = chosenCandidate.coords,
                    score = wordScore,
                    isClosedLoop = span.isClosedLoop,
                    isReversed = chosenCandidate.isReversed,
                    bidirectionalBonus = bidirectionalBonus,
                    reverseWord = if (bidirectionalBonus != BidirectionalWordBonus.NONE) oppositeWord else null,
                    tileSnapshots = tileSnapshots
                )
            )
        }

        if (invalidWords.isNotEmpty()) {
            val allBanned = freePlay || challengeMode || invalidWords.all { lexicon.isBannedWord(it) }
            return MovePreviewResult.Invalid(
                reason = "Invalid word(s): ${invalidWords.joinToString(", ")}",
                invalidWords = invalidWords,
                code = if (allBanned) InvalidMoveCode.WORDS_BANNED else InvalidMoveCode.WORDS_NOT_IN_DICTIONARY
            )
        }

        val fullRackBonus = if (action.placements.size >= state.ruleset.rackSize) {
            state.ruleset.fullRackBonus
        } else {
            0
        }
        // Summed as Long and capped, so an extreme imported bonus can't wrap to a negative score.
        val wordTotal = formedWords.sumOf { it.score.toLong() }
        val total = (wordTotal + fullRackBonus)
            .coerceIn(-MAX_SINGLE_PLAY_SCORE.toLong(), MAX_SINGLE_PLAY_SCORE.toLong()).toInt()
        // If the cap bit, report only the part of the bonus that was actually awarded.
        val awardedBonus = (total.toLong() - wordTotal).coerceIn(0L, fullRackBonus.toLong()).toInt()
        // When the word points alone pass the cap, say how much the cap took off so the breakdown adds up.
        val capAdjustment = (total.toLong() - wordTotal - awardedBonus)
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        return MovePreviewResult.Valid(
            formedWords = formedWords,
            fullRackBonusAwarded = awardedBonus,
            totalScore = total,
            unverifiedWords = unverifiedWords,
            scoreCapAdjustment = capAdjustment
        )
    }

    /** One character, counting a surrogate pair (a character outside the Basic Multilingual Plane) as one. */
    private fun isSingleLetter(symbol: String): Boolean = when (symbol.length) {
        1 -> !symbol[0].isSurrogate()
        2 -> symbol[0].isHighSurrogate() && symbol[1].isLowSurrogate()
        else -> false
    }

    fun scoreWord(
        board: Board,
        newPlacements: Map<Coord, Tile>,
        wordCoords: List<Coord>
    ): Int {
        var letterSum = 0
        var wordMultiplier = 1
        for (coord in wordCoords) {
            val newlyPlaced = newPlacements[coord]
            if (newlyPlaced != null) {
                val bonus = board.bonusAt(coord)
                letterSum += newlyPlaced.points * bonus.letterMultiplier
                wordMultiplier *= bonus.wordMultiplier
            } else {
                val existing = board.tileAt(coord)?.tile ?: continue
                letterSum += existing.points
            }
        }
        return letterSum * wordMultiplier
    }

    /**
     * Applies a validated PlayWords Turn, updating Board, Score, Rack, Turn history, and End-Game checks.
     */
    fun applyPlayWords(
        state: MatchState,
        seatIndex: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon,
        drawnReplacementTiles: List<Tile>,
        drawnCountForRemote: Int = drawnReplacementTiles.size,
        explicitPlayedTiles: Map<Int, Tile>? = null,
        timestampEpochMs: Long = CorePlatform.currentTimeMillis(),
        signatureHex: String = ""
    ): MatchState {
        // The previous player went out on a play that may still be challenged: any move instead of a
        // challenge accepts it, and the match ends as it would have.
        if (isGoingOutChallengePending(state) && seatIndex == state.activeSeatIndex) return acceptGoingOutPlay(state)
        val preview = previewPlay(state, seatIndex, action, lexicon, explicitPlayedTiles)
        require(preview is MovePreviewResult.Valid) {
            "Cannot apply invalid PlayWords turn: $preview"
        }

        val baseTileMap = explicitPlayedTiles ?: state.racks[seatIndex].orEmpty().associateBy { it.id }
        val (boardAfterSteals, tileSource, rackAfterSteals) = if (action.blankExchanges.isNotEmpty()) {
            val swappedMap = applyBlankExchangesToMap(state.board, baseTileMap, action.blankExchanges)
                ?: error("Validated blank exchanges failed during applyPlayWords")
            val swappedRack = state.racks[seatIndex]?.let { r ->
                applyBlankExchanges(state.board, r, action.blankExchanges)?.second
            }
            Triple(swappedMap.first, swappedMap.second, swappedRack)
        } else {
            Triple(state.board, baseTileMap, state.racks[seatIndex])
        }

        val rawPlayedTiles = action.placements.map { tileSource.getValue(it.tileId) }
        val placedList = action.placements.map { input ->
            val raw = tileSource.getValue(input.tileId)
            val resolved = if (raw.isBlank) raw.withBlankAssignment(input.assignedBlankSymbol!!.uppercase()) else raw
            PlacedTile(coord = input.coord, tile = resolved, placedOnTurn = state.turnNumber)
        }

        val newBoard = boardAfterSteals.withPlacements(placedList)
        val newScores = state.scores.toMutableMap()
        newScores[seatIndex] = (newScores[seatIndex] ?: 0) + preview.totalScore

        val newRacks = state.racks.toMutableMap()
        if (rackAfterSteals != null && explicitPlayedTiles == null) {
            val playedIds = action.placements.map { it.tileId }.toSet()
            newRacks[seatIndex] = rackAfterSteals.filterNot { it.id in playedIds } + drawnReplacementTiles
        } else if (drawnReplacementTiles.isNotEmpty() && rackAfterSteals != null) {
            val playedIds = action.placements.map { it.tileId }.toSet()
            newRacks[seatIndex] = rackAfterSteals.filterNot { it.id in playedIds } + drawnReplacementTiles
        }

        val newRackCounts = state.rackCounts.toMutableMap()
        val prevCount = newRackCounts[seatIndex] ?: 0
        val actualDrawCount = minOf(drawnCountForRemote, state.remainingBagCount)
        newRackCounts[seatIndex] = (prevCount - action.placements.size + actualDrawCount).coerceAtLeast(0)
        val newBagCount = (state.remainingBagCount - actualDrawCount).coerceAtLeast(0)

        val record = TurnRecord(
            turnNumber = state.turnNumber,
            seatIndex = seatIndex,
            playerId = state.seats[seatIndex].playerId,
            action = action,
            formedWords = preview.formedWords,
            scoreDelta = preview.totalScore,
            timestampEpochMs = timestampEpochMs,
            signatureHex = signatureHex
        )

        val challengeMode = !state.ruleset.freePlayHonorRules &&
            state.ruleset.challengePolicy != ChallengePolicy.NONE &&
            state.seats.size >= 2
        val nextPendingChallenge = if (challengeMode) {
            PendingChallenge(
                turnNumber = state.turnNumber,
                moverSeatIndex = seatIndex,
                placedCoords = action.placements.map { it.coord },
                playedTiles = rawPlayedTiles.map { if (it.isBlank) it.copy(assignedBlankSymbol = null) else it },
                drawnReplacementTiles = drawnReplacementTiles,
                scoreDelta = preview.totalScore,
                formedWords = preview.formedWords.map { it.word },
                unverifiedWords = preview.unverifiedWords,
                boardBeforePlay = state.board,
                moverRackBeforePlay = state.racks[seatIndex],
                moverRackCountBeforePlay = state.rackCounts[seatIndex],
                pendingBoardShiftBeforePlay = state.pendingBoardShift,
                lastBoardShiftBeforePlay = state.lastBoardShift,
                shiftHistorySizeBeforePlay = state.shiftHistory.size
            )
        } else {
            null
        }

        val updated = state.copy(
            board = newBoard,
            scores = newScores,
            racks = newRacks,
            rackCounts = newRackCounts,
            remainingBagCount = newBagCount,
            consecutiveScorelessTurns = 0,
            turnHistory = state.turnHistory + record,
            turnNumber = state.turnNumber + 1,
            activeSeatIndex = nextActiveSeat(state, seatIndex),
            pendingChallenge = nextPendingChallenge
        )

        // Check End-Game: Tile Bag empty AND acting Player emptied their Rack
        if (newBagCount == 0 && (newRackCounts[seatIndex] ?: 0) == 0) {
            // In challenge mode the play that decides the result stays open to a challenge; the match
            // ends when the next player accepts it (any move) or the challenge fails.
            // The challenger gets a fresh per-turn clock to answer, as after any other play.
            if (nextPendingChallenge != null) return resetPerTurnClockIfNeeded(updated)
            return finishGoingOut(updated, seatIndex)
        }
        val shifted = ShiftyBoardEngine.advanceShiftIfDue(updated, completedTurnNumber = state.turnNumber)
        val beforeHandicap = resetPerTurnClockIfNeeded(shifted)
        val afterHandicap = applyHandicapBlankIfEligible(beforeHandicap)
        val pendingAfter = afterHandicap.pendingChallenge
        if (pendingAfter == null || afterHandicap.nextHandicapTileId == beforeHandicap.nextHandicapTileId) {
            return afterHandicap
        }
        // The grant was decided on a provisional score. Remember it so an upheld challenge can take it back.
        val grantedSeat = afterHandicap.activeSeatIndex
        return afterHandicap.copy(
            pendingChallenge = pendingAfter.copy(
                handicapGrantSeatIndex = grantedSeat,
                handicapGrantTileId = beforeHandicap.nextHandicapTileId,
                handicapPrevTriggeredTurn = beforeHandicap.handicapLastTriggeredTurnBySeat[grantedSeat]
            )
        )
    }

    /**
     * True when the last play emptied its mover's rack with the bag empty and is still open to a
     * challenge. The next player then challenges it or accepts it (any other move).
     */
    fun isGoingOutChallengePending(state: MatchState): Boolean {
        if (state.status != MatchStatus.IN_PROGRESS) return false
        val pending = state.pendingChallenge ?: return false
        if (state.remainingBagCount != 0) return false
        val moverCount = state.rackCounts[pending.moverSeatIndex] ?: state.racks[pending.moverSeatIndex]?.size ?: return false
        return moverCount == 0
    }

    /** True when a computer is up and the last play has a word its dictionary doesn't know: it challenges. */
    fun shouldComputerChallenge(state: MatchState): Boolean {
        if (state.status != MatchStatus.IN_PROGRESS) return false
        val pending = state.pendingChallenge ?: return false
        return state.activePlayerSeat.kind == PlayerKind.AI &&
            pending.moverSeatIndex != state.activeSeatIndex &&
            pending.unverifiedWords.isNotEmpty()
    }

    /** Accepts a pending going-out play and ends the match with it, as an unchallenged play would. */
    fun acceptGoingOutPlay(state: MatchState): MatchState {
        require(isGoingOutChallengePending(state)) { "No going-out play is waiting for a challenge" }
        return finishGoingOut(state, state.pendingChallenge!!.moverSeatIndex)
    }

    private fun finishGoingOut(state: MatchState, wentOutSeatIndex: Int): MatchState {
        val actor = state.seats[wentOutSeatIndex].displayName
        return finalizeEndGame(
            state = state.copy(pendingChallenge = null),
            wentOutSeatIndex = wentOutSeatIndex,
            reason = "$actor emptied their Rack with an empty Tile Bag",
            endCode = MatchEndCode.PLAYER_EMPTIED_RACK,
            endActorName = actor
        )
    }

    /** Takes back a handicap blank granted on the provisional score of a play that was then voided. */
    private fun revokeProvisionalHandicapGrant(state: MatchState, pending: PendingChallenge): MatchState {
        val seat = pending.handicapGrantSeatIndex ?: return state
        val tileId = pending.handicapGrantTileId ?: return state
        val rack = state.racks[seat]
        val racks = if (rack != null) state.racks + (seat to rack.filterNot { it.id == tileId }) else state.racks
        // The seat hasn't moved since the grant, so it still holds the blank even where its rack is hidden.
        val count = state.rackCounts[seat] ?: rack?.size
        val counts = if (count != null) state.rackCounts + (seat to (count - 1).coerceAtLeast(0)) else state.rackCounts
        val prev = pending.handicapPrevTriggeredTurn
        val triggered = if (prev == null) {
            state.handicapLastTriggeredTurnBySeat - seat
        } else {
            state.handicapLastTriggeredTurnBySeat + (seat to prev)
        }
        // Hand the id back when this was the latest grant, so the tile tracker (which counts grants from
        // the allocation counter) no longer reports the revoked blank as part of the inventory.
        val nextId = if (state.nextHandicapTileId == tileId + 1) tileId else state.nextHandicapTileId
        return state.copy(
            racks = racks,
            rackCounts = counts,
            handicapLastTriggeredTurnBySeat = triggered,
            nextHandicapTileId = nextId
        )
    }

    /**
     * Resolves an opponent's formal word challenge against [MatchState.pendingChallenge] (Issue #17).
     *
     * - If any formed word is NOT in [lexicon]: the challenge is **upheld** — the mover's tiles are
     *   retracted to their rack, drawn replacement tiles are returned to the bag, points are reverted,
     *   and turn stays on [challengerSeatIndex].
     * - If all formed words ARE valid: the challenge **fails** — under [ChallengePolicy.DOUBLE_CHALLENGE]
     *   the challenger loses their turn; under [ChallengePolicy.FIVE_POINT_PENALTY] the mover receives
     *   +5 bonus points and the challenger keeps their turn.
     */
    fun applyChallenge(
        state: MatchState,
        challengerSeatIndex: Int,
        lexicon: CompositeLexicon,
        timestampEpochMs: Long = CorePlatform.currentTimeMillis()
    ): ChallengeOutcome {
        require(state.status == MatchStatus.IN_PROGRESS) { "Match is not in progress" }
        val pending = requireNotNull(state.pendingChallenge) { "No pending play to challenge" }
        require(challengerSeatIndex == state.activeSeatIndex) { "Only the active player may challenge" }
        require(challengerSeatIndex != pending.moverSeatIndex) { "A player cannot challenge their own play" }

        // Judge against the dictionary as it was when the play was made (recorded in unverifiedWords).
        // Overrides approved since then only apply to future turns.
        val invalidWords = pending.unverifiedWords.distinct()
        if (invalidWords.isNotEmpty()) {
            // Challenge upheld: retract tiles (and any post-turn Shifty shift / Steal-the-Blank swap),
            // restore mover rack, revert score, and drop the voided play.
            val revertedBoard = pending.boardBeforePlay ?: state.board.withoutPlacements(pending.placedCoords)
            val revertedScores = state.scores.toMutableMap().apply {
                put(pending.moverSeatIndex, (get(pending.moverSeatIndex) ?: 0) - pending.scoreDelta)
            }
            val drawnIds = pending.drawnReplacementTiles.map { it.id }.toSet()
            val revertedRacks = state.racks.toMutableMap()
            val prePlayRack = pending.moverRackBeforePlay
            if (prePlayRack != null) {
                revertedRacks[pending.moverSeatIndex] = prePlayRack
            } else {
                val moverRack = state.racks[pending.moverSeatIndex]
                if (moverRack != null) {
                    revertedRacks[pending.moverSeatIndex] =
                        moverRack.filterNot { it.id in drawnIds } + pending.playedTiles
                }
            }
            val revertedCounts = state.rackCounts.toMutableMap().apply {
                val preCount = pending.moverRackCountBeforePlay
                if (preCount != null) {
                    put(pending.moverSeatIndex, preCount)
                } else {
                    val cur = get(pending.moverSeatIndex) ?: 0
                    put(
                        pending.moverSeatIndex,
                        (cur - pending.drawnReplacementTiles.size + pending.playedTiles.size).coerceAtLeast(0)
                    )
                }
            }
            val revertedBagCount = state.remainingBagCount + pending.drawnReplacementTiles.size
            val revertedHistory = state.turnHistory.filterNot { it.turnNumber == pending.turnNumber }
            val revertedPendingShift = if (pending.shiftHistorySizeBeforePlay != null) {
                pending.pendingBoardShiftBeforePlay
            } else {
                state.pendingBoardShift
            }
            val revertedLastShift = if (pending.shiftHistorySizeBeforePlay != null) {
                pending.lastBoardShiftBeforePlay
            } else {
                state.lastBoardShift
            }
            val revertedShiftHistory = pending.shiftHistorySizeBeforePlay?.let { size ->
                state.shiftHistory.take(size.coerceAtLeast(0))
            } ?: state.shiftHistory
            val rawRevertedState = state.copy(
                board = revertedBoard,
                scores = revertedScores,
                racks = revertedRacks,
                rackCounts = revertedCounts,
                remainingBagCount = revertedBagCount,
                turnHistory = revertedHistory,
                consecutiveScorelessTurns = state.consecutiveScorelessTurns + 1,
                pendingChallenge = null,
                pendingBoardShift = revertedPendingShift,
                lastBoardShift = revertedLastShift,
                shiftHistory = revertedShiftHistory
            )
            val shiftedReverted = ShiftyBoardEngine.advanceShiftIfDue(
                state = revokeProvisionalHandicapGrant(rawRevertedState, pending),
                completedTurnNumber = (pending.turnNumber - 1).coerceAtLeast(0)
            )
            // Re-check eligibility against the settled scores.
            val nextState = applyHandicapBlankIfEligible(shiftedReverted)
            return ChallengeOutcome(
                newState = nextState,
                upheld = true,
                invalidWords = invalidWords,
                returnedDrawnTilesToBag = pending.drawnReplacementTiles
            )
        }

        // Challenge unsuccessful: all words are valid in the dictionary!
        val wentOut = isGoingOutChallengePending(state)
        return when (state.ruleset.challengePolicy) {
            ChallengePolicy.FIVE_POINT_PENALTY -> {
                val updatedScores = state.scores.toMutableMap().apply {
                    put(pending.moverSeatIndex, (get(pending.moverSeatIndex) ?: 0) + FAILED_CHALLENGE_BONUS)
                }
                // The bonus has no turn record of its own, so replays need it here to reach the final scores.
                val settled = state.copy(
                    scores = updatedScores,
                    scoreAdjustments = state.scoreAdjustments + ScoreAdjustmentRecord(
                        turnNumber = pending.turnNumber,
                        seatIndex = pending.moverSeatIndex,
                        delta = FAILED_CHALLENGE_BONUS
                    )
                )
                if (wentOut) {
                    return ChallengeOutcome(
                        newState = finishGoingOut(settled, pending.moverSeatIndex),
                        upheld = false,
                        invalidWords = emptyList(),
                        returnedDrawnTilesToBag = emptyList()
                    )
                }
                val postChallenge = ShiftyBoardEngine.advanceShiftIfDue(
                    settled.copy(pendingChallenge = null),
                    completedTurnNumber = pending.turnNumber
                )
                ChallengeOutcome(
                    newState = postChallenge,
                    upheld = false,
                    invalidWords = emptyList(),
                    returnedDrawnTilesToBag = emptyList()
                )
            }
            else -> {
                if (wentOut) {
                    return ChallengeOutcome(
                        newState = finishGoingOut(state, pending.moverSeatIndex),
                        upheld = false,
                        invalidWords = emptyList(),
                        returnedDrawnTilesToBag = emptyList()
                    )
                }
                // DOUBLE_CHALLENGE: challenger forfeits their turn
                val passed = applyPass(
                    state = state.copy(pendingChallenge = null),
                    seatIndex = challengerSeatIndex,
                    timestampEpochMs = timestampEpochMs
                )
                ChallengeOutcome(
                    newState = passed,
                    upheld = false,
                    invalidWords = emptyList(),
                    returnedDrawnTilesToBag = emptyList()
                )
            }
        }
    }

    fun applyPass(
        state: MatchState,
        seatIndex: Int,
        timestampEpochMs: Long = CorePlatform.currentTimeMillis(),
        signatureHex: String = ""
    ): MatchState {
        require(state.status == MatchStatus.IN_PROGRESS) { "Match is not in progress" }
        require(seatIndex == state.activeSeatIndex) { "Not seat $seatIndex's turn" }
        // Passing instead of challenging a going-out play accepts it.
        if (isGoingOutChallengePending(state)) return acceptGoingOutPlay(state)

        val record = TurnRecord(
            turnNumber = state.turnNumber,
            seatIndex = seatIndex,
            playerId = state.seats[seatIndex].playerId,
            action = TurnAction.Pass,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = timestampEpochMs,
            signatureHex = signatureHex
        )
        val newScoreless = state.consecutiveScorelessTurns + 1
        val activePlayerCount = state.seats.size - state.resignedSeats.size
        val threshold = state.ruleset.scorelessTurnsMultiplier * activePlayerCount

        val updated = state.copy(
            consecutiveScorelessTurns = newScoreless,
            turnHistory = state.turnHistory + record,
            turnNumber = state.turnNumber + 1,
            activeSeatIndex = nextActiveSeat(state, seatIndex),
            pendingChallenge = null
        )
        if (newScoreless >= threshold) {
            return finalizeEndGame(
                state = updated,
                wentOutSeatIndex = null,
                reason = "Ended after $newScoreless consecutive scoreless Turns",
                endCode = MatchEndCode.CONSECUTIVE_SCORELESS_TURNS
            )
        }
        val shifted = ShiftyBoardEngine.advanceShiftIfDue(updated, completedTurnNumber = state.turnNumber)
        return applyHandicapBlankIfEligible(resetPerTurnClockIfNeeded(shifted))
    }

    fun applyTileSwap(
        state: MatchState,
        seatIndex: Int,
        swappedTileIds: List<Int>,
        replacementTiles: List<Tile>,
        timestampEpochMs: Long = CorePlatform.currentTimeMillis(),
        signatureHex: String = ""
    ): MatchState {
        require(state.status == MatchStatus.IN_PROGRESS) { "Match is not in progress" }
        require(seatIndex == state.activeSeatIndex) { "Not seat $seatIndex's turn" }
        require(swappedTileIds.isNotEmpty()) { "Must swap at least 1 Tile" }
        require(swappedTileIds.distinct().size == swappedTileIds.size) { "Each Tile can be swapped only once" }
        require(state.remainingBagCount >= state.ruleset.minBagSizeForSwap) {
            "Tile Swap requires at least ${state.ruleset.minBagSizeForSwap} Tiles in the Tile Bag (have ${state.remainingBagCount})"
        }
        require(swappedTileIds.size <= state.remainingBagCount) {
            "Cannot swap more Tiles than remain in the Tile Bag"
        }

        val newRacks = state.racks.toMutableMap()
        val currentRack = state.racks[seatIndex]
        if (currentRack != null && replacementTiles.isNotEmpty()) {
            val swappedSet = swappedTileIds.toSet()
            require(swappedSet.all { id -> currentRack.any { it.id == id } }) {
                "All swapped Tile IDs must belong to Player's Rack"
            }
            require(replacementTiles.size == swappedTileIds.size) {
                "Replacement Tile count must match swapped count"
            }
            newRacks[seatIndex] = currentRack.filterNot { it.id in swappedSet } + replacementTiles
        }

        val record = TurnRecord(
            turnNumber = state.turnNumber,
            seatIndex = seatIndex,
            playerId = state.seats[seatIndex].playerId,
            action = TurnAction.TileSwap(swappedTileIds),
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = timestampEpochMs,
            signatureHex = signatureHex
        )

        val newScoreless = state.consecutiveScorelessTurns + 1
        val activePlayerCount = state.seats.size - state.resignedSeats.size
        val threshold = state.ruleset.scorelessTurnsMultiplier * activePlayerCount

        val updated = state.copy(
            racks = newRacks,
            consecutiveScorelessTurns = newScoreless,
            turnHistory = state.turnHistory + record,
            turnNumber = state.turnNumber + 1,
            activeSeatIndex = nextActiveSeat(state, seatIndex),
            pendingChallenge = null
        )
        if (newScoreless >= threshold) {
            return finalizeEndGame(
                state = updated,
                wentOutSeatIndex = null,
                reason = "Ended after $newScoreless consecutive scoreless Turns",
                endCode = MatchEndCode.CONSECUTIVE_SCORELESS_TURNS
            )
        }
        val shifted = ShiftyBoardEngine.advanceShiftIfDue(updated, completedTurnNumber = state.turnNumber)
        return applyHandicapBlankIfEligible(resetPerTurnClockIfNeeded(shifted))
    }

    fun applyResign(
        state: MatchState,
        seatIndex: Int,
        timestampEpochMs: Long = CorePlatform.currentTimeMillis(),
        signatureHex: String = "",
        dueToClockExpiry: Boolean = false
    ): MatchState {
        require(state.status == MatchStatus.IN_PROGRESS || state.status == MatchStatus.PAUSED_DISCONNECTED) {
            "Match already finished"
        }
        require(seatIndex !in state.resignedSeats) { "Seat $seatIndex already resigned" }

        val record = TurnRecord(
            turnNumber = state.turnNumber,
            seatIndex = seatIndex,
            playerId = state.seats[seatIndex].playerId,
            action = TurnAction.Resign,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = timestampEpochMs,
            signatureHex = signatureHex
        )
        val newResigned = state.resignedSeats + seatIndex
        val remainingSeats = state.seats.indices.filter { it !in newResigned }

        if (remainingSeats.size <= 1) {
            val actor = state.seats[seatIndex].displayName
            val winnerName = remainingSeats.firstOrNull()?.let { state.seats[it].displayName } ?: "None"
            return state.copy(
                resignedSeats = newResigned,
                turnHistory = state.turnHistory + record,
                turnNumber = state.turnNumber + 1,
                status = MatchStatus.FINISHED,
                endReason = if (dueToClockExpiry) "$actor ran out of time; $winnerName wins" else "$actor resigned; $winnerName wins",
                endCode = if (dueToClockExpiry) MatchEndCode.CLOCK_EXPIRED else MatchEndCode.ALL_OPPONENTS_RESIGNED,
                endActorName = actor
            )
        }

        val nextSeat = if (state.activeSeatIndex == seatIndex) {
            nextActiveSeat(state.copy(resignedSeats = newResigned), seatIndex)
        } else {
            state.activeSeatIndex
        }
        val next = state.copy(
            resignedSeats = newResigned,
            activeSeatIndex = nextSeat,
            turnHistory = state.turnHistory + record,
            turnNumber = state.turnNumber + 1
        )
        // The next player gets a fresh per-turn clock; an off-turn resignation leaves the active clock alone.
        return if (nextSeat != state.activeSeatIndex) resetPerTurnClockIfNeeded(next) else next
    }

    /**
     * Advances the active Player's Match Clock by elapsedMillis and applies expiry rules.
     */
    fun tickClock(state: MatchState, elapsedMillis: Long, timestampEpochMs: Long = CorePlatform.currentTimeMillis()): MatchState {
        if (state.status != MatchStatus.IN_PROGRESS || elapsedMillis <= 0L) return state
        val clockCfg = state.ruleset.matchClock
        if (clockCfg.mode == MatchClockMode.NONE) return state

        val seat = state.activeSeatIndex
        val prevRemaining = state.remainingClockMillis[seat] ?: return state
        val newRemaining = prevRemaining - elapsedMillis
        val updatedClocks = state.remainingClockMillis.toMutableMap()
        updatedClocks[seat] = newRemaining

        return when (clockCfg.mode) {
            MatchClockMode.NONE -> state
            MatchClockMode.PER_TURN -> {
                if (newRemaining <= 0L) {
                    applyPass(state.copy(remainingClockMillis = updatedClocks), seat, timestampEpochMs)
                } else {
                    state.copy(remainingClockMillis = updatedClocks)
                }
            }
            MatchClockMode.CHESS_CLOCK -> {
                if (newRemaining <= 0L && clockCfg.overtimePolicy == ChessOvertimePolicy.FORFEIT_ON_EXPIRY) {
                    applyResign(state.copy(remainingClockMillis = updatedClocks), seat, timestampEpochMs, dueToClockExpiry = true)
                } else if (newRemaining < 0L && clockCfg.overtimePolicy == ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE) {
                    val prevOvertimeMins = if (prevRemaining < 0L) ((-prevRemaining + 59_999L) / 60_000L).toInt() else 0
                    val newOvertimeMins = ((-newRemaining + 59_999L) / 60_000L).toInt()
                    val deltaMins = (newOvertimeMins - prevOvertimeMins).coerceAtLeast(0)
                    val newScores = state.scores.toMutableMap()
                    val penalty = deltaMins * clockCfg.overtimePenaltyPerMinute
                    if (penalty > 0) {
                        newScores[seat] = (newScores[seat] ?: 0) - penalty
                    }
                    val adjustments = if (penalty > 0) {
                        state.scoreAdjustments + ScoreAdjustmentRecord(state.turnNumber, seat, -penalty)
                    } else {
                        state.scoreAdjustments
                    }
                    state.copy(remainingClockMillis = updatedClocks, scores = newScores, scoreAdjustments = adjustments)
                } else {
                    state.copy(remainingClockMillis = updatedClocks)
                }
            }
        }
    }

    /**
     * Applies an approved mid-Match Word Override when Override Lock was disabled pre-Match.
     * Applies strictly to future Turns; never invalidates already-played words.
     */
    fun applyApprovedWordOverride(
        state: MatchState,
        proposal: OverrideProposal,
        lexicon: CompositeLexicon
    ): MatchState {
        require(!state.ruleset.overrideLock) { "Word Overrides are locked for this Match (Override Lock is enabled)" }
        val humanIds = state.seats.filter { it.kind == PlayerKind.HUMAN && it.seatIndex !in state.resignedSeats }
            .map { it.playerId }.toSet()
        require(proposal.isUnanimouslyApproved(humanIds)) {
            "Mid-Match Word Override requires unanimous approval from all active human Players"
        }

        val normalized = proposal.word.trim().uppercase()
        val current = state.activeOverrides
        val updatedOverrides = if (proposal.isBan) {
            current.copy(
                bannedWords = current.bannedWords + normalized,
                addedWords = current.addedWords - normalized
            )
        } else {
            current.copy(
                addedWords = current.addedWords + normalized,
                bannedWords = current.bannedWords - normalized
            )
        }
        lexicon.applyOverrides(updatedOverrides)
        return state.copy(activeOverrides = updatedOverrides)
    }

    /**
     * The score change end-game rack scoring gives each seat: minus its rack's points, and the
     * player who went out (if any) gains everyone else's rack points.
     */
    fun endGameRackScoreDeltas(
        seats: List<PlayerSeat>,
        wentOutSeatIndex: Int?,
        finalRacks: Map<Int, List<Tile>>
    ): Map<Int, Int> {
        val deltas = LinkedHashMap<Int, Int>()
        var totalRemainingPoints = 0
        for (seat in seats) {
            if (seat.seatIndex == wentOutSeatIndex) continue
            val rackSum = finalRacks[seat.seatIndex].orEmpty().sumOf { it.points }
            deltas[seat.seatIndex] = -rackSum
            totalRemainingPoints += rackSum
        }
        if (wentOutSeatIndex != null) deltas[wentOutSeatIndex] = totalRemainingPoints
        return deltas
    }

    /**
     * Applies classic end-game remaining-rack scoring:
     * Each Player with tiles left loses the sum of their Rack points;
     * if a Player went out, they gain the sum of all opponents' remaining Rack points.
     */
    fun finalizeEndGame(
        state: MatchState,
        wentOutSeatIndex: Int?,
        reason: String,
        revealedFinalRacks: Map<Int, List<Tile>> = state.racks,
        endCode: MatchEndCode = MatchEndCode.FINISHED,
        endActorName: String? = null
    ): MatchState {
        val finalScores = state.scores.toMutableMap()
        for ((seatIndex, delta) in endGameRackScoreDeltas(state.seats, wentOutSeatIndex, revealedFinalRacks)) {
            finalScores[seatIndex] = (finalScores[seatIndex] ?: 0) + delta
        }
        return state.copy(
            scores = finalScores,
            status = MatchStatus.FINISHED,
            endReason = reason,
            endCode = endCode,
            endActorName = endActorName
        )
    }

    /**
     * Canonical deterministic payload for Ed25519 signing and independent peer verification.
     */
    fun canonicalTurnPayload(matchId: String, record: TurnRecord): ByteArray {
        val actionDesc = when (val a = record.action) {
            is TurnAction.PlayWords -> {
                val sortedPlacements = a.placements.sortedWith(compareBy({ it.coord.y }, { it.coord.x }))
                    .joinToString(";") { "${it.coord.x},${it.coord.y}:${it.tileId}:${it.assignedBlankSymbol ?: ""}" }
                val loops = a.chosenLoopStarts.entries.sortedBy { it.key }
                    .joinToString(",") { "${it.key}=${it.value}" }
                // Steal the Blank trades are signed too; ordinary plays keep the original payload.
                val exchanges = if (a.blankExchanges.isEmpty()) "" else "|EX:" + a.blankExchanges
                    .sortedWith(compareBy({ it.boardCoord.y }, { it.boardCoord.x }))
                    .joinToString(";") { "${it.boardCoord.x},${it.boardCoord.y}:${it.rackTileId}" }
                "PLAY|$sortedPlacements|$loops$exchanges"
            }
            is TurnAction.TileSwap -> "SWAP|${a.tileIds.sorted().joinToString(",")}"
            is TurnAction.Pass -> "PASS"
            is TurnAction.Resign -> "RESIGN"
        }
        val wordsDesc = record.formedWords.joinToString(",") { "${it.word}:${it.score}" }
        val canonical = "CW-TURN-v1|$matchId|${record.turnNumber}|${record.seatIndex}|${record.playerId}|$actionDesc|$wordsDesc|${record.scoreDelta}|${record.timestampEpochMs}"
        return canonical.encodeToByteArray()
    }

    fun signTurnRecord(matchId: String, record: TurnRecord, privateKeyHex: String): TurnRecord {
        val sig = CorePlatform.signEd25519Hex(canonicalTurnPayload(matchId, record), privateKeyHex)
        return record.copy(signatureHex = sig)
    }

    fun verifyTurnSignature(matchId: String, record: TurnRecord): Boolean {
        if (record.signatureHex.length != 128 || record.playerId.length != 64) return false
        val isHex = { s: String -> s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }
        // Malformed hex is an invalid signature, not an exception for the caller to handle.
        if (!isHex(record.signatureHex) || !isHex(record.playerId)) return false
        return runCatching {
            CorePlatform.verifyEd25519Hex(
                message = canonicalTurnPayload(matchId, record),
                signatureHex = record.signatureHex,
                publicKeyHex = record.playerId
            )
        }.getOrDefault(false)
    }

    private fun nextActiveSeat(state: MatchState, fromSeat: Int): Int {
        val n = state.seats.size
        for (offset in 1..n) {
            val candidate = (fromSeat + offset) % n
            if (candidate !in state.resignedSeats) return candidate
        }
        return fromSeat
    }

    private fun resetPerTurnClockIfNeeded(state: MatchState): MatchState {
        if (state.ruleset.matchClock.mode != MatchClockMode.PER_TURN) return state
        val updated = state.remainingClockMillis.toMutableMap()
        updated[state.activeSeatIndex] = state.ruleset.matchClock.perTurnSeconds * 1000L
        return state.copy(remainingClockMillis = updated)
    }
}
