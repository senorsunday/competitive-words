# Competitive Words — Architecture & Design

This document explains the technical architecture, module boundaries, cryptographic protocols, AI design, UI state management, and quality verification of **Competitive Words**.

For foundational architectural choices, see the ADRs in [`docs/adr/`](./adr/), the domain vocabulary in [`GLOSSARY.md`](../GLOSSARY.md), and the original specification in [`docs/specs/0001-competitive-words.md`](./specs/0001-competitive-words.md).

---

## 1. High-Level System Architecture

The repository is organized into **three decoupled modules** so game rules, cryptography, AI, and P2P protocol logic remain fast, deterministic, and testable on a plain JVM without Android emulators:

```mermaid
flowchart TB
    subgraph Core[":core (Pure Kotlin, Zero External Runtime Deps)"]
        Model["model/\nDomainModels, Ruleset, Board, MatchState"]
        Board["board/\nBoardGeometry, BonusLayoutGenerator"]
        Lex["lexicon/\nTrie, CompositeLexicon, LanguageRegistry"]
        Engine["engine/\nMatchEngine, DuplicateMatchEngine,\nAchievementEngine, Analytics, Replay,\nRackSorter, ShareCard, Ladder/Series"]
        AI["ai/\nAiPlayerEngine, RackLeaveEvaluator,\nBoardDefense, MatchCoach, Commentary"]
        Crypto["crypto/\nEd25519 IdentityCrypto,\nSRA MentalPoker Tile Bag"]
        Proto["protocol/\nP2pMatchSession, PeerTransport"]
        Util["util/\nRulesetCodec, QrCodeEncoder"]
    end

    subgraph App[":app (Android API 26+, Jetpack Compose + Material 3)"]
        UI["ui/\nHome, Match, Duplicate, Lobby, RulesetEditor,\nStats, Achievements, Practice, Guide, Replay"]
        VM["AppViewModel + Coordinators\n(WebHostLifecycle, PracticeAndBackup)"]
        Data["data/\nLocalStorageRepository,\nLexiconPackRepository"]
        Net["network/\nNearby, LAN NSD/TCP, WebRTC,\nLocalWebHostServer + ForegroundService"]
    end

    subgraph Sig["signaling-server/ (Zero-Dep Go)"]
        GoWS["Stateless WebSocket Room Relay\n(6-char Room Codes, TTL & Capacity Limits)"]
    end

    UI --> VM
    VM --> Data
    VM --> Net
    VM --> Engine
    VM --> AI
    VM --> Proto
    Net --> Proto
    Net <-->|"SDP / ICE Offer-Answer"| GoWS
    Engine --> Model
    Engine --> Board
    Engine --> Lex
    AI --> Engine
    Proto --> Crypto
    Proto --> Engine
```

### Key Architectural Principles
1. **Pure-Kotlin `:core` Isolation**: `:core` has zero Android SDK imports and zero third-party runtime dependencies. Every rule, scoring edge case, cryptographic primitive, AI move search, and P2P state transition runs in milliseconds on any JVM (and offline via `scripts/run-core-tests-offline.sh`).
2. **Immutable Domain State**: `Board`, `MatchState`, `DuplicateSessionState`, `AiLadderProgress`, and `BestOfSeriesState` are immutable Kotlin `data class` snapshots. Every engine operation is a pure transformation `(State, Action) -> Result<NextState>`, making live move previews, undo/recall, replay scrubbing, and P2P verification trivial and bug-resistant.
3. **Deterministic Simulation**: Board bonus layouts, Daily Challenges, AI tie-breaking, and P2P shuffle seeds use explicit PRNG seeds so replays, tests, and cross-peer checks produce identical outcomes.
4. **Decoupled Transport Layer**: `P2pMatchSession` speaks only to the `PeerTransport` interface in `:core`, letting Nearby Connections, LAN TCP sockets, WebRTC DataChannels, and an in-memory test transport share one verified protocol implementation.

---

## 2. Core Game Engine & Board Topology Design

