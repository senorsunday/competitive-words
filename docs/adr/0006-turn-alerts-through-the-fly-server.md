---
status: accepted
---
# Turn Alerts Through the Fly Server

The app looked for new Cloud Game turns with a WorkManager job every 15 minutes, the shortest interval Android allows, so an alert could come 15 minutes late, or later while the phone sleeps. A prompt alert needs a push through Firebase Cloud Messaging (FCM), and FCM only accepts pushes from a trusted server. We use the Go server that already runs on Fly.io.

1. The app saves a turn in Firestore, then posts the room's ID to `/turn-alert` with the player's Firebase ID token.
2. The server reads the room **with that token**, so `firestore.rules` decides whether the caller may see it. It takes the next player from the saved room, never from the request.
3. It looks up that player's phones in `users/{uid}/devices` with a service account, and sends each a high-priority push that holds the room's ID and nothing else.
4. The phone reads the room itself as the signed-in player, and shows the alert if it really is their turn.

The 15-minute check stays. The push, the check and the open app share one record of announced turns, so each turn is announced once, by whichever sees it first. A game on screen gets no alert.

## Considered Options

- **Cloud Functions trigger on `rooms/{roomId}`**: the least code, and it needs no request from the app and no key. It requires the Blaze plan, which needs a payment method on the Firebase project. The likely bill is $0 (the first 2 million calls a month are free), but a card on file is the owner's decision. Moving to it later only replaces steps 1 to 3.
- **Existing Fly server (chosen)**: no new plan, service or bill, because FCM is free on every Firebase plan and the server already runs all the time. It needs one secret, a service account key.
- **FCM topics, one per player**: no phones to store, but anyone who learns a player's ID could subscribe to their turns.
- **A permanent connection from the app**: no server, but Android requires a permanent notification for it and it drains the battery.

## Consequences

- The alerts are off until `FIREBASE_SERVICE_ACCOUNT` is set on Fly ([setup](../TURN_ALERTS_SETUP.md)). Without it `/turn-alert` answers 501, and the app stops asking until it is next started.
- The relay itself stays independent: a missing or broken key turns off the alerts only.
- The service account can read the whole Firestore database, because Google has no role for one collection. It can't write. Keep the key only in Fly's secrets.
- The app sends a player's ID token to this server, which could act as that player until the token expires, within an hour. So the app sends it only to the official address, never to a relay entered in Settings, and the server never logs or stores it.
- Abuse limits: 30 requests at once and then one a second for each IP address; one alert for each turn; and 10 alerts at once and then one every 10 seconds for each player. Only a member of a room can be alerted about it.
- Each alerted turn costs about four Firestore reads: the room twice, and the player's phones. The free plan includes 50,000 reads a day.
- FCM may slow down pushes to a phone where they often lead to no visible alert, such as one where the game is usually open on screen. The 15-minute check still covers it.
- Growing Board Hard Mode online saves each turn only in its match snapshot, not in the room, so neither the check nor the push announces those turns. Free-for-All has no turns.
