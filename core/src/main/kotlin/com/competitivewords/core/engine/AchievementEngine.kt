package com.competitivewords.core.engine

import com.competitivewords.core.model.BidirectionalWordBonus
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.platform.CorePlatform

enum class AchievementCategory {
    FIRST_STEPS,
    GAME_MODES,
    CHALLENGES,
    MILESTONES,
    WORDCRAFT,
    MASTERY,
    EXPLORER
}

enum class AchievementDifficulty {
    EASY,
    MEDIUM,
    HARD,
    EXPERT
}

enum class BadgeTier {
    BRONZE,
    SILVER,
    GOLD,
    PLATINUM
}

enum class AchievementId {
    // First Steps (trying features & modes for the first time)
    FIRST_SPECIAL_MODE,
    FIRST_DAILY_CHALLENGE,
    FIRST_WORD_LOOKUP,
    FIRST_PUZZLE_EXPORT,
    FIRST_CUSTOM_RULESET,
    FIRST_THEME_CUSTOMIZED,
    FIRST_SHIFTY_PLAY,
    FIRST_GROWING_PLAY,
    FIRST_FFA_PLAY,
    // Game Modes (Strategic & Item modes)
    TERRITORY_VICTOR,
    TERRITORY_CLUSTER_12,
    DRAFT_VICTOR,
    BOMB_DEFUSER_3,
    BOMB_VICTOR,
    COOP_TEAM_VICTORY,
    COOP_GENEROUS_GIFTER,
    KOTH_VICTOR,
    STRATEGIC_ALL_ROUNDER,
    // Challenges (Daily & Solo challenges)
    GRIDLOCK_SOLVER,
    GRIDLOCK_THREE_STARS,
    BRIDGE_CONNECTOR,
    BOARD_CLEAR_PERFECT,
    CLEAR_BAG_VICTORY,
    SPEED_BLITZ_150,
    SPEED_BLITZ_250,
    DAILY_PUZZLE_THREE_STARS,
    // Milestones, Wordcraft, Mastery & Explorer
    FIRST_VICTORY,
    RISING_CHAMPION,
    VETERAN_PLAYER,
    POINT_HARVESTER,
    SCORE_TITAN,
    WORD_COLLECTOR,
    LEXICON_LEGEND,
    BIG_WORD_40,
    MONSTER_WORD_80,
    FIRST_BINGO,
    BINGO_MASTER,
    BEAT_HARD_AI,
    GRANDMASTER_SLAYER,
    DAILY_CHALLENGES_7,
    SOLITAIRE_250,
    WRAP_NAVIGATOR,
    ARCHITECT,
    POLYGLOT,
    FOUR_WAY_THINKER,
    MIRROR_MASTER,
    PALINDROME_WIZARD,
    HINT_FREE_STREAK_5,
    // Unified skill, target-word, wordcraft, and board-geometry achievements (also item unlocks)
    ITEM_DROP_HUNTER,
    DOUBLE_LETTER_PLAY,
    TILE_STACK_PLAY,
    DOUBLE_CROSS_PLAY,
    SOLID_WORD_18,
    RARE_TILE_STRIKE,
    FIVE_LETTER_WORD,
    EDGE_EXPLORER,
    GRID_2X2_BUILDER,
    CORNER_CONQUEROR,
    TARGET_CELESTIAL,
    TARGET_TREASURE,
    SIX_LETTER_WORD,
    TARGET_ZAP,
    HOT_WORD_30,
    PALINDROME_PLAY,
    TARGET_ECHO,
    OCTO_WORDSMITH,
    GRID_3X3_MASTER
}

data class AchievementDefinition(
    val id: AchievementId,
    val category: AchievementCategory,
    val tier: BadgeTier,
    val difficulty: AchievementDifficulty,
    val targetValue: Int
) {
    init {
        require(targetValue > 0) { "Achievement targetValue must be positive" }
    }
}