### Coordinate Wrapping & Topology (`BoardGeometry.kt`, `DomainModels.kt`)
`BoardTopology` encodes two orthogonal booleans (`wrapHorizontal`, `wrapVertical`), producing four modes: `FLAT`, `HORIZONTAL_WRAP`, `VERTICAL_WRAP`, and `TORUS`.

- `BoardTopology.normalize(x, y, width, height)` maps out-of-bounds coordinates via positive modulo when an axis wraps, or returns `null` when flat.
- `BoardGeometry.step(coord, axis, delta, board)` traverses wrapped boards cleanly while tracking visited coordinates to prevent infinite loops on full rows/columns.
- `StartZone` computes the geometric center (`1×1`, `2×1`, `1×2`, or `2×2`) for any odd or even `4×4..100×100` board.

### Move Validation & Closed-Loop Disambiguation (`MatchEngine.kt`)
`MatchEngine.previewPlay(...)` and `MatchEngine.applyTurn(...)` execute a strict validation pipeline:
1. Verify placements occupy empty squares, use tiles present on the active Rack, and align along a single row or column (accounting for wrap continuity).
2. Verify connectivity: opening turn covers at least one `StartZone` square; subsequent turns touch an existing tile orthogonally.
3. Extract the primary word and all orthogonal cross-words.
4. **Cyclic Closed-Loop Handling**: If a wrapped line is completely filled with tiles (`length == width` or `height`), there is no empty boundary square to mark word start. The engine tests all `N` cyclic rotations against the active `CompositeLexicon`:
   - `0` valid rotations → `MovePreviewResult.Invalid`.
   - `1` valid rotation → automatically accepted.
   - `>1` valid rotations → returns `MovePreviewResult.AmbiguousCyclicLoop` so the UI prompts the player to select the intended rotation, which is persisted in `TurnAction.PlayWords.loopRotations` for deterministic replay and P2P consensus.
5. Score all formed words applying `2L`/`3L` and `2W`/`3W` multipliers **only on newly placed squares** (blanks score `0`), plus `fullRackBonus` if all tiles on a full rack were placed.
6. Enforce `ChallengeRule`: in `INSTANT` mode, invalid words are rejected immediately; in `DOUBLE_CHALLENGE` or `FIVE_POINT_PENALTY` mode, unverified plays commit with a `PendingChallenge` window allowing the next player to challenge and roll back invalid plays (or incur the failed-challenge penalty).

### Bonus Layouts (`BonusLayoutGenerator.kt`)
Four deterministic generators produce `Map<Coord, BonusSquareType>`:
- `SCALED_CLASSIC`: projects classic 15×15 quadrant coordinates proportionally onto arbitrary `W×H` boards.
- `REPEATING_PATTERN`: tiles a periodic multiplier lattice for huge boards (`30×30`–`100×100`).
- `SYMMETRIC_RANDOM`: samples one quadrant with a seeded PRNG and mirrors it 4-way.
- `FULLY_RANDOM`: seeded scatter while preserving a clear `StartZone`.

---

## 3. Multi-Language Lexicons & Tile Distributions

### Grapheme-Aware Trie (`LexiconEngine.kt`, `LanguageRegistry.kt`)
- Each language defines its `TileDistribution`, diacritic normalization rules, and optional multi-character graphemes (such as Spanish `CH`, `LL`, `RR`).
- `CompositeLexicon` merges one or more `Lexicon` tries lazily (`val root: TrieNode`), applies `WordOverrideList` (`addedWords` / `bannedWords`), and respects `splitDigraphsInMixedLanguage` when multiple languages are active in a single Match.
- **Bundled Packs**: 16 `.lex` assets ship in `app/src/main/assets/lexicons/` (full public-domain ENABLE1 English plus 15 open-license packs built by `scripts/build-world-lexicons.py`, covering all 14 supported languages, including both phonetic Pinyin/Jyutping and Hanzi packs for Mandarin and Cantonese).
- **Integrity**: `LexiconPackRepository` computes SHA-256 digests on every bundled or user-imported `.lex` file so peers in a P2P Lobby confirm identical dictionaries before match start.

---

## 4. Strategic AI, Duplicate Mode & Coaching

