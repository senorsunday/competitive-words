# Privacy Policy — Competitive Words

**Effective Date:** December 2026  
**Developer:** `[DEVELOPER_NAME]`  
**App Package:** `com.competitivewords.app`  
**Contact Email:** `[PRIVACY_CONTACT_EMAIL]`  
**Source Repository:** https://github.com/senorsunday/competitive-words  
**Account & Data Deletion Page:** https://senorsunday.github.io/competitive-words/account-deletion.html  

Competitive Words is a free, offline-first crossword board game. We have **no intent to sell, rent, or monetize user data**. The app contains **no advertisements, no in-app purchases, no third-party advertising trackers, and no behavioral analytics**. Every cloud and network feature is strictly optional and used solely for **App Functionality**, apart from optional **crash reports**, which are off unless you turn them on and are used only to find and fix crashes.

---

## 1. Data Stored Locally on Your Device

Core gameplay (Solo vs. AI, Daily Challenge, Duplicate Mode, AI Ladder, Solitaire, Growing Board, Pass-and-Play, and Custom Rulesets) works **100% offline** with zero account required. Data stored locally in your device's private app storage includes:
- Your local display name, avatar badge color, and locally generated Ed25519 cryptographic keypair (used to sign peer-to-peer turns).
- Saved matches, replay history, custom rulesets & board patterns, personal Word Bank entries, local Elo/win statistics, achievements, themes, and downloaded/imported lexicons.

### Optional Android Auto Backup
The app permits standard Android OS Auto Backup (`android:allowBackup="true"`). If Android Backup is enabled in your device's system settings, Android may back up local app storage to your personal Google Drive under Google's Privacy Policy. You can disable Android Backup anytime in Android Settings.

---

## 2. Optional Cloud Sign-In & Online Features

If you **never sign in** and play offline, no personal account data leaves your device. If you **opt in** to cloud features, the following minimum data is processed strictly to provide those features:

### A. Optional Google Sign-In, Cloud Rooms & Cloud Backup (Firebase Auth & Cloud Firestore)
When you explicitly choose to sign in with Google via Firebase Authentication:
- **Account Profile (`users/{uid}`):** Stores your Firebase User ID (`uid`), chosen display name, peer ID, avatar color, and account timestamps so friends can identify you in cloud rooms.
- **Optional Cloud Backup (`users/{uid}/backups/profile_sync`):** If you trigger Cloud Backup, stores a JSON backup of your stats, custom rulesets, and match counts tied to your `uid`.
- **Optional Cloud Rooms (`rooms/{roomId}`, `snapshots/latest`, `messages`):** When you host or join a Firestore-synced multiplayer room, stores the room code, host/member UIDs and display names, active turn state, match snapshot, scores summary, encrypted/protocol turn messages, and preset quick reactions (**no free-text chat**) while the room is active.
- **Turn Alerts (`users/{uid}/devices/{installationId}`):** While you are signed in with **Cloud Turn Reminders** on and notifications allowed, stores this phone's Firebase installation ID and the time it was last renewed, so a turn can be announced on it. When someone plays a turn, their app sends the room's ID and their sign-in token to our server on **Fly.io**, which finds the next player and sends the alert through Google's **Firebase Cloud Messaging**. The alert holds only the room's ID. Our server writes none of this to disk; it remembers which turns it announced, by room and player ID, in memory for about an hour so nobody is alerted twice. Turning the setting off or signing out removes the phone; a phone not used for 60 days is removed the next time you use another one.
- **Purpose:** Strictly **App Functionality** (multiplayer room sync and optional cross-device backup). Data is **never** sold, shared with advertisers, or used for profiling. Processed by Google Firebase under Google's Privacy Policy and encrypted in transit via TLS.

### B. Optional Google Play Games Services
When enabled and when you choose to sign in to Google Play Games:
- Your Play Games player ID, achievements progress, leaderboard scores, and Play Games Saved Games (`SnapshotsClient`) data are processed by Google LLC under the Google Play Games Services Terms & Privacy Policy.

