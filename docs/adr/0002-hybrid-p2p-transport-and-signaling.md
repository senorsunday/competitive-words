---
status: accepted
---
# Hybrid P2P Transport with Default CI-Deployed Signaling Server

Multiplayer must work both offline in the same room and remotely across the internet without requiring a central game server. We abstract peer messaging behind a common transport layer backed by Google Nearby Connections (offline Bluetooth/Wi-Fi Direct), LAN NSD + TCP sockets (same Wi-Fi, no Play Services required), and WebRTC DataChannels (internet). For WebRTC signaling, the repo includes a stateless Go WebSocket relay (with a Dockerfile and GitHub Actions CI for tests, GHCR container builds, and deployment) handling ephemeral 6-character Room Codes as the default 1-step experience, alongside a built-in zero-server QR/invite-answer fallback and user-configurable signaling and STUN/TURN URLs.

## Consequences

- Gameplay traffic never routes through the signaling server once WebRTC peers connect (except optional user-configured TURN relays for strict NATs).
- If the default signaling server is unreachable, players can still connect over the internet via the zero-server QR/text exchange or switch to any self-hosted instance.
