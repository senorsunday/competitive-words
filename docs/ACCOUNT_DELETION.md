# Account & Data Deletion — Competitive Words

**App Name:** Competitive Words  
**App Package:** `com.competitivewords.app`  
**Developer:** `[DEVELOPER_NAME]`  
**Privacy Contact Email:** `[PRIVACY_CONTACT_EMAIL]`  

Because Competitive Words offers optional **Google Sign-In via Firebase Authentication** for cloud multiplayer rooms and cloud backup, you may permanently delete your cloud account and all associated cloud data at any time — either directly inside the app or via web/email without reinstalling the app.

---

## 1. How to Delete Your Account & Data

### Option A — Delete Immediately Inside the App (Fastest)
1. Open **Competitive Words** and go to **Settings**.
2. In the top Account card, tap **Delete Cloud Account & Data**.
3. Confirm in the dialog (Google may ask you to re-verify your sign-in if your session is older than a few minutes).
4. The app immediately deletes your Cloud Firestore profile, cloud backup, phones registered for turn alerts, hosted rooms (including snapshots and messages), your membership and own messages in joined rooms, and your Firebase Authentication account, then signs you out cleanly.

### Option B — Web / Email Deletion Request (No App Required)
1. Send an email to **`[PRIVACY_CONTACT_EMAIL]`** with the subject line:  
   `Account Deletion Request — Competitive Words`
2. Send from the **Google account email address** you used to sign into Competitive Words (and optionally include your in-app Display Name or Firebase UID if known) so we can verify ownership.
3. We will confirm receipt and permanently delete your Firebase Authentication account and all associated Cloud Firestore records within **30 days** (typically within 7 days).

### Option C — Delete Local Data Immediately on Your Device
Deleting your cloud account leaves local offline games untouched on your phone. To also remove local on-device data:
1. Open **Android Settings → Apps → Competitive Words → Storage & cache**.
2. Tap **Clear storage / Clear data**, or uninstall the app.
3. *(Optional)* If you enabled Android Auto Backup, delete the app's device backup in **Google Drive → Backups** or disable Android Backup in Android Settings.

### Option D — Delete Google Play Games Data (If Used)
If Google Play Games Services was enabled and used for Achievements, Leaderboards, or Play Games Cloud Saves:
1. Open the **Google Play Games** app (or visit your Google Account Play Games settings).
2. Go to **Settings → Delete Play Games account & data → Delete individual game data → Competitive Words**.

---

## 2. Exact Data Deleted vs. Retained

When you delete your cloud account in-app (immediate) or via verified email request (within 30 days):

| Data Store | Exact Records Deleted | Retention Period After Deletion |
| :--- | :--- | :--- |
| **Firebase Authentication** | Your Firebase user account record (`uid`, linked Google sign-in provider metadata) | **0 days** (permanently deleted) |
| **Cloud Firestore — Profile** | `users/{uid}` (`displayName`, `peerId`, `avatarColorHex`, timestamps) | **0 days** (permanently deleted) |
| **Cloud Firestore — Cloud Backup** | `users/{uid}/backups/profile_sync` (stats, custom rulesets, match counts JSON) | **0 days** (permanently deleted) |
| **Cloud Firestore — Turn Alerts** | `users/{uid}/devices` (Firebase installation ID of each phone that gets turn alerts, last renewal time) | **0 days** (permanently deleted) |
| **Cloud Firestore — Cloud Rooms** | All `rooms/{roomId}` you host (plus `snapshots/*` and `messages/*` subcollections), plus your membership entry and own sent messages in rooms hosted by others | **0 days** (permanently deleted) |
| **Fly.io Signaling Relay** | None stored persistently — rooms exist in RAM only and expire automatically after 60 minutes of inactivity | **0 days** (ephemeral RAM only) |

### Data Retained
We do not retain backups, analytics profiles, or shadow copies of deleted user accounts. One exception: In cloud rooms hosted by another player, that room's shared match snapshot keeps your account ID (UID), seat number and display name as part of the game record. It stays until the host deletes the room or their own account; we keep no other copy. Minimal email correspondence used solely to verify an email deletion request is deleted once the request is fulfilled.

---

## 3. Partial Data Deletion (Without Deleting Your Account)

If you want to remove specific data while keeping your optional account:
- **Delete Cloud Backup only:** Email `[PRIVACY_CONTACT_EMAIL]` with subject `Delete Cloud Backup — Competitive Words` to delete `users/{uid}/backups/profile_sync` while keeping your Firebase account.
- **Delete Local Data only:** Clear app storage in Android Settings without signing in again.

---

## 4. Contact

- **Developer:** `[DEVELOPER_NAME]`
- **Email:** `[PRIVACY_CONTACT_EMAIL]`
- **Privacy Policy:** https://senorsunday.github.io/competitive-words/privacy-policy.html
