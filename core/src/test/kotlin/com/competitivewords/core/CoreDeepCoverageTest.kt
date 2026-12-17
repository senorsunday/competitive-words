package com.competitivewords.core

import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.ai.RackLeaveEvaluator.CoachMode
import com.competitivewords.core.ai.RackLeaveEvaluator.LeaveReasonCode
import com.competitivewords.core.engine.GridlockEngine
import com.competitivewords.core.engine.GridlockEngine.GridCell
import com.competitivewords.core.engine.GridlockEngine.GridSizePreset
import com.competitivewords.core.engine.GridlockEngine.ShiftAxis
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.engine.SpecialModesEngine
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.AnimatedGifEncoder
import com.competitivewords.core.util.CrosswordClueGenerator
import com.competitivewords.core.util.CrosswordExporter
import org.junit.Assert.*
import org.junit.Test

/**
 * Deep unit coverage for recently expanded `:core` engines and utilities:
 * - [RackLeaveEvaluator] (synergies, penalties, bingo affinity, all 7 [LeaveReasonCode]s)
 * - [MatchCoach] (all 4 [CoachMode]s, filtering, capping, determinism)
 * - [CrosswordClueGenerator] & [CrosswordExporter] (morphology, sanitization, XSS escaping)
 * - [ThemeModeEngine] & [SpecialModesEngine] (custom theme bounds, balance edge cases, rack clamping)
 * - [GridlockEngine] (multi-step wrap shifts, bounds/guards, 3 grid sizes, stars, share cards)
 * - [MatchReplay] (analytics, heatmap, share summary, CSV escaping, JSON archive)
 * - [AnimatedGifEncoder] (single/multi-frame headers, loop count, quantization, input guards)
 */
class CoreDeepCoverageTest {

    // =========================================================================
    // 1. RackLeaveEvaluator
    // =========================================================================

    @Test
    fun rackLeaveEvaluatorCoversSynergiesPenaltiesAndBingoAffinity() {
        assertEquals(0.0, RackLeaveEvaluator.evaluate(emptyList(), englishValues = true), 1e-6)
        assertTrue(RackLeaveEvaluator.isVowel("Ä"))
        assertFalse(RackLeaveEvaluator.isVowel("K"))
        assertTrue(RackLeaveEvaluator.isIdeograph("中"))
        assertFalse(RackLeaveEvaluator.isIdeograph(""))
        assertFalse(RackLeaveEvaluator.isIdeograph("A"))

        // Double blank gets -4.0 second-blank adjustment: 24 + 24 - 4 = 44.0
        val twoBlanks = CoreTestFixtures.tilesOf("??")
        assertEquals(44.0, RackLeaveEvaluator.evaluate(twoBlanks, englishValues = true), 1e-6)

        // QU synergy (+6.0) beats Q-without-U (-2.0 penalty on lettered >= 4)
        val withQu = CoreTestFixtures.tilesOf("QUAE")
        val withoutU = CoreTestFixtures.tilesOf("QTAE")
        assertTrue(
            "QU leave should outscore Q-without-U leave",
            RackLeaveEvaluator.evaluate(withQu, true) > RackLeaveEvaluator.evaluate(withoutU, true)
        )

        // Suffix synergies (ING, ER, ED, ES) boost leave value over otherwise similar consonants
        val ingLeave = CoreTestFixtures.tilesOf("ING")
        val ibgLeave = CoreTestFixtures.tilesOf("IML")
        assertTrue(
            "ING synergy should outscore comparable non-synergy leave",
            RackLeaveEvaluator.evaluate(ingLeave, true) > RackLeaveEvaluator.evaluate(ibgLeave, true)
        )

        // Duplicate vowel penalty (II worse than AE) and triple penalty (EEE)
        val dupI = CoreTestFixtures.tilesOf("II")
        val distinctVowels = CoreTestFixtures.tilesOf("AE")
        assertTrue(RackLeaveEvaluator.evaluate(distinctVowels, true) > RackLeaveEvaluator.evaluate(dupI, true))
        val tripleE = CoreTestFixtures.tilesOf("EEE")
        val doubleE = CoreTestFixtures.tilesOf("EE")
        assertTrue(RackLeaveEvaluator.evaluate(doubleE, true) > RackLeaveEvaluator.evaluate(tripleE, true))

        // Bingo affinity scales 5-tile friendly stem bonus
        val stem = CoreTestFixtures.tilesOf("AEINR")
        val baseStem = RackLeaveEvaluator.evaluate(stem, englishValues = true, bingoAffinity = 1.0)
        val boldStem = RackLeaveEvaluator.evaluate(stem, englishValues = true, bingoAffinity = 2.0)
        assertEquals(4.0, boldStem - baseStem, 1e-6)

        // Non-English generic evaluation handles ideographs without vowel/consonant imbalance penalty
        val hanzi = listOf(Tile(1, "中", 2), Tile(2, "国", 2))
        assertEquals(-2.0, RackLeaveEvaluator.evaluate(hanzi, englishValues = false), 1e-6)
    }

