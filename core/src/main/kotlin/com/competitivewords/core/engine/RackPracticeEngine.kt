package com.competitivewords.core.engine

import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.tiles.LanguageProfile
import kotlin.random.Random

/**
 * Pure-Kotlin Dictionary Lookup, Rack/Anagram Practice Drill, Hook Trainer, and Rack-Leave Coach Quiz engine.
 * Works offline against any installed CompositeLexicon and LanguageProfile.
 */
object RackPracticeEngine {

    enum class PracticeMode {
        STANDARD,
        MIRROR_PALINDROME,
        BINGO_HUNTER,
        HIGH_VALUE_DUMP
    }

    data class ScoredPracticeWord(
        val word: String,
        val score: Int,
        val isBingo: Boolean,
        val isPalindrome: Boolean = false,
        val reverseWord: String? = null
    )

    data class PracticeChallenge(
        val tiles: List<Tile>,
        val validWords: List<ScoredPracticeWord>,
        val bestScore: Int,
        val hasBingo: Boolean,
        val mode: PracticeMode = PracticeMode.STANDARD
    ) {
        val mirrorOrPalindromeCount: Int
            get() = validWords.count { it.isPalindrome || it.reverseWord != null }

        /**
         * True when no word can be made from [tiles] in the chosen dictionary (or no rack could be
         * dealt at all). Callers should offer another dictionary or mode instead of a dead rack.
         */
        val isUnavailable: Boolean
            get() = validWords.isEmpty()
    }

    enum class GuessRejectReason {
        EMPTY,
        CANNOT_FORM_FROM_RACK,
        NOT_IN_LEXICON
    }

    data class GuessEvaluation(
        val isValid: Boolean,
        val normalizedWord: String,
        val score: Int = 0,
        val isBingo: Boolean = false,
        val isBestPossible: Boolean = false,
        val rejectReason: GuessRejectReason? = null,
        val isPalindrome: Boolean = false,
        val reverseWord: String? = null
    )

    data class LookupResult(
        val normalizedQuery: String,
        val isExactMatch: Boolean,
        val prefixSuggestions: List<String>,
        val isPalindrome: Boolean = false,
        val reverseWord: String? = null,
        val frontHooks: List<String> = emptyList(),
        val backHooks: List<String> = emptyList()
    )

    /**
     * Checks exact word validity and returns sorted prefix suggestions from [lexicon].
     */
    fun lookupWord(
        lexicon: CompositeLexicon,
        rawQuery: String,
        profile: LanguageProfile,
        maxSuggestions: Int = 24
    ): LookupResult {
        val norm = profile.normalizeWord(rawQuery)
        if (norm.isEmpty()) return LookupResult("", false, emptyList())
        val exact = lexicon.isValidWord(norm)
        val isPalindrome = exact && norm.length >= 2 && norm == norm.reversed()
        val reverseWord = if (exact && norm.length >= 2 && !isPalindrome) {
            val rev = norm.reversed()
            if (lexicon.isValidWord(rev)) rev else null
        } else {
            null
        }
        val frontHooks = if (exact && norm.isNotEmpty()) {
            lexicon.root.children.keys
                .sorted()
                .filter { sym -> lexicon.isValidWord(sym + norm) }
        } else {
            emptyList()
        }
        val tokens = profile.tokenize(norm, useDigraphs = false)
        var node = lexicon.root
        for (tok in tokens) {
            node = node.children[tok] ?: return LookupResult(
                normalizedQuery = norm,
                isExactMatch = exact,
                prefixSuggestions = emptyList(),
                isPalindrome = isPalindrome,
                reverseWord = reverseWord,
                frontHooks = frontHooks,
                backHooks = emptyList()
            )
        }
        val backHooks = if (exact && norm.isNotEmpty()) {
            node.children.entries
                .sortedBy { it.key }
                .filter { (sym, child) -> child.isTerminal && lexicon.isValidWord(norm + sym) }
                .map { it.key }
        } else {
            emptyList()
        }
        val suggestions = mutableListOf<String>()
        val buf = StringBuilder(norm)
        fun dfs(cur: com.competitivewords.core.lexicon.TrieNode) {
            if (suggestions.size >= maxSuggestions) return
            if (cur.isTerminal) {
                val candidate = buf.toString()
                if (candidate != norm && lexicon.isValidWord(candidate)) {
                    suggestions += candidate
                    if (suggestions.size >= maxSuggestions) return
                }
            }
            for ((sym, child) in cur.children.entries.sortedBy { it.key }) {
                val prevLen = buf.length
                buf.append(sym)
                dfs(child)
                buf.setLength(prevLen)
                if (suggestions.size >= maxSuggestions) return
            }
        }
        dfs(node)
        return LookupResult(
            normalizedQuery = norm,
            isExactMatch = exact,
            prefixSuggestions = suggestions,
            isPalindrome = isPalindrome,
            reverseWord = reverseWord,
            frontHooks = frontHooks,
            backHooks = backHooks
        )
    }

