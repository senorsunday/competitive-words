#!/usr/bin/env python3
"""
Builds the bundled open-license English Lexicon asset (`en-open.lex`, gzip)
from the full public-domain ENABLE1 word list (172,823 words, covering standard
English plurals, verb inflections, comparative/superlative forms, and derivations)
plus a small supplement of standard modern English words (such as QI, ZA, OK, ZEN,
APP/APPS, EMAIL/EMAILS, BLOG/BLOGS, MEME/MEMES).

Word familiarity ranks (used by the AI Player difficulty levels so that easy
computers only play everyday words) come from SCOWL size levels
(http://wordlist.aspell.net, MIT-like license). Every word in the same SCOWL
level shares one rank equal to the number of words at or below that level, so
the rank reads as "roughly how many words a person must know to know this one":

  SCOWL 10 -> ~4,000   SCOWL 20 -> ~11,000   SCOWL 35 -> ~40,000
  SCOWL 50 -> ~62,000  SCOWL 70 -> ~104,000  SCOWL 80 -> ~170,000

Words not in SCOWL are left unranked (the loader gives them one shared tail rank).

Usage:
  python3 scripts/fetch-enable-lexicon.py [out_path] [--enable1 path] [--scowl-final dir]
  # Re-rank the existing bundled asset without downloading ENABLE1 again:
  python3 scripts/fetch-enable-lexicon.py --from-existing app/src/main/assets/lexicons/en-open.lex \\
      --scowl-final /path/to/wordlist/scowl/final

To produce `scowl/final`, download https://github.com/en-wl/wordlist and run `make`.
"""
import argparse
import gzip
import hashlib
import re
import urllib.request
from pathlib import Path

ENABLE1_URL = "https://raw.githubusercontent.com/dolph/dictionary/master/enable1.txt"
ENABLE1_SHA256 = "3f16130220645692ed49c7134e24a18504c2ca55b3c012f7290e3e77c63b1a89"
POPULAR_URL = "https://raw.githubusercontent.com/dolph/dictionary/master/popular.txt"

# SCOWL word-list categories that contain plain lowercase dictionary words (no proper nouns/abbreviations)
SCOWL_CATEGORIES = (
    "english-words", "american-words", "variant_1-words",
    "british-words", "canadian-words", "british_z-words",
)


def load_scowl_levels(final_dir: Path, vocabulary: set[str]) -> dict[str, int]:
    """Returns WORD -> lowest SCOWL size level (10..95) for every vocabulary word found in SCOWL."""
    levels: dict[str, int] = {}
    for category in SCOWL_CATEGORIES:
        for path in sorted(final_dir.glob(f"{category}.*")):
            suffix = path.name.rsplit(".", 1)[1]
            if not suffix.isdigit():
                continue
            level = int(suffix)
            for raw in path.read_text(encoding="latin-1").splitlines():
                w = raw.strip()
                if not re.fullmatch(r"[a-z]+", w):
                    continue
                upper = w.upper()
                if upper in vocabulary and level < levels.get(upper, 1_000):
                    levels[upper] = level
    return levels


def familiarity_ranks_from_levels(levels: dict[str, int]) -> dict[str, int]:
    """All words in one SCOWL level share a rank = cumulative count of words at or below that level."""
    counts: dict[int, int] = {}
    for lvl in levels.values():
        counts[lvl] = counts.get(lvl, 0) + 1
    cumulative = 0
    rank_for_level: dict[int, int] = {}
    for lvl in sorted(counts):
        cumulative += counts[lvl]
        rank_for_level[lvl] = cumulative
    return {w: rank_for_level[lvl] for w, lvl in levels.items()}

# Common modern English words (post-1997 ENABLE1) included in our bundled English dictionary
MODERN_ENGLISH_SUPPLEMENT = {
    "DA", "EW", "FE", "GI", "KI", "OI", "OK", "PO", "QI", "TE", "ZA", "ZE",
    "APP", "APPS", "BLOG", "BLOGS", "BLOGGED", "BLOGGING", "BLOGGER", "BLOGGERS",
    "EMAIL", "EMAILS", "EMAILED", "EMAILING",
    "MEME", "MEMES", "PODCAST", "PODCASTS", "SELFIE", "SELFIES",
    "SPAM", "SPAMS", "SPAMMED", "SPAMMING",
    "TECH", "ZEN", "SOBA", "UDON", "ZINE", "ZINES",
}

# Non-standard or trademarked exclusions removed from the bundled English list
NON_STANDARD_WORD_EXCLUSIONS = {
    "WIFI",
    "ALNICOES", "BIRDSHOTS", "BUCKSHOTS", "COULISES",
    "EMF", "EMFS", "HAFIS", "NUMINOUSES",
}

REQUIRED_SAMPLE_WORDS = {
    "CANES", "CANE", "CANED", "CANING",
    "CATS", "CITIES", "BOXES", "WALKED", "WALKING",
    "PLAYED", "PLAYING", "PLAYER", "PLAYERS",
    "QUICKLY", "QUICKER", "QUICKEST",
    "HAPPILY", "HAPPINESS", "LARGER", "LARGEST", "REPLAYED", "QUARTZ",
    "QI", "ZA", "XI", "JO", "OX", "EX", "OK",
    "CHARACTERIZATION", "ELECTROENCEPHALOGRAPH",
}


