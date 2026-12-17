package com.competitivewords.core.engine

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Deterministic Daily One-Move Tactical Puzzle generator and evaluator.
 *
 * Everyone playing on the same ISO date (`YYYY-MM-DD`) and language receives the same
 * mid-game 11×11 board cluster and 7-tile rack, competing to find the highest-scoring legal play
 * for a 1–3 star medal.
 */
object DailyPuzzleEngine {

    enum class PuzzleTheme {
        CLASSIC_CROSSWORD,
        BONUS_HUNTER,
        MIRROR_PALINDROME
    }

    data class DailyPuzzleSpec(
        val isoDate: String,
        val languageCode: String,
        val theme: PuzzleTheme,
        val ruleset: Ruleset,
        val board: Board,
        val rack: List<Tile>,
        val optimalPlacements: List<TilePlacementInput>,
        val optimalGhostTiles: Map<Coord, Tile>,
        val optimalDisplayWords: List<String>,
        val optimalScore: Int,
        val oneStarThreshold: Int,
        val twoStarThreshold: Int,
        val threeStarThreshold: Int
    ) {
        fun starsForScore(score: Int): Int = when {
            score <= 0 -> 0
            score >= threeStarThreshold -> 3
            score >= twoStarThreshold -> 2
            score >= oneStarThreshold -> 1
            else -> 1 // Any valid legal play earns at least 1 participation star? Keep strict threshold below!
        }

        fun strictStarsForScore(score: Int): Int = when {
            score <= 0 -> 0
            score >= threeStarThreshold -> 3
            score >= twoStarThreshold -> 2
            score >= oneStarThreshold -> 1
            else -> 0
        }

        fun percentOfOptimal(score: Int): Int =
            if (optimalScore <= 0) 0 else ((score * 100.0) / optimalScore.toDouble()).roundToInt().coerceIn(0, 100)
    }

    data class AttemptResult(
        val isValid: Boolean,
        val score: Int = 0,
        val formedWords: List<FormedWord> = emptyList(),
        val displayWords: List<String> = emptyList(),
        val starsEarned: Int = 0,
        val percentOfOptimal: Int = 0,
        val invalidReason: String? = null,
        val invalidCode: MatchEngine.InvalidMoveCode? = null,
        val invalidWords: List<String> = emptyList()
    )

