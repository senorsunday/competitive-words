package com.competitivewords.core

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.GridlockEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.SpecialModesEngine
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ThemeAndUpgradesTest {

    private fun testLexicon(words: Collection<String>): CompositeLexicon =
        CoreTestFixtures.lexicon(words, splitDigraphs = false)

    @Test
    fun themeMode_allSixCategoriesAreRichCleanAndEmpiricallyBalanced() {
        for (category in ThemeModeEngine.ThemeCategory.entries) {
            val words = ThemeModeEngine.wordsFor(category)
            assertTrue("${category.name} should have >= 200 words (got ${words.size})", words.size >= 200)
            assertTrue(
                "${category.name} should only have uppercase A-Z 2..13 letters",
                words.all { it.length in 2..13 && it.all { ch -> ch in 'A'..'Z' } }
            )

            // Verify empirical tile distribution has zero dead letters and generous blanks
            val dist = ThemeModeEngine.buildBalancedTileDistribution(category)
            val usedLetters = words.flatMap { it.toList() }.map { it.toString() }.toSet()
            val bagNonBlankSymbols = dist.specs.filterNot { it.isBlank }.map { it.symbol }.toSet()
            assertTrue(
                "${category.name} bag should contain no dead letters outside the dictionary",
                bagNonBlankSymbols.all { it in usedLetters }
            )
            val blankTotal = dist.specs.filter { it.isBlank }.sumOf { it.count }
            assertTrue("${category.name} should have >= 7 blanks (got $blankTotal)", blankTotal >= 7)

            // Run Monte Carlo opening-rack balance analysis with default 10-tile rack
            val report = ThemeModeEngine.analyzeBalance(
                category = category,
                rackSize = ThemeModeEngine.DEFAULT_RACK_SIZE,
                samples = 200
            )
            println(
                "THEME BALANCE [${category.name}]: words=${report.wordCount}, short=${report.shortWordCount}, " +
                    "playable=${report.openingPlayableRatePercent}%, avgWords=${"%.2f".format(report.avgWordsPerOpeningRack)}, " +
                    "blanks=${report.blankCount}, grade=${report.grade}"
            )
            assertTrue(
                "${category.name} opening playable rate should be >= 85% (got ${report.openingPlayableRatePercent}%)",
                report.openingPlayableRatePercent >= 85
            )
            assertTrue(
                "${category.name} balance grade should be GOOD or EXCELLENT (got ${report.grade})",
                report.grade == ThemeModeEngine.BalanceGrade.GOOD ||
                    report.grade == ThemeModeEngine.BalanceGrade.EXCELLENT
            )
        }
    }

    @Test
    fun themeMode_rejectsNonThemeWordsAllowsSwapAndPlaysRealAiMatch() {
        val category = ThemeModeEngine.ThemeCategory.FOODS
        val lex = ThemeModeEngine.buildThemeLexicon(category)
        assertTrue("PIZZA must be valid in FOODS", lex.isValidWord("PIZZA"))
        assertFalse("GALAXY must NOT be valid in FOODS", lex.isValidWord("GALAXY"))

        val seats = listOf(
            PlayerSeat(0, "bot-1", "Bot 1", PlayerKind.AI, aiTier = 5),
            PlayerSeat(1, "bot-2", "Bot 2", PlayerKind.AI, aiTier = 5)
        )
        val themeRef = LexiconRef("theme-foods", "en", "Theme: Foods", "sha")
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModesEngine.SpecialModeKind.THEME_MODE,
            seats = seats,
            languageCode = "en",
            lexiconRefs = listOf(themeRef),
            themeCategory = category,
            themeRackSize = ThemeModeEngine.DEFAULT_RACK_SIZE,
            seed = 4242L
        )

        assertEquals(ThemeModeEngine.BOARD_SIZE, session.matchState.board.width)
        assertEquals(ThemeModeEngine.DEFAULT_RACK_SIZE, session.matchState.racks[0]?.size)
        assertEquals(ThemeModeEngine.DEFAULT_RACK_SIZE, session.matchState.racks[1]?.size)

        // Verify opening rack for seat 0 is guaranteed playable!
        val openingWords = RackPracticeEngine.findAllRackWords(
            rack = session.matchState.racks[0].orEmpty(),
            lexicon = lex,
            maxResults = 10
        )
        assertTrue("Guaranteed playable opening rack must have >= 1 theme word", openingWords.isNotEmpty())

        // Verify Swap works in Theme Mode
        val firstTileId = session.matchState.racks[0]!!.first().id
        val swapped = SpecialModesEngine.applySwap(session, listOf(firstTileId))
        assertNotSame("Swap should advance session state", session, swapped)
        assertEquals(1, swapped.activeSeatIndex)
        val swappedRack = swapped.matchState.racks[0].orEmpty()
        assertFalse("Swapped tile must leave seat 0's rack", swappedRack.any { it.id == firstTileId })
        assertEquals("Swap must draw a replacement", session.matchState.racks[0]!!.size, swappedRack.size)

        // Simulate 10 AI turns to verify real crossword formation and zero stalling
        // Seeded AI with its search clock frozen: the play count depends on Theme rules, not machine speed.
        var wordsPlayed = 0
        val aiRng = Random(4242)
        CoreTestFixtures.withUnboundedAiSearch { repeat(10) {
            if (!session.isFinished) {
                val prevPlaced = session.matchState.board.placedTiles.size
                session = SpecialModesEngine.applyAiTurn(session, lex, aiRng)
                if (session.matchState.board.placedTiles.size > prevPlaced) {
                    wordsPlayed++
                }
            }
        } }
        assertTrue("AI vs AI Theme Mode should play multiple real words (played $wordsPlayed)", wordsPlayed >= 5)
        assertTrue(
            "All formed words on board must belong to the FOODS theme dictionary",
            session.matchState.turnHistory
                .flatMap { it.formedWords }
                .all { lex.isValidWord(it.word) }
        )
    }

    @Test
    fun customThemeDictionary_parsesCleansDeduplicatesAndReportsInvalidTokens() {
        val raw = """
            latte, espresso; mocha  LATTE
            "cappuccino", (macchiato)
            a, 123, coffee-bean, supercalifragilistic
            brew | roast / crema
        """.trimIndent()
        val parsed = ThemeModeEngine.parseCustomWordInput(raw)
        assertEquals(
            listOf("BREW", "CAPPUCCINO", "CREMA", "ESPRESSO", "LATTE", "MACCHIATO", "MOCHA", "ROAST"),
            parsed.words
        )
        assertEquals(1, parsed.duplicateCount) // duplicate LATTE
        assertEquals(4, parsed.ignoredTokenCount) // a, 123, coffee-bean, supercalifragilistic
    }

    @Test
    fun customThemeDictionary_balancesCompactListAndPlaysRealAiMatch() {
        val coffeeWords = listOf(
            "BREW", "CAFE", "BEAN", "ROAST", "LATTE", "MOCHA", "CREMA", "DRIP", "POUR", "FOAM",
            "MILK", "SHOT", "CUP", "MUG", "JAVA", "DECAF", "AROMA", "GRIND", "PRESS", "STEAM",
            "SYRUP", "COCOA", "CHAI", "TONIC", "BLOND", "DARK", "BOLD", "RICH", "NUTTY", "SWEET",
            "ESPRESSO", "CORTADO", "LUNGO", "FRAPPE", "AFFOGATO", "MACCHIATO", "BARISTA", "FILTER",
            "KETTLE", "CARAFE"
        )
        val customTheme = ThemeModeEngine.CustomThemeDictionary(
            id = "coffee-custom-1",
            name = "Coffee Shop",
            words = coffeeWords,
            updatedAtEpochMs = 1700000000000L
        )
        val lex = ThemeModeEngine.buildThemeLexicon(customTheme)
        assertTrue(lex.isValidWord("LATTE"))
        assertTrue(lex.isValidWord("ESPRESSO"))
        assertFalse("Words outside custom list must be rejected", lex.isValidWord("PIZZA"))

        // Compact custom dictionary receives boosted wildcard blanks for smooth playability
        val dist = ThemeModeEngine.buildBalancedTileDistribution(customTheme)
        val blankCount = dist.specs.filter { it.isBlank }.sumOf { it.count }
        assertTrue("Compact 40-word custom theme should get >= 12 blanks (got $blankCount)", blankCount >= 12)
        val usedLetters = coffeeWords.flatMap { it.toList() }.map { it.toString() }.toSet()
        assertTrue(dist.specs.filterNot { it.isBlank }.all { it.symbol in usedLetters })

        val report = ThemeModeEngine.analyzeBalance(
            customTheme = customTheme,
            rackSize = ThemeModeEngine.MAX_RACK_SIZE,
            samples = 100
        )
        assertEquals(coffeeWords.size, report.wordCount)
        assertNull(report.category)
        assertTrue(
            "Compact custom theme with boosted blanks & 11-tile rack should be highly playable (got ${report.openingPlayableRatePercent}%)",
            report.openingPlayableRatePercent >= 85
        )

        val seats = listOf(
            PlayerSeat(0, "bot-1", "Bot 1", PlayerKind.AI, aiTier = 5),
            PlayerSeat(1, "bot-2", "Bot 2", PlayerKind.AI, aiTier = 5)
        )
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModesEngine.SpecialModeKind.THEME_MODE,
            seats = seats,
            languageCode = "en",
            customTheme = customTheme,
            themeRackSize = ThemeModeEngine.MAX_RACK_SIZE,
            seed = 7777L
        )
        assertEquals("Theme: Coffee Shop", session.matchState.ruleset.name)
        assertEquals(customTheme, session.customTheme)
        assertNull(session.themeCategory)
        assertEquals(ThemeModeEngine.MAX_RACK_SIZE, session.matchState.racks[0]?.size)

        var plays = 0
        val aiRng = Random(5151)
        CoreTestFixtures.withUnboundedAiSearch {
            repeat(8) {
                if (!session.isFinished) {
                    val before = session.matchState.board.placedTiles.size
                    session = SpecialModesEngine.applyAiTurn(session, lex, aiRng)
                    if (session.matchState.board.placedTiles.size > before) plays++
                }
            }
        }
        assertTrue("AI vs AI custom theme match should play multiple words (played $plays)", plays >= 4)
        assertTrue(
            "Every word played must belong strictly to the custom Coffee Shop dictionary",
            session.matchState.turnHistory.flatMap { it.formedWords }.all { lex.isValidWord(it.word) }
        )
    }

    @Test
    fun gridlock_supportsSmallMediumAndLargeSizesWithZeroInitialWords() {
        val lex = testLexicon(
            listOf("CAT", "DOG", "SUN", "RUN", "BAT", "HAT", "RAT", "MAT", "SAT", "PAT", "STAR", "PLANET", "QUARTZ")
        )
        val keys = mutableSetOf<String>()
        for (preset in GridlockEngine.GridSizePreset.entries) {
            val s1 = GridlockEngine.generateDailySession("2026-12-14", "en", lex, sizePreset = preset)!!
            val s2 = GridlockEngine.generateDailySession("2026-12-14", "en", lex, sizePreset = preset)!!

            assertEquals(preset.size, s1.gridSize)
            assertEquals(preset.size, s1.currentGrid.size)
            assertTrue(s1.currentGrid.all { it.size == preset.size })
            assertEquals("Generation must be deterministic for ${preset.name}", s1.currentGrid, s2.currentGrid)
            assertEquals("Starting grid must contain zero valid words for ${preset.name}", 0, s1.currentEvaluation.wordCount)
            assertTrue("Storage key must be unique per size", keys.add(s1.storageKey()))

            // Shifting a row then a column wraps exactly that line and keeps grid dimensions intact.
            val n = preset.size
            val g0 = s1.currentGrid
            val shifted = GridlockEngine.applyShift(s1, GridlockEngine.ShiftAxis.ROW, index = 0, delta = 1, lexicon = lex)
            assertEquals(1, shifted.shiftsUsed)
            val expectedRow = g0.mapIndexed { y, row -> if (y == 0) List(n) { x -> row[(x - 1 + n) % n] } else row }
            assertEquals(expectedRow, shifted.currentGrid)
            assertEquals(g0[0].last(), shifted.currentGrid[0][0])
            assertEquals(n, shifted.currentGrid.size)
            assertTrue(shifted.currentGrid.all { it.size == n })

            val col = n - 1
            val colShifted = GridlockEngine.applyShift(shifted, GridlockEngine.ShiftAxis.COLUMN, index = col, delta = -1, lexicon = lex)
            assertEquals(2, colShifted.shiftsUsed)
            val g1 = shifted.currentGrid
            val expectedCol = List(n) { y -> List(n) { x -> if (x == col) g1[(y + 1) % n][col] else g1[y][x] } }
            assertEquals(expectedCol, colShifted.currentGrid)
            assertEquals(g1[0][col], colShifted.currentGrid[n - 1][col])
            assertEquals(n, colShifted.currentGrid.size)
            assertTrue(colShifted.currentGrid.all { it.size == n })
        }
        assertEquals(3, keys.size)
    }

    @Test
    fun practiceAndCoachingUpgrades_generateNewModesDecksDrillsAndCoachModes() {
        val sampleWords = listOf(
            "AA", "QI", "QAT", "QIS", "ZA", "ZAX", "JAZ", "AEIOU", "AUREI", "OURIE",
            "CRWTH", "MYTHS", "LYNCH", "RHYTHM",
            "SATIRE", "SATIRES", "RETINA", "RETINAS", "TRAINER", "RETAINS", "STAINER", "RETSINA",
            "CAT", "CATS", "SCAT", "CAR", "CARS", "SCAR", "CART", "CARD", "CARE", "EAR", "EARS",
            "TEAR", "BEAR", "PEAR", "WEAR", "FEAR", "NEAR", "HEAR", "GEAR", "DEAR", "SEAR",
            "ATE", "RATE", "LATE", "MATE", "DATE", "GATE", "FATE", "HATE", "TALE", "SALE", "PALE",
            "QUIZ", "JAZZ", "FIZZ", "BUZZ", "QUARTZ", "JACKET", "ZEBRA",
            // Eight-letter words, so Bingo Hunter can seed an eight-tile rack
            "STAINERS", "RETRAINS", "TRAINERS", "STRAINER"
        )
        val lex = testLexicon(sampleWords)
        val dist = LanguageRegistry.ENGLISH.distribution

        // All 6 curated decks build cleanly
        for (deckKind in RackPracticeEngine.CuratedDeckKind.entries) {
            val deck = RackPracticeEngine.buildCuratedDeck(lex, deckKind, maxResults = 50)
            assertNotNull(deck)
        }
        fun deck(kind: RackPracticeEngine.CuratedDeckKind) = RackPracticeEngine.buildCuratedDeck(lex, kind)
        // Each deck picks its own kind of word: check what goes in and what stays out.
        val twos = deck(RackPracticeEngine.CuratedDeckKind.TWO_LETTER)
        assertTrue(twos.containsAll(listOf("AA", "QI", "ZA")))
        assertTrue(twos.all { it.length == 2 })
        val qNoU = deck(RackPracticeEngine.CuratedDeckKind.Q_WITHOUT_U)
        assertTrue(qNoU.containsAll(listOf("QI", "QAT", "QIS")))
        assertTrue(qNoU.all { 'Q' in it && 'U' !in it })
        assertFalse(qNoU.contains("QUIZ"))
        val threes = deck(RackPracticeEngine.CuratedDeckKind.THREE_LETTER_POWER)
        assertTrue(threes.isNotEmpty() && threes.all { it.length == 3 })
        assertTrue(threes.containsAll(listOf("ZAX", "JAZ")))
        assertFalse("A plain three-letter word isn't a power word", threes.contains("CAT"))
        val vowelDumps = deck(RackPracticeEngine.CuratedDeckKind.VOWEL_DUMPS)
        assertTrue(vowelDumps.contains("AEIOU"))
        assertFalse(vowelDumps.contains("RHYTHM"))
        val consonantDumps = deck(RackPracticeEngine.CuratedDeckKind.CONSONANT_DUMPS)
        assertTrue(consonantDumps.contains("CRWTH"))
        assertFalse(consonantDumps.contains("AEIOU"))
        val stems = deck(RackPracticeEngine.CuratedDeckKind.BINGO_STEMS)
        assertTrue(stems.containsAll(listOf("RETAINS", "SATIRES")))
        assertTrue(stems.all { it.length == 7 })
        assertFalse(stems.contains("JACKETS"))
        assertNotEquals(twos, threes)

        // Bingo Hunter & High-Value Dump practice challenges with configurable rack size + blank
        val bingoChallenge = RackPracticeEngine.generateChallenge(
            distribution = dist,
            lexicon = lex,
            rackSize = 8,
            mode = RackPracticeEngine.PracticeMode.BINGO_HUNTER,
            includeBlank = true,
            rng = Random(77)
        )
        assertEquals(8, bingoChallenge.tiles.size)
        assertTrue("includeBlank = true should include a blank tile", bingoChallenge.tiles.any { it.isBlank })
        assertTrue("Bingo Hunter must deal a rack with an eight-tile play", bingoChallenge.hasBingo)
        assertTrue(bingoChallenge.validWords.any { it.isBingo && it.word.length == 8 })

        val dumpChallenge = RackPracticeEngine.generateChallenge(
            distribution = dist,
            lexicon = lex,
            rackSize = 7,
            mode = RackPracticeEngine.PracticeMode.HIGH_VALUE_DUMP,
            includeBlank = false,
            rng = Random(88)
        )
        assertTrue(dumpChallenge.validWords.isNotEmpty())
        val heavySymbols = dist.specs.filter { !it.isBlank && it.points >= 5 }.map { it.symbol }.toSet()
        assertTrue("High-Value Dump must deal a high-value tile", dumpChallenge.tiles.any { it.symbol in heavySymbols })
        assertTrue(
            "High-Value Dump must offer a word that plays a high-value tile",
            dumpChallenge.validWords.any { w -> w.word.any { it.toString() in heavySymbols } }
        )

        // Hook Master Drill
        val hookDrill = RackPracticeEngine.generateHookDrill(lex, rng = Random(99))
        assertNotNull("Hook drill should find a base word with valid hooks", hookDrill)
        assertTrue(hookDrill!!.validHooks.isNotEmpty())
        assertTrue(hookDrill.candidateLetters.containsAll(hookDrill.validHooks))

        // Leave Coach Quiz
        val leaveQuiz = RackPracticeEngine.generateLeaveCoachQuiz(lex, dist, englishValues = true, rng = Random(101))
        assertNotNull("Leave coach quiz should generate candidate options", leaveQuiz)
        assertTrue(leaveQuiz!!.options.size >= 2)
        assertTrue(leaveQuiz.bestOptionIndex in leaveQuiz.options.indices)

        // All 4 CoachModes exist and work cleanly
        assertEquals(4, RackLeaveEvaluator.CoachMode.entries.size)
        assertTrue(RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL in RackLeaveEvaluator.CoachMode.entries)
        assertTrue(RackLeaveEvaluator.CoachMode.BINGO_HUNTER in RackLeaveEvaluator.CoachMode.entries)
    }

    @Test
    fun customWordInputAndSanitizeName_trimUnicodeNonDecimalDigitsAndEnforceBounds() {
        // Superscripts/fractions (\p{No}) and emoji surrogate pairs around words should be trimmed,
        // while embedded decimal digits cause the token to be ignored.
        val raw = "  apple², 🍌banana½; CHERRY! apple, a, toolongwordexceeding13, café, word9,   star|MOON/sun "
        val parsed = ThemeModeEngine.parseCustomWordInput(raw)

        assertEquals(listOf("APPLE", "BANANA", "CHERRY", "MOON", "STAR", "SUN"), parsed.words)
        assertEquals("Duplicate 'apple' must be counted once", 1, parsed.duplicateCount)
        // Ignored: "a" (len 1), "toolongwordexceeding13" (len > 13), "café" (non A-Z), "word9" (contains digit 9)
        assertEquals(4, parsed.ignoredTokenCount)

        val emptyParsed = ThemeModeEngine.parseCustomWordInput("   \n\t  ")
        assertTrue(emptyParsed.words.isEmpty())
        assertEquals(0, emptyParsed.ignoredTokenCount)
        assertEquals(0, emptyParsed.duplicateCount)

        // sanitizeCustomName collapses internal whitespace and clamps to MAX_CUSTOM_NAME_LENGTH
        assertEquals("Space Club", ThemeModeEngine.sanitizeCustomName("  Space   \t\n  Club  "))
        val longName = ThemeModeEngine.sanitizeCustomName("A".repeat(ThemeModeEngine.MAX_CUSTOM_NAME_LENGTH + 15))
        assertEquals(ThemeModeEngine.MAX_CUSTOM_NAME_LENGTH, longName.length)
    }
}

