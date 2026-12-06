# Privacy Policy — Competitive Words

**Effective Date:** December 2026  
**Developer:** `[DEVELOPER_NAME]`  
**App Package:** `com.competitivewords.app`  
**Contact Email:** `[PRIVACY_CONTACT_EMAIL]`  
**Source Repository:** https://github.com/senorsunday/competitive-words  
**Account & Data Deletion Page:** `https://senorsunday.github.io/competitive-words/account-deletion.html` *(update URL after publishing)*

Competitive Words is a free, offline-first crossword board game. We have **no intent to sell, rent, or monetize user data**. The app contains **no advertisements, no in-app purchases, no third-party advertising trackers, and no behavioral analytics**. Every cloud and network feature is strictly optional and used solely for **App Functionality**.

---

## 1. Data Stored Locally on Your Device

Core gameplay (Solo vs. AI, Daily Challenge, Duplicate Mode, AI Ladder, Solitaire, Pass-and-Play, and Custom Rulesets) works **100% offline** with zero account required. Data stored locally in your device's private app storage includes:
- Your local display name, avatar badge color, and locally generated cryptographic peer ID.
- Saved matches, replay history, custom rulesets, personal Word Bank entries, local Elo/win statistics, achievements, themes, and downloaded/imported lexicons.

### Optional Android Auto Backup
The app permits standard Android OS Auto Backup (`android:allowBackup="true"`). If Android Backup is enabled in your device's system settings, Android may back up local app storage to your personal Google Drive under Google's Privacy Policy. You can disable Android Backup anytime in Android Settings.

---

## 2. Optional Cloud Sign-In & Online Features

If you **never sign in** and play offline, no personal account data leaves your device. If you **opt in** to cloud features, the following minimum data is processed strictly to provide those features:

### A. Optional Google Sign-In & Cloud Multiplayer / Cloud Backup (Firebase Auth & Cloud Firestore)
When you explicitly choose to sign in with Google via Firebase Authentication:
- **Account Profile (`users/{uid}`):** Stores your Firebase User ID (`uid`), chosen display name, peer ID, avatar color, and account timestamps so friends can identify you in cloud rooms.
- **Optional Cloud Backup (`users/{uid}/backups/profile_backup`):** If you trigger Cloud Backup, stores a JSON backup of your stats, custom rulesets, and match counts tied to your `uid`.
- **Optional Cloud Rooms (`rooms/{roomId}`, `snapshots/latest`, `messages`):** When you host or join a Firestore-synced multiplayer room, stores the room code, host/member UIDs and display names, active turn state, match snapshot, scores summary, and in-room reactions/messages while the room is active.
- **Purpose:** Strictly **App Functionality** (multiplayer room sync and optional cross-device backup). Data is **never** sold, shared with advertisers, or used for profiling. Processed by Google Firebase under Google's Privacy Policy and encrypted in transit via TLS.

### B. Optional Google Play Games Services
When enabled and when you choose to sign in to Google Play Games:
- Your Play Games player ID, achievements progress, leaderboard scores, and Play Games cloud save data are processed by Google LLC under the Google Play Games Services Terms & Privacy Policy.

### C. Optional Internet P2P Relay (Fly.io — No Account Required)
- Connects by default to our stateless, open-source Go WebSocket signaling relay hosted on **Fly.io** (`wss://competitive-words-signaling.fly.dev/ws`), or any self-hosted server URL you enter in Settings.
- Rooms exist **in RAM only** and expire automatically after 60 minutes of inactivity. The relay has no database and does not log IP addresses, room codes, or moves. Your IP address is checked transiently in RAM only for rate limiting.

### D. Optional Word Definitions (Wiktionary REST API)
- Triggered **only** when you explicitly tap **Word Lookup** for a word.
- Sends an HTTPS request to Wikimedia's public REST API (`https://<lang>.wiktionary.org/api/rest_v1/page/definition/<word>`) containing only the word and language code. No user ID or account token is sent. Subject to the Wikimedia Foundation Privacy Policy (definitions licensed under CC BY-SA 4.0).

### E. Optional On-Demand Lexicon Downloads (GitHub Pages)
- Triggered **only** when you choose to download extra language dictionary packs from `https://senorsunday.github.io/competitive-words/lexicons/manifest.json`. Subject to GitHub's Privacy Statement for static file requests.

