# Google Play Store Listing & Compliance Copy (v1.0)

Ready-to-paste text for the Google Play Console Store Listing, Data Safety form, and Foreground Service Permission Declaration.

---

## 1. Store Listing Copy

### App Name (≤30 chars)
`Competitive Words`

### Short Description (≤80 chars)
`Custom-board crossword game: wrapped grids, 12-level AI, trustless P2P & Wi-Fi!`

### Full Description (≤4,000 chars)
```text
Competitive Words is a deeply customizable crossword board game built for casual word lovers and serious tournament players alike — with zero ads, zero mandatory accounts, and 100% offline solo play.

SIX WAYS TO PLAY
• Classic Match — Play solo against 12-level AI, Pass-and-Play with privacy handoff, or peer-to-peer multiplayer.
• Daily Challenge — Same seeded board, tiles, and AI opponent every day, with cumulative completion and high-score tracking (no FOMO streaks).
• Duplicate Mode — Zero-luck tournament variant where you and the AI play from the exact same rack on the exact same board to test pure skill and efficiency %.
• AI Ladder (Lv. 1–12) & Best-of-3 Series — Climb all 12 AI difficulty tiers and challenge any level to a Best-of-3 match.
• Solo Solitaire — Practice high-scoring rack openings against the full tile bag.
• Replay Same Tiles — Replay any finished match with the exact same tile draw order to test better lines and beat your own score!

UNMATCHED BOARD & RULESET CUSTOMIZATION
• Any grid from 4×4 up to 100×100 with smooth pinch-to-zoom, cursor-anchored zoom, and an auto-minimap.
• 4 Board Topologies: Flat, Horizontal Wrap (Cylinder), Vertical Wrap, and full Torus with ghosted edge strips and cyclic loop disambiguation.
• 4 Bonus Layout generators, custom tile counts/point values, Per-Turn Timers & Chess Clocks, and Instant / Double-Challenge / 5-Point Penalty rules.
• Curated 1-tap presets (Classic 15×15, Quick Blitz 9×9, Torus Wrap, Cylinder, Mega 25×25, Tournament, Bilingual EN+ES).
• Share custom rulesets via QR code or one-tap deep links.

MULTIPLAYER WITH ZERO ACCOUNTS
• Local Wi-Fi Web Host — Host directly from your phone and let friends on iOS, Android, or laptops scan a QR code and play in any browser with zero app install!
• Nearby Connections (offline Bluetooth / Wi-Fi Direct), LAN discovery, and Internet WebRTC with 6-character Room Codes.
• Trustless Mental Poker encryption ensures no player — not even the host — can peek at or rig undrawn tiles.

TRAIN, ANALYZE & PROGRESS
• 12-level AI with 4 playstyles (Balanced, Bold, Careful, Wordsmith), localized commentary, solo hints, and post-game Match Coach missed-play reviews.
• Competitive Elo analytics, 18 Achievements with partial progress bars, 6 unlockable Board Themes, Word Lookup & Rack Trainer, Personal Word Bank, Turn-by-Turn Replay, and spoiler-free emoji Share Cards.
• Optional Google Play Games Services integration for Achievements, Leaderboards, and Cloud Saves.
• Full UI & bundled lexicons across 14 languages (EN, ES, FR, DE, IT, PT, NL, PL, SV, EL, RU, UK, ZH, YUE) plus local custom dictionary import.
• Accessibility-first: High-Contrast WCAG palette, scalable text, colorblind-labeled bonus squares, keyboard navigation, and adaptive two-pane layouts for tablets & foldables.
```

### Release Notes (v1.0.0)
```text
Initial v1.0 launch of Competitive Words!
• 6 game modes: Classic, Solitaire, Daily Challenge, Duplicate Mode, AI Ladder (1–12), and Best-of-3 Series.
• Replay any finished game with the exact same tile draw order.
• 4×4–100×100 Flat, Cylinder, and Torus wrapped boards + curated preset gallery.
• Zero-install Local Wi-Fi Web Host, Nearby, LAN, and WebRTC P2P multiplayer.
• 14 languages, 16 bundled lexicons, Word Bank, Rack Trainer, Achievements, Themes, and Google Play Games Services.
```

---

## 2. Play Console Policy Declarations

### Foreground Service Declaration (`FOREGROUND_SERVICE_SPECIAL_USE`)
- **Service class:** `com.competitivewords.app.network.LocalWebHostService`
- **Core use case explanation:**
  > Competitive Words includes a user-initiated "Local Wi-Fi Web Host" multiplayer mode that runs an embedded HTTP/SSE server on the host device so nearby friends on phones or laptops can join a tabletop word game via web browser without installing an app. Because players take turns over 15–45 minutes and frequently dim or lock their screen between turns, a foreground service (`specialUse`) with an ongoing user-visible notification is required to keep the local HTTP game server socket alive without dropping connected players. The service only runs while the user explicitly enables Local Wi-Fi Hosting and can be stopped immediately from the lobby or notification.
- **Required video demo for Play Console review (15–30s screen recording):**
  1. Open Lobby → toggle **Local Wi-Fi Web Host** on.
  2. Show the persistent Android notification appearing in the status bar.
  3. Show the QR code / LAN URL and a second browser connecting and playing a turn.
  4. Stop hosting and show the foreground notification dismissing cleanly.

### Data Safety Form Summary
- **Does your app collect or share any required user data types?**
  - **Yes** (only if user opts into Google Play Games Services or Internet WebRTC multiplayer; core offline app collects nothing).
- **Data types:**
  - *Personal info → User IDs* (Optional, via Google Play Games Services when user signs in; used for App Functionality — Achievements, Leaderboards, Cloud Saves; not shared with third parties for advertising).
  - *App activity → Other actions* (Optional Play Games leaderboard scores / saved game snapshot JSON when user explicitly enables Play Games Cloud Save).
- **Security practices:**
  - Data encrypted in transit: **Yes** (HTTPS/WSS TLS for WebRTC signaling, DTLS/SRTP for WebRTC DataChannels, TLS for Google Play Games).
  - Users can request data deletion: **Yes** (local data cleared via Settings/Android storage; Play Games data managed/deleted via Google Play Games account settings).