    @Test
    fun rackLeaveEvaluatorClassifiesAllSevenLeaveReasonCodes() {
        // 1. KEEPS_BLANK
        val rackBlank = CoreTestFixtures.tilesOf("CAT?")
        val resBlank = RackLeaveEvaluator.analyzeLeave(rackBlank, listOf(rackBlank[3]), true)
        assertEquals(LeaveReasonCode.KEEPS_BLANK, resBlank.reasonCode)
        assertEquals(listOf("?"), resBlank.keptSymbols)

        // 2. STRONG_STEM (5 friendly letters, 2 vowels, 0 dupes, no blank)
        val rackStem = CoreTestFixtures.tilesOf("AEINRTZ")
        val resStem = RackLeaveEvaluator.analyzeLeave(rackStem, rackStem.take(5), true)
        assertEquals(LeaveReasonCode.STRONG_STEM, resStem.reasonCode)

        // 3. KEEPS_S (small leave with S + E, equity >= 4, not a 4+ strong stem)
        val rackS = CoreTestFixtures.tilesOf("CATSE")
        val resS = RackLeaveEvaluator.analyzeLeave(rackS, rackS.takeLast(2), true)
        assertEquals(LeaveReasonCode.KEEPS_S, resS.reasonCode)

        // 4. DUMPS_HEAVY (plays Q=10 pts, keeps A+T)
        val rackHeavy = CoreTestFixtures.tilesOf("QAT")
        val resHeavy = RackLeaveEvaluator.analyzeLeave(rackHeavy, rackHeavy.drop(1), true)
        assertEquals(LeaveReasonCode.DUMPS_HEAVY, resHeavy.reasonCode)

        // 5. AVOIDS_DUPLICATES (plays duplicate C's, keeps A+T, no heavy tile >=6 pts)
        val rackDup = CoreTestFixtures.tilesOf("CCAT")
        val resDup = RackLeaveEvaluator.analyzeLeave(rackDup, rackDup.drop(2), true)
        assertEquals(LeaveReasonCode.AVOIDS_DUPLICATES, resDup.reasonCode)

        // 6. BALANCED_RACK (no blank, no S, no stem, no heavy dump, no dupes cleared, balanced A+T)
        val rackBal = CoreTestFixtures.tilesOf("BATE")
        val resBal = RackLeaveEvaluator.analyzeLeave(rackBal, listOf(rackBal[1], rackBal[2]), true)
        assertEquals(LeaveReasonCode.BALANCED_RACK, resBal.reasonCode)

        // 7. HIGH_SCORE (negative leave equity falls through)
        val rackPoor = CoreTestFixtures.tilesOf("AVV")
        val resPoor = RackLeaveEvaluator.analyzeLeave(rackPoor, rackPoor.drop(1), true)
        assertEquals(LeaveReasonCode.HIGH_SCORE, resPoor.reasonCode)
    }

    // =========================================================================
    // 2. MatchCoach
    // =========================================================================

