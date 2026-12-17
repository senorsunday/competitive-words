package com.competitivewords.core

import com.competitivewords.core.engine.ClearBagSolitaireEngine
import com.competitivewords.core.engine.DailyBoardClearEngine
import com.competitivewords.core.engine.DailyBridgeEngine
import com.competitivewords.core.engine.SpecialModesEngine
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind
import com.competitivewords.core.engine.SpeedBlitzEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.CrosswordExporter
import org.junit.Assert.*
import org.junit.Test

class NewModesAndCrosswordTest {

    private val testRef = CoreTestFixtures.DEFAULT_LEXICON_REF

    private val sharedLexicon: CompositeLexicon by lazy {
        CoreTestFixtures.lexicon(
            listOf(
                "CAT", "CATS", "AT", "TO", "TOP", "TOPS", "POT", "POTS", "STOP",
                "STAR", "STARS", "ART", "ARTS", "RAT", "RATS", "TAR", "TARS",
                "CAR", "CARS", "ARC", "ARE", "EAR", "ERA", "ATE", "EAT", "TEA",
                "SEA", "SEAT", "EAST", "STONE", "TONE", "ONE", "NET", "TEN",
                "NOTE", "NOTES", "SET", "SAT", "SIT", "IT", "IS", "IN", "ON",
                "NO", "SO", "OR", "AS", "AN", "AM", "DO", "DOG", "DOGS", "GOD",
                "BRIDGE", "RIVER", "WATER", "EARTH", "LIGHT", "TRAIN", "TRAINS",
                "RAIN", "RAINS", "PAIN", "PAINT", "PART", "PARTS", "TRAP", "TRAPS",
                "RATE", "RATES", "LATE", "TALE", "TALES", "SALE", "SALT", "LAST",
                "FAST", "CAST", "PAST", "MAST", "VAST", "WEST", "NORTH", "SOUTH",
                "WORD", "WORDS", "GAME", "GAMES", "PLAY", "PLAYS", "TILE", "TILES",
                "BOARD", "SCORE", "CROWN", "BOMB", "DRAFT", "TEAM", "COOP", "LAND"
            ),
            splitDigraphs = false
        )
    }

    private fun testLexicon(): CompositeLexicon = sharedLexicon

    private fun makeBoard(size: Int, tiles: Map<Coord, PlacedTile>): Board =
        CoreTestFixtures.makeBoard(size = size, tiles = tiles)

    private fun twoHumanSeats(): List<PlayerSeat> = CoreTestFixtures.twoHumanSeats()

    private fun humanVsBotSeats(): List<PlayerSeat> = CoreTestFixtures.humanVsBotSeats()

    // ==================== 1. Crossword Exporter with Hints ====================

    @Test
    fun crosswordReversedEntriesAreNumberedAndSolvedFromTheirFarEnd() {
        // The board reads T-A-C across and C-O-D down; the plays were reversed CAT and DOC.
        val placed = mutableMapOf<Coord, PlacedTile>()
        fun put(x: Int, y: Int, id: Int, sym: String) { placed[Coord(x, y)] = PlacedTile(Coord(x, y), Tile(id, sym, 1), 1) }
        put(5, 7, 1, "T"); put(6, 7, 2, "A"); put(7, 7, 3, "C"); put(7, 8, 4, "O"); put(7, 9, 5, "D")
        val records = listOf(
            TurnRecord(1, 0, "p1", TurnAction.PlayWords(emptyList()),
                listOf(FormedWord("CAT", Axis.HORIZONTAL, emptyList(), score = 5, isReversed = true)), 5, 1L),
            TurnRecord(2, 1, "p2", TurnAction.PlayWords(emptyList()),
                listOf(FormedWord("DOC", Axis.VERTICAL, emptyList(), score = 4, isReversed = true)), 4, 2L)
        )
        val puzzle = CrosswordExporter.buildFromBoard("Rev", makeBoard(15, placed), records)
        val across = puzzle.acrossEntries.single()
        val down = puzzle.downEntries.single()
        assertEquals("CAT", across.word)
        assertTrue(across.reversed)
        assertEquals(listOf(Coord(2, 0), Coord(1, 0), Coord(0, 0)), across.coords)
        assertEquals(Coord(2, 0), across.start)
        assertEquals("DOC", down.word)
        assertEquals(listOf(Coord(2, 2), Coord(2, 1), Coord(2, 0)), down.coords)
        assertEquals(mapOf(Coord(2, 0) to 1, Coord(2, 2) to 2), puzzle.cellNumbers)
        assertEquals(1, across.number)
        assertEquals(2, down.number)
        // Each answer's first letter sits on its first solving square.
        assertEquals("C", puzzle.cellLetters[across.coords.first()])
        assertEquals("D", puzzle.cellLetters[down.coords.first()])
        val html = CrosswordExporter.exportInteractiveHtml(puzzle)
        assertTrue(html.contains("\"c\":[[2,0],[1,0],[0,0]]"))
        val text = CrosswordExporter.formatPlainText(puzzle)
        assertTrue(text.contains("1. ← "))
        assertTrue(text.contains("2. ↑ "))
    }

