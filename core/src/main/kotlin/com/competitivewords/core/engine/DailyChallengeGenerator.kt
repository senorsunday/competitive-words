package com.competitivewords.core.engine

import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random

/**
 * Deterministic Daily Seeded Solo Challenge generator (Issue #18, #54).
 * Everyone playing on the same ISO date (`YYYY-MM-DD`) and language receives the exact
 * same board layout, themed ruleset rotation, tile bag draw sequence, and AI opponent profile.
 */
object DailyChallengeGenerator {

    enum class DailyTheme {
        CLASSIC,
        SYMMETRIC,
        BLITZ_9X9,
        MIRROR_PALINDROMES,
        TORUS_WRAP
    }

    data class DailyChallengeSpec(
        val isoDate: String,
        val seed: Long,
        val ruleset: Ruleset,
        val shuffledBag: List<Tile>,
        val aiTier: Int,
        val aiStyle: AiStyle,
        val theme: DailyTheme = DailyTheme.CLASSIC
    )

    fun seedForDate(isoDate: String, languageCode: String = "en"): Long {
        val input = "cw-daily-v1|$isoDate|${languageCode.lowercase()}"
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        for (ch in input) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    fun themeForDate(isoDate: String, seed: Long): DailyTheme {
        val dow = runCatching { LocalDate.parse(isoDate).dayOfWeek }.getOrNull()
        return when (dow) {
            DayOfWeek.WEDNESDAY -> DailyTheme.BLITZ_9X9
            DayOfWeek.FRIDAY -> DailyTheme.MIRROR_PALINDROMES
            DayOfWeek.SUNDAY -> DailyTheme.TORUS_WRAP
            else -> {
                val rng = Random(seed)
                if (rng.nextInt(3) == 0) DailyTheme.SYMMETRIC else DailyTheme.CLASSIC
            }
        }
    }

    fun buildDailySpec(
        isoDate: String = LocalDate.now().toString(),
        languageCode: String = "en",
        lexiconRefs: List<LexiconRef> = emptyList()
    ): DailyChallengeSpec {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val seed = seedForDate(isoDate, cleanLang)
        val rng = Random(seed)
        val theme = themeForDate(isoDate, seed)

        // Consume one deterministic int so RNG stream stays well-mixed across all days
        rng.nextInt(3).let { }

        val ruleset = when (theme) {
            DailyTheme.BLITZ_9X9 -> Ruleset(
                id = "daily-$isoDate-$cleanLang",
                name = "Daily Blitz $isoDate",
                boardWidth = 9,
                boardHeight = 9,
                topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed),
                rackSize = 7,
                fullRackBonus = 40,
                minBagSizeForSwap = 3,
                languageCodes = listOf(cleanLang),
                lexiconRefs = lexiconRefs,
                overrideLock = true
            )
            DailyTheme.MIRROR_PALINDROMES -> Ruleset(
                id = "daily-$isoDate-$cleanLang",
                name = "Daily Mirror $isoDate",
                boardWidth = 15,
                boardHeight = 15,
                topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed),
                languageCodes = listOf(cleanLang),
                lexiconRefs = lexiconRefs,
                overrideLock = true,
                allowReverseHorizontal = true,
                allowReverseVertical = true,
                doubleBidirectionalWords = true,
                triplePalindromeWords = true
            )
            DailyTheme.TORUS_WRAP -> Ruleset(
                id = "daily-$isoDate-$cleanLang",
                name = "Daily Torus $isoDate",
                boardWidth = 15,
                boardHeight = 15,
                topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
                bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SYMMETRIC_RANDOM, seed = seed),
                languageCodes = listOf(cleanLang),
                lexiconRefs = lexiconRefs,
                overrideLock = true
            )
            DailyTheme.SYMMETRIC -> Ruleset(
                id = "daily-$isoDate-$cleanLang",
                name = "Daily $isoDate",
                boardWidth = 15,
                boardHeight = 15,
                topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SYMMETRIC_RANDOM, seed = seed),
                languageCodes = listOf(cleanLang),
                lexiconRefs = lexiconRefs,
                overrideLock = true
            )
            DailyTheme.CLASSIC -> Ruleset(
                id = "daily-$isoDate-$cleanLang",
                name = "Daily $isoDate",
                boardWidth = 15,
                boardHeight = 15,
                topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed),
                languageCodes = listOf(cleanLang),
                lexiconRefs = lexiconRefs,
                overrideLock = true
            )
        }

        val bag = LanguageRegistry.resolveTileDistribution(ruleset)
            .expandToBagTiles()
            .shuffled(rng)

        val aiTier = 6 + rng.nextInt(3) // Levels 6..8 (solid fair club-level daily challenge)
        val styles = AiStyle.values()
        val aiStyle = styles[rng.nextInt(styles.size)]

        return DailyChallengeSpec(
            isoDate = isoDate,
            seed = seed,
            ruleset = ruleset,
            shuffledBag = bag,
            aiTier = aiTier,
            aiStyle = aiStyle,
            theme = theme
        )
    }
}
