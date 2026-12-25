# Multiplayer Options & Implications Guide

Competitive Words supports **11 multiplayer and turn-transfer methods** ranging from completely air-gapped single-device play to live cloud rooms, encrypted peer-to-peer relays, direct USB cables, and acoustic/QR/NFC transfers. Because each physical medium and protocol carries distinct **battery/power**, **human & pet audibility**, **security & historical vulnerability**, **privacy & permission**, and **Elo rating** implications, this document spells out the exact tradeoffs for every option.

This guide is also available **offline inside the app** from:
- **Match Lobby → Compare Options & Implications**
- **In-Match → Change Sync Method → Implications**
- **How to Play → Multiplayer Options & Implications**
- **Settings → Multiplayer Options & Implications**

---

## Quick Comparison Matrix

| Option | Category | Power / Battery | Sound / Signal | Wire Encryption | Key Security & Privacy Implication | Elo Eligible? |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Pass-and-Play** | This Device | Minimal | Silent (no radios) | N/A (local memory) | Zero RF/network exposure; physical shoulder-surfing risk only | No |
| **Direct USB Cable** | Same Room (Offline) | Low (cable charging draw possible) | Silent (wired) | None on wire (CRC-32 framed) | Zero wireless RF emissions; trust physical cable & peer USB device | Yes |
| **Home Wi-Fi (LAN)** | Same Room (Wi-Fi) | Moderate | Silent (Wi-Fi radio) | None on LAN TCP | Relies on Wi-Fi security (historical KRACK/FragAttacks); avoid public Wi-Fi | Yes |
| **Local Wi-Fi Web Host** | Same Room (Wi-Fi) | **High** (foreground HTTP server) | Silent (Wi-Fi radio) | **Plaintext HTTP** (no TLS on local IP) | Anyone on same Wi-Fi with URL can view/join; trusted private Wi-Fi only | No (host or room data shows the tiles) |
| **Nearby Connections** | Same Room (Offline) | **High** (BT + Wi-Fi Direct/Hotspot) | Silent (BT + Wi-Fi) | Play Services P2P encryption + Ed25519 | Bluetooth & Wi-Fi stacks have severe CVE history (BlueBorne, KNOB, BLESA, KRACK) | Yes |
| **Audio / UHF Acoustic** | Turn Transfer (Offline) | Moderate–High (speaker + mic DSP) | **Audible / Near-Ultrasonic (18–19.4 kHz)** | **Unencrypted** acoustic frames | 18–19.4 kHz can still be heard by children, young adults & pets; overheard by nearby mics | No (freezes Elo) |
| **QR Code** | Join or Turn Transfer | Low (brief camera & screen) | Silent (visual only) | Unencrypted visual payload | Zero RF exposure; anyone who sees/photographs screen can read payload | Join: Yes / Turn: No |
| **NFC Tap** | Join or Turn Transfer | Very Low (short-range burst) | Silent (< 4 cm RF) | Unencrypted NDEF/HCE payload | Physical contact (< 4 cm) limits remote snooping; occasional OS NFC CVEs | Join: Yes / Turn: No |
| **Online Rooms (Cloud)** | Online | Low–Moderate | Silent (Wi-Fi / Cellular) | TLS in transit (Google Cloud Firestore) | Requires Google Sign-In; room state & UIDs stored on cloud servers (not E2E) | No (host or room data shows the tiles) |
| **Encrypted Relay / Direct (`CW2:`)** | Online | Moderate (WebSocket / UDP keepalive) | Silent (Wi-Fi / Cellular) | **E2E ECDH P-256 + AES-256-GCM** | Relay cannot read moves, but sees IP/timing; zero-server Direct exposes IP to peer | Yes |
| **SMS / MMS / RCS / Messaging** | Turn Transfer (Async) | Minimal | Silent | Depends on messenger (**SMS/MMS = unencrypted**) | Carriers/SS7 can read SMS/MMS; carrier fees may apply; prefer E2E apps | No (freezes Elo) |

---

## Detailed Breakdown by Option

### 1. Pass-and-Play (This Device)
- **Power / Battery**: **Minimal.** No wireless radios, background services, or network polling are active.
- **Sound / Visibility**: **Completely silent.** Only the screen is used; an automatic privacy handoff screen hides the active rack between players.
- **Security & Past Vulnerabilities**: **Air-gapped** — zero wireless, USB, or internet attack surface. The only exposure is physical (someone glancing over a shoulder or reading the screen before handing off).
- **Privacy & Permissions**: Zero extra permissions, zero accounts, zero data leaves the device.
- **Elo & Sync**: Casual / local-only (**not Elo rated**).

