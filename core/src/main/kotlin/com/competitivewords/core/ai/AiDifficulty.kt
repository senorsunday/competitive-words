package com.competitivewords.core.ai

import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.PlayerSeat

/**
 * Behaviour knobs for one AI difficulty level.
 *
 * Levels are designed to feel clearly different, not just "a bit more random":
 * - Levels 1–3 know only everyday words, place few tiles, overlook parts of the board and aim for
 *   a modest score, like a casual human player.
 * - Levels 4–6 widen vocabulary, notice the whole board, and start valuing the tiles they keep.
 * - Levels 7–9 play like club players: they know the short "game words", manage their rack, swap
 *   bad racks, defend bonus squares and adapt to the score.
 * - Levels 10–12 also look ahead at the opponent's likely reply (Monte-Carlo sampling from the unseen
 *   tiles only — never the real hidden racks) and play exact endgames when the bag is empty.
 */
data class AiDifficultyProfile(
    val level: Int,
    val name: String,
    /** One plain-English sentence describing how this level plays. */
    val summary: String,
    /** Highest word-familiarity rank this level "knows" (Int.MAX_VALUE = full dictionary). */
    val vocabularyRankLimit: Int,
    /** Words of this length or shorter are always known (club players memorise the two- and three-letter words). */
    val knowsAllWordsUpToLength: Int,
    /** Most tiles placed in one turn (human-like restraint at low levels). */
    val maxTilesPlaced: Int,
    /** Longest main word this level will form. */
    val maxWordLength: Int,
    /** Fraction of possible play spots this level notices each turn (1.0 = the whole board). */
    val boardVision: Double,
    /** When set, aims for roughly this fraction of the best available score instead of the maximum. */
    val targetScoreFraction: Double?,
    /** Randomness when choosing among good moves (0 = always the best evaluated move). */
    val choiceTemperature: Double,
    /** How much the value of the tiles kept on the rack matters. */
    val leaveWeight: Double,
    /** How much opening or closing bonus squares for the opponent matters. */
    val defenseWeight: Double,
    /** 0 = only swaps when no word can be played; 1 = swaps truly awful racks; 2 = full equity-based swaps. */
    val swapSkill: Int,
    /** How strongly the level adapts to leading (defend) or trailing (open up). 0..1. */
    val scoreAwareness: Double,
    /** 0 = none, 1 = sheds heavy tiles & values going out, 2 = tracks unseen tiles, 3 = also simulates the opponent's reply. */
    val endgameSkill: Int,
    /** Number of top moves checked against sampled opponent replies (0 = no look-ahead). */
    val lookaheadMoves: Int,
    /** Opponent racks sampled per checked move. */
    val lookaheadSamples: Int,
    /** Weight of the opponent's best sampled reply in the final decision. */
    val lookaheadWeight: Double
) {
    val label: String get() = "Level $level — $name"
}

object AiDifficulty {
    const val MIN_LEVEL = 1
    const val MAX_LEVEL = PlayerSeat.MAX_AI_LEVEL

    // Familiarity ranks match the bundled English lexicon's SCOWL buckets (see scripts/fetch-enable-lexicon.py).
    private const val EVERYDAY_4K = 4_010
    private const val COMMON_11K = 11_096
    private const val STANDARD_40K = 39_932
    private const val STANDARD_45K = 44_653
    private const val BROAD_62K = 62_285
    private const val BROAD_67K = 67_054
    private const val LARGE_76K = 76_441
    private const val LARGE_104K = 104_334
    private const val FULL = Int.MAX_VALUE
    private const val UNLIMITED = 100