    @Test
    fun matchCoachSupportsAllCoachModesAndEdgeGuards() {
        val lex = CoreTestFixtures.lexicon(
            listOf("CAT", "CATS", "QUARTZ", "QUARTZY", "ZAP", "AT", "TA", "ART", "STAR", "STARE", "RATES"),
            splitDigraphs = false
        )
        val activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

        // Empty snapshots & maxResults = 0 return empty
        assertTrue(MatchCoach.findTopMissedPlays(emptyList(), lex, activeSymbols).isEmpty())

        val rackBig = CoreTestFixtures.tilesOf("QUARTZ?")
        val stateBig = MatchEngine.createInitialState(
            matchId = "coach-deep-1",
            ruleset = Ruleset.classic(),
            seats = CoreTestFixtures.humanVsBotSeats(),
            initialRacks = mapOf(0 to rackBig, 1 to CoreTestFixtures.tilesOf("AEIOURT", startId = 20)),
            initialRackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = 60
        )
        val stateOneTile = stateBig.copy(racks = mapOf(0 to CoreTestFixtures.tilesOf("A"), 1 to emptyList()))

        val snapGood = MatchCoach.HumanTurnSnapshot(
            turnNumber = 1,
            stateBeforeTurn = stateBig,
            humanSeatIndex = 0,
            actualScore = 4,
            actualWords = listOf("AT")
        )
        val snapOneTile = MatchCoach.HumanTurnSnapshot(
            turnNumber = 2,
            stateBeforeTurn = stateOneTile,
            humanSeatIndex = 0,
            actualScore = 0,
            actualWords = emptyList()
        )
        val snapSecond = snapGood.copy(turnNumber = 3, actualScore = 6)

        assertTrue(MatchCoach.findTopMissedPlays(listOf(snapGood), lex, activeSymbols, maxResults = 0).isEmpty())
        assertTrue(MatchCoach.findTopMissedPlays(listOf(snapOneTile), lex, activeSymbols, minGain = 0).isEmpty())

        // Ranking and filtering run with the search clock frozen, so a scheduler pause can't expire
        // the 200 ms budget; deadline expiry is checked on its own below.
        for (mode in CoachMode.entries) {
            val top = CoreTestFixtures.withUnboundedAiSearch {
                MatchCoach.findTopMissedPlays(
                    snapshots = listOf(snapGood, snapOneTile, snapSecond),
                    lexicon = lex,
                    activeSymbols = activeSymbols,
                    minGain = 5,
                    maxResults = 1,
                    perTurnBudgetMs = 200L,
                    coachMode = mode
                )
            }
            assertEquals("Expected 1 capped result for $mode", 1, top.size)
            val h = top.first()
            assertEquals(mode, h.coachMode)
            assertTrue("Expected high-scoring missed play in $mode, got ${h.bestScore}", h.bestScore >= 30)
            assertTrue("Suggested placements should be populated", h.suggestedPlacements.isNotEmpty())
            assertNotNull("Leave reason code should be populated", h.leaveReasonCode)
        }

        // High minGain filters out all turns
        val filtered = CoreTestFixtures.withUnboundedAiSearch {
            MatchCoach.findTopMissedPlays(
                snapshots = listOf(snapGood),
                lexicon = lex,
                activeSymbols = activeSymbols,
                minGain = 500
            )
        }
        assertTrue(filtered.isEmpty())

        // Deadline expiry: a clock that jumps a second per reading expires every search at once.
        // The coach must skip those turns cleanly rather than report a half-searched suggestion.
        val previousClock = com.competitivewords.core.ai.AiPlayerEngine.searchClockNs
        val ticks = java.util.concurrent.atomic.AtomicLong()
        com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = { ticks.addAndGet(1_000_000_000L) }
        val expired = try {
            MatchCoach.findTopMissedPlays(
                snapshots = listOf(snapGood, snapSecond),
                lexicon = lex,
                activeSymbols = activeSymbols,
                minGain = 5,
                perTurnBudgetMs = 200L
            )
        } finally {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = previousClock
        }
        assertTrue("Expired searches yield no suggestions, got $expired", expired.isEmpty())
    }

    // =========================================================================
    // 3. CrosswordClueGenerator & CrosswordExporter
    // =========================================================================

    @Test
    fun crosswordClueGeneratorDerivesAllMorphologicalInflectionsAndFallbacks() {
        assertFalse(CrosswordClueGenerator.hasOfflineDefinitionClue(""))
        assertFalse(CrosswordClueGenerator.hasOfflineDefinitionClue("CAT", languageCode = "fr"))
        assertTrue(CrosswordClueGenerator.hasOfflineDefinitionClue("CAT"))

        // Morphological inflections whose roots exist in CURATED_CLUES
        val inflections = mapOf(
            "APES" to "Plural or form of:",
            "BOXES" to "Plural of:",
            "CITIES" to "More than one:",
            "CRIED" to "Past tense of:",
            "CLAPPED" to "Past tense of:",
            "BAKED" to "Past tense of:",
            "JOGGING" to "Act of:",
            "COYEST" to "Most ",
            "COYLY" to "In a manner that is:",
            "UNAPT" to "Opposite of:",
            "REDIG" to "Do again:"
        )
        for ((word, expectedPrefix) in inflections) {
            assertTrue("Should resolve offline clue for $word", CrosswordClueGenerator.hasOfflineDefinitionClue(word))
            val clue = CrosswordClueGenerator.generateOfflineClue(word)
            assertTrue("Clue for $word should end with (${word.length}): $clue", clue.endsWith("(${word.length})"))
            assertTrue("Clue for $word should start with '$expectedPrefix', got: $clue", clue.startsWith(expectedPrefix))
        }

        // Non-English fallback with and without scrambled letters
        val frScrambled = CrosswordClueGenerator.generateOfflineClue("MAISON", "fr", scrambledFallback = "NOSIAM")
        assertTrue(frScrambled.contains("Unscramble \"NOSIAM\""))
        assertTrue(frScrambled.endsWith("(6)"))

        val frSame = CrosswordClueGenerator.generateOfflineClue("MAISON", "fr", scrambledFallback = "MAISON")
        assertTrue(frSame.startsWith("Starts with 'M', ends with 'N'"))

        assertEquals("", CrosswordClueGenerator.generateOfflineClue("   "))
    }

