package com.competitivewords.core

import com.competitivewords.core.ai.AiCommentaryEngine
import com.competitivewords.core.ai.CommentaryCategory
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class TileInspectionAndCommentaryTest {

    private fun testLexicon(words: List<String>): CompositeLexicon =
        CoreTestFixtures.lexicon(words, splitDigraphs = true, id = "en")

    @Test
    fun tileInspectorShowsAllPlayersAndExactScoreCalculationAcrossTurns() {
        val lex = testLexicon(listOf("QUARTZ", "QUARTZY", "ZA", "ZAP"))
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(
            Tile(0, "Q", 10), Tile(1, "U", 1), Tile(2, "A", 1), Tile(3, "R", 1),
            Tile(4, "T", 1), Tile(5, "Z", 10), Tile(6, "", 0, isBlank = true)
        )
        val rack1 = listOf(Tile(7, "A", 1), Tile(8, "P", 3))
        var state = MatchEngine.createInitialState(
            matchId = "inspect-test",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 7, 1 to 2),
            remainingBagCount = 30
        )

        // Turn 1: Alice plays QUARTZY horizontally at (5,7)..(11,7)
        // Center (7,7)=2W, (10,7)=2L (Z=10*2=20), (11,7)=Normal (Blank=0), base sum=34 * 2W = 68 + 50 full-rack = 118
        val play1 = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(5, 7), 0),
                TilePlacementInput(Coord(6, 7), 1),
                TilePlacementInput(Coord(7, 7), 2),
                TilePlacementInput(Coord(8, 7), 3),
                TilePlacementInput(Coord(9, 7), 4),
                TilePlacementInput(Coord(10, 7), 5),
                TilePlacementInput(Coord(11, 7), 6, assignedBlankSymbol = "Y")
            )
        )
        state = MatchEngine.applyPlayWords(state, 0, play1, lex, drawnReplacementTiles = emptyList())

        // Turn 2: Bob plays A(10,8) and P(10,9) vertically off Alice's Z(10,7) -> forms ZAP!
        // Note: on classic 15x15, (10,9) is a 3L square? Let's verify via board.bonusAt(Coord(10,9))!
        val play2 = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(10, 8), 7),
                TilePlacementInput(Coord(10, 9), 8)
            )
        )
        state = MatchEngine.applyPlayWords(state, 1, play2, lex, drawnReplacementTiles = emptyList())

        // Tap the shared Z tile at (10,7): should show Alice placed it on Turn 1 AND BOTH Alice's QUARTZY & Bob's ZAP!
        val inspection = TileInspector.inspectPlayedTile(state, Coord(10, 7))
        assertNotNull(inspection)
        inspection!!
        assertEquals("Z", inspection.symbol)
        assertEquals(10, inspection.points)
        assertEquals("Alice", inspection.placedByName)
        assertEquals(1, inspection.placedOnTurn)
        assertEquals(2, inspection.words.size)

        val w1 = inspection.words[0]
        assertEquals("QUARTZY", w1.word)
        assertEquals("Alice", w1.playerName)
        assertEquals(1, w1.turnNumber)
        assertEquals(34, w1.letterSum)
        assertEquals(2, w1.wordMultiplier)
        assertEquals(68, w1.totalWordScore)
        assertEquals(50, w1.turnFullRackBonus)
        assertEquals(118, w1.turnTotalScore)
        assertTrue(w1.formulaText().contains("Y(0, blank)"))
        assertTrue(w1.formulaText().contains("2W"))

        val w2 = inspection.words[1]
        assertEquals("ZAP", w2.word)
        assertEquals("Bob", w2.playerName)
        assertEquals(2, w2.turnNumber)
        assertEquals(0, w2.turnFullRackBonus)
        // Z(10,7) was NOT newly placed on turn 2
        val zPartInW2 = w2.letterParts.first { it.coord == Coord(10, 7) }
        assertFalse(zPartInW2.isNewlyPlaced)
        assertEquals(10, zPartInW2.effectivePoints)
        assertEquals(w2.letterSum * w2.wordMultiplier, w2.totalWordScore)

        // Tapping an empty square returns null
        assertNull(TileInspector.inspectPlayedTile(state, Coord(0, 0)))
    }

    @Test
    fun aiCommentaryDetectsPluralHookAndAvoidsRepeatingRecentMessages() {
        val lex = testLexicon(listOf("CAT", "CATS", "DOG", "DOGS"))
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-5", "Computer", PlayerKind.AI, aiTier = 5, aiRunnerPeerId = "p0")
        )
        val rack0 = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1))
        val initial = MatchEngine.createInitialState(
            matchId = "commentary-hook",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to emptyList()),
            initialRackCounts = mapOf(0 to 3, 1 to 7),
            remainingBagCount = 50
        )
        // Human plays CAT horizontally at (7,7)..(9,7), leaving (10,7) open for easy plural CATS!
        val play = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 7), 0),
                TilePlacementInput(Coord(8, 7), 1),
                TilePlacementInput(Coord(9, 7), 2)
            )
        )
        val after = MatchEngine.applyPlayWords(initial, 0, play, lex, drawnReplacementTiles = emptyList())
        val record = after.turnHistory.last()

        val seenIds = mutableListOf<String>()
        repeat(8) { idx ->
            val msg = AiCommentaryEngine.reactToHumanTurn(
                prevBoard = initial.board,
                afterBoard = after.board,
                scoresBefore = initial.scores,
                scoresAfter = after.scores,
                ruleset = ruleset,
                aiSeat = seats[1],
                turnRecord = record,
                lexicon = lex,
                recentTemplateIds = seenIds,
                rng = Random(100 + idx)
            )
            assertNotNull(msg)
            assertEquals(CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK, msg!!.category)
            assertFalse("Must not repeat recent template ID ${msg.templateId}", msg.templateId in seenIds)
            assertTrue("Message should reference CAT", msg.text.contains("CAT"))
            seenIds.add(msg.templateId)
        }
    }

    @Test
    fun aiCommentaryDetectsBlockedTripleWordOpenedTripleWordSwapAndPass() {
        val lex = testLexicon(listOf("AT", "TEA", "EAT"))
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-5", "Computer", PlayerKind.AI, aiTier = 5, aiRunnerPeerId = "p0")
        )
        // Original Competitive Words 15x15 has TRIPLE_WORD at (0,2) and (2,0)
        val baseBoard = MatchEngine.createBoard(ruleset)

        // 1. Human lands directly ON Triple Word (0,2)
        val afterClaimBoard = baseBoard.withPlacements(
            listOf(
                PlacedTile(Coord(0, 2), Tile(1, "A", 1), placedOnTurn = 3),
                PlacedTile(Coord(1, 2), Tile(2, "T", 1), placedOnTurn = 3)
            )
        )
        val claimRecord = TurnRecord(
            turnNumber = 3,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(0, 2), 1), TilePlacementInput(Coord(1, 2), 2))),
            formedWords = listOf(FormedWord("AT", Axis.HORIZONTAL, listOf(Coord(0, 2), Coord(1, 2)), 6)),
            scoreDelta = 6,
            timestampEpochMs = 0L
        )
        val blockMsg = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = baseBoard,
            afterBoard = afterClaimBoard,
            scoresBefore = mapOf(0 to 10, 1 to 10),
            scoresAfter = mapOf(0 to 16, 1 to 10),
            ruleset = ruleset,
            aiSeat = seats[1],
            turnRecord = claimRecord,
            lexicon = lex,
            rng = Random(7)
        )
        assertNotNull(blockMsg)
        assertEquals(CommentaryCategory.BLOCKED_TRIPLE_WORD, blockMsg!!.category)

        // 2. Human places adjacent to unused Triple Word (2,0) -> (2,1) opens 3W!
        val afterOpenBoard = baseBoard.withPlacements(
            listOf(
                PlacedTile(Coord(2, 1), Tile(3, "E", 1), placedOnTurn = 4),
                PlacedTile(Coord(2, 2), Tile(4, "A", 1), placedOnTurn = 4),
                PlacedTile(Coord(2, 3), Tile(5, "T", 1), placedOnTurn = 4)
            )
        )
        val openRecord = TurnRecord(
            turnNumber = 4,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(2, 1), 3),
                    TilePlacementInput(Coord(2, 2), 4),
                    TilePlacementInput(Coord(2, 3), 5)
                )
            ),
            formedWords = listOf(FormedWord("EAT", Axis.VERTICAL, listOf(Coord(2, 1), Coord(2, 2), Coord(2, 3)), 3)),
            scoreDelta = 3,
            timestampEpochMs = 0L
        )
        val openMsg = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = baseBoard,
            afterBoard = afterOpenBoard,
            scoresBefore = mapOf(0 to 10, 1 to 10),
            scoresAfter = mapOf(0 to 13, 1 to 10),
            ruleset = ruleset,
            aiSeat = seats[1],
            turnRecord = openRecord,
            lexicon = lex,
            rng = Random(9)
        )
        assertNotNull(openMsg)
        assertEquals(CommentaryCategory.OPENED_TRIPLE_WORD, openMsg!!.category)

        // 3. Swap reaction
        val swapRecord = TurnRecord(
            turnNumber = 5,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.TileSwap(listOf(10, 11)),
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 0L
        )
        val swapMsg = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = baseBoard,
            afterBoard = baseBoard,
            scoresBefore = mapOf(0 to 10, 1 to 10),
            scoresAfter = mapOf(0 to 10, 1 to 10),
            ruleset = ruleset,
            aiSeat = seats[1],
            turnRecord = swapRecord,
            lexicon = lex,
            rng = Random(11)
        )
        assertEquals(CommentaryCategory.HUMAN_SWAPPED, swapMsg?.category)

        // 4. Pass reaction
        val passRecord = TurnRecord(
            turnNumber = 6,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.Pass,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 0L
        )
        val passMsg = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = baseBoard,
            afterBoard = baseBoard,
            scoresBefore = mapOf(0 to 10, 1 to 10),
            scoresAfter = mapOf(0 to 10, 1 to 10),
            ruleset = ruleset,
            aiSeat = seats[1],
            turnRecord = passRecord,
            lexicon = lex,
            rng = Random(13)
        )
        assertEquals(CommentaryCategory.HUMAN_PASSED, passMsg?.category)

        // Verify substantial template pool size
        assertTrue("Expected >= 100 unique commentary templates", AiCommentaryEngine.totalTemplateCount() >= 100)
    }

    @Test
    fun aiCommentarySupportsAllSupportedLanguagesWithoutRackLeakage() {
        val supported = com.competitivewords.core.tiles.LanguageRegistry.UI_LANGUAGE_CODES
        assertEquals(14, supported.size)
        assertEquals(supported, AiCommentaryEngine.supportedLanguageCodes())

        val lex = testLexicon(listOf("CAT", "CATS", "DOG", "DOGS"))
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-5", "Computer", PlayerKind.AI, aiTier = 5, aiRunnerPeerId = "p0")
        )
        val baseBoard = MatchEngine.createBoard(ruleset)
        val afterBoard = baseBoard.withPlacements(
            listOf(
                PlacedTile(Coord(7, 7), Tile(0, "C", 3), placedOnTurn = 1),
                PlacedTile(Coord(8, 7), Tile(1, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(9, 7), Tile(2, "T", 1), placedOnTurn = 1)
            )
        )
        val playRecord = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(7, 7), 0),
                    TilePlacementInput(Coord(8, 7), 1),
                    TilePlacementInput(Coord(9, 7), 2)
                )
            ),
            formedWords = listOf(FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(7, 7), Coord(8, 7), Coord(9, 7)), 10)),
            scoreDelta = 10,
            timestampEpochMs = 0L
        )
        val passRecord = TurnRecord(
            turnNumber = 2,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.Pass,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 0L
        )
        val swapRecord = TurnRecord(
            turnNumber = 3,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.TileSwap(listOf(1, 2)),
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 0L
        )

        val seenNonEnglishTexts = mutableSetOf<String>()
        for (lang in supported) {
            assertTrue(
                "Language $lang should have at least 56 templates across all 14 categories",
                AiCommentaryEngine.templateCountForLanguage(lang) >= 56
            )
            val localeIds = (
                com.competitivewords.core.ai.AiCommentaryLocalizations.templatesFor(lang)
                    ?: com.competitivewords.core.ai.AiCommentaryEngine.englishTemplatesByCategory().takeIf { lang == "en" }
                )!!.values.flatten().map { it.id }.toSet()
            val seenIds = mutableListOf<String>()
            repeat(4) { i ->
                val msg = AiCommentaryEngine.reactToHumanTurn(
                    prevBoard = baseBoard,
                    afterBoard = afterBoard,
                    scoresBefore = mapOf(0 to 0, 1 to 0),
                    scoresAfter = mapOf(0 to 10, 1 to 0),
                    ruleset = ruleset,
                    aiSeat = seats[1],
                    turnRecord = playRecord,
                    lexicon = lex,
                    recentTemplateIds = seenIds,
                    rng = Random(42 + i),
                    languageCode = lang
                )
                assertNotNull("Expected commentary for $lang", msg)
                assertTrue("Expected non-blank text for $lang", msg!!.text.isNotBlank())
                assertFalse("Should not repeat template ${msg.templateId} in $lang", msg.templateId in seenIds)
                assertTrue("Play comment ${msg.templateId} must come from the $lang templates", msg.templateId in localeIds)
                seenIds.add(msg.templateId)
                if (lang != "en") seenNonEnglishTexts.add(msg.text)
            }
            val passMsg = AiCommentaryEngine.reactToHumanTurn(
                prevBoard = afterBoard,
                afterBoard = afterBoard,
                scoresBefore = mapOf(0 to 10, 1 to 0),
                scoresAfter = mapOf(0 to 10, 1 to 0),
                ruleset = ruleset,
                aiSeat = seats[1],
                turnRecord = passRecord,
                lexicon = lex,
                rng = Random(7),
                languageCode = lang
            )
            assertEquals(CommentaryCategory.HUMAN_PASSED, passMsg?.category)
            assertTrue(passMsg!!.text.isNotBlank())
            assertTrue("Pass comment ${passMsg.templateId} must come from the $lang templates", passMsg.templateId in localeIds)

            val swapMsg = AiCommentaryEngine.reactToHumanTurn(
                prevBoard = afterBoard,
                afterBoard = afterBoard,
                scoresBefore = mapOf(0 to 10, 1 to 0),
                scoresAfter = mapOf(0 to 10, 1 to 0),
                ruleset = ruleset,
                aiSeat = seats[1],
                turnRecord = swapRecord,
                lexicon = lex,
                rng = Random(8),
                languageCode = lang
            )
            assertEquals(CommentaryCategory.HUMAN_SWAPPED, swapMsg?.category)
            assertTrue(swapMsg!!.text.isNotBlank())
            assertTrue("Swap comment ${swapMsg.templateId} must come from the $lang templates", swapMsg.templateId in localeIds)
        }
        // Regional tags zh-HK / zh-MO resolve to Cantonese; zh-CN resolves to Mandarin
        val hkMsg = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = afterBoard,
            afterBoard = afterBoard,
            scoresBefore = mapOf(0 to 10, 1 to 0),
            scoresAfter = mapOf(0 to 10, 1 to 0),
            ruleset = ruleset,
            aiSeat = seats[1],
            turnRecord = passRecord,
            lexicon = lex,
            rng = Random(11),
            languageCode = "zh-HK"
        )
        assertTrue("zh-HK should use Cantonese template", hkMsg!!.templateId.startsWith("yue_"))

        val cnMsg = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = afterBoard,
            afterBoard = afterBoard,
            scoresBefore = mapOf(0 to 10, 1 to 0),
            scoresAfter = mapOf(0 to 10, 1 to 0),
            ruleset = ruleset,
            aiSeat = seats[1],
            turnRecord = passRecord,
            lexicon = lex,
            rng = Random(11),
            languageCode = "zh-CN"
        )
        assertTrue("zh-CN should use Mandarin template", cnMsg!!.templateId.startsWith("zh_"))

        // Unknown language code gracefully falls back to English
        val fallback = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = afterBoard,
            afterBoard = afterBoard,
            scoresBefore = mapOf(0 to 10, 1 to 0),
            scoresAfter = mapOf(0 to 10, 1 to 0),
            ruleset = ruleset,
            aiSeat = seats[1],
            turnRecord = passRecord,
            lexicon = lex,
            rng = Random(9),
            languageCode = "ja-JP"
        )
        assertNotNull(fallback)
        assertTrue(fallback!!.templateId.startsWith("pass_"))
        assertTrue(seenNonEnglishTexts.size >= 52)
    }

    @Test
    fun palindromeAndBidirectionalCommentaryAcrossAllLanguages() {
        val lex = testLexicon(listOf("RADAR", "STAR", "RATS"))
        val ruleset = Ruleset.classic().copy(
            allowReverseHorizontal = true,
            allowReverseVertical = true,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-6", "Computer", PlayerKind.AI, aiTier = 6, aiRunnerPeerId = "p0")
        )
        val baseBoard = MatchEngine.createBoard(ruleset)
        val palBoard = baseBoard.withPlacements(
            listOf(
                PlacedTile(Coord(6, 7), Tile(0, "R", 1), placedOnTurn = 1),
                PlacedTile(Coord(7, 7), Tile(1, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(8, 7), Tile(2, "D", 2), placedOnTurn = 1),
                PlacedTile(Coord(9, 7), Tile(3, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(10, 7), Tile(4, "R", 1), placedOnTurn = 1)
            )
        )
        val starBoard = baseBoard.withPlacements(
            listOf(
                PlacedTile(Coord(6, 7), Tile(0, "S", 1), placedOnTurn = 1),
                PlacedTile(Coord(7, 7), Tile(1, "T", 1), placedOnTurn = 1),
                PlacedTile(Coord(8, 7), Tile(2, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(9, 7), Tile(3, "R", 1), placedOnTurn = 1)
            )
        )
        val palTurn = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(6, 7), 0),
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 2),
                    TilePlacementInput(Coord(9, 7), 3),
                    TilePlacementInput(Coord(10, 7), 4)
                )
            ),
            formedWords = listOf(
                FormedWord(
                    word = "RADAR",
                    axis = Axis.HORIZONTAL,
                    coords = listOf(Coord(6, 7), Coord(7, 7), Coord(8, 7), Coord(9, 7), Coord(10, 7)),
                    score = 36,
                    bidirectionalBonus = BidirectionalWordBonus.PALINDROME_TRIPLE,
                    reverseWord = "RADAR"
                )
            ),
            scoreDelta = 36,
            timestampEpochMs = 1L
        )
        val bidirTurn = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(6, 7), 0),
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 2),
                    TilePlacementInput(Coord(9, 7), 3)
                )
            ),
            formedWords = listOf(
                FormedWord(
                    word = "STAR",
                    axis = Axis.HORIZONTAL,
                    coords = listOf(Coord(6, 7), Coord(7, 7), Coord(8, 7), Coord(9, 7)),
                    score = 16,
                    bidirectionalBonus = BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE,
                    reverseWord = "RATS"
                )
            ),
            scoreDelta = 16,
            timestampEpochMs = 2L
        )

        for (lang in com.competitivewords.core.tiles.LanguageRegistry.UI_LANGUAGE_CODES) {
            val palMsg = AiCommentaryEngine.reactToHumanTurn(
                prevBoard = baseBoard,
                afterBoard = palBoard,
                scoresBefore = mapOf(0 to 0, 1 to 0),
                scoresAfter = mapOf(0 to 36, 1 to 0),
                ruleset = ruleset,
                aiSeat = seats[1],
                turnRecord = palTurn,
                lexicon = lex,
                rng = Random(5),
                languageCode = lang
            )
            assertNotNull("Expected palindrome commentary for $lang", palMsg)
            assertEquals(CommentaryCategory.PALINDROME_TRIPLE, palMsg!!.category)
            assertTrue("Expected RADAR in palindrome commentary for $lang: ${palMsg.text}", palMsg.text.contains("RADAR"))

            val bidirMsg = AiCommentaryEngine.reactToHumanTurn(
                prevBoard = baseBoard,
                afterBoard = starBoard,
                scoresBefore = mapOf(0 to 0, 1 to 0),
                scoresAfter = mapOf(0 to 16, 1 to 0),
                ruleset = ruleset,
                aiSeat = seats[1],
                turnRecord = bidirTurn,
                lexicon = lex,
                rng = Random(7),
                languageCode = lang
            )
            assertNotNull("Expected bidirectional commentary for $lang", bidirMsg)
            assertEquals(CommentaryCategory.BIDIRECTIONAL_DOUBLE, bidirMsg!!.category)
            assertTrue("Expected STAR in bidirectional commentary for $lang: ${bidirMsg.text}", bidirMsg.text.contains("STAR"))
        }
    }

    @Test
    fun tileInspectionPreservesRawWordAndReversedDirection() {
        val ruleset = Ruleset.classic().copy(
            allowReverseHorizontal = true,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )
        val board = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(
                PlacedTile(Coord(9, 7), Tile(1, "S", 1), placedOnTurn = 1),
                PlacedTile(Coord(8, 7), Tile(2, "T", 1), placedOnTurn = 1),
                PlacedTile(Coord(7, 7), Tile(3, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(6, 7), Tile(4, "R", 1), placedOnTurn = 1)
            )
        )
        val fw = FormedWord(
            word = "STAR",
            axis = Axis.HORIZONTAL,
            coords = listOf(Coord(9, 7), Coord(8, 7), Coord(7, 7), Coord(6, 7)),
            score = 16,
            isReversed = true,
            bidirectionalBonus = BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE,
            reverseWord = "RATS"
        )
        val breakdown = TileInspector.buildWordBreakdown(
            board = board,
            turnNumber = 1,
            seatIndex = 0,
            playerName = "Alice",
            formedWord = fw,
            newlyPlacedCoords = fw.coords.toSet(),
            turnFullRackBonus = 0,
            turnTotalScore = 16
        )
        assertEquals("STAR/RATS ×2", breakdown.word)
        assertEquals("STAR", breakdown.rawWord)
        assertEquals("RATS", breakdown.reverseWord)
        assertTrue(breakdown.isReversed)
        assertEquals(BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE, breakdown.bidirectionalBonus)
    }
}