    fun seedForDate(isoDate: String, languageCode: String = "en"): Long {
        val input = "cw-daily-puzzle-v1|$isoDate|${languageCode.lowercase()}"
        var hash = -3750763034362895579L
        for (ch in input) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    fun themeForDate(isoDate: String): PuzzleTheme {
        val dow = runCatching { LocalDate.parse(isoDate).dayOfWeek }.getOrNull()
        return when (dow) {
            DayOfWeek.FRIDAY, DayOfWeek.SUNDAY -> PuzzleTheme.MIRROR_PALINDROME
            DayOfWeek.WEDNESDAY -> PuzzleTheme.BONUS_HUNTER
            else -> PuzzleTheme.CLASSIC_CROSSWORD
        }
    }

    fun buildPuzzleState(spec: DailyPuzzleSpec): MatchState {
        val seat = PlayerSeat(0, "puzzle-player", "You", PlayerKind.HUMAN)
        return MatchState(
            matchId = "daily-puzzle-${spec.isoDate}-${spec.languageCode}",
            ruleset = spec.ruleset,
            board = spec.board,
            seats = listOf(seat),
            scores = mapOf(0 to 0),
            racks = mapOf(0 to spec.rack),
            rackCounts = mapOf(0 to spec.rack.size),
            remainingBagCount = 0,
            activeSeatIndex = 0,
            turnNumber = 5,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )
    }

    /**
     * Builds the day's puzzle, or returns null when none of the sampled racks has a legal move
     * on the generated board (for example, a lexicon whose only words don't fit the board).
     */
    fun generateDailyPuzzle(
        isoDate: String = LocalDate.now().toString(),
        languageCode: String = "en",
        lexicon: CompositeLexicon,
        lexiconRefs: List<LexiconRef> = emptyList()
    ): DailyPuzzleSpec? =
        // Every player must get the same puzzle and star thresholds for a date, so the searches
        // run to completion instead of stopping at a device-speed-dependent deadline.
        AiPlayerEngine.withDeterministicSearch {
            generateDailyPuzzleDeterministically(isoDate, languageCode, lexicon, lexiconRefs)
        }

    private fun generateDailyPuzzleDeterministically(
        isoDate: String,
        languageCode: String,
        lexicon: CompositeLexicon,
        lexiconRefs: List<LexiconRef>
    ): DailyPuzzleSpec? {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val seed = seedForDate(isoDate, cleanLang)
        val rng = Random(seed)
        val theme = themeForDate(isoDate)

        val bonusSpec = when (theme) {
            PuzzleTheme.BONUS_HUNTER -> BonusLayoutSpec(kind = BonusLayoutKind.SYMMETRIC_RANDOM, seed = seed)
            else -> BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed)
        }
        val mirrorRules = theme == PuzzleTheme.MIRROR_PALINDROME
        val ruleset = Ruleset(
            id = "daily-puzzle-$isoDate-$cleanLang",
            name = "Daily Puzzle $isoDate",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
            bonusLayout = bonusSpec,
            rackSize = 7,
            fullRackBonus = 40,
            languageCodes = listOf(cleanLang),
            lexiconRefs = lexiconRefs,
            overrideLock = true,
            allowReverseHorizontal = mirrorRules,
            allowReverseVertical = mirrorRules,
            doubleBidirectionalWords = mirrorRules,
            triplePalindromeWords = mirrorRules
        )

        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val activeSymbols = dist.specs.filter { !it.isBlank }.map { it.symbol }
        val bagQueue = ArrayDeque(dist.expandToBagTiles().shuffled(rng))

        fun draw(count: Int): List<Tile> = buildList {
            repeat(minOf(count, bagQueue.size)) { add(bagQueue.removeFirst()) }
        }

        val seats = listOf(
            PlayerSeat(0, "puz-a", "A", PlayerKind.AI, aiTier = 8),
            PlayerSeat(1, "puz-b", "B", PlayerKind.AI, aiTier = 8)
        )
        val initialRacks = mapOf(0 to draw(7), 1 to draw(7))
        var simState = MatchEngine.createInitialState(
            matchId = "puzzle-sim-$isoDate",
            ruleset = ruleset,
            seats = seats,
            initialRacks = initialRacks,
            initialRackCounts = mapOf(0 to initialRacks[0]!!.size, 1 to initialRacks[1]!!.size),
            remainingBagCount = bagQueue.size
        )

        // Play 4 fast opening turns to create an authentic, connected mid-game crossword position
        var setupMoves = 0
        for (step in 0 until 6) {
            if (setupMoves >= 4 || simState.status != MatchStatus.IN_PROGRESS) break
            val seatIdx = simState.activeSeatIndex
            val decision = AiPlayerEngine.decide(
                state = simState,
                seatIndex = seatIdx,
                lexicon = lexicon,
                tier = 8,
                activeSymbols = activeSymbols,
                budgetMs = 2_000L,
                rng = Random(seed + step * 97L),
                coachMode = RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE
            )
            val play = decision.action as? TurnAction.PlayWords
            if (play != null) {
                val drawn = draw(play.placements.size)
                simState = MatchEngine.applyPlayWords(
                    state = simState,
                    seatIndex = seatIdx,
                    action = play,
                    lexicon = lexicon,
                    drawnReplacementTiles = drawn
                )
                setupMoves++
            } else {
                simState = MatchEngine.applyPass(simState, seatIdx)
            }
        }

        val puzzleBoard = simState.board
        var bestRack = simState.racks[simState.activeSeatIndex].orEmpty()
        var bestCandidate: AiPlayerEngine.ScoredCandidate? = null

        // Sample up to 3 candidate racks from the deterministic bag and pick the richest tactical puzzle
        for (attempt in 0 until 3) {
            val candidateRack = if (attempt == 0) {
                simState.racks[simState.activeSeatIndex].orEmpty()
            } else {
                draw(7).ifEmpty { break }
            }
            val evalState = MatchState(
                matchId = "puzzle-eval-$isoDate-$attempt",
                ruleset = ruleset,
                board = puzzleBoard,
                seats = listOf(PlayerSeat(0, "puzzle-player", "You", PlayerKind.HUMAN)),
                scores = mapOf(0 to 0),
                racks = mapOf(0 to candidateRack),
                rackCounts = mapOf(0 to candidateRack.size),
                remainingBagCount = 0,
                activeSeatIndex = 0,
                turnNumber = setupMoves + 1,
                consecutiveScorelessTurns = 0,
                status = MatchStatus.IN_PROGRESS
            )
            val decision = AiPlayerEngine.decide(
                state = evalState,
                seatIndex = 0,
                lexicon = lexicon,
                tier = 12,
                activeSymbols = activeSymbols,
                budgetMs = 2_500L,
                rng = Random(seed + 1000L + attempt * 31L),
                coachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS
            )
            val chosen = decision.chosen
            if (chosen != null && (bestCandidate == null || chosen.rawScore > bestCandidate.rawScore)) {
                bestCandidate = chosen
                bestRack = candidateRack
                if (chosen.rawScore >= 28) break
            }
        }

        val solution = bestCandidate?.takeIf { it.action.placements.isNotEmpty() } ?: return null
        val optPlacements = solution.action.placements
        val optGhost = solution.placedTiles.associate { it.coord to it.tile }
        val optDisplayWords = solution.displayWords
        val optScore = solution.rawScore

        val oneStar = ceil(optScore * 0.50).toInt().coerceAtLeast(1)
        val twoStar = ceil(optScore * 0.75).toInt().coerceAtLeast(oneStar)
        val threeStar = ceil(optScore * 0.92).toInt().coerceAtLeast(twoStar)

        return DailyPuzzleSpec(
            isoDate = isoDate,
            languageCode = cleanLang,
            theme = theme,
            ruleset = ruleset,
            board = puzzleBoard,
            rack = bestRack,
            optimalPlacements = optPlacements,
            optimalGhostTiles = optGhost,
            optimalDisplayWords = optDisplayWords,
            optimalScore = optScore,
            oneStarThreshold = oneStar,
            twoStarThreshold = twoStar,
            threeStarThreshold = threeStar
        )
    }