### Move Generation & Evaluation (`core/ai/`)
`AiPlayerEngine` uses an anchor-based crossword solver over the `CompositeLexicon` trie:
1. Compute board anchor squares (empty cells adjacent to placed tiles, or `StartZone` on turn 1) and cross-checks (valid symbols for each anchor given perpendicular fragments).
2. Generate legal placements bounded by `AiDifficulty`'s per-turn compute budget and vocabulary tier (Levels `1..12`).
3. Score each candidate move with a composite heuristic weighted by `AiStyle` (`BALANCED`, `BOLD`, `CAREFUL`, `WORDSMITH`):
   $$\text{Value} = \text{RawScore} + w_{\text{leave}} \cdot \text{RackLeave} - w_{\text{defense}} \cdot \text{ExposedBonusRisk} + w_{\text{length}} \cdot \text{WordLength}$$
   - `RackLeaveEvaluator` scores remaining rack synergy (vowel/consonant balance, duplicate penalties, `S`/Blank retention, `Q`-without-`U` penalty).
   - `BoardDefense` penalizes plays that leave high-multiplier (`2W`/`3W`) lanes immediately accessible to the opponent.

### Reuse Across Features
- **Duplicate Mode (`DuplicateMatchEngine.kt`)**: Reuses `MatchEngine.previewPlay` and `AiPlayerEngine.chooseMove` on an identical `(board, sharedRack)` snapshot each round, advancing the master board with whichever side scored higher and tracking `efficiencyPercent = humanTotal / max(1, aiTotal)`.
- **Solo Hints & Post-Game Coaching (`MatchCoach.kt`)**: Runs the Level 12 solver over recorded `HumanTurnSnapshot` states on `Dispatchers.Default` to surface missed high-scoring plays without stalling the UI thread.
- **Rack Trainer (`RackPracticeEngine.kt`)**: Generates solvable practice racks against the active lexicon and ranks top words + Full-Rack Bonus plays.

---

## 5. Trustless P2P Protocol & Cryptography

To allow competitive multiplayer over untrusted networks **without a central trusted game server**, `:core` implements two pure-Kotlin cryptographic subsystems:

### 1. Local Cryptographic Identity (`IdentityCrypto.kt`, ADR-0005)
- Each device generates a persistent **RFC 8032 Ed25519** keypair stored locally.
- Every P2P turn message, ruleset commitment, and override proposal is signed by the sender's private key and verified against their public key by every peer.

### 2. Trustless Mental Poker Tile Bag (`MentalPoker.kt`, ADR-0003)
Drawing tiles without a trusted dealer uses commutative **SRA modular exponentiation** over a safe prime: $E_A(E_B(m)) = E_B(E_A(m))$.

```mermaid
sequenceDiagram
    participant P1 as Peer 1 (Host)
    participant P2 as Peer 2

    Note over P1,P2: Match Setup — Joint Shuffle & Encryption
    P1->>P1: Encrypt each tile ID with secret key K1 & shuffle deck
    P1->>P2: Send shuffled E_K1(deck)
    P2->>P2: Encrypt each entry with secret key K2 & re-shuffle
    P2->>P1: Send E_K2(E_K1(deck))

    Note over P1,P2: Peer 1 Draws Top Encrypted Card C
    P1->>P2: Request decryption share for card index i
    P2->>P1: Send partial decrypt D_K2(C) = E_K1(tileId)
    P1->>P1: Apply D_K1 -> reveals private tileId only to Peer 1

    Note over P1,P2: Peer 1 Plays Tile on Board
    P1->>P2: Broadcast signed PlayWords + tile proof
    P2->>P2: Verify Ed25519 signature, tile ownership & MatchEngine rules
```

