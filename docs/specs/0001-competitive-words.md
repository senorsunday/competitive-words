---
status: ready-for-agent
labels:
  - ready-for-agent
---
# Competitive Words — Full Application Specification

## Problem Statement

Word board game players who love Scrabble-style crossword gameplay are constrained by rigid, proprietary mobile apps: boards are locked to 15×15 flat grids, bonus patterns never change, tile distributions are fixed to a single language, multiplayer depends on centralized publisher servers with ads and accounts, and competitive players have no cryptographic guarantee that a host or server isn't peeking at the Tile Bag. Players who want deeply customizable boards (from rapid 4×4 wrapped puzzles to sprawling 100×100 epics), multi-language play, offline and internet peer-to-peer multiplayer without central game servers, and fair competitive play have no Android app that delivers all of these together.

## Solution

**Competitive Words** is a native Android application (Kotlin + Jetpack Compose, API 26+) built around a pure-Kotlin core engine that delivers Scrabble-style gameplay with extreme configurability, trustless peer-to-peer multiplayer, multi-language Lexicon support, and 10-tier strategic AI Players:

- Players configure and save reusable **Rulesets** covering `4×4` to `100×100` Boards with independent Horizontal/Vertical wrap topologies (**Flat**, **Horizontal Wrap**, **Vertical Wrap**, **Torus**), four **Bonus Layout** generators (**Scaled Classic**, **Repeating Geometric Patterns**, **4-Way Symmetric Random**, **Fully Random**), auto-scaled or custom **Tile Distributions** across one or multiple simultaneous languages, configurable **Rack** sizes (`3–12`), **Full-Rack Bonuses**, **Match Clocks** (Per-Turn Timer or Chess Clock), and reusable **Word Override Lists** (Added/Banned Words) with a toggleable **Override Lock**.
- Players compete in 2–4 Player **Matches** locally (Pass-and-Play or solo vs. AI), offline in the same room (**Google Nearby Connections** or **LAN NSD/TCP**), or remotely over the internet (**WebRTC DataChannels** brokered by a CI-deployed stateless Go WebSocket signaling server with 6-character Room Codes, plus a zero-server QR/text handshake fallback).
- A **Trustless Mental Poker** protocol jointly encrypts and shuffles the **Tile Bag** across peers so no device can inspect undrawn Tiles or opponent Racks, while every Turn is signed by each Player's local **Ed25519 Player Profile** and independently verified by all peers.
- Players use a bundled open-license English **Lexicon**, download CI-built open-license **Lexicon Packs** for major languages on demand, or import local `.txt`/`.dawg` official word lists verified across peers strictly by SHA-256 checksum.

## User Stories

