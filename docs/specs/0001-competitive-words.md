---
status: implemented
labels:
  - specification
---
# Competitive Words — Full Application Specification

## Problem Statement

Word board game players who love Scrabble-style crossword gameplay are constrained by rigid, proprietary mobile apps: boards are locked to 15×15 flat grids, bonus patterns never change, tile distributions are fixed to a single language, ad-heavy publishers lock play behind paywalls, and competitive players have no cryptographic guarantee that a host isn't peeking at the Tile Bag. Players who want deeply customizable boards (from rapid 4×4 wrapped puzzles to sprawling 100×100 epics), multi-language play, flexible local, browser-hosted, peer-to-peer, and cloud-room multiplayer, strategic solo modes, and verifiable fair play have no Android app that delivers all of these together.

## Solution

**Competitive Words** is a native Android application (Kotlin + Jetpack Compose, API 26+) built around a pure-Kotlin core engine that delivers Scrabble-style gameplay with extreme configurability, trustless multiplayer, multi-language Lexicon support, 12-level strategic AI Players, and zero-install Local Wi-Fi browser hosting:

- **Customizable Rulesets & Topologies**: Players configure, save, and share reusable **Rulesets** (via Base64 code, QR code, or `competitivewords://ruleset` deep link) covering `4×4` to `100×100` Boards with independent Horizontal/Vertical wrap topologies (**Flat**, **Horizontal Wrap**, **Vertical Wrap**, **Torus**), four **Bonus Layout** generators (**Scaled Classic**, **Repeating Geometric Patterns**, **4-Way Symmetric Random**, **Fully Random**), auto-scaled or custom **Tile Distributions** across one or multiple simultaneous languages, configurable **Rack** sizes (`3–12`), **Full-Rack Bonuses**, **Match Clocks** (Untimed, Per-Turn Timer, or Chess Clock), **Challenge Rules** (Instant Validation, Double Challenge, 5-Point Penalty Challenge, and Honor/Free-Play mode), and reusable **Word Override Lists** (Added/Banned Words) with a toggleable **Override Lock**.
- **6 Flexible Multiplayer & Local Play Modes** (2–4 Players):
  1. **Online Rooms (Firebase Cloud)**: Google Sign-In via Jetpack Credential Manager + Cloud Firestore real-time 2–4 player rooms with 6-character shareable room codes, active/open lobby browsing, zero-trust Firestore security rules, and `FirebasePeerTransport` message relay.
  2. **Local Wi-Fi Web Host**: Embedded HTTP/long-poll server (`LocalWebHostServer` + foreground `LocalWebHostService`) so nearby Android, iOS, or laptop guests scan a QR code and play directly in any browser with zero app install and live Board/Tile Theme sync.
  3. **Nearby Offline (Google Nearby Connections)**: Bluetooth + Wi-Fi Direct peer discovery and play with no Wi-Fi router or internet.
  4. **Same Wi-Fi LAN**: Android NSD (mDNS) discovery + length-prefixed direct TCP sockets without Play Services dependency.
  5. **Encrypted Internet P2P Relay & Direct Sockets**: Lightweight pure-Kotlin `RemoteRelayTransport` + `DirectPeerLink` + `PeerChannelCrypto` (ECDH P-256 + AES-256-GCM end-to-end encryption), supporting 6-character Room Codes via the stateless Go WebSocket relay server (chunked `"relay"` packets with legacy `"ice"` fallback) plus zero-server `CW2:` manual invites using RFC 5389 STUN, direct TCP, and reliable UDP hole-punching. (Replaced the heavyweight Chromium WebRTC native stack to shrink APK size dramatically.)
  6. **Pass-and-Play**: Local multi-player on one device with a full-screen privacy handoff between human turns.
- **Cryptographic Fairness & Identity**: A **Trustless Mental Poker** protocol jointly encrypts and shuffles the **Tile Bag** across peers so no device can inspect undrawn Tiles or opponent Racks. Every Turn is signed by each Player's local **Ed25519 Player Profile** and independently verified by all peers. Optional **Google Play Games Services v2** integration supports achievements/profile linking when configured.
- **12-Level AI, Solo & Tournament Modes**: Includes **12 AI difficulty levels** (`Lv. 1`–`Lv. 12`) with **4 playstyles** (**Balanced**, **Bold**, **Careful**, **Wordsmith**), persistent **AI Ladder** progression, **Best-of-3 Series**, localized live **AI Commentary**, **Solo Hint Assistant**, post-match **Match Coach**, **Solo Solitaire**, deterministic **Daily Challenge**, zero-luck **Duplicate Mode**, and **Replay Same Tiles**.
- **14 UI Languages & 16 Bundled Lexicon Packs**: Full 14-locale UI localization (`en`, `es`, `fr`, `de`, `it`, `pt`, `nl`, `pl`, `sv`, `el`, `ru`, `uk`, `zh`, `yue`), 16 bundled open-license Lexicon Packs (full public-domain ENABLE1 English + 11 European starter packs + dual-script Mandarin Pinyin/Hanzi and Cantonese Jyutping/Hanzi), on-demand remote Lexicon Pack downloads, and local `.txt`/`.lex`/`.dawg` imports verified across peers by SHA-256 checksum.

