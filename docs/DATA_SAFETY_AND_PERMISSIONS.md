# Google Play Data Safety & Permissions Guide — Competitive Words

Line-by-line reference for completing Google Play Console's **Data Safety**, **Foreground Service**, and **Permissions** declarations for `com.competitivewords.app`.

---

## 1. Data Safety Form (Play Console → Policy → App content → Data safety)

### Overview Questions
- **Does your app collect or share any of the required user data types?**  
  **`Yes`** — account and game data is collected only when a user optionally signs into Google / Firebase for Cloud Rooms or Cloud Backup, and crash logs only when a user turns on **Settings → About → Send crash reports** (off by default). See *Crash reports* below. Separately, the **Google Play services Nearby Connections SDK** (used by the local P2P lobby, with no sign-in) may collect performance metrics and device information when the user has Google's **Usage & diagnostics** setting turned on. See *SDK collection* below.
- **Is all of the user data collected by your app encrypted in transit?**  
  **`Yes`** — TLS/HTTPS for Firebase Auth, Cloud Firestore, Firebase Cloud Messaging, turn-alert requests to Fly.io, Wiktionary REST API, GitHub Pages lexicon downloads, crash reports, and `wss://` Fly.io relay (plus ECDH P-256 + AES-256-GCM E2E payload encryption).
- **Do you provide a way for users to request that their data is deleted?**  
  **`Yes`**
  - **In-app deletion:** Available via **Settings → Delete Cloud Account & Data**.
  - **Delete account URL:** `https://senorsunday.github.io/competitive-words/account-deletion.html`
- **Does your app allow users to create an account?**  
  **`Yes`** — OAuth / Google Sign-In via Jetpack Credential Manager & Firebase Authentication (optional).

### Account Data Types Collected (Strictly Optional — App Functionality Only)
All items in this table are:
- **Collected:** `Yes` (optional — user chooses whether to sign in)
- **Shared with third parties:** `No` (Firebase/Google Cloud acts as a service provider for App Functionality only; no ads/marketing sharing)
- **Processed ephemerally:** `No` (persisted in Firestore until deleted by user)
- **Required or optional:** `Optional`
- **Purpose:** `App functionality` ONLY

| Play Console Category | Data Type | Exact Source in Codebase |
| :--- | :--- | :--- |
| **Personal info** | **Name** (Display Name) | `users/{uid}.displayName`, `rooms/{roomId}.hostName` / `members[].displayName` |
| **Personal info** | **User IDs** | Firebase `uid` (`users/{uid}`, `rooms/{roomId}.memberUids`), locally generated `peerId` |
| **App activity** | **Other actions** | Optional Cloud Backup (`users/{uid}/backups/profile_sync`: stats, custom rulesets, match counts) and active Cloud Room state (`rooms/{roomId}`, `snapshots/latest`, protocol messages, preset quick reactions) |
| **Device or other IDs** | **Device or other IDs** | Firebase installation ID of a phone with Cloud Turn Reminders on (`users/{uid}/devices/{installationId}`), used by Firebase Cloud Messaging to deliver the alert |

*(Note: If you enable **Google Play Games Services** in `games-ids.xml` before launch, Play Games also handles optional User IDs and Game Activity / Saved Games under Google Play Games Services.)*

### Crash reports (opt-in, off by default)
The app has no crash-reporting SDK. When a user turns on **Send crash reports**, `CrashReporter.kt` saves a crash on the device and posts it to the project's own Fly.io server (`signaling-server/crash_reports.go`) the next time the app starts. The server writes it to its log, which Fly.io currently keeps for 7 days.

