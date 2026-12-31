# Competitive Words — Feature Guide

Competitive Words is a native Android (Kotlin + Jetpack Compose) crossword board game built around **configurable rulesets**, **trustless peer-to-peer multiplayer**, **12-level strategic AI**, **14-language localization**, and **zero-install Local Wi-Fi browser play**.

---

## 1. Game Modes

### Classic Match (Human vs. AI, Pass-and-Play, or P2P)
- Supports **2–4 Players** in any mix of local humans, connected peers, and AI Players.
- **Pass-and-Play Privacy Handoff**: Automatically conceals the active Rack behind a full-screen handoff prompt between local human turns on a shared device.
- **One-Tap Rematch**: Start a fresh Match under the same Ruleset and seats immediately from the post-match summary dialog.
- **Staying Together After a Game**: Players on a live connection (home Wi-Fi, Nearby, USB or a room code) stay connected when a game ends. Any of them can start a rematch, or go **Back to Lobby** and pick another mode or other rules. The lobby shows who is still connected. Browser players on a phone's Local Web Host and in browser rooms go back to the lobby with the host. Same-room Free-for-All and Hard Mode rooms stay open for another game of the same kind.
- **Coming Back to a Browser Room**: A browser room with a room code survives a lost connection, a page reload and a relay restart. Guests get their seat back by themselves. The host's browser keeps the room and its match for up to an hour, and offers **Reopen** on Home if its tab was closed. Free-for-All, which has no turns to replay, returns to the lobby when the host reloads.

### Solo Solitaire
- Single-player high-score mode against the full Tile Bag with no opponent clock pressure — ideal for practicing high-scoring openings, board geometry, and full-rack plays.

### Daily Challenge
- Generates a deterministic daily Match (`DailyChallengeGenerator`) from the current ISO date (`YYYY-MM-DD`) so every player gets the exact same board, Ruleset, tile sequence, and AI opponent.
- Tracks **total completed days** and **daily high scores** locally (no FOMO login streaks).

### Duplicate Mode (Zero-Luck Tournament Variant)
- Inspired by tournament Duplicate crossword play (`DuplicateMatchEngine`, `DuplicateModeScreen`).
- Each round, you and the AI share the **exact same Board and exact same Rack**.
- After you lock in your play (or pass), the AI solves the same position; both scores are tallied to compute your cumulative **Efficiency %**, and the higher-scoring play advances onto the shared master board for the next round.

### AI Ladder (Levels 1–12) & Best-of-3 Series
- **AI Ladder**: Persistent progress tracker across all 12 AI difficulty tiers (`AiLadderProgress`), displayed as an interactive 12-level grid on the Home screen showing conquered tiers and a one-tap **Challenge Next Level** button.
- **Best-of-3 Series**: Launch a first-to-2-wins series against any AI tier (`BestOfSeriesState`), complete with a live in-match scoreboard banner and end-of-series victory/completion summary.

---

## 2. Board Geometry & Ruleset Customization

Every Match runs under an explicit, shareable **Ruleset** editable in `RulesetEditorScreen`:

- **Board Dimensions**: Any rectangular or square grid from **`4×4` up to `100×100`**, with automatic zoom/pan, cursor-anchored zooming, and a toggleable corner **Minimap** (auto-enabled on boards larger than `20×20`). In the browser, pinching, the **+** and **−** buttons or Ctrl and the mouse wheel zoom only the board.
- **4 Board Topologies**:
  - **Flat** — Standard bounded edges.
  - **Horizontal Wrap (Cylinder)** — Left and right edges connect seamlessly.
  - **Vertical Wrap (Cylinder)** — Top and bottom edges connect seamlessly.
  - **Torus** — Both horizontal and vertical edges wrap around.
  - Wrapped edges display **dashed emerald seam guides** and **faded ghost strips** showing tiles on the opposite side of the board.
  - **Cyclic Closed-Loop Disambiguation**: When a wrapped row or column fills completely around the board, players pick the intended valid word rotation from a disambiguation dialog.
- **4 Bonus Layout Generators**:
  - **Scaled Classic** — Traditional 15×15 crossword multiplier symmetry scaled to any board size.
  - **Repeating Geometric Pattern** — Periodic multiplier lattice for oversized boards.
  - **4-Way Symmetric Random** — Procedurally balanced 4-quadrant symmetry.
  - **Fully Random** — Unconstrained seeded scatter.
- **Customizable Tiles & Scoring**:
  - Edit per-Symbol tile counts and point values, Rack size, Full-Rack Bonus (default `+50`), and minimum bag size for Tile Swaps.
  - Automatic tile-bag scaling for larger boards and automatic distribution merging for multi-language Matches.
- **Match Clocks**:
  - **Untimed**, **Per-Turn Timer** (auto-pass on expiry), or **Chess Clock** (total time bank per Player with configurable overtime penalty or forfeit).
- **Challenge & Honor Rules**:
  - **Instant Validation** (immediate lexicon feedback), **Double Challenge** (bluffs allowed; opponent taps **Challenge**; failed challenge loses a turn), or **5-Point Penalty Challenge** (failed challenge deducts 5 points).
