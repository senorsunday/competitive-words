#!/usr/bin/env python3
"""
Builds the bundled word lists for every language except English (app/src/main/assets/lexicons/*-starter.lex)
and the checksum table that ships beside them (checksums.json).

Only permissively licensed sources are bundled (public domain, CC0, MIT, BSD, Apache 2.0, CC BY). Each source is
named in SOURCES below, with the notices in app/src/main/assets/licenses/WORD-LISTS.txt.

How a list is made:
  1. Candidate words come from the sources.
  2. For the lists taken from keyboards and corpora (es, fr, it, pt, sv, el, uk), each candidate must also pass
     that language's Hunspell spelling dictionary. Those dictionaries are used only as a reference that removes
     words. No word is taken from them and none of their files are bundled.
  3. Names, abbreviations and words that the language's tiles cannot spell are left out.
  4. Long words are kept only when they are in common use, so a list stays about the size of the English one in memory.
  5. Every word of the hand-made lists this replaced stays valid (scripts/world-lexicons/starter-words.json).
     Two-letter words come only from those lists.
  6. Words carry familiarity ranks, on the same scale as the English list, for the computer player's levels.

Usage:
  python3 scripts/build-world-lexicons.py --cache /path/to/cache [--only es,fr]

Needs libhunspell, java (to unpack the Polish dictionary) and go (to add up the Google Books counts). The Google
Books files are several gigabytes; everything else is small. Downloads are kept in the cache directory.
"""
import argparse
import collections
import csv
import ctypes
import ctypes.util
import gzip
import hashlib
import io
import json
import re
import subprocess
import tarfile
import unicodedata
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app/src/main/assets/lexicons"
DATA = ROOT / "scripts/world-lexicons"
REGISTRY = ROOT / "core/src/main/kotlin/com/competitivewords/core/tiles/LanguageRegistry.kt"

GITHUB = "https://codeload.github.com"
LATINIME = f"{GITHUB}/LineageOS/android_packages_inputmethods_LatinIME/tar.gz/148e5dbdb8c6633b0eeb493567f7982bdda63c0e"
PINYINIME = "https://raw.githubusercontent.com/LineageOS/android_packages_inputmethods_PinyinIME/master"
COMMON_VOICE = "https://raw.githubusercontent.com/common-voice/common-voice/main/server/data"
MAVEN = "https://repo1.maven.org/maven2"
NPM = "https://registry.npmjs.org"