| Play Console Category | Data Type | Purpose | User control |
| :--- | :--- | :--- | :--- |
| **App info and performance** | **Crash logs** (exception types, code locations, app and Android version, phone manufacturer and model, date) | Analytics (Play's purpose for diagnosing and fixing crashes) | **Settings → About → Send crash reports** |

- **Collected:** `Yes`
- **Shared with third parties:** `No` (Fly.io hosts the server as a service provider)
- **Processed ephemerally:** `No` (kept in the server log)
- **Required or optional:** `Optional`
- Exception messages, player names, IDs, room codes, racks and keys are never included, and the server rejects a report with any other field.

### SDK collection: Nearby Connections (local P2P lobby)
The local P2P lobby starts Nearby advertising and discovery without any sign-in. Google documents that the Nearby Connections SDK, as part of Google Play services, collects data when usage analytics are enabled:

| Play Console Category | Data Type | Purpose | User control |
| :--- | :--- | :--- | :--- |
| **App info and performance** | **Diagnostics** (connection performance metrics) | Analytics (SDK reliability, run by Google) | Google **Usage & diagnostics** setting on the device |
| **Device or other IDs** | **Device or other IDs** (device information reported with the metrics) | Analytics | Google **Usage & diagnostics** setting on the device |

- **Shared with third parties:** `No` (collected by Google Play services as the SDK provider)
- **Required or optional:** `Optional` (only when Usage & diagnostics is on)
- Before submitting, check Google's current Nearby Connections data disclosure for Play's Data safety form and confirm how Play Console wants SDK-provider collection declared.

### Data Types NOT Collected
- Location (`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` are `maxSdkVersion="32"` for OS Bluetooth/Wi-Fi Direct discovery only; GPS coordinates are never read or transmitted)
- Photos / Videos (Camera QR frames are decoded locally in memory and never stored or transmitted)
- Audio / Voice (Microphone acoustic modem PCM buffers are demodulated locally in RAM and never recorded or transmitted)
- Contacts, SMS/MMS, Calendar, Health, Financial, Web Browsing, Device Advertising ID (`AD_ID` explicitly stripped)

---

## 2. Foreground Service Permission Declaration (`FOREGROUND_SERVICE_SPECIAL_USE`)

- **Service class:** `com.competitivewords.app.network.LocalWebHostService`
- **Declared subtype (`AndroidManifest.xml`):** `Local Wi-Fi multiplayer game HTTP server`
- **Justification copy for Play Console:**
  > Competitive Words includes a user-initiated "Local Wi-Fi Web Host" multiplayer mode that runs an embedded HTTP/1.1 long-polling server on the host device so nearby players on phones, tablets, or laptops on the same Wi-Fi network can join a tabletop crossword game via web browser without installing an app. Because players take turns over 15–45 minutes and frequently dim or lock their screen between turns, a `specialUse` foreground service with an ongoing user-visible notification (including a Stop action) is required to keep the local HTTP game socket alive without disconnecting browser players. The service runs only while the user explicitly starts Local Wi-Fi Web Hosting and stops immediately when the user taps Stop in the lobby or notification.
- **Required 15–30s screen recording demo:**
  1. Open **Multiplayer & Bots (Lobby)** → select **Web Browser (Wi-Fi)** → tap **Start Wi-Fi Web Host**.
  2. Pull down the notification shade showing the persistent hosting notification and Stop action.
  3. Show the LAN URL / QR code and a browser client joining or playing a turn.
  4. Tap **Stop Wi-Fi Web Host** and show the notification dismissing immediately.

---

## 3. Sensitive Manifest Permissions Audit (`AndroidManifest.xml`)

| Permission | Scope / Guard | User-Initiated Trigger |
| :--- | :--- | :--- |
| `NEARBY_WIFI_DEVICES`, `BLUETOOTH_SCAN` | `usesPermissionFlags="neverForLocation"` | Selecting **Nearby (Offline)** or **Same Wi-Fi** in Lobby |
| `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT` | Runtime permission (Android 12+) | Selecting **Nearby (Offline)** in Lobby |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` | `maxSdkVersion="30"` (Android 11 and below) | Legacy Nearby Connections discovery |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | `maxSdkVersion="32"` (Android 12L and below) | OS requirement for Bluetooth / Wi-Fi Direct discovery on API ≤ 32; location never read |
| `CAMERA` | `required="false"`, runtime prompt | Opening in-app QR scanner |
| `RECORD_AUDIO` | `required="false"`, runtime prompt | Tapping Listen in Audio / UHF acoustic modem |
| `POST_NOTIFICATIONS` | Runtime prompt (Android 13+) | Starting Local Wi-Fi Web Host or enabling Cloud Turn Notifications in Settings |
| `WAKE_LOCK`, `com.google.android.c2dm.permission.RECEIVE` | Added by the Firebase Cloud Messaging SDK; no prompt | Receiving Cloud Game turn alerts |
| `NFC` | `required="false"` | Tapping NFC phones/tags for invite or turn transfer |
| `com.google.android.gms.permission.AD_ID` | **`tools:node="remove"`** | Explicitly excluded from merged manifest |
