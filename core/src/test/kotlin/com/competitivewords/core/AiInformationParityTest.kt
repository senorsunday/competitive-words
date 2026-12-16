package com.competitivewords.core

import com.competitivewords.core.ai.AiCommentaryEngine
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.BoardDefense
import com.competitivewords.core.engine.ShiftyBoardEngine
import com.competitivewords.core.ai.CommentaryCategory
import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.lexicon.CompositeLexicon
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

    private val sharedLexicon: CompositeLexicon by lazy {
        CoreTestFixtures.lexicon(
            listOf(
                "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "OR", "OF", "TA", "ZA", "QI", "XI", "EX", "OX", "OI", "IO", "AX",
                "CAT", "CAR", "RAT", "TAR", "ART", "EAR", "ARE", "ERA", "ATE", "EAT", "TEA", "SAT", "SET", "NET", "TEN",
                "ZAX", "ZAP", "QAT", "QUA", "WAX", "VOW", "FAX", "TAX", "MAX", "BOX", "FOX", "DOG", "DOT", "TOP", "POT",
                "CART", "RATE", "TEAR", "STAR", "RATS", "ARTS", "CAST", "EAST", "SEAT", "NEAT", "REST", "SENT", "RENT",
                "CATS", "CARS", "TARS", "EARS", "TEAS", "DOGS", "TOPS", "POTS",
                "STARE", "CRATE", "TRACE", "CARES", "RATES", "TEARS", "REACT", "SCARE", "CARTS", "START", "SMART",
                "QUARTZ", "ZEBRA", "JAZZ", "FIZZ", "QUIZ", "CRATES", "TRACES", "MASTER", "STREAM", "CREATES", "STARTER"
            ),
            splitDigraphs = true,
            id = "en"
        )
    }

    private fun testLexicon(): CompositeLexicon = sharedLexicon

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
            val d1 = AiPlayerEngine.decide(base, 1, lex, tier, symbols, budgetMs = 15_000L, rng = Random(99))
            val d2 = AiPlayerEngine.decide(mutatedOpp, 1, lex, tier, symbols, budgetMs = 15_000L, rng = Random(99))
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

        // Same 4 bonus coordinates on both boards: Board A hides TW+TL horizontally, Board B hides TW+TL vertically.
        val boardA = Board(
            width = 9,
            height = 9,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(9, 9),
            bonusSquares = mapOf(
                Coord(3, 4) to BonusSquareType.TRIPLE_WORD,
                Coord(5, 4) to BonusSquareType.TRIPLE_LETTER,
                Coord(4, 3) to BonusSquareType.DOUBLE_LETTER,
                Coord(4, 5) to BonusSquareType.DOUBLE_LETTER
            )
        ).withPlacements(seedTile)
        val boardB = Board(
            width = 9,
            height = 9,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(9, 9),
            bonusSquares = mapOf(
                Coord(3, 4) to BonusSquareType.DOUBLE_LETTER,
                Coord(5, 4) to BonusSquareType.DOUBLE_LETTER,
                Coord(4, 3) to BonusSquareType.TRIPLE_WORD,
                Coord(4, 5) to BonusSquareType.TRIPLE_LETTER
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

        val decA = AiPlayerEngine.decide(stateA, 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 15_000L, rng = Random(123))
        val decB = AiPlayerEngine.decide(stateB, 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 15_000L, rng = Random(123))
        assertEquals("AI must NOT change moves based on unrevealed Mystery Bonus Square types!", decA.action, decB.action)

        // Control check: with mysteryBonusSquares = false, AI SHOULD exploit the visible TRIPLE_WORD differently!
        val visibleRules = mysteryRules.copy(mysteryBonusSquares = false)
        val visA = AiPlayerEngine.decide(stateA.copy(ruleset = visibleRules), 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 15_000L, rng = Random(123))
        val visB = AiPlayerEngine.decide(stateB.copy(ruleset = visibleRules), 0, lex, tier = 12, activeSymbols = symbols, budgetMs = 15_000L, rng = Random(123))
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

        // 90° ring rotation: CAT across row 2, with the new A at the ring's top middle (3, 2).
        // A clockwise turn of the 3x3 ring at (2, 2) carries it to the right middle (4, 3),
        // directly beside the TW at (5, 3).
        val ringBoard = Board(
            width = 7,
            height = 7,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(7, 7),
            bonusSquares = mapOf(Coord(5, 3) to BonusSquareType.TRIPLE_WORD)
        ).withPlacements(
            listOf(
                PlacedTile(Coord(2, 2), Tile(11, "C", 3), 1),
                PlacedTile(Coord(4, 2), Tile(12, "T", 1), 1)
            )
        )
        val ringPlaced = listOf(PlacedTile(Coord(3, 2), Tile(13, "A", 1), 2))
        val ringFormed = listOf(FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(2, 2), Coord(3, 2), Coord(4, 2)), 5))
        val ringNoShiftDefense = BoardDefense.evaluate(ringBoard, ringPlaced, ringFormed, lex, symbols, hookFactor = 1.0)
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
        assertEquals(
            "Clockwise ring turn must carry the top-middle tile to the right middle",
            Coord(4, 3),
            ShiftyBoardEngine.previewDestination(ringBoard.withPlacements(ringPlaced), Coord(3, 2), ringShift)
        )
        val ringDefense = BoardDefense.evaluate(
            ringBoard, ringPlaced, ringFormed, lex, symbols, hookFactor = 1.0,
            imminentShift = ringShift, shiftTurnNumber = 2
        )
        assertTrue(
            "Ring turn moving the new tile beside TW should worsen defense (noShift=$ringNoShiftDefense, ring=$ringDefense)",
            ringDefense < ringNoShiftDefense
        )
    }

    // -------------------------------------------------------------------------
    // 4. Item Mode: Zero Hidden Leaks + Full Public Item Rule Parity
    // -------------------------------------------------------------------------

    @Test
    fun itemMode_stripsShiftyRulesAndRespectsBannedLettersAndWordStealer() {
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
        // Item Mode is a standalone mode and must strip Shifty rules!
        assertEquals(0, session0.ruleset.shiftyIntervalTurns)
        assertFalse(session0.ruleset.isShiftyMode)
        val syn0 = ItemModeEngine.asSyntheticMatchState(session0, 1)
        assertNull(syn0.pendingBoardShift)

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
            budgetMs = 15_000L,
            rng = Random(77),
            context = ItemModeEngine.buildAiContext(s1, 1, tier = 10)
        )
        val d2 = AiPlayerEngine.decide(
            state = ItemModeEngine.asSyntheticMatchState(s2, 1),
            seatIndex = 1,
            lexicon = lex,
            tier = 10,
            activeSymbols = symbols,
            budgetMs = 15_000L,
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
        val dA = AiPlayerEngine.decide(synA, 1, lex, tier = 10, activeSymbols = symbols, budgetMs = 15_000L, rng = Random(31), context = GrowingBoardEngine.buildAiContext(sA, 1))
        val dB = AiPlayerEngine.decide(synB, 1, lex, tier = 10, activeSymbols = symbols, budgetMs = 15_000L, rng = Random(31), context = GrowingBoardEngine.buildAiContext(sB, 1))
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
        val t1 = FreeForAllEngine.tick(s1, deltaMs = 200L, lexicon = lex, rng = Random(55), aiSearchBudgetMs = 15_000L)
        val t2 = FreeForAllEngine.tick(s2, deltaMs = 200L, lexicon = lex, rng = Random(55), aiSearchBudgetMs = 15_000L)
        val plan = t1.session.botStates[1]?.plannedPlacements.orEmpty()
        assertTrue("Control bot must plan a real opening move", plan.isNotEmpty())
        val botIds = botRack.map { it.id }.toSet()
        assertTrue("Plan must use only the bot's own tiles: $plan", plan.all { it.tileId in botIds })
        assertEquals("Plan must not reuse a tile", plan.size, plan.map { it.tileId }.toSet().size)
        assertEquals("Plan must not stack on one square", plan.size, plan.map { it.coord }.toSet().size)
        assertTrue("Plan must target empty squares", plan.all { t1.session.board.tileAt(it.coord) == null })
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

    // -------------------------------------------------------------------------
    // 8. Mystery Bonus Squares Live Preview Masking Across ALL Game Modes
    // -------------------------------------------------------------------------

    @Test
    fun mysteryBonusSquares_maskedLivePreviewDoesNotLeakAcrossAllModes() {
        val lex = testLexicon()
        val mysteryRules = Ruleset.classic().copy(mysteryBonusSquares = true)
        val catRack = listOf(
            Tile(901, "C", 3), Tile(902, "A", 1), Tile(903, "T", 1),
            Tile(904, "E", 1), Tile(905, "R", 1), Tile(906, "S", 1), Tile(907, "N", 1)
        )

        // 1a. Standalone Duplicate Mode is an isolated balanced mode and must not inherit mysteryBonusSquares
        val dupStandalone = DuplicateMatchEngine.startSession(
            sessionId = "dup-isolated",
            ruleset = mysteryRules,
            aiTier = 1,
            rng = Random(10)
        )
        assertFalse("Standalone Duplicate Mode must not inherit mysteryBonusSquares", dupStandalone.ruleset.mysteryBonusSquares)

        // 1b. Game Review "Play from here" (startSessionFromBoard) preserves a reviewed Mystery Standard match's rules
        // and masks mystery bonuses in live preview while awarding the true 3W on commit
        val stdMysteryBoard = MatchEngine.createBoard(mysteryRules)
        val dupCenter = Coord(stdMysteryBoard.width / 2, stdMysteryBoard.height / 2)
        val dupBase = DuplicateMatchEngine.startSessionFromBoard(
            sessionId = "dup-myst-branch",
            ruleset = mysteryRules,
            initialBoard = stdMysteryBoard,
            aiTier = 1,
            rng = Random(10)
        )!!.copy(sharedRack = catRack)
        assertTrue("Duplicate Play-from-Here must preserve reviewed match mysteryBonusSquares", dupBase.ruleset.mysteryBonusSquares)
        val dupNoneBoard = dupBase.board.copy(bonusSquares = emptyMap())
        val dupTripleBoard = dupBase.board.copy(bonusSquares = mapOf(dupCenter to BonusSquareType.TRIPLE_WORD))
        val dupPlacements = listOf(
            TilePlacementInput(dupCenter, 901),
            TilePlacementInput(Coord(dupCenter.x + 1, dupCenter.y), 902),
            TilePlacementInput(Coord(dupCenter.x + 2, dupCenter.y), 903)
        )
        val dupPvNone = DuplicateMatchEngine.previewHumanPlay(dupBase.copy(board = dupNoneBoard), dupPlacements, lex)
            as MatchEngine.MovePreviewResult.Valid
        val dupPvTriple = DuplicateMatchEngine.previewHumanPlay(dupBase.copy(board = dupTripleBoard), dupPlacements, lex)
            as MatchEngine.MovePreviewResult.Valid
        assertEquals("Duplicate masked preview must not leak hidden 3W", 5, dupPvNone.totalScore)
        assertEquals("Duplicate masked preview must match unboosted base score", dupPvNone.totalScore, dupPvTriple.totalScore)
        val (_, dupOutcome) = DuplicateMatchEngine.resolveRound(
            dupBase.copy(board = dupTripleBoard),
            TurnAction.PlayWords(dupPlacements),
            lex,
            rng = Random(11)
        )
        assertEquals("Duplicate committed round must award true 3W bonus (5 * 3 = 15)", 15, dupOutcome.humanScore)

        // 2. Free-for-All is a distinct balanced mode and must not inherit mysteryBonusSquares
        val ffaBase = FreeForAllEngine.startSession(
            sessionId = "ffa-myst",
            baseRuleset = mysteryRules,
            humanName = "Human",
            botCount = 1,
            aiTier = 1,
            rng = Random(12)
        )
        assertFalse("Free-for-All must not inherit mysteryBonusSquares", ffaBase.ruleset.mysteryBonusSquares)
        val ffaCenter = Coord(ffaBase.board.width / 2, ffaBase.board.height / 2)
        val ffaTripleSession = ffaBase.copy(
            board = ffaBase.board.copy(bonusSquares = mapOf(ffaCenter to BonusSquareType.TRIPLE_WORD)),
            racks = ffaBase.racks + (0 to catRack)
        )
        val ffaPlacements = listOf(
            TilePlacementInput(ffaCenter, 901),
            TilePlacementInput(Coord(ffaCenter.x + 1, ffaCenter.y), 902),
            TilePlacementInput(Coord(ffaCenter.x + 2, ffaCenter.y), 903)
        )
        val ffaPreview = FreeForAllEngine.previewPlayForSeat(
            ffaTripleSession, 0, ffaPlacements, lex, maskMysteryBonuses = true
        ) as MatchEngine.MovePreviewResult.Valid
        val ffaCommitted = FreeForAllEngine.applyPlayForSeat(ffaTripleSession, 0, ffaPlacements, lex, rng = Random(13))
        assertEquals("FFA preview and committed play must match transparently", ffaPreview.totalScore, ffaCommitted?.session?.scores?.get(0))

        // 3. Growing Board is a distinct balanced mode and does not inherit mysteryBonusSquares
        val gbBase = GrowingBoardEngine.startSession(
            sessionId = "gb-myst",
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = mysteryRules,
            seats = listOf(PlayerSeat(0, "p0", "Human", PlayerKind.HUMAN)),
            lexicon = lex,
            rng = Random(14)
        )
        assertFalse("Growing Board must not inherit mysteryBonusSquares", gbBase.ruleset.mysteryBonusSquares)
        val gbSlot = gbBase.sharedSlot()
        val gbCenter = Coord(gbSlot.board.width / 2, gbSlot.board.height / 2)
        val gbTripleSession = gbBase.copy(
            slots = mapOf(0 to gbSlot.copy(board = gbSlot.board.copy(bonusSquares = mapOf(gbCenter to BonusSquareType.TRIPLE_WORD)))),
            racks = mapOf(0 to catRack)
        )
        val gbPlacements = listOf(
            TilePlacementInput(gbCenter, 901),
            TilePlacementInput(Coord(gbCenter.x + 1, gbCenter.y), 902),
            TilePlacementInput(Coord(gbCenter.x + 2, gbCenter.y), 903)
        )
        val gbPreview = GrowingBoardEngine.previewPlay(
            gbTripleSession, 0, gbPlacements, lex, maskMysteryBonuses = true
        ) as MatchEngine.MovePreviewResult.Valid
        val gbCommitted = GrowingBoardEngine.applyPlay(gbTripleSession, 0, gbPlacements, lex, rng = Random(15))
        assertEquals("Growing Board preview and committed play must match transparently", gbPreview.totalScore, gbCommitted?.first?.scores?.get(0))

        // 4. Item Mode is a distinct balanced mode and must not inherit mysteryBonusSquares
        val itemBase = ItemModeEngine.startSession(
            sessionId = "item-myst",
            baseRuleset = mysteryRules,
            humanName = "Human",
            botCount = 1,
            aiTier = 1,
            boardSize = 9,
            rng = Random(16)
        )
        assertFalse("Item Mode must not inherit mysteryBonusSquares", itemBase.ruleset.mysteryBonusSquares)
        val itemCenter = Coord(itemBase.board.width / 2, itemBase.board.height / 2)
        val itemTripleSession = itemBase.copy(
            board = itemBase.board.copy(bonusSquares = mapOf(itemCenter to BonusSquareType.TRIPLE_WORD)),
            racks = itemBase.racks + (0 to catRack),
            itemDropCoords = emptySet()
        )
        val itemPlacements = listOf(
            TilePlacementInput(itemCenter, 901),
            TilePlacementInput(Coord(itemCenter.x + 1, itemCenter.y), 902),
            TilePlacementInput(Coord(itemCenter.x + 2, itemCenter.y), 903)
        )
        val itemPreview = ItemModeEngine.previewPlay(
            itemTripleSession, 0, itemPlacements, lex, maskMysteryBonuses = true
        ) as MatchEngine.MovePreviewResult.Valid
        val itemCommitted = ItemModeEngine.applyPlay(itemTripleSession, 0, itemPlacements, lex, rng = Random(17))
        assertEquals("Item Mode preview and committed play must match transparently", itemPreview.totalScore, itemCommitted?.scores?.get(0))
    }

    // -------------------------------------------------------------------------
    // 9. Word Inspection Preserves Original Bonus Multipliers Across Board Transforms & Consumed Hotspots
    // -------------------------------------------------------------------------

    @Test
    fun tileInspection_preservesOriginalBonusMultipliersAcrossTransformsAndConsumedHotspots() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.AI, aiTier = 3)
        )
        val rawBoard = MatchEngine.createBoard(ruleset)
        val center = Coord(rawBoard.width / 2, rawBoard.height / 2)
        // Put 2L on 'C' (center) and 3W on 'T' (center.x + 2):
        // Base points: C=3 (*2L = 6), A=1, T=1 -> letterSum = 8, *3W = 24
        val bonusBoard = rawBoard.copy(
            bonusSquares = mapOf(
                center to BonusSquareType.DOUBLE_LETTER,
                Coord(center.x + 2, center.y) to BonusSquareType.TRIPLE_WORD
            )
        )
        val rack0 = listOf(
            Tile(501, "C", 3), Tile(502, "A", 1), Tile(503, "T", 1),
            Tile(504, "E", 1), Tile(505, "R", 1), Tile(506, "S", 1), Tile(507, "N", 1)
        )
        val state0 = MatchState(
            matchId = "inspect-bonus",
            ruleset = ruleset,
            board = bonusBoard,
            seats = seats,
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(0 to rack0, 1 to emptyList()),
            rackCounts = mapOf(0 to rack0.size, 1 to 0),
            remainingBagCount = 80,
            activeSeatIndex = 0,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )
        val placements = listOf(
            TilePlacementInput(center, 501),
            TilePlacementInput(Coord(center.x + 1, center.y), 502),
            TilePlacementInput(Coord(center.x + 2, center.y), 503)
        )
        val afterPlay = MatchEngine.applyPlayWords(
            state = state0,
            seatIndex = 0,
            action = TurnAction.PlayWords(placements),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        val formed = afterPlay.turnHistory.last().formedWords.single()
        assertEquals("CAT", formed.word)
        assertEquals(24, formed.score)
        assertEquals(
            listOf(BonusSquareType.DOUBLE_LETTER, BonusSquareType.NONE, BonusSquareType.TRIPLE_WORD),
            formed.tileSnapshots.map { it.bonusApplied }
        )

        // Scenario A: Consumed Item Mode Hotspot + 90-degree CW rotation (original bonus squares completely wiped/moved!)
        val w = afterPlay.board.width
        val h = afterPlay.board.height
        val rotatedTiles = afterPlay.board.placedTiles.values.associate { pt ->
            val nc = Coord(h - 1 - pt.coord.y, pt.coord.x)
            nc to pt.copy(coord = nc)
        }
        val rotatedWipedBoard = afterPlay.board.copy(
            placedTiles = rotatedTiles,
            bonusSquares = emptyMap() // simulates consumed hotspots + wiped squares!
        )
        val rotatedCoordOfC = Coord(h - 1 - center.y, center.x)
        val rotatedInspection = TileInspector.inspectPlayedTile(
            state = afterPlay.copy(board = rotatedWipedBoard),
            coord = rotatedCoordOfC
        )
        assertNotNull("Rotated tile must remain inspectable", rotatedInspection)
        val rotBreakdown = rotatedInspection!!.words.single()
        assertEquals("CAT", rotBreakdown.word)
        assertEquals(8, rotBreakdown.letterSum)
        assertEquals(3, rotBreakdown.wordMultiplier)
        assertEquals(24, rotBreakdown.totalWordScore)
        assertEquals(2, rotBreakdown.letterParts[0].letterMultiplier)
        assertEquals(6, rotBreakdown.letterParts[0].effectivePoints)
        assertEquals(3, rotBreakdown.letterParts[2].wordMultiplierOnSquare)

        // Scenario B: Growing Board +1 ring expansion (tiles shift +1,+1 AND old center coord now has a bogus 3L!)
        val expandedTiles = afterPlay.board.placedTiles.values.associate { pt ->
            val nc = Coord(pt.coord.x + 1, pt.coord.y + 1)
            nc to pt.copy(coord = nc)
        }
        val expandedBoard = afterPlay.board.copy(
            width = w + 2,
            height = h + 2,
            placedTiles = expandedTiles,
            bonusSquares = mapOf(center to BonusSquareType.TRIPLE_LETTER) // completely unrelated bonus at old coord!
        )
        val expandedCoordOfC = Coord(center.x + 1, center.y + 1)
        val expandedInspection = TileInspector.inspectPlayedTile(
            state = afterPlay.copy(board = expandedBoard),
            coord = expandedCoordOfC
        )
        assertNotNull("Expanded-board tile must remain inspectable", expandedInspection)
        val expBreakdown = expandedInspection!!.words.single()
        assertEquals(8, expBreakdown.letterSum)
        assertEquals(3, expBreakdown.wordMultiplier)
        assertEquals(24, expBreakdown.totalWordScore)
        assertEquals(2, expBreakdown.letterParts[0].letterMultiplier)

        // Scenario C: Legacy snapshot with bonusApplied == null still falls back to board.bonusAt(c)
        val legacyHistory = afterPlay.turnHistory.map { rec ->
            rec.copy(
                formedWords = rec.formedWords.map { fw ->
                    fw.copy(tileSnapshots = fw.tileSnapshots.map { it.copy(bonusApplied = null) })
                }
            )
        }
        val legacyInspection = TileInspector.inspectPlayedTile(
            state = afterPlay.copy(turnHistory = legacyHistory),
            coord = center
        )
        assertNotNull(legacyInspection)
        assertEquals(8, legacyInspection!!.words.single().letterSum)
        assertEquals(3, legacyInspection.words.single().wordMultiplier)
    }

    // -------------------------------------------------------------------------
    // 10. Non-Shifty Modes Strip Stale shiftyIntervalTurns Configuration
    // -------------------------------------------------------------------------

    @Test
    fun nonShiftyModes_stripStaleShiftyIntervalTurns() {
        val lex = testLexicon()
        val staleShiftyRules = Ruleset.classic().copy(shiftyIntervalTurns = 3)
        assertTrue(staleShiftyRules.isShiftyMode)

        val gbSession = GrowingBoardEngine.startSession(
            sessionId = "gb-no-shifty",
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = staleShiftyRules,
            seats = listOf(PlayerSeat(0, "p0", "Human", PlayerKind.HUMAN)),
            lexicon = lex,
            rng = Random(21)
        )
        assertEquals(0, gbSession.ruleset.shiftyIntervalTurns)
        assertFalse(gbSession.ruleset.isShiftyMode)

        val ffaBotSession = FreeForAllEngine.startSession(
            sessionId = "ffa-bot-no-shifty",
            baseRuleset = staleShiftyRules,
            humanName = "Human",
            botCount = 1,
            aiTier = 5,
            rng = Random(22)
        )
        assertEquals(0, ffaBotSession.ruleset.shiftyIntervalTurns)
        assertFalse(ffaBotSession.ruleset.isShiftyMode)

        val ffaMpSession = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa-mp-no-shifty",
            baseRuleset = staleShiftyRules,
            humanPlayers = listOf("u0" to "Alice", "u1" to "Bob"),
            rng = Random(23)
        )
        assertEquals(0, ffaMpSession.ruleset.shiftyIntervalTurns)
        assertFalse(ffaMpSession.ruleset.isShiftyMode)

        val dupSession = DuplicateMatchEngine.startSession(
            sessionId = "dup-no-shifty",
            ruleset = staleShiftyRules,
            aiTier = 5,
            rng = Random(24)
        )
        assertEquals(0, dupSession.ruleset.shiftyIntervalTurns)
        assertFalse(dupSession.ruleset.isShiftyMode)
    }

    // -------------------------------------------------------------------------
    // 11. Duplicate Mode Word Inspection & Shifty Mode Replay Reconstruction
    // -------------------------------------------------------------------------

    @Test
    fun duplicateMode_recordsMasterTurnHistoryForTileInspection() {
        val lex = testLexicon()
        val rack = listOf(
            Tile(901, "C", 3), Tile(902, "A", 1), Tile(903, "T", 1),
            Tile(904, "U", 1), Tile(905, "U", 1), Tile(906, "I", 1), Tile(907, "I", 1)
        )
        val session0 = DuplicateMatchEngine.startSession(
            sessionId = "dup-inspect",
            ruleset = Ruleset.classic(),
            aiTier = 1,
            rng = Random(31)
        ).copy(sharedRack = rack)
        val center = Coord(session0.board.width / 2, session0.board.height / 2)
        val play = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(center, 901),
                TilePlacementInput(Coord(center.x + 1, center.y), 902),
                TilePlacementInput(Coord(center.x + 2, center.y), 903)
            )
        )
        val (session1, _) = DuplicateMatchEngine.resolveRound(session0, play, lex, rng = Random(32))
        assertEquals(1, session1.turnHistory.size)
        val placedCoord = session1.board.placedTiles.keys.first()
        val inspection = TileInspector.inspectPlayedTile(
            DuplicateMatchEngine.asSyntheticMatchState(session1),
            placedCoord
        )
        assertNotNull("Placed tile in Duplicate Mode should be inspectable", inspection)
        assertTrue(
            "Inspection should report at least one formed word with score > 0",
            inspection!!.words.isNotEmpty() && inspection.words.first().totalWordScore > 0
        )
    }

    @Test
    fun shiftyReplay_reconstructsPreShiftAndPostShiftFramesChronologically() {
        val lex = testLexicon()
        val shiftyRules = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9, shiftyIntervalTurns = 2)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(Tile(101, "C", 3), Tile(102, "A", 1), Tile(103, "T", 1))
        val rack1 = listOf(Tile(201, "S", 1), Tile(202, "E", 1))
        val center = Coord(4, 4)
        // Schedule a deterministic RIGHT shift on row 4 right after turn 2!
        val scheduledShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 4,
            direction = ShiftDirection.RIGHT,
            triggerAfterTurnNumber = 2,
            kind = ShiftKind.LINE
        )
        val state0 = MatchState(
            matchId = "shifty-replay-test",
            ruleset = shiftyRules,
            board = MatchEngine.createBoard(shiftyRules),
            seats = seats,
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(0 to rack0, 1 to rack1),
            rackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = 50,
            activeSeatIndex = 0,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS,
            pendingBoardShift = scheduledShift
        )
        // Turn 1: Alice plays CAT on (4,4),(5,4),(6,4) — shift does NOT fire yet!
        val state1 = MatchEngine.applyPlayWords(
            state = state0,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(center, 101),
                    TilePlacementInput(Coord(5, 4), 102),
                    TilePlacementInput(Coord(6, 4), 103)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        assertTrue("Shift must not fire after Turn 1", state1.shiftHistory.isEmpty())
        assertEquals("C", state1.board.tileAt(Coord(4, 4))?.tile?.symbol)

        // Turn 2: Bob plays S at (7,4) forming CATS — triggers RIGHT shift on row 4!
        val state2 = MatchEngine.applyPlayWords(
            state = state1,
            seatIndex = 1,
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 4), 201))),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        assertEquals("Exactly 1 shift should be recorded in shiftHistory", 1, state2.shiftHistory.size)
        assertEquals(2, state2.shiftHistory.single().executedAfterTurnNumber)
        // On final board, C shifted RIGHT from (4,4) to (5,4)
        assertNull(state2.board.tileAt(Coord(4, 4)))
        assertEquals("C", state2.board.tileAt(Coord(5, 4))?.tile?.symbol)

        // Build replay frames with shiftHistory:
        val frames = com.competitivewords.core.engine.MatchReplay.buildFrames(
            finalBoard = state2.board,
            playRecords = state2.turnHistory.filter { it.action is TurnAction.PlayWords },
            seatIndices = listOf(0, 1),
            shiftHistory = state2.shiftHistory
        )
        assertEquals(3, frames.size)
        // Frame 1 (after Turn 1, BEFORE Turn 2 shift): C must be at its TRUE original (4,4), NOT shifted (5,4)!
        assertEquals("C", frames[1].board.tileAt(Coord(4, 4))?.tile?.symbol)
        assertEquals("A", frames[1].board.tileAt(Coord(5, 4))?.tile?.symbol)
        assertEquals("T", frames[1].board.tileAt(Coord(6, 4))?.tile?.symbol)
        assertNull(frames[1].board.tileAt(Coord(7, 4)))
        // Frame 2 (after Turn 2 + shift): must match final shifted board identically!
        assertEquals(state2.board.placedTiles.keys, frames[2].board.placedTiles.keys)
        assertNull(frames[2].board.tileAt(Coord(4, 4)))
        assertEquals("C", frames[2].board.tileAt(Coord(5, 4))?.tile?.symbol)
        assertEquals("S", frames[2].board.tileAt(Coord(8, 4))?.tile?.symbol)
    }

    @Test
    fun duplicateMode_startSessionFromBoardContinuesMidGameWithValidBagAndHistory() {
        val lex = testLexicon()
        val shiftyRules = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9, shiftyIntervalTurns = 3)
        val center = Coord(4, 4)
        val board0 = MatchEngine.createBoard(shiftyRules).withPlacements(
            listOf(
                PlacedTile(center, Tile(1, "C", 3), placedOnTurn = 1),
                PlacedTile(Coord(5, 4), Tile(2, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(6, 4), Tile(3, "T", 1), placedOnTurn = 1)
            )
        )
        val priorRecord = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "human",
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(center, 1),
                    TilePlacementInput(Coord(5, 4), 2),
                    TilePlacementInput(Coord(6, 4), 3)
                )
            ),
            formedWords = listOf(FormedWord("CAT", Axis.HORIZONTAL, listOf(center, Coord(5, 4), Coord(6, 4)), 10)),
            scoreDelta = 10,
            timestampEpochMs = 1L
        )

        val branched = DuplicateMatchEngine.startSessionFromBoard(
            sessionId = "dup-mid-branch",
            ruleset = shiftyRules,
            initialBoard = board0,
            aiTier = 5,
            initialTurnHistory = listOf(priorRecord),
            startingRoundNumber = 2,
            rng = Random(42)
        )
        assertNotNull("Mid-game Duplicate branch should succeed while tiles remain in bag", branched)
        val session0 = branched!!
        assertTrue("Mid-game Duplicate branch must be flagged as an unrated sandbox branch", session0.isSandboxBranch)
        assertFalse("Fresh Duplicate match should not be a sandbox branch", DuplicateMatchEngine.startSession("fresh-dup", shiftyRules, 5, Random(1)).isSandboxBranch)
        assertFalse("Duplicate branch must strip Shifty board shifting", session0.ruleset.isShiftyMode)
        assertEquals(2, session0.roundNumber)
        assertEquals(3, session0.board.placedTiles.size)

        val fullBagCount = com.competitivewords.core.tiles.LanguageRegistry.resolveTileDistribution(session0.ruleset)
            .expandToBagTiles().size
        assertEquals(
            "Remaining bag + shared rack must equal full bag minus already-placed board tiles",
            fullBagCount - 3,
            session0.sharedRack.size + session0.remainingBag.size
        )

        val boardIds = session0.board.placedTiles.values.map { it.tile.id }.toSet()
        val poolIds = (session0.sharedRack + session0.remainingBag).map { it.id }.toSet()
        assertTrue("No dealt/bag tile ID may collide with existing board tile IDs", (boardIds intersect poolIds).isEmpty())

        // Pre-existing board tile from turn 1 remains inspectable via TileInspector
        val preExistingInspection = TileInspector.inspectPlayedTile(
            DuplicateMatchEngine.asSyntheticMatchState(session0),
            center
        )
        assertNotNull("Pre-existing branched board tile should remain inspectable", preExistingInspection)
        assertEquals("CAT", preExistingInspection!!.words.first().word)

        // Playing a follow-up round from the mid-game board advances roundNumber and appends history
        val seededSession = session0.copy(
            sharedRack = listOf(Tile(5001, "S", 1), Tile(5002, "E", 1), Tile(5003, "R", 1))
        )
        val (session1, outcome) = DuplicateMatchEngine.resolveRound(
            session = seededSession,
            humanAction = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 4), 5001))),
            lexicon = lex,
            rng = Random(43)
        )
        assertEquals(3, session1.roundNumber)
        assertTrue("isSandboxBranch flag must persist across resolved rounds", session1.isSandboxBranch)
        assertTrue("Human should score for extending CAT -> CATS", outcome.humanScore > 0)
        assertEquals(2, session1.turnHistory.size)
        assertTrue(
            "Winning Duplicate round-2 play should add new tiles onto the branched board",
            session1.board.placedTiles.size > 3
        )
        val newCoord = session1.board.placedTiles.entries.first { it.value.placedOnTurn == 2 }.key
        assertNotNull(
            "Newly placed round-2 tile on branched board should be inspectable",
            TileInspector.inspectPlayedTile(DuplicateMatchEngine.asSyntheticMatchState(session1), newCoord)
        )
    }

    @Test
    fun shiftyReplay_codecAndHtmlExportPreserveShiftHistory() {
        val lex = testLexicon()
        val shiftyRules = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9, shiftyIntervalTurns = 2)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val scheduledShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 4,
            direction = ShiftDirection.RIGHT,
            triggerAfterTurnNumber = 2,
            kind = ShiftKind.LINE
        )
        val state0 = MatchState(
            matchId = "shifty-export-test",
            ruleset = shiftyRules,
            board = MatchEngine.createBoard(shiftyRules),
            seats = seats,
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(
                0 to listOf(Tile(101, "C", 3), Tile(102, "A", 1), Tile(103, "T", 1)),
                1 to listOf(Tile(201, "S", 1))
            ),
            rackCounts = mapOf(0 to 3, 1 to 1),
            remainingBagCount = 20,
            activeSeatIndex = 0,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS,
            pendingBoardShift = scheduledShift
        )
        val state1 = MatchEngine.applyPlayWords(
            state = state0,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(4, 4), 101),
                    TilePlacementInput(Coord(5, 4), 102),
                    TilePlacementInput(Coord(6, 4), 103)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        val state2 = MatchEngine.applyPlayWords(
            state = state1,
            seatIndex = 1,
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 4), 201))),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        val portable = com.competitivewords.core.util.ReplayCodec.PortableReplay(
            rulesetName = shiftyRules.name,
            boardWidth = state2.board.width,
            boardHeight = state2.board.height,
            topology = state2.board.topology,
            bonusSquares = state2.board.bonusSquares,
            placedTiles = state2.board.placedTiles.values.toList(),
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob"),
            finalScores = state2.scores,
            highestWord = "CATS",
            highestWordScore = 12,
            totalTurns = 2,
            endReason = "Finished",
            playTurnRecords = state2.turnHistory.filter { it.action is TurnAction.PlayWords },
            completedEpochMs = 123456L,
            shiftHistory = state2.shiftHistory
        )

        val encoded = com.competitivewords.core.util.ReplayCodec.encode(portable)
        val decoded = com.competitivewords.core.util.ReplayCodec.decode(encoded)
        assertEquals("ReplayCodec must round-trip shiftHistory", portable.shiftHistory, decoded.shiftHistory)

        val html = com.competitivewords.core.util.ReplayHtmlExporter.exportHtml(decoded, shareCode = encoded)
        // Frame 1 (pre-shift) must contain C at x=4,y=4; Frame 2 (post-shift) must contain C at x=5,y=4
        assertTrue("Shifty HTML export should emit per-frame tiles arrays", html.contains("\"tiles\":["))
        assertTrue("Pre-shift HTML frame should place C at (4,4)", html.contains("{\"x\":4,\"y\":4,\"sym\":\"C\""))
        assertTrue("Post-shift HTML frame should place C at (5,4)", html.contains("{\"x\":5,\"y\":4,\"sym\":\"C\""))
        val htmlFrames = exportedFrameTiles(html)
        assertEquals(3, htmlFrames.size)
        assertTrue("Frame 1 (pre-shift) must hold C at (4,4)", htmlFrames[1].any { it.startsWith("{\"x\":4,\"y\":4,\"sym\":\"C\"") })
        assertFalse("Frame 1 must not hold C at (5,4) yet", htmlFrames[1].any { it.startsWith("{\"x\":5,\"y\":4,\"sym\":\"C\"") })
        assertTrue("Frame 2 (post-shift) must hold C at (5,4)", htmlFrames[2].any { it.startsWith("{\"x\":5,\"y\":4,\"sym\":\"C\"") })
    }

    /** Per-frame tile objects from the exported replay's DATA.frames, in frame order. */
    private fun exportedFrameTiles(html: String): List<List<String>> {
        val framesStart = html.indexOf("\"frames\":[")
        assertTrue("Export must contain a frames array", framesStart >= 0)
        val out = mutableListOf<List<String>>()
        var i = framesStart
        while (true) {
            val t = html.indexOf("\"tiles\":[", i)
            if (t < 0) break
            val start = t + "\"tiles\":[".length
            val end = html.indexOf(']', start)
            val body = html.substring(start, end)
            out += if (body.isEmpty()) emptyList() else body.split("},{").map { if (it.startsWith("{")) it else "{$it" }
            i = end
        }
        return out
    }

    @Test
    fun duplicateMode_stripsStealBlankAndHandlesBlankExchangesDefensively() {
        val lex = testLexicon()
        val stealRules = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9, allowStealBlank = true)

        val fresh = DuplicateMatchEngine.startSession(
            sessionId = "dup-strip-1",
            ruleset = stealRules,
            aiTier = 5,
            rng = Random(11)
        )
        assertFalse("startSession must disable allowStealBlank in Duplicate Mode", fresh.ruleset.allowStealBlank)

        val baseBoard = MatchEngine.createBoard(stealRules).withPlacements(
            listOf(
                PlacedTile(Coord(3, 4), Tile(801, "C", 3), placedOnTurn = 1),
                PlacedTile(Coord(4, 4), Tile(901, "", 0, isBlank = true, assignedBlankSymbol = "A"), placedOnTurn = 1),
                PlacedTile(Coord(5, 4), Tile(802, "T", 1), placedOnTurn = 1)
            )
        )
        val branched = DuplicateMatchEngine.startSessionFromBoard(
            sessionId = "dup-strip-2",
            ruleset = stealRules,
            initialBoard = baseBoard,
            aiTier = 5,
            rng = Random(13)
        )
        assertNotNull(branched)
        assertFalse(
            "startSessionFromBoard must disable allowStealBlank in Duplicate Mode",
            branched!!.ruleset.allowStealBlank
        )

        // Even if a pre-existing DuplicateSession somehow carries allowStealBlank = true,
        // resolveRound must apply blankExchanges cleanly without throwing NoSuchElementException.
        val legacySession = DuplicateMatchEngine.DuplicateSession(
            sessionId = "dup-defensive-blank-steal",
            ruleset = stealRules,
            aiTier = 4,
            board = baseBoard,
            sharedRack = listOf(Tile(101, "A", 1)),
            remainingBag = listOf(Tile(102, "E", 1), Tile(103, "R", 1)),
            roundNumber = 2
        )
        val humanStealMove = TurnAction.PlayWords(
            placements = listOf(TilePlacementInput(Coord(6, 4), 901, assignedBlankSymbol = "S")),
            blankExchanges = listOf(BlankExchange(Coord(4, 4), 101))
        )
        val (nextSession, outcome) = DuplicateMatchEngine.resolveRound(
            session = legacySession,
            humanAction = humanStealMove,
            lexicon = lex,
            rng = Random(17)
        )
        assertTrue("Human blank-steal play CATS should score points", outcome.humanScore > 0)
        assertTrue("Human formed words should include CATS", outcome.humanWords.contains("CATS"))
        assertEquals("HUMAN", outcome.masterWinner)
        assertEquals(
            "Swapped non-blank A should replace the stolen blank at (4,4)",
            101,
            nextSession.board.tileAt(Coord(4, 4))?.tile?.id
        )
        assertEquals(
            "Stolen blank should be placed at (6,4) assigned as S",
            901,
            nextSession.board.tileAt(Coord(6, 4))?.tile?.id
        )
        assertEquals("S", nextSession.board.tileAt(Coord(6, 4))?.tile?.effectiveSymbol)
        assertTrue(
            "Swapped-out rack tile 101 must not remain in sharedRack",
            nextSession.sharedRack.none { it.id == 101 }
        )
    }

    @Test
    fun upheldChallenge_revertsShiftyBoardShiftAndStealBlankAtomically() {
        val lex = testLexicon()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )

        // 1. Shifty Mode + DOUBLE_CHALLENGE: invalid play triggers line shift; upheld challenge restores full pre-play state.
        val shiftyRules = Ruleset.classic().copy(
            boardWidth = 9,
            boardHeight = 9,
            shiftyIntervalTurns = 2,
            challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE
        )
        val scheduledShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 4,
            direction = ShiftDirection.RIGHT,
            triggerAfterTurnNumber = 2,
            kind = ShiftKind.LINE
        )
        val state0 = MatchState(
            matchId = "challenge-shifty-rollback",
            ruleset = shiftyRules,
            board = MatchEngine.createBoard(shiftyRules),
            seats = seats,
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(
                0 to listOf(Tile(101, "C", 3), Tile(102, "A", 1), Tile(103, "T", 1)),
                1 to listOf(Tile(201, "Z", 10), Tile(202, "E", 1))
            ),
            rackCounts = mapOf(0 to 3, 1 to 2),
            remainingBagCount = 15,
            activeSeatIndex = 0,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS,
            pendingBoardShift = scheduledShift
        )
        val state1 = MatchEngine.applyPlayWords(
            state = state0,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(4, 4), 101),
                    TilePlacementInput(Coord(5, 4), 102),
                    TilePlacementInput(Coord(6, 4), 103)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        val drawnReplacement = listOf(Tile(301, "R", 1))
        val state2 = MatchEngine.applyPlayWords(
            state = state1,
            seatIndex = 1,
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 4), 201))),
            lexicon = lex,
            drawnReplacementTiles = drawnReplacement
        )
        assertEquals(
            "Shifty shift should stay deferred while pendingChallenge is open",
            0,
            state2.shiftHistory.size
        )
        assertEquals("Z should be at (7,4) pending challenge", 201, state2.board.tileAt(Coord(7, 4))?.tile?.id)

        // Also simulate a post-play board shift already applied on state2 to prove PendingChallenge
        // snapshot fields roll back shifted board + shiftHistory atomically as well.
        val (shiftedBoard, executedShift) = com.competitivewords.core.engine.ShiftyBoardEngine.applyShift(
            board = state2.board,
            shift = scheduledShift,
            executedAfterTurnNumber = 2
        )
        val state2WithShift = state2.copy(
            board = shiftedBoard,
            lastBoardShift = executedShift,
            shiftHistory = listOf(executedShift),
            pendingBoardShift = scheduledShift.copy(triggerAfterTurnNumber = 4)
        )
        assertEquals("Z should have shifted right to (8,4)", 201, state2WithShift.board.tileAt(Coord(8, 4))?.tile?.id)

        val shiftyOutcome = MatchEngine.applyChallenge(
            state = state2WithShift,
            challengerSeatIndex = 0,
            lexicon = lex
        )
        assertTrue("Challenge against CATZ must be upheld", shiftyOutcome.upheld)
        assertEquals(listOf("CATZ"), shiftyOutcome.invalidWords)
        assertEquals("Board must revert completely to pre-turn-2 snapshot", state1.board, shiftyOutcome.newState.board)
        assertTrue("Shifty shiftHistory must revert to empty", shiftyOutcome.newState.shiftHistory.isEmpty())
        assertEquals("pendingBoardShift must revert", scheduledShift, shiftyOutcome.newState.pendingBoardShift)
        assertNull("lastBoardShift must revert to null", shiftyOutcome.newState.lastBoardShift)
        assertEquals("Mover rack must revert to pre-play rack", state1.racks[1], shiftyOutcome.newState.racks[1])
        assertEquals("Mover score must revert to 0", 0, shiftyOutcome.newState.scores[1])
        assertEquals("Bag count must include returned drawn tile", state1.remainingBagCount, shiftyOutcome.newState.remainingBagCount)

        // 2. Steal-the-Blank + DOUBLE_CHALLENGE: invalid play steals board blank; upheld challenge restores blank on board & tile in rack.
        val stealRules = Ruleset.classic().copy(
            boardWidth = 9,
            boardHeight = 9,
            allowStealBlank = true,
            challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE
        )
        val preStealBoard = MatchEngine.createBoard(stealRules).withPlacements(
            listOf(
                PlacedTile(Coord(3, 4), Tile(801, "C", 3), placedOnTurn = 1),
                PlacedTile(Coord(4, 4), Tile(901, "", 0, isBlank = true, assignedBlankSymbol = "A"), placedOnTurn = 1),
                PlacedTile(Coord(5, 4), Tile(802, "T", 1), placedOnTurn = 1)
            )
        )
        val preStealState = MatchState(
            matchId = "challenge-steal-blank-rollback",
            ruleset = stealRules,
            board = preStealBoard,
            seats = seats,
            scores = mapOf(0 to 10, 1 to 0),
            racks = mapOf(
                0 to listOf(Tile(104, "E", 1)),
                1 to listOf(Tile(201, "A", 1), Tile(202, "E", 1))
            ),
            rackCounts = mapOf(0 to 1, 1 to 2),
            remainingBagCount = 12,
            activeSeatIndex = 1,
            turnNumber = 2,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )
        val afterSteal = MatchEngine.applyPlayWords(
            state = preStealState,
            seatIndex = 1,
            action = TurnAction.PlayWords(
                placements = listOf(TilePlacementInput(Coord(6, 4), 901, assignedBlankSymbol = "Z")),
                blankExchanges = listOf(BlankExchange(Coord(4, 4), 201))
            ),
            lexicon = lex,
            drawnReplacementTiles = listOf(Tile(302, "R", 1))
        )
        assertEquals("Pre-challenge board should have swapped A at (4,4)", 201, afterSteal.board.tileAt(Coord(4, 4))?.tile?.id)
        assertEquals("Pre-challenge board should have stolen blank at (6,4)", 901, afterSteal.board.tileAt(Coord(6, 4))?.tile?.id)

        val stealOutcome = MatchEngine.applyChallenge(
            state = afterSteal,
            challengerSeatIndex = 0,
            lexicon = lex
        )
        assertTrue("Challenge against blank-steal CATZ must be upheld", stealOutcome.upheld)
        assertEquals("Board must restore stolen blank at (4,4) and clear (6,4)", preStealBoard, stealOutcome.newState.board)
        assertEquals("Mover rack must restore swapped A tile and drop drawn tile", preStealState.racks[1], stealOutcome.newState.racks[1])
        assertEquals("Mover rack count must revert", 2, stealOutcome.newState.rackCounts[1])
        assertEquals("Mover score must revert to 0", 0, stealOutcome.newState.scores[1])
    }

    @Test
    fun messageTurnCodec_unseededSnapshotRoundTripsShiftHistory() {
        val shiftyRules = Ruleset.classic().copy(
            boardWidth = 9,
            boardHeight = 9,
            shiftyIntervalTurns = 2,
            shiftyRingRotationEnabled = true
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val shift1 = ExecutedBoardShift(
            axis = Axis.HORIZONTAL,
            index = 4,
            direction = ShiftDirection.RIGHT,
            executedAfterTurnNumber = 2,
            kind = ShiftKind.LINE
        )
        val shift2 = ExecutedBoardShift(
            axis = Axis.HORIZONTAL,
            index = 0,
            direction = ShiftDirection.CLOCKWISE,
            executedAfterTurnNumber = 4,
            kind = ShiftKind.RING,
            ringMinX = 2,
            ringMinY = 2,
            ringSize = 5
        )
        val state = MatchState(
            matchId = "unseeded-shifty-msg-test",
            ruleset = shiftyRules,
            board = MatchEngine.createBoard(shiftyRules).withPlacements(
                listOf(
                    PlacedTile(Coord(4, 4), Tile(101, "C", 3), placedOnTurn = 1),
                    PlacedTile(Coord(5, 4), Tile(102, "A", 1), placedOnTurn = 1),
                    PlacedTile(Coord(6, 4), Tile(103, "T", 1), placedOnTurn = 1)
                )
            ),
            seats = seats,
            scores = mapOf(0 to 12, 1 to 8),
            racks = mapOf(
                0 to listOf(Tile(104, "E", 1)),
                1 to listOf(Tile(105, "S", 1))
            ),
            rackCounts = mapOf(0 to 1, 1 to 1),
            remainingBagCount = 2,
            activeSeatIndex = 0,
            turnNumber = 5,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS,
            bagSeed = null,
            pendingBoardShift = ScheduledBoardShift(
                axis = Axis.VERTICAL,
                index = 3,
                direction = ShiftDirection.DOWN,
                triggerAfterTurnNumber = 6,
                kind = ShiftKind.LINE
            ),
            lastBoardShift = shift2,
            shiftHistory = listOf(shift1, shift2)
        )
        val bag = listOf(Tile(201, "R", 1), Tile(202, "N", 1))

        val encodedV3 = com.competitivewords.core.util.MessageTurnCodec.encode(state, bag)
        val decodedV3 = com.competitivewords.core.util.MessageTurnCodec.decode(encodedV3)
        assertEquals(
            "CWT3 unseeded snapshot must preserve full shiftHistory",
            state.shiftHistory,
            decodedV3.state.shiftHistory
        )
        assertEquals(
            "CWT3 unseeded snapshot must preserve lastBoardShift",
            state.lastBoardShift,
            decodedV3.state.lastBoardShift
        )

        val encodedV2 = com.competitivewords.core.util.MessageTurnCodec.encodeV2(state, bag)
        val decodedV2 = com.competitivewords.core.util.MessageTurnCodec.decode(encodedV2)
        assertEquals(
            "CWT2 snapshot must preserve full shiftHistory",
            state.shiftHistory,
            decodedV2.state.shiftHistory
        )
    }

    @Test
    fun messageTurnCodec_preservesPendingChallengeAndBlankExchangesAcrossRoundTrip() {
        val lex = testLexicon()
        val rules = Ruleset.classic().copy(
            boardWidth = 9,
            boardHeight = 9,
            allowStealBlank = true,
            challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val preBoard = MatchEngine.createBoard(rules).withPlacements(
            listOf(
                PlacedTile(Coord(3, 4), Tile(801, "C", 3), placedOnTurn = 1),
                PlacedTile(Coord(4, 4), Tile(901, "", 0, isBlank = true, assignedBlankSymbol = "A"), placedOnTurn = 1),
                PlacedTile(Coord(5, 4), Tile(802, "T", 1), placedOnTurn = 1)
            )
        )
        val preState = MatchState(
            matchId = "msg-challenge-blank-test",
            ruleset = rules,
            board = preBoard,
            seats = seats,
            scores = mapOf(0 to 10, 1 to 0),
            racks = mapOf(
                0 to listOf(Tile(104, "E", 1)),
                1 to listOf(Tile(201, "A", 1), Tile(202, "E", 1))
            ),
            rackCounts = mapOf(0 to 1, 1 to 2),
            remainingBagCount = 2,
            activeSeatIndex = 1,
            turnNumber = 2,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS,
            bagSeed = 424242L
        )
        val afterBluff = MatchEngine.applyPlayWords(
            state = preState,
            seatIndex = 1,
            action = TurnAction.PlayWords(
                placements = listOf(TilePlacementInput(Coord(6, 4), 901, assignedBlankSymbol = "Z")),
                blankExchanges = listOf(BlankExchange(Coord(4, 4), 201))
            ),
            lexicon = lex,
            drawnReplacementTiles = listOf(Tile(301, "R", 1))
        )
        val remainingBag = listOf(Tile(302, "N", 1))

        val encodedV3 = com.competitivewords.core.util.MessageTurnCodec.encode(afterBluff, remainingBag)
        val decodedV3 = com.competitivewords.core.util.MessageTurnCodec.decode(encodedV3)
        assertEquals(ChallengePolicy.DOUBLE_CHALLENGE, decodedV3.state.ruleset.challengePolicy)
        val decodedPending = decodedV3.state.pendingChallenge
        assertNotNull("Decoded turn must preserve pendingChallenge", decodedPending)
        assertEquals(afterBluff.pendingChallenge!!.formedWords, decodedPending!!.formedWords)
        assertEquals(afterBluff.pendingChallenge.unverifiedWords, decodedPending.unverifiedWords)
        val decodedPlay = decodedV3.state.turnHistory.last().action as TurnAction.PlayWords
        assertEquals(listOf(BlankExchange(Coord(4, 4), 201)), decodedPlay.blankExchanges)

        // Challenging directly on the decoded message-turn state must uphold and cleanly restore the stolen blank!
        val outcome = MatchEngine.applyChallenge(decodedV3.state, challengerSeatIndex = 0, lexicon = lex)
        assertTrue("Challenge on decoded packet must be upheld", outcome.upheld)
        assertEquals(preBoard, outcome.newState.board)
        assertEquals(preState.racks[1], outcome.newState.racks[1])
        assertEquals(0, outcome.newState.scores[1])
    }

    @Test
    fun shiftyChallengeMode_decliningChallengeWithWordPlayUnstallsOverdueShift() {
        val lex = testLexicon()
        val rules = Ruleset.classic().copy(
            boardWidth = 9,
            boardHeight = 9,
            shiftyIntervalTurns = 2,
            challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val scheduled = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 4,
            direction = ShiftDirection.RIGHT,
            triggerAfterTurnNumber = 2,
            kind = ShiftKind.LINE
        )
        val state0 = MatchState(
            matchId = "shifty-challenge-unstall",
            ruleset = rules,
            board = MatchEngine.createBoard(rules),
            seats = seats,
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(
                0 to listOf(
                    Tile(101, "C", 3), Tile(102, "A", 1), Tile(103, "T", 1),
                    Tile(104, "R", 1), Tile(105, "T", 1), Tile(106, "Z", 10)
                ),
                1 to listOf(Tile(201, "S", 1), Tile(202, "E", 1))
            ),
            rackCounts = mapOf(0 to 6, 1 to 2),
            remainingBagCount = 20,
            activeSeatIndex = 0,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS,
            pendingBoardShift = scheduled
        )
        // Turn 1: Alice plays CAT at (4,4)..(6,4)
        val state1 = MatchEngine.applyPlayWords(
            state = state0,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(4, 4), 101),
                    TilePlacementInput(Coord(5, 4), 102),
                    TilePlacementInput(Coord(6, 4), 103)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        // Turn 2: Bob plays S at (7,4) -> CATS. Shift is due after turn 2, but deferred while challenge is open.
        val state2 = MatchEngine.applyPlayWords(
            state = state1,
            seatIndex = 1,
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 4), 201))),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        assertNotNull(state2.pendingChallenge)
        assertTrue("Shift stays deferred while Turn 2 is open to challenge", state2.shiftHistory.isEmpty())

        // Turn 3 (Branch A): Alice declines challenge and plays valid vertical ART from A(5,4) down to (5,5),(5,6).
        // Bob's Turn 2 is now accepted, so the overdue shift must execute immediately instead of stalling!
        val state3Valid = MatchEngine.applyPlayWords(
            state = state2,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(5, 5), 104),
                    TilePlacementInput(Coord(5, 6), 105)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        assertEquals("Overdue shift from accepted Turn 2 must execute on Turn 3", 1, state3Valid.shiftHistory.size)
        assertNotNull("lastBoardShift must be populated", state3Valid.lastBoardShift)
        assertEquals("C at (4,4) should have shifted right to (5,4)", 101, state3Valid.board.tileAt(Coord(5, 4))?.tile?.id)

        // Turn 3 (Branch B): Alice declines challenge and bluffs AZ at (5,5). Overdue shift fires; Bob challenges & wins.
        // Alice's invalid Z is retracted, AND Bob's already-accepted Turn 2 shift still applies cleanly on Turn 2's board.
        val state3Bluff = MatchEngine.applyPlayWords(
            state = state2,
            seatIndex = 0,
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(5, 5), 106))),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        assertEquals(1, state3Bluff.shiftHistory.size)
        val bluffOutcome = MatchEngine.applyChallenge(state3Bluff, challengerSeatIndex = 1, lexicon = lex)
        assertTrue("Bluff AZ must be upheld", bluffOutcome.upheld)
        assertNull("Retracted Z at (5,5) must be removed", bluffOutcome.newState.board.tileAt(Coord(5, 5)))
        assertEquals("Accepted Turn 2 shift should remain executed after Turn 3 bluff rollback", 1, bluffOutcome.newState.shiftHistory.size)
        assertEquals("C at (4,4) should have shifted to (5,4)", 101, bluffOutcome.newState.board.tileAt(Coord(5, 4))?.tile?.id)
    }

    @Test
    fun replayCodecAndMatchReplay_preserveBlankExchangesAndOriginalBlankLetter() {
        val lex = testLexicon()
        val rules = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9, allowStealBlank = true)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val state0 = MatchState(
            matchId = "replay-blank-steal-test",
            ruleset = rules,
            board = MatchEngine.createBoard(rules),
            seats = seats,
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(
                0 to listOf(
                    Tile(101, "C", 3),
                    Tile(901, "", 0, isBlank = true),
                    Tile(103, "T", 1)
                ),
                1 to listOf(Tile(201, "A", 1))
            ),
            rackCounts = mapOf(0 to 3, 1 to 1),
            remainingBagCount = 10,
            activeSeatIndex = 0,
            turnNumber = 1,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )
        // Turn 1: Alice plays C + Blank("A") + T = CAT
        val state1 = MatchEngine.applyPlayWords(
            state = state0,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(4, 4), 101),
                    TilePlacementInput(Coord(5, 4), 901, assignedBlankSymbol = "A"),
                    TilePlacementInput(Coord(6, 4), 103)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        // Turn 2: Bob steals Blank 901 from (5,4) using real A(201) and plays Blank 901 as "S" at (7,4) = CATS
        val state2 = MatchEngine.applyPlayWords(
            state = state1,
            seatIndex = 1,
            action = TurnAction.PlayWords(
                placements = listOf(TilePlacementInput(Coord(7, 4), 901, assignedBlankSymbol = "S")),
                blankExchanges = listOf(BlankExchange(Coord(5, 4), 201))
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )

        val portable = com.competitivewords.core.util.ReplayCodec.PortableReplay(
            rulesetName = rules.name,
            boardWidth = state2.board.width,
            boardHeight = state2.board.height,
            topology = state2.board.topology,
            bonusSquares = state2.board.bonusSquares,
            placedTiles = state2.board.placedTiles.values.toList(),
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob"),
            finalScores = state2.scores,
            highestWord = "CATS",
            highestWordScore = 10,
            totalTurns = 2,
            endReason = "Finished",
            playTurnRecords = state2.turnHistory.filter { it.action is TurnAction.PlayWords },
            completedEpochMs = 999999L
        )
        val encoded = com.competitivewords.core.util.ReplayCodec.encode(portable)
        val decoded = com.competitivewords.core.util.ReplayCodec.decode(encoded)

        val decodedTurn2Play = decoded.playTurnRecords[1].action as TurnAction.PlayWords
        assertEquals(
            "ReplayCodec must round-trip blankExchanges",
            listOf(BlankExchange(Coord(5, 4), 201)),
            decodedTurn2Play.blankExchanges
        )

        val frames = com.competitivewords.core.engine.MatchReplay.buildFrames(
            finalBoard = decoded.toFinalBoard(),
            playRecords = decoded.playTurnRecords,
            seatIndices = listOf(0, 1)
        )
        assertEquals(3, frames.size)
        // Frame 1 (after Turn 1): (5,4) must be Blank 901 assigned "A" (NOT final "S"!), (7,4) empty
        val frame1Tile = frames[1].board.tileAt(Coord(5, 4))?.tile
        assertNotNull(frame1Tile)
        assertTrue("Turn 1 tile at (5,4) must be the original blank", frame1Tile!!.isBlank)
        assertEquals("Turn 1 blank must show original letter A, not later stolen letter S", "A", frame1Tile.effectiveSymbol)
        assertNull("Turn 1 board must not yet have tile at (7,4)", frames[1].board.tileAt(Coord(7, 4)))

        // Frame 2 (after Turn 2): (5,4) is now real non-blank A(201), (7,4) is stolen Blank 901 assigned "S"
        val frame2Swapped = frames[2].board.tileAt(Coord(5, 4))?.tile
        val frame2Stolen = frames[2].board.tileAt(Coord(7, 4))?.tile
        assertNotNull(frame2Swapped)
        assertFalse("Turn 2 tile at (5,4) must be non-blank replacement A", frame2Swapped!!.isBlank)
        assertEquals("A", frame2Swapped.effectiveSymbol)
        assertNotNull(frame2Stolen)
        assertTrue("Turn 2 tile at (7,4) must be the stolen blank", frame2Stolen!!.isBlank)
        assertEquals("S", frame2Stolen.effectiveSymbol)

        // HTML export must emit per-frame tiles for Steal-the-Blank games too
        val html = com.competitivewords.core.util.ReplayHtmlExporter.exportHtml(decoded, shareCode = encoded)
        assertTrue("HTML export must include per-frame tiles when blankExchanges occur", html.contains("\"tiles\":["))
        val htmlFrames = exportedFrameTiles(html)
        assertEquals(3, htmlFrames.size)
        assertTrue("HTML Frame 1 must show blank A at (5,4)", htmlFrames[1].any { it.startsWith("{\"x\":5,\"y\":4,\"sym\":\"A\",\"pts\":0,\"blank\":true") })
        assertTrue("HTML Frame 1 must not yet hold (7,4)", htmlFrames[1].none { it.startsWith("{\"x\":7,\"y\":4,") })
        assertTrue("HTML Frame 2 must show real A at (5,4)", htmlFrames[2].any { it.startsWith("{\"x\":5,\"y\":4,\"sym\":\"A\",\"pts\":1,\"blank\":false") })
        assertTrue("HTML Frame 2 must show stolen blank S at (7,4)", htmlFrames[2].any { it.startsWith("{\"x\":7,\"y\":4,\"sym\":\"S\",\"pts\":0,\"blank\":true") })
    }
}