# name -> download address. Archives are unpacked into cache/<name>/ without their top directory.
SOURCES = {
    # Bundled words
    "latinime": LATINIME,  # Apache 2.0: es fr it pt sv el words; frequencies for all but uk, zh, yue
    "german-wordlist": f"{GITHUB}/enz/german-wordlist/tar.gz/1071d87d9535b57b80ec076c699f2578a28ee9dc",  # CC0: de
    "opentaal": f"{GITHUB}/OpenTaal/opentaal-wordlist/tar.gz/b250510dda431785f962019167d1415198ff3905",  # BSD-3 / CC BY 3.0: nl
    "hunspell-ru": f"{NPM}/dictionary-ru/-/dictionary-ru-3.0.0.tgz",  # BSD-3 (A. Lebedev): ru
    "morfologik-polish.jar": f"{MAVEN}/org/carrot2/morfologik-polish/2.1.9/morfologik-polish-2.1.9.jar",  # BSD-2: pl
    "ua-gec": f"{GITHUB}/grammarly/ua-gec/tar.gz/4757f72f192c4a41e4c8fb1d9690a948f87cf6d6",  # CC BY 4.0: uk
    "common-voice-uk-1.txt": f"{COMMON_VOICE}/uk/sentence-collector.txt",  # CC0: uk
    "common-voice-uk-2.txt": f"{COMMON_VOICE}/uk/ukrlib.com.ua-sampled-sentences.txt",  # CC0: uk
    "rawdict.txt": f"{PINYINIME}/jni/data/rawdict_utf16_65105_freq.txt",  # Apache 2.0: zh
    "jieba": f"{GITHUB}/fxsjy/jieba/tar.gz/67fa2e36e72f69d9134b8a1037b83fbb070b9775",  # MIT: zh
    "rime-cantonese-upstream": f"{GITHUB}/CanCLID/rime-cantonese-upstream/tar.gz/refs/heads/main",  # CC BY 4.0: yue
    "rime-cantonese": f"{GITHUB}/rime/rime-cantonese/tar.gz/refs/heads/main",  # CC BY 4.0: yue frequencies
    # Tools to read the Polish dictionary
    "morfologik-fsa.jar": f"{MAVEN}/org/carrot2/morfologik-fsa/2.1.9/morfologik-fsa-2.1.9.jar",
    "morfologik-stemming.jar": f"{MAVEN}/org/carrot2/morfologik-stemming/2.1.9/morfologik-stemming-2.1.9.jar",
    "hppc.jar": f"{MAVEN}/com/carrotsearch/hppc/0.7.2/hppc-0.7.2.jar",
    # Reference only: these remove words and are never bundled
    "check-es": f"{NPM}/dictionary-es/-/dictionary-es-4.0.0.tgz",
    "check-fr": f"{NPM}/dictionary-fr/-/dictionary-fr-3.0.0.tgz",
    "check-it": f"{NPM}/dictionary-it/-/dictionary-it-2.0.0.tgz",
    "check-pt": f"{NPM}/dictionary-pt/-/dictionary-pt-4.0.0.tgz",
    "check-pt-pt": f"{NPM}/dictionary-pt-pt/-/dictionary-pt-pt-2.0.0.tgz",
    "check-sv": f"{NPM}/dictionary-sv/-/dictionary-sv-4.0.0.tgz",
    "check-el": f"{NPM}/dictionary-el/-/dictionary-el-4.0.0.tgz",
    "check-uk": f"{NPM}/dictionary-uk/-/dictionary-uk-4.0.0.tgz",
}
# Google Books Ngrams 2020 (CC BY 3.0): language -> (corpus, number of 1-gram files)
NGRAMS = {"es": ("spa", 3), "fr": ("fre", 6), "it": ("ita", 2)}
NGRAMS_URL = "https://storage.googleapis.com/books/ngrams/books/20200217"
NGRAMS_MIN_COUNT = 100

MAX_LENGTH = 15  # a standard board is 15 squares wide
MAX_COMMON_LENGTH = 21  # longer boards exist, so everyday words may be longer

# Rank steps for the computer player, a little below its limits in AiDifficulty.kt (4,010 / 11,096 / 39,932 ...).
# The most common 1,000 words get rank 1,000, the next ones up to 2,000 get rank 2,000, and so on.
RANK_STEPS = [1_000, 2_000, 4_000, 6_000, 8_000, 10_000, 16_000, 24_000, 32_000, 39_900, 44_600, 53_000,
              62_200, 67_000, 76_400, 90_000, 104_300]

ROMAN_NUMERAL = re.compile("M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})")


# ---- Downloads -------------------------------------------------------------------------------------------------

class Cache:
    def __init__(self, root: Path):
        self.root = root
        root.mkdir(parents=True, exist_ok=True)

    def path(self, name: str) -> Path:
        target = self.root / name
        if target.exists():
            return target
        url = SOURCES[name]
        print(f"  downloading {name}")
        request = urllib.request.Request(url, headers={"User-Agent": "competitive-words-ci/1.0"})
        with urllib.request.urlopen(request, timeout=600) as response:
            data = response.read()
        part = self.root / f"{name}.part"
        if "tar.gz" in url or url.endswith(".tgz"):
            part.mkdir(exist_ok=True)
            with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tar:
                for member in tar.getmembers():
                    parts = Path(member.name).parts[1:]
                    if not member.isfile() or not parts or ".." in parts:
                        continue
                    out = part.joinpath(*parts)
                    out.parent.mkdir(parents=True, exist_ok=True)
                    out.write_bytes(tar.extractfile(member).read())
        else:
            part.write_bytes(data)
        part.rename(target)
        return target

    def ngrams(self, language: str) -> dict[str, int]:
        """Lower-case word -> times printed since 1950, from Google Books."""
        corpus, shards = NGRAMS[language]
        folder = self.root / "ngrams"
        folder.mkdir(exist_ok=True)
        counts: dict[str, int] = {}
        for i in range(shards):
            shard = f"{corpus}/1-{i:05d}-of-{shards:05d}"
            out = folder / (shard.replace("/", "_") + ".tsv")
            if not out.exists():
                print(f"  adding up {shard}")
                subprocess.run(
                    ["go", "run", str(DATA / "sum-ngrams.go"), f"{NGRAMS_URL}/{shard}.gz", str(out), str(NGRAMS_MIN_COUNT)],
                    check=True,
                )
            for line in out.read_text(encoding="utf-8").splitlines():
                word, count = line.split("\t")
                counts[word] = int(count)
        return counts