## User Stories

### Identity, Profiles & Accounts
1. As a Player, I want a local Player Profile with an editable display name, avatar badge, and automatic Ed25519 keypair, so that I can play offline and sign Turns immediately without creating an account.
2. As an Online Player, I want to sign in with my Google account via Jetpack Credential Manager so that I can create, join, and rejoin cloud multiplayer rooms securely across sessions.

### Boards, Rulesets & Scoring
3. As a Player, I want to start a classic 15×15 Match in one tap from built-in Featured Presets or customizable Quick Play defaults, so that I can jump straight into play.
4. As a Match Host, I want to configure Board width and height independently anywhere from `4×4` to `100×100`, with independent Horizontal Wrap and Vertical Wrap toggles (Flat, Horizontal Wrap, Vertical Wrap, Torus) and a parity-aware central Start Zone (`1×1`, `2×1`, `1×2`, or `2×2`).
5. As a Player on a wrapped Board, I want words to wrap seamlessly across connected edges up to the axis length without revisiting any square, and if a wrapped row or column fills completely, I want a cyclic disambiguation prompt whenever multiple rotations form valid words.
6. As a Match Host, I want four Bonus Layout generators—Scaled Classic, Repeating Geometric Patterns, 4-Way Symmetric Random, and Fully Random—with customizable multiplier densities (`2L`, `3L`, `2W`, `3W`) and live board preview.
7. As a Match Host, I want the Tile Bag to auto-scale proportionally to Board area (`~0.44 × W × H`, clamped `20–2,500` by default) while allowing manual Symbol counts, Point Values, Blank counts, Rack size (`3–12`), Full-Rack Bonus (`+50` default), minimum swap bag size, consecutive scoreless-turn limit, Match Clocks (Per-Turn Timer or Chess Clock), and Challenge Rules (Instant, Double Challenge, 5-Point Penalty, or Honor Free-Play).
8. As a Player, I want to save custom Rulesets locally and share or import them via compact Base64 code, QR code, or `competitivewords://ruleset` deep links.

### Lexicons & Multi-Language Support
9. As a Player, I want full UI localization across 14 languages and 16 bundled open-license Lexicon Packs (ENABLE1 English, 11 European languages, and dual-script Mandarin/Cantonese), plus on-demand downloads and local `.txt`/`.lex`/`.dawg` imports verified across peers by SHA-256 checksum.
10. As a Match Host, I want to combine multiple Lexicons simultaneously in one Match with automatic merged Tile Distributions, per-language diacritic normalization, optional digraph splitting (`CH`/`LL`/`RR`), and a Blank Tile symbol picker showing every active Symbol.
11. As a Match Host, I want reusable Word Override Lists (Added/Banned Words) with Override Lock enabled by default and optional mid-Match unanimous proposals when unlocked pre-Match.

### Solo Modes, Strategic AI & Training
12. As a Solo Player, I want 12 AI difficulty levels across 4 selectable playstyles (Balanced, Bold, Careful, Wordsmith), a persistent 12-level AI Ladder, Best-of-3 Series, live localized AI Commentary, an on-demand Solo Hint Assistant, and a post-match Match Coach identifying my biggest missed play.
13. As a Player, I want Solo Solitaire, a date-seeded Daily Challenge, zero-luck Duplicate Mode (matching scores on the exact same board and rack as the AI), Replay Same Tiles, and an in-app Word Lookup & Rack Drill Trainer.

