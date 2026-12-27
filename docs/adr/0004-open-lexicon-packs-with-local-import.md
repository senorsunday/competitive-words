---
status: accepted
---
# Open-License Lexicon Packs with Local Official-List Import

Proprietary tournament crossword word lists are copyrighted and require commercial licensing, and bundling all major languages in the APK would bloat install size. We bundle an open-license English Lexicon, host CI-built compressed open-license Lexicon Packs for major languages as static downloads via GitHub Releases/Pages (cached offline once downloaded), and allow players to import local word-list files (`.txt` or compiled `.dawg`) for user-owned lexicons. User-imported lists are never redistributed by the app; peers verify identical Lexicon Packs strictly by SHA-256 checksum in the Lobby before a Match begins.

**Update, December 2026:** the app now bundles full open-license lists for every supported language, not only English. Compressed, the 15 packs add about 8 MB, which was judged worth it for games that work offline from the first start. The rules on licenses stay: permissive sources only, listed in `THIRD_PARTY_LICENSES.md`, and no copyleft or tournament lists.
