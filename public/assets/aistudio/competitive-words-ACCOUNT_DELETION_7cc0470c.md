# Account & Data Deletion — Competitive Words

**App Name:** Competitive Words  
**App Package:** `com.competitivewords.app`  
**Developer:** `[DEVELOPER_NAME]`  
**Privacy Contact Email:** `[PRIVACY_CONTACT_EMAIL]`  

Because Competitive Words offers optional **Google Sign-In via Firebase Authentication** for cloud multiplayer rooms and cloud backup, you may permanently delete your cloud account and all associated cloud data at any time — without needing to reinstall the app.

---

## 1. How to Request Account & Data Deletion

### Option A — Web / Email Deletion Request (No App Required)
1. Send an email to **`[PRIVACY_CONTACT_EMAIL]`** with the subject line:  
   `Account Deletion Request — Competitive Words`
2. Include the **Google account email address** you used to sign into Competitive Words (and optionally your in-app Display Name or Firebase UID if known) from that same email address so we can verify ownership.
3. We will confirm receipt and permanently delete your Firebase Authentication account and all associated Cloud Firestore records within **30 days** (typically within 7 days).

### Option B — Delete Local Data Immediately on Your Device
If you played offline (or also want to remove local data stored on your phone):
1. Open **Android Settings → Apps → Competitive Words → Storage & cache**.
2. Tap **Clear storage / Clear data**, or uninstall the app.
3. *(Optional)* If you enabled Android Auto Backup, delete the app's device backup in **Google Drive → Backups** or disable Android Backup in Android Settings.

### Option C — Delete Google Play Games Data (If Used)
If you opted into Google Play Games Services for Achievements, Leaderboards, or Play Games Cloud Saves:
1. Open the **Google Play Games** app (or visit your Google Account Play Games settings).
2. Go to **Settings → Delete Play Games account & data → Delete individual game data → Competitive Words**.

> **Developer Implementation Note (Pre-Launch Action):** Google Play's Account Deletion policy also requires an **in-app "Delete Account" button** inside `Settings` (next to Sign Out) whenever an app supports creating/signing into an account in-app. See `competitive-words-PLAY_CONSOLE_CHECKLIST.md` for the exact Firestore + FirebaseAuth deletion steps to wire up before submitting to Play Console.

---

## 2. Exact Data Deleted vs. Retained

When your cloud account deletion request is processed:

| Data Store | Exact Records Deleted | Retention Period After Deletion |
| :--- | :--- | :--- |
| **Firebase Authentication** | Your Firebase user account record (`uid`, linked Google sign-in provider metadata) | **0 days** (permanently deleted) |
| **Cloud Firestore — Profile** | `users/{uid}` (`displayName`, `peerId`, `avatarColorHex`, timestamps) | **0 days** (permanently deleted) |
| **Cloud Firestore — Cloud Backup** | `users/{uid}/backups/profile_backup` (stats, custom rulesets, match counts JSON) | **0 days** (permanently deleted) |
| **Cloud Firestore — Cloud Rooms** | Any active `rooms/{roomId}` you host (plus `snapshots/latest` and `messages` subcollections), and your membership entry from active rooms | **0 days** (permanently deleted) |
| **Fly.io Signaling Relay** | None stored persistently — rooms exist in RAM only and expire automatically after 60 minutes of inactivity | **0 days** (ephemeral RAM only) |

### Data Retained
**None.** We do not retain backups, logs, analytics profiles, or shadow copies of deleted user accounts. (Minimal email correspondence verifying your deletion request may be kept only as long as required to process the request and then deleted.)

---

## 3. Partial Data Deletion (Without Deleting Your Account)

If you want to remove specific data while keeping your optional account:
- **Delete Cloud Backup only:** Email `[PRIVACY_CONTACT_EMAIL]` with subject `Delete Cloud Backup — Competitive Words` to delete `users/{uid}/backups/profile_backup` while preserving your Firebase account.
- **Delete Local Data only:** Clear app storage in Android Settings without signing in again.

---

## 4. Contact

- **Developer:** `[DEVELOPER_NAME]`
- **Email:** `[PRIVACY_CONTACT_EMAIL]`
- **Privacy Policy:** `https://senorsunday.github.io/competitive-words/privacy-policy.html`