### Multiplayer & Fair Play
14. As a Remote Player, I want to create or join 2–4 Player online rooms via Firebase Cloud Firestore using a 6-character Room Code or open lobby list, with real-time presence, turn sync, and zero-trust security rules.
15. As a Host with mixed Android/iOS/laptop friends on the same Wi-Fi, I want to launch a Local Wi-Fi Web Host with a scannable QR code so guests play in any browser with zero app installation and live theme synchronization.
16. As an Offline or Direct-P2P Player, I want Google Nearby Connections (Bluetooth/Wi-Fi Direct), LAN NSD + TCP sockets, and encrypted pure-Kotlin internet P2P (`RemoteRelayTransport` via stateless Go WebSocket relay or zero-server `CW2:` STUN/TCP/UDP invites) with ECDH P-256 + AES-256-GCM transport encryption.
17. As a Competitive Peer in a P2P Match, I want Trustless Mental Poker encryption/shuffling of the Tile Bag (including encrypted Tile Swaps and resignation key release), Ed25519 Turn signatures independently verified by every peer, and automatic Pause/Resume across disconnects.

### Board UX, Themes, Accessibility & Progression
18. As a Player, I want smooth pinch-to-zoom and pan, an auto-shown toggleable corner Minimap on boards larger than `20×20`, ghosted edge strips on wrapped boards, both drag-and-drop (with elevated drop-pin callout) and tap-to-place + hardware keyboard play, rack sorting (Shuffle, A–Z, Points, Vowels First), live word/score previews, a Played Tile Inspector, Unseen Tile Bag & Turn History, and animated score/Bingo popups with synthesized SFX.
19. As a Player, I want 6 Board Themes × 5 Tile Themes, Light/Dark/System themes, WCAG-verified High-Contrast mode, dynamic font scaling (`1.0×`–`1.8×`) with Easy-Read reflow, TalkBack semantics, adaptive phone/tablet/foldable layouts, and a Visual How-to-Play Guide.
20. As a Player, I want multi-slot in-progress Saved Games (with human multiplayer prioritized), Match History with frame-by-frame Replay, spoiler-free emoji Share Cards, Achievements with progress bars, competitive Stats & local Elo analytics, and single-file JSON Backup & Restore.

## Implementation Decisions

### Module Architecture
- **Pure-Kotlin Core Engine (`:core`)**: Owns domain models, Ruleset/Board/Bonus Layout generators, multi-language Tile Distribution registry and merging, compact DAWG/trie Lexicon engine & Word Overrides, Trustless Mental Poker cryptographic protocol, Ed25519 Turn signing/verification, Match state machine (including Challenge & Duplicate engines), 12-level / 4-style strategic AI Player engine + Match Coach + AI Commentary, Daily Challenge generator, Rack Practice engine, Achievements & Elo analytics, and abstract transport/storage interfaces. Zero Android SDK dependencies; compiles and tests directly on the JVM.
- **Android Application (`:app`, Kotlin + Jetpack Compose, API 26+)**: Implements Material 3 adaptive UI (phone portrait + tablet/foldable two-pane), custom 2D Canvas board renderer, Ruleset editor & QR/deep-link codec, 14-locale string system, bundled + downloadable + SAF-imported Lexicon Pack manager, synthesized PCM audio (`GameSoundEffects`), atomic local JSON persistence & backup/restore (`LocalStorageRepository`), and concrete multiplayer adapters:
  - **Firebase Cloud Multiplayer (`app/firebase/`)**: `FirebaseAuthManager` (Google Sign-In via Jetpack Credential Manager), `FirebaseRoomRepository` (Firestore real-time rooms, 6-char codes, active/open lobby streams), and `FirebasePeerTransport` (ordered peer message relay over Firestore subcollections), governed by `firestore.rules`.
  - **Local Wi-Fi Web Host (`LocalWebHostServer` + `LocalWebHostService`)**: Zero-dependency embedded HTTP/1.1 + long-poll server serving an interactive single-page web client (`assets/web/index.html`) with live theme sync and foreground-service persistence.
  - **Nearby Offline (`NearbyPeerTransport`)**: Google Nearby Connections adapter (Bluetooth + Wi-Fi Direct).
  - **Same Wi-Fi LAN (`LanPeerTransport`)**: Android NSD (mDNS) + length-prefixed TCP sockets.
  - **Pure-Kotlin Encrypted Internet P2P (`RemoteRelayTransport`, `DirectPeerLink`, `PeerChannelCrypto`)**: Zero-native-library encrypted peer transport using ECDH P-256 + AES-256-GCM over chunked WebSocket `"relay"` frames (with legacy `"ice"` fallback) via the Go signaling server, plus zero-server `CW2:` manual invites using RFC 5389 STUN, direct TCP, and reliable UDP hole-punching.
