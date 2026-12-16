package com.competitivewords.core.lexicon

import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.WordOverrideList
import com.competitivewords.core.tiles.LanguageProfile
import com.competitivewords.core.tiles.LanguageRegistry
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.security.MessageDigest

/**
 * Compact prefix trie / DAWG-compatible Lexicon supporting:
 * - Fast O(1) multi-language union validation across 170,000+ word lexicons
 * - Lazy trie construction (built only when an AI Player searches the board)
 * - Word Overrides (Added Words / Banned Words)
 * - Familiarity rank metadata for 12-level AI vocabulary scaling
 * - SHA-256 Lexicon Pack checksums
 * - Plaintext (.txt) and compact binary (.dawg / .cwlx) import/export
 */
class TrieNode {
    // Small initial capacity keeps memory footprint low across 170K+ word lexicons
    val children: MutableMap<String, TrieNode> = HashMap(2)
    var isTerminal: Boolean = false
    var frequencyRank: Int = Int.MAX_VALUE // Lower = more familiar word (used by easier AI levels)
    /** Lowest (most familiar) rank of any word in this node's subtree; lets easy AI levels prune whole branches. */
    var minSubtreeRank: Int = Int.MAX_VALUE
}

class SingleLexicon(
    val ref: LexiconRef,
    val language: LanguageProfile,
    val words: Set<String>,
    val wordRanks: Map<String, Int>
) {
    @Volatile
    private var cachedSingleCharTrie: TrieNode? = null

    @Volatile
    private var cachedDigraphTrie: TrieNode? = null

    /**
     * True when words carry real familiarity ranks (more than one distinct rank value).
     * Plain word lists without ranks give every word the same rank, so AI vocabulary limits are skipped for them.
     */
    val hasFamiliarityRanks: Boolean by lazy {
        var first: Int? = null
        var distinct = false
        for (r in wordRanks.values) {
            if (first == null) first = r else if (r != first) { distinct = true; break }
        }
        distinct
    }

    fun contains(normalizedWord: String): Boolean = normalizedWord in words
    fun rankOf(normalizedWord: String): Int = wordRanks[normalizedWord] ?: Int.MAX_VALUE

    internal fun getOrBuildDefaultTrie(useDigraphs: Boolean): TrieNode {
        if (useDigraphs && language.digraphs.isNotEmpty()) {
            return cachedDigraphTrie ?: synchronized(this) {
                cachedDigraphTrie ?: buildSingleTrie(useDigraphs = true).also { cachedDigraphTrie = it }
            }
        }
        return cachedSingleCharTrie ?: synchronized(this) {
            cachedSingleCharTrie ?: buildSingleTrie(useDigraphs = false).also { cachedSingleCharTrie = it }
        }
    }

    private fun buildSingleTrie(useDigraphs: Boolean): TrieNode {
        val newRoot = TrieNode()
        val digraphs = if (useDigraphs) language.digraphs else emptyList()
        for ((word, rank) in wordRanks) {
            insertAllSegmentations(newRoot, word, rank, digraphs)
        }
        return newRoot
    }
}

