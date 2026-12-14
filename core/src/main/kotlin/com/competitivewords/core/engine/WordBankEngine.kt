package com.competitivewords.core.engine

import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Pure-Kotlin personal Word Bank model and study-rack builder so players can bookmark
 * interesting or high-scoring words and practice spotting them in rack drills.
 */
data class WordBankEntry(
    val word: String,
    val languageCode: String = "en",
    val bestScore: Int = 0,
    val note: String = "",
    val addedEpochMs: Long = 0L,
    val masteryLevel: Int = 0, // 0..5
    val reviewCount: Int = 0,
    val nextReviewEpochMs: Long = 0L
)

object WordBankEngine {

    const val MAX_MASTERY_LEVEL = 5
    private val REVIEW_INTERVAL_HOURS = longArrayOf(12L, 24L, 72L, 168L, 336L, 720L)

    fun normalize(raw: String): String =
        raw.trim().uppercase().filter { it.isLetter() }

    fun contains(entries: List<WordBankEntry>, word: String): Boolean {
        val norm = normalize(word)
        if (norm.isEmpty()) return false
        return entries.any { it.word.equals(norm, ignoreCase = true) }
    }

    fun addOrUpdate(
        entries: List<WordBankEntry>,
        word: String,
        languageCode: String = "en",
        bestScore: Int = 0,
        note: String = "",
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<WordBankEntry> {
        val norm = normalize(word)
        if (norm.length < 2) return entries
        val existing = entries.firstOrNull { it.word.equals(norm, ignoreCase = true) }
        val updated = if (existing != null) {
            existing.copy(
                bestScore = maxOf(existing.bestScore, bestScore),
                note = note.ifBlank { existing.note }
            )
        } else {
            WordBankEntry(
                word = norm,
                languageCode = languageCode.ifBlank { "en" },
                bestScore = bestScore.coerceAtLeast(0),
                note = note,
                addedEpochMs = nowEpochMs,
                masteryLevel = 0,
                reviewCount = 0,
                nextReviewEpochMs = nowEpochMs
            )
        }
        return listOf(updated) + entries.filterNot { it.word.equals(norm, ignoreCase = true) }
    }

    fun remove(entries: List<WordBankEntry>, word: String): List<WordBankEntry> {
        val norm = normalize(word)
        return entries.filterNot { it.word.equals(norm, ignoreCase = true) }
    }

    fun filter(entries: List<WordBankEntry>, query: String): List<WordBankEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return entries
        val q = normalize(trimmed)
        return entries.filter {
            (q.isNotEmpty() && it.word.contains(q, ignoreCase = true)) ||
                it.note.contains(trimmed, ignoreCase = true)
        }
    }

    fun dueForReview(
        entries: List<WordBankEntry>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<WordBankEntry> = entries
        .filter { it.nextReviewEpochMs <= nowEpochMs }
        .sortedWith(
            compareBy<WordBankEntry> { it.masteryLevel }
                .thenBy { it.nextReviewEpochMs }
                .thenBy { it.addedEpochMs }
        )

    fun recordReview(
        entries: List<WordBankEntry>,
        word: String,
        remembered: Boolean,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<WordBankEntry> {
        val norm = normalize(word)
        if (norm.isEmpty()) return entries
        return entries.map { entry ->
            if (!entry.word.equals(norm, ignoreCase = true)) {
                entry
            } else {
                val nextLevel = if (remembered) (entry.masteryLevel + 1).coerceAtMost(5) else 0
                val delayMs = if (remembered) {
                    REVIEW_INTERVAL_HOURS[nextLevel.coerceIn(0, REVIEW_INTERVAL_HOURS.lastIndex)] * 3_600_000L
                } else {
                    15L * 60_000L // Retry in 15 minutes when missed
                }
                entry.copy(
                    masteryLevel = nextLevel,
                    reviewCount = entry.reviewCount + 1,
                    nextReviewEpochMs = nowEpochMs + delayMs
                )
            }
        }
    }

    /**
     * Generates a shuffled practice rack containing every symbol of [entry.word] (up to [rackSize])
     * padded with random tiles from the active distribution so the player can drill spotting it.
     */
    fun buildStudyRack(
        entry: WordBankEntry,
        ruleset: Ruleset = Ruleset.classic(),
        rackSize: Int = 7,
        random: Random = Random.Default
    ): List<Tile> {
        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val pointsBySymbol = dist.specs.associate { it.symbol to it.points }
        val nonBlankSpecs = dist.specs.filter { !it.isBlank && it.count > 0 }
        val wordChars = normalize(entry.word).map { it.toString() }.take(rackSize.coerceAtLeast(2))
        var nextId = 1
        val rack = mutableListOf<Tile>()
        for (sym in wordChars) {
            rack += Tile(
                id = nextId++,
                symbol = sym,
                points = pointsBySymbol[sym] ?: 1,
                isBlank = false
            )
        }
        while (rack.size < rackSize && nonBlankSpecs.isNotEmpty()) {
            val pick = nonBlankSpecs[random.nextInt(nonBlankSpecs.size)]
            rack += Tile(
                id = nextId++,
                symbol = pick.symbol,
                points = pick.points,
                isBlank = false
            )
        }
        return rack.shuffled(random)
    }
}
