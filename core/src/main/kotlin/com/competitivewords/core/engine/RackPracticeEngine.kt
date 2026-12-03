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

    data class ScoredPracticeWord(
        val word: String,
        val score: Int,
        val isBingo: Boolean
    )

    data class PracticeChallenge(
        val tiles: List<Tile>,
        val validWords: List<ScoredPracticeWord>,
        val bestScore: Int,
        val hasBingo: Boolean
    )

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
        val rejectReason: GuessRejectReason? = null
    )

    data class LookupResult(
        val normalizedQuery: String,
        val isExactMatch: Boolean,
        val prefixSuggestions: List<String>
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
        val tokens = profile.tokenize(norm, useDigraphs = false)
        var node = lexicon.root
        for (tok in tokens) {
            node = node.children[tok] ?: return LookupResult(norm, exact, emptyList())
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
        return LookupResult(norm, exact, suggestions)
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
                ScoredPracticeWord(w, sc, isBingo)
            }
            .sortedWith(compareByDescending<ScoredPracticeWord> { it.score }.thenByDescending { it.word.length }.thenBy { it.word })
            .take(maxResults)
    }

    /**
     * Generates a playable rack challenge from [distribution] guaranteed to contain valid words in [lexicon].
     */
    fun generateChallenge(
        lexicon: CompositeLexicon,
        distribution: TileDistribution,
        rackSize: Int = 7,
        rng: Random = Random.Default
    ): PracticeChallenge {
        val pool = distribution.expandToBagTiles().filterNot { it.isBlank }
        var bestFallback: PracticeChallenge? = null
        repeat(24) {
            val drawn = pool.shuffled(rng).take(rackSize)
            val words = findAllRackWords(drawn, lexicon)
            val challenge = PracticeChallenge(
                tiles = drawn,
                validWords = words,
                bestScore = words.firstOrNull()?.score ?: 0,
                hasBingo = words.any { it.isBingo }
            )
            if (challenge.hasBingo || (words.size >= 6 && (words.firstOrNull()?.word?.length ?: 0) >= 5)) {
                return challenge
            }
            val currentBest = bestFallback
            if (currentBest == null || words.size > currentBest.validWords.size) {
                bestFallback = challenge
            }
        }
        return bestFallback ?: PracticeChallenge(pool.take(rackSize), emptyList(), 0, false)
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
        return GuessEvaluation(
            isValid = true,
            normalizedWord = norm,
            score = finalScore,
            isBingo = isBingo,
            isBestPossible = finalScore >= challenge.bestScore && challenge.bestScore > 0
        )
    }
}
