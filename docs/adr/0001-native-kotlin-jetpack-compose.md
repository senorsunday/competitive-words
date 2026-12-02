---
status: accepted
---
# Native Kotlin and Jetpack Compose with Pure-Kotlin Core Engine

Competitive Words targets Android with deep local/remote P2P networking and a zoomable 4×4–100×100 interactive board. We chose native Kotlin and Jetpack Compose for the Android app, with all game rules, cryptography, and AI isolated in a pure-Kotlin core module, rather than a cross-platform framework like Flutter. This gives direct access to Android P2P APIs (Nearby Connections, NSD, WebRTC) and smooth custom Canvas rendering while keeping the core engine JVM-testable and reusable if another platform is ever targeted.

## Considered Options

- **Flutter**: Single UI codebase for Android and iOS, but requires native Kotlin platform channels for Android P2P transports anyway.
- **Native Kotlin + Jetpack Compose (chosen)**: First-class Android P2P and Canvas support; UI is Android-only unless a separate UI is built later on top of the shared core engine.
