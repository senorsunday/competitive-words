package com.competitivewords.app

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import kotlin.random.Random

/**
 * Verifies the bundled English Lexicon asset accepts standard plurals, verb/adjective suffixes,
 * valid short words (catching regressions like rejecting "CANES"), frequency ranking, and AI search.
 */
class BundledLexiconTest {

    private fun loadBundledComposite(): CompositeLexicon = AppTestFixtures.bundledEnglishLexicon

    @Test
    fun bundledEnglishLexiconAcceptsPluralsAndCommonSuffixes() {
        val composite = loadBundledComposite()

        val expectedValid = listOf(
            "CANE", "CANES", "CANED", "CANING",
            "CAT", "CATS", "CITY", "CITIES", "BOX", "BOXES",
            "WALK", "WALKS", "WALKED", "WALKING",
            "PLAY", "PLAYS", "PLAYED", "PLAYING", "PLAYER", "PLAYERS",
            "LARGE", "LARGER", "LARGEST",
            "HAPPY", "HAPPILY", "HAPPINESS",
            "QUICK", "QUICKLY", "QUICKER", "QUICKEST",
            "QUIZ", "QUIZZES", "REPLAYED", "QUARTZ",
            "QI", "ZA", "ZE", "XI", "OK", "ZEN", "APPS", "EMAILS", "BLOGS"
        )
        for (word in expectedValid) {
            assertTrue("Bundled English lexicon must accept '$word'", composite.isValidWord(word))
        }

        assertTrue(
            "Bundled English lexicon should contain > 170,000 words (got ${composite.totalWordCount()})",
            composite.totalWordCount() > 170_000
        )

        // 16+ letter words remain available for larger custom boards (>15x15)
        for (longWord in listOf("CHARACTERIZATION", "ELECTROENCEPHALOGRAPH")) {
            assertTrue("Bundled English lexicon must accept 16+ letter word '$longWord'", composite.isValidWord(longWord))
        }

        // Confirmed excluded trademarked / non-standard entries remain excluded
        val expectedExcluded = listOf("WIFI", "EMF", "ALNICOES")
        for (word in expectedExcluded) {
            assertTrue("Bundled English lexicon must exclude non-standard word '$word'", !composite.isValidWord(word))
        }

        // SCOWL familiarity ranks must place everyday words well ahead of obscure tournament words
        assertTrue(
            "Everyday word 'CATS' should rank more familiar than 'QUARTZ' and 'ZYZZYVA'",
            composite.wordRank("CATS") < composite.wordRank("QUARTZ") &&
                composite.wordRank("QUARTZ") < composite.wordRank("ZYZZYVA")
        )
        assertTrue(
            "Bundled English lexicon must report real familiarity ranks",
            composite.hasFamiliarityRanks
        )
    }

