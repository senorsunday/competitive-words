# Third-Party Licenses & Attributions

Competitive Words uses only permissive open-source software, open fonts, public-domain / permissive word lists, and properly attributed open-content definitions. A complete audit of all 195 direct and transitive `releaseRuntimeClasspath` artifacts confirmed **zero GPL, LGPL, AGPL, SSPL, CC-NC, or CC-ND dependencies** and **zero copyrighted proprietary tournament word lists** are bundled.

Complete verbatim license texts and mandatory redistribution notices are also packaged directly inside the distributed Android APK under `app/src/main/assets/licenses/` and can be viewed offline inside the app via **Settings → Open-Source & Data Licenses**:

- `app/src/main/assets/licenses/OFL-1.1.txt` — SIL Open Font License 1.1 & embedded font copyright headers
- `app/src/main/assets/licenses/SCOWL-COPYRIGHT.txt` — ENABLE1, SCOWL, verbatim UKACD notice, 12Dicts/Moby, CC0 1.0, and Wiktionary CC BY-SA 4.0 notices
- `app/src/main/assets/licenses/WORD-LISTS.txt` — Sources and notices of the word lists for the other 15 bundled packs (Apache 2.0, CC BY, CC0, BSD, MIT)
- `app/src/main/assets/licenses/APACHE-2.0.txt` — Full official Apache License, Version 2.0 text and component attributions
- `app/src/main/assets/licenses/BSD-MIT-MPL-NOTICES.txt` — BSD 2-Clause, BSD 3-Clause (including elected Meta Zstandard, Protobuf JavaLite, RE2J, CameraX libyuv), MIT, OkHttp Mozilla Public Suffix List (MPL-2.0), Google SDK Terms, and Trademark Independence Notice

---

## 1. Bundled Word Lists & Definitions

### ENABLE1 English Word List (Public Domain)
- **Asset:** `app/src/main/assets/lexicons/en-open.lex`
- **License:** Public Domain (Enhanced North American Benchmark Lexicon, released into the public domain by Alan Beale and M. Cooper, 1997).
- **Notes:** Supplemented with 36 everyday modern public-vocabulary words (excluding trademarked terms) and familiarity ranks derived from SCOWL.

### SCOWL (Spell Checker Oriented Word Lists) & UKACD — Word Familiarity Ranks
- **License:** MIT-like permissive license (Kevin Atkinson, `http://wordlist.aspell.net/`).
- **Copyright:** Copyright 2000–2020 by Kevin Atkinson. Permission to use, copy, modify, distribute, and sell this software and its documentation for any purpose is hereby granted without fee, provided that the above copyright notice appear in all copies and that both that copyright notice and this permission notice appear in supporting documentation.
- **UKACD Component Notice (included verbatim per upstream terms):**
  > Copyright (c) J Ross Beresford 1993-1999. All Rights Reserved. The following restriction is placed on the use of this publication: if the UK Advanced Cryptics Dictionary is used in a software package or redistributed in any form, the copyright notice must be reproduced in full.
- **Additional SCOWL Public-Domain Inputs:** 12Dicts word lists (Alan Beale, Public Domain) and Moby Words (Grady Ward, Public Domain).

### Word Lists for the Other Languages
- **Assets:** `app/src/main/assets/lexicons/*-starter.lex` (15 packs), built by `scripts/build-world-lexicons.py`. Full notices are in `app/src/main/assets/licenses/WORD-LISTS.txt`. All sources were modified.

| Pack | Bundled sources | License |
|---|---|---|
| Spanish, French, Italian | Android keyboard word lists (AOSP LatinIME); Google Books Ngrams 2020 | Apache 2.0; CC BY 3.0 |
| Portuguese, Swedish, Greek | Android keyboard word lists (AOSP LatinIME) | Apache 2.0 |
| German | `enz/german-wordlist` | CC0 1.0 |
| Dutch | OpenTaal word list | BSD 3-Clause (elected; also CC BY 3.0) |
| Polish | Morfologik / PoliMorf 2.1, Copyright (c) 2016 Marcin Miłkowski | BSD 2-Clause |
| Russian | Russian spelling dictionary, Copyright (c) 1997-2008 Alexander I. Lebedev | BSD-style |
| Ukrainian | UA-GEC (Grammarly); Mozilla Common Voice sentences | CC BY 4.0; CC0 1.0 |
| Mandarin (pinyin, characters) | AOSP PinyinIME dictionary; jieba, Copyright (c) 2013 Sun Junyi | Apache 2.0; MIT |
| Cantonese (Jyutping, characters) | rime-cantonese (CanCLID) | CC BY 4.0 |

- **Familiarity ranks:** German, Dutch, Polish and Russian ranks also use the AOSP LatinIME lists (Apache 2.0).
- **Our own words:** the original starter lists and the additions in `scripts/world-lexicons/` are dedicated under CC0 1.0.
- **Word checks:** Hunspell spelling dictionaries for Spanish, French, Italian, Portuguese, Swedish, Greek and Ukrainian were used only as a reference to remove entries that are not words. None of their files or word lists are bundled.

### Built-in Offline Glossary
- **Source:** `core/src/main/kotlin/com/competitivewords/core/lexicon/WordGlossary.kt`
- **License:** Original short educational glosses dedicated under Creative Commons Zero 1.0 Universal (CC0 1.0 Public Domain) — `https://creativecommons.org/publicdomain/zero/1.0/`.

