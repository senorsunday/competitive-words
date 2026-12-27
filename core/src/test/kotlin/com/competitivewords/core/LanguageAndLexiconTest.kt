package com.competitivewords.core

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.WordOverrideList
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.random.Random

class LanguageAndLexiconTest {

    @Test
    fun diacriticNormalizationFollowsPerLanguageCrosswordConventions() {
        // Spanish strips acute vowel accents but preserves Ñ
        assertEquals("ARBOL", LanguageRegistry.SPANISH.normalizeWord("árbol"))
        assertEquals("NIÑO", LanguageRegistry.SPANISH.normalizeWord("niño"))
        // German preserves Ä, Ö, Ü
        assertEquals("ÄPFEL", LanguageRegistry.GERMAN.normalizeWord("Äpfel"))
        assertEquals("ÜBER", LanguageRegistry.GERMAN.normalizeWord("über"))
        // French strips accents on vowels
        assertEquals("ECOLE", LanguageRegistry.FRENCH.normalizeWord("école"))
        // Ukrainian preserves distinct Cyrillic letters Є, І, Ї, Ґ, Й
        assertEquals("КИЇВ", LanguageRegistry.UKRAINIAN.normalizeWord("Київ"))
        assertEquals("ҐАНОК", LanguageRegistry.UKRAINIAN.normalizeWord("ґанок"))
        assertEquals("ЄДНІСТЬ", LanguageRegistry.UKRAINIAN.normalizeWord("єдність"))
        // Mandarin Pinyin strips tone marks while preserving Ü (including tone-marked ǕǗǙǛ)
        assertEquals("ZHONGGUO", LanguageRegistry.MANDARIN_PINYIN.normalizeWord("zhōngguó"))
        assertEquals("NÜREN", LanguageRegistry.MANDARIN_PINYIN.normalizeWord("nǚrén"))
        assertEquals("LÜ", LanguageRegistry.MANDARIN_PINYIN.normalizeWord("lǜ"))
        // Mandarin & Cantonese Hanzi preserve Simplified and Traditional characters verbatim
        assertEquals("中国", LanguageRegistry.MANDARIN_HANZI.normalizeWord("中国"))
        assertEquals("香港", LanguageRegistry.CANTONESE_HANZI.normalizeWord("香港"))
        assertEquals("飲茶", LanguageRegistry.CANTONESE_HANZI.normalizeWord("飲茶"))
        // Cantonese Jyutping normalizes Latin letters cleanly
        assertEquals("HOENGGONG", LanguageRegistry.CANTONESE_JYUTPING.normalizeWord("hoengGong"))
    }

    @Test
    fun ukrainianMandarinAndCantoneseDistributionsAndAliasesAreValid() {
        // 16 board tile profiles backing 14 UI languages
        assertEquals(16, LanguageRegistry.ALL_LANGUAGES.size)
        assertEquals(14, LanguageRegistry.UI_LANGUAGE_CODES.size)
        assertTrue(setOf("uk", "zh", "yue").all { it in LanguageRegistry.UI_LANGUAGE_CODES })

        // Ukrainian: 33 unique Cyrillic letters + 2 blanks = 104 tiles
        val uk = LanguageRegistry.UKRAINIAN.distribution
        assertEquals(104, uk.totalTiles)
        assertEquals(33, uk.nonBlankSymbols.size)
        assertTrue(setOf("Є", "І", "Ї", "Ґ").all { it in uk.nonBlankSymbols })
        assertFalse("Ё" in uk.nonBlankSymbols)
        assertFalse("Ъ" in uk.nonBlankSymbols)
        assertFalse("Ы" in uk.nonBlankSymbols)
        assertFalse("Э" in uk.nonBlankSymbols)

        // Mandarin Pinyin: 100 tiles with Ü, no V
        val zhPinyin = LanguageRegistry.MANDARIN_PINYIN.distribution
        assertEquals(100, zhPinyin.totalTiles)
        assertTrue("Ü" in zhPinyin.nonBlankSymbols)
        assertFalse("V" in zhPinyin.nonBlankSymbols)

        // Mandarin Hanzi: 120 tiles (62 unique Simplified Hanzi + 6 blanks)
        val zhHanzi = LanguageRegistry.MANDARIN_HANZI.distribution
        assertEquals(120, zhHanzi.totalTiles)
        assertEquals(62, zhHanzi.nonBlankSymbols.toSet().size)
        assertTrue(setOf("中", "国", "风", "电", "龙").all { it in zhHanzi.nonBlankSymbols })

        // Cantonese Jyutping: 100 tiles, 22 LSHK letters (no Q, R, V, X)
        val yueJyutping = LanguageRegistry.CANTONESE_JYUTPING.distribution
        assertEquals(100, yueJyutping.totalTiles)
        assertEquals(22, yueJyutping.nonBlankSymbols.size)
        assertTrue(setOf("Q", "R", "V", "X").none { it in yueJyutping.nonBlankSymbols })

        // Cantonese Hanzi: 120 tiles (62 unique Traditional/Cantonese Hanzi + 6 blanks)
        val yueHanzi = LanguageRegistry.CANTONESE_HANZI.distribution
        assertEquals(120, yueHanzi.totalTiles)
        assertEquals(62, yueHanzi.nonBlankSymbols.toSet().size)
        assertTrue(setOf("粵", "港", "飲", "食", "睇", "講", "靚", "細").all { it in yueHanzi.nonBlankSymbols })

        // Alias resolution
        assertEquals(LanguageRegistry.UKRAINIAN, LanguageRegistry.get("uk-UA"))
        assertEquals(LanguageRegistry.MANDARIN_PINYIN, LanguageRegistry.get("zh"))
        assertEquals(LanguageRegistry.MANDARIN_HANZI, LanguageRegistry.get("zh-Hans"))
        assertEquals(LanguageRegistry.CANTONESE_JYUTPING, LanguageRegistry.get("yue"))
        assertEquals(LanguageRegistry.CANTONESE_HANZI, LanguageRegistry.get("zh-HK"))
        assertEquals(LanguageRegistry.CANTONESE_HANZI, LanguageRegistry.get("zh-MO"))

        // Auto-scaling works cleanly even for 62-symbol Hanzi bags on tiny boards
        val smallHanzi = Ruleset(
            id = "small-hanzi",
            name = "Small Hanzi",
            boardWidth = 5,
            boardHeight = 5,
            rackSize = 5,
            languageCodes = listOf("zh-hanzi"),
            autoScaleTileBag = true
        )
        assertEquals(20, LanguageRegistry.resolveTileDistribution(smallHanzi).totalTiles)
    }

