package com.competitivewords.core.engine

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.tiles.LanguageProfile
import kotlin.random.Random

/**
 * Pure-Kotlin Dictionary Lookup & Rack/Anagram Practice Drill engine.
 * Works offline against any installed CompositeLexicon and LanguageProfile.
 */
object RackPracticeEngine {

    enum class PracticeMode {
        STANDARD,
        MIRROR_PALINDROME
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
     * When [mode] is [PracticeMode.MIRROR_PALINDROME], prefers racks containing 3+ letter palindromes or
     * reversible word pairs (e.g., STAR / RATS, RADAR).
     */
    fun generateChallenge(
        lexicon: CompositeLexicon,
        distribution: TileDistribution,
        rackSize: Int = 7,
        rng: Random = Random.Default,
        mode: PracticeMode = PracticeMode.STANDARD
    ): PracticeChallenge {
        val pool = distribution.expandToBagTiles().filterNot { it.isBlank }
        if (mode == PracticeMode.MIRROR_PALINDROME) {
            var bestMirror: PracticeChallenge? = null
            var bestMirrorScore = -1
            repeat(40) {
                val drawn = pool.shuffled(rng).take(rackSize)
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
            val seedWord = findSeedMirrorOrPalindromeWord(lexicon, maxLen = rackSize, rng = rng)
            if (seedWord != null) {
                val remainingPool = pool.toMutableList()
                val seededTiles = mutableListOf<Tile>()
                for (ch in seedWord) {
                    val sym = ch.toString()
                    val idx = remainingPool.indexOfFirst { it.symbol.equals(sym, ignoreCase = true) }
                    if (idx >= 0) {
                        seededTiles += remainingPool.removeAt(idx)
                    } else {
                        seededTiles += Tile(id = 10_000 + seededTiles.size, symbol = sym, points = 1)
                    }
                }
                remainingPool.shuffle(rng)
                while (seededTiles.size < rackSize && remainingPool.isNotEmpty()) {
                    seededTiles += remainingPool.removeAt(0)
                }
                seededTiles.shuffle(rng)
                val words = findAllRackWords(seededTiles, lexicon)
                return PracticeChallenge(
                    tiles = seededTiles,
                    validWords = words,
                    bestScore = words.firstOrNull()?.score ?: 0,
                    hasBingo = words.any { it.isBingo },
                    mode = mode
                )
            }
            return bestMirror ?: PracticeChallenge(pool.take(rackSize), emptyList(), 0, false, mode)
        }

        var bestFallback: PracticeChallenge? = null
        repeat(24) {
            val drawn = pool.shuffled(rng).take(rackSize)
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
        return bestFallback ?: PracticeChallenge(pool.take(rackSize), emptyList(), 0, false, mode)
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
        Q_WITHOUT_U
    }

    fun buildCuratedDeck(
        lexicon: CompositeLexicon,
        kind: CuratedDeckKind,
        maxResults: Int = 200
    ): List<String> = when (kind) {
        CuratedDeckKind.TWO_LETTER -> findTwoLetterWords(lexicon, maxResults)
        CuratedDeckKind.Q_WITHOUT_U -> findQWithoutUWords(lexicon, maxResults)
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
}