- **Stateless Go WebSocket Relay/Signaling Server (`signaling-server/`)**: Zero-dependency Go standard-library RFC 6455 WebSocket server managing ephemeral 6-character Room Codes (up to 4 peers per room, 60-minute idle TTL, 256 KB max frame size, `/healthz` endpoint, `"relay"` and legacy `"sdp"`/`"ice"` routing). Packaged with Dockerfile and CI race tests.
- **Lexicon Pack Pipeline & Scripts (`scripts/`)**: Python tooling to fetch/build compressed open-license `.lex` packs and static `manifest.json` SHA-256 indices.

### Core Protocol & Engine Contracts
- **Board Topology & Closed-Loop Validation**: Modular coordinate wrapping on enabled axes (`wrapHorizontal`, `wrapVertical`). Contiguous single-axis placement up to `axisLength`. Complete wrapped rows/columns evaluate all cyclic readings and prompt the user when multiple valid rotations exist.
- **Bonus Square & Full-Rack Scoring**: Letter and Word multipliers apply only on the Turn a Bonus Square is newly covered; multiple Word Multipliers stack multiplicatively; Full-Rack Bonus is added once per Turn after word multipliers when `placedCount == ruleset.rackSize`.
- **Trustless Mental Poker Tile Bag**: Commutative SRA scalar exponentiation over a prime-order group ensures sequential multi-peer deck encryption/shuffling, per-slot key handoff for private draws, re-encrypted sub-shuffles for Tile Swaps, and remaining key release on voluntary resignation.
- **Deterministic Peer Verification**: Canonical Ed25519-signed Turn records independently replayed and verified by every peer for word legality, geometry, scoring, and signature validity.
- **12-Level / 4-Style Strategic AI Player**: Cross-set/anchor trie generation adapted for wrapped topologies and sparse anchor discovery up to `100×100` within a bounded compute budget. Scales vocabulary breadth, rack-leave equity (`RackLeaveEvaluator`), bonus-square defense (`BoardDefense`), and playstyle weighting (Balanced, Bold, Careful, Wordsmith).
- **Zero-Trust Cloud Security (`firestore.rules`)**: Requires authenticated Google Sign-In (`request.auth != null`), enforces room membership checks, field validation, host-only lifecycle transitions, and per-user access scoping.

## Testing Decisions

### Automated Test Suites
1. **Core Engine & Protocol Suite (`gradle :core:test`)**: Pure-Kotlin JVM tests covering Board/MatchEngine rules, all 4 topologies & closed-loop wrap ambiguity, Bonus Layout generation, multi-language Tile Distribution merging & diacritics, DAWG/trie Lexicon & Word Overrides, Trustless Mental Poker secrecy/swap/resignation, Ed25519 Turn verification, 12-level AI latency & progression, Duplicate Mode, Daily Challenge, Rack Practice, Achievements, and Match Coach.
2. **Android App Unit & Robolectric Suite (`gradle :app:testDebugUnitTest`)**: Verifies `RemoteRelayTransportTest` (ECDH+AES-GCM crypto, chunking, WebSocket relay, direct TCP/UDP peer links), `LocalizationCompletenessTest` (100% key, placeholder, and apostrophe parity across all 14 locales), `WcagContrastTest` (high-contrast color ratios), `ActiveMatchSnapshotTest`, `BoardCoordinateMapperTest`, and persistence/serialization contracts.
3. **Firestore Security Rules Suite (`firestore.test.js`)**: Validates room creation, joining, message relay access control, and unauthenticated/unauthorized denial against the Firestore emulator.
4. **Go Relay Server Wire Suite (`go test -race ./...`)**: Verifies Room Code allocation, max-4-peer limits, `"relay"` + legacy `"sdp"`/`"ice"` forwarding, 256 KB framing limits, disconnect cleanup, TTL expiry, and race-free concurrency.

## Out of Scope

- Native iOS or standalone desktop apps (iOS/laptop guests are supported via the Local Wi-Fi Web Host browser client; pure-Kotlin `:core` remains portable).
- Bundling copyrighted proprietary Scrabble word lists (NASPA NWL, Collins CSW, French ODS) in the APK or redistributing user-imported files over P2P.
- Ad SDKs, pay-to-win powerups, or global public matchmaking ladders.
- Commercial managed TURN server fleets (eliminated along with Chromium WebRTC in favor of lightweight encrypted WebSocket relay + direct STUN/TCP/UDP sockets and Cloud Firestore rooms).

## Further Notes

- All domain terminology follows `GLOSSARY.md`.
- Architectural trade-offs are documented in `docs/adr/0001` through `docs/adr/0005`.
- Full feature inventory is maintained in `docs/FEATURES.md`.
