# Google Play Console Submission Checklist — Competitive Words

Step-by-step release checklist for submitting `Competitive Words` (`com.competitivewords.app`) to Google Play.

---

## 1. Critical Pre-Upload Blockers (Complete Before Uploading!)

- [ ] **CRITICAL — Add an in-app "Delete Account" button in Settings:**
  > **Why this is mandatory:** Google Play's **Account Deletion Policy** requires that any app allowing account creation or sign-in inside the app (including Google Sign-In via Firebase Auth) must provide **BOTH** a web deletion URL **AND** an easily discoverable **in-app account deletion option**. Currently `competitive-words` has `Sign Out` in `SettingsAndHistoryScreens.kt`, but not `Delete Account`.
  >
  > **What to implement before submission:**
  > 1. Add a **"Delete Cloud Account & Data"** button (with a confirmation dialog) next to **Sign Out** when a Firebase user is signed in.
  > 2. Delete Firestore documents: `users/{uid}/backups/profile_backup`, `users/{uid}`, and any active rooms hosted by `uid` (or mark them deleted/clean up subcollections).
  > 3. Call `Firebase.auth.currentUser?.delete()?.await()` (prompting Google re-authentication via `GoogleAuthManager` if Firebase throws `FirebaseAuthRecentLoginRequiredException`).
  > 4. Sign out locally (`GoogleAuthManager.signOut(context)`) and confirm deletion to the user.
- [ ] **Verify Application ID availability (`com.competitivewords.app`):**
  > Confirm `com.competitivewords.app` is unclaimed in Play Console before uploading your first AAB. If taken, update `applicationId` in `app/build.gradle.kts`, update your Firebase project / `google-services.json`, and update the package name in `PRIVACY_POLICY.md`, `privacy-policy.html`, `ACCOUNT_DELETION.md`, and `account-deletion.html`.
- [ ] **Replace contact placeholders** across all four policy/deletion files:
  - Replace `[DEVELOPER_NAME]` with your Play Console developer display name.
  - Replace `[PRIVACY_CONTACT_EMAIL]` with your public support/privacy email (must match Play Console Store Listing email).
  - Files to update before publishing:
    - `PRIVACY_POLICY.md`
    - `privacy-policy.html`
    - `ACCOUNT_DELETION.md`
    - `account-deletion.html`
- [ ] **Publish both HTML pages via GitHub Pages (HTTPS):**
  - `https://senorsunday.github.io/competitive-words/privacy-policy.html`
  - `https://senorsunday.github.io/competitive-words/account-deletion.html`
  - Verify both return HTTP `200 OK` without login walls and link cleanly to each other.
- [ ] **Bundle / link Privacy Policy in-app:**
  - Ensure Settings → About/Legal lets users view or open your Privacy Policy (and includes attribution for Wiktionary CC BY-SA 4.0 word definitions, open-source libraries, and lexicon licenses).
- [ ] **Decide on Google Play Games Services (`res/values/games-ids.xml`):**
  - Currently `PlayGamesInitProvider` is disabled (`enabled="false"`) until a real Play Console Games Project ID is placed in `res/values/games-ids.xml`.
  - Either configure your real Play Games Project ID + Achievement/Leaderboard IDs in Play Console before launch, **or** remove Play Games marketing mentions from the Store Listing if shipping v1.0 without Play Games enabled.
- [ ] **Confirm Firebase Security Rules & Release SHA-1/SHA-256:**
  - Add your **Play App Signing** SHA-1 and SHA-256 fingerprints (from Play Console → Setup → App signing) to your Firebase project so Google Sign-In works on Play Store builds (not just debug builds!).
  - Verify Firestore Security Rules restrict `users/{uid}` and `users/{uid}/backups/*` to `request.auth.uid == uid` and allow authenticated users to delete their own documents.

---

## 2. App Content Declarations (Play Console → Policy → App content)

- [ ] **Privacy policy:** Paste your live HTTPS URL for `privacy-policy.html`.
- [ ] **App access:**
  - If reviewers need to test optional Cloud Rooms/Backup without creating a personal account, either select **"All functionality is available without special access"** (noting offline & local P2P require no login and Google Sign-In works with any standard Google test account) OR provide reviewer instructions for Google Sign-In.
- [ ] **Ads:** Select **"No, my app does not contain ads"**.
- [ ] **Content rating (IARC questionnaire):**
  - Category: **Game**
  - Violence / Gambling / Simulated Gambling / Sexual Content: **`No`**.
  - User interaction (online multiplayer & in-room messages/reactions): **`Yes`**.
  - Shares location / digital purchases: **`No`**.
  - Expected rating: **Everyone / PEGI 3–7 / IARC 3+**.
- [ ] **Target audience and content:**
  - Target age group: Select **`13–15`, `16–17`, and `18 and over`** (i.e. **13+** general audience — keeps the app outside Google Play's Families Policy while appropriate for teens & adults).
  - Store listing appeal to children under 13: Select **`No`**.
- [ ] **News / COVID-19 / Government / Financial / Health:** All **`No`**.
- [ ] **Data safety & Account Deletion URL:**
  - Follow `competitive-words-DATA_SAFETY_AND_PERMISSIONS.md` line by line.
  - Paste your live HTTPS URL for `account-deletion.html` into the **Delete account URL** field.
- [ ] **Foreground service permissions (`FOREGROUND_SERVICE_SPECIAL_USE`):**
  - Paste the justification for `LocalWebHostService` and attach your 15–30s screen-recording demo.
- [ ] **Advertising ID (`AD_ID`):** Declare **`No`**.

---

## 3. Store Listing & Release Track

- [ ] Paste App Name, Short Description, Full Description, and Release Notes from `competitive-words-PLAY_STORE_LISTING.md`.
- [ ] Upload App Icon (512×512), Feature Graphic (1024×500), and 2–8 Phone Screenshots (plus optional Tablet screenshots).
- [ ] Set **App category:** `Games → Word` and add up to 5 tags.
- [ ] Verify `targetSdk = 36` (already set in `competitive-words/app/build.gradle.kts`!) and build release AAB via `./gradlew :app:bundleRelease` with Play App Signing enabled.
- [ ] Complete Closed Testing (12+ testers for 14 days) if publishing from a personal developer account created after November 2023.