1. As a Player, I want to create a local Player Profile with an editable display name, avatar badge, and automatic Ed25519 keypair, so that I can play and sign Turns without creating an account or password.
2. As a Player, I want to start a classic 15×15 Match in one tap from a built-in Classic Ruleset, so that I can jump straight into familiar Scrabble-style play.
3. As a Match Host, I want to configure Board width and height independently anywhere from `4×4` to `100×100`, so that I can play compact square, rectangular, or massive epic Matches.
4. As a Match Host, I want to toggle Horizontal Wrap and Vertical Wrap independently, so that I can play on Flat, Horizontal Wrap, Vertical Wrap, or Torus Boards.
5. As a Player on an even-sized Board (such as `4×4` or `100×100`), I want a clear parity-aware central Start Zone (`1×1`, `2×1`, `1×2`, or `2×2`), so that the opening word anchor rule is unambiguous for any dimension.
6. As a Player on a wrapped Board, I want words to wrap seamlessly across connected edges up to the axis length without revisiting any square, so that edge topology changes strategy meaningfully.
7. As a Player who completely fills a wrapped row or column with Tiles, I want the game to validate cyclic left-to-right or top-to-bottom readings and prompt me to pick if multiple cyclic rotations are valid words, so that closed-loop plays remain valid and unambiguous.
8. As a Match Host, I want to choose from four Bonus Layout generators—Scaled Classic, Repeating Geometric Patterns (rings, grid, diagonals, checkerboard), 4-Way Symmetric Random, and Fully Random—so that every Match can have either balanced symmetry or unpredictable chaos.
9. As a Match Host, I want to customize Bonus Square multiplier densities and counts (`2L`, `3L`, `2W`, `3W`) and preview the generated Board before starting, so that I can tune scoring volatility.
10. As a Match Host, I want the Tile Bag to auto-scale proportionally to Board area (`~0.44 × W × H`, clamped `20–2,500` by default) while allowing manual overrides up to `10,000` tiles, so that tiny boards don't overflow and huge boards have enough Tiles to play.
11. As a Match Host, I want to customize individual Symbol counts, Point Values, and Blank counts in the Tile Distribution, so that I can invent custom game variants.
12. As a Match Host, I want to configure Rack size (`3–12`, defaulting to `7` or `max(W, H)` on boards smaller than 7) and Full-Rack Bonus points (default `+50`), so that hand size and bingo rewards fit the Board size.
13. As a Match Host, I want to configure the minimum Tile Bag size required for a Tile Swap (default `rackSize`, configurable down to `1`), so that endgame swapping rules match my group's preference.
14. As a Match Host, I want to configure an optional Match Clock as either a Per-Turn Timer (auto-passing on expiry) or a Chess Clock (per-player total clock with configurable overtime point penalty or time-loss forfeit), so that competitive Matches stay paced.
15. As a Match Host, I want to configure the consecutive scoreless-turns end-game threshold (default `2 × playerCount`), so that stalemates resolve cleanly.
16. As a Player, I want to save custom Rulesets locally and reuse them across future Matches, so that I never have to rebuild favorite configurations.
17. As a Lobby Guest, I want the Host's complete Ruleset (including deterministic Bonus Layout) to sync to my device automatically with a one-tap "Save Ruleset" option, so that I can review the rules before ready-up and keep them for later.
18. As a Player, I want an open-license English Lexicon bundled inside the app, so that I can play immediately offline after installation.
19. As a Player, I want to browse and download open-license Lexicon Packs for major languages (Spanish, French, German, Italian, Portuguese, Dutch, Polish, Russian, Greek, Swedish, etc.) hosted statically and cached offline, so that I can play in multiple languages without inflating the base APK.
20. As a Player who owns an official copyrighted tournament word list (such as NWL, CSW, or ODS), I want to import a local `.txt` or `.dawg` file into the app without it ever being redistributed, so that I can play with my own official Lexicon.
21. As a Match Host, I want to enable multiple Lexicons simultaneously in a single Match, so that bilingual or multilingual groups can play words from any active language.
22. As a Match Host enabling multiple languages, I want the app to automatically merge their Tile Distributions following each language's diacritic conventions (with multi-letter digraphs like `CH`/`LL`/`RR` split into single letters by default in mixed-language Matches, toggleable in the Ruleset), so that multi-language play works out of the box.
23. As a Player placing a Blank Tile in a single- or multi-language Match, I want a Symbol picker displaying every Symbol present in the Match's active Tile Bag, so that Blanks can represent any active letter cleanly.
24. As a Match Host, I want to attach reusable Word Override Lists containing Added Words and Banned Words to a Ruleset, so that my playgroup can enforce house rules and custom vocabulary.
25. As a Match Host, I want Override Lock enabled by default so Word Overrides freeze at Match start, with the option to disable Override Lock before the Match begins, so that casual groups can adjust vocabulary mid-game while competitive groups stay locked.
26. As a Player in a Match where Override Lock was disabled pre-Match, I want to propose adding or banning a word mid-Match requiring unanimous approval from all human Players (applied only to future Turns), so that rules change only by full consent without rewriting history.
27. As a Player, I want to play 2–4 Player Matches in local Pass-and-Play mode on one device with a privacy handoff screen between human Turns, so that friends can share a single phone.
28. As a Player, I want to add AI Players at any of 10 difficulty tiers (Tier 1 to Tier 10) to any seat in solo, Pass-and-Play, or P2P Matches, so that I can practice alone or fill open seats with friends.
29. As a Competitive Player facing a high-tier AI Player (Tiers 8–10), I want the AI to plan strategically for maximum score—balancing rack leave, bonus-square control, and multi-turn scoring opportunities—while honoring all active Lexicons and Word Overrides within a ~2-second thinking budget even on a 100×100 wrapped Board.
30. As a Player in the same room with no internet or Wi-Fi router, I want to create or join a Lobby over Google Nearby Connections (Bluetooth + Wi-Fi Direct), so that we can play completely offline anywhere.
31. As a Player on the same Wi-Fi network (including devices without Google Play Services), I want to discover and join a local Lobby over LAN NSD + TCP sockets, so that local multiplayer never depends exclusively on Play Services.
32. As a Player playing remotely over the internet, I want to connect to friends via WebRTC DataChannels using a 1-step 6-character Room Code brokered by the default CI-deployed Go signaling server, so that remote P2P setup takes seconds.
33. As a Player whose signaling server is offline or who wants zero external infrastructure, I want a built-in zero-server WebRTC handshake via QR code or copyable invite/answer text (plus configurable signaling and STUN/TURN URLs), so that internet P2P remains self-sufficient forever.
34. As a Lobby Peer, I want the app to verify identical SHA-256 Lexicon Pack checksums across all peers before the Match starts, so that word validation can never desynchronize between devices.
35. As a Competitive Player in a P2P Match, I want the Tile Bag to be jointly encrypted and shuffled across all peers via Trustless Mental Poker, so that not even the Lobby creator can peek at undrawn Tiles or my Rack.
36. As a Player performing a Tile Swap in a P2P Match, I want my returned Tiles to be re-encrypted and jointly re-shuffled into the remaining undrawn Tile Bag before replacement draws, so that swapped Tiles remain hidden from everyone.
37. As a Player in a P2P Match, I want every Turn to be signed with the acting Player's Ed25519 key and independently validated by every peer for word legality, placement rules, and score calculation, so that cheating or state corruption is immediately detected.
38. As a Player in a P2P Match when any peer disconnects, I want the Match to automatically pause and persist locally until that peer reconnects, so that temporary signal drops never ruin a Match.
39. As a Player in a 3–4 Player P2P Match who needs to leave early, I want voluntary resignation to publish my remaining per-slot Tile Bag decryption keys, so that the remaining Players can finish the Match without me.
40. As a Peer in a P2P Lobby with an AI Player seat, I want the Lobby to transparently display which device is running the AI seat, so that all participants understand the trust boundary.
41. As a Player navigating a large Board (up to `100×100`), I want smooth pinch-to-zoom and pan on a custom Canvas, an auto-shown toggleable corner Minimap on boards larger than `20×20`, and one-tap jump buttons to the Last Play and Start Zone, so that giant boards feel effortless on a phone screen.
42. As a Player on a Horizontal Wrap, Vertical Wrap, or Torus Board, I want faint ghosted edge strips repeating 1–2 wrapped rows/columns outside a subtle seam line, so that I can visually read and plan wrap-around words directly on the Board.
43. As a Player taking a Turn, I want both tap-to-place (tap square to set directional cursor, then tap Rack tiles sequentially) and drag-and-drop placement, with live word-validity feedback and live score preview before submitting, so that placing words is fast and error-free.
44. As a Player, I want Material 3 Light and Dark themes with colorblind-friendly high-contrast labeled Bonus Squares (`2L`, `3L`, `2W`, `3W`), so that the Board is always legible.
45. As a Player, I want to pause and resume multiple concurrent Matches, browse completed Match History with move-by-move replay, and view local competitive stats (wins, losses, highest-scoring word, average score, head-to-head records keyed by peer public key), so that I can track my competitive progress over time.

