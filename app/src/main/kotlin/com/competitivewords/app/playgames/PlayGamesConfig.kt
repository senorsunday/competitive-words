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
        AchievementId.FIRST_SPECIAL_MODE to "achievement_first_special_mode",
        AchievementId.FIRST_DAILY_CHALLENGE to "achievement_first_daily_challenge",
        AchievementId.FIRST_WORD_LOOKUP to "achievement_first_word_lookup",
        AchievementId.FIRST_PUZZLE_EXPORT to "achievement_first_puzzle_export",
        AchievementId.FIRST_CUSTOM_RULESET to "achievement_first_custom_ruleset",
        AchievementId.FIRST_THEME_CUSTOMIZED to "achievement_first_theme_customized",
        AchievementId.FIRST_SHIFTY_PLAY to "achievement_first_shifty_play",
        AchievementId.FIRST_GROWING_PLAY to "achievement_first_growing_play",
        AchievementId.FIRST_FFA_PLAY to "achievement_first_ffa_play",
        AchievementId.TERRITORY_VICTOR to "achievement_territory_victor",
        AchievementId.TERRITORY_CLUSTER_12 to "achievement_territory_cluster_12",
        AchievementId.DRAFT_VICTOR to "achievement_draft_victor",
        AchievementId.BOMB_DEFUSER_3 to "achievement_bomb_defuser_3",
        AchievementId.BOMB_VICTOR to "achievement_bomb_victor",
        AchievementId.COOP_TEAM_VICTORY to "achievement_coop_team_victory",
        AchievementId.COOP_GENEROUS_GIFTER to "achievement_coop_generous_gifter",
        AchievementId.KOTH_VICTOR to "achievement_koth_victor",
        AchievementId.STRATEGIC_ALL_ROUNDER to "achievement_strategic_all_rounder",
        AchievementId.GRIDLOCK_SOLVER to "achievement_gridlock_solver",
        AchievementId.GRIDLOCK_THREE_STARS to "achievement_gridlock_three_stars",
        AchievementId.BRIDGE_CONNECTOR to "achievement_bridge_connector",
        AchievementId.BOARD_CLEAR_PERFECT to "achievement_board_clear_perfect",
        AchievementId.CLEAR_BAG_VICTORY to "achievement_clear_bag_victory",
        AchievementId.SPEED_BLITZ_150 to "achievement_speed_blitz_150",
        AchievementId.SPEED_BLITZ_250 to "achievement_speed_blitz_250",
        AchievementId.DAILY_PUZZLE_THREE_STARS to "achievement_daily_puzzle_three_stars",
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
        AchievementId.HINT_FREE_STREAK_5 to "achievement_hint_free_streak_5",
        AchievementId.ITEM_DROP_HUNTER to "achievement_item_drop_hunter",
        AchievementId.DOUBLE_LETTER_PLAY to "achievement_double_letter_play",
        AchievementId.TILE_STACK_PLAY to "achievement_tile_stack_play",
        AchievementId.DOUBLE_CROSS_PLAY to "achievement_double_cross_play",
        AchievementId.SOLID_WORD_18 to "achievement_solid_word_18",
        AchievementId.RARE_TILE_STRIKE to "achievement_rare_tile_strike",
        AchievementId.FIVE_LETTER_WORD to "achievement_five_letter_word",
        AchievementId.EDGE_EXPLORER to "achievement_edge_explorer",
        AchievementId.GRID_2X2_BUILDER to "achievement_grid_2x2_builder",
        AchievementId.CORNER_CONQUEROR to "achievement_corner_conqueror",
        AchievementId.TARGET_CELESTIAL to "achievement_target_celestial",
        AchievementId.TARGET_TREASURE to "achievement_target_treasure",
        AchievementId.SIX_LETTER_WORD to "achievement_six_letter_word",
        AchievementId.TARGET_ZAP to "achievement_target_zap",
        AchievementId.HOT_WORD_30 to "achievement_hot_word_30",
        AchievementId.PALINDROME_PLAY to "achievement_palindrome_play",
        AchievementId.TARGET_ECHO to "achievement_target_echo",
        AchievementId.OCTO_WORDSMITH to "achievement_octo_wordsmith",
        AchievementId.GRID_3X3_MASTER to "achievement_grid_3x3_master"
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
            AchievementId.FIRST_SPECIAL_MODE -> R.string.achievement_first_special_mode
            AchievementId.FIRST_DAILY_CHALLENGE -> R.string.achievement_first_daily_challenge
            AchievementId.FIRST_WORD_LOOKUP -> R.string.achievement_first_word_lookup
            AchievementId.FIRST_PUZZLE_EXPORT -> R.string.achievement_first_puzzle_export
            AchievementId.FIRST_CUSTOM_RULESET -> R.string.achievement_first_custom_ruleset
            AchievementId.FIRST_THEME_CUSTOMIZED -> R.string.achievement_first_theme_customized
            AchievementId.FIRST_SHIFTY_PLAY -> R.string.achievement_first_shifty_play
            AchievementId.FIRST_GROWING_PLAY -> R.string.achievement_first_growing_play
            AchievementId.FIRST_FFA_PLAY -> R.string.achievement_first_ffa_play
            AchievementId.TERRITORY_VICTOR -> R.string.achievement_territory_victor
            AchievementId.TERRITORY_CLUSTER_12 -> R.string.achievement_territory_cluster_12
            AchievementId.DRAFT_VICTOR -> R.string.achievement_draft_victor
            AchievementId.BOMB_DEFUSER_3 -> R.string.achievement_bomb_defuser_3
            AchievementId.BOMB_VICTOR -> R.string.achievement_bomb_victor
            AchievementId.COOP_TEAM_VICTORY -> R.string.achievement_coop_team_victory
            AchievementId.COOP_GENEROUS_GIFTER -> R.string.achievement_coop_generous_gifter
            AchievementId.KOTH_VICTOR -> R.string.achievement_koth_victor
            AchievementId.STRATEGIC_ALL_ROUNDER -> R.string.achievement_strategic_all_rounder
            AchievementId.GRIDLOCK_SOLVER -> R.string.achievement_gridlock_solver
            AchievementId.GRIDLOCK_THREE_STARS -> R.string.achievement_gridlock_three_stars
            AchievementId.BRIDGE_CONNECTOR -> R.string.achievement_bridge_connector
            AchievementId.BOARD_CLEAR_PERFECT -> R.string.achievement_board_clear_perfect
            AchievementId.CLEAR_BAG_VICTORY -> R.string.achievement_clear_bag_victory
            AchievementId.SPEED_BLITZ_150 -> R.string.achievement_speed_blitz_150
            AchievementId.SPEED_BLITZ_250 -> R.string.achievement_speed_blitz_250
            AchievementId.DAILY_PUZZLE_THREE_STARS -> R.string.achievement_daily_puzzle_three_stars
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
            AchievementId.ITEM_DROP_HUNTER -> R.string.achievement_item_drop_hunter
            AchievementId.DOUBLE_LETTER_PLAY -> R.string.achievement_double_letter_play
            AchievementId.TILE_STACK_PLAY -> R.string.achievement_tile_stack_play
            AchievementId.DOUBLE_CROSS_PLAY -> R.string.achievement_double_cross_play
            AchievementId.SOLID_WORD_18 -> R.string.achievement_solid_word_18
            AchievementId.RARE_TILE_STRIKE -> R.string.achievement_rare_tile_strike
            AchievementId.FIVE_LETTER_WORD -> R.string.achievement_five_letter_word
            AchievementId.EDGE_EXPLORER -> R.string.achievement_edge_explorer
            AchievementId.GRID_2X2_BUILDER -> R.string.achievement_grid_2x2_builder
            AchievementId.CORNER_CONQUEROR -> R.string.achievement_corner_conqueror
            AchievementId.TARGET_CELESTIAL -> R.string.achievement_target_celestial
            AchievementId.TARGET_TREASURE -> R.string.achievement_target_treasure
            AchievementId.SIX_LETTER_WORD -> R.string.achievement_six_letter_word
            AchievementId.TARGET_ZAP -> R.string.achievement_target_zap
            AchievementId.HOT_WORD_30 -> R.string.achievement_hot_word_30
            AchievementId.PALINDROME_PLAY -> R.string.achievement_palindrome_play
            AchievementId.TARGET_ECHO -> R.string.achievement_target_echo
            AchievementId.OCTO_WORDSMITH -> R.string.achievement_octo_wordsmith
            AchievementId.GRID_3X3_MASTER -> R.string.achievement_grid_3x3_master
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