class Speller:
    """The language's Hunspell dictionary, used only to reject candidate words."""

    _lib = None

    def __init__(self, folder: Path):
        if Speller._lib is None:
            name = ctypes.util.find_library("hunspell-1.7") or "libhunspell-1.7.so.0"
            lib = ctypes.CDLL(name)
            lib.Hunspell_create.restype = ctypes.c_void_p
            lib.Hunspell_create.argtypes = [ctypes.c_char_p] * 2
            lib.Hunspell_spell.argtypes = [ctypes.c_void_p, ctypes.c_char_p]
            Speller._lib = lib
        self.handle = self._lib.Hunspell_create(str(folder / "index.aff").encode(), str(folder / "index.dic").encode())

    def accepts(self, word: str) -> bool:
        return self._lib.Hunspell_spell(self.handle, word.encode("utf-8")) != 0


# ---- Shared rules ----------------------------------------------------------------------------------------------

def tile_letters(code: str) -> set[str]:
    """Single-letter tiles of a language, read from the app's own tile sets."""
    text = REGISTRY.read_text(encoding="utf-8")
    block = text[text.index(f'code = "{code}"'):]
    block = block[: block.index("\n    )\n")]
    return {s for s in re.findall(r'spec\("([^"]+)"', block) if len(s) == 1}


def normalize(word: str, preserved: str, strip: bool = True) -> str:
    """The tile spelling of a word, as LanguageProfile.normalizeWord writes it, plus ligatures and apostrophes."""
    upper = unicodedata.normalize("NFC", word).upper().replace("Œ", "OE").replace("Æ", "AE")
    upper = re.sub("['’ʼ]", "", upper)
    if not strip:
        return upper
    out = []
    for ch in upper:
        if ch in preserved:
            out.append(ch)
        else:
            out.extend(d for d in unicodedata.normalize("NFD", ch) if unicodedata.category(d) != "Mn")
    return "".join(out)


def keyboard_words(cache: Cache, locale: str) -> dict[str, tuple[int, bool, bool]]:
    """Android keyboard list: word -> (frequency 0-255 on a log scale, is abbreviation, is offensive)."""
    path = cache.path("latinime") / f"dictionaries/{locale}_wordlist.combined.gz"
    words = {}
    with gzip.open(path, "rt", encoding="utf-8") as lines:
        for line in lines:
            if not line.startswith(" word="):
                continue
            fields = line.strip().split(",")
            attrs = dict(f.split("=", 1) for f in fields if "=" in f)
            words[attrs["word"]] = (int(attrs["f"]), "abbreviation" in line, "possibly_offensive=true" in line)
    return words


def is_plain(word: str) -> bool:
    return word.isalpha() and word.islower()


def curated(name: str, language: str) -> set[str]:
    """Hand-checked words for one language from scripts/world-lexicons/<name>.txt ("es: word word ...")."""
    found: set[str] = set()
    for line in (DATA / f"{name}.txt").read_text(encoding="utf-8").splitlines():
        if line.startswith(f"{language}:"):
            found.update(line.split(":", 1)[1].split())
    return found