- **Word Overrides & Override Lock**:
  - Attach reusable **Word Override Lists** (explicitly Added Words or Banned Words) to any Ruleset.
  - With **Override Lock** disabled pre-match, players can propose mid-match additions or bans for subsequent turns.
- **One-Tap Ruleset Sharing & Deep Links**:
  - Share any custom Ruleset via **compact Base64 code**, **in-app QR code**, or a one-tap **`competitivewords://ruleset?data=...` deep link** that automatically imports and activates the Ruleset on the recipient's device.

---

## 3. Strategic AI Players, Hints & Coaching

- **12 Difficulty Levels (`Lv. 1` → `Lv. 12`)**: Scales search depth, vocabulary coverage, rack-leave sophistication, defensive awareness, and per-turn compute budget.
- **4 AI Playstyles**:
  - **Balanced** — Well-rounded scoring and rack management.
  - **Bold** — Aggressively chases high-multiplier plays and long words.
  - **Careful** — Avoids opening triple-word lanes for opponents (`BoardDefense`).
  - **Wordsmith** — Favors longer, richer vocabulary and clean rack leaves (`RackLeaveEvaluator`).
- **Localized Live AI Commentary**: Compact tap-to-dismiss commentary banner reacting to big plays, Full-Rack Bonuses, tight races, and openings in the active UI language.
- **Solo Hint Assistant**: Request a live best-move hint during solo Matches, preview the highlighted target squares on the board, and optionally apply it directly to your draft. A Match in which you take a hint is unrated and doesn't progress your Achievements.
- **Post-Game Match Coach**: After solo Human-vs-AI Matches, `MatchCoach` reviews your turns and highlights your biggest missed scoring opportunity (turn number, best word, and points left on the table).

---

## 4. Multiplayer & Zero-Install Local Wi-Fi Web Host

Competitive Words supports **6 multiplayer & sharing workflows** spanning cloud rooms, local browsers, offline proximity, and encrypted peer-to-peer sockets:

| Mode | Transport | Best For |
| :--- | :--- | :--- |
| **Online Rooms (Cloud)** | Google Sign-In (Credential Manager) + Cloud Firestore rooms with 6-char codes & active lobby browser | Playing online anywhere with friends or rejoining live rooms |
| **Local Wi-Fi Web Host** | Embedded HTTP/long-poll server (`LocalWebHostServer` + foreground service) | Mixed Android/iOS/laptop groups — guests scan a QR code and play in any browser with zero app install and live Board/Tile Theme sync |
| **Pass-and-Play** | Local device + privacy handoff | Sharing a phone or tablet on the couch |
| **Nearby Connections** | Bluetooth / Wi-Fi Direct (offline) | Nearby Android devices with no Wi-Fi router |
| **LAN Discovery** | Android NSD (mDNS) + direct TCP | Same local Wi-Fi network without Play Services |
| **Encrypted Internet P2P** | Pure-Kotlin `RemoteRelayTransport` + `DirectPeerLink` (ECDH P-256 + AES-256-GCM over stateless Go WebSocket relay or zero-server `CW2:` STUN/TCP/UDP invites) | Lightweight end-to-end encrypted P2P with 6-char Room Codes or zero-server invite codes |

- **Trustless Mental Poker Tile Bag**: In P2P Matches, tiles are encrypted with commutative SRA cryptography so no peer (not even the host) can inspect undrawn tiles or rig draws.
- **Cryptographic Turn Integrity**: Every Player Profile holds a local RFC 8032 Ed25519 keypair to sign Turns and verify peers across Matches.
- **Power, Audio, Security & Privacy Tradeoffs**: See [Multiplayer Options & Implications](MULTIPLAYER_IMPLICATIONS.md) (also viewable offline inside the app from the Lobby, Change Sync Method dialog, How to Play, and Settings) for full details on battery usage, human/pet audio audibility, historical Wi-Fi/Bluetooth/USB/NFC/SMS vulnerability considerations, and Elo impact across all 11 multiplayer and turn-transfer options.

---

## 5. Multi-Language UI & Lexicon System

- **14 Full UI Languages (672 localized strings × 14 locales, CI-verified)**:
  English (`en`), Spanish (`es`), French (`fr`), German (`de`), Italian (`it`), Portuguese (`pt`), Dutch (`nl`), Polish (`pl`), Swedish (`sv`), Greek (`el`), Russian (`ru`), Ukrainian (`uk`), Mandarin Chinese (`zh`), and Cantonese (`yue`).
- **The Same 14 Languages in the Browser**: The browser game follows the browser's language, and **App Language** in Display & Accessibility changes it at once. Each language is one file in `web/src/wasmJsMain/resources/i18n/`, and the tests name any page text without a translation. Dictionary and board words are separate from this setting.
- **16 Bundled Lexicon Packs** (`app/src/main/assets/lexicons/`):
  - Full public-domain **ENABLE1 English** lexicon (`en-open.lex`)
  - Full open-license lexicons, with familiarity ranks for the AI levels, for **German, Spanish, French, Italian, Portuguese, Dutch, Polish, Swedish, Greek, Russian, Ukrainian**
  - Dual-script packs for **Mandarin** (`zh-pinyin-starter.lex` + `zh-hanzi-starter.lex`) and **Cantonese** (`yue-jyutping-starter.lex` + `yue-hanzi-starter.lex`)
