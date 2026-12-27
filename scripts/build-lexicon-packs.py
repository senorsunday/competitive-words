#!/usr/bin/env python3
"""
Builds compressed open-license Lexicon Packs and a static manifest.json with SHA-256
checksums for hosting on GitHub Releases / GitHub Pages (ADR-0004).

Sources: strictly permissive open-license wordlists only (Public Domain, CC0, MIT-like SCOWL, MIT,
BSD, Apache 2.0, CC BY, or original curated lists; see THIRD_PARTY_LICENSES.md).
Never bundles copyleft (GPL/LGPL) or copyrighted tournament lists.
"""
import gzip
import hashlib
import json
import os
import shutil
import sys
import unicodedata
from pathlib import Path

LANGUAGE_NORMALIZERS = {
    "en": ("English (Open)", True, set()),
    "es": ("Español (Open)", True, {"Ñ"}),
    "fr": ("Français (Open)", True, set()),
    "de": ("Deutsch (Open)", True, {"Ä", "Ö", "Ü"}),
    "it": ("Italiano (Open)", True, set()),
    "pt": ("Português (Open)", True, {"Ç"}),
    "nl": ("Nederlands (Open)", True, set()),
    "pl": ("Polski (Open)", False, set()),
    "sv": ("Svenska (Open)", True, {"Å", "Ä", "Ö"}),
    "ru": ("Русский (Open)", False, set()),
    "el": ("Ελληνικά (Open)", True, set()),
    "uk": ("Українська (Open)", False, set()),
    "zh-pinyin": ("普通话 · 拼音 (Open)", True, {"Ü"}),
    "zh-hanzi": ("普通话 · 汉字 (Open)", False, set()),
    "yue-jyutping": ("粵語 · 粵拼 (Open)", True, set()),
    "yue-hanzi": ("粵語 · 漢字 (Open)", False, set()),
}

PINYIN_TONED_U_UMLAUT = {"Ǖ", "Ǘ", "Ǚ", "Ǜ"}


def normalize_word(raw: str, strip_accents: bool, preserved: set[str]) -> str:
    upper = raw.strip().upper()
    if not strip_accents:
        return upper
    preserve_u_umlaut = "Ü" in preserved
    out = []
    for ch in upper:
        if preserve_u_umlaut and ch in PINYIN_TONED_U_UMLAUT:
            out.append("Ü")
        elif ch in preserved:
            out.append(ch)
        else:
            for dc in unicodedata.normalize("NFD", ch):
                if unicodedata.category(dc) != "Mn":
                    out.append(dc)
    return "".join(out)


def detect_lang_code(filename: str) -> str:
    stem = filename.lower()
    for suffix in (".txt.gz", ".lex", ".txt"):
        if stem.endswith(suffix):
            stem = stem[: -len(suffix)]
            break
    for known in sorted(LANGUAGE_NORMALIZERS.keys(), key=len, reverse=True):
        if stem == known or stem.startswith(f"{known}-"):
            return known
    return stem.split("-")[0].split(".")[0]


MAX_WORD_LENGTH = 64


def utf16_len(text: str) -> int:
    """Length in UTF-16 code units, matching Kotlin's String.length."""
    return len(text.encode("utf-16-le")) // 2


def build_packs(source_dir: Path, out_dir: Path, base_url: str) -> None:
    # Check the sources before touching the output, so a typo cannot replace manifest.json with an empty list.
    if not source_dir.is_dir():
        raise SystemExit(f"Source directory not found: {source_dir}")
    candidates = sorted(source_dir.glob("*.lex")) + sorted(source_dir.glob("*.txt.gz")) + sorted(source_dir.glob("*.txt"))
    if not candidates:
        raise SystemExit(f"No .lex, .txt.gz or .txt word lists in {source_dir}; leaving existing output unchanged")
    out_dir.mkdir(parents=True, exist_ok=True)
    packs = []
    seen_langs: set[str] = set()
    for src_path in candidates:
        lang_code = detect_lang_code(src_path.name)
        if lang_code in seen_langs:
            continue
        seen_langs.add(lang_code)
        display, strip_accents, preserved = LANGUAGE_NORMALIZERS.get(
            lang_code, (lang_code.upper(), True, set())
        )
        words = set()
        raw_text = (
            gzip.open(src_path, "rt", encoding="utf-8").read()
            if src_path.name.endswith((".gz", ".lex"))
            else src_path.read_text(encoding="utf-8")
        )
        for line in raw_text.splitlines():
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            raw_word = line.split()[0]
            # Mirror the app's limits (LexiconEngine.MAX_WORD_LENGTH, measured in UTF-16 code units) so the
            # app's checksum of the parsed pack matches the manifest.
            if utf16_len(raw_word) > MAX_WORD_LENGTH * 2:
                continue
            token = normalize_word(raw_word, strip_accents, preserved)
            if 2 <= utf16_len(token) <= MAX_WORD_LENGTH and token.isalpha():
                words.add(token)

        # Kotlin sorts strings by UTF-16 code units; sort the same way so the checksum matches
        # when the app re-sorts (supplementary characters order differently from code points).
        sorted_words = sorted(words, key=lambda w: w.encode("utf-16-be"))
        canonical_bytes = "\n".join(sorted_words).encode("utf-8")
        sha256 = hashlib.sha256(canonical_bytes).hexdigest()

        pack_id = f"{lang_code}-open"
        gz_name = f"{pack_id}.txt.gz"
        gz_path = out_dir / gz_name
        with gzip.open(gz_path, "wb", compresslevel=9) as f:
            f.write(canonical_bytes)

        packs.append({
            "id": pack_id,
            "languageCode": lang_code,
            "displayName": display,
            "url": f"{base_url.rstrip('/')}/{gz_name}",
            "sha256": sha256,
            "wordCount": len(sorted_words),
        })

    # The licenses of the word lists ask for their notices to travel with them.
    for notice in ("WORD-LISTS.txt", "SCOWL-COPYRIGHT.txt", "APACHE-2.0.txt"):
        notice_path = source_dir.parent / "licenses" / notice
        if notice_path.exists():
            shutil.copy(notice_path, out_dir / notice)

    manifest = {"version": 1, "packs": packs}
    (out_dir / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(f"Built {len(packs)} open-license Lexicon Pack(s) into {out_dir}")


if __name__ == "__main__":
    src = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("app/src/main/assets/lexicons")
    dst = Path(sys.argv[2]) if len(sys.argv) > 2 else Path("out/lexicon-packs")
    url = sys.argv[3] if len(sys.argv) > 3 else "https://senorsunday.github.io/competitive-words/lexicons"
    build_packs(src, dst, url)