class Builder:
    """Collects one language's words with a familiarity score (higher = more familiar, None = unknown)."""

    def __init__(self, language: str, preserved: str = "", strip: bool = True):
        self.language, self.preserved, self.strip = language, preserved, strip
        self.letters = tile_letters(language)
        self.scores: dict[str, float | None] = {}
        self.vowels: set[str] | None = None

    def norm(self, word: str) -> str:
        return normalize(word, self.preserved, self.strip)

    def add(self, word: str, score: float | None = None) -> None:
        token = self.norm(word)
        if len(token) < 2 or not set(token) <= self.letters:
            return
        old = self.scores.get(token)
        if token not in self.scores or (score is not None and (old is None or score > old)):
            self.scores[token] = score

    def score(self, word: str, score: float) -> None:
        """Sets how familiar a word is, only when the list already has it."""
        token = self.norm(word)
        if token in self.scores and (self.scores[token] is None or score > self.scores[token]):
            self.scores[token] = score

    def finish(self, all_up_to: int) -> dict[str, int]:
        """Applies the shared rules and returns word -> rank (0 = unranked)."""
        starter = set(json.loads((DATA / "starter-words.json").read_text(encoding="utf-8"))[self.language].split())
        removed = {self.norm(w) for w in curated("remove", self.language)}
        for word in curated("add", self.language):
            self.add(word)
        kept: dict[str, float | None] = {}
        for word, score in self.scores.items():
            if word in removed or len(word) == 2:
                continue
            if self.vowels and not set(word) & self.vowels:
                continue
            if self.language == "it" and ROMAN_NUMERAL.fullmatch(word):
                continue  # the Italian spelling dictionary accepts numerals such as CCLVI
            if len(word) > (MAX_LENGTH if score is None else MAX_COMMON_LENGTH):
                continue
            if len(word) > all_up_to and score is None:
                continue
            kept[word] = score
        for word in starter:
            kept[word] = self.scores.get(word)
        return rank(kept)


def rank(scores: dict[str, float | None]) -> dict[str, int]:
    """Turns familiarity scores into rank steps. Equal scores are ordered by a hash, so no letter is favoured."""
    ranked = sorted(
        (w for w, s in scores.items() if s is not None),
        key=lambda w: (-scores[w], hashlib.sha256(w.encode("utf-8")).digest()),
    )
    ranks = {w: 0 for w in scores}
    step = 0
    for position, word in enumerate(ranked, start=1):
        while step < len(RANK_STEPS) and position > RANK_STEPS[step]:
            step += 1
        if step == len(RANK_STEPS):
            break
        ranks[word] = RANK_STEPS[step]
    return ranks


# ---- Languages -------------------------------------------------------------------------------------------------

def score_from_keyboard(builder: Builder, keyboard: dict) -> None:
    for word in curated("add", builder.language):
        builder.add(word)
    for word, (freq, _, offensive) in keyboard.items():
        if word.isalpha() and not offensive:
            builder.score(word, freq)


def build_checked(cache: Cache, language: str, locales: list[str], spellers: list[str], preserved: str, vowels: str) -> dict[str, int]:
    """Spanish, French, Italian, Portuguese, Swedish and Greek: keyboard words, plus Google Books where it covers them."""
    builder = Builder(language, preserved)
    builder.vowels = set(vowels)
    checks = [Speller(cache.path(s)) for s in spellers]
    keyboard: dict[str, tuple[int, bool, bool]] = {}
    for locale in locales:
        for word, entry in keyboard_words(cache, locale).items():
            if word not in keyboard or entry[0] > keyboard[word][0]:
                keyboard[word] = entry
    for word, (freq, abbreviation, offensive) in keyboard.items():
        if is_plain(word) and not abbreviation and any(c.accepts(word) for c in checks):
            builder.add(word, None if offensive else freq)
    if language in NGRAMS:
        for word, count in cache.ngrams(language).items():
            # Rarer long words are left out to keep the list small.
            if is_plain(word) and count >= (NGRAMS_MIN_COUNT if len(word) <= 9 else 1_000):
                if any(c.accepts(word) for c in checks):
                    builder.add(word)
    for word in curated("add", language):
        if word in keyboard:
            builder.add(word, keyboard[word][0])
    return builder.finish(all_up_to=MAX_LENGTH)


def build_de(cache: Cache) -> dict[str, int]:
    builder = Builder("de", "ÄÖÜ")
    builder.vowels = set("AEIOUYÄÖÜ")
    for word in (cache.path("german-wordlist") / "words").read_text(encoding="utf-8").split():
        builder.add(word)
    score_from_keyboard(builder, keyboard_words(cache, "de"))
    return builder.finish(all_up_to=8)


def build_nl(cache: Cache) -> dict[str, int]:
    builder = Builder("nl")
    builder.vowels = set("AEIOUY")
    for word in (cache.path("opentaal") / "wordlist.txt").read_text(encoding="utf-8").splitlines():
        if is_plain(word):
            builder.add(word)
    score_from_keyboard(builder, keyboard_words(cache, "nl"))
    return builder.finish(all_up_to=9)