### F. Local, Proximity & Offline Multiplayer
- **Local Wi-Fi Web Host:** Runs a temporary HTTP server on your phone so nearby players on Android, iOS, or laptops on the same Wi-Fi can join in a browser. Traffic never leaves your local Wi-Fi.
- **Same Wi-Fi (LAN) & Offline Nearby (Bluetooth / Wi-Fi Direct):** Peer-to-peer local discovery using Android NSD/TCP or **Google Play Services Nearby** (under Google's Privacy Policy).
- **Direct USB Cable, QR Codes, NFC Tap, Acoustic UHF/Narrowband Modem & Share Sheet:** Exchange invites or turn data directly between devices with zero cloud storage. Acoustic modem audio is processed strictly in RAM and never recorded, saved, or uploaded. Messaging share uses Android's standard share sheet; the app never reads your SMS inbox or contacts.

---

## 3. Device Permissions & Why They Are Requested

Every sensitive permission is optional and requested only when you use the corresponding feature:

| Permission | When Requested | Purpose |
| :--- | :--- | :--- |
| **Nearby Wi-Fi / Bluetooth** (`NEARBY_WIFI_DEVICES`, `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`) | When using LAN or Offline Nearby multiplayer | Discover and connect to nearby peers over local Wi-Fi or Bluetooth (`neverForLocation` on Android 12+). |
| **Precise Location** (`ACCESS_FINE_LOCATION`, Android ≤ 12 only) | Only on Android 12 and below for LAN/Nearby peer discovery | Required by older Android versions for Bluetooth/Wi-Fi Direct discovery. GPS coordinates are **never** read, stored, or transmitted. |
| **Camera** (`CAMERA`) | Only when opening the in-app QR scanner | Decode join invite, ruleset, or turn-sync QR codes locally in memory; frames are never saved or uploaded. |
| **Microphone** (`RECORD_AUDIO`) | Only when listening with the UHF / Narrowband acoustic modem | Demodulate acoustic FSK turn/invite tones in memory; audio is never recorded, saved, or uploaded. |
| **Notifications** (`POST_NOTIFICATIONS`, Android 13+) | Only when starting Local Wi-Fi Web Host | Show the ongoing foreground service notification (with a Stop action) required by Android while browser hosting is active. |
| **NFC** (`NFC`) & **USB Accessory** | Only when tapping NFC or connecting a peer USB cable | Exchange invite or turn payloads directly with a tapped or cabled device. |

---

## 4. Children's Privacy

Competitive Words is intended for a general audience aged **13 and older** and is **not directed to children under 13** (or the applicable age of digital consent in your jurisdiction). We do not knowingly collect personal information from children under 13. If you believe a child under 13 has created a cloud account in the app, please contact us at `[PRIVACY_CONTACT_EMAIL]` and we will promptly delete the account and associated cloud records.

---

## 5. Data Retention & Account Deletion

- **On-device data:** Delete anytime via **Android Settings → Apps → Competitive Words → Storage → Clear Data**, or by uninstalling the app.
- **Ephemeral Relay rooms:** Automatically wiped from RAM when peers disconnect or after 60 minutes of inactivity.
- **Firebase Cloud Account & Firestore Data:** You can permanently delete your Firebase Authentication account, profile document (`users/{uid}`), cloud backup (`users/{uid}/backups/profile_backup`), and hosted room records at any time — either inside the app (once signed in) or via our web Account Deletion page at `https://senorsunday.github.io/competitive-words/account-deletion.html` or by emailing `[PRIVACY_CONTACT_EMAIL]`. Verified deletion requests are completed within **30 days** with zero retention of personal data.
- **Google Play Games Data:** Manage or delete anytime via your Google Play Games profile settings (`play.google.com` / Google Account settings).

---

## 6. Changes to This Policy

We may update this Privacy Policy if features or legal requirements change. Updates will be posted at this URL and in the repository with a revised Effective Date.

---

## 7. Contact Us

- **Developer:** `[DEVELOPER_NAME]`
- **Email:** `[PRIVACY_CONTACT_EMAIL]`
- **GitHub Issues:** https://github.com/senorsunday/competitive-words/issues