data class AchievementStatsSnapshot(
    val matchesPlayed: Int = 0,
    val matchesWon: Int = 0,
    val totalWordsPlayed: Int = 0,
    val totalPointsScored: Int = 0,
    val maxSingleWordScore: Int = 0,
    val fullRackBingos: Int = 0,
    val maxAiTierBeaten: Int = 0,
    val dailyChallengesCompleted: Int = 0,
    val bestSolitaireScore: Int = 0,
    val wrappedBoardMatches: Int = 0,
    val customRulesetsCreated: Int = 0,
    val languagesPlayed: Set<String> = emptySet(),
    val reverseWordsPlayed: Int = 0,
    val bidirectionalDoubleWordsPlayed: Int = 0,
    val palindromeTripleWordsPlayed: Int = 0,
    val bestHintFreeWinStreak: Int = 0,
    val longestWordLength: Int = 0,
    val maxWordsInSinglePlay: Int = 0,
    val palindromesPlayed: Int = 0,
    val grid2x2Count: Int = 0,
    val grid3x3Count: Int = 0,
    val doubleLetterWordsPlayed: Int = 0,
    val highValueTileWordsPlayed: Int = 0,
    val edgeTilesPlayed: Int = 0,
    val cornerTilesPlayed: Int = 0,
    val itemDropsClaimed: Int = 0,
    val stackedTilesPlayed: Int = 0,
    val playedTargetWords: Set<String> = emptySet(),
    // New mode, challenge, and first-time feature counters
    val specialModesPlayed: Set<String> = emptySet(),
    val territoryWins: Int = 0,
    val bestTerritoryCluster: Int = 0,
    val draftWins: Int = 0,
    val bombsDefusedTotal: Int = 0,
    val bombWins: Int = 0,
    val coopVictories: Int = 0,
    val coopTilesGifted: Int = 0,
    val kothWins: Int = 0,
    val shiftyMatchesPlayed: Int = 0,
    val growingMatchesPlayed: Int = 0,
    val ffaMatchesPlayed: Int = 0,
    val wordLookupsUsed: Int = 0,
    val puzzlesExported: Int = 0,
    val themeCustomizedCount: Int = 0,
    val dailyAnyCompleted: Int = 0,
    val gridlockCompleted: Int = 0,
    val gridlockThreeStars: Int = 0,
    val bridgeConnectedCount: Int = 0,
    val boardClearPerfectCount: Int = 0,
    val clearBagClearedCount: Int = 0,
    val bestSpeedBlitzScore: Int = 0,
    val dailyPuzzleThreeStars: Int = 0
)

data class AchievementProgress(
    val definition: AchievementDefinition,
    val currentValue: Int,
    val unlockedAtEpochMs: Long?
) {
    val id: AchievementId get() = definition.id
    val category: AchievementCategory get() = definition.category
    val tier: BadgeTier get() = definition.tier
    val difficulty: AchievementDifficulty get() = definition.difficulty
    val targetValue: Int get() = definition.targetValue
    val isUnlocked: Boolean get() = unlockedAtEpochMs != null
    val clampedCurrent: Int get() = if (isUnlocked) targetValue else currentValue.coerceIn(0, targetValue)
    val progressFraction: Float
        get() = if (isUnlocked) 1f else (clampedCurrent.toFloat() / targetValue.toFloat()).coerceIn(0f, 1f)
    // Integer math: float division turns e.g. 5,300/10,000 into 52.99…% and shows 52.
    val progressPercent: Int
        get() = if (isUnlocked || targetValue <= 0) 100 else (clampedCurrent.toLong() * 100 / targetValue).toInt().coerceIn(0, 100)
    val isInProgress: Boolean get() = !isUnlocked && clampedCurrent > 0
}

/**
 * Pure-Kotlin achievements & badges evaluator supporting deterministic partial progress bars,
 * permanent unlock timestamps, cross-mode skill feats, difficulty tiers, and idempotent match stat extraction.
 */
object AchievementEngine {

    val TARGET_WORDS_CELESTIAL: Set<String> = setOf("STAR", "SUN", "MOON")
    val TARGET_WORDS_TREASURE: Set<String> = setOf("GOLD", "GEM", "COIN")
    val TARGET_WORDS_ZAP: Set<String> = setOf("ZAP", "POW", "BOOM")
    val TARGET_WORDS_ECHO: Set<String> = setOf("ECHO", "TWIN", "COPY")
    val ALL_TARGET_WORDS: Set<String> =
        TARGET_WORDS_CELESTIAL + TARGET_WORDS_TREASURE + TARGET_WORDS_ZAP + TARGET_WORDS_ECHO

    data class EvaluationResult(
        val items: List<AchievementProgress>,
        val newlyUnlocked: List<AchievementProgress>,
        val updatedUnlockMap: Map<AchievementId, Long>
    ) {
        val unlockedCount: Int get() = items.count { it.isUnlocked }
        val totalCount: Int get() = items.size
        val overallProgressFraction: Float
            get() = if (items.isEmpty()) 0f else unlockedCount.toFloat() / items.size.toFloat()
    }

    data class MatchContribution(
        val participated: Boolean,
        val wonCompetitiveMatch: Boolean = false,
        val wordsPlayed: Int = 0,
        val pointsScored: Int = 0,
        val bestSingleWordScore: Int = 0,
        val fullRackBingos: Int = 0,
        val highestAiTierBeaten: Int = 0,
        val isWrappedBoard: Boolean = false,
        val solitaireScore: Int = 0,
        val languages: Set<String> = emptySet(),
        val reverseWordsPlayed: Int = 0,
        val bidirectionalDoubleWordsPlayed: Int = 0,
        val palindromeTripleWordsPlayed: Int = 0,
        val longestWordLength: Int = 0,
        val maxWordsInSinglePlay: Int = 0,
        val palindromesPlayed: Int = 0,
        val grid2x2Count: Int = 0,
        val grid3x3Count: Int = 0,
        val doubleLetterWordsPlayed: Int = 0,
        val highValueTileWordsPlayed: Int = 0,
        val edgeTilesPlayed: Int = 0,
        val cornerTilesPlayed: Int = 0,
        val playedTargetWords: Set<String> = emptySet()
    )