### 2. Direct USB Cable (USB Accessory / USB Tethering)
- **Power / Battery**: **Low network power**, but connecting two phones via USB-C OTG / USB tethering often causes the USB host device to **supply charging current to the other phone**, draining the host's battery faster unless reverse charging is disabled in Android USB preferences.
- **Sound / Visibility**: **Completely silent** and produces **zero wireless RF emissions** (cannot be sniffed over Wi-Fi or Bluetooth).
- **Security & Past Vulnerabilities**: Eliminates wireless RF interception entirely, but introduces the **physical USB stack attack surface** (OS USB driver bugs, BadUSB/compromised cables, or unintended ADB/MTP exposure if enabled). Only connect trusted devices with trusted cables. The link uses CRC-32 framed packets without additional wire-level TLS.
- **Privacy & Permissions**: Works offline with no Google account or wireless permissions. Requires enabling USB tethering or granting the Android USB Accessory prompt.
- **Elo & Sync**: Live P2P sync with Mental Poker & Ed25519 turn signatures (**Elo eligible**).

### 3. Home Wi-Fi (LAN — Android NSD / mDNS + TCP)
- **Power / Battery**: **Moderate.** Keeps the Wi-Fi radio active, runs local mDNS (`_competitivewords._tcp.`) service discovery, and maintains direct TCP sockets.
- **Sound / Visibility**: **Silent** (Wi-Fi RF only).
- **Security & Past Vulnerabilities**:
  - **Historical Wi-Fi vulnerabilities**: Wi-Fi standards and firmware have had notable past vulnerabilities including **KRACK** (key reinstallation), **FragAttacks** (frame aggregation/fragmentation flaws), and WPA2/chipset driver CVEs. Keep your router and Android security patches updated and prefer **WPA3** when available.
  - **Local network exposure**: LAN TCP traffic in `LanSocketTransport` is **unencrypted on the local network** and mDNS broadcasts your lobby display name on the LAN. On untrusted public Wi-Fi (cafes, hotels, airports), other devices on the same subnet could sniff or spoof local traffic (ARP spoofing/MITM). **Use only on a trusted private home Wi-Fi network.**
  - Mental Poker (SRA) still prevents passive observers from learning undrawn tiles, and Ed25519 signs turns.
- **Privacy & Permissions**: No internet required and no Google Play Services needed. Exposes your local LAN IP and display name to peers on the same Wi-Fi network.
- **Elo & Sync**: Live P2P sync (**Elo eligible**).