## Implementation Decisions

### Module Architecture
- **Pure-Kotlin Core Engine Module**: Owns all domain models, Ruleset/Board/Bonus Layout generation, multi-language Tile Distribution registry and merging, compact DAWG/trie Lexicon validation and Word Overrides, Trustless Mental Poker cryptographic protocol, Ed25519 Turn signing and verification, Match state machine and scoring, 10-tier strategic AI Player engine, Lobby/sync protocol messages, and abstract transport and storage interfaces. Zero Android SDK dependencies so the entire engine compiles and tests on the JVM.
- **Android Application Module (Kotlin + Jetpack Compose, API 26+)**: Implements Material 3 UI (Light/Dark), custom high-performance 2D Canvas board renderer (zoom/pan, minimap, ghosted wrapped edge strips, dual tap + drag-and-drop), Ruleset editor, Lobby & connection UX, Lexicon Pack manager (bundled asset + HTTP download + Android SAF file import), local atomic persistence, and concrete P2P transport adapters:
  - Google Nearby Connections adapter for offline proximity play.
  - Android NSD + length-prefixed TCP socket adapter for same-Wi-Fi play without Play Services.
  - WebRTC DataChannel adapter with both WebSocket signaling client (6-character Room Codes) and zero-server SDP offer/answer QR & text codec, plus configurable signaling/STUN/TURN URLs.