    /**
     * Finds all valid words constructible from [rack] using [lexicon], scored with face values + 50-pt full-rack bingo bonus.
     */
    fun findAllRackWords(
        rack: List<Tile>,
        lexicon: CompositeLexicon,
        fullRackBonus: Int = 50,
        maxResults: Int = 60
    ): List<ScoredPracticeWord> {
        val nonBlankCounts = HashMap<String, Int>()
        val nonBlankPoints = HashMap<String, Int>()
        var blankCount = 0
        for (t in rack) {
            if (t.isBlank) {
                blankCount++
            } else {
                nonBlankCounts[t.symbol] = (nonBlankCounts[t.symbol] ?: 0) + 1
                nonBlankPoints[t.symbol] = t.points
            }
        }
        val found = HashMap<String, Int>()
        val sb = StringBuilder()

        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, depth: Int, blanksLeft: Int, pts: Int) {
            if (depth >= 2 && node.isTerminal) {
                val word = sb.toString()
                if (lexicon.isValidWord(word)) {
                    val total = pts + if (depth == rack.size) fullRackBonus else 0
                    val prev = found[word]
                    if (prev == null || total > prev) found[word] = total
                }
            }
            if (depth >= rack.size) return
            for ((sym, child) in node.children) {
                val avail = nonBlankCounts[sym] ?: 0
                if (avail > 0) {
                    nonBlankCounts[sym] = avail - 1
                    val prevLen = sb.length
                    sb.append(sym)
                    dfs(child, depth + 1, blanksLeft, pts + (nonBlankPoints[sym] ?: 1))
                    sb.setLength(prevLen)
                    nonBlankCounts[sym] = avail
                } else if (blanksLeft > 0) {
                    val prevLen = sb.length
                    sb.append(sym)
                    dfs(child, depth + 1, blanksLeft - 1, pts)
                    sb.setLength(prevLen)
                }
            }
        }

