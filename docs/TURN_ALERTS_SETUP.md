# Turning On Prompt Turn Alerts

Cloud Games tell the next player about their turn as soon as it is saved, once the steps below are done. Until then the app keeps its 15-minute check. [ADR 0006](./adr/0006-turn-alerts-through-the-fly-server.md) explains how it works.

**Cost:** no new plan. Firebase Cloud Messaging is free, and the alerts run on the Fly.io machine you already pay for.

**Before you start:** Cloud Games need the app built with your real `google-services.json`. In GitHub's builds that is the `GOOGLE_SERVICES_JSON` secret, plus `FIREBASE_APPLET_CONFIG_XML` for the database ID.

1. **Deploy the Firestore rules**, which let a player register their phone:

   ```
   firebase deploy --only firestore:rules
   ```

2. **Create a service account** in the [Google Cloud console](https://console.cloud.google.com/iam-admin/serviceaccounts), in the same project as your Firebase app. Name it `turn-alerts` and give it these two roles only:
   - **Firebase Cloud Messaging API Admin** (`roles/firebasecloudmessaging.admin`)
   - **Cloud Datastore Viewer** (`roles/datastore.viewer`)

3. **Download a key:** open the account, then **Keys → Add key → Create new key → JSON**.

4. **Give the key to Fly.** This restarts the server and closes open rooms, so do it when nobody is playing:

   ```
   fly secrets set FIREBASE_SERVICE_ACCOUNT="$(cat path/to/key.json)" -a competitive-words-signaling
   ```

5. **Delete the downloaded file.** Anyone who has it can read your whole Firestore database. Never commit it or paste it into a chat.

6. **Check it:** `https://competitive-words-signaling.fly.dev/healthz` now says `"turnAlerts":true`. If it says `false`, `fly logs` gives the reason.

7. **Try it on two phones** with two Google accounts. On the second phone, turn on **Settings → Cloud Turn Reminders**, start a Cloud Game, and leave the app. Play a turn on the first phone.

If a turn brings no alert, `fly logs` shows the reason at most once a minute:

| Log line | Meaning |
| :--- | :--- |
| `Google refused the service account` | The key was deleted or belongs to a deleted account. Repeat steps 3 and 4. |
| `Firebase Cloud Messaging answered 403` | The messaging role is missing, or the **Firebase Cloud Messaging API** is off in the Google Cloud console. |
| `Firestore answered 403 for the player's devices` | The Datastore role is missing. |

**To turn the alerts off:** `fly secrets unset FIREBASE_SERVICE_ACCOUNT -a competitive-words-signaling`, and delete the key in the Google Cloud console.
