package com.competitivewords.core

import com.competitivewords.core.ai.AiCommentaryEngine
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.BoardDefense
import com.competitivewords.core.ai.CommentaryCategory
import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/**
 * Verifies strict AI information parity across EVERY game type:
 * - Zero hidden-information leaks (opponent racks, bag draw order, unrevealed Mystery Bonus Squares).
 * - Accurate utilization of public game-mode information (telegraphed Shifty shifts/rings, Item Mode
 *   effects/drops/bans/cages/stealer/peek/reveal-bag/island-anchor, Growing Board bonuses/boundaries/
 *   dynamic bag/cooperative mode, Free-for-All real-time & growing boards, and Duplicate Mode).
 */
class AiInformationParityTest {

    private fun testLexicon(): CompositeLexicon {
        val words = listOf(
            "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "OR", "OF", "TA", "ZA", "QI", "XI", "EX", "OX", "OI", "IO", "AX",
            "CAT", "CAR", "RAT", "TAR", "ART", "EAR", "ARE", "ERA", "ATE", "EAT", "TEA", "SAT", "SET", "NET", "TEN",
            "ZAX", "ZAP", "QAT", "QUA", "WAX", "VOW", "FAX", "TAX", "MAX", "BOX", "FOX", "DOG", "DOT", "TOP", "POT",
            "CART", "RATE", "TEAR", "STAR", "RATS", "ARTS", "CAST", "EAST", "SEAT", "NEAT", "REST", "SENT", "RENT",
            "CATS", "CARS", "TARS", "EARS", "TEAS", "DOGS", "TOPS", "POTS",
            "STARE", "CRATE", "TRACE", "CARES", "RATES", "TEARS", "REACT", "SCARE", "CARTS", "START", "SMART",
            "QUARTZ", "ZEBRA", "JAZZ", "FIZZ", "QUIZ", "CRATES", "TRACES", "MASTER", "STREAM", "CREATES", "STARTER"
        )
        val single = LexiconLoader.loadFromText("en", "en", "English", words.joinToString("\n"))
        return CompositeLexicon(listOf(single), splitDigraphs = true)
    }

    private val symbols: List<String> = LanguageRegistry.ENGLISH.distribution.nonBlankSymbols

    // -------------------------------------------------------------------------
    // 1. Standard Mode: Zero Opponent-Rack Leakage
    // -------------------------------------------------------------------------