    @Test
    fun crosswordSanitizeDefinitionAndHtmlExportEscapeUntrustedContent() {
        assertNull(CrosswordClueGenerator.sanitizeDefinitionAsClue("", "Anything"))
        assertNull(CrosswordClueGenerator.sanitizeDefinitionAsClue("CAT", "   "))
        assertNull(CrosswordClueGenerator.sanitizeDefinitionAsClue("CAT", "Cat"))

        // Strips leading domain tag, redacts answer + 5-letter stem, appends short POS tag
        val tagged = CrosswordClueGenerator.sanitizeDefinitionAsClue(
            word = "APPLE",
            rawDefinition = "(botany) Sweet orchard fruit",
            partOfSpeech = "noun"
        )
        assertNotNull(tagged)
        assertFalse(tagged!!.contains("(botany)"))
        assertTrue(tagged.contains("(noun)"))
        assertTrue(tagged.endsWith("(5)"))

        // Redacts exact answer and stem cleanly
        val redacted = CrosswordClueGenerator.sanitizeDefinitionAsClue(
            word = "STONE",
            rawDefinition = "A hard piece of stony rock or stones used in masonry"
        )
        assertNotNull(redacted)
        assertTrue(redacted!!.contains("____"))
        assertFalse(redacted.lowercase().contains("stone"))
        assertFalse(redacted.lowercase().contains("stony"))

        // Truncates overly long definitions cleanly at semicolon
        val longDef = "A remarkably complex meteorological phenomenon occurring near mountain ranges; " +
            "additional historical notes about nineteenth-century cartographers and instruments."
        val clipped = CrosswordClueGenerator.sanitizeDefinitionAsClue("FOEHN", longDef)
        assertNotNull(clipped)
        assertTrue("Clipped clue should be concise: $clipped", clipped!!.length <= 108)
        assertFalse(clipped.contains("cartographers"))

        // Empty board produces valid empty CrosswordPuzzle
        val emptyPuzzle = CrosswordExporter.buildFromBoard("Empty", CoreTestFixtures.makeBoard(7))
        assertEquals(0, emptyPuzzle.totalWords)

        // Crossword HTML export escapes XSS in title & custom clues and includes CSP
        val board = CoreTestFixtures.makeBoard(
            size = 5,
            tiles = mapOf(
                Coord(1, 1) to PlacedTile(Coord(1, 1), Tile(1, "C", 3), 1),
                Coord(2, 1) to PlacedTile(Coord(2, 1), Tile(2, "A", 1), 1),
                Coord(3, 1) to PlacedTile(Coord(3, 1), Tile(3, "T", 1), 1)
            )
        )
        val puzzle = CrosswordExporter.buildFromBoard("<script>alert(1)</script>", board)
            .withResolvedClues(mapOf("cat" to "Feline companion (3)"))
        assertEquals("Feline companion (3)", puzzle.acrossEntries.first().smartHint)

        val html = CrosswordExporter.exportInteractiveHtml(
            puzzle = puzzle,
            customHints = mapOf(puzzle.acrossEntries.first().entryId() to "Clue with \"quotes\" & <b>tags</b>")
        )
        assertTrue(html.contains("Content-Security-Policy"))
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(html.contains("\\\"quotes\\\""))
    }

    // =========================================================================
    // 4. ThemeModeEngine & SpecialModesEngine Edge Cases
    // =========================================================================

