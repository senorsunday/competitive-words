package com.competitivewords.core.lexicon

import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.WordOverrideList
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.platform.PlatformAtomicRef
import com.competitivewords.core.tiles.LanguageProfile
import com.competitivewords.core.tiles.LanguageRegistry

/**
 * Compact prefix trie / DAWG-compatible Lexicon supporting:
 * - Fast O(1) multi-language union validation across 170,000+ word lexicons
 * - Lazy trie construction (built only when an AI Player searches the board)
 * - Word Overrides (Added Words / Banned Words)
 * - Familiarity rank metadata for 12-level AI vocabulary scaling
 */
class TrieNode internal constructor(symbol: String) : TrieChildren() {
    constructor() : this("")

    /** The tile that leads to this node from its parent ("" for the root). */
    val key: String = symbol
    val value: TrieNode get() = this
    val children: TrieChildren get() = this
    var isTerminal: Boolean = false
    var frequencyRank: Int = Int.MAX_VALUE // Lower = more familiar word (used by easier AI levels)
    /** Lowest (most familiar) rank of any word in this node's subtree; lets easy AI levels prune whole branches. */
    var minSubtreeRank: Int = Int.MAX_VALUE

    operator fun component1(): String = key
    operator fun component2(): TrieNode = this
}

/**
 * The next tiles from a [TrieNode], in tile order. A lexicon of 350,000 words has about 700,000 nodes, most with
 * one child or none, so each node keeps its children in one exact-size array instead of a hash map of its own,
 * and each child carries its own tile. The order is the same on every platform.
 */
abstract class TrieChildren internal constructor() : Iterable<TrieNode> {
    private var nodes: Array<TrieNode> = NO_NODES

    val size: Int get() = nodes.size
    fun isEmpty(): Boolean = nodes.isEmpty()
    fun isNotEmpty(): Boolean = nodes.isNotEmpty()

    /** One entry per child: its tile as [TrieNode.key] and the node itself as [TrieNode.value]. */
    val entries: List<TrieNode> get() = nodes.asList()
    val keys: List<String> get() = nodes.map { it.key }

    override fun iterator(): Iterator<TrieNode> = nodes.iterator()

    operator fun get(symbol: String): TrieNode? {
        val all = nodes
        if (all.size > LINEAR_SEARCH_LIMIT) {
            val index = indexOf(symbol)
            return if (index >= 0) all[index] else null
        }
        for (node in all) if (node.key == symbol) return node
        return null
    }

    internal fun getOrAdd(symbol: String): TrieNode {
        val all = nodes
        // Words arrive mostly in order, so the last child is the likeliest match.
        if (all.isNotEmpty() && all[all.size - 1].key == symbol) return all[all.size - 1]
        val index = indexOf(symbol)
        if (index >= 0) return all[index]
        val at = -index - 1
        val added = TrieNode(symbol)
        nodes = Array(all.size + 1) { i -> if (i < at) all[i] else if (i == at) added else all[i - 1] }
        return added
    }

    /** Binary search: the child's index, or -(insertion point) - 1. */
    private fun indexOf(symbol: String): Int {
        var low = 0
        var high = nodes.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val order = nodes[middle].key.compareTo(symbol)
            if (order == 0) return middle
            if (order < 0) low = middle + 1 else high = middle - 1
        }
        return -low - 1
    }

    private companion object {
        val NO_NODES: Array<TrieNode> = emptyArray()
        const val LINEAR_SEARCH_LIMIT = 8
    }
}

/** One shared string per letter, so the nodes of a trie don't each hold their own copy. */
internal class SymbolTable {
    private val symbols = HashMap<Char, String>()
    fun of(letter: Char): String = symbols.getOrPut(letter) { letter.toString() }
}