def build_pl(cache: Cache) -> dict[str, int]:
    dump = cache.root / "polimorf.tsv"
    if not dump.exists():
        dictionary = cache.root / "polish.dict"
        with zipfile.ZipFile(cache.path("morfologik-polish.jar")) as jar:
            for suffix in ("dict", "info"):
                (cache.root / f"polish.{suffix}").write_bytes(jar.read(f"morfologik/stemming/polish/polish.{suffix}"))
        jars = ":".join(str(cache.path(j)) for j in ("morfologik-fsa.jar", "morfologik-stemming.jar", "hppc.jar"))
        subprocess.run(["java", "-cp", jars, str(DATA / "DumpDictionary.java"), str(dictionary), str(dump)], check=True)
    builder = Builder("pl", strip=False)
    builder.vowels = set("AĄEĘIOÓUY")
    # Prefix-only forms, abbreviations and fragments that never stand alone
    not_words = {"adja", "brev", "burk"}
    keyboard = keyboard_words(cache, "pl")
    eight_letters: list[tuple[str, str]] = []
    everyday_lemmas: set[str] = set()
    with dump.open(encoding="utf-8") as lines:
        for line in lines:
            word, lemma, tags = line.rstrip("\n").split("\t")
            if not is_plain(word) or not lemma.islower() or all(t.split(":")[0] in not_words for t in tags.split("+")):
                continue
            if word in keyboard:
                everyday_lemmas.add(lemma)
            if len(word) <= 7 or word in keyboard:
                builder.add(word)
            elif len(word) == 8:
                eight_letters.append((word, lemma))
    # Polish has far more forms than the other languages. A full rack plus one letter on the board makes an
    # eight-letter word, so those are kept for every word of which at least one form is in common use.
    for word, lemma in eight_letters:
        if lemma in everyday_lemmas:
            builder.add(word)
    score_from_keyboard(builder, keyboard)
    return builder.finish(all_up_to=8)


def expand_hunspell(folder: Path) -> set[str]:
    """Every form of the lower-case entries in a Hunspell dictionary."""
    rules: dict[str, dict[str, list]] = {"SFX": {}, "PFX": {}}
    crosses: dict[str, bool] = {}
    for line in (folder / "index.aff").read_text(encoding="utf-8-sig").splitlines():
        parts = line.split()
        if len(parts) < 4 or parts[0] not in rules:
            continue
        table = rules[parts[0]]
        if len(parts) == 4 and parts[2] in "YN" and parts[3].isdigit():
            crosses[parts[1]] = parts[2] == "Y"
            table[parts[1]] = []
            continue
        strip = "" if parts[2] == "0" else parts[2]
        addition = parts[3].split("/")[0]
        addition = "" if addition == "0" else addition
        condition = parts[4] if len(parts) > 4 else "."
        pattern = f"(?:{condition})$" if parts[0] == "SFX" else f"^(?:{condition})"
        table[parts[1]].append((strip, addition, None if condition == "." else re.compile(pattern)))
    forms: set[str] = set()
    for line in (folder / "index.dic").read_text(encoding="utf-8-sig").splitlines()[1:]:
        stem, _, flags = line.split("\t")[0].strip().partition("/")
        if not is_plain(stem):
            continue
        forms.add(stem)
        crossing = [stem]
        for flag in flags:
            for strip, addition, condition in rules["SFX"].get(flag, ()):
                if stem.endswith(strip) and (condition is None or condition.search(stem)):
                    form = stem[: len(stem) - len(strip)] + addition
                    forms.add(form)
                    if crosses[flag]:
                        crossing.append(form)
        for flag in flags:
            for strip, addition, condition in rules["PFX"].get(flag, ()):
                for form in crossing if crosses[flag] else [stem]:
                    if form.startswith(strip) and (condition is None or condition.search(form)):
                        forms.add(addition + form[len(strip):])
    return forms