class CompositeLexicon(
    val lexicons: List<SingleLexicon>,
    private val splitDigraphs: Boolean,
    initialOverrides: WordOverrideList = WordOverrideList("default", "Default")
) {
    // Immutable snapshots, replaced together under the instance lock so readers never see a partial update
    // and a trie built from an older snapshot is never published after an override change.
    @Volatile
    private var addedWords: Set<String> = emptySet()
    @Volatile
    private var bannedWords: Set<String> = emptySet()
    private val activeDigraphLanguages: List<LanguageProfile> = lexicons.map { it.language }

    @Volatile
    private var cachedRoot: TrieNode? = null

    /**
     * Lazily built prefix trie for AI move generation.
     * Reuses the cached [SingleLexicon] trie in O(1) when running with a single lexicon and no overrides.
     */
    val root: TrieNode
        get() = cachedRoot ?: synchronized(this) {
            cachedRoot ?: resolveOrBuildTrie().also { cachedRoot = it }
        }

    private fun resolveOrBuildTrie(): TrieNode {
        if (lexicons.size == 1 && addedWords.isEmpty() && bannedWords.isEmpty()) {
            val useDigraphs = !splitDigraphs && activeDigraphLanguages.first().digraphs.isNotEmpty()
            return lexicons.first().getOrBuildDefaultTrie(useDigraphs)
        }
        return buildTrie()
    }

    init {
        applyOverrides(initialOverrides)
    }

    fun applyOverrides(overrides: WordOverrideList) {
        val added = LinkedHashSet<String>()
        val banned = LinkedHashSet<String>()
        for (w in overrides.addedWords) {
            for (norm in normalizeOverride(w)) {
                if (norm.length in 2..MAX_OVERRIDE_WORD_LENGTH) added.add(norm)
            }
        }
        for (w in overrides.bannedWords) {
            for (norm in normalizeOverride(w)) {
                if (norm.isNotEmpty() && norm.length <= MAX_OVERRIDE_WORD_LENGTH) banned.add(norm)
            }
        }
        // Same lock as the trie getter: a warm-up in progress finishes and publishes first, then is invalidated.
        synchronized(this) {
            addedWords = added
            bannedWords = banned
            cachedRoot = null
        }
    }

    fun currentOverrides(id: String, name: String): WordOverrideList = WordOverrideList(
        id = id,
        name = name,
        addedWords = addedWords.toSet(),
        bannedWords = bannedWords.toSet()
    )

    fun isValidWord(word: String): Boolean {
        val norm = word.uppercase()
        if (norm.length < 2) return false
        if (norm in bannedWords) return false
        if (norm in addedWords) return true
        return lexicons.any { it.contains(norm) }
    }

    fun isBannedWord(word: String): Boolean = word.uppercase() in bannedWords

    fun wordRank(word: String): Int {
        val norm = word.uppercase()
        if (norm in addedWords) return 1
        var best = Int.MAX_VALUE
        for (lex in lexicons) {
            val r = lex.rankOf(norm)
            if (r < best) best = r
        }
        return best
    }

    /** True when at least one active lexicon carries real word-familiarity ranks (see [SingleLexicon.hasFamiliarityRanks]). */
    val hasFamiliarityRanks: Boolean get() = lexicons.any { it.hasFamiliarityRanks }

    fun totalWordCount(): Int {
        if (lexicons.size == 1 && addedWords.isEmpty() && bannedWords.isEmpty()) {
            return lexicons.first().words.size
        }
        val union = HashSet<String>(lexicons.sumOf { it.words.size })
        for (lex in lexicons) union.addAll(lex.words)
        union.addAll(addedWords)
        union.removeAll(bannedWords)
        return union.size
    }

    fun tokenizeForTrie(word: String): List<String> {
        val useDigraphs = !splitDigraphs && activeDigraphLanguages.size == 1 && activeDigraphLanguages.first().digraphs.isNotEmpty()
        return if (useDigraphs) {
            activeDigraphLanguages.first().tokenize(word, useDigraphs = true)
        } else {
            word.map { it.toString() }
        }
    }

    /**
     * Resolves an override word to the spelling(s) it should affect. Each lexicon normalizes with its
     * own language, so banning the Spanish AÑO in an English-first match bans AÑO, not the English ANO.
     * Preference: the exact typed spelling when a lexicon has it, then any lexicon's form of the word,
     * then the exact spelling if a language keeps it, then the first lexicon's normalization.
     */
    private fun normalizeOverride(raw: String): Set<String> {
        if (lexicons.isEmpty()) return setOf(LanguageRegistry.ENGLISH.normalizeWord(raw))
        val exact = java.text.Normalizer.normalize(raw.trim().uppercase(), java.text.Normalizer.Form.NFC)
        val formsByLexicon = lexicons.map { it to it.language.normalizeWord(raw) }
        val known = formsByLexicon.filter { (lex, form) -> form.isNotEmpty() && lex.contains(form) }.map { it.second }.toSet()
        if (exact in known) return setOf(exact)
        if (known.isNotEmpty()) return known
        val forms = formsByLexicon.map { it.second }.filter { it.isNotEmpty() }
        return setOf(forms.firstOrNull { it == exact } ?: forms.firstOrNull() ?: exact)
    }

    private fun buildTrie(): TrieNode {
        val newRoot = TrieNode()
        // Digraph tiles stay in the bag unless splitting is on, so the trie must offer both the digraph
        // edge and the single-letter edges (separate C and H tiles can still spell CH).
        val trieDigraphs = if (splitDigraphs) emptyList() else activeDigraphLanguages.flatMap { it.digraphs }.distinct()

        fun insertWord(word: String, rank: Int) = insertAllSegmentations(newRoot, word, rank, trieDigraphs)

        for (lex in lexicons) {
            for ((word, rank) in lex.wordRanks) {
                if (word !in bannedWords) {
                    insertWord(word, rank)
                }
            }
        }
        for (added in addedWords) {
            if (added !in bannedWords) {
                insertWord(added, 1)
            }
        }
        return newRoot
    }
}

