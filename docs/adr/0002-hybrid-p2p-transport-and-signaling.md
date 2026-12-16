---
status: accepted
---
# Hybrid P2P Transport with Default CI-Deployed Signaling Server

Multiplayer must work both offline in the same room and remotely across the internet without requiring a central game server. We abstract peer messaging behind a common transport layer backed by Google Nearby Connections (offline Bluetooth/Wi-Fi Direct), LAN NSD + TCP sockets (same Wi-Fi, no Play Services required), and, over the internet, an encrypted WebSocket relay plus a custom STUN/UDP/TCP direct link (not WebRTC). For internet rooms, the repo includes a stateless Go WebSocket relay (with a Dockerfile and GitHub Actions CI for tests, GHCR container builds, and deployment) handling ephemeral 6-character Room Codes as the default 1-step experience, alongside a built-in zero-server QR/invite-answer fallback and user-configurable signaling and STUN/TURN URLs.

## Consequences

- In Room Code matches, the relay server carries end-to-end encrypted gameplay messages for the whole match whenever no direct session is active. Operators should treat it as part of the gameplay path, not a signaling-only service. The server cannot read the payloads.
- Zero-server `CW2:` invites connect directly over TCP or UDP hole punching, with public STUN servers used only to discover endpoints.
- If the default signaling server is unreachable, players can still connect over the internet via the zero-server QR/text exchange or switch to any self-hosted instance.
