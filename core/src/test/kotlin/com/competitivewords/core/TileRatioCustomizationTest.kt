package com.competitivewords.core

import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.model.TileSpec
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.tiles.TileRatioCategory
import com.competitivewords.core.tiles.TileRatioPreset
import com.competitivewords.core.tiles.TileRatioPresets
import com.competitivewords.core.util.RulesetCodec
import com.competitivewords.core.util.SeededTurnCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TileRatioCustomizationTest {

    @Test
    fun presets_transformBaseDistributionAsExpected() {
        val base = LanguageRegistry.mergeLanguages(listOf("en"), splitDigraphs = false)
        val baseBreakdown = TileRatioPresets.computeBreakdown(TileRatioPresets.orderBaseSpecs(base))

        val vowelBoost = TileRatioPresets.applyPreset(base, TileRatioPreset.VOWEL_BOOST)
        val vowelBreakdown = TileRatioPresets.computeBreakdown(vowelBoost)
        assertTrue("Vowel boost should increase vowel count", vowelBreakdown.vowelCount > baseBreakdown.vowelCount)
        assertEquals(baseBreakdown.consonantCount, vowelBreakdown.consonantCount)

        val highChaos = TileRatioPresets.applyPreset(base, TileRatioPreset.HIGH_VALUE_CHAOS)
        val highBreakdown = TileRatioPresets.computeBreakdown(highChaos)
        assertTrue("High-value chaos should raise average points", highBreakdown.averagePoints > baseBreakdown.averagePoints)
        assertEquals(baseBreakdown.blankCount + 2, highBreakdown.blankCount)

        val extraBlanks = TileRatioPresets.applyPreset(base, TileRatioPreset.EXTRA_BLANKS)
        val blankBreakdown = TileRatioPresets.computeBreakdown(extraBlanks)
        assertEquals(baseBreakdown.blankCount + 4, blankBreakdown.blankCount)

        val equal = TileRatioPresets.applyPreset(base, TileRatioPreset.EQUAL_RATIOS)
        val nonBlankCounts = equal.filter { !it.isBlank }.map { it.count }.distinct()
        assertEquals(listOf(4), nonBlankCounts)

        val noRare = TileRatioPresets.applyPreset(base, TileRatioPreset.NO_RARE_TILES)
        assertTrue("8+ point tiles should be excluded", noRare.filter { !it.isBlank && it.points >= 8 }.all { it.count == 0 })
        val noRareBreakdown = TileRatioPresets.computeBreakdown(noRare)
        assertTrue(noRareBreakdown.excludedCount >= 4)
    }

    @Test
    fun adjustCategory_andAlignWithBase_preserveCustomizationsAndGuardAgainstEmptyBag() {
        val base = LanguageRegistry.mergeLanguages(listOf("en"), splitDigraphs = false)
        val ordered = TileRatioPresets.orderBaseSpecs(base)
        val boosted = TileRatioPresets.adjustCategory(ordered, TileRatioCategory.VOWELS, +2)
        val baseA = ordered.first { it.symbol == "A" }.count
        val boostedA = boosted.first { it.symbol == "A" }.count
        assertEquals(baseA + 2, boostedA)

        // Removing all letters must be guarded
        val allZeroAttempt = listOf(
            TileSpec("", 2, 0, isBlank = true),
            TileSpec("A", 1, 1, isBlank = false)
        )
        val afterGuard = TileRatioPresets.adjustCategory(allZeroAttempt, TileRatioCategory.VOWELS, -5)
        assertEquals(1, afterGuard.first { it.symbol == "A" }.count)

        // Active distribution strips 0-count entries; alignWithBase restores full alphabet
        val active = TileRatioPresets.toActiveDistribution(
            listOf(
                TileSpec("", 3, 0, isBlank = true),
                TileSpec("A", 10, 2, isBlank = false),
                TileSpec("Q", 0, 10, isBlank = false)
            )
        )
        assertNotNull(active)
        assertEquals(2, active!!.specs.size)

        val aligned = TileRatioPresets.alignWithBase(active, base)
        assertEquals(3, aligned.first { it.isBlank }.count)
        assertEquals(10, aligned.first { it.symbol == "A" }.count)
        assertEquals(2, aligned.first { it.symbol == "A" }.points)
        assertEquals(0, aligned.first { it.symbol == "Q" }.count)
        assertEquals(0, aligned.first { it.symbol == "Z" }.count)
        assertNull(TileRatioPresets.toActiveDistribution(listOf(TileSpec("", 2, 0, isBlank = true))))
    }

    @Test
    fun resolveTileDistribution_respectsCustomRatiosAndScalesSafely() {
        val custom = TileDistribution(
            listOf(
                TileSpec("", 4, 0, isBlank = true),
                TileSpec("A", 12, 1, isBlank = false),
                TileSpec("E", 16, 1, isBlank = false),
                TileSpec("T", 10, 2, isBlank = false),
                TileSpec("Z", 8, 12, isBlank = false)
            )
        )
        // Exact counts on standard 15x15 with no targetTileBagSize
        val exactRuleset = Ruleset.classic().copy(customTileDistribution = custom)
        val exactResolved = LanguageRegistry.resolveTileDistribution(exactRuleset)
        assertEquals(50, exactResolved.totalTiles)
        assertEquals(16, exactResolved.specs.first { it.symbol == "E" }.count)
        assertEquals(12, exactResolved.specs.first { it.symbol == "Z" }.points)

        // Proportional scaling with explicit targetTileBagSize
        val scaledRuleset = exactRuleset.copy(targetTileBagSize = 100)
        val scaledResolved = LanguageRegistry.resolveTileDistribution(scaledRuleset)
        assertEquals(100, scaledResolved.totalTiles)
        assertEquals(32, scaledResolved.specs.first { it.symbol == "E" }.count)
        assertEquals(8, scaledResolved.specs.first { it.isBlank }.count)

        // All-zero custom distribution falls back cleanly to language default without crashing
        val emptyCustom = Ruleset.classic().copy(
            customTileDistribution = TileDistribution(listOf(TileSpec("A", 0, 1, isBlank = false)))
        )
        val fallback = LanguageRegistry.resolveTileDistribution(emptyCustom)
        assertEquals(LanguageRegistry.ENGLISH.distribution.totalTiles, fallback.totalTiles)
    }

    @Test
    fun rulesetCodec_roundTripsCustomTileDistribution_andSeededTurnCodecPreservesCustomTiles() {
        val custom = TileDistribution(
            listOf(
                TileSpec("", 5, 0, isBlank = true),
                TileSpec("A", 14, 1, isBlank = false),
                TileSpec("E", 18, 1, isBlank = false),
                TileSpec("X", 6, 9, isBlank = false)
            )
        )
        val ruleset = Ruleset.classic().copy(
            id = "custom_ratios_test",
            name = "Vowel Storm",
            autoScaleTileBag = false,
            targetTileBagSize = 86,
            customTileDistribution = custom
        )

        val encoded = RulesetCodec.encode(ruleset)
        assertTrue(encoded.startsWith("CW2:"))
        val decoded = RulesetCodec.decode(encoded)
        assertEquals(custom, decoded.customTileDistribution)
        assertEquals(86, decoded.targetTileBagSize)

        // SeededTurnCodec must preserve customTileDistribution instead of matching classic preset
        val classicWithCustom = Ruleset.classic().copy(customTileDistribution = custom)
        val seats = listOf(
            com.competitivewords.core.model.PlayerSeat(0, "p1", "Alice", com.competitivewords.core.model.PlayerKind.HUMAN),
            com.competitivewords.core.model.PlayerSeat(1, "p2", "Bob", com.competitivewords.core.model.PlayerKind.HUMAN)
        )
        val seed = 12345L
        val fullBag = com.competitivewords.core.util.DeterministicTileBag.initialBag(classicWithCustom, seed)
        val rack0 = fullBag.subList(0, 7)
        val rack1 = fullBag.subList(7, 14)
        val remaining = fullBag.drop(14)
        val state = com.competitivewords.core.engine.MatchEngine.createInitialState(
            matchId = "custom-seed-match",
            ruleset = classicWithCustom,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = remaining.size
        ).copy(bagSeed = seed)
        val bytes = SeededTurnCodec.tryEncodeCompressedBytes(state, remaining)
        assertNotNull("SeededTurnCodec should encode match with custom tile ratios", bytes)
        val restored = SeededTurnCodec.decodeCompressedBytes(bytes!!)
        assertEquals(custom, restored.state.ruleset.customTileDistribution)
        assertEquals(remaining.size, restored.remainingBagTiles.size)
    }
}