    val DEFINITIONS: List<AchievementDefinition> = listOf(
        // First Steps (Trying modes & features for the first time)
        AchievementDefinition(AchievementId.FIRST_SPECIAL_MODE, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_DAILY_CHALLENGE, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_SHIFTY_PLAY, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_GROWING_PLAY, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_FFA_PLAY, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_WORD_LOOKUP, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_PUZZLE_EXPORT, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_CUSTOM_RULESET, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_THEME_CUSTOMIZED, AchievementCategory.FIRST_STEPS, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        // Game Modes (Strategic & Item modes)
        AchievementDefinition(AchievementId.ITEM_DROP_HUNTER, AchievementCategory.GAME_MODES, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 2),
        AchievementDefinition(AchievementId.TILE_STACK_PLAY, AchievementCategory.GAME_MODES, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.COOP_GENEROUS_GIFTER, AchievementCategory.GAME_MODES, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 3),
        AchievementDefinition(AchievementId.TERRITORY_VICTOR, AchievementCategory.GAME_MODES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.DRAFT_VICTOR, AchievementCategory.GAME_MODES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.BOMB_DEFUSER_3, AchievementCategory.GAME_MODES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 3),
        AchievementDefinition(AchievementId.COOP_TEAM_VICTORY, AchievementCategory.GAME_MODES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.KOTH_VICTOR, AchievementCategory.GAME_MODES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.TERRITORY_CLUSTER_12, AchievementCategory.GAME_MODES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 12),
        AchievementDefinition(AchievementId.BOMB_VICTOR, AchievementCategory.GAME_MODES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 1),
        AchievementDefinition(AchievementId.STRATEGIC_ALL_ROUNDER, AchievementCategory.GAME_MODES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 5),
        // Challenges (Daily & Solo challenges)
        AchievementDefinition(AchievementId.GRIDLOCK_SOLVER, AchievementCategory.CHALLENGES, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.BRIDGE_CONNECTOR, AchievementCategory.CHALLENGES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.CLEAR_BAG_VICTORY, AchievementCategory.CHALLENGES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.DAILY_PUZZLE_THREE_STARS, AchievementCategory.CHALLENGES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.SOLITAIRE_250, AchievementCategory.CHALLENGES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 250),
        AchievementDefinition(AchievementId.GRIDLOCK_THREE_STARS, AchievementCategory.CHALLENGES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 1),
        AchievementDefinition(AchievementId.BOARD_CLEAR_PERFECT, AchievementCategory.CHALLENGES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 1),
        AchievementDefinition(AchievementId.DAILY_CHALLENGES_7, AchievementCategory.CHALLENGES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 7),
        AchievementDefinition(AchievementId.SPEED_BLITZ_150, AchievementCategory.CHALLENGES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 150),
        AchievementDefinition(AchievementId.SPEED_BLITZ_250, AchievementCategory.CHALLENGES, BadgeTier.PLATINUM, AchievementDifficulty.EXPERT, targetValue = 250),
        // Milestones
        AchievementDefinition(AchievementId.FIRST_VICTORY, AchievementCategory.MILESTONES, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.RISING_CHAMPION, AchievementCategory.MILESTONES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 10),
        AchievementDefinition(AchievementId.POINT_HARVESTER, AchievementCategory.MILESTONES, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 2500),
        AchievementDefinition(AchievementId.VETERAN_PLAYER, AchievementCategory.MILESTONES, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 25),
        AchievementDefinition(AchievementId.SCORE_TITAN, AchievementCategory.MILESTONES, BadgeTier.PLATINUM, AchievementDifficulty.EXPERT, targetValue = 10000),
        // Wordcraft
        AchievementDefinition(AchievementId.WORD_COLLECTOR, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 50),
        AchievementDefinition(AchievementId.SOLID_WORD_18, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 18),
        AchievementDefinition(AchievementId.FIVE_LETTER_WORD, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 5),
        AchievementDefinition(AchievementId.DOUBLE_LETTER_PLAY, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.DOUBLE_CROSS_PLAY, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 2),
        AchievementDefinition(AchievementId.RARE_TILE_STRIKE, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.HOT_WORD_30, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 30),
        AchievementDefinition(AchievementId.BIG_WORD_40, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, AchievementDifficulty.MEDIUM, targetValue = 40),
        AchievementDefinition(AchievementId.SIX_LETTER_WORD, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 6),
        AchievementDefinition(AchievementId.PALINDROME_PLAY, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.GRID_2X2_BUILDER, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.TARGET_CELESTIAL, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.TARGET_TREASURE, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.TARGET_ZAP, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.TARGET_ECHO, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.FIRST_BINGO, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.MIRROR_MASTER, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.LEXICON_LEGEND, AchievementCategory.WORDCRAFT, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 500),
        AchievementDefinition(AchievementId.MONSTER_WORD_80, AchievementCategory.WORDCRAFT, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 80),
        AchievementDefinition(AchievementId.OCTO_WORDSMITH, AchievementCategory.WORDCRAFT, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 8),
        AchievementDefinition(AchievementId.PALINDROME_WIZARD, AchievementCategory.WORDCRAFT, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 1),
        AchievementDefinition(AchievementId.BINGO_MASTER, AchievementCategory.WORDCRAFT, BadgeTier.PLATINUM, AchievementDifficulty.EXPERT, targetValue = 5),
        // Mastery
        AchievementDefinition(AchievementId.BEAT_HARD_AI, AchievementCategory.MASTERY, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 7),
        AchievementDefinition(AchievementId.HINT_FREE_STREAK_5, AchievementCategory.MASTERY, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 5),
        AchievementDefinition(AchievementId.GRID_3X3_MASTER, AchievementCategory.MASTERY, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 1),
        AchievementDefinition(AchievementId.GRANDMASTER_SLAYER, AchievementCategory.MASTERY, BadgeTier.PLATINUM, AchievementDifficulty.EXPERT, targetValue = 12),
        // Explorer
        AchievementDefinition(AchievementId.FOUR_WAY_THINKER, AchievementCategory.EXPLORER, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.EDGE_EXPLORER, AchievementCategory.EXPLORER, BadgeTier.BRONZE, AchievementDifficulty.EASY, targetValue = 1),
        AchievementDefinition(AchievementId.WRAP_NAVIGATOR, AchievementCategory.EXPLORER, BadgeTier.BRONZE, AchievementDifficulty.MEDIUM, targetValue = 3),
        AchievementDefinition(AchievementId.ARCHITECT, AchievementCategory.EXPLORER, BadgeTier.BRONZE, AchievementDifficulty.MEDIUM, targetValue = 3),
        AchievementDefinition(AchievementId.CORNER_CONQUEROR, AchievementCategory.EXPLORER, BadgeTier.SILVER, AchievementDifficulty.MEDIUM, targetValue = 1),
        AchievementDefinition(AchievementId.POLYGLOT, AchievementCategory.EXPLORER, BadgeTier.GOLD, AchievementDifficulty.HARD, targetValue = 3)
    )

    fun rawValueFor(id: AchievementId, stats: AchievementStatsSnapshot): Int = when (id) {
        // First Steps
        AchievementId.FIRST_SPECIAL_MODE -> stats.specialModesPlayed.size
        AchievementId.FIRST_DAILY_CHALLENGE -> maxOf(
            stats.dailyAnyCompleted,
            stats.dailyChallengesCompleted,
            stats.gridlockCompleted,
            stats.bridgeConnectedCount,
            stats.boardClearPerfectCount,
            stats.dailyPuzzleThreeStars
        )
        AchievementId.FIRST_WORD_LOOKUP -> stats.wordLookupsUsed
        AchievementId.FIRST_PUZZLE_EXPORT -> stats.puzzlesExported
        AchievementId.FIRST_CUSTOM_RULESET -> stats.customRulesetsCreated
        AchievementId.FIRST_THEME_CUSTOMIZED -> stats.themeCustomizedCount
        AchievementId.FIRST_SHIFTY_PLAY -> stats.shiftyMatchesPlayed
        AchievementId.FIRST_GROWING_PLAY -> stats.growingMatchesPlayed
        AchievementId.FIRST_FFA_PLAY -> stats.ffaMatchesPlayed
        // Game Modes
        AchievementId.TERRITORY_VICTOR -> stats.territoryWins
        AchievementId.TERRITORY_CLUSTER_12 -> stats.bestTerritoryCluster
        AchievementId.DRAFT_VICTOR -> stats.draftWins
        AchievementId.BOMB_DEFUSER_3 -> stats.bombsDefusedTotal
        AchievementId.BOMB_VICTOR -> stats.bombWins
        AchievementId.COOP_TEAM_VICTORY -> stats.coopVictories
        AchievementId.COOP_GENEROUS_GIFTER -> stats.coopTilesGifted
        AchievementId.KOTH_VICTOR -> stats.kothWins
        AchievementId.STRATEGIC_ALL_ROUNDER -> stats.specialModesPlayed.size
        // Challenges
        AchievementId.GRIDLOCK_SOLVER -> stats.gridlockCompleted
        AchievementId.GRIDLOCK_THREE_STARS -> stats.gridlockThreeStars
        AchievementId.BRIDGE_CONNECTOR -> stats.bridgeConnectedCount
        AchievementId.BOARD_CLEAR_PERFECT -> stats.boardClearPerfectCount
        AchievementId.CLEAR_BAG_VICTORY -> stats.clearBagClearedCount
        AchievementId.SPEED_BLITZ_150,
        AchievementId.SPEED_BLITZ_250 -> stats.bestSpeedBlitzScore
        AchievementId.DAILY_PUZZLE_THREE_STARS -> stats.dailyPuzzleThreeStars
        // Existing
        AchievementId.FIRST_VICTORY,
        AchievementId.RISING_CHAMPION -> stats.matchesWon
        AchievementId.VETERAN_PLAYER -> stats.matchesPlayed
        AchievementId.POINT_HARVESTER,
        AchievementId.SCORE_TITAN -> stats.totalPointsScored
        AchievementId.WORD_COLLECTOR,
        AchievementId.LEXICON_LEGEND -> stats.totalWordsPlayed
        AchievementId.SOLID_WORD_18,
        AchievementId.HOT_WORD_30,
        AchievementId.BIG_WORD_40,
        AchievementId.MONSTER_WORD_80 -> stats.maxSingleWordScore
        AchievementId.FIRST_BINGO,
        AchievementId.BINGO_MASTER -> stats.fullRackBingos
        AchievementId.BEAT_HARD_AI,
        AchievementId.GRANDMASTER_SLAYER -> stats.maxAiTierBeaten
        AchievementId.DAILY_CHALLENGES_7 -> stats.dailyChallengesCompleted
        AchievementId.SOLITAIRE_250 -> stats.bestSolitaireScore
        AchievementId.WRAP_NAVIGATOR -> stats.wrappedBoardMatches
        AchievementId.ARCHITECT -> stats.customRulesetsCreated
        AchievementId.POLYGLOT -> stats.languagesPlayed.size
        AchievementId.FOUR_WAY_THINKER -> stats.reverseWordsPlayed
        AchievementId.MIRROR_MASTER -> stats.bidirectionalDoubleWordsPlayed
        AchievementId.PALINDROME_WIZARD -> stats.palindromeTripleWordsPlayed
        AchievementId.HINT_FREE_STREAK_5 -> stats.bestHintFreeWinStreak
        AchievementId.ITEM_DROP_HUNTER -> stats.itemDropsClaimed
        AchievementId.DOUBLE_LETTER_PLAY -> stats.doubleLetterWordsPlayed
        AchievementId.TILE_STACK_PLAY -> stats.stackedTilesPlayed
        AchievementId.DOUBLE_CROSS_PLAY -> stats.maxWordsInSinglePlay
        AchievementId.RARE_TILE_STRIKE -> stats.highValueTileWordsPlayed
        AchievementId.FIVE_LETTER_WORD,
        AchievementId.SIX_LETTER_WORD,
        AchievementId.OCTO_WORDSMITH -> stats.longestWordLength
        AchievementId.EDGE_EXPLORER -> stats.edgeTilesPlayed
        AchievementId.GRID_2X2_BUILDER -> stats.grid2x2Count
        AchievementId.CORNER_CONQUEROR -> stats.cornerTilesPlayed
        AchievementId.TARGET_CELESTIAL -> if (TARGET_WORDS_CELESTIAL.any { it in stats.playedTargetWords }) 1 else 0
        AchievementId.TARGET_TREASURE -> if (TARGET_WORDS_TREASURE.any { it in stats.playedTargetWords }) 1 else 0
        AchievementId.TARGET_ZAP -> if (TARGET_WORDS_ZAP.any { it in stats.playedTargetWords }) 1 else 0
        AchievementId.TARGET_ECHO -> if (TARGET_WORDS_ECHO.any { it in stats.playedTargetWords }) 1 else 0
        AchievementId.PALINDROME_PLAY -> stats.palindromesPlayed
        AchievementId.GRID_3X3_MASTER -> stats.grid3x3Count
    }.coerceAtLeast(0)

    /**
     * Evaluates all achievements against [stats] and previously recorded [existingUnlocks].
     * Once an achievement is unlocked, its timestamp is preserved permanently even if a live
     * metric (such as active saved rulesets) later changes.
     */
    fun evaluate(
        stats: AchievementStatsSnapshot,
        existingUnlocks: Map<AchievementId, Long> = emptyMap(),
        nowEpochMs: Long = CorePlatform.currentTimeMillis()
    ): EvaluationResult {
        val updatedUnlocks = LinkedHashMap<AchievementId, Long>(existingUnlocks)
        val newlyUnlocked = mutableListOf<AchievementProgress>()
        val items = DEFINITIONS.map { def ->
            val raw = rawValueFor(def.id, stats)
            val existingTs = existingUnlocks[def.id]
            val unlockedTs = when {
                existingTs != null -> existingTs
                raw >= def.targetValue -> {
                    updatedUnlocks[def.id] = nowEpochMs
                    nowEpochMs
                }
                else -> null
            }
            val progress = AchievementProgress(
                definition = def,
                currentValue = raw,
                unlockedAtEpochMs = unlockedTs
            )
            if (existingTs == null && unlockedTs != null) {
                newlyUnlocked += progress
            }
            progress
        }
        return EvaluationResult(
            items = items,
            newlyUnlocked = newlyUnlocked,
            updatedUnlockMap = updatedUnlocks
        )
    }

    fun normalizeLanguageFamily(code: String): String {
        val clean = code.trim().lowercase().replace('_', '-')
        if (clean.isEmpty()) return "en"
        return clean.substringBefore('-')
    }

    /**
     * Extracts the local player's achievement-relevant contribution from a finished [MatchState].
     */
    /**
     * [isWord] is the match's lexicon check for word-grid achievements; without it, only words the
     * match recorded as formed count (a valid substring of a longer word then can't complete a grid).
     *
     * [tookHint] is whether the local player asked for a hint at any point of the match: achievements are
     * earned without help, so such a match contributes nothing. Another player's hint doesn't matter.
     */
    fun extractMatchContribution(
        state: MatchState,
        localPlayerId: String,
        tookHint: Boolean = false,
        isWord: ((String) -> Boolean)? = null
    ): MatchContribution {
        if (state.status != MatchStatus.FINISHED || tookHint) return MatchContribution(participated = false)
        val mySeat = state.seats.firstOrNull { it.playerId == localPlayerId }
            ?: return MatchContribution(participated = false)
        val myScore = (state.scores[mySeat.seatIndex] ?: 0).coerceAtLeast(0)
        val activeContenders = state.seats.filter { it.seatIndex !in state.resignedSeats }
        val topActiveScore = activeContenders.maxOfOrNull { state.scores[it.seatIndex] ?: 0 } ?: myScore
        val wonCompetitive = state.seats.size > 1 &&
            mySeat.seatIndex !in state.resignedSeats &&
            myScore >= topActiveScore

        var wordsPlayed = 0
        var bestWordScore = 0
        var bingos = 0
        var reverseWords = 0
        var bidirectionalDoubles = 0
        var palindromeTriples = 0
        var longestWord = 0
        var maxWordsInPlay = 0
        var palindromes = 0
        var doubleLetterWords = 0
        var highValueTileWords = 0
        var edgeTiles = 0
        var cornerTiles = 0
        val matchedTargetWords = LinkedHashSet<String>()
        val myPlacedCoords = LinkedHashSet<com.competitivewords.core.model.Coord>()
        val maxX = state.board.width - 1
        val maxY = state.board.height - 1

        val boardTilesById by lazy(LazyThreadSafetyMode.NONE) { state.board.placedTiles.values.associateBy { it.tile.id } }
        for (turn in state.turnHistory) {
            if (turn.seatIndex != mySeat.seatIndex) continue
            val play = turn.action as? TurnAction.PlayWords ?: continue
            wordsPlayed += turn.formedWords.size
            if (turn.formedWords.size > maxWordsInPlay) maxWordsInPlay = turn.formedWords.size
            var turnDoubleLetter = false
            var turnHighValue = false
            for (fw in turn.formedWords) {
                if (fw.score > bestWordScore) bestWordScore = fw.score
                if (fw.isReversed) reverseWords++
                when (fw.bidirectionalBonus) {
                    BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE -> bidirectionalDoubles++
                    BidirectionalWordBonus.PALINDROME_TRIPLE -> palindromeTriples++
                    BidirectionalWordBonus.NONE -> Unit
                }
                val upper = fw.word.trim().uppercase()
                if (upper.length > longestWord) longestWord = upper.length
                if (ItemUnlockFeatDetector.isPalindromeWord(upper)) palindromes++
                if (ItemUnlockFeatDetector.hasDoubleLetter(upper)) turnDoubleLetter = true
                if (upper in ALL_TARGET_WORDS) matchedTargetWords += upper
            }
            if (turnDoubleLetter) doubleLetterWords++
            var turnEdge = false
            var turnCorner = false
            // Tile facts as played: word snapshots first, then the tile by id (shifts may have moved it).
            val playedTilesById = turn.formedWords.flatMap { it.tileSnapshots }.associateBy { it.tileId }
            for (p in play.placements) {
                myPlacedCoords += p.coord
                if (p.coord.x == 0 || p.coord.y == 0 || p.coord.x == maxX || p.coord.y == maxY) {
                    turnEdge = true
                }
                if ((p.coord.x == 0 || p.coord.x == maxX) && (p.coord.y == 0 || p.coord.y == maxY)) {
                    turnCorner = true
                }
                val snap = playedTilesById[p.tileId]
                val isBlank: Boolean
                val points: Int
                if (snap != null) {
                    isBlank = snap.isBlank
                    points = snap.points
                } else {
                    val tile = boardTilesById[p.tileId]?.tile
                    isBlank = tile?.isBlank ?: true
                    points = tile?.points ?: 0
                }
                if (!isBlank && points >= ItemUnlockFeatDetector.HIGH_VALUE_TILE_MIN_POINTS) {
                    turnHighValue = true
                }
            }
            if (turnHighValue) highValueTileWords++
            if (turnEdge) edgeTiles++
            if (turnCorner) cornerTiles++
            if (state.ruleset.fullRackBonus > 0 && play.placements.size >= state.ruleset.rackSize) {
                bingos++
            }
        }

        // A grid's lines must be words: checked with the match lexicon when given, plus every word the
        // match recorded as formed. A line that is neither (such as OG inside DOG) doesn't count.
        val acceptedWords = state.turnHistory
            .flatMap { rec -> rec.formedWords.map { it.word.trim().uppercase() } }
            .toHashSet()
        val isAcceptedWord: (String) -> Boolean = { it in acceptedWords || isWord?.invoke(it) == true }
        val grid3x3 = if (ItemUnlockFeatDetector.hasValidGridContaining(state.board, myPlacedCoords, 3, isAcceptedWord)) 1 else 0
        val grid2x2 = if (ItemUnlockFeatDetector.hasValidGridContaining(state.board, myPlacedCoords, 2, isAcceptedWord)) 1 else 0

        val highestAiTierBeaten = if (wonCompetitive) {
            state.seats
                .filter { it.seatIndex != mySeat.seatIndex && it.kind == PlayerKind.AI }
                .mapNotNull { it.aiTier }
                .maxOrNull() ?: 0
        } else {
            0
        }

        val isWrapped = state.ruleset.topology.wrapHorizontal || state.ruleset.topology.wrapVertical
        val solitaireScore = if (state.seats.size == 1) myScore else 0
        val langs = state.ruleset.languageCodes
            .map { normalizeLanguageFamily(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        return MatchContribution(
            participated = true,
            wonCompetitiveMatch = wonCompetitive,
            wordsPlayed = wordsPlayed,
            pointsScored = myScore,
            bestSingleWordScore = bestWordScore,
            fullRackBingos = bingos,
            highestAiTierBeaten = highestAiTierBeaten,
            isWrappedBoard = isWrapped,
            solitaireScore = solitaireScore,
            languages = langs,
            reverseWordsPlayed = reverseWords,
            bidirectionalDoubleWordsPlayed = bidirectionalDoubles,
            palindromeTripleWordsPlayed = palindromeTriples,
            longestWordLength = longestWord,
            maxWordsInSinglePlay = maxWordsInPlay,
            palindromesPlayed = palindromes,
            grid2x2Count = grid2x2,
            grid3x3Count = grid3x3,
            doubleLetterWordsPlayed = doubleLetterWords,
            highValueTileWordsPlayed = highValueTileWords,
            edgeTilesPlayed = edgeTiles,
            cornerTilesPlayed = cornerTiles,
            playedTargetWords = matchedTargetWords
        )
    }

    fun applyMatchContribution(
        current: AchievementStatsSnapshot,
        contribution: MatchContribution,
        dailyChallengesCompleted: Int = current.dailyChallengesCompleted,
        solitaireBestScore: Int = current.bestSolitaireScore,
        customRulesetsCount: Int = current.customRulesetsCreated
    ): AchievementStatsSnapshot {
        val base = if (!contribution.participated) {
            current
        } else {
            current.copy(
                matchesPlayed = current.matchesPlayed + 1,
                matchesWon = current.matchesWon + if (contribution.wonCompetitiveMatch) 1 else 0,
                totalWordsPlayed = current.totalWordsPlayed + contribution.wordsPlayed,
                totalPointsScored = current.totalPointsScored + contribution.pointsScored,
                maxSingleWordScore = maxOf(current.maxSingleWordScore, contribution.bestSingleWordScore),
                fullRackBingos = current.fullRackBingos + contribution.fullRackBingos,
                maxAiTierBeaten = maxOf(current.maxAiTierBeaten, contribution.highestAiTierBeaten),
                wrappedBoardMatches = current.wrappedBoardMatches + if (contribution.isWrappedBoard) 1 else 0,
                bestSolitaireScore = maxOf(current.bestSolitaireScore, contribution.solitaireScore),
                languagesPlayed = current.languagesPlayed + contribution.languages,
                reverseWordsPlayed = current.reverseWordsPlayed + contribution.reverseWordsPlayed,
                bidirectionalDoubleWordsPlayed = current.bidirectionalDoubleWordsPlayed + contribution.bidirectionalDoubleWordsPlayed,
                palindromeTripleWordsPlayed = current.palindromeTripleWordsPlayed + contribution.palindromeTripleWordsPlayed,
                longestWordLength = maxOf(current.longestWordLength, contribution.longestWordLength),
                maxWordsInSinglePlay = maxOf(current.maxWordsInSinglePlay, contribution.maxWordsInSinglePlay),
                palindromesPlayed = current.palindromesPlayed + contribution.palindromesPlayed,
                grid2x2Count = current.grid2x2Count + contribution.grid2x2Count,
                grid3x3Count = current.grid3x3Count + contribution.grid3x3Count,
                doubleLetterWordsPlayed = current.doubleLetterWordsPlayed + contribution.doubleLetterWordsPlayed,
                highValueTileWordsPlayed = current.highValueTileWordsPlayed + contribution.highValueTileWordsPlayed,
                edgeTilesPlayed = current.edgeTilesPlayed + contribution.edgeTilesPlayed,
                cornerTilesPlayed = current.cornerTilesPlayed + contribution.cornerTilesPlayed,
                playedTargetWords = current.playedTargetWords + contribution.playedTargetWords
            )
        }
        return base.copy(
            dailyChallengesCompleted = maxOf(base.dailyChallengesCompleted, dailyChallengesCompleted),
            bestSolitaireScore = maxOf(base.bestSolitaireScore, solitaireBestScore),
            customRulesetsCreated = maxOf(base.customRulesetsCreated, customRulesetsCount)
        )
    }

    /**
     * Merges a live Item Mode play or match completion into [AchievementStatsSnapshot] so every
     * item unlock challenge also advances and unlocks its corresponding official achievement.
     */
    fun applyPlayObservation(
        current: AchievementStatsSnapshot,
        observation: PlayUnlockObservation? = null,
        wordsPlayedDelta: Int = 0,
        pointsDelta: Int = 0,
        fullRackBingosDelta: Int = 0,
        itemDropsClaimedDelta: Int = 0,
        stackedTilesPlayedDelta: Int = 0,
        matchesPlayedDelta: Int = 0,
        matchesWonDelta: Int = 0,
        highestAiTierBeaten: Int = 0
    ): AchievementStatsSnapshot {
        val matchedTargets = observation?.playedWordsUpper
            ?.map { it.trim().uppercase() }
            ?.filter { it in ALL_TARGET_WORDS }
            ?.toSet()
            .orEmpty()
        return current.copy(
            matchesPlayed = current.matchesPlayed + matchesPlayedDelta.coerceAtLeast(0),
            matchesWon = current.matchesWon + matchesWonDelta.coerceAtLeast(0),
            totalWordsPlayed = current.totalWordsPlayed + wordsPlayedDelta.coerceAtLeast(0),
            totalPointsScored = current.totalPointsScored + pointsDelta.coerceAtLeast(0),
            maxSingleWordScore = maxOf(current.maxSingleWordScore, observation?.bestWordScore ?: 0),
            fullRackBingos = current.fullRackBingos + fullRackBingosDelta.coerceAtLeast(0),
            maxAiTierBeaten = maxOf(current.maxAiTierBeaten, highestAiTierBeaten),
            longestWordLength = maxOf(current.longestWordLength, observation?.longestWordLength ?: 0),
            maxWordsInSinglePlay = maxOf(current.maxWordsInSinglePlay, observation?.wordsFormedInTurn ?: 0),
            palindromesPlayed = current.palindromesPlayed + (observation?.palindromesPlayed ?: 0).coerceAtLeast(0),
            grid2x2Count = current.grid2x2Count + if (observation?.grid2x2Formed == true) 1 else 0,
            grid3x3Count = current.grid3x3Count + if (observation?.grid3x3Formed == true) 1 else 0,
            doubleLetterWordsPlayed = current.doubleLetterWordsPlayed + if (observation?.doubleLetterWordPlayed == true) 1 else 0,
            highValueTileWordsPlayed = current.highValueTileWordsPlayed + if (observation?.highValueTilePlayed == true) 1 else 0,
            edgeTilesPlayed = current.edgeTilesPlayed + if (observation?.edgeTilePlayed == true) 1 else 0,
            cornerTilesPlayed = current.cornerTilesPlayed + if (observation?.cornerTilePlayed == true) 1 else 0,
            itemDropsClaimed = current.itemDropsClaimed + itemDropsClaimedDelta.coerceAtLeast(0),
            stackedTilesPlayed = current.stackedTilesPlayed + stackedTilesPlayedDelta.coerceAtLeast(0),
            playedTargetWords = current.playedTargetWords + matchedTargets
        )
    }
}