    @Test
    fun standardMode_mutatingHiddenOpponentRackNeverChangesAiMove() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "human", "Human", PlayerKind.HUMAN),
            PlayerSeat(1, "bot", "Bot", PlayerKind.AI, aiTier = 11)
        )
        val aiRack = listOf(
            Tile(10, "C", 3), Tile(11, "A", 1), Tile(12, "R", 1),
            Tile(13, "T", 1), Tile(14, "S", 1), Tile(15, "E", 1), Tile(16, "Z", 10)
        )
        val oppRackA = listOf(
            Tile(20, "Q", 10), Tile(21, "Z", 10), Tile(22, "X", 8),
            Tile(23, "J", 8), Tile(24, "K", 5), Tile(25, "V", 4), Tile(26, "W", 4)
        )
        val oppRackB = listOf(
            Tile(30, "A", 1), Tile(31, "E", 1), Tile(32, "I", 1),
            Tile(33, "O", 1), Tile(34, "S", 1), Tile(35, "T", 1), Tile(36, "R", 1)
        )
        val board = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(
                PlacedTile(Coord(7, 7), Tile(1, "A", 1), 1),
                PlacedTile(Coord(8, 7), Tile(2, "T", 1), 1)
            )
        )
        val base = MatchState(
            matchId = "std-parity",
            ruleset = ruleset,
            board = board,
            seats = seats,
            scores = mapOf(0 to 10, 1 to 10),
            racks = mapOf(0 to oppRackA, 1 to aiRack),
            rackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = 60,
            activeSeatIndex = 1,
            turnNumber = 2,
            consecutiveScorelessTurns = 0
        )
        val mutatedOpp = base.copy(racks = mapOf(0 to oppRackB, 1 to aiRack))

        for (tier in listOf(1, 6, 12)) {
            val d1 = AiPlayerEngine.decide(base, 1, lex, tier, symbols, budgetMs = 1_500L, rng = Random(99))
            val d2 = AiPlayerEngine.decide(mutatedOpp, 1, lex, tier, symbols, budgetMs = 1_500L, rng = Random(99))
            assertEquals("Tier $tier leaked opponent rack!", d1.action, d2.action)
            assertEquals("Tier $tier decision kind differed!", d1.kind, d2.kind)
        }
    }

    // -------------------------------------------------------------------------
    // 2. Mystery Bonus Squares: Zero Hidden-Bonus Leakage (AI & Commentary)
    // -------------------------------------------------------------------------

    @Test
    fun mysteryBonusSquares_aiDecisionIsInvariantToHiddenBonusTypes() {
        val lex = testLexicon()
        val mysteryRules = Ruleset.classic().copy(
            boardWidth = 9,
            boardHeight = 9,
            mysteryBonusSquares = true
        )
        val seats = listOf(
            PlayerSeat(0, "bot", "Bot", PlayerKind.AI, aiTier = 12),
            PlayerSeat(1, "human", "Human", PlayerKind.HUMAN)
        )
        val aiRack = listOf(
            Tile(10, "Z", 10), Tile(11, "A", 1), Tile(12, "X", 8),
            Tile(13, "T", 1), Tile(14, "E", 1), Tile(15, "R", 1), Tile(16, "S", 1)
        )
        val seedTile = listOf(PlacedTile(Coord(4, 4), Tile(1, "A", 1), 1))

        // Board A hides a huge TRIPLE_WORD to the right of center; Board B hides it to the left instead.
        val boardA = Board(
            width = 9,
            height = 9,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(9, 9),
            bonusSquares = mapOf(
                Coord(5, 4) to BonusSquareType.TRIPLE_WORD,
                Coord(6, 4) to BonusSquareType.TRIPLE_LETTER,
                Coord(3, 4) to BonusSquareType.DOUBLE_LETTER,
                Coord(4, 3) to BonusSquareType.DOUBLE_WORD
            )
        ).withPlacements(seedTile)
        val boardB = Board(
            width = 9,
            height = 9,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(9, 9),
            bonusSquares = mapOf(
                Coord(5, 4) to BonusSquareType.DOUBLE_LETTER,
                Coord(6, 4) to BonusSquareType.NONE,
                Coord(3, 4) to BonusSquareType.TRIPLE_WORD,
                Coord(4, 5) to BonusSquareType.TRIPLE_WORD
            )
        ).withPlacements(seedTile)

        val stateA = MatchState(
            matchId = "mb-a",
            ruleset = mysteryRules,
            board = boardA,
            seats = seats,
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(0 to aiRack, 1 to emptyList()),
            rackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = 60,
            activeSeatIndex = 0,
            turnNumber = 2,
            consecutiveScorelessTurns = 0
        )
        val stateB = stateA.copy(matchId = "mb-b", board = boardB)

        val decA = AiPlayerEngine.decide(stateA, 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 1_500L, rng = Random(123))
        val decB = AiPlayerEngine.decide(stateB, 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 1_500L, rng = Random(123))
        assertEquals("AI must NOT change moves based on unrevealed Mystery Bonus Square types!", decA.action, decB.action)

        // Control check: with mysteryBonusSquares = false, AI SHOULD exploit the visible TRIPLE_WORD differently!
        val visibleRules = mysteryRules.copy(mysteryBonusSquares = false)
        val visA = AiPlayerEngine.decide(stateA.copy(ruleset = visibleRules), 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 1_500L, rng = Random(123))
        val visB = AiPlayerEngine.decide(stateB.copy(ruleset = visibleRules), 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 1_500L, rng = Random(123))
        assertNotEquals("With visible bonuses, AI should adapt to where TRIPLE_WORD is placed", visA.action, visB.action)
    }

    @Test
    fun mysteryBonusSquares_commentaryNeverSpoilsUnrevealedEmptyTripleWord() {
        val lex = testLexicon()
        val mysteryRules = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9, mysteryBonusSquares = true)
        val aiSeat = PlayerSeat(1, "bot", "Bot", PlayerKind.AI, aiTier = 9)
        val prevBoard = Board(
            width = 9,
            height = 9,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(9, 9),
            bonusSquares = mapOf(Coord(6, 4) to BonusSquareType.TRIPLE_WORD)
        )
        // Human plays CAT on (3,4),(4,4),(5,4) — right next to unrevealed empty TW at (6,4), and CATS is a valid plural!
        val placements = listOf(
            TilePlacementInput(Coord(3, 4), 1),
            TilePlacementInput(Coord(4, 4), 2),
            TilePlacementInput(Coord(5, 4), 3)
        )
        val afterBoard = prevBoard.withPlacements(
            listOf(
                PlacedTile(Coord(3, 4), Tile(1, "C", 3), 1),
                PlacedTile(Coord(4, 4), Tile(2, "A", 1), 1),
                PlacedTile(Coord(5, 4), Tile(3, "T", 1), 1)
            )
        )
        val record = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "human",
            action = TurnAction.PlayWords(placements),
            formedWords = listOf(FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(3, 4), Coord(4, 4), Coord(5, 4)), 5)),
            scoreDelta = 5,
            timestampEpochMs = 0L
        )
        repeat(20) { i ->
            val msg = AiCommentaryEngine.reactToHumanTurn(
                prevBoard = prevBoard,
                afterBoard = afterBoard,
                scoresBefore = mapOf(0 to 0, 1 to 0),
                scoresAfter = mapOf(0 to 5, 1 to 0),
                ruleset = mysteryRules,
                aiSeat = aiSeat,
                turnRecord = record,
                lexicon = lex,
                rng = Random(i)
            )
            assertNotNull(msg)
            assertNotEquals(
                "Commentary must never reveal an unrevealed empty TW square!",
                CommentaryCategory.OPENED_TRIPLE_WORD,
                msg!!.category
            )
            assertFalse(
                "Commentary must not mention Triple Word for an unrevealed empty square: ${msg.text}",
                msg.text.contains("Triple Word", ignoreCase = true)
            )
        }
    }

    // -------------------------------------------------------------------------
    // 3. Shifty Mode: Public Telegraphed Shift Awareness (Line & 90° Ring)
    // -------------------------------------------------------------------------

    @Test
    fun shiftyMode_boardDefenseAccountsForImminentTelegraphedShift() {
        val lex = testLexicon()
        // 7x7 board with a TRIPLE_WORD at (5, 3).
        // Placing a vowel 'A' at (3, 3) is 2 away from TW pre-shift,
        // but an imminent RIGHT shift on row 3 moves it to (4, 3) — directly adjacent to TW at (5, 3)!
        val board = Board(
            width = 7,
            height = 7,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(7, 7),
            bonusSquares = mapOf(Coord(5, 3) to BonusSquareType.TRIPLE_WORD)
        ).withPlacements(
            listOf(
                PlacedTile(Coord(3, 2), Tile(1, "C", 3), 1),
                PlacedTile(Coord(3, 4), Tile(2, "T", 1), 1)
            )
        )
        val placed = listOf(PlacedTile(Coord(3, 3), Tile(3, "A", 1), 2))
        val formed = listOf(FormedWord("CAT", Axis.VERTICAL, listOf(Coord(3, 2), Coord(3, 3), Coord(3, 4)), 5))

        val noShiftDefense = BoardDefense.evaluate(board, placed, formed, lex, symbols, hookFactor = 1.0)
        val imminentRightShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 3,
            direction = ShiftDirection.RIGHT,
            triggerAfterTurnNumber = 2,
            kind = ShiftKind.LINE
        )
        val postShiftDefense = BoardDefense.evaluate(
            board, placed, formed, lex, symbols, hookFactor = 1.0,
            imminentShift = imminentRightShift, shiftTurnNumber = 2
        )
        assertTrue(
            "Imminent shift moving tile directly beside TW should worsen defense score (noShift=$noShiftDefense, postShift=$postShiftDefense)",
            postShiftDefense < noShiftDefense
        )

        // Also test 90° ring rotation shifting a tile beside a TW square!
        val ringShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 0,
            direction = ShiftDirection.CLOCKWISE,
            triggerAfterTurnNumber = 2,
            kind = ShiftKind.RING,
            ringMinX = 2,
            ringMinY = 2,
            ringSize = 3
        )
        val ringDefense = BoardDefense.evaluate(
            board, placed, formed, lex, symbols, hookFactor = 1.0,
            imminentShift = ringShift, shiftTurnNumber = 2
        )
        assertTrue("Ring shift defense should return finite value", ringDefense.isFinite())
    }

    // -------------------------------------------------------------------------
    // 4. Item Mode: Zero Hidden Leaks + Full Public Item Rule Parity
    // -------------------------------------------------------------------------

    @Test
    fun itemMode_preservesShiftyPendingShiftAndRespectsBannedLettersAndWordStealer() {
        val lex = testLexicon()
        val shiftyRules = Ruleset.classic().copy(shiftyIntervalTurns = 3)
        val session0 = ItemModeEngine.startSession(
            sessionId = "item-parity",
            baseRuleset = shiftyRules,
            humanName = "Human",
            botCount = 1,
            aiTier = 10,
            boardSize = 9,
            rng = Random(7)
        )
        // Verify pendingBoardShift is preserved into synthetic MatchState!
        val syn0 = ItemModeEngine.asSyntheticMatchState(session0, 1)
        assertEquals(session0.pendingBoardShift, syn0.pendingBoardShift)

        // Set up board with "AT" in center, empty tile bag, and bot holding a BANNED 'Z' + playable 'C','A','R','S'.
        val centerBoard = session0.board.withPlacements(
            listOf(
                PlacedTile(Coord(4, 4), Tile(1, "A", 1), 1),
                PlacedTile(Coord(5, 4), Tile(2, "T", 1), 1)
            )
        )
        val botRack = listOf(
            Tile(100, "Z", 10), // banned!
            Tile(101, "C", 3),
            Tile(102, "A", 1),
            Tile(103, "R", 1),
            Tile(104, "S", 1)
        )
        val bannedSession = session0.copy(
            board = centerBoard,
            racks = mapOf(0 to listOf(Tile(200, "E", 1)), 1 to botRack),
            tileBag = emptyList(), // bag empty so freeExchangeBannedTiles cannot swap 'Z'!
            activeSeatIndex = 1,
            bannedLetterTurnsLeft = mapOf("Z" to 3),
            inventories = mapOf(0 to emptyList(), 1 to emptyList())
        )
        val afterBannedAi = ItemModeEngine.applyAiTurn(bannedSession, 1, lex, rng = Random(11), budgetMs = 800L)
        assertTrue(
            "Bot stuck holding a banned letter with an empty bag must still play a legal word using its other tiles!",
            afterBannedAi.board.placedTiles.size > centerBoard.placedTiles.size
        )
        // Verify 'Z' was NOT placed on the board
        assertTrue(
            "Bot must never place a banned letter",
            afterBannedAi.board.placedTiles.values.none { it.tile.symbol == "Z" }
        )

        // Word Stealer test: when seat 1 is targeted by Word Stealer, strong AI prefers a low-scoring dump word
        // rather than gifting a huge high-scoring word (like ZAX / CATS) to the thief!
        val stealRack = listOf(
            Tile(301, "Z", 10), Tile(302, "A", 1), Tile(303, "X", 8),
            Tile(304, "T", 1), Tile(305, "S", 1), Tile(306, "E", 1), Tile(307, "I", 1)
        )
        val normalStealBase = session0.copy(
            board = centerBoard,
            racks = mapOf(0 to listOf(Tile(400, "E", 1)), 1 to stealRack),
            activeSeatIndex = 1,
            inventories = mapOf(0 to emptyList(), 1 to emptyList()),
            itemDropCoords = emptySet(),
            bannedLetterTurnsLeft = emptyMap()
        )
        val targetedByStealer = normalStealBase.copy(wordStealTargetToThief = mapOf(1 to 0))
        val normalDecision = AiPlayerEngine.decide(
            state = ItemModeEngine.asSyntheticMatchState(normalStealBase, 1),
            seatIndex = 1,
            lexicon = lex,
            tier = 10,
            activeSymbols = symbols,
            budgetMs = 900L,
            rng = Random(42),
            context = ItemModeEngine.buildAiContext(normalStealBase, 1, tier = 10)
        )
        val stealDecision = AiPlayerEngine.decide(
            state = ItemModeEngine.asSyntheticMatchState(targetedByStealer, 1),
            seatIndex = 1,
            lexicon = lex,
            tier = 10,
            activeSymbols = symbols,
            budgetMs = 900L,
            rng = Random(42),
            context = ItemModeEngine.buildAiContext(targetedByStealer, 1, tier = 10)
        )
        val normalChosen = requireNotNull(normalDecision.chosen)
        val stealChosen = requireNotNull(stealDecision.chosen)
        assertTrue(
            "When targeted by Word Stealer, AI should play a lower-scoring dump word (normal=${normalChosen.rawScore}, stealer=${stealChosen.rawScore})",
            stealChosen.rawScore < normalChosen.rawScore
        )
    }

    @Test
    fun itemMode_peekRackOnlyRevealsWhenActiveAndRevealBagIgnoresDrawOrder() {
        val lex = testLexicon()
        val session = ItemModeEngine.startSession(
            sessionId = "item-intel",
            baseRuleset = Ruleset.classic(),
            humanName = "Human",
            botCount = 1,
            aiTier = 10,
            boardSize = 9,
            rng = Random(5)
        )
        val ctxNoPeek = ItemModeEngine.buildAiContext(session, seatIndex = 1, tier = 10)
        assertNull("Without active PEEK_RACK, AI must NOT receive knownOpponentRack", ctxNoPeek.knownOpponentRack)
        assertNull("Without active REVEAL_BAG, AI must NOT receive revealedBagTiles", ctxNoPeek.revealedBagTiles)

        // Activate PEEK_RACK only for seat 0 (human) -> seat 1 (AI) still must NOT see seat 0's rack!
        val humanPeekOnly = session.copy(peekEffectsBySeat = mapOf(0 to ItemModeEngine.PeekEffect(targetSeatIndex = 1, turnsRemaining = 2)))
        assertNull(
            "Human's PEEK_RACK must NOT leak human's rack to the AI!",
            ItemModeEngine.buildAiContext(humanPeekOnly, seatIndex = 1, tier = 10).knownOpponentRack
        )

        // Activate PEEK_RACK for seat 1 (AI) -> AI legally sees target seat 0's rack
        val aiPeekActive = session.copy(peekEffectsBySeat = mapOf(1 to ItemModeEngine.PeekEffect(targetSeatIndex = 0, turnsRemaining = 2)))
        val ctxAiPeek = ItemModeEngine.buildAiContext(aiPeekActive, seatIndex = 1, tier = 10)
        assertEquals(0, ctxAiPeek.knownOpponentRack?.first)
        assertEquals(session.racks[0], ctxAiPeek.knownOpponentRack?.second)

        // REVEAL_BAG order invariance: shuffling bag draw order produces identical AI decision!
        val centerBoard = session.board.withPlacements(
            listOf(
                PlacedTile(Coord(4, 4), Tile(1, "A", 1), 1),
                PlacedTile(Coord(5, 4), Tile(2, "T", 1), 1)
            )
        )
        val bagOrder1 = session.tileBag.take(15)
        val bagOrder2 = bagOrder1.reversed()
        val s1 = session.copy(
            board = centerBoard,
            tileBag = bagOrder1,
            bagRevealedTurnsLeft = 3,
            activeSeatIndex = 1
        )
        val s2 = s1.copy(tileBag = bagOrder2)
        val d1 = AiPlayerEngine.decide(
            state = ItemModeEngine.asSyntheticMatchState(s1, 1),
            seatIndex = 1,
            lexicon = lex,
            tier = 10,
            activeSymbols = symbols,
            budgetMs = 900L,
            rng = Random(77),
            context = ItemModeEngine.buildAiContext(s1, 1, tier = 10)
        )
        val d2 = AiPlayerEngine.decide(
            state = ItemModeEngine.asSyntheticMatchState(s2, 1),
            seatIndex = 1,
            lexicon = lex,
            tier = 10,
            activeSymbols = symbols,
            budgetMs = 900L,
            rng = Random(77),
            context = ItemModeEngine.buildAiContext(s2, 1, tier = 10)
        )
        assertEquals("REVEAL_BAG must never depend on tile bag draw order!", d1.action, d2.action)
    }

    @Test
    fun itemMode_islandAnchorFindsLegalDisconnectedPlay() {
        val lex = testLexicon()
        val base = ItemModeEngine.startSession(
            sessionId = "item-island",
            baseRuleset = Ruleset.classic(),
            humanName = "Human",
            botCount = 1,
            aiTier = 9,
            boardSize = 9,
            rng = Random(3)
        )
        val board = base.board.withPlacements(
            listOf(
                PlacedTile(Coord(4, 4), Tile(1, "A", 1), 1),
                PlacedTile(Coord(5, 4), Tile(2, "T", 1), 1)
            )
        )
        val botRack = listOf(
            Tile(10, "Z", 10), Tile(11, "A", 1), Tile(12, "X", 8),
            Tile(13, "C", 3), Tile(14, "T", 1), Tile(15, "R", 1), Tile(16, "S", 1)
        )
        val session = base.copy(
            board = board,
            racks = base.racks + (1 to botRack),
            activeSeatIndex = 1,
            inventories = mapOf(1 to listOf(ItemInstance(99, ItemType.ISLAND_ANCHOR))),
            itemDropCoords = setOf(Coord(1, 1))
        )
        val islandPlay = ItemModeEngine.findBestAiIslandPlay(session, 1, lex, tier = 9, rng = Random(1))
        assertNotNull("Bot holding ISLAND_ANCHOR should find a valid disconnected island play", islandPlay)
        val armed = session.copy(islandAnchorArmedSeat = 1)
        val pv = ItemModeEngine.previewPlay(armed, 1, islandPlay!!, lex)
        assertTrue("Island play must pass authoritative ItemModeEngine validation, got $pv", pv is MatchEngine.MovePreviewResult.Valid)
    }

    // -------------------------------------------------------------------------
    // 5. Growing Board: Parity, Masked Boundary, Dynamic Bag & Co-op Mode
    // -------------------------------------------------------------------------

    @Test
    fun growingBoard_noOpponentRackLeakAndValuesPublicBonusesAndDynamicBag() {
        val lex = testLexicon()
        val seats = listOf(
            PlayerSeat(0, "human", "Human", PlayerKind.HUMAN),
            PlayerSeat(1, "bot", "Bot", PlayerKind.AI, aiTier = 10)
        )
        val session = GrowingBoardEngine.startSession(
            sessionId = "gb-parity",
            mode = GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            lexicon = lex,
            rng = Random(9)
        )
        val botRack = listOf(
            Tile(501, "S", 1), Tile(502, "T", 1), Tile(503, "A", 1),
            Tile(504, "R", 1), Tile(505, "E", 1), Tile(506, "C", 3), Tile(507, "I", 1)
        )
        val oppA = listOf(Tile(601, "Q", 10), Tile(602, "Z", 10), Tile(603, "X", 8), Tile(604, "J", 8), Tile(605, "K", 5), Tile(606, "V", 4), Tile(607, "W", 4))
        val oppB = listOf(Tile(701, "A", 1), Tile(702, "E", 1), Tile(703, "I", 1), Tile(704, "O", 1), Tile(705, "U", 1), Tile(706, "S", 1), Tile(707, "T", 1))
        val sA = session.copy(activeSeatIndex = 1, racks = mapOf(0 to oppA, 1 to botRack))
        val sB = session.copy(activeSeatIndex = 1, racks = mapOf(0 to oppB, 1 to botRack))

        val synA = GrowingBoardEngine.asSyntheticMatchState(sA, 1)
        val synB = GrowingBoardEngine.asSyntheticMatchState(sB, 1)
        val dA = AiPlayerEngine.decide(synA, 1, lex, tier = 10, activeSymbols = symbols, budgetMs = 900L, rng = Random(31), context = GrowingBoardEngine.buildAiContext(sA, 1))
        val dB = AiPlayerEngine.decide(synB, 1, lex, tier = 10, activeSymbols = symbols, budgetMs = 900L, rng = Random(31), context = GrowingBoardEngine.buildAiContext(sB, 1))
        assertEquals("Growing Board AI leaked hidden opponent rack!", dA.action, dB.action)
        assertTrue("Growing Board AI should play a 5-letter full-span word on 5x5 when available", dA.chosen != null && dA.chosen.tilesUsed == 5)

        // Verify cooperative context disables defensive blocking
        val coopCtx = AiPlayerEngine.AiTurnContext(dynamicBag = true, cooperative = true)
        val profile = AiDifficulty.profile(10)
        val coopSit = AiPlayerEngine.Situation.build(synA, 1, profile, AiStyle.DEFENSIVE, coopCtx)
        assertEquals("Cooperative AI must have 0 defenseMultiplier", 0.0, coopSit.defenseMultiplier, 0.0001)
        assertTrue("Dynamic-bag AI must still have non-empty unseen pool for sampling", coopSit.unseen.isNotEmpty())
        assertFalse("Dynamic-bag AI must not assume fixed 100-tile exact bag deduction", coopSit.unseenMatchesState)
    }

    // -------------------------------------------------------------------------
    // 6. Free-for-All: Zero Human-Rack / Bag-Order Leakage (Fixed & Growing)
    // -------------------------------------------------------------------------

    @Test
    fun freeForAll_botActionIsInvariantToHumanRackAndBagOrder() {
        val lex = testLexicon()
        val session = FreeForAllEngine.startSession(
            sessionId = "ffa-parity",
            baseRuleset = Ruleset.classic(),
            humanName = "Human",
            botCount = 1,
            aiTier = 9,
            growingBoard = true,
            boardSizeOverride = 11,
            rng = Random(17)
        )
        val botRack = listOf(
            Tile(801, "C", 3), Tile(802, "A", 1), Tile(803, "R", 1),
            Tile(804, "T", 1), Tile(805, "S", 1), Tile(806, "E", 1), Tile(807, "N", 1)
        )
        val humanRackA = listOf(Tile(901, "Q", 10), Tile(902, "Z", 10), Tile(903, "X", 8), Tile(904, "J", 8), Tile(905, "K", 5), Tile(906, "V", 4), Tile(907, "W", 4))
        val humanRackB = listOf(Tile(911, "A", 1), Tile(912, "E", 1), Tile(913, "I", 1), Tile(914, "O", 1), Tile(915, "U", 1), Tile(916, "S", 1), Tile(917, "T", 1))
        val readyBot = FreeForAllEngine.BotThinkState(
            seatIndex = 1,
            phase = FreeForAllEngine.BotPhase.SCANNING,
            remainingDelayMs = 100L,
            totalPhaseDelayMs = 100L
        )
        val s1 = session.copy(
            racks = mapOf(0 to humanRackA, 1 to botRack),
            botStates = mapOf(1 to readyBot)
        )
        val s2 = s1.copy(
            racks = mapOf(0 to humanRackB, 1 to botRack),
            tileBag = s1.tileBag.reversed()
        )
        val t1 = FreeForAllEngine.tick(s1, deltaMs = 200L, lexicon = lex, rng = Random(55), aiSearchBudgetMs = 800L)
        val t2 = FreeForAllEngine.tick(s2, deltaMs = 200L, lexicon = lex, rng = Random(55), aiSearchBudgetMs = 800L)
        assertEquals(
            "FFA bot planned move must be completely invariant to human's private rack & bag draw order!",
            t1.session.botStates[1]?.plannedPlacements,
            t2.session.botStates[1]?.plannedPlacements
        )
    }

    // -------------------------------------------------------------------------
    // 7. Duplicate Mode: Never Swaps or Passes When a Legal Word Exists
    // -------------------------------------------------------------------------

    @Test
    fun duplicateMode_aiNeverForfeitsRoundWithSwapOrCloseOutPassAndRespectsMysteryBonuses() {
        val lex = testLexicon()
        // A poor rack ("UUUIIOX") that still plays "OX" / "XI" / "OI" / "IO":
        // In Standard mode a high-tier AI might strategically swap, which would score 0 in Duplicate Mode!
        val poorRack = listOf(
            Tile(1, "O", 1), Tile(2, "X", 8), Tile(3, "U", 1),
            Tile(4, "U", 1), Tile(5, "U", 1), Tile(6, "I", 1), Tile(7, "I", 1)
        )
        val ruleset = Ruleset.classic().copy(mysteryBonusSquares = true)
        val session = DuplicateMatchEngine.startSession(
            sessionId = "dup-parity",
            ruleset = ruleset,
            aiTier = 11,
            rng = Random(4)
        ).copy(
            sharedRack = poorRack,
            consecutiveNoPlayRounds = 1, // Would trigger CLOSE_OUT_PASS in Standard if AI led!
            aiTotalScore = 50,
            humanTotalScore = 10
        )
        val (_, outcome) = DuplicateMatchEngine.resolveRound(
            session = session,
            humanAction = TurnAction.Pass,
            lexicon = lex,
            rng = Random(7)
        )
        assertTrue(
            "Duplicate Mode AI must play a legal word instead of swapping or close-out passing (got ${outcome.aiWords}, score=${outcome.aiScore})",
            outcome.aiScore > 0 && outcome.aiWords.isNotEmpty()
        )
    }
}