def build_ru(cache: Cache) -> dict[str, int]:
    builder = Builder("ru", strip=False)
    builder.vowels = set("АЕЁИОУЫЭЮЯ")
    for word in expand_hunspell(cache.path("hunspell-ru")):
        builder.add(word)
        # Ё is usually written Е, so both spellings are playable.
        builder.add(word.replace("ё", "е"))
    score_from_keyboard(builder, keyboard_words(cache, "ru"))
    return builder.finish(all_up_to=8)


def build_uk(cache: Cache) -> dict[str, int]:
    letters = "а-щьюяєіїґА-ЩЬЮЯЄІЇҐ"
    token = re.compile(rf"[{letters}]+(?:['’ʼ`-][{letters}]+)*")
    counts: collections.Counter[str] = collections.Counter()
    texts = sorted((cache.path("ua-gec") / "data").glob("*/*/target/*.txt"))
    texts += [cache.path("common-voice-uk-1.txt"), cache.path("common-voice-uk-2.txt")]
    for path in texts:
        counts.update(token.findall(path.read_text(encoding="utf-8")))
    speller = Speller(cache.path("check-uk"))
    builder = Builder("uk", strip=False)
    builder.vowels = set("АЕЄИІЇОУЮЯ")
    for word, count in counts.items():
        plain = re.sub("['’ʼ`]", "'", word)
        if is_plain(plain.replace("'", "")) and "-" not in plain and speller.accepts(plain):
            builder.add(plain, count)
    return builder.finish(all_up_to=MAX_LENGTH)


# jieba's tags for people, places, organisations, other names and short forms of names
CHINESE_NAME_TAGS = ("nr", "ns", "nt", "nz", "j")
TRADITIONAL_TO_SIMPLIFIED = str.maketrans(
    "國學門開電車機長時書話愛樂飛飯龍風雲紅來東馬鳥魚語說見問間頭", "国学门开电车机长时书话爱乐飞饭龙风云红来东马鸟鱼语说见问间头"
)


def chinese_sources(cache: Cache):
    raw = []
    for line in cache.path("rawdict.txt").read_bytes().decode("utf-16").splitlines():
        fields = line.split(" ")
        if len(fields) >= 4:
            raw.append((fields[0], float(fields[1]), fields[3:]))
    tags = {}
    for line in (cache.path("jieba") / "jieba/dict.txt").read_text(encoding="utf-8").splitlines():
        word, freq, tag = line.split()
        tags[word] = (int(freq), tag)
    return raw, tags


def cantonese_words(cache: Cache):
    rows = []
    with (cache.path("rime-cantonese-upstream") / "word.csv").open(encoding="utf-8") as lines:
        for row in csv.DictReader(lines):
            rows.append((row["char"], row["jyutping"]))
    freq = {}
    for line in (cache.path("rime-cantonese") / "essay-cantonese.txt").read_text(encoding="utf-8").splitlines():
        fields = line.split("\t")
        if len(fields) == 2:
            freq[fields[0]] = int(fields[1])
    return rows, freq


def build_zh_hanzi(cache: Cache) -> dict[str, int]:
    """Words that the 62 character tiles can spell: agreed on by two sources, neither tagging them as a name."""
    raw, tags = chinese_sources(cache)
    phrases = {word: freq for word, freq, _ in raw if len(word) > 1}
    cantonese = {word.translate(TRADITIONAL_TO_SIMPLIFIED) for word, _ in cantonese_words(cache)[0]}
    builder = Builder("zh-hanzi", strip=False)
    for word in set(phrases) | set(tags):
        if len(word) < 2 or not set(word) <= builder.letters:
            continue
        named = word in tags and tags[word][1].startswith(CHINESE_NAME_TAGS)
        votes = (word in phrases) + (word in tags) + (word in cantonese)
        if votes >= 2 and not (named and word not in cantonese):
            builder.add(word, phrases.get(word, 0.0))
    return finish_chinese(builder)


def finish_chinese(builder: Builder) -> dict[str, int]:
    starter = json.loads((DATA / "starter-words.json").read_text(encoding="utf-8"))[builder.language].split()
    removed = curated("remove", builder.language)
    kept = {w: s for w, s in builder.scores.items() if w not in removed and len(w) <= MAX_COMMON_LENGTH}
    for word in starter:
        kept.setdefault(word, None)
    return rank(kept)