### C. Optional Internet P2P Relay & Zero-Server Direct Invites (No Account Required)
- **6-Character Relay Room Codes:** Connect by default to our stateless, open-source Go WebSocket relay hosted on **Fly.io** (`wss://competitive-words-signaling.fly.dev/ws`), or any self-hosted server URL you enter in Settings. Payloads are end-to-end encrypted (`ECDH P-256 + AES-256-GCM`). Rooms exist **in RAM only** and expire automatically after 60 minutes of inactivity; the relay has no database and writes no room or move logs. As with any internet connection, the hosting platform's network/TLS edge (Fly.io) processes your client IP address at the transport layer to route WebSocket traffic.
- **Zero-Server Direct Invites (`CW2:`):** When you use manual copy-paste direct invites without the relay server, the app queries public Google STUN servers (`stun:stun.l.google.com:19302` and `stun:stun1.l.google.com:19302`) solely to discover your public IP address and port for peer-to-peer NAT traversal.

### D. Optional Word Definitions (Wiktionary REST API)
- Triggered **only** when you explicitly tap **Word Lookup** for a word.
- Sends an HTTPS request to Wikimedia's public REST API (`https://<lang>.wiktionary.org/api/rest_v1/page/definition/<word>`) containing only the word and language code. No user ID or account token is sent. Subject to the Wikimedia Foundation Privacy Policy (definitions licensed under CC BY-SA 4.0).

### E. Optional On-Demand Lexicon Downloads (GitHub Pages)
- Triggered **only** when you choose to download extra language dictionary packs from `https://senorsunday.github.io/competitive-words/lexicons/manifest.json`. Subject to GitHub's Privacy Statement for static file requests.