object LexiconLoader {
    private const val BINARY_MAGIC = 0x43574C58 // "CWLX"
    const val MAX_STREAM_BYTES = 32 * 1024 * 1024 // 32 MiB hard cap
    const val MAX_LEXICON_WORDS = 1_000_000
    const val MAX_WORD_LENGTH = 64
    private const val MAX_LINE_LENGTH = 512
    private const val MAX_INITIAL_COLLECTION_CAPACITY = 65_536
    private const val MIN_BINARY_ENTRY_BYTES = 7 // 1-byte prefixLen + 2-byte UTF len + 4-byte rank

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            require(total <= maxBytes) { "Lexicon stream exceeds maximum size of $maxBytes bytes" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun computeCanonicalSha256(sortedWords: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        var pos = 0

        fun flush() {
            if (pos > 0) {
                md.update(buf, 0, pos)
                pos = 0
            }
        }

        fun appendByte(b: Int) {
            if (pos >= buf.size) flush()
            buf[pos++] = b.toByte()
        }

        for (i in sortedWords.indices) {
            if (i > 0) appendByte('\n'.code)
            val word = sortedWords[i]
            var isPureAscii = true
            for (cIdx in 0 until word.length) {
                val ch = word[cIdx].code
                if (ch >= 0x80) {
                    isPureAscii = false
                    break
                }
            }
            if (isPureAscii) {
                if (pos + word.length > buf.size) flush()
                if (word.length <= buf.size) {
                    for (cIdx in 0 until word.length) {
                        buf[pos++] = word[cIdx].code.toByte()
                    }
                } else {
                    flush()
                    md.update(word.toByteArray(Charsets.UTF_8))
                }
            } else {
                flush()
                md.update(word.toByteArray(Charsets.UTF_8))
            }
        }
        flush()
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Loads a plaintext word list (one word per line; optional "WORD rank" format).
     * Uses zero-regex parsing and streaming SHA-256 so 170K+ word lists load quickly on mobile.
     */
    fun loadFromText(
        id: String,
        languageCode: String,
        displayName: String,
        text: String,
        isUserImported: Boolean = false
    ): SingleLexicon {
        return loadFromLines(id, languageCode, displayName, text.lineSequence(), isUserImported)
    }

    private fun loadFromLines(
        id: String,
        languageCode: String,
        displayName: String,
        lines: Sequence<String>,
        isUserImported: Boolean
    ): SingleLexicon {
        val profile = LanguageRegistry.get(languageCode)
        val isAsciiEnglish = profile.code == "en"
        val wordRanks = HashMap<String, Int>(16_384)
        val insertedOrder = ArrayList<String>(16_384)
        var unrankedSeq = 0
        var maxExplicitRank = 0
        var hasExplicitRank = false
        var isAlreadySorted = true
        var prevWord = ""

        for (rawLine in lines) {
            if (rawLine.length > MAX_LINE_LENGTH) continue
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed[0] == '#') continue
            val sep = trimmed.indexOfFirst { it == ' ' || it == '\t' }
            val rawWord = if (sep < 0) trimmed else trimmed.substring(0, sep)
            if (rawWord.length > MAX_WORD_LENGTH * 2) continue
            val word = if (isAsciiEnglish && isPlainAsciiLetters(rawWord)) {
                rawWord.uppercase()
            } else {
                profile.normalizeWord(rawWord)
            }
            if (word.length < 2 || word.length > MAX_WORD_LENGTH) continue

            val explicitRank = if (sep >= 0) trimmed.substring(sep + 1).trim().toIntOrNull() else null
            val storedRank = if (explicitRank != null && explicitRank > 0) {
                hasExplicitRank = true
                if (explicitRank > maxExplicitRank) maxExplicitRank = explicitRank
                explicitRank
            } else {
                unrankedSeq++
                -unrankedSeq // Negative sentinel resolved after loop
            }

            val prev = wordRanks[word]
            if (prev == null) {
                if (wordRanks.size >= MAX_LEXICON_WORDS) {
                    throw IllegalArgumentException("Lexicon exceeds maximum word count ($MAX_LEXICON_WORDS)")
                }
                wordRanks[word] = storedRank
                insertedOrder.add(word)
                if (prevWord.isNotEmpty() && word < prevWord) {
                    isAlreadySorted = false
                }
                prevWord = word
            } else if (storedRank > 0 && (prev < 0 || storedRank < prev)) {
                wordRanks[word] = storedRank
            }
        }

        // Resolve negative sentinels: every unranked word shares ONE tail rank (after explicit ranks if any).
        // (Sequential ranks would silently rank unranked words alphabetically, so easier AI levels
        // would only "know" words near the start of the alphabet.)
        val unrankedOffset = if (hasExplicitRank) maxExplicitRank else 0
        // Long math so a rank near Int.MAX_VALUE cannot wrap the tail to the most familiar rank.
        val sharedTailRank = (unrankedOffset.toLong() + unrankedSeq.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val iter = wordRanks.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value < 0) {
                entry.setValue(sharedTailRank)
            }
        }

        val sortedWords = if (isAlreadySorted) {
            insertedOrder
        } else {
            insertedOrder.apply { sort() }
        }
        val ref = LexiconRef(
            id = id,
            languageCode = profile.code,
            displayName = displayName,
            sha256 = computeCanonicalSha256(sortedWords),
            isUserImported = isUserImported
        )
        return SingleLexicon(ref = ref, language = profile, words = wordRanks.keys, wordRanks = wordRanks)
    }

