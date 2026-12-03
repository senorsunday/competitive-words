package com.competitivewords.core.engine

import com.competitivewords.core.model.BidirectionalWordBonus
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.TurnAction
import java.util.Locale

enum class AchievementCategory {
    MILESTONES,
    WORDCRAFT,
    MASTERY,
    EXPLORER
}

enum class BadgeTier {
    BRONZE,
    SILVER,
    GOLD,
    PLATINUM
}

enum class AchievementId {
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
    HINT_FREE_STREAK_5
}

data class AchievementDefinition(
    val id: AchievementId,
    val category: AchievementCategory,
    val tier: BadgeTier,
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
    val bestHintFreeWinStreak: Int = 0
)

data class AchievementProgress(
    val definition: AchievementDefinition,
    val currentValue: Int,
    val unlockedAtEpochMs: Long?
) {
    val id: AchievementId get() = definition.id
    val category: AchievementCategory get() = definition.category
    val tier: BadgeTier get() = definition.tier
    val targetValue: Int get() = definition.targetValue
    val isUnlocked: Boolean get() = unlockedAtEpochMs != null
    val clampedCurrent: Int get() = if (isUnlocked) targetValue else currentValue.coerceIn(0, targetValue)
    val progressFraction: Float
        get() = if (isUnlocked) 1f else (clampedCurrent.toFloat() / targetValue.toFloat()).coerceIn(0f, 1f)
    val progressPercent: Int get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
    val isInProgress: Boolean get() = !isUnlocked && clampedCurrent > 0
}

/**
 * Pure-Kotlin achievements & badges evaluator supporting deterministic partial progress bars,
 * permanent unlock timestamps, and idempotent match stat extraction.
 */
