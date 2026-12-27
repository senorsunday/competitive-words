# Google Play Console Submission Checklist — Competitive Words

Step-by-step release checklist for submitting `Competitive Words` (`com.competitivewords.app`) to Google Play.

---

## 1. Completed In-App Prerequisites (Already Wired in Codebase)

- [x] **In-app "Delete Cloud Account & Data" flow:** Implemented in `Settings` (next to `Sign Out` when signed in), with confirmation dialog, proactive Credential Manager re-authentication, full Firestore cleanup (`users/{uid}`, `users/{uid}/backups/profile_sync`, `users/{uid}/devices`, hosted rooms + `snapshots` + `messages`, and non-hosted room departures), and `Firebase.auth.currentUser?.delete()`.
- [x] **Firestore Security Rules updated & tested:** `firestore.rules` permits owner deletion of `users/{uid}` and `users/{uid}/backups/*`, host cleanup of `FINISHED` rooms/snapshots/messages, and non-host self-removal (`Action 6`), verified in `firestore.test.js`.
- [x] **In-app Privacy Policy viewer & links:** Accessible offline & online from **Settings → Privacy Policy & Data** and directly on the Sign-In screen (`AuthScreen`).
- [x] **In-app Open-Source, Lexicon & Wiktionary CC BY-SA 4.0 Attributions:** Available in **Settings → Open-Source Licenses & Credits**.
- [x] **Advertising ID (`AD_ID`) explicitly removed:** `AndroidManifest.xml` strips `com.google.android.gms.permission.AD_ID` via `tools:node="remove"`.
- [x] **Target SDK 36 configured:** `targetSdk = 36` and `versionName = "1.0.0"` are set in `app/build.gradle.kts`.

---

## 2. Manual Pre-Upload Blockers (Complete Before Uploading!)

- [ ] **Verify Application ID availability (`com.competitivewords.app`):**
  > Confirm `com.competitivewords.app` is unclaimed in Play Console before uploading your first AAB. If taken, update `applicationId` in `app/build.gradle.kts`, update Firebase / `google-services.json`, and update the package name in `docs/PRIVACY_POLICY.md`, `docs/privacy-policy.html`, `docs/ACCOUNT_DELETION.md`, `docs/account-deletion.html`, and `app/src/main/assets/licenses/PRIVACY_POLICY.txt`.
- [ ] **Replace contact placeholders** across all four policy/deletion files:
  - Replace `[DEVELOPER_NAME]` with your Play Console developer display name.
  - Replace `[PRIVACY_CONTACT_EMAIL]` with your public support/privacy email (must match Play Console Store Listing email).
  - Files to update before publishing:
    - `docs/PRIVACY_POLICY.md`
    - `docs/privacy-policy.html`
    - `docs/ACCOUNT_DELETION.md`
    - `docs/account-deletion.html`
- [ ] **Publish both HTML pages via GitHub Pages (HTTPS):**
  - Publish `docs/privacy-policy.html` and `docs/account-deletion.html` so these live URLs return HTTP `200 OK` with no login wall:
    - `https://senorsunday.github.io/competitive-words/privacy-policy.html`
    - `https://senorsunday.github.io/competitive-words/account-deletion.html`
- [ ] **Decide on Google Play Games Services (`app/src/main/res/values/games-ids.xml`):**
  - Currently `PlayGamesInitProvider` is disabled (`enabled="false"`) and `games-ids.xml` contains placeholder IDs (`000000000000` / `TODO_REPLACE_*`).
  - Either configure your real Play Console Games Project ID + 67 Achievement IDs + 5 Leaderboard IDs before launch, **or** ship v1.0 with Play Games disabled (`docs/PLAY_STORE_LISTING.md` already omits Play Games marketing claims).
- [ ] **Add Play App Signing SHA-1 & SHA-256 to Firebase:**
  - Copy your **Play App Signing** SHA-1 and SHA-256 fingerprints from **Play Console → Setup → App signing** into Firebase Console so Google Sign-In works on Play Store builds (not only debug builds).
- [ ] **Deploy latest `firestore.rules` to production Firebase project** before public release.
- [ ] **Turn on prompt turn alerts** (optional): follow `docs/TURN_ALERTS_SETUP.md`. Without it, alerts come from the 15-minute check.

---

## 3. App Content Declarations (Play Console → Policy → App content)

- [ ] **Privacy policy:** Paste `https://senorsunday.github.io/competitive-words/privacy-policy.html`.
- [ ] **App access:**
  - Select **"All functionality is available without special access"** (noting offline & local P2P require no login and optional Cloud Rooms / Backup work with any standard Google test account).
- [ ] **Ads:** Select **"No, my app does not contain ads"**.
- [ ] **Content rating (IARC questionnaire):**
  - Category: **Game**
  - Violence / Gambling / Simulated Gambling / Sexual Content: **`No`**.
  - User interaction: **`Yes`** — clarify that online Cloud Rooms support **preset sportsmanship reactions only** (`Nice play`, `Good game`, `Thinking`, `Whoa`, `Well played`) and **no free-text chat**.
  - Shares location / digital purchases: **`No`**.
  - Expected rating: **Everyone / PEGI 3 / IARC 3+**.
- [ ] **Target audience and content:**
  - Target age group: **`13–15`, `16–17`, and `18 and over`** (**13+** general audience).
  - Store listing appeal to children under 13: **`No`**.
- [ ] **News / COVID-19 / Government / Financial / Health:** All **`No`**.
- [ ] **Data safety & Account Deletion URL:**
  - Follow `docs/DATA_SAFETY_AND_PERMISSIONS.md` line by line.
  - Paste `https://senorsunday.github.io/competitive-words/account-deletion.html` into the **Delete account URL** field.
- [ ] **Foreground service permissions (`FOREGROUND_SERVICE_SPECIAL_USE`):**
  - Paste the justification for `LocalWebHostService` from `docs/DATA_SAFETY_AND_PERMISSIONS.md` and attach a 15–30s screen-recording demo.
- [ ] **Advertising ID (`AD_ID`):** Declare **`No`** (already stripped via `tools:node="remove"` in `AndroidManifest.xml`).

---

## 4. Store Listing & Release Track

- [ ] Paste App Name, Short Description, Full Description, and Release Notes from `docs/PLAY_STORE_LISTING.md`.
- [ ] Upload App Icon (512×512), Feature Graphic (1024×500), and 2–8 Phone Screenshots (plus optional Tablet screenshots).
- [ ] Set **App category:** `Games → Word` and add up to 5 tags.
- [ ] Build signed release AAB (`./gradlew :app:bundleRelease` locally or in CI) with Play App Signing enabled.
- [ ] Complete Closed Testing (12+ testers for 14 days) if publishing from a personal developer account created after November 2023.