    private fun isPlainAsciiLetters(s: String): Boolean {
        for (i in 0 until s.length) {
            val c = s[i]
            if (c !in 'A'..'Z' && c !in 'a'..'z') return false
        }
        return true
    }

    /**
     * Exports a SingleLexicon to a compact prefix-compressed binary (.dawg/.cwlx) representation.
     */
    fun exportBinary(lexicon: SingleLexicon): ByteArray {
        val sorted = lexicon.words.sorted()
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeInt(BINARY_MAGIC)
        dos.writeShort(1) // format version
        dos.writeUTF(lexicon.language.code)
        dos.writeInt(sorted.size)
        var prev = ""
        for (word in sorted) {
            var prefixLen = 0
            val maxPrefix = minOf(prev.length, word.length, 255)
            while (prefixLen < maxPrefix && prev[prefixLen] == word[prefixLen]) {
                prefixLen++
            }
            dos.writeByte(prefixLen)
            dos.writeUTF(word.substring(prefixLen))
            dos.writeInt(lexicon.rankOf(word))
            prev = word
        }
        dos.flush()
        return baos.toByteArray()
    }

    /**
     * Loads a compact prefix-compressed binary lexicon (.dawg / .cwlx) or plaintext stream.
     */
    fun loadFromStream(
        id: String,
        languageCode: String,
        displayName: String,
        input: InputStream,
        isUserImported: Boolean = false
    ): SingleLexicon {
        val bytes = readBoundedBytes(input, MAX_STREAM_BYTES)
        if (bytes.size >= 4) {
            val magic = ((bytes[0].toInt() and 0xFF) shl 24) or
                ((bytes[1].toInt() and 0xFF) shl 16) or
                ((bytes[2].toInt() and 0xFF) shl 8) or
                (bytes[3].toInt() and 0xFF)
            if (magic == BINARY_MAGIC) {
                val bais = bytes.inputStream()
                val dis = DataInputStream(bais)
                dis.readInt() // magic
                val version = dis.readUnsignedShort()
                require(version == 1) { "Unsupported binary lexicon version $version" }
                val langCode = dis.readUTF()
                require(langCode.length <= 24) { "Invalid language code length in binary lexicon" }
                val count = dis.readInt()
                val remainingBytes = bais.available()
                val maxPossibleEntries = remainingBytes / MIN_BINARY_ENTRY_BYTES
                require(count in 0..MAX_LEXICON_WORDS && count <= maxPossibleEntries) {
                    "Invalid binary lexicon word count: $count"
                }
                val profile = LanguageRegistry.get(langCode.ifEmpty { languageCode })
                val initCap = minOf(count, MAX_INITIAL_COLLECTION_CAPACITY)
                val ranks = HashMap<String, Int>(initCap * 4 / 3 + 16)
                val sortedWords = ArrayList<String>(initCap)
                var prev = ""
                repeat(count) {
                    val prefixLen = dis.readUnsignedByte()
                    require(prefixLen <= prev.length) {
                        "Invalid binary lexicon prefix length $prefixLen for previous length ${prev.length}"
                    }
                    val suffix = dis.readUTF()
                    require(suffix.length <= MAX_WORD_LENGTH) { "Binary lexicon suffix exceeds limit" }
                    val rank = dis.readInt()
                    val word = prev.substring(0, prefixLen) + suffix
                    require(word.length in 1..MAX_WORD_LENGTH) { "Binary lexicon word length out of bounds" }
                    ranks[word] = rank
                    sortedWords.add(word)
                    prev = word
                }
                val ref = LexiconRef(
                    id = id,
                    languageCode = profile.code,
                    displayName = displayName,
                    sha256 = computeCanonicalSha256(sortedWords),
                    isUserImported = isUserImported
                )
                return SingleLexicon(ref = ref, language = profile, words = ranks.keys, wordRanks = ranks)
            }
        }
        BufferedReader(InputStreamReader(bytes.inputStream(), Charsets.UTF_8)).use { reader ->
            return loadFromLines(id, languageCode, displayName, reader.lineSequence(), isUserImported)
        }
    }
}