### 3. Hybrid Transport & Signaling (`app/network/`, `signaling-server/`, ADR-0002)
- `NearbyConnectionsTransport`: Google Play Services Nearby Connections (`P2P_STAR`) for zero-infrastructure Bluetooth / Wi-Fi Direct play.
- `LanSocketTransport`: Android `NsdManager` (mDNS discovery) + framed TCP sockets on local Wi-Fi.
- `RemoteRelayTransport`: internet play through **6-character Room Codes** on `signaling-server/`. Encoded, end-to-end encrypted (P-256 ECDH + AES-256-GCM) `PeerMessage` traffic travels in `relay` envelopes through the server for the whole match, unless a direct link is active.
- `DirectPeerLink`: zero-server `CW2:` invites. A small STUN client finds public endpoints, then direct TCP races UDP hole punching. This is custom STUN/UDP/TCP, not WebRTC.
- **`signaling-server/`**: Minimal, zero-dependency Go WebSocket relay (`server.go`, `websocket.go`) holding ephemeral in-memory rooms with strict room capacity and TTL eviction. It forwards encrypted game traffic between room members for the duration of a match. The server is in the gameplay path, not a signaling-only service. Payloads are unreadable to the server only when each key exchange is signed by the peer's Ed25519 identity key: the relay supplies sender IDs, so a relay could answer with an unsigned key exchange under a non-Ed25519 peer ID, and the app accepts that from peers that have no identity key. Treat relay traffic with such a peer as readable by the relay operator. It ships with a multi-stage distroless `Dockerfile`, `fly.toml`, and race-tested CI (`go test -race`).
- **Cloud Game turn alerts** (`turnalert.go`, `app/firebase/TurnAlertSender.kt`, `CloudTurnPush.kt`, ADR-0006): after a turn is saved in Firestore, the app asks the same server to alert the next player through Firebase Cloud Messaging. `CloudTurnCheckWorker` stays as a 15-minute backup. Off until [set up](./TURN_ALERTS_SETUP.md).

---

## 6. Embedded Local Wi-Fi Web Host Architecture

To let mixed Android, iOS, and desktop players join a Match with zero app installation:
- **`LocalWebHostServer.kt`** runs an embedded HTTP + Server-Sent Events (SSE) server directly on the host Android device using standard `java.net.ServerSocket`.
- **`LocalWebHostService.kt`** wraps it in an Android foreground service with a persistent notification so the OS keeps sockets alive when the screen locks or switches apps.
- **`WebHostLifecycleCoordinator.kt`** manages starting/stopping the host cleanly from `AppViewModel`.
- **`app/src/main/assets/web/index.html`** serves a self-contained mobile-first web client that connects via SSE for real-time board updates, renders the board using the host's active `BoardTheme` palette, and submits plays/swaps/passes back to the host's `AppViewModel`.
- Guests join by scanning the in-app **QR code** (`QrCodeEncoder.kt` + `QrCodeView.kt`) or entering the LAN URL shown on the host screen.

---

## 7. Android App Architecture, UI & Persistence

### Unidirectional State & Coordinator Pattern
- **`AppViewModel.kt`** exposes a single immutable `StateFlow<AppUiState>` consumed by Compose screens via `MainActivity.kt` (`NavHost`).
- Focused responsibilities are factored out into coordinators and repositories:
  - [`WebHostLifecycleCoordinator`](../app/src/main/kotlin/com/competitivewords/app/ui/WebHostLifecycleCoordinator.kt) — Local Wi-Fi web host start/stop, LAN IP discovery, and session sync.
  - [`PracticeAndBackupCoordinator`](../app/src/main/kotlin/com/competitivewords/app/ui/PracticeAndBackupCoordinator.kt) — Word Lookup, Rack Drill solver, and JSON backup import/export.
  - [`LocalStorageRepository`](../app/src/main/kotlin/com/competitivewords/app/data/LocalStorageRepository.kt) — Atomic JSON persistence for profile/keypair, rulesets, multi-slot active match auto-save snapshots, match history, Elo analytics, AI Ladder progress, Daily Challenge history, Quick Play defaults, achievements, and accessibility preferences.
  - [`LexiconPackRepository`](../app/src/main/kotlin/com/competitivewords/app/data/LexiconPackRepository.kt) — Asset extraction, SHA-256 checksums, custom user imports, and `CompositeLexicon` assembly.