- **Stateless Go WebSocket Signaling Server**: Single-binary Go relay using standard library networking and RFC 6455 WebSockets with zero external dependencies, managing ephemeral 6-character Room Codes (up to 4 peers per room, 10-minute idle TTL, strict message size caps, `/healthz` endpoint). Packaged with a multi-stage Dockerfile and GitHub Actions CI (unit/race tests, GHCR image publishing, and container deploy workflow).
- **Lexicon Pack Pipeline & CI**: GitHub Actions workflows build Android unit tests and debug APK, test and package the Go signaling server, and build compressed open-license Lexicon Packs with a static `manifest.json` containing SHA-256 checksums for GitHub Releases/Pages.

### Core Protocol & Engine Contracts
- **Board Topology & Closed-Loop Validation**: Coordinates wrap via modular arithmetic on enabled axes (`wrapHorizontal`, `wrapVertical`). Every placed word must form a single contiguous line on its axis, covering at most `axisLength` squares (never revisiting a square). When a Turn completely fills a wrapped row or column (leaving zero empty squares), the engine evaluates all cyclic readings along the play direction and accepts the play if at least one rotation is valid; if multiple rotations are valid, the UI prompts the Player to select the intended reading (defaulting deterministically for AI).
- **Bonus Square Scoring**: Letter and Word multipliers apply only on the Turn a Bonus Square is first covered by a newly placed Tile. Multiple Word Multipliers crossed by the same word multiply together. Full-Rack Bonus is added once per Turn after word multipliers when a Player empties a full Rack (`placedCount == ruleset.rackSize`).
- **Trustless Mental Poker Tile Bag**: Uses commutative scalar/exponentiation encryption over a prime-order cryptographic group so every peer independently shuffles and encrypts all Tile slots in sequence, then replaces its deck-level key with per-slot keys. Drawing a Tile requires all other active peers to release their per-slot decryption key for that slot only, allowing only the drawing Player to recover the plaintext Tile identity. Tile Swaps return Tiles into a fresh re-encrypted sub-shuffle merged with remaining undrawn slots. Voluntary resignation publishes the resigning peer's remaining undrawn per-slot keys so 3–4 Player Matches continue without interruption.
- **Deterministic Peer Verification**: Every Turn record includes Turn index, acting Player public key, placed Tile coordinates/symbols (and Blank assignments) or action type, claimed words, claimed score delta, and an Ed25519 signature over the canonical serialized Turn. Every peer replays the Turn against its local Match Engine and rejects any invalid word, rule violation, score discrepancy, or bad signature.
- **10-Tier Strategic AI Player**: Uses cross-set/anchor generation over the compact Lexicon trie, adapted for wrapped edges and sparse anchor discovery so `100×100` boards only evaluate squares adjacent to existing Tiles (or the Start Zone on Turn 1). Strictly bounded by a wall-clock compute budget (~2,000ms). Tiers 1–3 restrict vocabulary to higher-frequency words and pick lower-percentile valid plays; Tiers 4–7 expand vocabulary, prioritize higher scores, and add rack-leave equity (vowel/consonant balance, duplicate penalty, blank/`S` retention); Tiers 8–10 use the full active Lexicons + Word Overrides, evaluate bonus-square defense (avoiding opening easy `3W`/`2W` hooks for opponents), and run budgeted strategic lookahead / candidate re-ranking to maximize net expected score differential.
- **Lexicon Normalization & Multi-Language Rules**: Each language definition specifies uppercase normalization, diacritic stripping vs. retention rules (e.g., Spanish retains `Ñ` and strips acute accents on vowels; German retains `Ä`/`Ö`/`Ü`; French strips vowel accents), optional digraph tokenization (`CH`/`LL`/`RR` split into single letters by default when combined with other languages), and canonical Scrabble-convention Tile Distribution. Multi-language Matches merge active Tile Distributions by unioning symbols and scaling counts proportionally to the configured Tile Bag target size.