    @Test
    fun ukrainianVowelsAndHanziIdeographsWorkWithRackLeaveAndAiSearch() {
        // Ukrainian vowels Є, І, Ї are recognized
        assertTrue(RackLeaveEvaluator.isVowel("Є"))
        assertTrue(RackLeaveEvaluator.isVowel("І"))
        assertTrue(RackLeaveEvaluator.isVowel("Ї"))

        // Hanzi ideographs are not penalized as all-consonant racks
        assertTrue(RackLeaveEvaluator.isIdeograph("中"))
        assertTrue(RackLeaveEvaluator.isIdeograph("粵"))
        val hanziLeave = listOf(
            Tile(1, "人", 1), Tile(2, "大", 1), Tile(3, "天", 1), Tile(4, "水", 1)
        )
        assertTrue(
            "All-1pt distinct Hanzi leave should have positive equity",
            RackLeaveEvaluator.evaluate(hanziLeave, englishValues = false) > 0.0
        )

        // AI plays valid Cantonese Hanzi compound words cleanly
        val yueRuleset = Ruleset(id = "yue-h", name = "Cantonese Hanzi", languageCodes = listOf("yue-hanzi"))
        val yueLex = CompositeLexicon(
            lexicons = listOf(LexiconLoader.loadFromText("yue-h", "yue-hanzi", "Cantonese", "飲茶\n香港\n好食\n開心\n屋企")),
            splitDigraphs = false
        )
        val seats = listOf(
            PlayerSeat(0, "ai-6", "AI", PlayerKind.AI, aiTier = 6, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val rack = listOf(
            Tile(1, "飲", 2), Tile(2, "茶", 3), Tile(3, "香", 8), Tile(4, "港", 8),
            Tile(5, "好", 1), Tile(6, "食", 2), Tile(7, "", 0, isBlank = true)
        )
        val state = MatchEngine.createInitialState(
            matchId = "yue-test",
            ruleset = yueRuleset,
            seats = seats,
            initialRacks = mapOf(0 to rack, 1 to emptyList()),
            initialRackCounts = mapOf(0 to rack.size, 1 to 7),
            remainingBagCount = 80
        )
        val action = AiPlayerEngine.chooseTurn(
            state = state,
            seatIndex = 0,
            lexicon = yueLex,
            tier = 6,
            activeSymbols = LanguageRegistry.CANTONESE_HANZI.distribution.nonBlankSymbols,
            budgetMs = 1_000L,
            rng = Random(7)
        )
        assertTrue("AI should play a valid Cantonese Hanzi word", action is TurnAction.PlayWords)
    }

    @Test
    fun multiLanguageTileBagMergesAndSplitsDigraphsByDefault() {
        // Pure Spanish keeps digraphs CH, LL, RR
        val pureEs = Ruleset(id = "es", name = "Spanish", languageCodes = listOf("es"), splitDigraphsInMixedLanguage = true)
        val esDist = LanguageRegistry.resolveTileDistribution(pureEs)
        assertTrue("Pure Spanish should include CH tile", "CH" in esDist.nonBlankSymbols)
        assertTrue("Pure Spanish should include Ñ tile", "Ñ" in esDist.nonBlankSymbols)

        // Mixed English + Spanish + German splits digraphs into single letters and includes Ñ, Ä, Ö, Ü
        val mixed = Ruleset(
            id = "mix",
            name = "EN+ES+DE",
            languageCodes = listOf("en", "es", "de"),
            splitDigraphsInMixedLanguage = true
        )
        val mixDist = LanguageRegistry.resolveTileDistribution(mixed)
        assertFalse("Mixed language should split CH digraph", "CH" in mixDist.nonBlankSymbols)
        assertTrue("Ñ" in mixDist.nonBlankSymbols)
        assertTrue("Ä" in mixDist.nonBlankSymbols)
        assertTrue("Z" in mixDist.nonBlankSymbols)
    }

    @Test
    fun autoScaleTileBagAdaptsAcross4x4To100x100AndAllowsManualOverride() {
        val small = Ruleset(id = "s", name = "4x4", boardWidth = 4, boardHeight = 4, rackSize = 4, autoScaleTileBag = true)
        assertEquals(20, LanguageRegistry.resolveTileDistribution(small).totalTiles)

        val classic = Ruleset.classic()
        assertEquals(102, LanguageRegistry.resolveTileDistribution(classic).totalTiles)

        val huge = Ruleset(id = "h", name = "100x100", boardWidth = 100, boardHeight = 100, autoScaleTileBag = true)
        assertEquals(2500, LanguageRegistry.resolveTileDistribution(huge).totalTiles)

        val custom5000 = Ruleset(id = "c", name = "Custom 5000", boardWidth = 100, boardHeight = 100, targetTileBagSize = 5000)
        assertEquals(5000, LanguageRegistry.resolveTileDistribution(custom5000).totalTiles)
    }

    @Test
    fun compositeLexiconSupportsMultiLanguageUnionOverridesAndBinaryRoundTrip() {
        val en = LexiconLoader.loadFromText("en", "en", "English", "HELLO\nWORLD\nCAT")
        val es = LexiconLoader.loadFromText("es", "es", "Spanish", "HOLA\nNIÑO\nGATO")

        // Verify binary export/import round-trip produces identical SHA-256 checksum
        val binary = LexiconLoader.exportBinary(es)
        val reloaded = LexiconLoader.loadFromStream("es", "es", "Spanish", ByteArrayInputStream(binary))
        assertEquals(es.ref.sha256, reloaded.ref.sha256)
        assertEquals(es.words, reloaded.words)

        val composite = CompositeLexicon(
            lexicons = listOf(en, reloaded),
            splitDigraphs = true,
            initialOverrides = WordOverrideList(
                id = "house",
                name = "House",
                addedWords = setOf("ZORBLE"),
                bannedWords = setOf("CAT")
            )
        )
        assertTrue(composite.isValidWord("HELLO"))
        assertTrue(composite.isValidWord("NIÑO"))
        assertTrue("Added word should be accepted", composite.isValidWord("ZORBLE"))
        assertFalse("Banned word must be rejected", composite.isValidWord("CAT"))
        assertFalse(composite.isValidWord("NOTAWORLD"))
    }

    @Test
    fun loadedWordsMatchTheLanguageRulesInEveryLanguage() {
        for ((code, profile) in LanguageRegistry.ALL_LANGUAGES) {
            val letters = profile.distribution.nonBlankSymbols.filter { it.length == 1 } + listOf("A", "Z", "É", "Ü", "Ё")
            val raw = letters.flatMap { a -> letters.take(12).map { b -> a + b } }
                .flatMap { listOf(it, it.lowercase()) } + listOf("l\u0142d", "cafe\u0301", "o'neil", "stra\u00dfe")
            val expected = raw.map { profile.normalizeWord(it) }.filter { it.length >= 2 }.toSet()
            val loaded = LexiconLoader.loadFromStream("t", code, code, raw.joinToString("\n").byteInputStream())
            assertEquals("Words of $code", expected, loaded.words)
        }
    }

    @Test
    fun trieKeepsChildrenInTileOrderAndFindsEachOne() {
        val words = ('Z' downTo 'A').map { "$it" + "A" } + listOf("CHA", "CAB")
        val lexicon = LexiconLoader.loadFromStream("t", "es", "es", words.joinToString("\n").byteInputStream())
        val root = CompositeLexicon(listOf(lexicon), splitDigraphs = false).root
        val keys = root.children.keys
        assertEquals(keys.sorted(), keys)
        assertTrue("CH" in keys && "C" in keys)
        for (key in keys) assertEquals(key, root.children[key]!!.key)
        assertNull(root.children["Ñ"])
        assertTrue(root.children["CH"]!!.children["A"]!!.isTerminal)
        assertTrue(root.children["C"]!!.children["A"]!!.children["B"]!!.isTerminal)
        assertTrue(root.children["C"]!!.children["A"]!!.isTerminal)
        assertTrue(root.children["B"]!!.children["A"]!!.children.isEmpty())
    }
}
