# Third-Party Licenses & Attributions

Competitive Words uses only permissive open-source software, open fonts, public-domain / permissive word lists, and properly attributed open-content definitions. No GPL/AGPL/LGPL copyleft dependencies or copyrighted proprietary tournament word lists are bundled.

---

## 1. Bundled Word Lists & Definitions

### ENABLE1 English Word List (Public Domain)
- **Asset:** `app/src/main/assets/lexicons/en-open.lex`
- **License:** Public Domain (Enhanced North American Benchmark Lexicon, released into the public domain by Alan Beale and M. Cooper, 1997).
- **Notes:** Supplemented with standard modern public vocabulary and familiarity ranks from SCOWL.

### SCOWL (Spell Checker Oriented Word Lists) — Word Familiarity Ranks
- **License:** MIT-like permissive license (Kevin Atkinson, http://wordlist.aspell.net/).
- **Copyright:** Copyright 2000–2020 by Kevin Atkinson. Permission to use, copy, modify, distribute, and sell this software and its documentation for any purpose is hereby granted without fee, provided that the above copyright notice appear in all copies and that both that copyright notice and this permission notice appear in supporting documentation.

### Multilingual Starter Lexicons
- **Assets:** `app/src/main/assets/lexicons/*-starter.lex`
- **License:** Original curated public-vocabulary starter lists authored for Competitive Words.

### Live Online Word Definitions — Wiktionary
- **Source:** Wikimedia REST API (`https://<lang>.wiktionary.org/api/rest_v1/page/definition/<word>`)
- **License:** Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0) — https://creativecommons.org/licenses/by-sa/4.0/
- **Attribution:** Displayed inline alongside every fetched definition with source credit to Wiktionary contributors. Offline tactical glosses for short words are original public educational summaries.

---

## 2. Bundled Fonts

### Fraunces
- **Asset:** `app/src/main/res/font/fraunces.ttf`
- **Copyright:** Copyright 2020 The Fraunces Project Authors (Undercase Type).
- **License:** SIL Open Font License, Version 1.1 (OFL-1.1).

### Plus Jakarta Sans
- **Asset:** `app/src/main/res/font/plus_jakarta_sans.ttf`
- **Copyright:** Copyright 2020 The Plus Jakarta Sans Project Authors (Tokotype).
- **License:** SIL Open Font License, Version 1.1 (OFL-1.1).

---

## 3. Third-Party Software Libraries

### Zstd-JNI (`com.github.luben:zstd-jni`)
- **Copyright:** Copyright (c) 2015–present, Luben Karavelov / Meta Platforms, Inc. (Zstandard).
- **License:** BSD 2-Clause License.

### ZXing Core (`com.google.zxing:core`)
- **Copyright:** Copyright (c) 2007–present, ZXing Authors.
- **License:** Apache License, Version 2.0.

### OkHttp (`com.squareup.okhttp3:okhttp`)
- **Copyright:** Copyright (c) 2019–present, Square, Inc.
- **License:** Apache License, Version 2.0.

### Kotlin Standard Library, Coroutines & Serialization
- **Copyright:** Copyright (c) 2010–present, JetBrains s.r.o. and Kotlin Programming Language contributors.
- **License:** Apache License, Version 2.0.

### AndroidX & Jetpack (Compose, Material 3, Navigation, CameraX, Core, Lifecycle)
- **Copyright:** Copyright (c) The Android Open Source Project.
- **License:** Apache License, Version 2.0.

### Firebase Android SDK & Google Play Services
- **Copyright:** Copyright (c) Google LLC.
- **License:** Firebase Android SDK under Apache License, Version 2.0; Google Play Services under Google APIs Terms of Service.
