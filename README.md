# Competitive Words

**Competitive Words** is a native Android (Kotlin + Jetpack Compose) configurable crossword board game featuring custom board sizes (`4×4`–`100×100`), wrapped topologies, an original 8-fold symmetric 15×15 layout, 12-level strategic AI, 14 UI languages, 16 open-license lexicons, trustless Mental Poker tile bags, and offline/local/online multiplayer (Cloud Rooms, Local Wi-Fi Web Host, Nearby Connections, LAN, Direct USB, QR/NFC, UHF/Narrowband Audio, SMS/MMS/RCS, and Pass-and-Play).

## Documentation

- [Feature Guide](docs/FEATURES.md)
- [Multiplayer Options & Implications (Power, Audio, Security & Privacy)](docs/MULTIPLAYER_IMPLICATIONS.md)
- [Architecture & Design](docs/DESIGN.md)
- [Domain Glossary](GLOSSARY.md)
- [Privacy Policy](docs/PRIVACY_POLICY.md) & [Account & Data Deletion](docs/ACCOUNT_DELETION.md)
- [Google Play Console Checklist](docs/PLAY_CONSOLE_CHECKLIST.md), [Store Listing](docs/PLAY_STORE_LISTING.md), & [Data Safety & Permissions](docs/DATA_SAFETY_AND_PERMISSIONS.md)
- [Third-Party Licenses & Attributions](THIRD_PARTY_LICENSES.md)

## Play in Your Browser (WebAssembly)

A standalone browser build compiles the shared Kotlin `:core` match engine and 12-level AI directly to WebAssembly (`:web`) and is automatically published to GitHub Pages:

- **Play online:** <https://senorsunday.github.io/competitive-words/>

Run or bundle the WebAssembly build locally:

```bash
./gradlew :web:wasmJsBrowserDevelopmentRun
./gradlew :web:wasmJsBrowserDistribution
```

## Building locally (Android)

The debug build is signed with a project `debug.keystore`, which is not checked in. Create it once after cloning:

```bash
./scripts/prepare-debug-keystore.sh
./gradlew :app:assembleDebug
```

Google Sign-In, Cloud Games and cloud backup need a real `app/google-services.json` ([set-up for GitHub's builds](docs/GITHUB_BUILD_SETUP.md)), and Google Play Games needs real IDs in [`games-ids.xml`](docs/PLAY_GAMES_SETUP.md). A build made without them hides those features and plays as a guest. Prompt turn alerts for Cloud Games need [one more setup step](docs/TURN_ALERTS_SETUP.md).

## Crash reports

Crash reports are off until a player turns on **Settings → About → Send crash reports**. The app then posts each crash to the signaling server, which writes it to its log as one line starting with `crash_report`. A report holds the exception types and code locations, the app and Android version, the phone model and the date, and no exception message, because messages can quote player data.

To read them, open the `competitive-words-signaling` app on [Fly.io](https://fly.io/dashboard), choose **Search logs in Grafana** and search for `crash_report`. Fly.io currently keeps logs for 7 days. Anyone can post to the address, so treat a report as a lead rather than proof.

## Open-Source & Data Licensing

All bundled lexicons, fonts, icons, and third-party libraries use permissive open-source, open-font, or public-domain licenses. Full verbatim notices are documented in [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md) and bundled offline inside the APK under **Settings → Open-Source & Data Licenses**.

## Trademark & Independence Notice

Competitive Words is an independent crossword board game and is not affiliated with, sponsored by, authorized by, or endorsed by Hasbro, Inc., Mattel, Inc., JW Spear & Sons Ltd., Zynga Inc., Merriam-Webster, Inc., NASPA, WESPA, Collins, or any other third-party game publisher or trademark holder. All third-party product names, logos, and trademarks remain the property of their respective owners.