## Testing Decisions

### Primary Testing Seams
To minimize brittle unit-test coupling while verifying real end-to-end behavior, tests target **three high-level seams**:

1. **Core Match & Protocol Seam (Primary Seam — Pure Kotlin JVM)**: Drives 2–4 simulated peers connected through an in-memory `PeerTransport` harness, exercising the entire stack from Lobby creation, Ruleset sync, Lexicon checksum matching, Trustless Mental Poker shuffle/draw/swap/resignation, Ed25519 Turn signing/verification, Board topology & cyclic wrap scoring, mid-Match Word Override voting, 10-tier AI turns, Match Clock expiry, and Pause/Resume serialization—all through public commands and state observations.
2. **Engine Property & Boundary Seam (Pure Kotlin JVM)**: Directly exercises `Board`/`MatchEngine`, `BonusLayoutGenerator`, `TileDistributionMerger`, `LexiconEngine`, and `AiPlayerEngine` across boundary configurations (`4×4`, `15×15`, `100×100`, rectangular, all 4 topologies, closed-loop wrap ambiguity, multi-language diacritics/digraphs, 2,500-tile Mental Poker performance, and AI <2s latency + Tier 1 vs. Tier 10 score progression).
3. **Signaling Server Wire Seam (Go `net/http/httptest` + Real WebSocket Clients)**: Spins up the real Go signaling server in-process and connects multiple concurrent WebSocket clients to verify Room Code creation, join limits (max 4 peers), SDP/ICE message routing, peer disconnect cleanup, room TTL expiration, malformed-frame rejection, and race-free concurrency under `go test -race`.

### What Makes a Good Test
- Tests assert **external behavior and invariants** (valid vs. rejected plays, exact scores, cryptographic secrecy that non-drawing peers cannot decrypt another player's drawn tile, peer tamper rejection, AI latency bounds and legal-move invariants, wire-level signaling relay correctness) rather than private helper internals.
- Because this is a greenfield repository, there is no prior test art; all test suites establish clean deterministic fixtures (seeded RNGs, in-memory transports, embedded miniature + real lexicons) so tests never flake.

## Out of Scope

- iOS or web client UI (Android-only UI in v1; pure-Kotlin core engine remains portable for future platforms).
- Bundling copyrighted proprietary Scrabble word lists (NASPA NWL, Collins CSW, French ODS) inside the APK or redistributing user-imported files over P2P.
- Central game servers, cloud user accounts, global leaderboards, or matchmaking ladders.
- Asynchronous offline turn-passing (e.g., email/push-notification turns over days while devices are offline); v1 is live P2P sessions with local pause/resume when peers reconnect.
- Hosting a commercial TURN relay fleet (public STUN is configured by default, and users may supply custom TURN credentials in settings).

## Further Notes

- All terminology follows `GLOSSARY.md` (`Match`, `Ruleset`, `Board Topology`, `Start Zone`, `Bonus Layout`, `Tile Distribution`, `Symbol`, `Blank`, `Lexicon Pack`, `Word Override List`, `Override Lock`, `Player Profile`, `Lobby`, `Turn`, `Tile Swap`, `Full-Rack Bonus`, `Match Clock`, `AI Player`).
- Architectural trade-offs are documented in `docs/adr/0001` through `docs/adr/0005`.
- Because this sandboxed build environment has no external Maven network access and write access to `senorsunday/competitive-words` is not yet granted to the VM's GitHub token, the pure-Kotlin core engine + full JVM test suite and Go signaling server + race tests will be compiled and verified locally, while the Android Gradle `:app` assembly and Docker publish are wired into GitHub Actions CI and left committed on `main` ready to push.