    @Test
    fun crosswordExporter_extractsNumberedEntriesHintsAndHtml() {
        val placed = mutableMapOf<Coord, PlacedTile>()
        "STAR".forEachIndexed { idx, ch ->
            val c = Coord(5 + idx, 7)
            placed[c] = PlacedTile(c, Tile(idx + 1, ch.toString(), 1), placedOnTurn = 1)
        }
        placed[Coord(6, 8)] = PlacedTile(Coord(6, 8), Tile(10, "O", 1), placedOnTurn = 2)
        placed[Coord(6, 9)] = PlacedTile(Coord(6, 9), Tile(11, "P", 3), placedOnTurn = 2)
        val board = makeBoard(15, placed)

        val turnRecords = listOf(
            TurnRecord(
                turnNumber = 1,
                seatIndex = 0,
                playerId = "p1",
                action = TurnAction.PlayWords(emptyList()),
                formedWords = listOf(FormedWord("STAR", Axis.HORIZONTAL, emptyList(), score = 24)),
                scoreDelta = 24,
                timestampEpochMs = 1_000L
            ),
            TurnRecord(
                turnNumber = 2,
                seatIndex = 1,
                playerId = "p2",
                action = TurnAction.PlayWords(emptyList()),
                formedWords = listOf(FormedWord("TOP", Axis.VERTICAL, emptyList(), score = 15)),
                scoreDelta = 15,
                timestampEpochMs = 2_000L
            )
        )
        val puzzle = CrosswordExporter.buildFromBoard(
            finalBoard = board,
            title = "Sample Match",
            playTurnRecords = turnRecords,
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob")
        )
        assertNotNull(puzzle)
        assertEquals(4, puzzle.width)
        assertEquals(3, puzzle.height)
        assertEquals(1, puzzle.acrossEntries.size)
        assertEquals(1, puzzle.downEntries.size)
        assertEquals("STAR", puzzle.acrossEntries.first().word)
        assertEquals("TOP", puzzle.downEntries.first().word)

        val across = puzzle.acrossEntries.first()
        val down = puzzle.downEntries.first()
        val smart = across.hintFor(CrosswordExporter.HintStyle.SMART_CLUES)
        val downSmart = down.hintFor(CrosswordExporter.HintStyle.SMART_CLUES)
        val anagram = across.hintFor(CrosswordExporter.HintStyle.ANAGRAM)
        val firstLetter = across.hintFor(CrosswordExporter.HintStyle.FIRST_LETTER)
        val lengthOnly = across.hintFor(CrosswordExporter.HintStyle.LENGTH_ONLY)
        assertTrue(smart.isNotBlank())
        assertTrue(downSmart.isNotBlank())
        // Automatic crossword clues must be real clues, never match history!
        assertFalse("Smart clue must not contain player name", smart.contains("Alice"))
        assertFalse("Smart clue must not contain turn number", smart.contains("Turn 1"))
        assertFalse("Smart clue must not contain score points", smart.contains("pts"))
        assertFalse("Down clue must not contain player name", downSmart.contains("Bob"))
        assertTrue("STAR should get a real clue mentioning sky/sun", smart.contains("sky", ignoreCase = true) || smart.contains("sun", ignoreCase = true))
        assertTrue(anagram.isNotBlank())
        assertTrue(firstLetter.contains("S"))
        assertTrue(lengthOnly.contains("4"))

        // Inflected words derive genuine clues automatically, and sanitizer masks the answer word
        val pluralClue = com.competitivewords.core.util.CrosswordClueGenerator.generateOfflineClue("STARS")
        assertTrue(pluralClue.contains("Plural", ignoreCase = true))
        val sanitized = com.competitivewords.core.util.CrosswordClueGenerator.sanitizeDefinitionAsClue(
            word = "BRIDGE",
            rawDefinition = "A bridge built across a river valley.",
            partOfSpeech = "noun"
        )
        assertNotNull(sanitized)
        assertFalse("Sanitized clue must redact the answer word", sanitized!!.contains("bridge", ignoreCase = true))
        assertTrue(sanitized.contains("____"))

        val custom = across.hintFor(
            CrosswordExporter.HintStyle.SMART_CLUES,
            mapOf(across.entryId() to "Shining celestial body")
        )
        assertEquals("Shining celestial body", custom)

        val text = CrosswordExporter.formatPlainText(
            puzzle = puzzle,
            hintStyle = CrosswordExporter.HintStyle.SMART_CLUES,
            includeAnswerKey = true
        )
        assertTrue(text.contains("ACROSS"))
        assertTrue(text.contains("DOWN"))
        assertTrue(text.contains("STAR"))
        assertTrue(text.contains("TOP"))

        val html = CrosswordExporter.exportInteractiveHtml(
            puzzle = puzzle,
            hintStyle = CrosswordExporter.HintStyle.FIRST_LETTER
        )
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("STAR"))
        assertTrue(html.contains("TOP"))
    }

    // ==================== 2. Daily Bridge ====================

    @Test
    fun dailyBridge_deterministicGenerationAndResetAndSwap() {
        val lex = testLexicon()
        val s1 = DailyBridgeEngine.generateDaily("2026-12-13", "en", lex, listOf(testRef))
        val s2 = DailyBridgeEngine.generateDaily("2026-12-13", "en", lex, listOf(testRef))
        assertEquals(s1.northAnchorWord, s2.northAnchorWord)
        assertEquals(s1.southAnchorWord, s2.southAnchorWord)
        assertEquals(s1.rack.map { it.symbol }, s2.rack.map { it.symbol })
        assertEquals(DailyBridgeEngine.BOARD_SIZE, s1.matchState.board.width)
        assertEquals(DailyBridgeEngine.INITIAL_SWAPS, s1.swapsRemaining)
        assertFalse(s1.isConnected)
        assertTrue(s1.northAnchorCoords.isNotEmpty())
        assertTrue(s1.southAnchorCoords.isNotEmpty())

        val selectedId = s1.rack.first().id
        val firstPoolId = s1.remainingPool.first().id
        val swapped = DailyBridgeEngine.swapTiles(s1, listOf(selectedId))
        assertEquals(s1.swapsRemaining - 1, swapped.swapsRemaining)
        // The selected tile goes to the pool and the first pool tile comes to the rack (by ID).
        assertFalse(swapped.rack.any { it.id == selectedId })
        assertTrue(swapped.rack.any { it.id == firstPoolId })
        assertTrue(swapped.remainingPool.any { it.id == selectedId })

        val reset = DailyBridgeEngine.resetSession(swapped)
        assertEquals(DailyBridgeEngine.INITIAL_SWAPS, reset.swapsRemaining)
        assertEquals(s1.rack.map { it.id }, reset.rack.map { it.id })
        assertEquals(s1.remainingPool.map { it.id }, reset.remainingPool.map { it.id })
    }

    @Test
    fun dailyBridge_bfsDetectsConnectionAcrossBoard() {
        val north = setOf(Coord(5, 1))
        val south = setOf(Coord(5, 9))
        val baseTiles = mutableMapOf(
            Coord(5, 1) to PlacedTile(Coord(5, 1), Tile(1, "A", 1), placedOnTurn = 0),
            Coord(5, 9) to PlacedTile(Coord(5, 9), Tile(2, "B", 1), placedOnTurn = 0)
        )
        assertFalse(DailyBridgeEngine.isBridgeConnected(makeBoard(11, baseTiles), north, south))

        for (y in 2..8) {
            baseTiles[Coord(5, y)] = PlacedTile(Coord(5, y), Tile(10 + y, "C", 1), placedOnTurn = 1)
        }
        assertTrue(DailyBridgeEngine.isBridgeConnected(makeBoard(11, baseTiles), north, south))
    }

    // ==================== 3. Daily Board Clear ====================

    @Test
    fun dailyBoardClear_deterministicGenerationAndValidPeelAndUndo() {
        val lex = testLexicon()
        val s1 = DailyBoardClearEngine.generateDaily("2026-12-13", "en", lex)
        val s2 = DailyBoardClearEngine.generateDaily("2026-12-13", "en", lex)
        assertEquals(s1.initialBoard.placedTiles.keys, s2.initialBoard.placedTiles.keys)
        assertTrue(s1.remainingTiles >= 4)

        val controlledTiles = mapOf(
            Coord(4, 5) to PlacedTile(Coord(4, 5), Tile(1, "C", 3), placedOnTurn = 0),
            Coord(5, 5) to PlacedTile(Coord(5, 5), Tile(2, "A", 1), placedOnTurn = 0),
            Coord(6, 5) to PlacedTile(Coord(6, 5), Tile(3, "T", 1), placedOnTurn = 0),
            Coord(5, 6) to PlacedTile(Coord(5, 6), Tile(4, "T", 1), placedOnTurn = 0)
        )
        val controlledBoard = makeBoard(11, controlledTiles)
        val controlled = s1.copy(
            initialBoard = controlledBoard,
            board = controlledBoard,
            initialTileCount = controlledTiles.size,
            score = 0,
            moveHistory = emptyList(),
            isSubmitted = false
        )

        val okEval = DailyBoardClearEngine.evaluateRemoval(controlled, setOf(Coord(5, 6)), lex)
        assertTrue(okEval is DailyBoardClearEngine.PeelPreview.Valid)

        val afterPeel = DailyBoardClearEngine.applyRemoval(controlled, setOf(Coord(5, 6)), lex)
        assertEquals(3, afterPeel.remainingTiles)
        assertEquals(1, afterPeel.movesUsed)
        // The peel removes the selected tile and awards the previewed score.
        assertNull(afterPeel.board.tileAt(Coord(5, 6)))
        assertEquals(
            controlled.score + (okEval as DailyBoardClearEngine.PeelPreview.Valid).scoreDelta,
            afterPeel.score
        )

        val undone = DailyBoardClearEngine.undoLastRemoval(afterPeel)
        assertEquals(4, undone.remainingTiles)
        assertEquals(0, undone.movesUsed)
        assertEquals(controlled.board.placedTiles, undone.board.placedTiles)
        assertEquals(controlled.score, undone.score)

        // Removing (6,5) 'T' from CATS leaves "CA" which is NOT in testLexicon
        val badTiles = mapOf(
            Coord(4, 5) to PlacedTile(Coord(4, 5), Tile(1, "C", 3), placedOnTurn = 0),
            Coord(5, 5) to PlacedTile(Coord(5, 5), Tile(2, "A", 1), placedOnTurn = 0),
            Coord(6, 5) to PlacedTile(Coord(6, 5), Tile(3, "T", 1), placedOnTurn = 0),
            Coord(7, 5) to PlacedTile(Coord(7, 5), Tile(4, "S", 1), placedOnTurn = 0)
        )
        val badBoard = makeBoard(11, badTiles)
        val badSession = controlled.copy(initialBoard = badBoard, board = badBoard, initialTileCount = 4)
        val badEval = DailyBoardClearEngine.evaluateRemoval(badSession, setOf(Coord(6, 5)), lex)
        assertTrue(badEval is DailyBoardClearEngine.PeelPreview.Invalid)
    }

    // ==================== 4. Clear-the-Bag Solitaire ====================

    @Test
    fun clearBagSolitaire_startsWith50TilesAndEnforcesSwapLimitAndRetry() {
        val session = ClearBagSolitaireEngine.startNew("en", listOf(testRef), seed = 42L)
        assertEquals(50, session.tilesRemaining)
        assertEquals(7, session.rack.size)
        assertEquals(ClearBagSolitaireEngine.INITIAL_SWAPS, session.swapsRemaining)
        assertFalse(session.isFinished)

        val swappedId = session.rack.first().id
        val swapped = ClearBagSolitaireEngine.swapTiles(session, listOf(swappedId))
        assertEquals(ClearBagSolitaireEngine.INITIAL_SWAPS - 1, swapped.swapsRemaining)
        assertEquals(50, swapped.tilesRemaining)
        assertFalse("The swapped tile leaves the rack", swapped.rack.any { it.id == swappedId })
        assertTrue("The swapped tile returns to the bag", swapped.remainingBag.any { it.id == swappedId })

        val retried = ClearBagSolitaireEngine.retrySameBag(swapped)
        assertEquals(session.seed, retried.seed)
        assertEquals(ClearBagSolitaireEngine.INITIAL_SWAPS, retried.swapsRemaining)
        assertEquals(session.rack.map { it.id }, retried.rack.map { it.id })
        // The next draws must be the same too, in order.
        assertEquals(session.remainingBag.map { it.id }, retried.remainingBag.map { it.id })

        val ended = ClearBagSolitaireEngine.finishEarly(retried)
        assertTrue(ended.isFinished)
    }

    // ==================== 5. Speed Blitz ====================

    @Test
    fun speedBlitz_timerTickPauseDumpAndFinish() {
        val s0 = SpeedBlitzEngine.startNew("en", listOf(testRef), seed = 99L)
        assertEquals(SpeedBlitzEngine.INITIAL_CLOCK_MS, s0.remainingMillis)
        assertFalse(s0.isFinished)

        val ticked = SpeedBlitzEngine.tick(s0, 5_000L)
        assertEquals(SpeedBlitzEngine.INITIAL_CLOCK_MS - 5_000L, ticked.remainingMillis)

        val paused = SpeedBlitzEngine.togglePause(ticked)
        assertTrue(paused.isPaused)
        val tickedWhilePaused = SpeedBlitzEngine.tick(paused, 10_000L)
        assertEquals(ticked.remainingMillis, tickedWhilePaused.remainingMillis)

        val unpaused = SpeedBlitzEngine.togglePause(tickedWhilePaused)
        val dumped = SpeedBlitzEngine.dumpRack(unpaused)
        assertEquals(unpaused.remainingMillis - SpeedBlitzEngine.DUMP_RACK_PENALTY_MS, dumped.remainingMillis)
        // The new rack is the next draw from the queue, and those tiles are consumed from it.
        val dumpedRack = dumped.matchState.racks[0].orEmpty()
        assertTrue(dumpedRack.isNotEmpty())
        assertEquals(unpaused.tileQueue.take(dumpedRack.size).map { it.id }, dumpedRack.map { it.id })
        val remainingOld = unpaused.tileQueue.drop(dumpedRack.size).map { it.id }
        assertEquals(remainingOld, dumped.tileQueue.take(remainingOld.size).map { it.id })

        val expired = SpeedBlitzEngine.tick(dumped, 500_000L)
        assertEquals(0L, expired.remainingMillis)
        assertTrue(expired.isFinished)
    }

    // ==================== 6. Five Isolated Strategic Multiplayer & Bot Modes ====================

    @Test
    fun allFiveSpecialModes_areIsolatedAndInitializeCleanly() {
        for (kind in SpecialModeKind.entries) {
            val session = SpecialModesEngine.createSession(
                modeKind = kind,
                seats = twoHumanSeats(),
                languageCode = "en",
                lexiconRefs = listOf(testRef),
                seed = 1234L
            )
            val expectedBoardSize = if (kind == SpecialModeKind.THEME_MODE) {
                com.competitivewords.core.engine.ThemeModeEngine.BOARD_SIZE
            } else {
                SpecialModesEngine.BOARD_SIZE
            }
            val expectedRackSize = if (kind == SpecialModeKind.THEME_MODE) {
                com.competitivewords.core.engine.ThemeModeEngine.DEFAULT_RACK_SIZE
            } else {
                7
            }
            assertEquals(kind, session.modeKind)
            assertEquals(expectedBoardSize, session.matchState.board.width)
            assertFalse("Isolated mode $kind must not inherit shifty board", session.matchState.ruleset.isShiftyMode)
            assertFalse(
                "Isolated mode $kind must not inherit mystery bonuses",
                session.matchState.ruleset.mysteryBonusSquares
            )
            assertEquals(expectedRackSize, session.matchState.racks[session.activeSeatIndex]?.size)
        }
    }

    @Test
    fun territoryMode_claimsSquaresAndStealsAdjacentRivalTiles() {
        val lex = testLexicon()
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.TERRITORY,
            seats = twoHumanSeats(),
            languageCode = "en",
            lexiconRefs = listOf(testRef),
            seed = 7L
        )
        val aliceRack = listOf(Tile(1001, "C", 3), Tile(1002, "A", 1), Tile(1003, "T", 1))
        val bobRack = listOf(Tile(2001, "A", 1), Tile(2002, "T", 1))
        session = session.copy(
            matchState = session.matchState.copy(racks = mapOf(0 to aliceRack, 1 to bobRack))
        )

        val afterAlice = SpecialModesEngine.applyPlay(
            session,
            listOf(
                TilePlacementInput(Coord(7, 7), 1001),
                TilePlacementInput(Coord(8, 7), 1002),
                TilePlacementInput(Coord(9, 7), 1003)
            ),
            lex
        )
        assertEquals(3, afterAlice.claimedCountFor(0))
        assertEquals(3, afterAlice.largestClusterFor(0))

        val afterBob = SpecialModesEngine.applyPlay(
            afterAlice,
            listOf(
                TilePlacementInput(Coord(7, 8), 2001),
                TilePlacementInput(Coord(7, 9), 2002)
            ),
            lex
        )
        assertEquals(1, afterBob.territoryOwnerByCoord[Coord(7, 7)])
        assertEquals(1, afterBob.territoryOwnerByCoord[Coord(7, 8)])
        assertEquals(1, afterBob.territoryOwnerByCoord[Coord(7, 9)])
        assertEquals(3, afterBob.claimedCountFor(1))
        assertEquals(2, afterBob.claimedCountFor(0))
    }

    @Test
    fun draftMode_opens6TileMarketAndDraftsAfterPlay() {
        val lex = testLexicon()
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.DRAFT,
            seats = twoHumanSeats(),
            languageCode = "en",
            lexiconRefs = listOf(testRef),
            seed = 11L
        )
        assertEquals(SpecialModesEngine.DRAFT_MARKET_SIZE, session.marketTiles.size)
        val aliceRack = listOf(
            Tile(1001, "C", 3), Tile(1002, "A", 1), Tile(1003, "T", 1),
            Tile(1004, "S", 1), Tile(1005, "R", 1), Tile(1006, "E", 1), Tile(1007, "N", 1)
        )
        session = session.copy(matchState = session.matchState.copy(racks = session.matchState.racks + (0 to aliceRack)))

        val afterPlay = SpecialModesEngine.applyPlay(
            session,
            listOf(
                TilePlacementInput(Coord(7, 7), 1001),
                TilePlacementInput(Coord(8, 7), 1002),
                TilePlacementInput(Coord(9, 7), 1003)
            ),
            lex
        )
        assertTrue(afterPlay.awaitingDraftPick)
        assertEquals(3, afterPlay.pendingDraftCount)
        assertEquals(0, afterPlay.pendingDraftSeatIndex)

        val pickedOne = SpecialModesEngine.pickDraftTile(afterPlay, afterPlay.marketTiles.first().id)
        assertEquals(2, pickedOne.pendingDraftCount)

        val completed = SpecialModesEngine.autoPickRemainingDraft(pickedOne)
        assertFalse(completed.awaitingDraftPick)
        assertEquals(1, completed.activeSeatIndex)
        assertEquals(7, completed.matchState.racks[0]?.size)
    }

    @Test
    fun draftModeSwapsAreRecordedScorelessTurnsThatCanEndTheMatch() {
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.DRAFT,
            seats = twoHumanSeats(),
            languageCode = "en",
            lexiconRefs = listOf(testRef),
            seed = 12L
        )
        val state = session.matchState
        val threshold = state.ruleset.scorelessTurnsMultiplier * state.seats.size
        var swaps = 0
        var scoreless = 0
        while (!session.isFinished && scoreless < threshold) {
            if (scoreless % 2 == 0) {
                session = SpecialModesEngine.applyPass(session)
            } else {
                val seat = session.activeSeatIndex
                val rackBefore = session.matchState.racks[seat].orEmpty()
                session = SpecialModesEngine.applySwap(session, rackBefore.take(2).map { it.id })
                assertTrue(session.awaitingDraftPick)
                if (scoreless + 1 >= threshold) assertFalse("Ends only after the picks settle", session.isFinished)
                session = SpecialModesEngine.autoPickRemainingDraft(session)
                assertEquals(rackBefore.size, session.matchState.racks[seat]?.size)
                swaps++
            }
            scoreless++
        }
        assertTrue(swaps >= 1)
        assertTrue("Draft swaps count toward the scoreless-turn limit", session.isFinished)
        assertEquals(MatchEndCode.CONSECUTIVE_SCORELESS_TURNS, session.matchState.endCode)
        assertEquals(swaps, session.matchState.turnHistory.count { it.action is TurnAction.TileSwap })
    }

    @Test
    fun bombSquaresMode_defusesForBonusAndDetonatesOnZero() {
        val lex = testLexicon()
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.BOMB_SQUARES,
            seats = twoHumanSeats(),
            languageCode = "en",
            lexiconRefs = listOf(testRef),
            seed = 21L
        )
        assertTrue(session.bombsByCoord.isNotEmpty())

        val aliceRack = listOf(
            Tile(1001, "C", 3), Tile(1002, "A", 1), Tile(1003, "T", 1),
            Tile(1004, "S", 1), Tile(1005, "R", 1), Tile(1006, "E", 1), Tile(1007, "N", 1)
        )
        session = session.copy(
            bombsByCoord = mapOf(Coord(8, 7) to 2, Coord(2, 2) to 1),
            matchState = session.matchState.copy(racks = session.matchState.racks + (0 to aliceRack))
        )

        val afterPlay = SpecialModesEngine.applyPlay(
            session,
            listOf(
                TilePlacementInput(Coord(7, 7), 1001),
                TilePlacementInput(Coord(8, 7), 1002),
                TilePlacementInput(Coord(9, 7), 1003)
            ),
            lex
        )
        assertFalse("Bomb at (8,7) should be defused", Coord(8, 7) in afterPlay.bombsByCoord)
        assertEquals(1, afterPlay.bombsDefusedBySeat[0])
        assertTrue("Bomb at (2,2) with fuse 1 should detonate", Coord(2, 2) in afterPlay.lastBlastCoords)

        val catPlacements = listOf(
            TilePlacementInput(Coord(7, 7), 1001),
            TilePlacementInput(Coord(8, 7), 1002),
            TilePlacementInput(Coord(9, 7), 1003)
        )
        val baseScore = (SpecialModesEngine.previewPlay(session, catPlacements, lex) as com.competitivewords.core.engine.MatchEngine.MovePreviewResult.Valid).totalScore
        val startScore = session.matchState.scores[0] ?: 0
        // A 50-point cushion keeps the blast-only case clear of the zero floor.
        val cushioned = session.copy(matchState = session.matchState.copy(scores = session.matchState.scores + (0 to 50)))
        assertEquals(
            "Defuse + detonation in one play",
            startScore + baseScore + SpecialModesEngine.BOMB_DEFUSE_BONUS - SpecialModesEngine.BOMB_BLAST_PENALTY,
            afterPlay.matchState.scores[0]
        )

        // Defuse only: the far bomb has a long fuse, so nothing detonates this turn.
        val defuseOnly = SpecialModesEngine.applyPlay(
            cushioned.copy(bombsByCoord = mapOf(Coord(8, 7) to 2, Coord(2, 2) to 5)), catPlacements, lex
        )
        assertTrue(defuseOnly.lastBlastCoords.isEmpty())
        assertEquals(50 + baseScore + SpecialModesEngine.BOMB_DEFUSE_BONUS, defuseOnly.matchState.scores[0])

        // Detonation only: no bomb under the play, the far bomb's fuse runs out.
        val blastOnly = SpecialModesEngine.applyPlay(
            cushioned.copy(bombsByCoord = mapOf(Coord(2, 2) to 1)), catPlacements, lex
        )
        assertEquals(0, blastOnly.bombsDefusedBySeat[0])
        assertTrue(Coord(2, 2) in blastOnly.lastBlastCoords)
        assertEquals(50 + baseScore - SpecialModesEngine.BOMB_BLAST_PENALTY, blastOnly.matchState.scores[0])
    }

    @Test
    fun bombBlastOnPassKeepsBlastedTilesInEarlierReplayFrames() {
        val lex = testLexicon()
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.BOMB_SQUARES,
            seats = twoHumanSeats(),
            languageCode = "en",
            lexiconRefs = listOf(testRef),
            seed = 21L
        )
        val aliceRack = listOf(
            Tile(1001, "C", 3), Tile(1002, "A", 1), Tile(1003, "T", 1),
            Tile(1004, "S", 1), Tile(1005, "R", 1), Tile(1006, "E", 1), Tile(1007, "N", 1)
        )
        // The bomb under A's south neighbour ticks to 1 after the play and detonates on Bob's pass.
        session = session.copy(
            bombsByCoord = mapOf(Coord(8, 8) to 2),
            matchState = session.matchState.copy(racks = session.matchState.racks + (0 to aliceRack))
        )
        val afterPlay = SpecialModesEngine.applyPlay(
            session,
            listOf(
                TilePlacementInput(Coord(7, 7), 1001),
                TilePlacementInput(Coord(8, 7), 1002),
                TilePlacementInput(Coord(9, 7), 1003)
            ),
            lex
        )
        assertEquals(3, afterPlay.matchState.board.placedTiles.size)
        assertTrue(afterPlay.matchState.removedTiles.isEmpty())
        val playTurn = afterPlay.matchState.turnHistory.last().turnNumber

        val afterPass = SpecialModesEngine.applyPass(afterPlay)
        val passTurn = afterPass.matchState.turnHistory.last().turnNumber
        assertTrue("CAT should be blasted off the board", afterPass.matchState.board.placedTiles.isEmpty())
        val removed = afterPass.matchState.removedTiles
        assertEquals(setOf(Coord(7, 7), Coord(8, 7), Coord(9, 7)), removed.map { it.placed.coord }.toSet())
        assertTrue(removed.all { it.removedOnTurn == passTurn && it.placed.placedOnTurn == playTurn })

        val plays = afterPass.matchState.turnHistory.filter { it.action is TurnAction.PlayWords }
        val frames = com.competitivewords.core.engine.MatchReplay.buildFrames(
            finalBoard = afterPass.matchState.board,
            playRecords = plays,
            seatIndices = listOf(0, 1),
            removedTiles = removed
        )
        assertEquals(
            "The opening frame still shows CAT",
            mapOf(Coord(7, 7) to "C", Coord(8, 7) to "A", Coord(9, 7) to "T"),
            frames[1].board.placedTiles.mapValues { it.value.tile.symbol }
        )
        assertEquals("The blast on the pass gets a final frame", 3, frames.size)
        assertTrue("The final frame shows the empty board after the blast", frames.last().board.placedTiles.isEmpty())
        assertEquals(passTurn, frames.last().turnNumber)
        val withoutRemovals = com.competitivewords.core.engine.MatchReplay.buildFrames(
            finalBoard = afterPass.matchState.board,
            playRecords = plays,
            seatIndices = listOf(0, 1)
        )
        assertTrue(withoutRemovals[1].board.placedTiles.isEmpty())
        // A score change on the pass (the blast) counts in the frame the pass ends on.
        val nonPlays = afterPass.matchState.turnHistory.filter { it.action !is TurnAction.PlayWords }
        val withNonPlays = com.competitivewords.core.engine.MatchReplay.buildFrames(
            finalBoard = afterPass.matchState.board,
            playRecords = plays,
            seatIndices = listOf(0, 1),
            removedTiles = removed,
            nonPlayRecords = nonPlays
        )
        val expected = listOf(0, 1).associateWith { seat ->
            afterPass.matchState.turnHistory.filter { it.seatIndex == seat }.sumOf { it.scoreDelta }
        }
        assertEquals(expected, withNonPlays.last().scoresBySeat)
        assertEquals("Play frames are unchanged", frames.size, withNonPlays.size)
    }

    @Test
    fun coopCrossword_giftsTilesAndTracksTeamVictory() {
        val lex = testLexicon()
        val session = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.COOP_CROSSWORD,
            seats = humanVsBotSeats(),
            languageCode = "en",
            lexiconRefs = listOf(testRef),
            coopTargetScore = 150,
            seed = 31L
        )
        assertEquals(SpecialModesEngine.COOP_INITIAL_GIFTS, session.giftsRemainingBySeat[0])

        val tileToGift = session.matchState.racks[0]!!.first()
        val afterGift = SpecialModesEngine.giftTileToPartner(session, tileToGift.id)
        assertEquals(SpecialModesEngine.COOP_INITIAL_GIFTS - 1, afterGift.giftsRemainingBySeat[0])
        assertTrue(afterGift.matchState.racks[1].orEmpty().any { it.id == tileToGift.id })
        assertFalse(
            "Gifted tile must leave the giver's rack",
            afterGift.matchState.racks[0].orEmpty().any { it.id == tileToGift.id }
        )
        // The giver draws a replacement from the bag, so rack size holds and the bag shrinks by one.
        assertEquals(session.matchState.racks[0]!!.size, afterGift.matchState.racks[0]!!.size)
        assertEquals(session.remainingBag.first().id, afterGift.matchState.racks[0]!!.last().id)
        assertEquals(session.remainingBag.size - 1, afterGift.remainingBag.size)
        assertEquals(session.matchState.racks[1]!!.size + 1, afterGift.matchState.racks[1]!!.size)

        val aliceRack = listOf(Tile(1001, "C", 3), Tile(1002, "A", 1), Tile(1003, "T", 1))
        val ready = afterGift.copy(
            matchState = afterGift.matchState.copy(
                racks = afterGift.matchState.racks + (0 to aliceRack),
                scores = mapOf(0 to 145, 1 to 0)
            )
        )
        val afterWin = SpecialModesEngine.applyPlay(
            ready,
            listOf(
                TilePlacementInput(Coord(7, 7), 1001),
                TilePlacementInput(Coord(8, 7), 1002),
                TilePlacementInput(Coord(9, 7), 1003)
            ),
            lex
        )
        assertTrue(afterWin.coopVictory)
        assertTrue(afterWin.isFinished)
    }

    @Test
    fun kingOfTheHill_awardsCrownBonusAndRelocatesEvery3Turns() {
        val lex = testLexicon()
        var session = SpecialModesEngine.createSession(
            modeKind = SpecialModeKind.KING_OF_THE_HILL,
            seats = twoHumanSeats(),
            languageCode = "en",
            lexiconRefs = listOf(testRef),
            seed = 41L
        )
        val initialCenter = session.crownCenter
        assertEquals(Coord(7, 7), initialCenter)
        assertEquals(9, session.crownZoneCoords().size)
        assertEquals(SpecialModesEngine.CROWN_MOVE_INTERVAL, session.turnsUntilCrownMoves)

        val aliceRack = listOf(
            Tile(1001, "C", 3), Tile(1002, "A", 1), Tile(1003, "T", 1),
            Tile(1004, "S", 1), Tile(1005, "R", 1), Tile(1006, "E", 1), Tile(1007, "N", 1)
        )
        session = session.copy(matchState = session.matchState.copy(racks = session.matchState.racks + (0 to aliceRack)))
        val t1 = SpecialModesEngine.applyPlay(
            session,
            listOf(
                TilePlacementInput(Coord(6, 7), 1001),
                TilePlacementInput(Coord(7, 7), 1002),
                TilePlacementInput(Coord(8, 7), 1003)
            ),
            lex
        )
        assertTrue((t1.matchState.scores[0] ?: 0) >= 30)
        assertEquals(2, t1.turnsUntilCrownMoves)

        val t2 = SpecialModesEngine.applyPass(t1)
        val t3 = SpecialModesEngine.applyPass(t2)
        assertEquals(SpecialModesEngine.CROWN_MOVE_INTERVAL, t3.turnsUntilCrownMoves)
        assertNotEquals("Crown Zone should relocate after 3 turns", initialCenter, t3.crownCenter)
    }
}