    fun evaluateAttempt(
        spec: DailyPuzzleSpec,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): AttemptResult {
        val state = buildPuzzleState(spec)
        return when (val preview = MatchEngine.previewPlay(state, 0, TurnAction.PlayWords(placements), lexicon)) {
            is MatchEngine.MovePreviewResult.Valid -> {
                val stars = spec.strictStarsForScore(preview.totalScore)
                AttemptResult(
                    isValid = true,
                    score = preview.totalScore,
                    formedWords = preview.formedWords,
                    displayWords = preview.formedWords.map { it.displayLabel() },
                    starsEarned = stars,
                    percentOfOptimal = spec.percentOfOptimal(preview.totalScore)
                )
            }
            is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> {
                AttemptResult(
                    isValid = false,
                    invalidReason = "Ambiguous closed-loop word",
                    invalidCode = MatchEngine.InvalidMoveCode.UNKNOWN
                )
            }
            is MatchEngine.MovePreviewResult.Invalid -> {
                AttemptResult(
                    isValid = false,
                    invalidReason = preview.reason,
                    invalidCode = preview.code,
                    invalidWords = preview.invalidWords
                )
            }
        }
    }

    fun formatShareCard(
        spec: DailyPuzzleSpec,
        playerScore: Int,
        starsEarned: Int
    ): String {
        val starStr = "★".repeat(starsEarned.coerceIn(0, 3)) + "☆".repeat((3 - starsEarned).coerceIn(0, 3))
        val pct = spec.percentOfOptimal(playerScore)
        val themeTag = when (spec.theme) {
            PuzzleTheme.MIRROR_PALINDROME -> " • →↓←↑ ↔×2 ×3"
            PuzzleTheme.BONUS_HUNTER -> " • Bonus Hunter"
            PuzzleTheme.CLASSIC_CROSSWORD -> ""
        }
        return buildString {
            appendLine("Daily One-Move Puzzle • ${spec.isoDate}$themeTag")
            appendLine("$starStr  $playerScore / ${spec.optimalScore} pts ($pct%)")
            append(MatchShareCardFormatter.renderEmojiMiniGrid(spec.board))
        }
    }
}
