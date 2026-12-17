package com.competitivewords.core

import com.competitivewords.core.engine.PlayerAnalyticsEngine
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.Tile
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AnalyticsAndPracticeTest {

    @Test
    fun eloAndAnalyticsTrackWinsStreaksBreakdownsAndHeadToHead() {
        val records = listOf(
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "m1",
                completedEpochMs = 1_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 340,
                topOpponentScore = 300,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-5", "AI L5", aiTier = 5)),
                highestWord = "QUARTZ",
                highestWordScore = 62
            ),
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "m2",
                completedEpochMs = 2_000L,
                topologyLabel = "Torus",
                boardSizeLabel = "15×15",
                myScore = 410,
                topOpponentScore = 350,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-10", "AI L10", aiTier = 10)),
                highestWord = "ZEPHYR",
                highestWordScore = 78
            ),
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "m3",
                completedEpochMs = 3_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 260,
                topOpponentScore = 320,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-5", "AI L5", aiTier = 5)),
                highestWord = "STONE",
                highestWordScore = 24
            ),
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "m4-solo",
                completedEpochMs = 4_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 290,
                topOpponentScore = null,
                opponents = emptyList(),
                highestWord = "TRAIN",
                highestWordScore = 32
            )
        )

        val report = PlayerAnalyticsEngine.compute(records)
        assertEquals(4, report.totalMatches)
        assertEquals(3, report.competitiveMatches)
        assertEquals(2, report.wins)
        assertEquals(1, report.losses)
        assertEquals(67, report.winRatePercent)
        assertEquals(410, report.bestMatchScore)
        assertEquals("ZEPHYR", report.highestWord)
        assertEquals(78, report.highestWordScore)
        assertEquals(2, report.bestWinStreak)
        assertEquals(0, report.currentWinStreak)
        assertTrue("Peak Elo should exceed initial 1200 after beating L10 AI", report.peakElo > 1230)
        assertEquals(4, report.eloHistory.size) // initial + 3 competitive matches
        assertEquals(4, report.recentScores.size)
        assertEquals(2, report.aiTierBreakdown.size)
        assertEquals(2, report.headToHead.size)
        assertEquals("ai-tier-5", report.headToHead.first().peerId) // 2 games played
        assertEquals(1, report.headToHead.first().wins)
        assertEquals(1, report.headToHead.first().losses)
    }

    @Test
    fun replayedMatchesDoNotAffectElo() {
        val baseRecords = listOf(
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "rated-1",
                completedEpochMs = 1_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 360,
                topOpponentScore = 310,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-8", "AI L8", aiTier = 8)),
                highestWord = "QUARTZ",
                highestWordScore = 58,
                isReplay = false
            )
        )
        val beforeReplay = PlayerAnalyticsEngine.compute(baseRecords)

        val withReplays = baseRecords + listOf(
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "replay-win",
                completedEpochMs = 2_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 520,
                topOpponentScore = 200,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-12", "AI L12", aiTier = 12)),
                highestWord = "ZAP",
                highestWordScore = 44,
                isReplay = true
            ),
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "replay-loss",
                completedEpochMs = 3_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 150,
                topOpponentScore = 400,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-1", "AI L1", aiTier = 1)),
                highestWord = "CAT",
                highestWordScore = 12,
                isReplay = true
            )
        )
        val afterReplay = PlayerAnalyticsEngine.compute(withReplays)

        assertEquals(beforeReplay.currentElo, afterReplay.currentElo)
        assertEquals(beforeReplay.peakElo, afterReplay.peakElo)
        assertEquals("The newest match is a replay, so it changed nothing", 0, afterReplay.eloDeltaLastMatch)
        assertEquals(beforeReplay.eloHistory, afterReplay.eloHistory)
        assertEquals(3, afterReplay.totalMatches)
    }

    @Test
    fun dictionaryLookupAndRackPracticeDrillWorkCleanly() {
        val sampleText = "CAT\nCATS\nCATER\nCRATE\nREACT\nTRACE\nCARET\nCARETS\nCART\nRATE\nTEAR\nSTAR\nRATES\nSTARE\nTEARS\nCASTER\nRECAST\nTRACES\n"
        val single = LexiconLoader.loadFromStream("test", "en", "Test", sampleText.byteInputStream())
        val lexicon = CompositeLexicon(listOf(single), splitDigraphs = true)

        val lookup = RackPracticeEngine.lookupWord(lexicon, "cat", LanguageRegistry.ENGLISH)
        assertEquals("CAT", lookup.normalizedQuery)
        assertTrue(lookup.isExactMatch)
        assertTrue("CATS" in lookup.prefixSuggestions)
        assertTrue("CATER" in lookup.prefixSuggestions)

        val rack = listOf(
            Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "R", 1),
            Tile(4, "E", 1), Tile(5, "T", 1), Tile(6, "S", 1)
        )
        val words = RackPracticeEngine.findAllRackWords(rack, lexicon)
        assertTrue(words.any { it.word == "CARETS" && it.isBingo && it.score >= 58 })
        assertTrue(words.any { it.word == "CASTER" && it.isBingo })

        val challenge = RackPracticeEngine.PracticeChallenge(
            tiles = rack,
            validWords = words,
            bestScore = words.first().score,
            hasBingo = true
        )
        val goodGuess = RackPracticeEngine.evaluateGuess(challenge, "carets", LanguageRegistry.ENGLISH, lexicon)
        assertTrue(goodGuess.isValid)
        assertTrue(goodGuess.isBingo)
        assertTrue(goodGuess.isBestPossible)

        val badRack = RackPracticeEngine.evaluateGuess(challenge, "QUARTZ", LanguageRegistry.ENGLISH, lexicon)
        assertFalse(badRack.isValid)
        assertEquals(RackPracticeEngine.GuessRejectReason.CANNOT_FORM_FROM_RACK, badRack.rejectReason)

        val notWord = RackPracticeEngine.evaluateGuess(challenge, "CRTS", LanguageRegistry.ENGLISH, lexicon)
        assertFalse(notWord.isValid)
        assertEquals(RackPracticeEngine.GuessRejectReason.NOT_IN_LEXICON, notWord.rejectReason)

        val generated = RackPracticeEngine.generateChallenge(lexicon, LanguageRegistry.ENGLISH.distribution, rackSize = 7, rng = Random(42))
        assertEquals(7, generated.tiles.size)
    }

    @Test
    fun hintAssistedMatchesFreezeEloRatingOnBothWinsAndLosses() {
        val ratedWin = PlayerAnalyticsEngine.CompletedMatchRecord(
            matchId = "rated-1",
            completedEpochMs = 1_000L,
            topologyLabel = "Flat",
            boardSizeLabel = "15×15",
            myScore = 360,
            topOpponentScore = 310,
            opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-8", "AI L8", aiTier = 8)),
            highestWord = "QUARTZ",
            highestWordScore = 58,
            usedHints = false
        )
        val baseline = PlayerAnalyticsEngine.compute(listOf(ratedWin))

        val withHintMatches = listOf(
            ratedWin,
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "hint-win",
                completedEpochMs = 2_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 490,
                topOpponentScore = 240,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-12", "AI L12", aiTier = 12)),
                highestWord = "RADAR",
                highestWordScore = 45,
                usedHints = true
            ),
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = "hint-loss",
                completedEpochMs = 3_000L,
                topologyLabel = "Flat",
                boardSizeLabel = "15×15",
                myScore = 180,
                topOpponentScore = 350,
                opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-1", "AI L1", aiTier = 1)),
                highestWord = "CAT",
                highestWordScore = 12,
                usedHints = true
            )
        )
        val afterHints = PlayerAnalyticsEngine.compute(withHintMatches)

        assertEquals(baseline.currentElo, afterHints.currentElo)
        assertEquals(baseline.peakElo, afterHints.peakElo)
        assertEquals(baseline.eloHistory, afterHints.eloHistory)
        assertEquals("The newest match used hints, so it changed nothing", 0, afterHints.eloDeltaLastMatch)
        assertEquals(3, afterHints.totalMatches)
        assertEquals(1, afterHints.ratedMatches)
        assertEquals(2, afterHints.unratedHintMatches)
    }

    @Test
    fun mirrorAndPalindromeLookupAndPracticeDrillDetectSpecialWords() {
        val sampleText = "RADAR\nLEVEL\nSTAR\nRATS\nARTS\nART\nRAT\nTAR\nCAT\n"
        val single = LexiconLoader.loadFromStream("mirror", "en", "Mirror", sampleText.byteInputStream())
        val lexicon = CompositeLexicon(listOf(single), splitDigraphs = true)

        val palLookup = RackPracticeEngine.lookupWord(lexicon, "radar", LanguageRegistry.ENGLISH)
        assertTrue(palLookup.isExactMatch)
        assertTrue(palLookup.isPalindrome)
        assertNull(palLookup.reverseWord)

        val revLookup = RackPracticeEngine.lookupWord(lexicon, "star", LanguageRegistry.ENGLISH)
        assertTrue(revLookup.isExactMatch)
        assertFalse(revLookup.isPalindrome)
        assertEquals("RATS", revLookup.reverseWord)

        val plainLookup = RackPracticeEngine.lookupWord(lexicon, "cat", LanguageRegistry.ENGLISH)
        assertTrue(plainLookup.isExactMatch)
        assertFalse(plainLookup.isPalindrome)
        assertNull(plainLookup.reverseWord)

        val drill = RackPracticeEngine.generateChallenge(
            lexicon = lexicon,
            distribution = LanguageRegistry.ENGLISH.distribution,
            rackSize = 7,
            rng = Random(7),
            mode = RackPracticeEngine.PracticeMode.MIRROR_PALINDROME
        )
        assertEquals(RackPracticeEngine.PracticeMode.MIRROR_PALINDROME, drill.mode)
        assertTrue("Mirror drill must contain at least one palindrome or reversible word", drill.mirrorOrPalindromeCount > 0)
    }

    @Test
    fun eloDeltaLastMatchResetsWhenNewestMatchIsUnrated() {
        fun rec(id: String, at: Long, frozen: Boolean) = PlayerAnalyticsEngine.CompletedMatchRecord(
            matchId = id,
            completedEpochMs = at,
            topologyLabel = "Flat",
            boardSizeLabel = "15×15",
            myScore = 300,
            topOpponentScore = 200,
            opponents = listOf(PlayerAnalyticsEngine.OpponentSummary("peer-b", "Bob")),
            highestWord = "CAT",
            highestWordScore = 10,
            eloFrozen = frozen
        )
        val ratedOnly = PlayerAnalyticsEngine.compute(listOf(rec("m1", 1_000L, frozen = false)))
        assertEquals(16, ratedOnly.eloDeltaLastMatch)
        val thenFrozen = PlayerAnalyticsEngine.compute(
            listOf(rec("m1", 1_000L, frozen = false), rec("m2", 2_000L, frozen = true))
        )
        assertEquals("An Elo-frozen newest match has no Elo change", 0, thenFrozen.eloDeltaLastMatch)
        assertEquals(ratedOnly.currentElo, thenFrozen.currentElo)
    }
}
