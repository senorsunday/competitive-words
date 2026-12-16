# Google Play Games Services v2 — Play Console Setup Guide

Competitive Words ships with **Google Play Games Services (PGS) v2** fully integrated in code (`com.google.android.gms:play-services-games-v2:21.0.0`):

- **Silent & Manual Sign-In** ([`PlayGamesCoordinator`](../app/src/main/kotlin/com/competitivewords/app/playgames/PlayGamesCoordinator.kt)) — Respects offline play (`SUPPRESS_GAME_PROFILE_CREATION=true` in `AndroidManifest.xml`), keeps your local Ed25519 keypair as the primary P2P identity, and lets players sign in anytime from **Profile & Settings**.
- **67 Achievements Sync** — Unlocks standard achievements and updates idempotent partial step counts (`setSteps`) after every finished Match, plus a native Play Achievements button in **Achievements** and **Settings**.
- **5 Competitive Leaderboards** — Submits Peak Elo, Highest Single-Word Score, Solitaire High Score, Daily Challenge High Score, and AI Ladder Levels Conquered, plus a native Leaderboards button in **Competitive Stats** and **Settings**.
- **Cloud Saves (Snapshots)** — Saves and restores the full single-file JSON backup (`competitive_words_save_v1`) via Play Games Saved Games.

Until you paste your real Play Console IDs into `app/src/main/res/values/games-ids.xml`, all PGS calls safely no-op so local builds, offline play, and CI builds remain 100% green.

---

## Pre-Publishing Checklist in Google Play Console

### 1. Create the Play Games Project & Link OAuth Credentials
1. Open **Google Play Console** → select **Competitive Words** (`com.competitivewords.app`).
2. Navigate to **Grow users → Play Games Services → Setup and management → Configuration**.
3. Create (or link) a Google Cloud project for Play Games Services.
4. Under **Credentials**, create **Android OAuth 2.0 credentials** for the SHA-1 fingerprint of **every keystore** that signs your APK/AAB:
   - **Play App Signing key** (Play Console → *Test and release → Setup → App integrity → App signing key certificate* — required for Play Store users).
   - **Upload key** (for local release builds).
   - **Debug keystore** (`~/.android/debug.keystore` — optional, for testing on a local debug build).
5. Copy the numeric **Project ID** shown under your game title on the Configuration page.

### 2. Enable Saved Games (Cloud Sync)
1. In Play Console, go to **Play Games Services → Setup and management → Configuration → Properties**.
2. Toggle **Saved Games** to **On**.

### 3. Create the 67 Achievements
Go to **Play Games Services → Setup and management → Achievements → Create achievement** and create these 67 entries, one for every resource in [`games-ids.xml`](../app/src/main/res/values/games-ids.xml) (matching [`AchievementEngine`](../core/src/main/kotlin/com/competitivewords/core/engine/AchievementEngine.kt)). Create achievements with a target of 1 as **Standard** and the rest as **Incremental** with the listed total steps, because the app unlocks the first kind and sets steps on the second. Any resource left as a `TODO_` value is skipped when achievements sync.

