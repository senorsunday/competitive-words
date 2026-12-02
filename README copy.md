# Competitive Words

A highly configurable Scrabble-style crossword board game for Android (Kotlin + Jetpack Compose, API 26+) featuring **trustless peer-to-peer multiplayer**, **zero-install Local Wi-Fi browser play**, flexible `4×4` to `100×100` wrapped boards, **14 UI languages & 16 bundled lexicons**, and **12-level strategic AI Players** with customizable playstyles.

## Documentation

- **[Features Guide](./docs/FEATURES.md)** — Complete tour of game modes (Classic, Solitaire, Daily Challenge, Duplicate Mode, AI Ladder 1–12, Best-of-3 Series), board topologies, AI coaching, multiplayer transports, Local Wi-Fi Web Host, analytics, achievements, themes, accessibility, and sharing.
- **[Architecture & Design](./docs/DESIGN.md)** — Module boundaries, core engine & wrapped topology geometry, grapheme-aware lexicons, AI solver heuristics, Ed25519 + SRA Mental Poker cryptography, Local Wi-Fi Web Host internals, Compose state/coordinator architecture, R8 hardening, and test strategy.
- **[Google Play Games Setup](./docs/PLAY_GAMES_SETUP.md)** — Play Console pre-publishing checklist for Play Games Services v2 (Sign-In, 18 Achievements, 5 Leaderboards, and Cloud Saves).
- **[Privacy Policy](./docs/PRIVACY_POLICY.md)** & **[Play Store Listing](./docs/PLAY_STORE_LISTING.md)** — Ready-to-publish Google Play Console privacy disclosures, Data Safety summary, and store copy.
- **[GLOSSARY.md](./GLOSSARY.md)** — Canonical domain vocabulary.
- **[docs/specs/0001-competitive-words.md](./docs/specs/0001-competitive-words.md)** — Initial specification & testing seams.
- **Architecture Decision Records (ADRs)**:
  - [ADR-0001](./docs/adr/0001-native-kotlin-jetpack-compose.md) — Native Kotlin + Jetpack Compose with pure-Kotlin `:core`
  - [ADR-0002](./docs/adr/0002-hybrid-p2p-transport-and-signaling.md) — Nearby Connections + LAN NSD/TCP + WebRTC + Go signaling server
  - [ADR-0003](./docs/adr/0003-trustless-mental-poker-tile-bag.md) — Trustless Mental Poker Tile Bag encryption
  - [ADR-0004](./docs/adr/0004-open-lexicon-packs-with-local-import.md) — Open-license Lexicon Packs & local official-list import
  - [ADR-0005](./docs/adr/0005-local-keypair-player-identity.md) — Local Ed25519 keypair Player Profiles

## Highlights

- **6 Ways to Play + Deterministic Same-Tile Replay**: Classic Match (vs. AI, Pass-and-Play, or P2P), Solo Solitaire, Daily Challenge (seeded daily board), Duplicate Mode (zero-luck shared rack with persistent stats, round-by-round comparison log & share cards), AI Ladder (`Lv. 1–12`), Best-of-3 Series, and **Replay Same Tiles** to replay any previous game with the exact same tile draw order.
- **Flexible Boards, Presets & Rulesets**: `4×4`–`100×100` boards, 7 one-tap Featured Game Presets (Classic, Quick Blitz 9×9, Torus 15×15, Cylinder 15×15, Mega 25×25, Tournament, Bilingual EN+ES), Flat / Horizontal Wrap / Vertical Wrap / Torus topologies with ghosted edges & cyclic loop disambiguation, 4 Bonus Layout generators, Challenge/Honor rules, Match Clocks, Word Overrides, and one-tap Ruleset sharing via QR code or `competitivewords://ruleset?data=...` deep links.
- **Zero-Account Multiplayer**: Pass-and-Play privacy handoff, Nearby Connections (Bluetooth/Wi-Fi Direct), LAN NSD/TCP, Internet WebRTC (6-char Room Codes), and an embedded **Local Wi-Fi Web Host** so any phone or laptop joins via browser + QR code with zero install.
- **14 Languages & 16 Bundled Lexicons**: Full 723-key UI localization across English, Spanish, French, German, Italian, Portuguese, Dutch, Polish, Swedish, Greek, Russian, Ukrainian, Mandarin Chinese, and Cantonese, with bundled ENABLE1 English + 15 starter packs (including Mandarin Pinyin/Hanzi and Cantonese Jyutping/Hanzi) plus local `.lex`/`.txt` import.
- **Training, Progression & Polish**: 4-tab adaptive navigation (`NavigationBar` on phones, `NavigationRail` on tablets/foldables), First-Time Skippable Onboarding, Word Lookup, Rack Trainer & Personal Word Bank, Elo & Competitive Analytics, 18 Achievements + Google Play Games Services v2, Smart Rack Sorting, Played Tile Inspector, Turn-by-Turn Replay, Spoiler-Free Emoji Share Cards, Visual How-to-Play Guide, single-file JSON Backup/Restore, and WCAG-tested High-Contrast & dynamic font scaling.

## Modules

- **`:core`** — Pure-Kotlin, zero-dependency game engine (`4×4..100×100` wrapped board geometry, 4 Bonus Layouts, multi-language Lexicon trie + Word Overrides, RFC 8032 Ed25519 signing, SRA Mental Poker Tile Bag, 12-level strategic AI + coaching + commentary, Duplicate Mode, Deterministic Bag Replay, Curated Ruleset Presets, Personal Word Bank, Daily Challenge, Analytics, Achievements, Rack Trainer, Rack Sorter, Share Card formatter, Ruleset/QR codecs, and `P2pMatchSession`).
- **`:app`** — Android 8.0+ (API 26+) Jetpack Compose + Material 3 client (hardware-accelerated Canvas board with minimap, drag-and-drop drop-pin & keyboard controls, adaptive two-pane + NavigationRail layout, Nearby/LAN/WebRTC transports, embedded `LocalWebHostServer` + foreground service, `LocalStorageRepository` + JSON backup/restore, `LexiconPackRepository`, Play Games Services v2, 14-locale strings, and Adaptive/Monochrome launcher icons).
- **`signaling-server/`** — Zero-dependency stateless Go WebSocket relay for 6-character WebRTC Room Codes, with multi-stage distroless `Dockerfile`, `fly.toml`, and race-tested CI.

## Building & Running Tests

### Pure-Kotlin Core Engine (57 unit & P2P protocol tests)
```bash
# With Gradle:
gradle :core:test

# Offline using local Kotlin compiler + JUnit 4:
./scripts/run-core-tests-offline.sh
```

### Android Unit Tests, Debug APK, Release R8 APK & Play Store AAB
```bash
gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:bundleRelease
```

### Go WebRTC Signaling Server
```bash
cd signaling-server
go test -race -v ./...
CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o signaling-server .
```