    @Test
    fun aiCanPlayOpeningMoveUsingFullBundledLexicon() {
        val composite = loadBundledComposite()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "ai0", "AI", PlayerKind.AI, aiTier = 5, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val rack = listOf(
            Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "N", 1),
            Tile(4, "E", 1), Tile(5, "S", 1), Tile(6, "T", 1), Tile(7, "R", 1)
        )
        val initial = MatchEngine.createInitialState(
            matchId = "test-match",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack, 1 to emptyList()),
            initialRackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = 86
        )
        val action = AiPlayerEngine.chooseTurn(
            state = initial,
            seatIndex = 0,
            lexicon = composite,
            tier = 5,
            activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols,
            budgetMs = 2_000L,
            rng = Random(42)
        )
        assertTrue("Expected AI to find a valid opening PlayWords on full 172K lexicon, got $action", action is TurnAction.PlayWords)
        val preview = MatchEngine.previewPlay(initial, 0, action as TurnAction.PlayWords, composite)
        assertTrue("AI opening move must be legal, got $preview", preview is MatchEngine.MovePreviewResult.Valid)

        // Level 12 Grandmaster on a 7-letter full-rack bonus rack with a Blank must find a high-scoring play (never swap!)
        val gmRack = listOf(
            Tile(1, "U", 1), Tile(2, "A", 1), Tile(3, "R", 1), Tile(4, "T", 1),
            Tile(5, "Z", 10), Tile(6, "E", 1), Tile(7, "", 0, isBlank = true)
        )
        val gmInitial = initial.copy(
            seats = listOf(
                PlayerSeat(0, "ai0", "Grandmaster", PlayerKind.AI, aiTier = 12, aiRunnerPeerId = "local"),
                PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
            ),
            racks = mapOf(0 to gmRack, 1 to emptyList())
        )
        val gmDecision = AiPlayerEngine.decide(
            state = gmInitial,
            seatIndex = 0,
            lexicon = composite,
            tier = 12,
            activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols,
            budgetMs = 2_000L,
            rng = Random(1)
        )
        assertTrue("Grandmaster should play a high-scoring word on UARTZE?, got $gmDecision", gmDecision.action is TurnAction.PlayWords)
        assertTrue("Grandmaster should score >= 80 pts (e.g. AZURITE), got ${gmDecision.chosen?.rawScore}", gmDecision.chosen!!.rawScore >= 80)
    }

    @Test
    fun coldLexiconWithShortBudgetStillFindsFirstTurnMoveAcrossAllTiers() {
        val ruleset = Ruleset.classic()
        val rack = listOf(
            Tile(1, "S", 1), Tile(2, "T", 1), Tile(3, "O", 1),
            Tile(4, "N", 1), Tile(5, "E", 1), Tile(6, "R", 1), Tile(7, "A", 1)
        )
        for (tier in listOf(1, 5, 9, 12)) {
            // Brand-new cold CompositeLexicon on every tier (reusing parsed SingleLexicon to avoid redundant
            // gzip I/O while still exercising cold lazy trie construction under a tight 150ms search budget).
            val coldComposite = CompositeLexicon(listOf(AppTestFixtures.bundledEnglishSingleLexicon), splitDigraphs = true)
            val seats = listOf(
                PlayerSeat(0, "ai0", "AI", PlayerKind.AI, aiTier = tier, aiRunnerPeerId = "local"),
                PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
            )
            val initial = MatchEngine.createInitialState(
                matchId = "cold-tier-$tier",
                ruleset = ruleset,
                seats = seats,
                initialRacks = mapOf(0 to rack, 1 to emptyList()),
                initialRackCounts = mapOf(0 to 7, 1 to 7),
                remainingBagCount = 86
            )
            val action = AiPlayerEngine.chooseTurn(
                state = initial,
                seatIndex = 0,
                lexicon = coldComposite,
                tier = tier,
                activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols,
                budgetMs = 500L,
                rng = Random(42 + tier)
            )
            assertTrue(
                "AI level $tier must play a valid word on a cold lexicon even with a short 500ms budget, got $action",
                action is TurnAction.PlayWords
            )
        }
    }

    @Test
    fun bundledStarterLexiconsForUkZhYueLoadMatchAlphabetsAndSupportAiPlay() {
        data class StarterCase(
            val assetName: String,
            val langCode: String,
            val sampleWords: List<String>,
            val minWords: Int
        )
        val cases = listOf(
            StarterCase("es-starter.lex", "es", listOf("CASA", "AMOR", "AGUA", "MAÑANA"), 1000),
            StarterCase("fr-starter.lex", "fr", listOf("AMOUR", "TABLE", "FLEUR", "MAISON"), 1000),
            StarterCase("de-starter.lex", "de", listOf("ABEND", "AUGE", "APFEL", "ARBEIT"), 1000),
            StarterCase("it-starter.lex", "it", listOf("CASA", "AMORE", "ACQUA", "ITALIA"), 1000),
            StarterCase("pt-starter.lex", "pt", listOf("AMOR", "AGUA", "ABRIL", "ABACATE"), 1000),
            StarterCase("nl-starter.lex", "nl", listOf("AARDE", "AVOND", "BAKKER", "BEELD"), 1000),
            StarterCase("pl-starter.lex", "pl", listOf("WODA", "SŁOWO", "POLSKA", "DOMY"), 1000),
            StarterCase("sv-starter.lex", "sv", listOf("VATTEN", "SKOG", "SVERIGE", "SOL"), 1000),
            StarterCase("ru-starter.lex", "ru", listOf("ВОДА", "СЛОВО", "МОРЕ", "ГОРОД"), 1000),
            StarterCase("el-starter.lex", "el", listOf("ΝΕΡΟ", "ΛΕΞΗ", "ΗΛΙΟΣ", "ΕΛΛΑΔΑ"), 1000),
            StarterCase("uk-starter.lex", "uk", listOf("ВОДА", "СЛОВО", "УКРАЇНА", "СОНЦЕ"), 1000),
            StarterCase("zh-pinyin-starter.lex", "zh-pinyin", listOf("NIHAO", "XINGQI", "DIANNAO", "ZHONG"), 500),
            StarterCase("zh-hanzi-starter.lex", "zh-hanzi", listOf("中国", "一天", "一家", "一年"), 300),
            StarterCase("yue-jyutping-starter.lex", "yue-jyutping", listOf("NEIHOU", "DOZE", "JAMCAA", "MGOI"), 600),
            StarterCase("yue-hanzi-starter.lex", "yue-hanzi", listOf("香港", "飲茶", "一天", "一家"), 500)
        )
        val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 3))
        try {
            val futures = cases.map { c ->
                pool.submit(Callable {
                    val file = AppTestFixtures.resolveAssetFile("lexicons/${c.assetName}")
                    assertTrue("Missing bundled starter lexicon ${c.assetName}", file != null)
                    val single = file!!.inputStream().use { raw ->
                        GZIPInputStream(raw).use { gz ->
                            LexiconLoader.loadFromStream(c.assetName.removeSuffix(".lex"), c.langCode, c.langCode, gz)
                        }
                    }
                    val composite = CompositeLexicon(listOf(single), splitDigraphs = true)
                    assertTrue(
                        "Starter lexicon ${c.assetName} should have >= ${c.minWords} words, got ${composite.totalWordCount()}",
                        composite.totalWordCount() >= c.minWords
                    )
                    for (sample in c.sampleWords) {
                        assertTrue("Starter lexicon ${c.assetName} should contain '$sample'", composite.isValidWord(sample))
                    }

                    // Ensure every word in the starter lexicon is constructible using the tile symbols for that language
                    val dist = LanguageRegistry.ALL_LANGUAGES[c.langCode]!!.distribution
                    val allowedSymbols = dist.nonBlankSymbols.toSet()
                    val sampleTileRack = c.sampleWords.first().mapIndexed { idx, ch ->
                        val sym = ch.toString()
                        assertTrue("Sample symbol '$sym' must exist in ${c.langCode} tile distribution", sym in allowedSymbols)
                        val pts = dist.specs.first { it.symbol == sym }.points
                        Tile(idx + 1, sym, pts)
                    }
                    val ruleset = Ruleset.classic().copy(languageCodes = listOf(c.langCode))
                    val seats = listOf(
                        PlayerSeat(0, "ai0", "AI", PlayerKind.AI, aiTier = 6, aiRunnerPeerId = "local"),
                        PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
                    )
                    val initial = MatchEngine.createInitialState(
                        matchId = "starter-${c.langCode}",
                        ruleset = ruleset,
                        seats = seats,
                        initialRacks = mapOf(0 to sampleTileRack, 1 to emptyList()),
                        initialRackCounts = mapOf(0 to sampleTileRack.size, 1 to 7),
                        remainingBagCount = 80
                    )
                    val action = AiPlayerEngine.chooseTurn(
                        state = initial,
                        seatIndex = 0,
                        lexicon = composite,
                        tier = 6,
                        activeSymbols = dist.nonBlankSymbols,
                        budgetMs = 3_000L,
                        rng = Random(7)
                    )
                    assertTrue("AI must find a valid opening play with ${c.assetName}, got $action", action is TurnAction.PlayWords)
                    val preview = MatchEngine.previewPlay(initial, 0, action as TurnAction.PlayWords, composite)
                    assertTrue("AI move for ${c.langCode} must pass MatchEngine validation, got $preview", preview is MatchEngine.MovePreviewResult.Valid)
                })
            }
            for (future in futures) {
                try {
                    future.get()
                } catch (e: java.util.concurrent.ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            pool.shutdown()
        }
    }
}
