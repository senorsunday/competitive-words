package com.competitivewords.core.tiles

import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.model.TileSpec
import kotlin.math.max
import kotlin.math.roundToInt

enum class TileRatioPreset {
    LANGUAGE_DEFAULT,
    VOWEL_BOOST,
    HIGH_VALUE_CHAOS,
    EXTRA_BLANKS,
    EQUAL_RATIOS,
    NO_RARE_TILES
}

enum class TileRatioCategory {
    VOWELS,
    CONSONANTS,
    HIGH_VALUE,
    BLANKS
}

data class TileRatioBreakdown(
    val totalTiles: Int,
    val vowelCount: Int,
    val consonantCount: Int,
    val blankCount: Int,
    val vowelPercent: Int,
    val consonantPercent: Int,
    val blankPercent: Int,
    val averagePoints: Double,
    val excludedCount: Int
)

/**
 * Pure-Kotlin utilities for customizing tile bag ratios and point distributions
 * in custom rulesets across all supported languages.
 */
object TileRatioPresets {

    private val VOWEL_CHARS = setOf(
        'A', 'E', 'I', 'O', 'U',
        'À', 'Á', 'Â', 'Ã', 'Ä', 'Å', 'Æ',
        'È', 'É', 'Ê', 'Ë',
        'Ì', 'Í', 'Î', 'Ï',
        'Ò', 'Ó', 'Ô', 'Õ', 'Ö', 'Ø', 'Œ',
        'Ù', 'Ú', 'Û', 'Ü',
        'Ą', 'Ę', 'Ó',
        // Greek vowels
        'Α', 'Ε', 'Η', 'Ι', 'Ο', 'Υ', 'Ω',
        // Cyrillic vowels (Russian & Ukrainian)
        'А', 'Е', 'Ё', 'И', 'О', 'У', 'Ы', 'Э', 'Ю', 'Я', 'Є', 'І', 'Ї'
    )

    fun isVowelSymbol(symbol: String): Boolean {
        if (symbol.isEmpty()) return false
        return symbol.uppercase().all { it in VOWEL_CHARS }
    }

    /**
     * Merges a saved [custom] distribution against [languageBase] so the editor always displays
     * every tile from the selected language(s) (with `count = 0` for any excluded symbols),
     * while preserving custom counts, custom points, and any extra symbols.
     */
    fun alignWithBase(custom: TileDistribution, languageBase: TileDistribution): List<TileSpec> {
        val customBlank = custom.specs.firstOrNull { it.isBlank }
        val customBySymbol = custom.specs.filter { !it.isBlank }.associateBy { it.symbol }
        val baseBlank = languageBase.specs.firstOrNull { it.isBlank }
        val seen = HashSet<String>()
        val result = ArrayList<TileSpec>(languageBase.specs.size + 4)

        val blankSpec = customBlank ?: baseBlank?.copy(count = 0) ?: TileSpec("", 0, 0, isBlank = true)
        result.add(blankSpec.copy(symbol = "", points = 0, isBlank = true))

        for (spec in languageBase.specs) {
            if (spec.isBlank) continue
            seen.add(spec.symbol)
            val override = customBySymbol[spec.symbol]
            result.add(override ?: spec.copy(count = 0))
        }
        for (spec in custom.specs) {
            if (!spec.isBlank && spec.symbol !in seen) {
                seen.add(spec.symbol)
                result.add(spec)
            }
        }
        return result
    }

    /**
     * Converts an editor list of [TileSpec]s (which may include 0-count rows) into a clean
     * [TileDistribution] containing only active tiles (`count > 0`), or `null` if invalid/empty.
     */
    fun toActiveDistribution(specs: List<TileSpec>): TileDistribution? {
        val active = specs.filter { it.count > 0 }.map { spec ->
            if (spec.isBlank) TileSpec("", spec.count.coerceIn(1, 999), 0, isBlank = true)
            else TileSpec(spec.symbol, spec.count.coerceIn(1, 999), spec.points.coerceIn(0, 50), isBlank = false)
        }
        if (active.none { !it.isBlank }) return null
        return TileDistribution(active)
    }