    @Test
    fun themeModeEngineValidatesCustomInputsAndClampsRackSizeInSpecialModes() {
        assertEquals("My Custom Theme", ThemeModeEngine.sanitizeCustomName("  My \t Custom\nTheme  "))
        assertEquals(
            ThemeModeEngine.MAX_CUSTOM_NAME_LENGTH,
            ThemeModeEngine.sanitizeCustomName("A".repeat(60)).length
        )

        val emptyParsed = ThemeModeEngine.parseCustomWordInput("   ")
        assertTrue(emptyParsed.words.isEmpty())
        assertEquals(0, emptyParsed.ignoredTokenCount)
        assertEquals(0, emptyParsed.duplicateCount)

        val parsed = ThemeModeEngine.parseCustomWordInput("cat, CAT! a 123 supercalifragilistic dog; bird")
        assertEquals(listOf("BIRD", "CAT", "DOG"), parsed.words)
        assertEquals(1, parsed.duplicateCount)
        assertEquals(3, parsed.ignoredTokenCount) // "a", "123", too-long word

        // Threshold buckets for recommended rack size & blanks
        assertEquals(ThemeModeEngine.MAX_RACK_SIZE, ThemeModeEngine.recommendedRackSizeForWordCount(40))
        assertEquals(ThemeModeEngine.DEFAULT_RACK_SIZE, ThemeModeEngine.recommendedRackSizeForWordCount(150))
        assertEquals(14, ThemeModeEngine.recommendedBlankCountForWordCount(30))
        assertEquals(12, ThemeModeEngine.recommendedBlankCountForWordCount(100))
        assertEquals(10, ThemeModeEngine.recommendedBlankCountForWordCount(200))
        assertEquals(9, ThemeModeEngine.recommendedBlankCountForWordCount(300))
        assertEquals(ThemeModeEngine.DEFAULT_BLANK_COUNT, ThemeModeEngine.recommendedBlankCountForWordCount(600))

        // Empty custom word balance report degrades gracefully to HARD
        val emptyReport = ThemeModeEngine.analyzeBalanceForWords(emptyList())
        assertEquals(0, emptyReport.wordCount)
        assertEquals(ThemeModeEngine.BalanceGrade.HARD, emptyReport.grade)

        // SpecialModesEngine clamps themeRackSize to [MIN_RACK_SIZE, MAX_RACK_SIZE]
        val customTheme = ThemeModeEngine.CustomThemeDictionary(
            id = "custom-space",
            name = "Mini Space",
            words = listOf(
                "SUN", "MOON", "STAR", "MARS", "EARTH", "VENUS", "ORBIT", "COMET",
                "NOVA", "SOLAR", "LUNAR", "SPACE", "QUASAR", "NEBULA", "PLANET", "METEOR"
            )
        )
        val tooSmall = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.THEME_MODE,
            seats = CoreTestFixtures.twoHumanSeats(),
            languageCode = "en",
            customTheme = customTheme,
            themeRackSize = 4,
            seed = 77L
        )
        assertEquals(ThemeModeEngine.MIN_RACK_SIZE, tooSmall.matchState.ruleset.rackSize)
        assertEquals("Theme: Mini Space", tooSmall.matchState.ruleset.name)
        assertNull(tooSmall.themeCategory)
        assertEquals(customTheme, tooSmall.customTheme)

