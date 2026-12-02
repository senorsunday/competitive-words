---
status: accepted
---
# Local Ed25519 Keypair Player Identity

Competitive Words has no central accounts backend and must work offline as well as over internet P2P. Each installation generates a local Ed25519 keypair paired with an editable display name and avatar badge as its Player Profile, used to sign every Turn in the Match log and identify returning peers for pause/resume and head-to-head stats.

## Considered Options

- **Central Account / Google Play Games Sign-In**: Enables automatic cross-device cloud sync, but adds server/Play Services lock-in and breaks fully offline/de-Googled usage.
- **Local Ed25519 Keypair (chosen)**: Zero backend dependency, cryptographic Turn signatures, and works offline; profile/history backup across devices requires explicit local export if added later.