- **Multi-Language Matches & Custom Imports**:
  - Combine multiple languages in a single Match (with configurable Spanish/other digraph splitting `CH`/`LL`/`RR`).
  - Import custom `.lex` or newline-delimited `.txt` word lists locally via the **Lexicon Pack Manager**; SHA-256 checksums ensure all peers validate against identical word lists.

---

## 6. In-Match Ergonomics, Analysis & Sharing

- **Flexible Input**:
  - **Drag-and-drop** tiles from Rack onto the Board (with an unobstructed elevated drop-pin callout showing target coordinates and bonus square code) or rearrange tiles within the Rack.
  - **Tap-to-place** with directional cursor (Across / Down) and full **hardware keyboard support** (arrow keys, Space/Tab direction toggle, letter typing, Backspace/Escape recall, Enter submit).
- **Smart Rack Sorting**: Cycle your Rack between **Shuffle**, **A–Z**, **Points (High → Low)**, and **Vowels First** (Latin, Cyrillic, and Greek vowel-aware) directly from the board toolbar.
- **Played Tile Inspector**: Tap any committed tile on the Board to see who placed it, every word formed through it, and the exact letter-by-letter + multiplier math breakdown.
- **Fair Unseen Tile Bag & Turn History**: Inspect remaining unseen tile counts (bag + opponent racks combined, never leaking private racks) and the full chronological turn log.
- **Animated Feedback & Synthesized Audio**:
  - Floating `+score` / `FULL RACK! +score` board popups on every play.
  - Procedural PCM audio effects (`GameSoundEffects`) for tile clacks, score chimes, big-word chords, Full-Rack Bonus fanfares, badge unlock fanfares, and turn-ready dings (with independent toggle).
- **Turn-by-Turn Replay**: Revisit any finished Match in `FinishedMatchBoardScreen` with frame-by-frame scrubber controls, auto-play, and tile inspection.
- **Spoiler-Free Emoji Share Cards**: One-tap **Share Result** from both the End-of-Match Summary and Match Replay generates a compact 5×5 emoji density heat grid, ranked standings, and best word score without spoiling played words.

---

## 7. Progression, Training, Accessibility & Data Ownership

- **Achievements & Badges (`AchievementsScreen`)**: Unlockable badges across milestones (wins, high-scoring words, Full-Rack Bonuses, topologies, cumulative Daily Challenges, multi-language play, AI tiers) with **partial progress bars** for in-progress achievements. Matches in which the player took a hint don't count, and three stars on the Daily One-Move Puzzle count only on the first play, because the best play is shown after it.
- **Independent Board Themes & Tile Themes (`BoardTheme`, `TileTheme`)**: Mix and match 6 Board Themes (Classic Ivory, Emerald Felt, Walnut Study, Ocean Slate, High-Contrast Ink, Royal Slate) with 5 Tile Themes (Classic Ivory, Warm Wood, High-Contrast Pure, Slate Dark, Ocean Porcelain) — synchronized automatically to Local Wi-Fi Web Host clients.
- **Competitive Stats & Unofficial Elo Analytics (`StatsAnalyticsScreen`)**: Tracks local, self-reported Elo rating progression (excluding replayed matches, and matches against other people unless they were live over the cheat-proof tile bag), win/loss/draw rates, average score, highest word, per-opponent breakdown, and recent performance trends.
- **Word Lookup & Rack Trainer (`WordLookupAndPracticeScreen`)**:
  - Instant prefix-assisted dictionary lookup across installed lexicons.
  - Interactive **Rack Drill** where you practice spotting high-scoring words and Full-Rack Bonus plays from dealt racks, with top-word reveal.
- **First-Game Lesson (browser)**: A new player's first game against the computer shows four short tips, one at a time, above the board. **Skip** ends it for good, and so does playing on.
- **Visual How-to-Play Guide (`HowToPlayScreen`)**: Accessible from both the Home screen and the in-match TopAppBar, covering word formation, bonus multipliers, wrapped topologies, and challenge rules.
- **Single-File JSON Backup & Restore**: Export and restore your Player Profile, achievements, Daily Challenge history, Quick Play defaults, custom Rulesets, accessibility preferences, and full match history as a single portable JSON file (`LocalStorageRepository`).
- **Accessibility & Adaptive Layouts**:
  - Light, Dark, and System themes + **High-Contrast mode** (verified by `WcagContrastTest`).
  - Dynamic font scaling (`1.0×`–`1.6×`), colorblind-friendly labeled Bonus Squares (`2L`, `3L`, `2W`, `3W`), optional step-by-step hints, haptic feedback, TalkBack live regions, and adaptive **two-pane layouts** for tablets and foldables (`AdaptiveLayout`).
  - Android 13+ **Adaptive & Monochrome Themed Launcher Icons**.