def download(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "competitive-words-ci/1.0"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return resp.read()


RANK_CONTRACT_WORDS = ("CATS", "QUARTZ", "ZYZZYVA")


def main() -> None:
    parser = argparse.ArgumentParser(description="Build compressed ENABLE1 English lexicon asset")
    parser.add_argument(
        "out_path",
        nargs="?",
        default="app/src/main/assets/lexicons/en-open.lex",
        help="Output gzip-compressed .lex asset path",
    )
    parser.add_argument("--enable1", type=Path, default=None, help="Local enable1.txt file (optional)")
    parser.add_argument(
        "--from-existing",
        type=Path,
        default=None,
        help="Reuse the word set of an existing gzip .lex asset instead of downloading ENABLE1 (re-rank only)",
    )
    parser.add_argument(
        "--scowl-final",
        type=Path,
        default=None,
        help="SCOWL 'scowl/final' directory used for word familiarity ranks (recommended)",
    )
    parser.add_argument("--popular", type=Path, default=None, help="Local popular.txt file (fallback when no SCOWL)")
    parser.add_argument(
        "--intersect-official",
        type=Path,
        default=None,
        help="Optional local custom word list (.txt, one word per line) to intersect against",
    )
    parser.add_argument(
        "--allow-coarse-ranks",
        action="store_true",
        help="Write the asset even when the ranks fail the bundled-asset contract (CATS < QUARTZ < ZYZZYVA)",
    )
    args = parser.parse_args()

    out_path = Path(args.out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    seen: set[str] = set()
    if args.from_existing is not None:
        with gzip.open(args.from_existing, "rt", encoding="utf-8") as f:
            for line in f:
                parts = line.split()
                if parts and parts[0].isalpha() and len(parts[0]) >= 2:
                    seen.add(parts[0].upper())
        print(f"Loaded {len(seen):,} words from existing asset {args.from_existing}")
    else:
        if args.enable1 is not None:
            enable_bytes = args.enable1.read_bytes()
        else:
            print(f"Downloading public-domain ENABLE1 from {ENABLE1_URL}...")
            enable_bytes = download(ENABLE1_URL)

        actual_sha = hashlib.sha256(enable_bytes).hexdigest()
        if actual_sha != ENABLE1_SHA256:
            raise SystemExit(f"ENABLE1 SHA-256 mismatch! expected={ENABLE1_SHA256} actual={actual_sha}")

        for line in enable_bytes.decode("utf-8").splitlines():
            w = line.strip().upper()
            if len(w) >= 2 and w.isalpha():
                seen.add(w)
        seen.update(MODERN_ENGLISH_SUPPLEMENT)
        seen.difference_update(NON_STANDARD_WORD_EXCLUSIONS)

    if args.intersect_official is not None:
        official_words = {
            line.strip().split()[0].upper()
            for line in args.intersect_official.read_text(encoding="utf-8").splitlines()
            if line.strip() and line.strip().split()[0].isalpha()
        }
        before = len(seen)
        seen.intersection_update(official_words)
        print(
            f"Intersected with {args.intersect_official} ({len(official_words):,} official words): "
            f"{before:,} -> {len(seen):,} words (removed {before - len(seen):,})"
        )

    missing = REQUIRED_SAMPLE_WORDS - seen
    if missing:
        raise SystemExit(f"ENABLE1 verification failed; missing expected words: {sorted(missing)}")

    familiarity: dict[str, int] = {}
    if args.scowl_final is not None:
        levels = load_scowl_levels(args.scowl_final, seen)
        familiarity = familiarity_ranks_from_levels(levels)
        for lvl, rank in sorted({lvl: familiarity[w] for w, lvl in levels.items()}.items()):
            print(f"  SCOWL level {lvl:>2}: words known at this level = {rank:,}")
    else:
        # popular.txt is alphabetical (not frequency ordered), so treat it as one "common words" bucket
        try:
            if args.popular is not None:
                pop_bytes = args.popular.read_bytes()
            else:
                print(f"Downloading common-word list from {POPULAR_URL}...")
                pop_bytes = download(POPULAR_URL)
            popular = {
                line.strip().upper() for line in pop_bytes.decode("utf-8").splitlines()
                if len(line.strip()) >= 2 and line.strip().isalpha()
            } & seen
            familiarity = {w: len(popular) for w in popular}
        except Exception as exc:
            print(f"Warning: could not load popular.txt ({exc}); proceeding without familiarity ranks")

    # The bundled asset promises real familiarity ranks (BundledLexiconTest checks CATS < QUARTZ < ZYZZYVA).
    # The popular.txt fallback yields at most two rank levels, so check before replacing the asset.
    unranked = float("inf")
    sample_ranks = [familiarity.get(w, unranked) for w in RANK_CONTRACT_WORDS]
    meets_contract = all(a < b for a, b in zip(sample_ranks, sample_ranks[1:]))
    if not meets_contract and not args.allow_coarse_ranks:
        raise SystemExit(
            "Rank data is too coarse for the bundled asset "
            f"({', '.join(f'{w}={r}' for w, r in zip(RANK_CONTRACT_WORDS, sample_ranks))}). "
            "Pass --scowl-final, or --allow-coarse-ranks for a non-bundled build. The existing asset was not changed."
        )

    words = sorted(seen)
    out_lines = [
        f"{w} {familiarity[w]}" if w in familiarity else w
        for w in words
    ]

    payload = "\n".join(out_lines).encode("utf-8")
    with open(out_path, "wb") as raw, gzip.GzipFile(filename="", mode="wb", compresslevel=9, fileobj=raw, mtime=0) as f:
        f.write(payload)

    print(
        f"Bundled {len(words):,} ENABLE1+modern English words "
        f"({sum(1 for w in words if w in familiarity):,} familiarity-ranked) -> "
        f"{out_path} ({out_path.stat().st_size:,} bytes)"
    )


if __name__ == "__main__":
    main()