### F. Local, Proximity & Turn-Transfer Multiplayer
- **Local Wi-Fi Web Host:** Runs a temporary HTTP/1.1 long-polling server on your phone so nearby players on Android, iOS, or laptops on the same Wi-Fi can join in a browser. Traffic never leaves your local Wi-Fi.
- **Same Wi-Fi (LAN) & Offline Nearby (Bluetooth / Wi-Fi Direct):** Peer-to-peer local discovery using Android NSD/TCP or **Google Play Services Nearby** (under Google's Privacy Policy).
- **Direct USB Cable, QR Codes, NFC Tap, Acoustic Modem & Share Sheet:** Exchange invites or turn data directly between devices with zero cloud storage. Acoustic modem audio is processed strictly in RAM and never recorded, saved, or uploaded. Messaging share uses Android's standard Share Sheet; the app never reads your SMS inbox or contacts.
- **Optional Clipboard Auto-Import:** Disabled by default. Only if you explicitly enable **Settings → Auto-Import Turn Messages**, the app checks clipboard headers locally when returning to the app to detect turn-transfer codes and never uploads clipboard contents.

### G. Optional Crash Reports (Off by Default)
- **Off unless you turn them on** in **Settings → About → Send crash reports**. Until then the app records no crash and sends no report.
- **What a report contains:** the type of error and where in the app's code it happened (class, method, file and line names), the app version, the Android version, your phone's manufacturer and model, and the date.
- **What it never contains:** your name, player ID, account, games, racks, room codes, messages, keys, or the text of the error message, which is left out because it could quote any of these. A report has no ID that links it to you or to another report.
- **Where it goes:** a crash is saved on your device and sent the next time the app starts, over HTTPS, to our own server on **Fly.io** (`https://competitive-words-signaling.fly.dev/crash`), even if you use another relay for your games. No crash-reporting company is involved. The server writes the report to its log, without your IP address. As with any internet connection, Fly.io's network edge processes your IP address to deliver the request.
- **How long it is kept:** Fly.io currently deletes log entries after 7 days. The developer may keep a copy of a report until the crash it describes is fixed.
- **Turning it off** stops all sending and deletes any report still waiting on your device.
- **Purpose:** only to find and fix crashes.

---

## 3. Device Permissions & Why They Are Requested

Every sensitive permission is optional and requested only when you use the corresponding feature:

| Permission | When Requested | Purpose |
| :--- | :--- | :--- |
| **Nearby Wi-Fi / Bluetooth** (`NEARBY_WIFI_DEVICES`, `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`; legacy `BLUETOOTH` & `BLUETOOTH_ADMIN` on Android 11 / API ≤ 30) | When using LAN or Offline Nearby multiplayer | Discover and connect to nearby peers over local Wi-Fi or Bluetooth (`neverForLocation` on Android 12+). |
| **Location** (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, Android 12L / API ≤ 32 only) | Only on Android 12L and below for LAN/Nearby peer discovery | Required by older Android versions for Bluetooth/Wi-Fi Direct discovery. GPS coordinates are **never** read, stored, or transmitted. |
| **Camera** (`CAMERA`) | Only when opening the in-app QR scanner | Decode join invite, ruleset, board pattern, or turn-sync QR codes locally in memory; frames are never saved or uploaded. |
| **Microphone** (`RECORD_AUDIO`) | Only when listening with the UHF / Narrowband acoustic modem | Demodulate acoustic FSK turn/invite tones in memory; audio is never recorded, saved, or uploaded. |
| **Notifications** (`POST_NOTIFICATIONS`, Android 13+) | When starting Local Wi-Fi Web Host or enabling Cloud Turn Notifications in Settings | Show the ongoing foreground service notification (with a Stop action) while browser hosting is active, and notify you when it is your turn in a Cloud Room (Firebase Cloud Messaging and `WorkManager`). |
| **NFC** (`NFC`) & **USB Accessory** | Only when tapping NFC or connecting a peer USB cable | Exchange invite or turn payloads directly with a tapped or cabled device. |

The app explicitly removes `com.google.android.gms.permission.AD_ID` in `AndroidManifest.xml` and never accesses Advertising ID.

---

## 4. Children's Privacy

Competitive Words is intended for a general audience aged **13 and older** and is **not directed to children under 13** (or the applicable age of digital consent in your jurisdiction). We do not knowingly collect personal information from children under 13. If you believe a child under 13 has created a cloud account in the app, please contact us at `[PRIVACY_CONTACT_EMAIL]` and we will promptly delete the account and associated cloud records.

---

## 5. Data Retention & Account Deletion

- **On-device data:** Delete anytime via **Android Settings → Apps → Competitive Words → Storage → Clear Data**, or by uninstalling the app.
- **Ephemeral Relay rooms:** Automatically wiped from RAM when peers disconnect or after 60 minutes of inactivity.
- **Firebase Cloud Account & Firestore Data:** You can permanently delete your Firebase Authentication account, profile document (`users/{uid}`), cloud backup (`users/{uid}/backups/profile_sync`), phones registered for turn alerts (`users/{uid}/devices`), hosted cloud rooms/snapshots/messages, and non-hosted room memberships immediately inside the app via **Settings → Delete Cloud Account & Data**, or via our web Account Deletion page at https://senorsunday.github.io/competitive-words/account-deletion.html or by emailing `[PRIVACY_CONTACT_EMAIL]` (verified requests completed within **30 days**). In cloud rooms hosted by another player, that room's shared match snapshot keeps your account ID (UID), seat number and display name as part of the game record. Messages other players sent in that room also keep your account ID in their list of recipients. These stay until the host deletes the room or their own account; we keep no other copy.
- **Crash reports (if turned on):** Deleted from our server's log after about 7 days. Because a report holds nothing that identifies you, we cannot find or delete a particular person's report on request.
- **Google Play Games Data:** Manage or delete anytime via your Google Play Games profile settings.

---

## 6. Changes to This Policy

We may update this Privacy Policy if features or legal requirements change. Updates will be posted at this URL, inside the app (**Settings → Privacy Policy & Data**), and in the repository with a revised Effective Date.

---

## 7. Contact Us

- **Developer:** `[DEVELOPER_NAME]`
- **Email:** `[PRIVACY_CONTACT_EMAIL]`
- **GitHub Issues:** https://github.com/senorsunday/competitive-words/issues