    fun applyPreset(languageBase: TileDistribution, preset: TileRatioPreset): List<TileSpec> {
        val baseOrdered = orderBaseSpecs(languageBase)
        return when (preset) {
            TileRatioPreset.LANGUAGE_DEFAULT -> baseOrdered
            TileRatioPreset.VOWEL_BOOST -> baseOrdered.map { spec ->
                if (!spec.isBlank && isVowelSymbol(spec.symbol)) {
                    spec.copy(count = max(spec.count + 1, (spec.count * 1.5).roundToInt()).coerceAtMost(99))
                } else {
                    spec
                }
            }
            TileRatioPreset.HIGH_VALUE_CHAOS -> baseOrdered.map { spec ->
                when {
                    spec.isBlank -> spec.copy(count = (spec.count + 2).coerceAtMost(99))
                    spec.points >= 4 -> spec.copy(count = max(spec.count + 1, spec.count * 2).coerceAtMost(99))
                    else -> spec
                }
            }
            TileRatioPreset.EXTRA_BLANKS -> baseOrdered.map { spec ->
                if (spec.isBlank) spec.copy(count = (spec.count + 4).coerceAtMost(99)) else spec
            }
            TileRatioPreset.EQUAL_RATIOS -> {
                val targetEach = if (baseOrdered.size > 40) 2 else 4
                baseOrdered.map { spec ->
                    if (spec.isBlank) spec.copy(count = max(2, targetEach / 2))
                    else spec.copy(count = targetEach)
                }
            }
            TileRatioPreset.NO_RARE_TILES -> {
                val hasNonRare = baseOrdered.any { !it.isBlank && it.points < 8 }
                baseOrdered.map { spec ->
                    if (hasNonRare && !spec.isBlank && spec.points >= 8) spec.copy(count = 0) else spec
                }
            }
        }
    }

    fun adjustCategory(
        specs: List<TileSpec>,
        category: TileRatioCategory,
        delta: Int
    ): List<TileSpec> {
        val next = specs.map { spec ->
            val matches = when (category) {
                TileRatioCategory.BLANKS -> spec.isBlank
                TileRatioCategory.VOWELS -> !spec.isBlank && isVowelSymbol(spec.symbol)
                TileRatioCategory.CONSONANTS -> !spec.isBlank && !isVowelSymbol(spec.symbol)
                TileRatioCategory.HIGH_VALUE -> !spec.isBlank && spec.points >= 4
            }
            if (!matches) {
                spec
            } else {
                val updated = (spec.count + delta).coerceIn(0, 99)
                spec.copy(count = updated)
            }
        }
        // Prevent zeroing out every single non-blank tile
        return if (next.any { !it.isBlank && it.count > 0 }) next else specs
    }

    fun computeBreakdown(specs: List<TileSpec>): TileRatioBreakdown {
        var vowels = 0
        var consonants = 0
        var blanks = 0
        var totalPoints = 0
        var excluded = 0
        for (spec in specs) {
            if (spec.count <= 0) {
                if (!spec.isBlank) excluded++
                continue
            }
            totalPoints += spec.count * spec.points
            when {
                spec.isBlank -> blanks += spec.count
                isVowelSymbol(spec.symbol) -> vowels += spec.count
                else -> consonants += spec.count
            }
        }
        val total = vowels + consonants + blanks
        if (total <= 0) {
            return TileRatioBreakdown(0, 0, 0, 0, 0, 0, 0, 0.0, excluded)
        }
        val vPct = ((vowels * 100.0) / total).roundToInt()
        val bPct = ((blanks * 100.0) / total).roundToInt()
        val cPct = (100 - vPct - bPct).coerceAtLeast(0)
        return TileRatioBreakdown(
            totalTiles = total,
            vowelCount = vowels,
            consonantCount = consonants,
            blankCount = blanks,
            vowelPercent = vPct,
            consonantPercent = cPct,
            blankPercent = bPct,
            averagePoints = totalPoints.toDouble() / total.toDouble(),
            excludedCount = excluded
        )
    }

    fun orderBaseSpecs(languageBase: TileDistribution): List<TileSpec> {
        val blanks = languageBase.specs.filter { it.isBlank }
        val letters = languageBase.specs.filter { !it.isBlank }
        val blankSpec = if (blanks.isNotEmpty()) {
            TileSpec("", blanks.sumOf { it.count }, 0, isBlank = true)
        } else {
            TileSpec("", 0, 0, isBlank = true)
        }
        return listOf(blankSpec) + letters
    }
}