| Resource Key (`games-ids.xml`) | Suggested Display Name | Type | Total Steps |
| :--- | :--- | :--- | :---: |
| `achievement_first_special_mode` | Strategic Debut | Standard | — |
| `achievement_first_daily_challenge` | Daily Challenger | Standard | — |
| `achievement_first_word_lookup` | Dictionary Diver | Standard | — |
| `achievement_first_puzzle_export` | Puzzle Publisher | Standard | — |
| `achievement_first_custom_ruleset` | House Rules | Standard | — |
| `achievement_first_theme_customized` | Personal Touch | Standard | — |
| `achievement_first_shifty_play` | Tectonic First | Standard | — |
| `achievement_first_growing_play` | Expanding Horizons | Standard | — |
| `achievement_first_ffa_play` | Fast & Free | Standard | — |
| `achievement_territory_victor` | Land Baron | Standard | — |
| `achievement_territory_cluster_12` | Empire Builder | Incremental | `12` |
| `achievement_draft_victor` | Draft Strategist | Standard | — |
| `achievement_bomb_defuser_3` | Bomb Squad | Incremental | `3` |
| `achievement_bomb_victor` | Blast Survivor | Standard | — |
| `achievement_coop_team_victory` | Dream Team | Standard | — |
| `achievement_coop_generous_gifter` | Generous Partner | Incremental | `3` |
| `achievement_koth_victor` | Crown Holder | Standard | — |
| `achievement_strategic_all_rounder` | Mode Connoisseur | Incremental | `5` |
| `achievement_gridlock_solver` | Grid Shifter | Standard | — |
| `achievement_gridlock_three_stars` | Gridlock Grandmaster | Standard | — |
| `achievement_bridge_connector` | Bridge Architect | Standard | — |
| `achievement_board_clear_perfect` | Spotless Sweep | Standard | — |
| `achievement_clear_bag_victory` | Empty Bag Mastery | Standard | — |
| `achievement_speed_blitz_150` | Lightning Lexicon | Incremental | `150` |
| `achievement_speed_blitz_250` | Supersonic Scribe | Incremental | `250` |
| `achievement_daily_puzzle_three_stars` | Perfect Play | Standard | — |
| `achievement_first_victory` | First Victory | Standard | — |
| `achievement_rising_champion` | Rising Champion | Incremental | `10` |
| `achievement_veteran_player` | Veteran Player | Incremental | `25` |
| `achievement_point_harvester` | Point Harvester | Incremental | `2500` |
| `achievement_score_titan` | Score Titan | Incremental | `10000` |
| `achievement_word_collector` | Word Collector | Incremental | `50` |
| `achievement_lexicon_legend` | Lexicon Legend | Incremental | `500` |
| `achievement_big_word_40` | Power Play | Incremental | `40` |
| `achievement_monster_word_80` | Wordsmith Wonder | Incremental | `80` |
| `achievement_first_bingo` | Full Rack! | Standard | — |
| `achievement_bingo_master` | Full-Rack Master | Incremental | `5` |
| `achievement_beat_hard_ai` | Bot Challenger | Incremental | `7` |
| `achievement_grandmaster_slayer` | Grandmaster Slayer | Incremental | `12` |
| `achievement_daily_challenges_7` | Daily Explorer | Incremental | `7` |
| `achievement_solitaire_250` | Solo Virtuoso | Incremental | `250` |
| `achievement_wrap_navigator` | Wrap Navigator | Incremental | `3` |
| `achievement_architect` | Ruleset Architect | Incremental | `3` |
| `achievement_polyglot` | Polyglot | Incremental | `3` |
| `achievement_four_way_thinker` | Four-Way Thinker | Standard | — |
| `achievement_mirror_master` | Mirror Master | Standard | — |
| `achievement_palindrome_wizard` | Palindrome Wizard | Standard | — |
| `achievement_hint_free_streak_5` | Pure Tactician | Incremental | `5` |
| `achievement_item_drop_hunter` | Drop Hunter | Incremental | `2` |
| `achievement_double_letter_play` | Seeing Double | Standard | — |
| `achievement_tile_stack_play` | Tile Stacker | Standard | — |
| `achievement_double_cross_play` | Double Cross | Incremental | `2` |
| `achievement_solid_word_18` | Sharp Play | Incremental | `18` |
| `achievement_rare_tile_strike` | Rare Strike | Standard | — |
| `achievement_five_letter_word` | Five Alive | Incremental | `5` |
| `achievement_edge_explorer` | Edge Explorer | Standard | — |
| `achievement_grid_2x2_builder` | 2×2 Word Square | Standard | — |
| `achievement_corner_conqueror` | Corner Conqueror | Standard | — |
| `achievement_target_celestial` | Celestial Words | Standard | — |
| `achievement_target_treasure` | Treasure Seeker | Standard | — |
| `achievement_six_letter_word` | Six-Letter Pro | Incremental | `6` |
| `achievement_target_zap` | Shock & Awe | Standard | — |
| `achievement_hot_word_30` | Hot Streak | Incremental | `30` |
| `achievement_palindrome_play` | Palindrome Artist | Standard | — |
| `achievement_target_echo` | Echo Chamber | Standard | — |
| `achievement_octo_wordsmith` | Octo-Wordsmith | Incremental | `8` |
| `achievement_grid_3x3_master` | 3×3 Grid Master | Standard | — |

### 4. Create the 5 Leaderboards
Go to **Play Games Services → Setup and management → Leaderboards → Create leaderboard** (all **Larger is better**, **Integer** format):

| Resource Key (`games-ids.xml`) | Suggested Display Name | Ordering |
| :--- | :--- | :--- |
| `leaderboard_elo_rating` | Competitive Elo Rating | Larger is better |
| `leaderboard_highest_word` | Highest Single-Word Score | Larger is better |
| `leaderboard_solitaire_high_score` | Solitaire High Score | Larger is better |
| `leaderboard_daily_high_score` | Daily Challenge High Score | Larger is better |
| `leaderboard_ai_ladder_cleared` | AI Ladder Levels Conquered (1–12) | Larger is better |

### 5. Paste Your IDs into `games-ids.xml`
1. In Play Console, click **Get resources** on the Achievements or Leaderboards page to copy the generated IDs (`CgkI...`) and numeric `game_services_project_id`.
2. Replace the placeholder values in [`app/src/main/res/values/games-ids.xml`](../app/src/main/res/values/games-ids.xml) keeping the exact resource names shown above.
3. Run `gradle :app:testDebugUnitTest :app:assembleRelease` to verify the resource mapping (`PlayGamesConfigTest`) and R8 release build.

### 6. Test & Publish Play Games Services
1. Under **Play Games Services → Setup and management → Testers**, add your Google account(s) (or link your Internal Testing release track).
2. Install the signed build on an Android device, open **Profile & Settings → Google Play Games**, and verify:
   - Sign-In succeeds and displays your Play Games gamer tag.
   - **Play Achievements** and **Leaderboards** open the native Play Games overlays.
   - **Cloud Save** followed by **Cloud Restore** succeeds cleanly.
3. When ready for production, click **Publish** inside **Play Games Services → Setup and management → Publishing** *before* rolling out your Play Store production release.