/** Longest digraph-segmentation fan-out inserted per word; longer combinations fall back to single letters. */
private const val MAX_TRIE_SEGMENTATIONS = 64

/** Recursion depth bound for digraph segmentation; longer words only get the single-letter path. */
private const val MAX_SEGMENTED_WORD_LENGTH = 100

/**
 * Boards are at most 100 squares wide, and one square can hold a multi-letter tile (Spanish CH, Catalan
 * L·L), so a playable word can have several characters per square. Longer override tokens can never be
 * played and are ignored.
 */
internal const val MAX_OVERRIDE_WORD_LENGTH = 100 * 4

/**
 * Inserts [word] into the trie once per legal tile segmentation: every single-letter path plus every path
 * that uses one of [digraphs] as a single tile. With no digraphs this is the plain character path.
 */
internal fun insertAllSegmentations(root: TrieNode, word: String, rank: Int, digraphs: List<String>) {
    if (rank < root.minSubtreeRank) root.minSubtreeRank = rank
    val hasDigraph = digraphs.any { it.length > 1 && word.contains(it) }
    if (!hasDigraph) {
        // Plain single-letter path, inserted iteratively so arbitrarily long words can't overflow the stack.
        var node = root
        for (ch in word) {
            node = node.children.getOrPut(ch.toString()) { TrieNode() }
            if (rank < node.minSubtreeRank) node.minSubtreeRank = rank
        }
        node.isTerminal = true
        if (rank < node.frequencyRank) node.frequencyRank = rank
        return
    }
    // The greedy path (longest digraph at each position) goes in first, so the fan-out cap below can
    // never drop the segmentation the previous tokenizer used; the single-letter path stays too.
    // Both are iterative, so long words get them; only the recursive enumeration is length-capped.
    run {
        val longestFirst = digraphs.filter { it.length > 1 }.sortedByDescending { it.length }
        var node = root
        var pos = 0
        while (pos < word.length) {
            val symbol = longestFirst.firstOrNull { word.startsWith(it, pos) } ?: word.substring(pos, pos + 1)
            node = node.children.getOrPut(symbol) { TrieNode() }
            if (rank < node.minSubtreeRank) node.minSubtreeRank = rank
            pos += symbol.length
        }
        node.isTerminal = true
        if (rank < node.frequencyRank) node.frequencyRank = rank
    }
    if (word.length > MAX_SEGMENTED_WORD_LENGTH) {
        var node = root
        for (ch in word) {
            node = node.children.getOrPut(ch.toString()) { TrieNode() }
            if (rank < node.minSubtreeRank) node.minSubtreeRank = rank
        }
        node.isTerminal = true
        if (rank < node.frequencyRank) node.frequencyRank = rank
        return
    }
    var produced = 0
    fun walk(node: TrieNode, pos: Int) {
        if (produced >= MAX_TRIE_SEGMENTATIONS) return
        if (pos == word.length) {
            node.isTerminal = true
            if (rank < node.frequencyRank) node.frequencyRank = rank
            produced++
            return
        }
        val single = word.substring(pos, pos + 1)
        val child = node.children.getOrPut(single) { TrieNode() }
        if (rank < child.minSubtreeRank) child.minSubtreeRank = rank
        walk(child, pos + 1)
        for (dg in digraphs) {
            if (dg.length > 1 && word.startsWith(dg, pos)) {
                val dChild = node.children.getOrPut(dg) { TrieNode() }
                if (rank < dChild.minSubtreeRank) dChild.minSubtreeRank = rank
                walk(dChild, pos + dg.length)
            }
        }
    }
    walk(root, 0)
}