    val profiles: List<AiDifficultyProfile> = listOf(
        AiDifficultyProfile(
            level = 1, name = "Beginner",
            summary = "Plays short, everyday words and often misses bonus squares. Great for learning.",
            vocabularyRankLimit = EVERYDAY_4K, knowsAllWordsUpToLength = 0,
            maxTilesPlaced = 4, maxWordLength = 6, boardVision = 0.38,
            targetScoreFraction = 0.35, choiceTemperature = 3.5,
            leaveWeight = 0.0, defenseWeight = 0.0, swapSkill = 0, scoreAwareness = 0.0,
            endgameSkill = 0, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 2, name = "Novice",
            summary = "Sticks to common words and only sometimes spots a bonus square.",
            vocabularyRankLimit = COMMON_11K, knowsAllWordsUpToLength = 0,
            maxTilesPlaced = 5, maxWordLength = 7, boardVision = 0.52,
            targetScoreFraction = 0.48, choiceTemperature = 3.5,
            leaveWeight = 0.0, defenseWeight = 0.0, swapSkill = 0, scoreAwareness = 0.0,
            endgameSkill = 0, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 3, name = "Casual",
            summary = "Everyday vocabulary and relaxed play: a friendly, low-pressure game.",
            vocabularyRankLimit = STANDARD_40K, knowsAllWordsUpToLength = 0,
            maxTilesPlaced = 6, maxWordLength = 8, boardVision = 0.66,
            targetScoreFraction = 0.60, choiceTemperature = 3.2,
            leaveWeight = 0.15, defenseWeight = 0.0, swapSkill = 0, scoreAwareness = 0.0,
            endgameSkill = 0, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 4, name = "Friendly",
            summary = "Uses familiar words, finds most bonus squares and starts keeping good letters.",
            vocabularyRankLimit = STANDARD_45K, knowsAllWordsUpToLength = 0,
            maxTilesPlaced = 7, maxWordLength = 10, boardVision = 0.78,
            targetScoreFraction = 0.72, choiceTemperature = 2.8,
            leaveWeight = 0.30, defenseWeight = 0.10, swapSkill = 1, scoreAwareness = 0.0,
            endgameSkill = 1, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 5, name = "Intermediate",
            summary = "Good vocabulary; balances points against keeping a useful rack.",
            vocabularyRankLimit = BROAD_62K, knowsAllWordsUpToLength = 0,
            maxTilesPlaced = 7, maxWordLength = 12, boardVision = 0.86,
            targetScoreFraction = 0.82, choiceTemperature = 2.5,
            leaveWeight = 0.45, defenseWeight = 0.25, swapSkill = 1, scoreAwareness = 0.2,
            endgameSkill = 1, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 6, name = "Skilled",
            summary = "Strong vocabulary, sees almost the whole board and swaps away bad tiles.",
            vocabularyRankLimit = BROAD_67K, knowsAllWordsUpToLength = 0,
            maxTilesPlaced = UNLIMITED, maxWordLength = UNLIMITED, boardVision = 0.92,
            targetScoreFraction = 0.91, choiceTemperature = 2.2,
            leaveWeight = 0.60, defenseWeight = 0.40, swapSkill = 2, scoreAwareness = 0.35,
            endgameSkill = 1, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 7, name = "Club Player",
            summary = "Knows all two-letter game words (like QI and ZA) and manages its rack carefully.",
            vocabularyRankLimit = LARGE_76K, knowsAllWordsUpToLength = 2,
            maxTilesPlaced = UNLIMITED, maxWordLength = UNLIMITED, boardVision = 1.0,
            targetScoreFraction = null, choiceTemperature = 2.2,
            leaveWeight = 0.75, defenseWeight = 0.55, swapSkill = 2, scoreAwareness = 0.5,
            endgameSkill = 2, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 8, name = "Strong Club",
            summary = "Large vocabulary, guards bonus squares and plays to the score.",
            vocabularyRankLimit = LARGE_104K, knowsAllWordsUpToLength = 3,
            maxTilesPlaced = UNLIMITED, maxWordLength = UNLIMITED, boardVision = 1.0,
            targetScoreFraction = null, choiceTemperature = 1.0,
            leaveWeight = 0.90, defenseWeight = 0.75, swapSkill = 2, scoreAwareness = 0.7,
            endgameSkill = 2, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 9, name = "Expert",
            summary = "Full dictionary with careful defense, smart swaps and a sharp endgame.",
            vocabularyRankLimit = FULL, knowsAllWordsUpToLength = 3,
            maxTilesPlaced = UNLIMITED, maxWordLength = UNLIMITED, boardVision = 1.0,
            targetScoreFraction = null, choiceTemperature = 0.0,
            leaveWeight = 1.0, defenseWeight = 0.90, swapSkill = 2, scoreAwareness = 0.85,
            endgameSkill = 2, lookaheadMoves = 0, lookaheadSamples = 0, lookaheadWeight = 0.0
        ),
        AiDifficultyProfile(
            level = 10, name = "Master",
            summary = "Also checks what you could score next before choosing its move.",
            vocabularyRankLimit = FULL, knowsAllWordsUpToLength = 3,
            maxTilesPlaced = UNLIMITED, maxWordLength = UNLIMITED, boardVision = 1.0,
            targetScoreFraction = null, choiceTemperature = 0.0,
            leaveWeight = 1.0, defenseWeight = 1.0, swapSkill = 2, scoreAwareness = 1.0,
            endgameSkill = 3, lookaheadMoves = 6, lookaheadSamples = 2, lookaheadWeight = 0.40
        ),
        AiDifficultyProfile(
            level = 11, name = "Champion",
            summary = "Tournament strength: tracks unseen tiles and looks further ahead.",
            vocabularyRankLimit = FULL, knowsAllWordsUpToLength = 3,
            maxTilesPlaced = UNLIMITED, maxWordLength = UNLIMITED, boardVision = 1.0,
            targetScoreFraction = null, choiceTemperature = 0.0,
            leaveWeight = 1.0, defenseWeight = 1.0, swapSkill = 2, scoreAwareness = 1.0,
            endgameSkill = 3, lookaheadMoves = 8, lookaheadSamples = 3, lookaheadWeight = 0.52
        ),
        AiDifficultyProfile(
            level = 12, name = "Grandmaster",
            summary = "The strongest computer: deepest look-ahead and best endgame. Expect a fight!",
            vocabularyRankLimit = FULL, knowsAllWordsUpToLength = 3,
            maxTilesPlaced = UNLIMITED, maxWordLength = UNLIMITED, boardVision = 1.0,
            targetScoreFraction = null, choiceTemperature = 0.0,
            leaveWeight = 1.0, defenseWeight = 1.0, swapSkill = 2, scoreAwareness = 1.0,
            endgameSkill = 3, lookaheadMoves = 12, lookaheadSamples = 4, lookaheadWeight = 0.65
        )
    )