        dfs(lexicon.root, 0, blankCount, 0)
        return found.entries
            .map { (w, sc) ->
                val isBingo = w.length >= rack.size
                val isPalindrome = w.length >= 2 && w == w.reversed()
                val revWord = if (!isPalindrome && w.length >= 2) {
                    val rev = w.reversed()
                    if (lexicon.isValidWord(rev)) rev else null
                } else {
                    null
                }
                ScoredPracticeWord(w, sc, isBingo, isPalindrome, revWord)
            }
            .sortedWith(compareByDescending<ScoredPracticeWord> { it.score }.thenByDescending { it.word.length }.thenBy { it.word })
            .take(maxResults)
    }

    /**
     * Generates a playable rack challenge from [distribution] guaranteed to contain valid words in [lexicon].
     * Supports configurable [rackSize] (6..9), optional wildcard blank tile ([includeBlank]),
     * and specialized practice modes ([PracticeMode.MIRROR_PALINDROME], [PracticeMode.BINGO_HUNTER],
     * [PracticeMode.HIGH_VALUE_DUMP]).
     */
    fun generateChallenge(
        lexicon: CompositeLexicon,
        distribution: TileDistribution,
        rackSize: Int = 7,
        rng: Random = Random.Default,
        mode: PracticeMode = PracticeMode.STANDARD,
        includeBlank: Boolean = false
    ): PracticeChallenge {
        val clampedSize = rackSize.coerceIn(5, 10)
        val pool = distribution.expandToBagTiles().filterNot { it.isBlank }
        val blankTile = Tile(id = 99_901, symbol = "", points = 0, isBlank = true)

        fun drawRack(fromPool: List<Tile>): List<Tile> {
            val drawCount = if (includeBlank) (clampedSize - 1).coerceAtLeast(1) else clampedSize
            val drawn = fromPool.shuffled(rng).take(drawCount).toMutableList()
            if (includeBlank) {
                drawn += blankTile
                drawn.shuffle(rng)
            }
            return drawn
        }

        if (mode == PracticeMode.BINGO_HUNTER) {
            var bestFallback: PracticeChallenge? = null
            repeat(32) {
                val drawn = drawRack(pool)
                val words = findAllRackWords(drawn, lexicon)
                val challenge = PracticeChallenge(
                    tiles = drawn,
                    validWords = words,
                    bestScore = words.firstOrNull()?.score ?: 0,
                    hasBingo = words.any { it.isBingo },
                    mode = mode
                )
                if (challenge.hasBingo) return challenge
                val curBest = bestFallback
                if (curBest == null || words.size > curBest.validWords.size) bestFallback = challenge
            }
            // Deterministic seed from lexicon so Bingo Hunter ALWAYS guarantees a full-rack bingo!
            val seedWord = findSeedWordOfLength(lexicon, targetLen = clampedSize, rng = rng)
            val seededTiles = seedWord?.let { buildRackFromWord(it, pool, clampedSize, includeBlank, blankTile, rng) }
            if (seededTiles != null) {
                val words = findAllRackWords(seededTiles, lexicon)
                return PracticeChallenge(
                    tiles = seededTiles,
                    validWords = words,
                    bestScore = words.firstOrNull()?.score ?: 0,
                    hasBingo = words.any { it.isBingo },
                    mode = mode
                )
            }
            return bestFallback ?: PracticeChallenge(drawRack(pool), emptyList(), 0, false, mode)
        }

        if (mode == PracticeMode.HIGH_VALUE_DUMP) {
            if (pool.isEmpty()) return PracticeChallenge(drawRack(pool), emptyList(), 0, false, mode)
            val heavyPool = pool.filter { it.points >= 5 }.ifEmpty { pool.sortedByDescending { it.points }.take(12) }
            val heavySymbols = heavyPool.map { it.symbol }.toSet()
            var bestHeavy: PracticeChallenge? = null
            var bestHeavyRank = -1
            repeat(36) {
                val anchor = heavyPool.random(rng)
                val othersPool = pool.filterNot { it.id == anchor.id }
                val need = (clampedSize - 1 - if (includeBlank) 1 else 0).coerceAtLeast(1)
                val drawn = mutableListOf(anchor)
                drawn += othersPool.shuffled(rng).take(need)
                if (includeBlank) drawn += blankTile
                drawn.shuffle(rng)
                val words = findAllRackWords(drawn, lexicon)
                val heavyWords = words.count { w -> w.word.any { ch -> ch.toString() in heavySymbols } }
                val challenge = PracticeChallenge(
                    tiles = drawn,
                    validWords = words,
                    bestScore = words.firstOrNull()?.score ?: 0,
                    hasBingo = words.any { it.isBingo },
                    mode = mode
                )
                val rank = heavyWords * 10 + words.size
                if (heavyWords >= 4 && (words.firstOrNull()?.score ?: 0) >= 12) {
                    return challenge
                }
                if (rank > bestHeavyRank) {
                    bestHeavyRank = rank
                    bestHeavy = challenge
                }
            }
            return bestHeavy ?: PracticeChallenge(drawRack(pool), emptyList(), 0, false, mode)
        }

        if (mode == PracticeMode.MIRROR_PALINDROME) {
            var bestMirror: PracticeChallenge? = null
            var bestMirrorScore = -1
            repeat(40) {
                val drawn = drawRack(pool)
                val words = findAllRackWords(drawn, lexicon)
                val specialLong = words.count { it.word.length >= 3 && (it.isPalindrome || it.reverseWord != null) }
                val specialAny = words.count { it.isPalindrome || it.reverseWord != null }
                val challenge = PracticeChallenge(
                    tiles = drawn,
                    validWords = words,
                    bestScore = words.firstOrNull()?.score ?: 0,
                    hasBingo = words.any { it.isBingo },
                    mode = mode
                )
                val rank = specialLong * 10 + specialAny
                if (specialLong >= 2 && words.size >= 4) {
                    return challenge
                }
                if (rank > bestMirrorScore || (rank == bestMirrorScore && words.size > (bestMirror?.validWords?.size ?: -1))) {
                    bestMirrorScore = rank
                    bestMirror = challenge
                }
            }
            val foundMirror = bestMirror
            if (foundMirror != null && bestMirrorScore > 0) {
                return foundMirror
            }
            // Deterministic lexicon fallback so Mirror & Palindrome mode always deals a mirror/palindrome rack
            val seedWord = findSeedMirrorOrPalindromeWord(lexicon, maxLen = clampedSize, rng = rng)
            val seededTiles = seedWord?.let { buildRackFromWord(it, pool, clampedSize, includeBlank, blankTile, rng) }
            if (seededTiles != null) {
                val words = findAllRackWords(seededTiles, lexicon)
                return PracticeChallenge(
                    tiles = seededTiles,
                    validWords = words,
                    bestScore = words.firstOrNull()?.score ?: 0,
                    hasBingo = words.any { it.isBingo },
                    mode = mode
                )
            }
            return bestMirror ?: PracticeChallenge(drawRack(pool), emptyList(), 0, false, mode)
        }

        var bestFallback: PracticeChallenge? = null
        repeat(24) {
            val drawn = drawRack(pool)
            val words = findAllRackWords(drawn, lexicon)
            val challenge = PracticeChallenge(
                tiles = drawn,
                validWords = words,
                bestScore = words.firstOrNull()?.score ?: 0,
                hasBingo = words.any { it.isBingo },
                mode = mode
            )
            if (challenge.hasBingo || (words.size >= 6 && (words.firstOrNull()?.word?.length ?: 0) >= 5)) {
                return challenge
            }
            val currentBest = bestFallback
            if (currentBest == null || words.size > currentBest.validWords.size) {
                bestFallback = challenge
            }
        }
        return bestFallback ?: PracticeChallenge(drawRack(pool), emptyList(), 0, false, mode)
    }

    private fun buildRackFromWord(
        seedWord: String,
        pool: List<Tile>,
        rackSize: Int,
        includeBlank: Boolean,
        blankTile: Tile,
        rng: Random
    ): List<Tile>? {
        val remainingPool = pool.toMutableList()
        val seededTiles = mutableListOf<Tile>()
        val letters = seedWord.map { it.toString() }.toMutableList()
        val blankReplaceIdx = if (includeBlank && letters.isNotEmpty()) rng.nextInt(letters.size) else -1
        for ((idxLetter, sym) in letters.withIndex()) {
            if (idxLetter == blankReplaceIdx) {
                seededTiles += blankTile
                continue
            }
            val idx = remainingPool.indexOfFirst { it.symbol.equals(sym, ignoreCase = true) }
            if (idx >= 0) {
                seededTiles += remainingPool.removeAt(idx)
            } else {
                // The selected distribution cannot supply this letter; don't invent a tile outside it.
                return null
            }
        }
        remainingPool.shuffle(rng)
        while (seededTiles.size < rackSize && remainingPool.isNotEmpty()) {
            seededTiles += remainingPool.removeAt(0)
        }
        seededTiles.shuffle(rng)
        return seededTiles.take(rackSize)
    }

    private fun findSeedWordOfLength(
        lexicon: CompositeLexicon,
        targetLen: Int,
        rng: Random
    ): String? {
        val candidates = mutableListOf<String>()
        val buf = StringBuilder()
        var visited = 0
        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, depth: Int) {
            if (candidates.size >= 40 || visited >= 10_000) return
            if (depth == targetLen && node.isTerminal) {
                val w = buf.toString()
                if (lexicon.isValidWord(w)) candidates += w
                return
            }
            if (depth >= targetLen) return
            val entries = node.children.entries.toList().shuffled(rng)
            for ((sym, child) in entries) {
                visited++
                if (visited >= 10_000) return
                val prevLen = buf.length
                buf.append(sym)
                dfs(child, depth + 1)
                buf.setLength(prevLen)
                if (candidates.size >= 40) return
            }
        }
        dfs(lexicon.root, 0)
        return candidates.takeIf { it.isNotEmpty() }?.random(rng)
    }

    private fun findSeedMirrorOrPalindromeWord(
        lexicon: CompositeLexicon,
        maxLen: Int,
        rng: Random
    ): String? {
        val candidates = mutableListOf<String>()
        val buf = StringBuilder()
        var visited = 0
        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, depth: Int) {
            if (candidates.size >= 24 || visited >= 6000) return
            if (depth in 3..maxLen && node.isTerminal) {
                val w = buf.toString()
                val rev = w.reversed()
                if (lexicon.isValidWord(w) && lexicon.isValidWord(rev)) {
                    candidates += w
                }
            }
            if (depth >= maxLen) return
            val children = node.children.entries.toList()
            for ((sym, child) in children) {
                visited++
                if (visited >= 6000) return
                val prevLen = buf.length
                buf.append(sym)
                dfs(child, depth + 1)
                buf.setLength(prevLen)
                if (candidates.size >= 24) return
            }
        }
        dfs(lexicon.root, 0)
        return candidates.takeIf { it.isNotEmpty() }?.random(rng)
    }

    fun evaluateGuess(
        challenge: PracticeChallenge,
        rawGuess: String,
        profile: LanguageProfile,
        lexicon: CompositeLexicon
    ): GuessEvaluation {
        val norm = profile.normalizeWord(rawGuess)
        if (norm.length < 2) {
            return GuessEvaluation(false, norm, rejectReason = GuessRejectReason.EMPTY)
        }
        // Check if formable from challenge tiles
        val avail = HashMap<String, Int>()
        val ptsBySym = HashMap<String, Int>()
        var blanks = 0
        for (t in challenge.tiles) {
            if (t.isBlank) blanks++ else {
                avail[t.symbol] = (avail[t.symbol] ?: 0) + 1
                ptsBySym[t.symbol] = t.points
            }
        }
        val tokens = profile.tokenize(norm, useDigraphs = false)
        var score = 0
        for (tok in tokens) {
            val cnt = avail[tok] ?: 0
            if (cnt > 0) {
                avail[tok] = cnt - 1
                score += ptsBySym[tok] ?: 1
            } else if (blanks > 0) {
                blanks--
            } else {
                return GuessEvaluation(false, norm, rejectReason = GuessRejectReason.CANNOT_FORM_FROM_RACK)
            }
        }
        if (!lexicon.isValidWord(norm)) {
            return GuessEvaluation(false, norm, rejectReason = GuessRejectReason.NOT_IN_LEXICON)
        }
        val isBingo = tokens.size == challenge.tiles.size
        val finalScore = score + if (isBingo) 50 else 0
        val isPalindrome = norm.length >= 2 && norm == norm.reversed()
        val revWord = if (!isPalindrome && norm.length >= 2) {
            val rev = norm.reversed()
            if (lexicon.isValidWord(rev)) rev else null
        } else {
            null
        }
        return GuessEvaluation(
            isValid = true,
            normalizedWord = norm,
            score = finalScore,
            isBingo = isBingo,
            isBestPossible = finalScore >= challenge.bestScore && challenge.bestScore > 0,
            isPalindrome = isPalindrome,
            reverseWord = revWord
        )
    }

    enum class CuratedDeckKind {
        TWO_LETTER,
        Q_WITHOUT_U,
        THREE_LETTER_POWER,
        VOWEL_DUMPS,
        CONSONANT_DUMPS,
        BINGO_STEMS
    }

    fun buildCuratedDeck(
        lexicon: CompositeLexicon,
        kind: CuratedDeckKind,
        maxResults: Int = 200
    ): List<String> = when (kind) {
        CuratedDeckKind.TWO_LETTER -> findTwoLetterWords(lexicon, maxResults)
        CuratedDeckKind.Q_WITHOUT_U -> findQWithoutUWords(lexicon, maxResults)
        CuratedDeckKind.THREE_LETTER_POWER -> findThreeLetterPowerWords(lexicon, maxResults)
        CuratedDeckKind.VOWEL_DUMPS -> findVowelDumpWords(lexicon, maxResults)
        CuratedDeckKind.CONSONANT_DUMPS -> findConsonantDumpWords(lexicon, maxResults)
        CuratedDeckKind.BINGO_STEMS -> findBingoStemWords(lexicon, maxResults)
    }

    fun findTwoLetterWords(
        lexicon: CompositeLexicon,
        maxResults: Int = 200
    ): List<String> {
        val out = mutableListOf<String>()
        for ((s1, n1) in lexicon.root.children.entries.sortedBy { it.key }) {
            for ((s2, n2) in n1.children.entries.sortedBy { it.key }) {
                if (n2.isTerminal) {
                    val word = s1 + s2
                    if (word.length == 2 && lexicon.isValidWord(word)) {
                        out += word
                        if (out.size >= maxResults) return out
                    }
                }
            }
        }
        return out
    }

    fun findQWithoutUWords(
        lexicon: CompositeLexicon,
        maxResults: Int = 200
    ): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, hasQ: Boolean, hasU: Boolean, depth: Int) {
            if (out.size >= maxResults || depth > 8) return
            if (node.isTerminal && depth >= 2 && hasQ && !hasU) {
                val word = buf.toString()
                if (lexicon.isValidWord(word)) {
                    out += word
                    if (out.size >= maxResults) return
                }
            }
            if (depth == 8) return
            for ((sym, child) in node.children.entries.sortedBy { it.key }) {
                val nextHasU = hasU || sym.contains('U', ignoreCase = true)
                if (nextHasU) continue
                val nextHasQ = hasQ || sym.contains('Q', ignoreCase = true)
                val prevLen = buf.length
                buf.append(sym)
                dfs(child, nextHasQ, false, depth + 1)
                buf.setLength(prevLen)
                if (out.size >= maxResults) return
            }
        }
        dfs(lexicon.root, hasQ = false, hasU = false, depth = 0)
        return out.sortedWith(compareBy<String> { it.length }.thenBy { it })
    }

    fun findThreeLetterPowerWords(
        lexicon: CompositeLexicon,
        maxResults: Int = 180
    ): List<String> {
        val powerLetters = setOf('J', 'Q', 'X', 'Z', 'K', 'V', 'W', 'Y')
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, depth: Int, hasPower: Boolean) {
            if (out.size >= maxResults) return
            if (depth == 3) {
                if (node.isTerminal && hasPower) {
                    val w = buf.toString()
                    if (lexicon.isValidWord(w)) out += w
                }
                return
            }
            for ((sym, child) in node.children.entries.sortedBy { it.key }) {
                val p = hasPower || sym.any { it.uppercaseChar() in powerLetters }
                val prev = buf.length
                buf.append(sym)
                dfs(child, depth + 1, p)
                buf.setLength(prev)
                if (out.size >= maxResults) return
            }
        }
        dfs(lexicon.root, 0, false)
        return out
    }

    fun findVowelDumpWords(
        lexicon: CompositeLexicon,
        maxResults: Int = 180
    ): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, depth: Int, vowels: Int) {
            if (out.size >= maxResults || depth > 6) return
            if (depth in 3..6 && node.isTerminal) {
                val ratio = vowels.toDouble() / depth.toDouble()
                if (vowels >= 3 && ratio >= 0.66) {
                    val w = buf.toString()
                    if (lexicon.isValidWord(w)) out += w
                }
            }
            if (depth == 6) return
            for ((sym, child) in node.children.entries.sortedBy { it.key }) {
                val isV = RackLeaveEvaluator.isVowel(sym)
                val maxPossibleVowels = vowels + (if (isV) 1 else 0) + (6 - depth - 1)
                if (maxPossibleVowels < 3) continue
                val prev = buf.length
                buf.append(sym)
                dfs(child, depth + 1, vowels + if (isV) 1 else 0)
                buf.setLength(prev)
                if (out.size >= maxResults) return
            }
        }
        dfs(lexicon.root, 0, 0)
        return out.sortedWith(compareBy<String> { it.length }.thenBy { it })
    }

    fun findConsonantDumpWords(
        lexicon: CompositeLexicon,
        maxResults: Int = 180
    ): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, depth: Int, vowels: Int) {
            if (out.size >= maxResults || depth > 5) return
            if (depth in 3..5 && node.isTerminal && vowels == 0) {
                val w = buf.toString()
                if (lexicon.isValidWord(w)) out += w
            }
            if (depth == 5) return
            for ((sym, child) in node.children.entries.sortedBy { it.key }) {
                if (RackLeaveEvaluator.isVowel(sym)) continue
                val prev = buf.length
                buf.append(sym)
                dfs(child, depth + 1, vowels)
                buf.setLength(prev)
                if (out.size >= maxResults) return
            }
        }
        dfs(lexicon.root, 0, 0)
        return out.sortedWith(compareBy<String> { it.length }.thenBy { it })
    }

    fun findBingoStemWords(
        lexicon: CompositeLexicon,
        maxResults: Int = 150
    ): List<String> {
        val stemPool = setOf('A', 'E', 'I', 'N', 'O', 'R', 'S', 'T', 'L', 'D')
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        var visited = 0
        fun dfs(node: com.competitivewords.core.lexicon.TrieNode, depth: Int, stemCount: Int) {
            if (out.size >= maxResults || visited >= 30_000) return
            if (depth == 7) {
                if (node.isTerminal && stemCount >= 6) {
                    val w = buf.toString()
                    if (lexicon.isValidWord(w)) out += w
                }
                return
            }
            if (stemCount + (7 - depth) < 6) return
            for ((sym, child) in node.children.entries.sortedBy { it.key }) {
                visited++
                if (visited >= 30_000) return
                val inStem = sym.length == 1 && sym[0].uppercaseChar() in stemPool
                val prev = buf.length
                buf.append(sym)
                dfs(child, depth + 1, stemCount + if (inStem) 1 else 0)
                buf.setLength(prev)
                if (out.size >= maxResults) return
            }
        }
        dfs(lexicon.root, 0, 0)
        return out
    }

    // ---- Interactive Hook Master Drill ----

    enum class HookDirection {
        FRONT,
        BACK
    }

    data class HookDrillChallenge(
        val baseWord: String,
        val direction: HookDirection,
        val validHooks: Set<String>,
        val candidateLetters: List<String>
    )

    fun generateHookDrill(
        lexicon: CompositeLexicon,
        rng: Random = Random.Default
    ): HookDrillChallenge? {
        val alphabet = lexicon.root.children.keys.filter { it.length == 1 }.sorted()
        if (alphabet.size < 6) return null
        val seedWords = mutableListOf<String>()
        val buf = StringBuilder()
        var visited = 0
        fun collect(node: com.competitivewords.core.lexicon.TrieNode, depth: Int) {
            if (seedWords.size >= 140 || visited >= 8_000) return
            if (depth in 2..4 && node.isTerminal) {
                val w = buf.toString()
                if (lexicon.isValidWord(w)) seedWords += w
            }
            if (depth >= 4) return
            for ((sym, child) in node.children.entries.toList().shuffled(rng)) {
                visited++
                if (visited >= 8_000) return
                val prev = buf.length
                buf.append(sym)
                collect(child, depth + 1)
                buf.setLength(prev)
                if (seedWords.size >= 140) return
            }
        }
        collect(lexicon.root, 0)
        if (seedWords.isEmpty()) return null

        val shuffledSeeds = seedWords.shuffled(rng)
        var fallback: HookDrillChallenge? = null
        for (word in shuffledSeeds) {
            val dir = if (rng.nextBoolean()) HookDirection.BACK else HookDirection.FRONT
            val valid = alphabet.filter { sym ->
                if (dir == HookDirection.FRONT) lexicon.isValidWord(sym + word)
                else lexicon.isValidWord(word + sym)
            }.toSet()
            if (valid.isEmpty()) continue
            val distractors = alphabet.filterNot { it in valid }.shuffled(rng)
            val chosenValid = valid.shuffled(rng).take(6)
            val chosenDistractors = distractors.take((10 - chosenValid.size).coerceAtLeast(3))
            val candidates = (chosenValid + chosenDistractors).sorted()
            val drill = HookDrillChallenge(
                baseWord = word,
                direction = dir,
                validHooks = valid.intersect(candidates.toSet()),
                candidateLetters = candidates
            )
            if (drill.validHooks.size in 2..5) return drill
            if (fallback == null) fallback = drill
        }
        return fallback
    }

    // ---- Interactive Rack Leave Coach Quiz ----

    data class LeaveQuizOption(
        val word: String,
        val score: Int,
        val leaveSymbols: List<String>,
        val leaveEquity: Double,
        val totalEquity: Double,
        val reasonCode: RackLeaveEvaluator.LeaveReasonCode
    )

    data class LeaveCoachQuiz(
        val rack: List<Tile>,
        val options: List<LeaveQuizOption>,
        val bestOptionIndex: Int
    )

    fun generateLeaveCoachQuiz(
        lexicon: CompositeLexicon,
        distribution: TileDistribution,
        englishValues: Boolean = true,
        rng: Random = Random.Default
    ): LeaveCoachQuiz? {
        val pool = distribution.expandToBagTiles()
        var bestQuiz: LeaveCoachQuiz? = null
        var bestSpread = -1.0

        repeat(30) {
            val rack = pool.shuffled(rng).take(7)
            val rackWords = findAllRackWords(rack, lexicon, fullRackBonus = 50, maxResults = 50)
                .filter { it.word.length in 2..6 } // leave at least 1 tile so leave coaching is meaningful
            if (rackWords.size < 4) return@repeat

            val scoredOptions = rackWords.mapNotNull { sw ->
                val remaining = rack.toMutableList()
                for (ch in sw.word) {
                    val sym = ch.toString()
                    val exactIdx = remaining.indexOfFirst { !it.isBlank && it.symbol.equals(sym, ignoreCase = true) }
                    if (exactIdx >= 0) {
                        remaining.removeAt(exactIdx)
                    } else {
                        val blankIdx = remaining.indexOfFirst { it.isBlank }
                        if (blankIdx >= 0) remaining.removeAt(blankIdx) else return@mapNotNull null
                    }
                }
                val analysis = RackLeaveEvaluator.analyzeLeave(rack, remaining, englishValues)
                val totalEq = sw.score + analysis.leaveEquity
                LeaveQuizOption(
                    word = sw.word,
                    score = sw.score,
                    leaveSymbols = analysis.keptSymbols,
                    leaveEquity = analysis.leaveEquity,
                    totalEquity = totalEq,
                    reasonCode = analysis.reasonCode
                )
            }
            if (scoredOptions.size < 3) return@repeat

            val bestEquityOpt = scoredOptions.maxByOrNull { it.totalEquity } ?: return@repeat
            val bestRawOpt = scoredOptions.maxByOrNull { it.score } ?: return@repeat
            val selected = linkedMapOf<String, LeaveQuizOption>()
            selected[bestEquityOpt.word] = bestEquityOpt
            if (bestRawOpt.word !in selected) selected[bestRawOpt.word] = bestRawOpt
            val others = scoredOptions
                .filter { it.word !in selected }
                .sortedByDescending { it.score }
            for (alt in others) {
                if (selected.size >= 4) break
                // Avoid near-duplicate words with identical score & leave
                if (selected.values.none { it.score == alt.score && it.leaveSymbols.sorted() == alt.leaveSymbols.sorted() }) {
                    selected[alt.word] = alt
                }
            }
            if (selected.size < 3) return@repeat

            val shuffled = selected.values.toList().shuffled(rng)
            val bestIdx = shuffled.indices.maxByOrNull { shuffled[it].totalEquity } ?: 0
            val secondBestEq = shuffled.filterIndexed { i, _ -> i != bestIdx }.maxOf { it.totalEquity }
            val spread = shuffled[bestIdx].totalEquity - secondBestEq
            // A tie would mark an equally good answer wrong, so only keep quizzes with one best option.
            if (spread <= 1e-9) return@repeat
            val hasTradeoff = bestEquityOpt.word != bestRawOpt.word

            val quiz = LeaveCoachQuiz(rack = rack, options = shuffled, bestOptionIndex = bestIdx)
            if (hasTradeoff && spread >= 2.5) return quiz
            val weightedSpread = spread + if (hasTradeoff) 5.0 else 0.0
            if (weightedSpread > bestSpread) {
                bestSpread = weightedSpread
                bestQuiz = quiz
            }
        }
        return bestQuiz
    }
}
