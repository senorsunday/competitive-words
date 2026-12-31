# Google Sign-In in GitHub's Builds

The app that GitHub Actions builds can sign in with Google once it has your Firebase settings and always uses the same signing key. That takes two repository secrets. Without them the build still works and hides Cloud Games and cloud backup.

You need a computer with Java for step 1.

1. **Make the signing key.** Run this once, in a folder outside the repo:

   ```
   keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Competitive Words Debug"
   ```

   Keep the names and passwords as they are, because the build expects them. If you already build the app on your computer, use the repo's own `debug.keystore` instead. Then both builds share one key.

2. **Show its fingerprints:**

   ```
   keytool -list -v -keystore debug.keystore -storepass android -alias androiddebugkey
   ```

3. **Register it in Firebase.** In the Firebase console, open **Project settings → Your apps → com.competitivewords.app → Add fingerprint**. Add the SHA-1, then the SHA-256.

4. **Check that Google is on** under **Authentication → Sign-in method**.

5. **Download `google-services.json`** from **Project settings → Your apps**. Do this after steps 3 and 4, because the file includes what they set up.

6. **Turn the key into text:**

   - Mac: `base64 -i debug.keystore | pbcopy` copies it.
   - Linux: `base64 -w0 debug.keystore` prints it.
   - Windows PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\debug.keystore")) | Set-Clipboard` copies it.

7. **Add two secrets** in the GitHub repo, under **Settings → Secrets and variables → Actions**:

   | Name | Value |
   | :--- | :--- |
   | `DEBUG_KEYSTORE_BASE64` | The text from step 6 |
   | `GOOGLE_SERVICES_JSON` | The whole text of `google-services.json` |

   `FIREBASE_APPLET_CONFIG_XML` isn't needed. The repo already has the database's ID in `firebase_applet_config.xml`.

8. **Build again:** under **Actions → Android & Signaling Server CI**, choose **Run workflow**. The log of *Prepare debug keystore & Gradle wrapper* prints the key's fingerprints, which must match the ones in Firebase.

9. **Uninstall the old app before you install this build.** Android refuses an update signed with another key. Uninstalling deletes the games and settings on that phone, so export a backup in the app first. Later builds install over each other.

Keep `debug.keystore` somewhere safe and never commit it: this repo is public, and anyone with the key could sign an app that Android accepts as an update to yours. Play Store releases use a different key.
