# Google Play Games Services v2 — Play Console Setup Guide

Competitive Words ships with **Google Play Games Services (PGS) v2** fully integrated in code (`com.google.android.gms:play-services-games-v2:21.0.0`):

- **Silent & Manual Sign-In** ([`PlayGamesCoordinator`](../app/src/main/kotlin/com/competitivewords/app/playgames/PlayGamesCoordinator.kt)) — Respects offline play (`SUPPRESS_GAME_PROFILE_CREATION=true` in `AndroidManifest.xml`), keeps your local Ed25519 keypair as the primary P2P identity, and lets players sign in anytime from **Profile & Settings**.
- **18 Achievements Sync** — Unlocks standard achievements and updates idempotent partial step counts (`setSteps`) after every finished Match, plus a native Play Achievements button in **Achievements** and **Settings**.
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

### 3. Create the 18 Achievements
Go to **Play Games Services → Setup and management → Achievements → Create achievement** and create these 18 entries (matching [`AchievementEngine`](../core/src/main/kotlin/com/competitivewords/core/engine/AchievementEngine.kt)):

| Resource Key (`games-ids.xml`) | Suggested Display Name | Type | Total Steps |
| :--- | :--- | :--- | :---: |
| `achievement_first_victory` | First Victory | Standard | — |
| `achievement_rising_champion` | Rising Champion (10 Wins) | Incremental | `10` |
| `achievement_veteran_player` | Veteran Player (25 Matches) | Incremental | `25` |
| `achievement_point_harvester` | Point Harvester (2,500 Total Pts) | Incremental | `2500` |
| `achievement_score_titan` | Score Titan (10,000 Total Pts) | Incremental | `10000` |
| `achievement_word_collector` | Word Collector (50 Words) | Incremental | `50` |
| `achievement_lexicon_legend` | Lexicon Legend (500 Words) | Incremental | `500` |
| `achievement_big_word_40` | Power Word (40+ Pt Word) | Incremental | `40` |
| `achievement_monster_word_80` | Monster Word (80+ Pt Word) | Incremental | `80` |
| `achievement_first_bingo` | Full-Rack Bonus | Standard | — |
| `achievement_bingo_master` | Full-Rack Master (5 Full-Rack Bonuses) | Incremental | `5` |
| `achievement_beat_hard_ai` | AI Tactician (Beat Lv. 7+ AI) | Incremental | `7` |
| `achievement_grandmaster_slayer` | Grandmaster Slayer (Beat Lv. 12 AI) | Incremental | `12` |
| `achievement_daily_challenges_7` | Daily Explorer (7 Daily Challenges) | Incremental | `7` |
| `achievement_solitaire_250` | Solitaire Ace (250+ Pts) | Incremental | `250` |
| `achievement_wrap_navigator` | Wrap Navigator (3 Wrapped Matches) | Incremental | `3` |
| `achievement_architect` | Board Architect (3 Custom Rulesets) | Incremental | `3` |
| `achievement_polyglot` | Polyglot (3 Languages Played) | Incremental | `3` |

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