    fun profile(level: Int): AiDifficultyProfile = profiles[level.coerceIn(MIN_LEVEL, MAX_LEVEL) - 1]

    fun label(level: Int): String = profile(level).label

    fun name(level: Int): String = profile(level).name

    /** Four broad bands used by the Home screen quick-play picker. */
    enum class Band(val label: String, val levels: IntRange, val presetLevel: Int) {
        EASY("Easy", 1..3, 2),
        MEDIUM("Medium", 4..6, 5),
        HARD("Hard", 7..9, 8),
        EXPERT("Expert", 10..12, 11);

        companion object {
            fun of(level: Int): Band = entries.first { level.coerceIn(MIN_LEVEL, MAX_LEVEL) in it.levels }
        }
    }

    fun styleName(style: AiStyle): String = when (style) {
        AiStyle.BALANCED -> "Balanced"
        AiStyle.AGGRESSIVE -> "Bold"
        AiStyle.DEFENSIVE -> "Careful"
        AiStyle.WORDSMITH -> "Wordsmith"
    }

    fun styleSummary(style: AiStyle): String = when (style) {
        AiStyle.BALANCED -> "Plays the best all-round move."
        AiStyle.AGGRESSIVE -> "Opens up the board and chases big seven-letter plays."
        AiStyle.DEFENSIVE -> "Blocks bonus squares and gives you few easy chances."
        AiStyle.WORDSMITH -> "Loves long and unusual words, even for a few less points."
    }
}
