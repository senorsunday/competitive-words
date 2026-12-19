package com.competitivewords.app.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.competitivewords.app.R
import com.competitivewords.app.firebase.QuickReactionId
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.AchievementCategory
import com.competitivewords.core.engine.AchievementDifficulty
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.BadgeTier
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.BonusLayoutKind
import com.competitivewords.core.model.ChallengePolicy
import com.competitivewords.core.model.ChessOvertimePolicy
import com.competitivewords.core.model.GeometricPattern
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.MatchEndCode
import com.competitivewords.core.model.MatchState
import java.util.Locale

/**
 * Provides localized [Resources] without overriding [androidx.compose.ui.platform.LocalContext],
 * keeping Activity launchers (file pickers, share sheets) intact while allowing instant live
 * in-app language switching and automatic system-language detection.
 */
val LocalAppResources = staticCompositionLocalOf<Resources> {
    error("LocalAppResources was not provided")
}

val LocalAppLanguageCode = staticCompositionLocalOf { "en" }

@Composable
fun tr(@StringRes id: Int): String = LocalAppResources.current.getString(id)

@Composable
fun tr(@StringRes id: Int, vararg args: Any): String = LocalAppResources.current.getString(id, *args)

object AppLocalization {

    val SUPPORTED_LANGUAGE_CODES: List<String> = listOf(
        "en", "es", "fr", "de", "it", "pt", "nl", "pl", "sv", "ru", "el", "uk", "zh", "yue"
    )

    private val SUPPORTED_SET: Set<String> = SUPPORTED_LANGUAGE_CODES.toSet()

    fun nativeLanguageName(code: String): String = when (code.trim().lowercase(Locale.ROOT).replace('_', '-')) {
        "en" -> "English"
        "es" -> "Español"
        "fr" -> "Français"
        "de" -> "Deutsch"
        "it" -> "Italiano"
        "pt" -> "Português"
        "nl" -> "Nederlands"
        "pl" -> "Polski"
        "sv" -> "Svenska"
        "ru" -> "Русский"
        "el" -> "Ελληνικά"
        "uk" -> "Українська"
        "zh" -> "中文 (普通话)"
        "zh-pinyin" -> "普通话 (拼音)"
        "zh-hanzi" -> "普通话 (汉字)"
        "yue" -> "粵語 (廣東話)"
        "yue-jyutping" -> "粵語 (粵拼)"
        "yue-hanzi" -> "粵語 (漢字)"
        else -> code.uppercase(Locale.ROOT)
    }

    fun systemLocalesOf(config: Configuration): List<Locale> {
        val list = config.locales
        return buildList(list.size()) {
            for (i in 0 until list.size()) {
                add(list[i])
            }
        }
    }

    private fun matchTagToSupported(raw: String): String? {
        val clean = raw.trim().lowercase(Locale.ROOT).replace('_', '-')
        if (clean.isEmpty()) return null
        if (clean == "yue" || clean.startsWith("yue-") ||
            clean == "zh-hk" || clean == "zh-mo" ||
            clean.startsWith("zh-hant-hk") || clean.startsWith("zh-hant-mo")
        ) {
            return "yue"
        }
        val base = clean.substringBefore('-')
        return if (base in SUPPORTED_SET) base else null
    }

    private fun matchLocaleToSupported(locale: Locale): String? {
        val lang = locale.language.lowercase(Locale.ROOT)
        val country = locale.country.uppercase(Locale.ROOT)
        if (lang == "yue" || (lang == "zh" && (country == "HK" || country == "MO"))) {
            return "yue"
        }
        if (lang in SUPPORTED_SET) return lang
        return matchTagToSupported(locale.toLanguageTag())
    }

    /**
     * Resolves the active UI language code from an explicit user override (if set) or the
     * device's ordered system locale list, mapping Hong Kong / Macau Chinese (`zh-HK`, `zh-MO`,
     * `yue`) to Cantonese (`"yue"`), other Chinese locales to Mandarin (`"zh"`), and falling back
     * cleanly to `"en"`.
     */
    fun resolveLanguageCode(overrideCode: String, systemLocales: List<Locale>): String {
        matchTagToSupported(overrideCode)?.let { return it }
        for (locale in systemLocales) {
            matchLocaleToSupported(locale)?.let { return it }
        }
        return "en"
    }

    fun resolveLanguageCode(context: Context, overrideCode: String): String {
        val locales = systemLocalesOf(context.resources.configuration)
        return resolveLanguageCode(overrideCode, locales)
    }

    /**
     * Returns [Resources] configured for [overrideCode], or automatically resolved from the
     * device's system locales (including mapping `zh-HK`/`zh-MO` devices to `values-b+yue`).
     */
    fun localizedResourcesFor(context: Context, overrideCode: String): Resources {
        val systemLocales = systemLocalesOf(context.resources.configuration)
        val resolved = resolveLanguageCode(overrideCode, systemLocales)
        val cleanOverride = overrideCode.trim().lowercase(Locale.ROOT)
        val primarySystemLang = systemLocales.firstOrNull()?.language?.lowercase(Locale.ROOT)
        if (cleanOverride.isEmpty() && resolved == primarySystemLang) {
            return context.resources
        }
        val locale = Locale.forLanguageTag(resolved)
        val cfg = Configuration(context.resources.configuration)
        cfg.setLocale(locale)
        return context.createConfigurationContext(cfg).resources
    }