### Live Online Word Definitions — Wiktionary (CC BY-SA 4.0)
- **Source:** Wikimedia REST API (`https://<lang>.wiktionary.org/api/rest_v1/page/definition/<word>`)
- **License:** Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0) — `https://creativecommons.org/licenses/by-sa/4.0/`
- **In-App Attribution & Compliance:**
  - Displays Wiktionary contributor credit (`<LANG> Wiktionary contributors (CC BY-SA 4.0 · plain-text excerpt)`) indicating HTML-to-plain-text adaptation.
  - Provides direct clickable links to both the originating Wiktionary article URL (for full contributor revision history) and the CC BY-SA 4.0 license deed.
  - Sends a Wikimedia User-Agent Policy-compliant `User-Agent` header identifying the app and project contact URL.

---

## 2. Bundled Fonts

Both bundled TrueType fonts were inspected directly via their embedded OpenType `name` tables. Neither declares a Reserved Font Name (RFN), and the verbatim SIL OFL 1.1 license text and copyright notices are bundled in `app/src/main/assets/licenses/OFL-1.1.txt`.

### Fraunces
- **Asset:** `app/src/main/res/font/fraunces.ttf`
- **Embedded Copyright:** `Copyright 2020 The Fraunces Project Authors (github.com/undercasetype/Fraunces)`
- **License:** SIL Open Font License, Version 1.1 (OFL-1.1).

### Plus Jakarta Sans
- **Asset:** `app/src/main/res/font/plus_jakarta_sans.ttf`
- **Embedded Copyright:** `Copyright 2020 The Plus Jakarta Sans Project Authors (https://github.com/tokotype/PlusJakartaSans)`
- **License:** SIL Open Font License, Version 1.1 (OFL-1.1).

---

## 3. Third-Party Software Libraries (Full Release Runtime Audit)

### BSD 2-Clause & BSD 3-Clause Libraries
- **Zstd-JNI (`com.github.luben:zstd-jni:1.5.6-7`):** BSD 2-Clause License — Copyright (c) 2015–present, Luben Karavelov.
- **Zstandard (`zstd`, bundled native code inside Zstd-JNI):** Dual-licensed under BSD 3-Clause and GPLv2; **Competitive Words explicitly elects the BSD 3-Clause License** — Copyright (c) Meta Platforms, Inc. and affiliates.
- **Protocol Buffers JavaLite (`com.google.protobuf:protobuf-javalite:4.36.1`, `androidx.datastore:datastore-preferences-external-protobuf:1.1.7`):** BSD 3-Clause License — Copyright 2008 Google Inc.
- **RE2/J (`com.google.re2j:re2j:1.6`, transitive via Firebase/gRPC):** Go / BSD 3-Clause License — Copyright (c) 2009 The Go Authors.
- **LibYuv (native component inside `androidx.camera:camera-core:1.5.0`):** BSD 3-Clause License — Copyright 2011 The LibYuv Project Authors.

### MIT License Libraries
- **Animal Sniffer Annotations (`org.codehaus.mojo:animal-sniffer-annotations:1.27`, transitive via Guava):** MIT License — Copyright (c) 2009 codehaus.org.

### Mozilla Public License 2.0 (MPL-2.0) Embedded Data
- **Mozilla Public Suffix List (`okhttp3/internal/publicsuffix/publicsuffixes.gz`, bundled in `com.squareup.okhttp3:okhttp:4.12.0`):** MPL-2.0 — Mozilla Foundation / Public Suffix List contributors. Unmodified upstream source available at `https://publicsuffix.org/list/public_suffix_list.dat`.

### Apache License, Version 2.0 Libraries & Assets (167 Artifacts)
- **AndroidX & Jetpack** (Compose, Material 3, Navigation, CameraX, DataStore, WorkManager, Credentials, Core, Lifecycle, Activity, Graphics, ProfileInstaller) — Copyright The Android Open Source Project.
- **Google Material Design Icons** (vector path subset in `app/src/main/kotlin/com/competitivewords/app/ui/AppIcons.kt` and `material-icons-core`) — Copyright Google LLC.
- **Kotlin Standard Library, Coroutines & Serialization** — Copyright JetBrains s.r.o. and Kotlin contributors.
- **Firebase Android SDK** (Auth, Firestore, Common, AppCheck Interop, Installations, Datatransport) — Copyright Google LLC.
- **OkHttp & Okio** (`com.squareup.okhttp3`, `com.squareup.okio`) — Copyright Square, Inc.
- **ZXing Core** (`com.google.zxing:core`) — Copyright ZXing Authors.
- **gRPC Java, Guava, Gson, AutoValue, ErrorProne, J2ObjC, JSR-305, JSpecify, PerfMark, javax.inject, JetBrains Annotations** — Apache License, Version 2.0.

### Google Proprietary Android SDKs (Standard Distribution Terms)
- **Google Play Services** (`play-services-auth`, `play-services-nearby`, `play-services-games-v2`, `play-services-base`, `play-services-tasks`, `googleid`, `recaptcha`) — Governed by the Android Software Development Kit License Agreement.
- **Google Play Core (`com.google.android.play:core-common`) & Play Integrity (`com.google.android.play:integrity`)** — Governed by the Play Core Software Development Kit Terms of Service and Play Integrity API Terms of Service.

### Local Web Host & Signaling Server
- **`app/src/main/assets/web/index.html`:** Self-contained HTML/CSS/JS using only system fonts with zero external CDN resources or third-party scripts.
- **`signaling-server/`:** Go standard library only (`go.mod` contains zero third-party module dependencies).

---

## 4. Trademark & Independence Disclaimer

Competitive Words is an independent crossword board game and is not affiliated with, sponsored by, authorized by, or endorsed by Hasbro, Inc., Mattel, Inc., JW Spear & Sons Ltd., Zynga Inc., Merriam-Webster, Inc., NASPA, WESPA, Collins, or any other third-party game publisher or trademark holder. All third-party product names, logos, and trademarks remain the property of their respective owners.