class SingleLexicon(
    val ref: LexiconRef,
    val language: LanguageProfile,
    val words: Set<String>,
    val wordRanks: Map<String, Int>
) {
    private val cachedSingleCharTrieRef = PlatformAtomicRef<TrieNode?>(null)
    private val cachedDigraphTrieRef = PlatformAtomicRef<TrieNode?>(null)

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
            return cachedDigraphTrieRef.value ?: CorePlatform.synchronizedLock(this) {
                cachedDigraphTrieRef.value ?: buildSingleTrie(useDigraphs = true).also { cachedDigraphTrieRef.value = it }
            }
        }
        return cachedSingleCharTrieRef.value ?: CorePlatform.synchronizedLock(this) {
            cachedSingleCharTrieRef.value ?: buildSingleTrie(useDigraphs = false).also { cachedSingleCharTrieRef.value = it }
        }
    }

    private fun buildSingleTrie(useDigraphs: Boolean): TrieNode {
        val newRoot = TrieNode()
        val digraphs = if (useDigraphs) language.digraphs else emptyList()
        val symbols = SymbolTable()
        for ((word, rank) in wordRanks) {
            insertAllSegmentations(newRoot, word, rank, digraphs, symbols)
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
    private val addedWordsRef = PlatformAtomicRef<Set<String>>(emptySet())
    private val bannedWordsRef = PlatformAtomicRef<Set<String>>(emptySet())
    private var addedWords: Set<String>
        get() = addedWordsRef.value
        set(value) { addedWordsRef.value = value }
    private var bannedWords: Set<String>
        get() = bannedWordsRef.value
        set(value) { bannedWordsRef.value = value }
    private val activeDigraphLanguages: List<LanguageProfile> = lexicons.map { it.language }

    private val cachedRootRef = PlatformAtomicRef<TrieNode?>(null)
    private var cachedRoot: TrieNode?
        get() = cachedRootRef.value
        set(value) { cachedRootRef.value = value }

    /**
     * Lazily built prefix trie for AI move generation.
     * Reuses the cached [SingleLexicon] trie in O(1) when running with a single lexicon and no overrides.
     */
    val root: TrieNode
        get() = cachedRoot ?: CorePlatform.synchronizedLock(this) {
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
        CorePlatform.synchronizedLock(this) {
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
        val exact = CorePlatform.normalizeNfc(raw.trim().uppercase())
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

        val symbols = SymbolTable()

        fun insertWord(word: String, rank: Int) = insertAllSegmentations(newRoot, word, rank, trieDigraphs, symbols)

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

/**
 * Pure-Kotlin parser for plaintext word lists (`WORD` or `WORD rank` per line), shared by JVM and Wasm.
 */
internal object LexiconTextParser {
    const val MAX_LEXICON_WORDS = 1_000_000
    const val MAX_WORD_LENGTH = 64
    private const val MAX_LINE_LENGTH = 512

    data class ParsedLexicon(
        val profile: LanguageProfile,
        val wordRanks: HashMap<String, Int>,
        val sortedWords: List<String>
    )

    fun parseLines(languageCode: String, lines: Sequence<String>): ParsedLexicon {
        val profile = LanguageRegistry.get(languageCode)
        // Accent rules cost several library calls per letter. Plain A-Z letters and the language's own tile
        // letters are already in their final form, so words made only of those skip the rules.
        val plainLetters = HashSet<Char>()
        for (symbol in profile.distribution.nonBlankSymbols) {
            if (symbol.length == 1 && profile.normalizeWord(symbol) == symbol) plainLetters.add(symbol[0])
        }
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
            val word = when {
                isPlainAsciiLetters(rawWord) -> rawWord.uppercase()
                rawWord.all { it in 'A'..'Z' || it in plainLetters } -> rawWord
                else -> profile.normalizeWord(rawWord)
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
        val unrankedOffset = if (hasExplicitRank) maxExplicitRank else 0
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
        return ParsedLexicon(profile = profile, wordRanks = wordRanks, sortedWords = sortedWords)
    }

    private fun isPlainAsciiLetters(s: String): Boolean {
        for (i in 0 until s.length) {
            val c = s[i]
            if (c !in 'A'..'Z' && c !in 'a'..'z') return false
        }
        return true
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
internal fun insertAllSegmentations(
    root: TrieNode,
    word: String,
    rank: Int,
    digraphs: List<String>,
    symbols: SymbolTable = SymbolTable()
) {
    if (rank < root.minSubtreeRank) root.minSubtreeRank = rank
    val hasDigraph = digraphs.any { it.length > 1 && word.contains(it) }
    if (!hasDigraph) {
        // Plain single-letter path, inserted iteratively so arbitrarily long words can't overflow the stack.
        var node = root
        for (ch in word) {
            node = node.children.getOrAdd(symbols.of(ch))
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
            val symbol = longestFirst.firstOrNull { word.startsWith(it, pos) } ?: symbols.of(word[pos])
            node = node.children.getOrAdd(symbol)
            if (rank < node.minSubtreeRank) node.minSubtreeRank = rank
            pos += symbol.length
        }
        node.isTerminal = true
        if (rank < node.frequencyRank) node.frequencyRank = rank
    }
    if (word.length > MAX_SEGMENTED_WORD_LENGTH) {
        var node = root
        for (ch in word) {
            node = node.children.getOrAdd(symbols.of(ch))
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
        val child = node.children.getOrAdd(symbols.of(word[pos]))
        if (rank < child.minSubtreeRank) child.minSubtreeRank = rank
        walk(child, pos + 1)
        for (dg in digraphs) {
            if (dg.length > 1 && word.startsWith(dg, pos)) {
                val dChild = node.children.getOrAdd(dg)
                if (rank < dChild.minSubtreeRank) dChild.minSubtreeRank = rank
                walk(dChild, pos + dg.length)
            }
        }
    }
    walk(root, 0)
}