    fun aiBandLabel(res: Resources, band: AiDifficulty.Band): String = when (band) {
        AiDifficulty.Band.EASY -> res.getString(R.string.ai_band_easy)
        AiDifficulty.Band.MEDIUM -> res.getString(R.string.ai_band_medium)
        AiDifficulty.Band.HARD -> res.getString(R.string.ai_band_hard)
        AiDifficulty.Band.EXPERT -> res.getString(R.string.ai_band_expert)
    }

    fun aiLevelName(res: Resources, level: Int): String = when (level.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)) {
        1 -> res.getString(R.string.ai_level_1_name)
        2 -> res.getString(R.string.ai_level_2_name)
        3 -> res.getString(R.string.ai_level_3_name)
        4 -> res.getString(R.string.ai_level_4_name)
        5 -> res.getString(R.string.ai_level_5_name)
        6 -> res.getString(R.string.ai_level_6_name)
        7 -> res.getString(R.string.ai_level_7_name)
        8 -> res.getString(R.string.ai_level_8_name)
        9 -> res.getString(R.string.ai_level_9_name)
        10 -> res.getString(R.string.ai_level_10_name)
        11 -> res.getString(R.string.ai_level_11_name)
        else -> res.getString(R.string.ai_level_12_name)
    }

    fun aiLevelLabel(res: Resources, level: Int): String {
        val clamped = level.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        return res.getString(R.string.ai_level_label, clamped, aiLevelName(res, clamped))
    }

    fun aiLevelSummary(res: Resources, level: Int): String = when (level.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)) {
        1 -> res.getString(R.string.ai_level_1_summary)
        2 -> res.getString(R.string.ai_level_2_summary)
        3 -> res.getString(R.string.ai_level_3_summary)
        4 -> res.getString(R.string.ai_level_4_summary)
        5 -> res.getString(R.string.ai_level_5_summary)
        6 -> res.getString(R.string.ai_level_6_summary)
        7 -> res.getString(R.string.ai_level_7_summary)
        8 -> res.getString(R.string.ai_level_8_summary)
        9 -> res.getString(R.string.ai_level_9_summary)
        10 -> res.getString(R.string.ai_level_10_summary)
        11 -> res.getString(R.string.ai_level_11_summary)
        else -> res.getString(R.string.ai_level_12_summary)
    }

    fun aiStyleName(res: Resources, style: AiStyle): String = when (style) {
        AiStyle.BALANCED -> res.getString(R.string.ai_style_balanced)
        AiStyle.AGGRESSIVE -> res.getString(R.string.ai_style_aggressive)
        AiStyle.DEFENSIVE -> res.getString(R.string.ai_style_defensive)
        AiStyle.WORDSMITH -> res.getString(R.string.ai_style_wordsmith)
    }

    fun aiStyleSummary(res: Resources, style: AiStyle): String = when (style) {
        AiStyle.BALANCED -> res.getString(R.string.ai_style_balanced_summary)
        AiStyle.AGGRESSIVE -> res.getString(R.string.ai_style_aggressive_summary)
        AiStyle.DEFENSIVE -> res.getString(R.string.ai_style_defensive_summary)
        AiStyle.WORDSMITH -> res.getString(R.string.ai_style_wordsmith_summary)
    }

    fun computerSeatName(res: Resources, level: Int): String {
        val clamped = level.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        return res.getString(R.string.label_computer_seat_name, aiLevelName(res, clamped), clamped)
    }

    fun topologyLabel(res: Resources, topology: BoardTopology): String = when {
        topology.wrapHorizontal && topology.wrapVertical -> res.getString(R.string.topology_torus)
        topology.wrapHorizontal -> res.getString(R.string.topology_wrap_h)
        topology.wrapVertical -> res.getString(R.string.topology_wrap_v)
        else -> res.getString(R.string.topology_flat)
    }

    fun bonusLayoutKindLabel(res: Resources, kind: BonusLayoutKind): String = when (kind) {
        BonusLayoutKind.SCALED_CLASSIC -> res.getString(R.string.bonus_scaled_classic)
        BonusLayoutKind.REPEATING_GEOMETRIC -> res.getString(R.string.bonus_repeating_geometric)
        BonusLayoutKind.SYMMETRIC_RANDOM -> res.getString(R.string.bonus_symmetric_random)
        BonusLayoutKind.FULLY_RANDOM -> res.getString(R.string.bonus_fully_random)
        BonusLayoutKind.CUSTOM -> res.getString(R.string.bonus_custom)
    }

    fun bonusLayoutPillLabel(res: Resources, kind: BonusLayoutKind): String = when (kind) {
        BonusLayoutKind.SCALED_CLASSIC -> res.getString(R.string.bonus_pill_classic)
        BonusLayoutKind.REPEATING_GEOMETRIC -> res.getString(R.string.bonus_pill_geometric)
        BonusLayoutKind.SYMMETRIC_RANDOM -> res.getString(R.string.bonus_pill_symmetric)
        BonusLayoutKind.FULLY_RANDOM -> res.getString(R.string.bonus_pill_random)
        BonusLayoutKind.CUSTOM -> res.getString(R.string.bonus_pill_custom)
    }

    fun geometricPatternLabel(res: Resources, pattern: GeometricPattern): String = when (pattern) {
        GeometricPattern.RINGS -> res.getString(R.string.pattern_rings)
        GeometricPattern.GRID -> res.getString(R.string.pattern_grid)
        GeometricPattern.DIAGONALS -> res.getString(R.string.pattern_diagonals)
        GeometricPattern.CHECKERBOARD -> res.getString(R.string.pattern_checkerboard)
    }

    fun clockModeLabel(res: Resources, mode: MatchClockMode): String = when (mode) {
        MatchClockMode.NONE -> res.getString(R.string.clock_none)
        MatchClockMode.PER_TURN -> res.getString(R.string.clock_per_turn)
        MatchClockMode.CHESS_CLOCK -> res.getString(R.string.clock_chess)
    }

    fun connectionModeLabel(res: Resources, mode: ConnectionMode): String = when (mode) {
        ConnectionMode.FIREBASE_CLOUD -> res.getString(R.string.conn_firebase_online)
        ConnectionMode.PASS_AND_PLAY -> res.getString(R.string.conn_pass_play)
        ConnectionMode.LOCAL_WEB_HOST -> res.getString(R.string.conn_web_browser)
        ConnectionMode.NEARBY_OFFLINE -> res.getString(R.string.conn_same_room)
        ConnectionMode.LAN_WIFI -> res.getString(R.string.conn_home_wifi)
        ConnectionMode.USB_DIRECT -> res.getString(R.string.usb_direct_label)
        ConnectionMode.INTERNET_WEBRTC -> res.getString(R.string.conn_online_code)
        ConnectionMode.SMS_MMS_RCS -> res.getString(R.string.conn_sms_mms_rcs)
        ConnectionMode.UHF_RADIO -> res.getString(R.string.conn_uhf_radio)
    }

    fun connectionModeDesc(res: Resources, mode: ConnectionMode): String = when (mode) {
        ConnectionMode.FIREBASE_CLOUD -> res.getString(R.string.conn_firebase_online_desc)
        ConnectionMode.PASS_AND_PLAY -> res.getString(R.string.conn_pass_play_desc)
        ConnectionMode.LOCAL_WEB_HOST -> res.getString(R.string.conn_web_browser_desc)
        ConnectionMode.NEARBY_OFFLINE -> res.getString(R.string.conn_same_room_desc)
        ConnectionMode.LAN_WIFI -> res.getString(R.string.conn_home_wifi_desc)
        ConnectionMode.USB_DIRECT -> res.getString(R.string.usb_direct_desc)
        ConnectionMode.INTERNET_WEBRTC -> res.getString(R.string.conn_online_code_desc)
        ConnectionMode.SMS_MMS_RCS -> res.getString(R.string.conn_sms_mms_rcs_desc)
        ConnectionMode.UHF_RADIO -> res.getString(R.string.conn_uhf_radio_desc)
    }

    fun overtimePolicyLabel(res: Resources, policy: ChessOvertimePolicy): String = when (policy) {
        ChessOvertimePolicy.FORFEIT_ON_EXPIRY -> res.getString(R.string.ruleset_overtime_forfeit)
        ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE -> res.getString(R.string.ruleset_overtime_penalty)
    }

    fun challengePolicyLabel(res: Resources, policy: ChallengePolicy): String = when (policy) {
        ChallengePolicy.NONE -> res.getString(R.string.challenge_none)
        ChallengePolicy.DOUBLE_CHALLENGE -> res.getString(R.string.challenge_double)
        ChallengePolicy.FIVE_POINT_PENALTY -> res.getString(R.string.challenge_five_pt)
    }

    fun invalidMoveMessage(res: Resources, invalid: MatchEngine.MovePreviewResult.Invalid): String = when (invalid.code) {
        MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS -> res.getString(R.string.err_move_not_in_progress)
        MatchEngine.InvalidMoveCode.NOT_YOUR_TURN -> res.getString(R.string.err_move_not_your_turn)
        MatchEngine.InvalidMoveCode.NO_TILES_PLACED -> res.getString(R.string.err_move_no_tiles)
        MatchEngine.InvalidMoveCode.BLANK_NEEDS_SYMBOL -> res.getString(R.string.err_move_blank_needs_symbol)
        MatchEngine.InvalidMoveCode.SQUARE_OCCUPIED,
        MatchEngine.InvalidMoveCode.SQUARE_CONFLICT -> res.getString(R.string.err_move_square_occupied)
        MatchEngine.InvalidMoveCode.SQUARE_BLOCKED -> res.getString(R.string.err_move_square_blocked)
        MatchEngine.InvalidMoveCode.NOT_SINGLE_LINE -> res.getString(R.string.err_move_not_single_line)
        MatchEngine.InvalidMoveCode.FIRST_PLAY_START_ZONE -> res.getString(R.string.err_move_first_start_zone)
        MatchEngine.InvalidMoveCode.FIRST_PLAY_MIN_TWO -> res.getString(R.string.err_move_first_min_two)
        MatchEngine.InvalidMoveCode.MUST_CONNECT_EXISTING -> res.getString(R.string.err_move_must_connect)
        MatchEngine.InvalidMoveCode.MUST_BE_CONTIGUOUS -> res.getString(R.string.err_move_must_contiguous)
        MatchEngine.InvalidMoveCode.NO_WORDS_FORMED -> res.getString(R.string.err_move_no_words)
        MatchEngine.InvalidMoveCode.WORDS_NOT_IN_DICTIONARY ->
            res.getString(R.string.err_move_words_invalid, invalid.invalidWords.joinToString(", "))
        MatchEngine.InvalidMoveCode.WORDS_BANNED ->
            res.getString(R.string.err_move_words_banned, invalid.invalidWords.joinToString(", "))
        MatchEngine.InvalidMoveCode.STEAL_BLANK_INVALID ->
            res.getString(R.string.invalid_steal_blank)
        MatchEngine.InvalidMoveCode.RACK_UNAVAILABLE,
        MatchEngine.InvalidMoveCode.DUPLICATE_TILE,
        MatchEngine.InvalidMoveCode.TILE_NOT_IN_RACK,
        MatchEngine.InvalidMoveCode.OUT_OF_BOUNDS,
        MatchEngine.InvalidMoveCode.UNKNOWN ->
            res.getString(R.string.err_move_generic)
    }

    fun matchEndReason(res: Resources, state: MatchState): String = when (state.endCode) {
        MatchEndCode.PLAYER_EMPTIED_RACK ->
            res.getString(R.string.end_reason_emptied_rack, state.endActorName ?: state.activePlayerSeat.displayName)
        MatchEndCode.CONSECUTIVE_SCORELESS_TURNS ->
            res.getString(R.string.end_reason_scoreless, state.consecutiveScorelessTurns.coerceAtLeast(1))
        MatchEndCode.ALL_OPPONENTS_RESIGNED ->
            res.getString(R.string.end_reason_resigned, state.endActorName ?: "")
        MatchEndCode.CLOCK_EXPIRED ->
            res.getString(R.string.end_reason_clock, state.endActorName ?: "")
        MatchEndCode.FINISHED ->
            res.getString(R.string.end_reason_finished)
        null ->
            state.endReason?.takeIf { it.isNotBlank() } ?: res.getString(R.string.end_reason_finished)
    }

    fun achievementCategoryLabel(res: Resources, category: AchievementCategory): String = when (category) {
        AchievementCategory.FIRST_STEPS -> res.getString(R.string.ach_cat_first_steps)
        AchievementCategory.GAME_MODES -> res.getString(R.string.ach_cat_game_modes)
        AchievementCategory.CHALLENGES -> res.getString(R.string.ach_cat_challenges)
        AchievementCategory.MILESTONES -> res.getString(R.string.ach_cat_milestones)
        AchievementCategory.WORDCRAFT -> res.getString(R.string.ach_cat_wordcraft)
        AchievementCategory.MASTERY -> res.getString(R.string.ach_cat_mastery)
        AchievementCategory.EXPLORER -> res.getString(R.string.ach_cat_explorer)
    }

    fun achievementDifficultyLabel(res: Resources, difficulty: AchievementDifficulty): String = when (difficulty) {
        AchievementDifficulty.EASY -> res.getString(R.string.ach_diff_easy)
        AchievementDifficulty.MEDIUM -> res.getString(R.string.ach_diff_medium)
        AchievementDifficulty.HARD -> res.getString(R.string.ach_diff_hard)
        AchievementDifficulty.EXPERT -> res.getString(R.string.ach_diff_expert)
    }

    fun badgeTierLabel(res: Resources, tier: BadgeTier): String = when (tier) {
        BadgeTier.BRONZE -> res.getString(R.string.ach_tier_bronze)
        BadgeTier.SILVER -> res.getString(R.string.ach_tier_silver)
        BadgeTier.GOLD -> res.getString(R.string.ach_tier_gold)
        BadgeTier.PLATINUM -> res.getString(R.string.ach_tier_platinum)
    }

    fun achievementTitle(res: Resources, id: AchievementId): String = when (id) {
        AchievementId.FIRST_SPECIAL_MODE -> res.getString(R.string.ach_first_special_mode_title)
        AchievementId.FIRST_DAILY_CHALLENGE -> res.getString(R.string.ach_first_daily_challenge_title)
        AchievementId.FIRST_WORD_LOOKUP -> res.getString(R.string.ach_first_word_lookup_title)
        AchievementId.FIRST_PUZZLE_EXPORT -> res.getString(R.string.ach_first_puzzle_export_title)
        AchievementId.FIRST_CUSTOM_RULESET -> res.getString(R.string.ach_first_custom_ruleset_title)
        AchievementId.FIRST_THEME_CUSTOMIZED -> res.getString(R.string.ach_first_theme_customized_title)
        AchievementId.FIRST_SHIFTY_PLAY -> res.getString(R.string.ach_first_shifty_play_title)
        AchievementId.FIRST_GROWING_PLAY -> res.getString(R.string.ach_first_growing_play_title)
        AchievementId.FIRST_FFA_PLAY -> res.getString(R.string.ach_first_ffa_play_title)
        AchievementId.TERRITORY_VICTOR -> res.getString(R.string.ach_territory_victor_title)
        AchievementId.TERRITORY_CLUSTER_12 -> res.getString(R.string.ach_territory_cluster_12_title)
        AchievementId.DRAFT_VICTOR -> res.getString(R.string.ach_draft_victor_title)
        AchievementId.BOMB_DEFUSER_3 -> res.getString(R.string.ach_bomb_defuser_3_title)
        AchievementId.BOMB_VICTOR -> res.getString(R.string.ach_bomb_victor_title)
        AchievementId.COOP_TEAM_VICTORY -> res.getString(R.string.ach_coop_team_victory_title)
        AchievementId.COOP_GENEROUS_GIFTER -> res.getString(R.string.ach_coop_generous_gifter_title)
        AchievementId.KOTH_VICTOR -> res.getString(R.string.ach_koth_victor_title)
        AchievementId.STRATEGIC_ALL_ROUNDER -> res.getString(R.string.ach_strategic_all_rounder_title)
        AchievementId.GRIDLOCK_SOLVER -> res.getString(R.string.ach_gridlock_solver_title)
        AchievementId.GRIDLOCK_THREE_STARS -> res.getString(R.string.ach_gridlock_three_stars_title)
        AchievementId.BRIDGE_CONNECTOR -> res.getString(R.string.ach_bridge_connector_title)
        AchievementId.BOARD_CLEAR_PERFECT -> res.getString(R.string.ach_board_clear_perfect_title)
        AchievementId.CLEAR_BAG_VICTORY -> res.getString(R.string.ach_clear_bag_victory_title)
        AchievementId.SPEED_BLITZ_150 -> res.getString(R.string.ach_speed_blitz_150_title)
        AchievementId.SPEED_BLITZ_250 -> res.getString(R.string.ach_speed_blitz_250_title)
        AchievementId.DAILY_PUZZLE_THREE_STARS -> res.getString(R.string.ach_daily_puzzle_three_stars_title)
        AchievementId.FIRST_VICTORY -> res.getString(R.string.ach_first_victory_title)
        AchievementId.RISING_CHAMPION -> res.getString(R.string.ach_rising_champion_title)
        AchievementId.VETERAN_PLAYER -> res.getString(R.string.ach_veteran_player_title)
        AchievementId.POINT_HARVESTER -> res.getString(R.string.ach_point_harvester_title)
        AchievementId.SCORE_TITAN -> res.getString(R.string.ach_score_titan_title)
        AchievementId.WORD_COLLECTOR -> res.getString(R.string.ach_word_collector_title)
        AchievementId.LEXICON_LEGEND -> res.getString(R.string.ach_lexicon_legend_title)
        AchievementId.BIG_WORD_40 -> res.getString(R.string.ach_big_word_40_title)
        AchievementId.MONSTER_WORD_80 -> res.getString(R.string.ach_monster_word_80_title)
        AchievementId.FIRST_BINGO -> res.getString(R.string.ach_first_bingo_title)
        AchievementId.BINGO_MASTER -> res.getString(R.string.ach_bingo_master_title)
        AchievementId.BEAT_HARD_AI -> res.getString(R.string.ach_beat_hard_ai_title)
        AchievementId.GRANDMASTER_SLAYER -> res.getString(R.string.ach_grandmaster_slayer_title)
        AchievementId.DAILY_CHALLENGES_7 -> res.getString(R.string.ach_daily_challenges_7_title)
        AchievementId.SOLITAIRE_250 -> res.getString(R.string.ach_solitaire_250_title)
        AchievementId.WRAP_NAVIGATOR -> res.getString(R.string.ach_wrap_navigator_title)
        AchievementId.ARCHITECT -> res.getString(R.string.ach_architect_title)
        AchievementId.POLYGLOT -> res.getString(R.string.ach_polyglot_title)
        AchievementId.FOUR_WAY_THINKER -> res.getString(R.string.ach_four_way_thinker_title)
        AchievementId.MIRROR_MASTER -> res.getString(R.string.ach_mirror_master_title)
        AchievementId.PALINDROME_WIZARD -> res.getString(R.string.ach_palindrome_wizard_title)
        AchievementId.HINT_FREE_STREAK_5 -> res.getString(R.string.ach_hint_free_streak_5_title)
        AchievementId.ITEM_DROP_HUNTER -> res.getString(R.string.ach_item_drop_hunter_title)
        AchievementId.DOUBLE_LETTER_PLAY -> res.getString(R.string.ach_double_letter_play_title)
        AchievementId.TILE_STACK_PLAY -> res.getString(R.string.ach_tile_stack_play_title)
        AchievementId.DOUBLE_CROSS_PLAY -> res.getString(R.string.ach_double_cross_play_title)
        AchievementId.SOLID_WORD_18 -> res.getString(R.string.ach_solid_word_18_title)
        AchievementId.RARE_TILE_STRIKE -> res.getString(R.string.ach_rare_tile_strike_title)
        AchievementId.FIVE_LETTER_WORD -> res.getString(R.string.ach_five_letter_word_title)
        AchievementId.EDGE_EXPLORER -> res.getString(R.string.ach_edge_explorer_title)
        AchievementId.GRID_2X2_BUILDER -> res.getString(R.string.ach_grid_2x2_builder_title)
        AchievementId.CORNER_CONQUEROR -> res.getString(R.string.ach_corner_conqueror_title)
        AchievementId.TARGET_CELESTIAL -> res.getString(R.string.ach_target_celestial_title)
        AchievementId.TARGET_TREASURE -> res.getString(R.string.ach_target_treasure_title)
        AchievementId.SIX_LETTER_WORD -> res.getString(R.string.ach_six_letter_word_title)
        AchievementId.TARGET_ZAP -> res.getString(R.string.ach_target_zap_title)
        AchievementId.HOT_WORD_30 -> res.getString(R.string.ach_hot_word_30_title)
        AchievementId.PALINDROME_PLAY -> res.getString(R.string.ach_palindrome_play_title)
        AchievementId.TARGET_ECHO -> res.getString(R.string.ach_target_echo_title)
        AchievementId.OCTO_WORDSMITH -> res.getString(R.string.ach_octo_wordsmith_title)
        AchievementId.GRID_3X3_MASTER -> res.getString(R.string.ach_grid_3x3_master_title)
    }

    fun achievementDesc(res: Resources, id: AchievementId): String = when (id) {
        AchievementId.FIRST_SPECIAL_MODE -> res.getString(R.string.ach_first_special_mode_desc)
        AchievementId.FIRST_DAILY_CHALLENGE -> res.getString(R.string.ach_first_daily_challenge_desc)
        AchievementId.FIRST_WORD_LOOKUP -> res.getString(R.string.ach_first_word_lookup_desc)
        AchievementId.FIRST_PUZZLE_EXPORT -> res.getString(R.string.ach_first_puzzle_export_desc)
        AchievementId.FIRST_CUSTOM_RULESET -> res.getString(R.string.ach_first_custom_ruleset_desc)
        AchievementId.FIRST_THEME_CUSTOMIZED -> res.getString(R.string.ach_first_theme_customized_desc)
        AchievementId.FIRST_SHIFTY_PLAY -> res.getString(R.string.ach_first_shifty_play_desc)
        AchievementId.FIRST_GROWING_PLAY -> res.getString(R.string.ach_first_growing_play_desc)
        AchievementId.FIRST_FFA_PLAY -> res.getString(R.string.ach_first_ffa_play_desc)
        AchievementId.TERRITORY_VICTOR -> res.getString(R.string.ach_territory_victor_desc)
        AchievementId.TERRITORY_CLUSTER_12 -> res.getString(R.string.ach_territory_cluster_12_desc)
        AchievementId.DRAFT_VICTOR -> res.getString(R.string.ach_draft_victor_desc)
        AchievementId.BOMB_DEFUSER_3 -> res.getString(R.string.ach_bomb_defuser_3_desc)
        AchievementId.BOMB_VICTOR -> res.getString(R.string.ach_bomb_victor_desc)
        AchievementId.COOP_TEAM_VICTORY -> res.getString(R.string.ach_coop_team_victory_desc)
        AchievementId.COOP_GENEROUS_GIFTER -> res.getString(R.string.ach_coop_generous_gifter_desc)
        AchievementId.KOTH_VICTOR -> res.getString(R.string.ach_koth_victor_desc)
        AchievementId.STRATEGIC_ALL_ROUNDER -> res.getString(R.string.ach_strategic_all_rounder_desc)
        AchievementId.GRIDLOCK_SOLVER -> res.getString(R.string.ach_gridlock_solver_desc)
        AchievementId.GRIDLOCK_THREE_STARS -> res.getString(R.string.ach_gridlock_three_stars_desc)
        AchievementId.BRIDGE_CONNECTOR -> res.getString(R.string.ach_bridge_connector_desc)
        AchievementId.BOARD_CLEAR_PERFECT -> res.getString(R.string.ach_board_clear_perfect_desc)
        AchievementId.CLEAR_BAG_VICTORY -> res.getString(R.string.ach_clear_bag_victory_desc)
        AchievementId.SPEED_BLITZ_150 -> res.getString(R.string.ach_speed_blitz_150_desc)
        AchievementId.SPEED_BLITZ_250 -> res.getString(R.string.ach_speed_blitz_250_desc)
        AchievementId.DAILY_PUZZLE_THREE_STARS -> res.getString(R.string.ach_daily_puzzle_three_stars_desc)
        AchievementId.FIRST_VICTORY -> res.getString(R.string.ach_first_victory_desc)
        AchievementId.RISING_CHAMPION -> res.getString(R.string.ach_rising_champion_desc)
        AchievementId.VETERAN_PLAYER -> res.getString(R.string.ach_veteran_player_desc)
        AchievementId.POINT_HARVESTER -> res.getString(R.string.ach_point_harvester_desc)
        AchievementId.SCORE_TITAN -> res.getString(R.string.ach_score_titan_desc)
        AchievementId.WORD_COLLECTOR -> res.getString(R.string.ach_word_collector_desc)
        AchievementId.LEXICON_LEGEND -> res.getString(R.string.ach_lexicon_legend_desc)
        AchievementId.BIG_WORD_40 -> res.getString(R.string.ach_big_word_40_desc)
        AchievementId.MONSTER_WORD_80 -> res.getString(R.string.ach_monster_word_80_desc)
        AchievementId.FIRST_BINGO -> res.getString(R.string.ach_first_bingo_desc)
        AchievementId.BINGO_MASTER -> res.getString(R.string.ach_bingo_master_desc)
        AchievementId.BEAT_HARD_AI -> res.getString(R.string.ach_beat_hard_ai_desc)
        AchievementId.GRANDMASTER_SLAYER -> res.getString(R.string.ach_grandmaster_slayer_desc)
        AchievementId.DAILY_CHALLENGES_7 -> res.getString(R.string.ach_daily_challenges_7_desc)
        AchievementId.SOLITAIRE_250 -> res.getString(R.string.ach_solitaire_250_desc)
        AchievementId.WRAP_NAVIGATOR -> res.getString(R.string.ach_wrap_navigator_desc)
        AchievementId.ARCHITECT -> res.getString(R.string.ach_architect_desc)
        AchievementId.POLYGLOT -> res.getString(R.string.ach_polyglot_desc)
        AchievementId.FOUR_WAY_THINKER -> res.getString(R.string.ach_four_way_thinker_desc)
        AchievementId.MIRROR_MASTER -> res.getString(R.string.ach_mirror_master_desc)
        AchievementId.PALINDROME_WIZARD -> res.getString(R.string.ach_palindrome_wizard_desc)
        AchievementId.HINT_FREE_STREAK_5 -> res.getString(R.string.ach_hint_free_streak_5_desc)
        AchievementId.ITEM_DROP_HUNTER -> res.getString(R.string.ach_item_drop_hunter_desc)
        AchievementId.DOUBLE_LETTER_PLAY -> res.getString(R.string.ach_double_letter_play_desc)
        AchievementId.TILE_STACK_PLAY -> res.getString(R.string.ach_tile_stack_play_desc)
        AchievementId.DOUBLE_CROSS_PLAY -> res.getString(R.string.ach_double_cross_play_desc)
        AchievementId.SOLID_WORD_18 -> res.getString(R.string.ach_solid_word_18_desc)
        AchievementId.RARE_TILE_STRIKE -> res.getString(R.string.ach_rare_tile_strike_desc)
        AchievementId.FIVE_LETTER_WORD -> res.getString(R.string.ach_five_letter_word_desc)
        AchievementId.EDGE_EXPLORER -> res.getString(R.string.ach_edge_explorer_desc)
        AchievementId.GRID_2X2_BUILDER -> res.getString(R.string.ach_grid_2x2_builder_desc)
        AchievementId.CORNER_CONQUEROR -> res.getString(R.string.ach_corner_conqueror_desc)
        AchievementId.TARGET_CELESTIAL -> res.getString(R.string.ach_target_celestial_desc)
        AchievementId.TARGET_TREASURE -> res.getString(R.string.ach_target_treasure_desc)
        AchievementId.SIX_LETTER_WORD -> res.getString(R.string.ach_six_letter_word_desc)
        AchievementId.TARGET_ZAP -> res.getString(R.string.ach_target_zap_desc)
        AchievementId.HOT_WORD_30 -> res.getString(R.string.ach_hot_word_30_desc)
        AchievementId.PALINDROME_PLAY -> res.getString(R.string.ach_palindrome_play_desc)
        AchievementId.TARGET_ECHO -> res.getString(R.string.ach_target_echo_desc)
        AchievementId.OCTO_WORDSMITH -> res.getString(R.string.ach_octo_wordsmith_desc)
        AchievementId.GRID_3X3_MASTER -> res.getString(R.string.ach_grid_3x3_master_desc)
    }

    fun dailyThemeLabel(res: Resources, theme: com.competitivewords.core.engine.DailyChallengeGenerator.DailyTheme): String = when (theme) {
        com.competitivewords.core.engine.DailyChallengeGenerator.DailyTheme.CLASSIC -> res.getString(R.string.daily_theme_classic)
        com.competitivewords.core.engine.DailyChallengeGenerator.DailyTheme.SYMMETRIC -> res.getString(R.string.daily_theme_symmetric)
        com.competitivewords.core.engine.DailyChallengeGenerator.DailyTheme.BLITZ_9X9 -> res.getString(R.string.daily_theme_blitz)
        com.competitivewords.core.engine.DailyChallengeGenerator.DailyTheme.MIRROR_PALINDROMES -> res.getString(R.string.daily_theme_mirror)
        com.competitivewords.core.engine.DailyChallengeGenerator.DailyTheme.TORUS_WRAP -> res.getString(R.string.daily_theme_torus)
    }

    fun boardThemeLabel(res: Resources, theme: BoardTheme): String = when (theme) {
        BoardTheme.CLASSIC_IVORY -> res.getString(R.string.theme_board_classic)
        BoardTheme.TOURNAMENT_EMERALD -> res.getString(R.string.theme_board_emerald)
        BoardTheme.WARM_WALNUT -> res.getString(R.string.theme_board_walnut)
        BoardTheme.MIDNIGHT_OBSIDIAN -> res.getString(R.string.theme_board_obsidian)
        BoardTheme.ROYAL_SLATE -> res.getString(R.string.theme_board_slate)
        BoardTheme.MIRROR_PRISM -> res.getString(R.string.theme_board_mirror_prism)
    }

    fun tileThemeLabel(res: Resources, theme: TileTheme): String = when (theme) {
        TileTheme.CLASSIC_IVORY -> res.getString(R.string.theme_tile_classic)
        TileTheme.WARM_WOOD -> res.getString(R.string.theme_tile_wood)
        TileTheme.HIGH_CONTRAST_PURE -> res.getString(R.string.theme_tile_high_contrast)
        TileTheme.SLATE_DARK -> res.getString(R.string.theme_tile_slate_dark)
        TileTheme.OCEAN_PORCELAIN -> res.getString(R.string.theme_tile_porcelain)
    }

    fun rackSortLabel(res: Resources, mode: RackSortMode): String = when (mode) {
        RackSortMode.SHUFFLE -> res.getString(R.string.rack_sort_shuffle)
        RackSortMode.ALPHABETICAL -> res.getString(R.string.rack_sort_az)
        RackSortMode.HIGH_POINTS -> res.getString(R.string.rack_sort_points)
        RackSortMode.VOWELS_FIRST -> res.getString(R.string.rack_sort_vowels)
    }

    fun presetTitle(res: Resources, id: com.competitivewords.core.engine.RulesetPresets.PresetId): String = when (id) {
        com.competitivewords.core.engine.RulesetPresets.PresetId.STANDARD -> res.getString(R.string.preset_classic)
        com.competitivewords.core.engine.RulesetPresets.PresetId.QUICK_BLITZ -> res.getString(R.string.preset_quick_blitz)
        com.competitivewords.core.engine.RulesetPresets.PresetId.TORUS_WRAP -> res.getString(R.string.preset_torus_wrap)
        com.competitivewords.core.engine.RulesetPresets.PresetId.CYLINDER_WRAP -> res.getString(R.string.preset_cylinder_wrap)
        com.competitivewords.core.engine.RulesetPresets.PresetId.MEGA_25 -> res.getString(R.string.preset_mega_25)
        com.competitivewords.core.engine.RulesetPresets.PresetId.TOURNAMENT -> res.getString(R.string.preset_tournament)
        com.competitivewords.core.engine.RulesetPresets.PresetId.BILINGUAL_EN_ES -> res.getString(R.string.preset_bilingual)
        com.competitivewords.core.engine.RulesetPresets.PresetId.FOUR_WAY_WORDS -> res.getString(R.string.preset_four_way)
        com.competitivewords.core.engine.RulesetPresets.PresetId.MIRROR_PALINDROMES -> res.getString(R.string.preset_mirror_palindromes)
        com.competitivewords.core.engine.RulesetPresets.PresetId.CROSSWORD_ISLANDS -> res.getString(R.string.preset_crossword_islands)
        com.competitivewords.core.engine.RulesetPresets.PresetId.MYSTERY_BONUSES -> res.getString(R.string.preset_mystery_bonuses)
        com.competitivewords.core.engine.RulesetPresets.PresetId.SHIFTY_BOARD -> res.getString(R.string.preset_shifty_board)
    }

    fun cursorDirectionLabel(res: Resources, axis: com.competitivewords.core.model.Axis, stepDir: Int): String = when {
        axis == com.competitivewords.core.model.Axis.HORIZONTAL && stepDir < 0 -> res.getString(R.string.label_left)
        axis == com.competitivewords.core.model.Axis.HORIZONTAL -> res.getString(R.string.label_across)
        stepDir < 0 -> res.getString(R.string.label_up)
        else -> res.getString(R.string.label_down)
    }

    fun coachModeLabel(res: Resources, mode: RackLeaveEvaluator.CoachMode): String = when (mode) {
        RackLeaveEvaluator.CoachMode.MAX_POINTS -> res.getString(R.string.coach_mode_max_points)
        RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE -> res.getString(R.string.coach_mode_strategic_leave)
        RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL -> res.getString(R.string.coach_mode_defensive)
        RackLeaveEvaluator.CoachMode.BINGO_HUNTER -> res.getString(R.string.coach_mode_bingo_hunter)
    }

    fun leaveReasonLabel(
        res: Resources,
        code: RackLeaveEvaluator.LeaveReasonCode,
        keptSymbols: List<String> = emptyList()
    ): String {
        val keptStr = keptSymbols.joinToString(" ").ifBlank { "—" }
        return when (code) {
            RackLeaveEvaluator.LeaveReasonCode.KEEPS_BLANK -> res.getString(R.string.coach_leave_keeps_blank)
            RackLeaveEvaluator.LeaveReasonCode.KEEPS_S -> res.getString(R.string.coach_leave_keeps_s)
            RackLeaveEvaluator.LeaveReasonCode.STRONG_STEM -> res.getString(R.string.coach_leave_strong_stem, keptStr)
            RackLeaveEvaluator.LeaveReasonCode.DUMPS_HEAVY -> res.getString(R.string.coach_leave_dumps_heavy)
            RackLeaveEvaluator.LeaveReasonCode.AVOIDS_DUPLICATES -> res.getString(R.string.coach_leave_avoids_dupes)
            RackLeaveEvaluator.LeaveReasonCode.BALANCED_RACK -> res.getString(R.string.coach_leave_balanced, keptStr)
            RackLeaveEvaluator.LeaveReasonCode.HIGH_SCORE -> res.getString(R.string.coach_leave_high_score)
        }
    }

    fun quickReactionLabel(res: Resources, reaction: QuickReactionId): String = when (reaction) {
        QuickReactionId.NICE_PLAY -> res.getString(R.string.reaction_nice_play)
        QuickReactionId.GOOD_GAME -> res.getString(R.string.reaction_good_game)
        QuickReactionId.THINKING -> res.getString(R.string.reaction_thinking)
        QuickReactionId.WHOA -> res.getString(R.string.reaction_whoa)
        QuickReactionId.WELL_PLAYED -> res.getString(R.string.reaction_well_played)
    }

    fun formatClockMillis(ms: Long, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        return if (ms < 0L) {
            val sec = (-ms + 999L) / 1000L
            "-%d:%02d".format(locale, sec / 60L, sec % 60L)
        } else {
            val sec = (ms + 999L) / 1000L
            "%d:%02d".format(locale, sec / 60L, sec % 60L)
        }
    }
}