### 4. Local Wi-Fi Web Host (Zero-Install Browser Play)
- **Power / Battery**: **High on the host device.** Runs an embedded HTTP/1.1 long-polling server (`LocalWebHostServer`) inside an Android foreground service (`LocalWebHostService`) that keeps the host awake while browsers connect. Guest devices have low-to-moderate browser battery use.
- **Sound / Visibility**: **Silent** (Wi-Fi RF only).
- **Security & Past Vulnerabilities**:
  - **Plaintext HTTP (no HTTPS/TLS)**: Because private LAN IP addresses cannot obtain public CA-signed HTTPS certificates without browser warnings, the embedded server serves **unencrypted HTTP** over your local Wi-Fi. Any attacker on the same Wi-Fi network could sniff browser traffic (including each browser player's session token and rack) or join if they discover the LAN URL.
  - Inherits all Wi-Fi protocol/firmware vulnerability considerations (KRACK, FragAttacks, untrusted public Wi-Fi). **Use strictly on a private home Wi-Fi network or personal hotspot.**
  - Host device is authoritative for browser guests (guests do not run local Mental Poker encryption).
- **Privacy & Permissions**: Guests need zero app install and zero accounts (works on iOS, Android, laptops). Host uses a foreground service notification while running.
- **Elo & Sync**: Live sync, but the host phone holds every tile, so it is **not Elo rated**.

### 5. Nearby Connections (Offline Bluetooth + Wi-Fi Direct / Hotspot)
- **Power / Battery**: **High.** Simultaneously uses Bluetooth discovery/advertising and negotiates Wi-Fi Direct / P2P hotspots to maintain a high-bandwidth offline cluster. Expect noticeably faster battery drain during long sessions.
- **Sound / Visibility**: **Silent** (Bluetooth + Wi-Fi RF).
- **Security & Past Vulnerabilities**:
  - **Historical Bluetooth & Wi-Fi vulnerabilities**: Both Bluetooth and Wi-Fi stacks have a long history of critical vulnerabilities — including **BlueBorne**, **KNOB** (key entropy downgrade), **BIAS** (impersonation), **BLESA** (BLE spoofing), **BrakTooth**, **KRACK**, and **FragAttacks**. Enabling Bluetooth and Wi-Fi Direct expands the radio attack surface to anyone in physical proximity. Keep Android security patches current and disable Bluetooth/Nearby when finished playing.
  - Google Play Services Nearby Connections encrypts its P2P channel, and Competitive Words verifies peer identity with Ed25519 signatures and Mental Poker tile encryption.
- **Privacy & Permissions**: Works with **zero internet and zero Wi-Fi router**, but requires Google Play Services and Android Bluetooth / Nearby Wi-Fi Devices (and on older Android versions, Location) permissions. Advertising broadcasts your lobby display name to nearby scanners.
- **Elo & Sync**: Live P2P sync (**Elo eligible**).

### 6. Audio / UHF Acoustic Link (Near-Ultrasonic, Audible & Phone Call Bands)
- **Power / Battery**: **Moderate to High.** Transmitting drives the device speaker at high amplitude; listening keeps the microphone active and runs continuous 44.1 kHz Goertzel DSP demodulation on the CPU (`UhfTransceiver` / `UhfAcousticModem`).
- **Sound / Human & Pet Audibility (IMPORTANT)**:
  - **Near-Ultrasonic (`18.0 – 19.44 kHz`)**: Above the hearing threshold of most older adults, **but clearly audible to many children, teenagers, young adults, and household pets (especially dogs and cats)**, where it can sound like a sharp, annoying high-pitched whine or hiss. Lower volume or avoid using it around pets and sensitive listeners.
  - **Audible Fallback (`2.76 – 4.20 kHz`)**: Loud, unmistakable high-pitched data chirps audible to everyone in the room.
  - **Phone Call Narrowband (`780 – 2,400 Hz`)**: Classic modem-like tones designed to survive cellular voice codecs (PSTN/VoLTE/AMR-NB) — clearly audible to everyone on the call and anyone nearby on speakerphone.
- **Security & Past Vulnerabilities**:
  - **Unencrypted acoustic broadcast**: Anyone within earshot (or any nearby device with a microphone, or anyone on/recording the phone call) can capture and decode the transmitted join invite or turn packet.
  - **Zero Wi-Fi/Bluetooth/Internet RF exposure** — useful in radio-restricted environments, but has physical acoustic leakage.
- **Privacy & Permissions**: Requires runtime `RECORD_AUDIO` (microphone) permission while actively listening; audio is processed strictly on-device in memory and never recorded or uploaded.
- **Elo & Sync**: Turn-by-turn acoustic transfers **freeze Elo** (joining a live transport via acoustic invite keeps Elo).

### 7. QR Code (Join Invite & Turn-by-Turn Transfer)
- **Power / Battery**: **Low.** Camera preview + ML/ZXing decoding runs briefly while scanning, and screen display uses normal backlight power while showing a code.
- **Sound / Visibility**: **Completely silent**, purely visual (line-of-sight).
- **Security & Past Vulnerabilities**:
  - **Air-gapped from wireless radios** (zero Wi-Fi, Bluetooth, NFC, or internet vulnerability surface).
  - **Visual eavesdropping**: QR payloads are **unencrypted** compressed data — anyone who can see or photograph the screen (including overhead security cameras) can read the join invite or turn snapshot. Keep screens angled privately during turn handoffs.
- **Privacy & Permissions**: Requires runtime `CAMERA` permission only when scanning. No images are stored or transmitted.
- **Elo & Sync**: Scanning a QR **Join Invite** into a live transport keeps **Elo eligible**. Turn-by-turn QR snapshot transfers **freeze Elo**.

### 8. NFC Tap (Host Card Emulation / Reader)
- **Power / Battery**: **Very Low.** NFC uses tiny short-range induction bursts only while devices are physically tapped together.
- **Sound / Visibility**: **Completely silent** (< 4 cm physical proximity).
- **Security & Past Vulnerabilities**:
  - **Physical proximity advantage**: Because devices must be within ~4 cm, remote eavesdropping is dramatically harder than Wi-Fi or Bluetooth.
  - **Hardware/OS caveats**: NFC controllers and OS NFC stacks have had occasional past security vulnerabilities (e.g., Android NFC Beam/NDEF parsing CVEs). Keep OS patches updated and turn NFC off when unused if you want minimum radio exposure. Payloads are not separately encrypted beyond physical proximity.
- **Privacy & Permissions**: Requires NFC hardware enabled on both devices (no runtime dangerous permission prompt).
- **Elo & Sync**: NFC **Join Invite** into a live transport keeps **Elo eligible**; turn-by-turn NFC transfers **freeze Elo**.

### 9. Online Rooms (Firebase Cloud)
- **Power / Battery**: **Low to Moderate.** Uses standard internet networking (efficient over Wi-Fi; higher drain on weak cellular signals) with real-time Firestore listeners and optional push notifications for async turns.
- **Sound / Visibility**: **Silent** (uses standard Wi-Fi or Cellular internet).
- **Security & Past Vulnerabilities**:
  - Traffic is encrypted in transit via **HTTPS/TLS** to Google Cloud Firestore and protected by zero-trust Firestore Security Rules.
  - **Not end-to-end encrypted against the cloud provider**: Room codes, board state, move history, and authenticated player UIDs/display names are stored on Google Cloud Firestore servers.
  - Inherits underlying Wi-Fi/cellular radio stack security.
- **Privacy & Permissions**: Requires **Google Sign-In** (Jetpack Credential Manager) and internet access. Optional `POST_NOTIFICATIONS` permission for your-turn alerts.
- **Elo & Sync**: Live & asynchronous online sync. The tiles are stored in the shared room, so it is **not Elo rated**.

### 10. Encrypted Relay Room Code & Zero-Server Direct (`CW2:`)
- **Power / Battery**: **Moderate.** Maintains a persistent TLS WebSocket connection (with 20 s keepalive pings) to the stateless relay server, or performs STUN/UDP hole-punching + direct TCP sockets in Zero-Server Direct mode.
- **Sound / Visibility**: **Silent** (Wi-Fi or Cellular internet).
- **Security & Past Vulnerabilities**:
  - **End-to-End Encrypted (`PeerChannelCrypto`)**: Uses ephemeral **ECDH (P-256 / secp256r1) + AES-256-GCM** authenticated encryption so neither the stateless relay server nor network eavesdroppers can read or tamper with moves or Mental Poker packets.
  - **Metadata & IP exposure**: In Relay Room Code mode, the signaling/relay server (and its hosting provider) can see your **IP address, room code, and message timing/size metadata**. In Zero-Server Direct (`CW2:`) mode, your **public/local IP address is shared directly with your opponent** inside the invite/reply token (and STUN servers observe your public IP).
  - Inherits underlying Wi-Fi/cellular stack security. You can point Settings → Advanced to your own self-hosted `signaling-server`.
- **Privacy & Permissions**: **No Google account required.** Requires internet access only.
- **Elo & Sync**: Live P2P sync with Mental Poker & Ed25519 turn signatures (**Elo eligible**).

### 11. SMS / MMS / RCS / Messaging Turn Transfer
- **Power / Battery**: **Minimal.** No persistent background socket, radio scan, or foreground server — power is used only briefly when sending/pasting a message.
- **Sound / Visibility**: **Silent** (standard messaging notification sound only, controlled by your OS/messenger).
- **Security & Past Vulnerabilities**:
  - **SMS & MMS are NOT end-to-end encrypted**: Plain SMS/MMS messages are readable by mobile carriers, SMS aggregators, law-enforcement wiretaps, and are historically vulnerable to **SS7/Diameter network interception** and **SIM-swapping**.
  - **Prefer E2E-encrypted apps**: Because Competitive Words hands off turn codes via Android's standard Share Sheet / Copy-Paste, you can send the turn code through an end-to-end encrypted messenger (e.g., Signal or E2E RCS) instead of plain SMS.
  - **Clipboard note**: If you enable *Auto-import turn codes from clipboard* in Settings, the app inspects clipboard text on resume for `CWT3:` turn headers only (leave disabled if you prefer strict clipboard isolation).
- **Privacy & Permissions**: **Zero SMS permissions requested** (uses zero-permission Android Share Sheet). Carrier SMS/MMS charges may apply when sending via cellular texting.
- **Elo & Sync**: Turn-by-turn manual transfer **freezes Elo**.

---

## General Security, Power & Fairness Best Practices

1. **Keep Android & Router Firmware Updated**: Historical Bluetooth (BlueBorne, KNOB, BIAS, BLESA), Wi-Fi (KRACK, FragAttacks), and NFC vulnerabilities are mitigated primarily through OS and chipset security patches.
2. **Turn Off Unused Radios**: When playing offline via Pass-and-Play, QR, or Direct USB, turning off Wi-Fi/Bluetooth/NFC both saves battery and eliminates wireless attack surfaces.
3. **Avoid Public Wi-Fi for Local LAN / Web Host**: Plaintext LAN TCP and Local Web Host HTTP are designed for **trusted private home networks or personal hotspots** — never untrusted public Wi-Fi.
4. **Be Mindful of Acoustics Around Kids & Pets**: Near-ultrasonic `18–19.4 kHz` audio is often audible to younger ears and pets even when adults hear nothing.
5. **Mid-Game Sync Switching**: Players in non-same-device matches can switch live transports mid-game without resetting the board or Mental Poker keys; switching to an offline turn-by-turn transfer (SMS/QR/NFC/Audio) freezes Elo for that match.