object AchievementEngine {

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
        val palindromeTripleWordsPlayed: Int = 0
    )

    val DEFINITIONS: List<AchievementDefinition> = listOf(
        // Milestones
        AchievementDefinition(AchievementId.FIRST_VICTORY, AchievementCategory.MILESTONES, BadgeTier.BRONZE, targetValue = 1),
        AchievementDefinition(AchievementId.RISING_CHAMPION, AchievementCategory.MILESTONES, BadgeTier.SILVER, targetValue = 10),
        AchievementDefinition(AchievementId.VETERAN_PLAYER, AchievementCategory.MILESTONES, BadgeTier.GOLD, targetValue = 25),
        AchievementDefinition(AchievementId.POINT_HARVESTER, AchievementCategory.MILESTONES, BadgeTier.SILVER, targetValue = 2500),
        AchievementDefinition(AchievementId.SCORE_TITAN, AchievementCategory.MILESTONES, BadgeTier.PLATINUM, targetValue = 10000),
        // Wordcraft
        AchievementDefinition(AchievementId.WORD_COLLECTOR, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, targetValue = 50),
        AchievementDefinition(AchievementId.LEXICON_LEGEND, AchievementCategory.WORDCRAFT, BadgeTier.GOLD, targetValue = 500),
        AchievementDefinition(AchievementId.BIG_WORD_40, AchievementCategory.WORDCRAFT, BadgeTier.BRONZE, targetValue = 40),
        AchievementDefinition(AchievementId.MONSTER_WORD_80, AchievementCategory.WORDCRAFT, BadgeTier.GOLD, targetValue = 80),
        AchievementDefinition(AchievementId.FIRST_BINGO, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, targetValue = 1),
        AchievementDefinition(AchievementId.BINGO_MASTER, AchievementCategory.WORDCRAFT, BadgeTier.PLATINUM, targetValue = 5),
        // Mastery
        AchievementDefinition(AchievementId.BEAT_HARD_AI, AchievementCategory.MASTERY, BadgeTier.SILVER, targetValue = 7),
        AchievementDefinition(AchievementId.GRANDMASTER_SLAYER, AchievementCategory.MASTERY, BadgeTier.PLATINUM, targetValue = 12),
        AchievementDefinition(AchievementId.DAILY_CHALLENGES_7, AchievementCategory.MASTERY, BadgeTier.GOLD, targetValue = 7),
        AchievementDefinition(AchievementId.SOLITAIRE_250, AchievementCategory.MASTERY, BadgeTier.SILVER, targetValue = 250),
        // Explorer
        AchievementDefinition(AchievementId.WRAP_NAVIGATOR, AchievementCategory.EXPLORER, BadgeTier.BRONZE, targetValue = 3),
        AchievementDefinition(AchievementId.ARCHITECT, AchievementCategory.EXPLORER, BadgeTier.BRONZE, targetValue = 3),
        AchievementDefinition(AchievementId.POLYGLOT, AchievementCategory.EXPLORER, BadgeTier.GOLD, targetValue = 3),
        AchievementDefinition(AchievementId.FOUR_WAY_THINKER, AchievementCategory.EXPLORER, BadgeTier.BRONZE, targetValue = 1),
        AchievementDefinition(AchievementId.MIRROR_MASTER, AchievementCategory.WORDCRAFT, BadgeTier.SILVER, targetValue = 1),
        AchievementDefinition(AchievementId.PALINDROME_WIZARD, AchievementCategory.WORDCRAFT, BadgeTier.GOLD, targetValue = 1),
        AchievementDefinition(AchievementId.HINT_FREE_STREAK_5, AchievementCategory.MASTERY, BadgeTier.GOLD, targetValue = 5)
    )

    fun rawValueFor(id: AchievementId, stats: AchievementStatsSnapshot): Int = when (id) {
        AchievementId.FIRST_VICTORY,
        AchievementId.RISING_CHAMPION -> stats.matchesWon
        AchievementId.VETERAN_PLAYER -> stats.matchesPlayed
        AchievementId.POINT_HARVESTER,
        AchievementId.SCORE_TITAN -> stats.totalPointsScored
        AchievementId.WORD_COLLECTOR,
        AchievementId.LEXICON_LEGEND -> stats.totalWordsPlayed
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
    }.coerceAtLeast(0)

    /**
     * Evaluates all achievements against [stats] and previously recorded [existingUnlocks].
     * Once an achievement is unlocked, its timestamp is preserved permanently even if a live
     * metric (such as active saved rulesets) later changes.
     */
    fun evaluate(
        stats: AchievementStatsSnapshot,
        existingUnlocks: Map<AchievementId, Long> = emptyMap(),
        nowEpochMs: Long = System.currentTimeMillis()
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
        val clean = code.trim().lowercase(Locale.ROOT).replace('_', '-')
        if (clean.isEmpty()) return "en"
        return clean.substringBefore('-')
    }

    /**
     * Extracts the local player's achievement-relevant contribution from a finished [MatchState].
     */
    fun extractMatchContribution(state: MatchState, localPlayerId: String): MatchContribution {
        if (state.status != MatchStatus.FINISHED) return MatchContribution(participated = false)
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
        for (turn in state.turnHistory) {
            if (turn.seatIndex != mySeat.seatIndex) continue
            val play = turn.action as? TurnAction.PlayWords ?: continue
            wordsPlayed += turn.formedWords.size
            for (fw in turn.formedWords) {
                if (fw.score > bestWordScore) bestWordScore = fw.score
                if (fw.isReversed) reverseWords++
                when (fw.bidirectionalBonus) {
                    BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE -> bidirectionalDoubles++
                    BidirectionalWordBonus.PALINDROME_TRIPLE -> palindromeTriples++
                    BidirectionalWordBonus.NONE -> Unit
                }
            }
            if (state.ruleset.fullRackBonus > 0 && play.placements.size >= state.ruleset.rackSize) {
                bingos++
            }
        }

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
            palindromeTripleWordsPlayed = palindromeTriples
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
                palindromeTripleWordsPlayed = current.palindromeTripleWordsPlayed + contribution.palindromeTripleWordsPlayed
            )
        }
        return base.copy(
            dailyChallengesCompleted = maxOf(base.dailyChallengesCompleted, dailyChallengesCompleted),
            bestSolitaireScore = maxOf(base.bestSolitaireScore, solitaireBestScore),
            customRulesetsCreated = maxOf(base.customRulesetsCreated, customRulesetsCount)
        )
    }
}
