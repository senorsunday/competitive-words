# Privacy Policy — Competitive Words

**Effective Date:** November 2026  
**App Package:** `com.competitivewords.app`

Competitive Words is built as an **offline-first, privacy-respecting word board game**. We do **not** run third-party advertising SDKs, behavioral analytics trackers, or central user account servers.

## 1. Data Stored Locally on Your Device
By default, all game data is stored solely on your Android device inside the app's private storage:
- Your chosen display name, avatar badge color, and locally generated Ed25519 cryptographic keypair (used to sign peer-to-peer turns).
- Saved custom Rulesets, Word Override Lists, Word Bank bookmarks, Match History, local Elo/stats, AI Ladder progress, Daily Challenge history, Quick Play defaults, achievements, and accessibility preferences.
- Any local lexicon files you choose to import.

You can export or delete this data at any time via **Settings → Backup & Restore** or by clearing app storage in Android settings.

## 2. Optional Peer-to-Peer Multiplayer & Local Wi-Fi Web Host
When you explicitly choose to play multiplayer:
- **Nearby Connections (Bluetooth / Wi-Fi Direct)** and **LAN Discovery (NSD/TCP)** exchange game turns directly between nearby devices on your local network or radio range.
- **Local Wi-Fi Web Host** runs an HTTP server directly on your device so guests on your Wi-Fi network can join from a web browser. No game traffic leaves your local Wi-Fi network.
- **Internet P2P (WebRTC Room Codes)** uses a minimal, stateless signaling relay (`signaling-server`) solely to exchange temporary WebRTC connection handshakes (SDP/ICE candidates) using ephemeral 6-character room codes. The signaling server stores no user accounts, keeps rooms briefly in RAM only until expired, and never inspects or logs game moves.

## 3. Optional Google Play Games Services
If you choose to sign in to **Google Play Games Services** (optional):
- Google Play Games handles your gamer tag, Play Games achievements, leaderboards, and optional Saved Games cloud backup snapshots according to Google's Privacy Policy.
- You can manage or revoke Play Games permissions at any time from your Android device's Google Play Games settings.

## 4. Children's Privacy
Competitive Words does not knowingly collect personal information from children. Offline solo, AI, and Pass-and-Play modes require zero network access or accounts.

## 5. Contact
For privacy questions or support requests, please open an issue on the project repository or contact the developer via the support email listed on the Google Play Store listing.
