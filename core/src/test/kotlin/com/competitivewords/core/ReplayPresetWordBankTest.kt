package com.competitivewords.core

import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.engine.*
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ReplayPresetWordBankTest {

    @Test
    fun deterministicBagReplayProducesIdenticalOpeningRacksAndDrawSequence() {
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-tier-6", "Computer", PlayerKind.AI, aiTier = 6)
        )
        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val orderedBag = dist.expandToBagTiles().shuffled(Random(42L))

        assertTrue(DeterministicBagReplay.canReplay(orderedBag, ruleset, seats.size))

        val first = DeterministicBagReplay.createMatchFromOrderedBag("m1", ruleset, seats, orderedBag)
        val second = DeterministicBagReplay.createMatchFromOrderedBag("m2", ruleset, seats, orderedBag)

        assertEquals(first.state.racks[0], second.state.racks[0])
        assertEquals(first.state.racks[1], second.state.racks[1])
        assertEquals(first.remainingBag, second.remainingBag)
        assertEquals(orderedBag.size - ruleset.rackSize * 2, first.remainingBag.size)
        val rack = ruleset.rackSize
        assertEquals(orderedBag.subList(0, rack), first.state.racks[0])
        assertEquals(orderedBag.subList(rack, rack * 2), first.state.racks[1])
        assertEquals(orderedBag.subList(rack * 2, orderedBag.size), first.remainingBag)

        // Subsequent draws in order match identically
        val (d1a, rem1a) = DeterministicBagReplay.drawNext(first.remainingBag, 4)
        val (d2a, rem2a) = DeterministicBagReplay.drawNext(second.remainingBag, 4)
        assertEquals(d1a, d2a)
        assertEquals(rem1a, rem2a)
        assertEquals(first.remainingBag.subList(0, 4), d1a)
        assertEquals(first.remainingBag.subList(4, first.remainingBag.size), rem1a)

        val (d1b, rem1b) = DeterministicBagReplay.drawNext(rem1a, 3)
        val (d2b, _) = DeterministicBagReplay.drawNext(rem2a, 3)
        assertEquals(d1b, d2b)
        assertEquals(rem1a.subList(0, 3), d1b)
        assertEquals(rem1a.subList(3, rem1a.size), rem1b)
    }

    @Test
    fun rulesetPresetsAllBuildValidBoardsAndDistributions() {
        val presets = RulesetPresets.allPresets()
        assertEquals(RulesetPresets.PresetId.values().size, presets.size)
        for (preset in presets) {
            val r = preset.ruleset
            assertTrue("Width >= 4 for ${preset.id}", r.boardWidth >= 4)
            assertTrue("Height >= 4 for ${preset.id}", r.boardHeight >= 4)
            val board = MatchEngine.createBoard(r)
            assertEquals(r.boardWidth, board.width)
            assertEquals(r.boardHeight, board.height)
            val bonuses = BonusLayoutGenerator.generate(r.boardWidth, r.boardHeight, r.bonusLayout)
            assertTrue("Bonuses generated for ${preset.id}", bonuses.isNotEmpty())
            val bag = LanguageRegistry.resolveTileDistribution(r).expandToBagTiles()
            assertTrue("Bag size >= 20 for ${preset.id}", bag.size >= 20)
        }
        val fourWay = presets.first { it.id == RulesetPresets.PresetId.FOUR_WAY_WORDS }.ruleset
        assertTrue(fourWay.allowReverseHorizontal)
        assertTrue(fourWay.allowReverseVertical)
        assertFalse(fourWay.isBidirectionalDoubleEffective())
        assertFalse(fourWay.isPalindromeTripleEffective())

        val mirror = presets.first { it.id == RulesetPresets.PresetId.MIRROR_PALINDROMES }.ruleset
        assertTrue(mirror.allowReverseHorizontal)
        assertTrue(mirror.allowReverseVertical)
        assertTrue(mirror.isBidirectionalDoubleEffective())
        assertTrue(mirror.isPalindromeTripleEffective())
    }

    @Test
    fun wordBankAddUpdateRemoveSearchAndStudyRack() {
        var list = emptyList<WordBankEntry>()
        list = WordBankEngine.addOrUpdate(list, "quartz", "en", bestScore = 48, note = "Great Q word", nowEpochMs = 100L)
        list = WordBankEngine.addOrUpdate(list, "QUARTZ", "en", bestScore = 62, note = "", nowEpochMs = 200L)
        assertEquals(1, list.size)
        assertEquals("QUARTZ", list.first().word)
        assertEquals(62, list.first().bestScore)
        assertEquals("Great Q word", list.first().note)
        assertTrue(WordBankEngine.contains(list, "quartz"))

        list = WordBankEngine.addOrUpdate(list, "za", "en", bestScore = 22, nowEpochMs = 300L)
        assertEquals(2, list.size)
        assertEquals(1, WordBankEngine.filter(list, "qua").size)

        val studyRack = WordBankEngine.buildStudyRack(list.first { it.word == "QUARTZ" }, rackSize = 7, random = Random(7L))
        assertEquals(7, studyRack.size)
        val symbols = studyRack.map { it.symbol }
        for (ch in "QUARTZ") {
            assertTrue("Study rack should contain $ch", ch.toString() in symbols)
        }

        list = WordBankEngine.remove(list, "quartz")
        assertEquals(1, list.size)
        assertFalse(WordBankEngine.contains(list, "quartz"))
    }

    @Test
    fun duplicateStatsAndShareCardFormatCleanly() {
        val ruleset = Ruleset.classic()
        val session = DuplicateMatchEngine.startSession("dup-test", ruleset, aiTier = 6, rng = Random(9L))
            .copy(
                humanTotalScore = 180,
                aiTotalScore = 200,
                history = listOf(
                    DuplicateMatchEngine.RoundOutcome(1, listOf("CAT"), 18, listOf("TACO"), 20, "AI")
                ),
                isFinished = true
            )
        val stats = DuplicateMatchEngine.DuplicateStatsSummary().recordFinishedSession(session)
        assertEquals(1, stats.matchesCompleted)
        assertEquals(90, stats.bestEfficiencyPercent)
        assertEquals(180, stats.bestHumanScore)
        assertEquals(1, stats.totalRoundsPlayed)

        val card = MatchShareCardFormatter.formatDuplicateCard(session)
        assertTrue(card.contains("90%"))
        assertTrue(card.contains("180"))
        assertTrue(card.contains("200"))
        assertTrue(card.contains("⬜"))
    }
}