### Interactive Board Rendering & Input (`BoardCanvas.kt`, `BoardCoordinateMapper.kt`)
- The board is drawn on a hardware-accelerated Compose `Canvas` supporting arbitrary `4×4..100×100` sizes, pinch-to-zoom, pan clamping, cursor-anchored zooming, ghosted wrapped edge strips, last-turn highlights, hint highlights, and independent `BoardTheme` + `TileTheme` palettes.
- `BoardCoordinateMapper` isolates screen-to-grid math so coordinate transforms, pan clamping, and zoom anchoring are unit-tested directly (`BoardCoordinateMapperTest`).
- Drag-and-drop overlays lift the dragged tile into a root-level unobstructed drop-pin badge above the target square while preserving rack-reordering gestures and TalkBack accessibility actions.

### Adaptive Layout, Localization & Deep Links
- **`AdaptiveLayout.kt`**: Inspects window width classes to switch seamlessly between compact portrait phone layout and **two-pane tablet/foldable layouts** with hinge-safe gutters.
- **`AppLocalization.kt` + `res/values*/strings.xml`**: Supports live in-app language switching across all 14 locales without restarting Android, backed by **672 localized string keys** verified by `LocalizationCompletenessTest`.
- **Deep Links (`AndroidManifest.xml`, `MainActivity.kt`)**: `android:launchMode="singleTop"` + `<intent-filter>` for `competitivewords://ruleset?data=...` handles both cold starts (`onCreate`) and warm intents (`onNewIntent`), decoding via `RulesetCodec` and mapping language codes to installed lexicons.

---

## 8. Build, Release Hardening & Test Strategy

### Test Pyramid
- **`:core` Unit & Protocol Suite (53 tests across 13 test classes)**:
  - Board geometry, wrap-around & closed-loop scoring (`BoardAndBonusTest`, `MatchEngineTest`)
  - 14-language lexicons, digraphs & overrides (`LanguageAndLexiconTest`)
  - 12-level AI & playstyles (`AiPlayerTest`, `TileInspectionAndCommentaryTest`)
  - Ed25519 & Mental Poker (`MentalPokerAndIdentityTest`)
  - End-to-end multi-peer P2P sessions (`P2pMatchSessionEndToEndTest`)
  - Challenge rules, Daily Challenge, Analytics, Rack Practice, Achievements, Replay, RulesetCodec, QR, Bag Tracker, Share Cards, Duplicate Mode, AI Ladder & Best-of-3 (`ChallengeAndDailyTest`, `AnalyticsAndPracticeTest`, `AchievementEngineTest`, `ReplayAndRulesetCodecTest`, `QrCodeAndBagTrackerTest`, `ShareDuplicateLadderTest`)
- **`:app` Unit Tests (7 test classes)**:
  - `ActiveMatchSnapshotTest`, `BoardCoordinateMapperTest`, `LocalWebHostServerTest`, `BundledLexiconTest` (verifies all 16 bundled `.lex` files), `LocalizationCompletenessTest` (verifies 14-locale parity & format specifiers), `WcagContrastTest` (verifies light/dark/high-contrast ratios), and `AppSanityTest`.
- **`signaling-server/` Go Tests**:
  - `go test -race -v ./...` verifying room lifecycle, SDP/ICE relay, capacity caps, and TTL expiration under the Go race detector.

### R8 / ProGuard & Continuous Integration (`.github/workflows/android.yml`)
- `app/proguard-rules.pro` explicitly preserves `:core` domain models/enums, `BoardTheme` enums, WebRTC JNI classes (`org.webrtc.**`), and Google Nearby Connections while silencing optional OkHttp/Okio platform warnings.
- GitHub Actions runs the CI jobs in parallel on every push and pull request. A push to a branch that already has an open pull request is skipped by the `pr-dedupe` gate job, since the pull request run builds the same commit:
  1. **`build-and-test`**: `gradle :core:test` → `gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` (validating full R8 release minification) + Debug APK artifact upload.
  2. **`signaling-server-ci`**: `go test -race -v ./...` + static Linux binary build (`CGO_ENABLED=0 GOOS=linux go build`).
