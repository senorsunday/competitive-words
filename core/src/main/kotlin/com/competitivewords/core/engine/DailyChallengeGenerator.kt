package com.competitivewords.core.engine

import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import java.time.LocalDate
import kotlin.random.Random

/**
 * Deterministic Daily Seeded Solo Challenge generator (Issue #18, #54).
 * Everyone playing on the same ISO date (`YYYY-MM-DD`) and language receives the exact
 * same board layout, tile bag draw sequence, and AI opponent profile.
 */
object DailyChallengeGenerator {

    data class DailyChallengeSpec(
        val isoDate: String,
        val seed: Long,
        val ruleset: Ruleset,
        val shuffledBag: List<Tile>,
        val aiTier: Int,
        val aiStyle: AiStyle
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

    fun buildDailySpec(
        isoDate: String = LocalDate.now().toString(),
        languageCode: String = "en",
        lexiconRefs: List<LexiconRef> = emptyList()
    ): DailyChallengeSpec {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val seed = seedForDate(isoDate, cleanLang)
        val rng = Random(seed)

        // Rotate engaging classic & symmetric-random 15x15 daily boards deterministically
        val useSymmetric = rng.nextInt(3) == 0
        val bonusSpec = if (useSymmetric) {
            BonusLayoutSpec(kind = BonusLayoutKind.SYMMETRIC_RANDOM, seed = seed)
        } else {
            BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed)
        }
        val ruleset = Ruleset(
            id = "daily-$isoDate-$cleanLang",
            name = "Daily $isoDate",
            boardWidth = 15,
            boardHeight = 15,
            topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
            bonusLayout = bonusSpec,
            languageCodes = listOf(cleanLang),
            lexiconRefs = lexiconRefs,
            overrideLock = true
        )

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
            aiStyle = aiStyle
        )
    }
}
