package com.competitivewords.core

import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AiPlayerTest {

    private fun richEnglishLexicon(overrides: WordOverrideList = WordOverrideList("d", "D")): CompositeLexicon {
        val words = listOf(
            "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "OR", "OF", "TA", "ZA", "QI", "XI", "EX", "OX", "OI", "IO",
            "CAT", "CAR", "RAT", "TAR", "ART", "EAR", "ARE", "ERA", "ATE", "EAT", "TEA", "SAT", "SET", "NET", "TEN",
            "ZAX", "ZAP", "QAT", "QUA", "VAU",
            "CART", "RATE", "TEAR", "STAR", "RATS", "ARTS", "CAST", "EAST", "SEAT", "NEAT", "REST", "SENT", "RENT",
            "STARE", "CRATE", "TRACE", "CARES", "RATES", "TEARS", "REACT", "SCARE", "CARTS", "START", "SMART",
            "QUARTZ", "QUARTZY", "ZEBRA", "JAZZ", "FIZZ", "QUIZ", "CRATES", "TRACES", "STEARN", "MASTER", "STREAM",
            "REACTS", "SCARCE", "CREATES", "REACTED", "STARTER", "ZORBLE", "AZURITE"
        )
        val single = LexiconLoader.loadFromText("en", "en", "English", words.joinToString("\n"))
        return CompositeLexicon(listOf(single), splitDigraphs = true, initialOverrides = overrides)
    }

    @Test
    fun aiHonorsWordOverridesAndProducesLegalMovesAcrossAll12Levels() {
        val overrides = WordOverrideList(
            id = "ov",
            name = "Custom",
            addedWords = setOf("QATZ"),
            bannedWords = setOf("QUARTZ", "QUARTZY")
        )
        val lex = richEnglishLexicon(overrides)
        val ruleset = Ruleset.classic().copy(wordOverrides = overrides)
        val seats = listOf(
            PlayerSeat(0, "ai0", "Bot", PlayerKind.AI, aiTier = 12, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val rack = listOf(
            Tile(0, "Q", 10), Tile(1, "A", 1), Tile(2, "T", 1), Tile(3, "Z", 10),
            Tile(4, "R", 1), Tile(5, "U", 1), Tile(6, "E", 1)
        )
        val state = MatchEngine.createInitialState(
            "ai-ov", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 50
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

        var level1Score = 0
        var level12Score = 0
        for (tier in AiDifficulty.MIN_LEVEL..AiDifficulty.MAX_LEVEL) {
            val action = AiPlayerEngine.chooseTurn(state, 0, lex, tier, symbols, budgetMs = 1_500L, rng = Random(42))
            assertTrue("Level $tier should play a word, got $action", action is TurnAction.PlayWords)
            val preview = MatchEngine.previewPlay(state, 0, action as TurnAction.PlayWords, lex)
            assertTrue("Level $tier move must be legal, got $preview", preview is MatchEngine.MovePreviewResult.Valid)
            val valid = preview as MatchEngine.MovePreviewResult.Valid
            assertFalse("AI must never play banned words", valid.formedWords.any { it.word in overrides.bannedWords })
            if (tier == 1) level1Score = valid.totalScore
            if (tier == 12) level12Score = valid.totalScore
        }
        assertTrue("Level 12 ($level12Score) should outscore Level 1 ($level1Score)", level12Score >= level1Score)

        // The override supplies the only legal word for this rack, so the AI must search added words.
        val onlyAdded = WordOverrideList(id = "ov2", name = "Only added", addedWords = setOf("XYZZY"))
        val addedLex = richEnglishLexicon(onlyAdded)
        val addedRack = listOf(Tile(0, "X", 8), Tile(1, "Y", 4), Tile(2, "Z", 10), Tile(3, "Z", 10), Tile(4, "Y", 4))
        val addedState = MatchEngine.createInitialState(
            "ai-ov-added", Ruleset.classic().copy(wordOverrides = onlyAdded), seats,
            mapOf(0 to addedRack, 1 to emptyList()), mapOf(0 to 5, 1 to 7), 50
        )
        val addedAction = AiPlayerEngine.chooseTurn(addedState, 0, addedLex, 12, symbols, budgetMs = 1_500L, rng = Random(42))
        assertTrue("AI should play the added word, got $addedAction", addedAction is TurnAction.PlayWords)
        val addedPreview = MatchEngine.previewPlay(addedState, 0, addedAction as TurnAction.PlayWords, addedLex)
        assertEquals(listOf("XYZZY"), (addedPreview as MatchEngine.MovePreviewResult.Valid).formedWords.map { it.word })
    }

    @Test
    fun aiRunsFastWithinBudgetOn100x100TorusBoard() {
        val lex = richEnglishLexicon()
        val ruleset = Ruleset(
            id = "giant-torus",
            name = "100x100 Torus",
            boardWidth = 100,
            boardHeight = 100,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true)
        )
        val seats = listOf(
            PlayerSeat(0, "ai0", "Grandmaster", PlayerKind.AI, aiTier = 12, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val rack = listOf(
            Tile(0, "C", 3), Tile(1, "R", 1), Tile(2, "A", 1), Tile(3, "T", 1),
            Tile(4, "E", 1), Tile(5, "S", 1), Tile(6, "", 0, isBlank = true)
        )
        val state = MatchEngine.createInitialState(
            "ai-100", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 2000
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

        val startMs = System.currentTimeMillis()
        val action = AiPlayerEngine.chooseTurn(state, 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 1_500L)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("AI must stay within compute budget (took ${elapsedMs}ms)", elapsedMs < 2_200L)
        assertTrue("AI should find a valid play on 100x100 Torus", action is TurnAction.PlayWords)
        val preview = MatchEngine.previewPlay(state, 0, action as TurnAction.PlayWords, lex)
        assertTrue("AI 100x100 play must be legal, got $preview", preview is MatchEngine.MovePreviewResult.Valid)
    }

    @Test
    fun aiProactivelySwapsAwfulRackWhenBagAllowsButPlaysWhenBagEmptyOrPlayIsStrong() {
        val lex = richEnglishLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "ai0", "Expert", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols
        val awfulRack = listOf(
            Tile(0, "U", 1), Tile(1, "U", 1), Tile(2, "U", 1),
            Tile(3, "I", 1), Tile(4, "I", 1), Tile(5, "O", 1), Tile(6, "V", 4)
        )

        // With plenty of tiles in the bag, Level 9 should proactively swap instead of scoring 4 pts with terrible leave
        val fullBagState = MatchEngine.createInitialState(
            "swap-full", ruleset, seats, mapOf(0 to awfulRack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 60
        )
        val swapDecision = AiPlayerEngine.decide(fullBagState, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(7))
        assertEquals("Expected proactive strategic swap on UUUIIOV", AiPlayerEngine.DecisionKind.STRATEGIC_SWAP, swapDecision.kind)
        assertTrue(swapDecision.action is TurnAction.TileSwap)
        assertTrue("Should swap at least 5 tiles from UUUIIOV", (swapDecision.action as TurnAction.TileSwap).tileIds.size >= 5)

        // When the bag is empty (cannot swap), it must play OI/IO legally instead of failing
        val emptyBagState = fullBagState.copy(remainingBagCount = 0)
        val playDecision = AiPlayerEngine.decide(emptyBagState, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(7))
        assertEquals(AiPlayerEngine.DecisionKind.PLAY, playDecision.kind)
        assertTrue(playDecision.action is TurnAction.PlayWords)

        // With a strong 7-tile rack, even Level 12 (with look-ahead!) must NEVER erroneously swap
        val strongRack = listOf(
            Tile(0, "C", 3), Tile(1, "R", 1), Tile(2, "E", 1), Tile(3, "A", 1),
            Tile(4, "T", 1), Tile(5, "E", 1), Tile(6, "S", 1)
        )
        val strongState = MatchEngine.createInitialState(
            "strong-gm", ruleset, seats, mapOf(0 to strongRack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 86
        )
        val gmDecision = AiPlayerEngine.decide(strongState, 0, lex, tier = 12, activeSymbols = symbols, rng = Random(7))
        assertEquals("Grandmaster must play CREATES full-rack bonus instead of swapping", AiPlayerEngine.DecisionKind.PLAY, gmDecision.kind)
        assertEquals(7, gmDecision.chosen!!.tilesUsed)
    }

    @Test
    fun aiFindsRareBlankLettersLikeQForQuartz() {
        val lex = richEnglishLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "ai0", "Expert", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        // Rack has U, A, R, T, Z, Blank (no Q!) with empty bag (no reason to hoard Blank):
        // full-alphabet blank search must find QUARTZ (? = Q), which previously failed when Q was truncated from blank choices!
        val rack = listOf(
            Tile(0, "U", 1), Tile(1, "A", 1), Tile(2, "R", 1),
            Tile(3, "T", 1), Tile(4, "Z", 10), Tile(5, "", 0, isBlank = true)
        )
        val state = MatchEngine.createInitialState(
            "blank-q", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 6, 1 to 7), 0
        )
        val decision = AiPlayerEngine.decide(
            state, 0, lex, tier = 9,
            activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols,
            rng = Random(11)
        )
        assertEquals(AiPlayerEngine.DecisionKind.PLAY, decision.kind)
        assertTrue("Expected QUARTZ using Blank as Q, got ${decision.chosen?.words}", "QUARTZ" in decision.chosen!!.words)
    }

    @Test
    fun aiConservesBlankWhenNonBlankPlayScoresNearlyAsMuch() {
        val lex = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "English", "RATE\nCRATE\nRATES")),
            splitDigraphs = true
        )
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "ai0", "Expert", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        // Rack: R(1), A(1), T(1), E(1), Blank(0).
        // Playing RATE on center 2W = 8 pts while keeping Blank (+24 leave!).
        // Playing CRATE/RATES using Blank scores only 8–10 pts and burns the Blank!
        val rack = listOf(
            Tile(0, "R", 1), Tile(1, "A", 1), Tile(2, "T", 1), Tile(3, "E", 1),
            Tile(4, "", 0, isBlank = true)
        )
        val state = MatchEngine.createInitialState(
            "save-blank", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 5, 1 to 7), 60
        )
        val decision = AiPlayerEngine.decide(
            state, 0, lex, tier = 9,
            activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols,
            rng = Random(3)
        )
        assertEquals(AiPlayerEngine.DecisionKind.PLAY, decision.kind)
        assertFalse("Level 9 should conserve the Blank instead of wasting it for ~0-2 extra pts", decision.chosen!!.usesBlank)
    }

    @Test
    fun aiEndgameEmptiesRackAndClosesOutWonGameWithPass() {
        val lex = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "English", "QI\nIT\nAT\nTAR\nART\nRAT")),
            splitDigraphs = true
        )
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "ai0", "Expert", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

        // 1) Empty bag: board has T-A-R at (7,7)..(9,7); rack has Q(10), I(1).
        // Playing Q(6,6)+I(7,6) forms QI + IT and empties the rack (going out!), beating 1-tile I(7,6).
        val seededBoard = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(
                PlacedTile(Coord(7, 7), Tile(100, "T", 1), 1),
                PlacedTile(Coord(8, 7), Tile(101, "A", 1), 1),
                PlacedTile(Coord(9, 7), Tile(102, "R", 1), 1)
            )
        )
        val endgameRack = listOf(Tile(1, "Q", 10), Tile(2, "I", 1))
        val endgameState = MatchState(
            matchId = "endgame-out",
            ruleset = ruleset,
            board = seededBoard,
            seats = seats,
            scores = mapOf(0 to 250, 1 to 240),
            racks = mapOf(0 to endgameRack, 1 to emptyList()),
            rackCounts = mapOf(0 to 2, 1 to 5),
            remainingBagCount = 0,
            activeSeatIndex = 0,
            turnNumber = 20,
            consecutiveScorelessTurns = 0
        )
        val outDecision = AiPlayerEngine.decide(endgameState, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(5))
        assertEquals(AiPlayerEngine.DecisionKind.PLAY, outDecision.kind)
        assertEquals("Should empty remaining 2 tiles to go out", 2, outDecision.chosen!!.tilesUsed)

        // 2) Close-out pass: 3 consecutive scoreless turns already occurred (threshold = 2*2 = 4),
        // AI leads 320 to 260 -> passing ends the game with a guaranteed win!
        val closeOutState = endgameState.copy(
            scores = mapOf(0 to 320, 1 to 260),
            consecutiveScorelessTurns = 3
        )
        val passDecision = AiPlayerEngine.decide(closeOutState, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(5))
        assertEquals(AiPlayerEngine.DecisionKind.CLOSE_OUT_PASS, passDecision.kind)
        assertTrue(passDecision.action is TurnAction.Pass)

        // 3) Same scoreless count, but AI is TRAILING 220 to 260 -> must NOT pass!
        val trailingState = closeOutState.copy(scores = mapOf(0 to 220, 1 to 260))
        val fightDecision = AiPlayerEngine.decide(trailingState, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(5))
        assertEquals(AiPlayerEngine.DecisionKind.PLAY, fightDecision.kind)
    }

    @Test
    fun aiFamiliarityRanksKeepBeginnerOnEverydayWordsWhileExpertUsesObscureWords() {
        val rankedLexText = """
            CAT 4010
            ZAX 170256
        """.trimIndent()
        val lex = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "English", rankedLexText)),
            splitDigraphs = true
        )
        assertTrue("Ranked lexicon must report hasFamiliarityRanks = true", lex.hasFamiliarityRanks)
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "ai0", "AI", PlayerKind.AI, aiTier = 1, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val rack = listOf(
            Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1),
            Tile(3, "Z", 10), Tile(4, "X", 8)
        )
        val state = MatchEngine.createInitialState(
            "fam", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 5, 1 to 7), 60
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

        val beginner = AiPlayerEngine.decide(state, 0, lex, tier = 1, activeSymbols = symbols, rng = Random(1))
        val expert = AiPlayerEngine.decide(state, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(1))
        assertTrue("Beginner should play everyday word CAT, got ${beginner.chosen?.words}", "CAT" in beginner.chosen!!.words)
        assertTrue("Expert should play high-scoring ZAX, got ${expert.chosen?.words}", "ZAX" in expert.chosen!!.words)
    }

    @Test
    fun aiFindsHighScoringVerticalPlayAcrossMultipleAnchors() {
        val lex = richEnglishLexicon(WordOverrideList("no-za", "No ZA", bannedWords = setOf("ZA")))
        val ruleset = Ruleset.classic()
        // Connected board: STAR across row 7, RATES down col 10, STAR across row 11 ending at R(13,11).
        // Playing ZEBRA vertically on (14,10)..(14,14) forms STARE across row 11 and lands on the (14,14)
        // corner Triple Word for 57 pts, proving later anchors & vertical plays are never starved!
        val board = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(
                PlacedTile(Coord(7, 7), Tile(100, "S", 1), 1),
                PlacedTile(Coord(8, 7), Tile(101, "T", 1), 1),
                PlacedTile(Coord(9, 7), Tile(102, "A", 1), 1),
                PlacedTile(Coord(10, 7), Tile(103, "R", 1), 1),
                PlacedTile(Coord(10, 8), Tile(104, "A", 1), 2),
                PlacedTile(Coord(10, 9), Tile(105, "T", 1), 2),
                PlacedTile(Coord(10, 10), Tile(106, "E", 1), 2),
                PlacedTile(Coord(10, 11), Tile(107, "S", 1), 2),
                PlacedTile(Coord(11, 11), Tile(108, "T", 1), 3),
                PlacedTile(Coord(12, 11), Tile(109, "A", 1), 3),
                PlacedTile(Coord(13, 11), Tile(110, "R", 1), 3)
            )
        )
        val seats = listOf(
            PlayerSeat(0, "ai0", "Expert", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val rack = listOf(
            Tile(1, "Z", 10), Tile(2, "E", 1), Tile(3, "B", 3), Tile(4, "R", 1),
            Tile(5, "A", 1), Tile(6, "T", 1), Tile(7, "S", 1)
        )
        val state = MatchState(
            matchId = "vert-tw",
            ruleset = ruleset,
            board = board,
            seats = seats,
            scores = mapOf(0 to 40, 1 to 40),
            racks = mapOf(0 to rack, 1 to emptyList()),
            rackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = 70,
            activeSeatIndex = 0,
            turnNumber = 4,
            consecutiveScorelessTurns = 0
        )
        val decision = AiPlayerEngine.decide(
            state, 0, lex, tier = 9,
            activeSymbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols,
            rng = Random(9)
        )
        assertEquals(AiPlayerEngine.DecisionKind.PLAY, decision.kind)
        val chosen = decision.chosen!!
        val coveredTw = (decision.action as TurnAction.PlayWords).placements.any { it.coord == Coord(14, 14) }
        assertTrue(
            "Expert should discover ZEBRA vertically onto the (14,14) Triple Word (>= 50 pts), got ${chosen.words} for ${chosen.rawScore}",
            coveredTw && chosen.rawScore >= 50
        )
    }

    @Test
    fun aiPlaystylesProduceDistinctPreferencesAndValidLeaveEvaluation() {
        // Verify Wordsmith favors a longer rare word over a slightly higher-equity short word
        val lexText = """
            ZAP 4010
            STARTER 104334
        """.trimIndent()
        val lex = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "English", lexText)),
            splitDigraphs = true
        )
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "ai0", "Wordsmith", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local", aiStyle = AiStyle.WORDSMITH),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols
        // Verify RackLeaveEvaluator ranks Blank + S + balanced rack well above Q + duplicates
        val greatLeave = listOf(Tile(0, "", 0, isBlank = true), Tile(1, "S", 1), Tile(2, "E", 1), Tile(3, "R", 1))
        val badLeave = listOf(Tile(0, "Q", 10), Tile(1, "V", 4), Tile(2, "U", 1), Tile(3, "U", 1))
        assertTrue(
            "Great leave must vastly outrank bad leave",
            RackLeaveEvaluator.evaluate(greatLeave, true) > RackLeaveEvaluator.evaluate(badLeave, true) + 40.0
        )

        // Ensure all 4 AiStyle values run cleanly across the difficulty ladder
        val rack = listOf(
            Tile(0, "S", 1), Tile(1, "T", 1), Tile(2, "A", 1), Tile(3, "R", 1),
            Tile(4, "T", 1), Tile(5, "E", 1), Tile(6, "R", 1)
        )
        val state = MatchEngine.createInitialState(
            "styles", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 80
        )
        for (style in AiStyle.entries) {
            val d = AiPlayerEngine.decide(state, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(42), style = style)
            assertEquals("Style $style should play STARTER", AiPlayerEngine.DecisionKind.PLAY, d.kind)
        }

        // Paired case: MU keeps a strong STREA leave, STREAM scores more but strands the U.
        // Balanced follows the leave and plays MU; Wordsmith's length preference picks STREAM.
        val pairLex = CoreTestFixtures.lexicon("MU", "STREAM")
        val pairRack = listOf(
            Tile(0, "S", 1), Tile(1, "T", 1), Tile(2, "A", 1), Tile(3, "R", 1),
            Tile(4, "E", 1), Tile(5, "M", 1), Tile(6, "U", 1)
        )
        val pairState = MatchEngine.createInitialState(
            "styles-pair", ruleset, seats, mapOf(0 to pairRack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 80
        )
        fun wordsFor(style: AiStyle): List<String> {
            val d = AiPlayerEngine.decide(pairState, 0, pairLex, tier = 9, activeSymbols = symbols, rng = Random(42), style = style)
            val play = d.action as TurnAction.PlayWords
            val valid = MatchEngine.previewPlay(pairState, 0, play, pairLex) as MatchEngine.MovePreviewResult.Valid
            return valid.formedWords.map { it.word }
        }
        assertEquals(listOf("MU"), wordsFor(AiStyle.BALANCED))
        assertEquals(listOf("STREAM"), wordsFor(AiStyle.WORDSMITH))
    }

    @Test
    fun matchCoachFindsBestMissedPlayOpportunity() {
        val lex = richEnglishLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Human", PlayerKind.HUMAN),
            PlayerSeat(1, "ai1", "Bot", PlayerKind.AI, aiTier = 7, aiRunnerPeerId = "local")
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

        // Human had C, R, E, A, T, E, S on an empty board (can play CREATES for a 7-tile bingo!)
        // Suppose they only played AT for 4 points on turn 1.
        val richRack = listOf(
            Tile(0, "C", 3), Tile(1, "R", 1), Tile(2, "E", 1), Tile(3, "A", 1),
            Tile(4, "T", 1), Tile(5, "E", 1), Tile(6, "S", 1)
        )
        val stateBefore = MatchEngine.createInitialState(
            "coach-test", ruleset, seats, mapOf(0 to richRack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 86
        )
        val snapshot = MatchCoach.HumanTurnSnapshot(
            turnNumber = 1,
            stateBeforeTurn = stateBefore,
            humanSeatIndex = 0,
            actualScore = 4,
            actualWords = listOf("AT")
        )

        val missed = MatchCoach.findBestMissedPlay(
            snapshots = listOf(snapshot),
            lexicon = lex,
            activeSymbols = symbols,
            minGain = 8,
            perTurnBudgetMs = 600L
        )
        assertNotNull("MatchCoach should identify the missed CREATES play", missed)
        assertEquals(1, missed!!.turnNumber)
        assertTrue("Expected missed play gain >= 50 pts (bingo), got ${missed.pointsMissed}", missed.pointsMissed >= 50)
        assertTrue("Expected CREATES in bestWords, got ${missed.bestWords}", "CREATES" in missed.bestWords)

        // If the human already scored equal to or above the best play, MatchCoach returns null
        val optimalSnapshot = snapshot.copy(actualScore = missed.bestScore, actualWords = missed.bestWords)
        val noneMissed = MatchCoach.findBestMissedPlay(
            snapshots = listOf(optimalSnapshot),
            lexicon = lex,
            activeSymbols = symbols,
            minGain = 8,
            perTurnBudgetMs = 600L
        )
        assertNull("MatchCoach must return null when no play exceeds minGain", noneMissed)
    }

    @Test
    fun matchCoachValuesTheActualMoveOnTheSuggestionsScale() = CoreTestFixtures.withUnboundedAiSearch {
        val lex = richEnglishLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Human", PlayerKind.HUMAN),
            PlayerSeat(1, "ai1", "Bot", PlayerKind.AI, aiTier = 7, aiRunnerPeerId = "local")
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols
        // A blank and a good leave in the rack give the leave modes a large leave equity.
        val rack = listOf(
            Tile(0, "A", 1), Tile(1, "T", 1), Tile(2, "?", 0, isBlank = true),
            Tile(3, "S", 1), Tile(4, "E", 1), Tile(5, "Q", 10), Tile(6, "V", 4)
        )
        val stateBefore = MatchEngine.createInitialState(
            "coach-scale", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 86
        )
        for (mode in listOf(
            RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE,
            RackLeaveEvaluator.CoachMode.BINGO_HUNTER,
            RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL
        )) {
            // The coach's own suggestion for this turn (same tier, seed and mode as MatchCoach).
            val decision = AiPlayerEngine.decide(
                state = stateBefore, seatIndex = 0, lexicon = lex, tier = 11, activeSymbols = symbols,
                budgetMs = 600L, rng = Random(1L * 31L + 7L), coachMode = mode
            )
            val suggested = decision.action as TurnAction.PlayWords
            val chosen = decision.chosen!!
            // The player made exactly that move: nothing was missed.
            val sameMove = MatchCoach.HumanTurnSnapshot(
                turnNumber = 1,
                stateBeforeTurn = stateBefore,
                humanSeatIndex = 0,
                actualScore = chosen.rawScore,
                actualWords = chosen.words,
                actualAction = suggested
            )
            assertTrue(
                "$mode flagged the move the player already made",
                MatchCoach.findTopMissedPlays(listOf(sameMove), lex, symbols, minGain = 1, perTurnBudgetMs = 600L, coachMode = mode).isEmpty()
            )
            // Two different moves with the same score: one keeps the blank and a good leave, the
            // other throws them back. The leave term must make the second one the bigger miss.
            fun gainFor(action: TurnAction): Int = MatchCoach.findTopMissedPlays(
                listOf(sameMove.copy(actualScore = 0, actualWords = emptyList(), actualAction = action)),
                lex, symbols, minGain = Int.MIN_VALUE, perTurnBudgetMs = 600L, coachMode = mode
            ).single().coachGain
            val keptGoodLeave = gainFor(TurnAction.TileSwap(listOf(5, 6)))
            val threwAwayBlank = gainFor(TurnAction.TileSwap(listOf(2, 3, 4)))
            assertTrue(
                "$mode ignored the leave of the move the player made ($keptGoodLeave vs $threwAwayBlank)",
                threwAwayBlank > keptGoodLeave
            )
        }
    }

    @Test
    fun aiFindsReverseLeftAndUpPlaysWhenEnabled() {
        val lex = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "English", "AT\nTAZ")),
            splitDigraphs = true
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Human", PlayerKind.HUMAN),
            PlayerSeat(1, "ai1", "Expert", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local")
        )
        val baseRuleset = Ruleset(
            id = "rev-ai",
            name = "Reverse Mini",
            boardWidth = 5,
            boardHeight = 5
        )
        val humanRack = listOf(Tile(0, "A", 1), Tile(1, "T", 1), Tile(9, "X", 8))
        val aiRack = listOf(Tile(2, "Z", 10))
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

        // 1. Vertical AT at (2,2)-(2,3): placing Z at (2,1) forms "TAZ" strictly going UP (forward is "ZAT")
        val upBase = MatchEngine.createInitialState(
            "ai-rev-up", baseRuleset.copy(allowReverseVertical = true), seats,
            mapOf(0 to humanRack, 1 to aiRack), mapOf(0 to 3, 1 to 1), remainingBagCount = 0
        )
        val afterVertAt = MatchEngine.applyPlayWords(
            upBase, 0,
            TurnAction.PlayWords(listOf(TilePlacementInput(Coord(2, 2), 0), TilePlacementInput(Coord(2, 3), 1))),
            lex, drawnReplacementTiles = emptyList()
        )
        assertEquals(MatchStatus.IN_PROGRESS, afterVertAt.status)
        val upAction = AiPlayerEngine.chooseTurn(afterVertAt, 1, lex, tier = 9, activeSymbols = symbols, rng = Random(3))
        assertTrue("AI should find reverse-vertical UP play TAZ, got $upAction", upAction is TurnAction.PlayWords)
        val upPreview = MatchEngine.previewPlay(afterVertAt, 1, upAction as TurnAction.PlayWords, lex)
        assertTrue("AI UP play must be valid, got $upPreview", upPreview is MatchEngine.MovePreviewResult.Valid)
        assertEquals(listOf("TAZ"), (upPreview as MatchEngine.MovePreviewResult.Valid).formedWords.map { it.word })
        assertEquals(listOf(Coord(2, 1)), upAction.placements.map { it.coord })

        // With allowReverseVertical=false, no legal play exists -> AI must pass
        val noUpState = afterVertAt.copy(ruleset = baseRuleset.copy(allowReverseVertical = false))
        val noUpAction = AiPlayerEngine.chooseTurn(noUpState, 1, lex, tier = 9, activeSymbols = symbols, rng = Random(3))
        assertTrue("Without allowReverseVertical, AI should pass, got $noUpAction", noUpAction is TurnAction.Pass)

        // 2. Horizontal AT at (2,2)-(3,2): placing Z at (1,2) forms "TAZ" strictly going LEFT (forward is "ZAT")
        val leftBase = MatchEngine.createInitialState(
            "ai-rev-left", baseRuleset.copy(allowReverseHorizontal = true), seats,
            mapOf(0 to humanRack, 1 to aiRack), mapOf(0 to 3, 1 to 1), remainingBagCount = 0
        )
        val afterHorizAt = MatchEngine.applyPlayWords(
            leftBase, 0,
            TurnAction.PlayWords(listOf(TilePlacementInput(Coord(2, 2), 0), TilePlacementInput(Coord(3, 2), 1))),
            lex, drawnReplacementTiles = emptyList()
        )
        val leftAction = AiPlayerEngine.chooseTurn(afterHorizAt, 1, lex, tier = 9, activeSymbols = symbols, rng = Random(3))
        assertTrue("AI should find reverse-horizontal LEFT play TAZ, got $leftAction", leftAction is TurnAction.PlayWords)
        val leftPreview = MatchEngine.previewPlay(afterHorizAt, 1, leftAction as TurnAction.PlayWords, lex)
        assertTrue("AI LEFT play must be valid, got $leftPreview", leftPreview is MatchEngine.MovePreviewResult.Valid)
        assertEquals(listOf("TAZ"), (leftPreview as MatchEngine.MovePreviewResult.Valid).formedWords.map { it.word })
        assertEquals(listOf(Coord(1, 2)), leftAction.placements.map { it.coord })
    }

    @Test
    fun aiPrefersTriplePalindromeOnTwoWayAxis() {
        val lex = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "English", "RADAR\nCAT")),
            splitDigraphs = true
        )
        val ruleset = Ruleset.classic().copy(
            allowReverseHorizontal = true,
            allowReverseVertical = false,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )
        val seats = listOf(
            PlayerSeat(0, "ai0", "AI", PlayerKind.AI, aiTier = 9, aiRunnerPeerId = "local"),
            PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
        )
        val rack = listOf(
            Tile(0, "R", 1), Tile(1, "A", 1), Tile(2, "D", 2), Tile(3, "A", 1), Tile(4, "R", 1),
            Tile(5, "C", 3), Tile(6, "T", 1)
        )
        val state = MatchEngine.createInitialState(
            "ai-palin", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 40
        )
        val symbols = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols
        val decision = AiPlayerEngine.decide(state, 0, lex, tier = 9, activeSymbols = symbols, rng = Random(7))
        assertEquals(AiPlayerEngine.DecisionKind.PLAY, decision.kind)
        val chosen = decision.chosen!!
        assertEquals(listOf("RADAR"), chosen.words)
        assertEquals(Axis.HORIZONTAL, chosen.formedWords.single().axis)
        assertEquals(BidirectionalWordBonus.PALINDROME_TRIPLE, chosen.formedWords.single().bidirectionalBonus)
        assertTrue("Expected triple palindrome score >= 36, got ${chosen.rawScore}", chosen.rawScore >= 36)
    }
}