        val tooLarge = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.THEME_MODE,
            seats = CoreTestFixtures.twoHumanSeats(),
            languageCode = "en",
            customTheme = customTheme,
            themeRackSize = 20,
            seed = 78L
        )
        assertEquals(ThemeModeEngine.MAX_RACK_SIZE, tooLarge.matchState.ruleset.rackSize)
    }

    // =========================================================================
    // 5. GridlockEngine Edge Cases & Multi-Size Coverage
    // =========================================================================

    @Test
    fun gridlockEngineHandlesMultiStepWrapBoundsUndoStarsAndAllGridSizes() {
        val grid5 = List(5) { y ->
            List(5) { x -> GridCell(id = y * 5 + x, symbol = ('A' + x).toString(), points = 1) }
        }
        // delta = 0 or full-period wrap = identity; out-of-bounds index = no-op
        assertEquals(grid5, GridlockEngine.shiftGrid(grid5, ShiftAxis.ROW, 0, 0))
        assertEquals(grid5, GridlockEngine.shiftGrid(grid5, ShiftAxis.ROW, 0, 5))
        assertEquals(grid5, GridlockEngine.shiftGrid(grid5, ShiftAxis.ROW, -1, 1))
        assertEquals(grid5, GridlockEngine.shiftGrid(grid5, ShiftAxis.COLUMN, 5, 1))

        // Multi-step right shift (+3) and left shift (-4 == +1)
        val shiftedRow = GridlockEngine.shiftGrid(grid5, ShiftAxis.ROW, 0, 3)
        assertEquals(listOf("C", "D", "E", "A", "B"), shiftedRow[0].map { it.symbol })
        val shiftedBack = GridlockEngine.shiftGrid(shiftedRow, ShiftAxis.ROW, 0, -3)
        assertEquals(grid5, shiftedBack)

        // All 3 GridSizePresets: storage keys, distinct seeds, starsForScore, and share card tags
        val lex = CoreTestFixtures.lexicon("CAT", "DOG", "STAR", "TONE")
        val seeds = GridSizePreset.entries.map { GridlockEngine.seedForDate("2026-12-14", "en", it) }.toSet()
        assertEquals(3, seeds.size)
        assertEquals("2026-12-14_5", GridlockEngine.storageKeyFor("2026-12-14", GridSizePreset.SMALL))
        assertEquals("2026-12-14_10", GridlockEngine.storageKeyFor("2026-12-14", GridSizePreset.MEDIUM))
        assertEquals("2026-12-14", GridlockEngine.storageKeyFor("2026-12-14", GridSizePreset.LARGE))

        val smallSession = GridlockEngine.generateDailySession("2026-12-14", "en", lex, GridSizePreset.SMALL)!!
        assertEquals(5, smallSession.gridSize)
        assertEquals(0, smallSession.starsForScore(smallSession.oneStarThreshold - 1))
        assertEquals(1, smallSession.starsForScore(smallSession.oneStarThreshold))
        assertEquals(2, smallSession.starsForScore(smallSession.twoStarThreshold))
        assertEquals(3, smallSession.starsForScore(smallSession.threeStarThreshold))
        assertTrue(GridlockEngine.formatShareCard(smallSession).contains("5×5"))

        // Undo on empty history is a no-op; out-of-bounds / delta=0 shift is a no-op
        assertEquals(smallSession, GridlockEngine.undoLastShift(smallSession, lex))
        assertEquals(smallSession, GridlockEngine.applyShift(smallSession, ShiftAxis.ROW, 99, 1, lex))
        assertEquals(smallSession, GridlockEngine.applyShift(smallSession, ShiftAxis.ROW, 0, 0, lex))

        // Limited maxShifts & submitted state prevent further shifts; undo re-opens submitted session
        val limited = smallSession.copy(maxShifts = 1)
        val after1 = GridlockEngine.applyShift(limited, ShiftAxis.ROW, 0, 1, lex)
        assertEquals(1, after1.shiftsUsed)
        assertEquals(0, after1.shiftsRemaining)
        val blockedByLimit = GridlockEngine.applyShift(after1, ShiftAxis.ROW, 0, 1, lex)
        assertEquals("A shift past the limit must change nothing", after1, blockedByLimit)

        // A submitted session with shifts left still refuses a valid shift, unchanged.
        val submittedWithShiftsLeft = GridlockEngine.submitSession(smallSession)
        assertTrue(submittedWithShiftsLeft.shiftsRemaining > 0)
        assertEquals(
            submittedWithShiftsLeft,
            GridlockEngine.applyShift(submittedWithShiftsLeft, ShiftAxis.ROW, 0, 1, lex)
        )

        val submitted = GridlockEngine.submitSession(after1)
        assertTrue(submitted.isSubmitted)
        val undone = GridlockEngine.undoLastShift(submitted, lex)
        assertFalse(undone.isSubmitted)
        assertEquals(0, undone.shiftsUsed)
    }

    // =========================================================================
    // 6. MatchReplay Analytics, Share Summary, CSV & JSON
    // =========================================================================

    @Test
    fun matchReplayAnalyticsSummaryCsvAndJsonCoverAllEdgeCases() {
        val emptyAnalytics = MatchReplay.computeAnalytics(emptyList())
        assertTrue(emptyAnalytics.momentumPoints.isEmpty())
        assertNull(emptyAnalytics.biggestSwingPoint)
        assertEquals(0, emptyAnalytics.maxSquareScore)

        val board = CoreTestFixtures.makeBoard(
            size = 7,
            tiles = mapOf(
                Coord(2, 3) to PlacedTile(Coord(2, 3), Tile(1, "C", 3), 1),
                Coord(3, 3) to PlacedTile(Coord(3, 3), Tile(2, "A", 1), 1),
                Coord(4, 3) to PlacedTile(Coord(4, 3), Tile(3, "T", 1), 1),
                Coord(3, 4) to PlacedTile(Coord(3, 4), Tile(4, "R", 1), 2),
                Coord(3, 5) to PlacedTile(Coord(3, 5), Tile(5, "T", 1), 2)
            )
        )
        val records = listOf(
            TurnRecord(
                turnNumber = 1,
                seatIndex = 0,
                playerId = "p0",
                action = TurnAction.PlayWords(
                    listOf(
                        TilePlacementInput(Coord(2, 3), 1),
                        TilePlacementInput(Coord(3, 3), 2),
                        TilePlacementInput(Coord(4, 3), 3)
                    )
                ),
                formedWords = listOf(
                    FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(2, 3), Coord(3, 3), Coord(4, 3)), score = 10)
                ),
                scoreDelta = 10,
                timestampEpochMs = 1_700_000_001_000L
            ),
            TurnRecord(
                turnNumber = 2,
                seatIndex = 1,
                playerId = "p1",
                action = TurnAction.PlayWords(
                    listOf(
                        TilePlacementInput(Coord(3, 4), 4),
                        TilePlacementInput(Coord(3, 5), 5)
                    )
                ),
                formedWords = listOf(
                    FormedWord("ART", Axis.VERTICAL, listOf(Coord(3, 3), Coord(3, 4), Coord(3, 5)), score = 18)
                ),
                scoreDelta = 18,
                timestampEpochMs = 1_700_000_002_000L
            ),
            TurnRecord(
                turnNumber = 3,
                seatIndex = 0,
                playerId = "p0",
                action = TurnAction.TileSwap(listOf(9, 10)),
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = 1_700_000_003_000L
            ),
            TurnRecord(
                turnNumber = 4,
                seatIndex = 1,
                playerId = "p1",
                action = TurnAction.Pass,
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = 1_700_000_004_000L
            ),
            TurnRecord(
                turnNumber = 5,
                seatIndex = 0,
                playerId = "p0",
                action = TurnAction.Resign,
                formedWords = emptyList(),
                scoreDelta = 0,
                timestampEpochMs = 1_700_000_005_000L
            )
        )

        val frames = MatchReplay.buildFrames(board, records, seatIndices = listOf(0, 1))
        val analytics = MatchReplay.computeAnalytics(frames, focusSeatIndex = 0)
        assertEquals(6, analytics.momentumPoints.size)
        // After turn 1: lead = +10; after turn 2: lead = 10 - 18 = -8
        assertEquals(10, analytics.momentumPoints[1].lead)
        assertEquals(-8, analytics.momentumPoints[2].lead)
        assertEquals(2, analytics.biggestSwingPoint?.turnNumber)
        // Intersection (3,3) appears in both CAT (10) and ART (18) -> heat 28
        assertEquals(28, analytics.squareScoreHeatmap[Coord(3, 3)])
        assertEquals(28, analytics.maxSquareScore)

        // Draw summary + all action types rendered
        val drawSummary = MatchReplay.formatShareSummary(
            rulesetName = "Classic, \"Pro\"",
            boardSizeLabel = "7×7",
            topologyLabel = "Flat",
            playerNamesBySeat = mapOf(0 to "Alice, Jr.", 1 to "Bob"),
            finalScores = mapOf(0 to 25, 1 to 25),
            highestWord = "ART",
            highestWordScore = 18,
            totalTurns = 5,
            endReason = "Resigned",
            playRecords = records,
            finalBoard = board
        )
        assertTrue(drawSummary.contains("Result: Draw at 25 pts"))
        assertTrue(drawSummary.contains("swapped 2"))
        assertTrue(drawSummary.contains("passed"))
        assertTrue(drawSummary.contains("resigned"))
        assertTrue(drawSummary.contains("Final Board:"))

        // CSV properly quotes commas and double-quotes per RFC-4180
        val csv = MatchReplay.exportTurnLogCsv(
            rulesetName = "Classic, \"Pro\"",
            playerNamesBySeat = mapOf(0 to "Alice, Jr.", 1 to "Bob"),
            playRecords = records
        )
        assertTrue(csv.contains("\"Classic, \"\"Pro\"\"\""))
        assertTrue(csv.contains("\"Alice, Jr.\""))
        assertTrue(csv.contains(",SWAP,"))
        assertTrue(csv.contains(",PASS,"))
        assertTrue(csv.contains(",RESIGN,"))

        // JSON archive escapes strings and supports null board
        val jsonNoBoard = MatchReplay.exportMatchJson(
            matchId = "m-1",
            rulesetName = "Classic \"Pro\"",
            boardSizeLabel = "7×7",
            topologyLabel = "Flat",
            playerNamesBySeat = mapOf(0 to "Alice"),
            finalScores = mapOf(0 to 10),
            highestWord = "CAT",
            highestWordScore = 10,
            totalTurns = 1,
            endReason = "Done",
            playRecords = records.take(1),
            finalBoard = null
        )
        assertTrue(jsonNoBoard.contains("\"ruleset\": \"Classic \\\"Pro\\\"\""))
        assertTrue(jsonNoBoard.contains("\"board\": null"))
        assertTrue(jsonNoBoard.contains("\"turnLog\": \"complete\""))

        // An entry saved with word plays only says so rather than passing for a complete log.
        val playsOnlyCsv = MatchReplay.exportTurnLogCsv("Classic", mapOf(0 to "Alice"), records.take(1), completeLog = false)
        assertTrue(playsOnlyCsv.lines().first().startsWith("# Word plays only"))
        assertFalse(csv.lines().first().startsWith("#"))
        val playsOnlyJson = MatchReplay.exportMatchJson(
            matchId = "m-1", rulesetName = "Classic", boardSizeLabel = "7×7", topologyLabel = "Flat",
            playerNamesBySeat = mapOf(0 to "Alice"), finalScores = mapOf(0 to 10), highestWord = "CAT",
            highestWordScore = 10, totalTurns = 1, endReason = "Done", playRecords = records.take(1),
            completeLog = false
        )
        assertTrue(playsOnlyJson.contains("\"turnLog\": \"playsOnly\""))
    }

    // =========================================================================
    // 7. AnimatedGifEncoder
    // =========================================================================

    @Test
    fun animatedGifEncoderHandlesSingleFrameLoopCountsQuantizationAndGuards() {
        // Guard checks
        assertThrows(IllegalArgumentException::class.java) {
            AnimatedGifEncoder.encode(10, 10, emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            AnimatedGifEncoder.encode(0, 10, listOf(AnimatedGifEncoder.GifFrame(IntArray(0))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AnimatedGifEncoder.encode(4, 4, listOf(AnimatedGifEncoder.GifFrame(IntArray(5))))
        }

        // Single-frame GIF omits NETSCAPE2.0 extension
        val pixels = IntArray(16 * 16) { idx ->
            // >256 distinct RGB shades to exercise RGB555 LUT quantization
            val r = (idx * 7) and 0xFF
            val g = (idx * 13) and 0xFF
            val b = (idx * 29) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val singleGif = AnimatedGifEncoder.encode(16, 16, listOf(AnimatedGifEncoder.GifFrame(pixels, delayCentiseconds = 50)))
        assertEquals("GIF89a", String(singleGif, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), singleGif.last())
        assertFalse(
            "Single-frame GIF should omit NETSCAPE2.0 block",
            String(singleGif, Charsets.ISO_8859_1).contains("NETSCAPE2.0")
        )

        // Multi-frame GIF includes NETSCAPE2.0 with requested finite loopCount = 3
        val frame2 = AnimatedGifEncoder.GifFrame(IntArray(16 * 16) { 0xFF143C34.toInt() }, delayCentiseconds = 120)
        val multiGif = AnimatedGifEncoder.encode(
            width = 16,
            height = 16,
            frames = listOf(AnimatedGifEncoder.GifFrame(pixels, 80), frame2),
            loopCount = 3
        )
        val rawLatin = String(multiGif, Charsets.ISO_8859_1)
        val netscapeIdx = rawLatin.indexOf("NETSCAPE2.0")
        assertTrue("Multi-frame GIF must contain NETSCAPE2.0 block", netscapeIdx >= 0)
        // After 11-byte "NETSCAPE2.0": sub-block size (0x03), sub-block id (0x01), loopCount LE16 (0x03, 0x00)
        assertEquals(0x03.toByte(), multiGif[netscapeIdx + 11])
        assertEquals(0x01.toByte(), multiGif[netscapeIdx + 12])
        assertEquals(0x03.toByte(), multiGif[netscapeIdx + 13])
        assertEquals(0x00.toByte(), multiGif[netscapeIdx + 14])
        assertEquals(0x3B.toByte(), multiGif.last())
        val decodedMulti = GifTestDecoder.decode(multiGif, 16, 16)
        assertEquals(3, decodedMulti.loopCount)
        assertEquals(listOf(80, 120), decodedMulti.delaysCs)
        assertTrue("Frame 2 is a single board color", decodedMulti.frames[1].all { it == 0xFF143C34.toInt() })

        // Known palette colors (cube entries and UI accents) must decode to exactly themselves,
        // and off-palette colors must snap to the nearest expected entry.
        val knownInputs = intArrayOf(
            0x000000, 0xFFFFFF, 0x336699, 0xCC0033, 0x0E2924, 0xF59E0B, 0x1D4ED8, 0xF5EBD6,
            0x020202, 0xFDFDFD, 0x3A6A9C
        )
        val expectedColors = intArrayOf(
            0x000000, 0xFFFFFF, 0x336699, 0xCC0033, 0x0E2924, 0xF59E0B, 0x1D4ED8, 0xF5EBD6,
            0x000000, 0xFFFFFF, 0x336699
        )
        val known = IntArray(4 * 4) { i -> (0xFF shl 24) or knownInputs[i % knownInputs.size] }
        val knownGif = AnimatedGifEncoder.encode(4, 4, listOf(AnimatedGifEncoder.GifFrame(known, 50)))
        val decodedKnown = GifTestDecoder.decode(knownGif, 4, 4).frames.single()
        for (i in known.indices) {
            val expected = (0xFF shl 24) or expectedColors[i % expectedColors.size]
            assertEquals(
                "Pixel $i (input #${Integer.toHexString(knownInputs[i % knownInputs.size])})",
                Integer.toHexString(expected),
                Integer.toHexString(decodedKnown[i])
            )
        }
        assertTrue("Distinct inputs must not collapse to one palette entry", decodedKnown.toSet().size >= 8)
    }
}
