---
status: accepted
---
# Open-License Lexicon Packs with Local Official-List Import

Proprietary tournament crossword word lists are copyrighted and require commercial licensing, and bundling all major languages in the APK would bloat install size. We bundle an open-license English Lexicon, host CI-built compressed open-license Lexicon Packs for major languages as static downloads via GitHub Releases/Pages (cached offline once downloaded), and allow players to import local word-list files (`.txt` or compiled `.dawg`) for user-owned lexicons. User-imported lists are never redistributed by the app; peers verify identical Lexicon Packs strictly by SHA-256 checksum in the Lobby before a Match begins.