def build_zh_pinyin(cache: Cache) -> dict[str, int]:
    raw, tags = chinese_sources(cache)
    builder = Builder("zh-pinyin", "Ü")
    for word, freq, syllables in raw:
        if len(word) == 1:
            if freq < 100:  # rare characters would add readings nobody uses
                continue
        elif word not in tags or tags[word][1].startswith(CHINESE_NAME_TAGS):
            continue
        spelled = []
        for syllable in syllables:
            syllable = syllable.replace("v", "ü")
            spelled.append({"lue": "lüe", "nue": "nüe"}.get(syllable, syllable))
        builder.add("".join(spelled), freq)
    return finish_chinese(builder)


def build_yue_hanzi(cache: Cache) -> dict[str, int]:
    rows, freq = cantonese_words(cache)
    builder = Builder("yue-hanzi", strip=False)
    for word, _ in rows:
        if len(word) > 1:
            builder.add(word, freq.get(word, 0))
    return finish_chinese(builder)


def build_yue_jyutping(cache: Cache) -> dict[str, int]:
    rows, freq = cantonese_words(cache)
    builder = Builder("yue-jyutping")
    for word, jyutping in rows:
        count = freq.get(word, 0)
        if 2 <= len(word) <= 4 and count >= 50:
            builder.add(re.sub("[0-9 ]", "", jyutping), count)
    return finish_chinese(builder)


BUILDERS = {
    "es": lambda c: build_checked(c, "es", ["es"], ["check-es"], "Ñ", "AEIOU"),
    "fr": lambda c: build_checked(c, "fr", ["fr"], ["check-fr"], "", "AEIOUY"),
    "de": build_de,
    "it": lambda c: build_checked(c, "it", ["it"], ["check-it"], "", "AEIOU"),
    "pt": lambda c: build_checked(c, "pt", ["pt_BR", "pt_PT"], ["check-pt", "check-pt-pt"], "Ç", "AEIOU"),
    "nl": build_nl,
    "pl": build_pl,
    "sv": lambda c: build_checked(c, "sv", ["sv"], ["check-sv"], "ÅÄÖ", "AEIOUYÅÄÖ"),
    "ru": build_ru,
    "el": lambda c: build_checked(c, "el", ["el"], ["check-el"], "", "ΑΕΗΙΟΥΩ"),
    "uk": build_uk,
    "zh-pinyin": build_zh_pinyin,
    "zh-hanzi": build_zh_hanzi,
    "yue-jyutping": build_yue_jyutping,
    "yue-hanzi": build_yue_hanzi,
}


# ---- Output ----------------------------------------------------------------------------------------------------

def write_lexicon(path: Path, ranks: dict[str, int]) -> None:
    # Kotlin sorts by UTF-16 code units, so an already sorted file loads without sorting again.
    lines = [f"{w} {r}" if r else w for w, r in sorted(ranks.items(), key=lambda e: e[0].encode("utf-16-be"))]
    with path.open("wb") as raw, gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as out:
        out.write("\n".join(lines).encode("utf-8"))


def write_checksums() -> None:
    """The checksum of each bundled list, as LexiconLoader computes it, so phones need not load every list to know it."""
    table = {}
    for path in sorted(ASSETS.glob("*.lex")):
        with gzip.open(path, "rt", encoding="utf-8") as lines:
            words = sorted({line.split()[0] for line in lines if line.strip()}, key=lambda w: w.encode("utf-16-be"))
        table[path.name] = {"sha256": hashlib.sha256("\n".join(words).encode("utf-8")).hexdigest(), "words": len(words)}
    (ASSETS / "checksums.json").write_text(json.dumps(table, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description="Build the bundled word lists for every language except English")
    parser.add_argument("--cache", type=Path, required=True, help="Directory that keeps the downloaded sources")
    parser.add_argument("--only", default="", help="Comma-separated language codes (default: all)")
    args = parser.parse_args()
    cache = Cache(args.cache)
    for language in args.only.split(",") if args.only else BUILDERS:
        ranks = BUILDERS[language](cache)
        out = ASSETS / f"{language}-starter.lex"
        write_lexicon(out, ranks)
        print(f"{language}: {len(ranks):,} words, {sum(1 for r in ranks.values() if r):,} ranked, {out.stat().st_size:,} bytes")
    write_checksums()


if __name__ == "__main__":
    main()
