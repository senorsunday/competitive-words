package com.competitivewords.app.playgames

import android.content.Context
import com.competitivewords.app.R
import com.competitivewords.core.engine.AchievementId

enum class PlayGamesLeaderboard(val resourceName: String) {
    ELO_RATING("leaderboard_elo_rating"),
    HIGHEST_WORD("leaderboard_highest_word"),
    SOLITAIRE_HIGH_SCORE("leaderboard_solitaire_high_score"),
    DAILY_HIGH_SCORE("leaderboard_daily_high_score"),
    AI_LADDER_CLEARED("leaderboard_ai_ladder_cleared")
}

data class PlayGamesStatus(
    val isConfigured: Boolean = false,
    val isSignedIn: Boolean = false,
    val playerDisplayName: String? = null,
    val playerId: String? = null,
    val cloudSyncInProgress: Boolean = false,
    val lastCloudSyncEpochMs: Long? = null
)

/**
 * Pure validation & resource-ID mapping for Google Play Games Services v2.
 * Placeholder IDs in `res/values/games-ids.xml` safely disable live SDK calls until
 * replaced with real Play Console IDs prior to Play Store publishing.
 */
object PlayGamesConfig {

    const val CLOUD_SNAPSHOT_NAME = "competitive_words_save_v1"

    val ACHIEVEMENT_RESOURCE_NAMES: Map<AchievementId, String> = mapOf(
        AchievementId.FIRST_VICTORY to "achievement_first_victory",
        AchievementId.RISING_CHAMPION to "achievement_rising_champion",
        AchievementId.VETERAN_PLAYER to "achievement_veteran_player",
        AchievementId.POINT_HARVESTER to "achievement_point_harvester",
        AchievementId.SCORE_TITAN to "achievement_score_titan",
        AchievementId.WORD_COLLECTOR to "achievement_word_collector",
        AchievementId.LEXICON_LEGEND to "achievement_lexicon_legend",
        AchievementId.BIG_WORD_40 to "achievement_big_word_40",
        AchievementId.MONSTER_WORD_80 to "achievement_monster_word_80",
        AchievementId.FIRST_BINGO to "achievement_first_bingo",
        AchievementId.BINGO_MASTER to "achievement_bingo_master",
        AchievementId.BEAT_HARD_AI to "achievement_beat_hard_ai",
        AchievementId.GRANDMASTER_SLAYER to "achievement_grandmaster_slayer",
        AchievementId.DAILY_CHALLENGES_7 to "achievement_daily_challenges_7",
        AchievementId.SOLITAIRE_250 to "achievement_solitaire_250",
        AchievementId.WRAP_NAVIGATOR to "achievement_wrap_navigator",
        AchievementId.ARCHITECT to "achievement_architect",
        AchievementId.POLYGLOT to "achievement_polyglot",
        AchievementId.FOUR_WAY_THINKER to "achievement_four_way_thinker",
        AchievementId.MIRROR_MASTER to "achievement_mirror_master",
        AchievementId.PALINDROME_WIZARD to "achievement_palindrome_wizard",
        AchievementId.HINT_FREE_STREAK_5 to "achievement_hint_free_streak_5"
    )

    fun isProjectIdConfigured(rawProjectId: String?): Boolean {
        val trimmed = rawProjectId?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        if (!trimmed.all { it.isDigit() }) return false
        return trimmed.any { it != '0' }
    }

    fun isValidPlayResourceId(rawId: String?): Boolean {
        val trimmed = rawId?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("TODO_", ignoreCase = true)) return false
        return trimmed.length >= 6
    }

    fun isConfigured(context: Context): Boolean =
        isProjectIdConfigured(context.getString(R.string.game_services_project_id))

    fun achievementIdFor(context: Context, id: AchievementId): String? {
        val resId = when (id) {
            AchievementId.FIRST_VICTORY -> R.string.achievement_first_victory
            AchievementId.RISING_CHAMPION -> R.string.achievement_rising_champion
            AchievementId.VETERAN_PLAYER -> R.string.achievement_veteran_player
            AchievementId.POINT_HARVESTER -> R.string.achievement_point_harvester
            AchievementId.SCORE_TITAN -> R.string.achievement_score_titan
            AchievementId.WORD_COLLECTOR -> R.string.achievement_word_collector
            AchievementId.LEXICON_LEGEND -> R.string.achievement_lexicon_legend
            AchievementId.BIG_WORD_40 -> R.string.achievement_big_word_40
            AchievementId.MONSTER_WORD_80 -> R.string.achievement_monster_word_80
            AchievementId.FIRST_BINGO -> R.string.achievement_first_bingo
            AchievementId.BINGO_MASTER -> R.string.achievement_bingo_master
            AchievementId.BEAT_HARD_AI -> R.string.achievement_beat_hard_ai
            AchievementId.GRANDMASTER_SLAYER -> R.string.achievement_grandmaster_slayer
            AchievementId.DAILY_CHALLENGES_7 -> R.string.achievement_daily_challenges_7
            AchievementId.SOLITAIRE_250 -> R.string.achievement_solitaire_250
            AchievementId.WRAP_NAVIGATOR -> R.string.achievement_wrap_navigator
            AchievementId.ARCHITECT -> R.string.achievement_architect
            AchievementId.POLYGLOT -> R.string.achievement_polyglot
            AchievementId.FOUR_WAY_THINKER -> R.string.achievement_four_way_thinker
            AchievementId.MIRROR_MASTER -> R.string.achievement_mirror_master
            AchievementId.PALINDROME_WIZARD -> R.string.achievement_palindrome_wizard
            AchievementId.HINT_FREE_STREAK_5 -> R.string.achievement_hint_free_streak_5
        }
        return context.getString(resId).takeIf { isValidPlayResourceId(it) }
    }

    fun leaderboardIdFor(context: Context, leaderboard: PlayGamesLeaderboard): String? {
        val resId = when (leaderboard) {
            PlayGamesLeaderboard.ELO_RATING -> R.string.leaderboard_elo_rating
            PlayGamesLeaderboard.HIGHEST_WORD -> R.string.leaderboard_highest_word
            PlayGamesLeaderboard.SOLITAIRE_HIGH_SCORE -> R.string.leaderboard_solitaire_high_score
            PlayGamesLeaderboard.DAILY_HIGH_SCORE -> R.string.leaderboard_daily_high_score
            PlayGamesLeaderboard.AI_LADDER_CLEARED -> R.string.leaderboard_ai_ladder_cleared
        }
        return context.getString(resId).takeIf { isValidPlayResourceId(it) }
    }
}
