package com.competitivewords.core

import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.engine.LetterScorePart
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.engine.WordScoreBreakdown
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.ScriptSafeJson
import org.junit.Assert.*
import org.junit.Test

class TileInspectionAndScriptSafeJsonTest {

    private fun emptyBoard(ruleset: Ruleset): Board = Board(
        width = ruleset.boardWidth,
        height = ruleset.boardHeight,
        topology = ruleset.topology,
        startZone = StartZone.forDimensions(ruleset.boardWidth, ruleset.boardHeight),
        bonusSquares = BonusLayoutGenerator.generate(ruleset.boardWidth, ruleset.boardHeight, ruleset.bonusLayout)
    )

    // -------------------------------------------------------------------------
    // 1. ScriptSafeJson
    // -------------------------------------------------------------------------

    @Test
    fun scriptSafeJson_escapesHtmlDelimitersLineSeparatorsAndControlChars() {
        val nasty = "</script><img src='x' onerror=\"alert(1)\">&\n\r\t\\\u2028\u2029\u0000\u001F"
        val escaped = ScriptSafeJson.escape(nasty)

        assertFalse("Must not contain raw <", escaped.contains('<'))
        assertFalse("Must not contain raw >", escaped.contains('>'))
        assertFalse("Must not contain raw &", escaped.contains('&'))
        assertFalse("Must not contain raw '", escaped.contains('\''))
        assertFalse("Must not contain raw U+2028", escaped.contains('\u2028'))
        assertFalse("Must not contain raw U+2029", escaped.contains('\u2029'))
        assertFalse("Must not contain raw NUL", escaped.contains('\u0000'))

        assertTrue(escaped.contains("\\u003C/script\\u003E"))
        assertTrue(escaped.contains("\\u0027x\\u0027"))
        assertTrue(escaped.contains("\\\"alert(1)\\\""))
        assertTrue(escaped.contains("\\u0026"))
        assertTrue(escaped.contains("\\n\\r\\t\\\\"))
        assertTrue(escaped.contains("\\u2028\\u2029"))
        assertTrue(escaped.contains("\\u0000\\u001f"))

        val quoted = ScriptSafeJson.quote("a<b>c")
        assertEquals("\"a\\u003Cb\\u003Ec\"", quoted)
        assertEquals("\"\"", ScriptSafeJson.quote(""))
    }

    // -------------------------------------------------------------------------
    // 2. WordScoreBreakdown.formulaText()
    // -------------------------------------------------------------------------

    @Test
    fun wordScoreBreakdown_formulaTextFormatsBlanksMultipliersAndBidirectionalBonuses() {
        val parts = listOf(
            LetterScorePart(Coord(7, 7), "C", basePoints = 3, letterMultiplier = 2, effectivePoints = 6, isBlank = false, isNewlyPlaced = true, wordMultiplierOnSquare = 1),
            LetterScorePart(Coord(8, 7), "A", basePoints = 0, letterMultiplier = 1, effectivePoints = 0, isBlank = true, isNewlyPlaced = true, wordMultiplierOnSquare = 2),
            LetterScorePart(Coord(9, 7), "T", basePoints = 1, letterMultiplier = 1, effectivePoints = 1, isBlank = false, isNewlyPlaced = false, wordMultiplierOnSquare = 1)
        )

        val plain = WordScoreBreakdown(
            turnNumber = 1, seatIndex = 0, playerName = "Alice", word = "CAT",
            axis = Axis.HORIZONTAL, isClosedLoop = false, letterParts = parts,
            letterSum = 7, wordMultiplier = 1, wordMultipliersApplied = emptyList(),
            totalWordScore = 7, turnFullRackBonus = 0, turnTotalScore = 7
        )
        assertEquals("C(3×2L=6) + A(0, blank) + T(1) = 7 pts", plain.formulaText())

        val doubleWordAndBidir = plain.copy(
            wordMultiplier = 4,
            wordMultipliersApplied = listOf(2),
            bidirectionalBonus = BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE,
            totalWordScore = 28
        )
        assertEquals("C(3×2L=6) + A(0, blank) + T(1) = 7 × 2W × 2 ↔ = 28 pts", doubleWordAndBidir.formulaText())

        val palindrome = plain.copy(
            wordMultiplier = 9,
            wordMultipliersApplied = listOf(3),
            bidirectionalBonus = BidirectionalWordBonus.PALINDROME_TRIPLE,
            totalWordScore = 63
        )
        assertEquals("C(3×2L=6) + A(0, blank) + T(1) = 7 × 3W × 3 ↔ = 63 pts", palindrome.formulaText())
    }

    // -------------------------------------------------------------------------
    // 3. TileInspector: Draft breakdowns, Shifted tiles, Blank exchanges, Legacy fallbacks
    // -------------------------------------------------------------------------

    @Test
    fun tileInspector_buildsDraftBreakdownsAndAttributesBlankExchanges() {
        val ruleset = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9)
        val lexicon = CoreTestFixtures.lexicon("CAT", "CATS")
        val seats = CoreTestFixtures.twoHumanSeats("Alice", "Bob")
        val board0 = emptyBoard(ruleset)
        val blankA = Tile(id = 10, symbol = "", points = 0, isBlank = true, assignedBlankSymbol = "A")
        val tileC = Tile(id = 11, symbol = "C", points = 3)
        val tileT = Tile(id = 12, symbol = "T", points = 1)
        val tileRealA = Tile(id = 13, symbol = "A", points = 1)
        val tileS = Tile(id = 14, symbol = "S", points = 1)

        val state0 = MatchState(
            matchId = "insp-1",
            ruleset = ruleset,
            board = board0,
            seats = seats,
            activeSeatIndex = 0,
            turnNumber = 1,
            racks = mapOf(
                0 to listOf(tileC, blankA, tileT),
                1 to listOf(tileRealA, tileS)
            ),
            rackCounts = mapOf(0 to 3, 1 to 2),
            remainingBagCount = 20,
            scores = mapOf(0 to 0, 1 to 0),
            consecutiveScorelessTurns = 0
        )

        // Draft breakdown for opening play CAT at (3,4)..(5,4)
        val playAction1 = TurnAction.PlayWords(
            placements = listOf(
                TilePlacementInput(Coord(3, 4), tileC.id),
                TilePlacementInput(Coord(4, 4), blankA.id, assignedBlankSymbol = "A"),
                TilePlacementInput(Coord(5, 4), tileT.id)
            )
        )
        val preview = MatchEngine.previewPlay(state0, seatIndex = 0, action = playAction1, lexicon = lexicon)
        assertTrue("Expected valid preview, got $preview", preview is MatchEngine.MovePreviewResult.Valid)
        val validPreview = preview as MatchEngine.MovePreviewResult.Valid
        val draftMap = mapOf(
            Coord(3, 4) to tileC,
            Coord(4, 4) to blankA,
            Coord(5, 4) to tileT
        )
        val draftBreakdowns = TileInspector.buildDraftBreakdowns(state0, draftMap, validPreview)
        assertEquals(1, draftBreakdowns.size)
        assertEquals("CAT", draftBreakdowns.first().word)
        assertEquals(validPreview.totalScore, draftBreakdowns.first().turnTotalScore)
        assertTrue(draftBreakdowns.first().letterParts.any { it.isBlank && it.symbol == "A" })

        // Commit turn 1, then turn 2 exchanges the blank at (4,4) for tileRealA and plays S at (6,4) -> CATS
        val turn1Board = board0.withPlacements(
            listOf(
                PlacedTile(Coord(3, 4), tileC, placedOnTurn = 1),
                PlacedTile(Coord(4, 4), blankA, placedOnTurn = 1),
                PlacedTile(Coord(5, 4), tileT, placedOnTurn = 1)
            )
        )
        val turn1Record = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = seats[0].playerId,
            action = playAction1,
            formedWords = validPreview.formedWords,
            scoreDelta = validPreview.totalScore,
            timestampEpochMs = 1_000L
        )

        val turn2Board = turn1Board.copy(
            placedTiles = turn1Board.placedTiles + mapOf(
                Coord(4, 4) to PlacedTile(Coord(4, 4), tileRealA, placedOnTurn = 1),
                Coord(6, 4) to PlacedTile(Coord(6, 4), tileS, placedOnTurn = 2)
            )
        )
        val turn2Record = TurnRecord(
            turnNumber = 2,
            seatIndex = 1,
            playerId = seats[1].playerId,
            action = TurnAction.PlayWords(
                placements = listOf(TilePlacementInput(Coord(6, 4), tileS.id)),
                blankExchanges = listOf(BlankExchange(Coord(4, 4), rackTileId = tileRealA.id))
            ),
            formedWords = listOf(
                FormedWord(
                    word = "CATS",
                    axis = Axis.HORIZONTAL,
                    coords = listOf(Coord(3, 4), Coord(4, 4), Coord(5, 4), Coord(6, 4)),
                    score = 6
                )
            ),
            scoreDelta = 6,
            timestampEpochMs = 2_000L
        )
        val stateAfterExchange = state0.copy(
            board = turn2Board,
            turnNumber = 3,
            turnHistory = listOf(turn1Record, turn2Record)
        )

        // Inspecting the exchanged tileRealA at (4,4) credits Bob (seat 1) on turn 2!
        val exchangedInspection = TileInspector.inspectPlayedTile(stateAfterExchange, Coord(4, 4))
        assertNotNull(exchangedInspection)
        assertEquals(1, exchangedInspection!!.placedBySeatIndex)
        assertEquals("Bob", exchangedInspection.placedByName)
        assertEquals(2, exchangedInspection.placedOnTurn)
        assertFalse(exchangedInspection.isBlank)

        // Inspecting an empty square returns null
        assertNull(TileInspector.inspectPlayedTile(stateAfterExchange, Coord(0, 0)))
    }

    @Test
    fun tileInspector_handlesShiftedTilesAndLegacyMissingTileFallbacks() {
        val ruleset = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9)
        val baseBoard = emptyBoard(ruleset)
        val tileD = Tile(id = 101, symbol = "D", points = 2)
        val tileO = Tile(id = 102, symbol = "O", points = 1)
        val tileG = Tile(id = 103, symbol = "G", points = 2)

        // Turn 1 placed DOG at (3,4)..(5,4) WITHOUT tileSnapshots (legacy history format).
        // Later, D shifted to (3,5), and O was zapped off the board entirely!
        val shiftedBoard = baseBoard.withPlacements(
            listOf(
                PlacedTile(Coord(3, 5), tileD, placedOnTurn = 1),
                PlacedTile(Coord(5, 4), tileG, placedOnTurn = 1)
            )
        )
        val legacyTurn = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "p1",
            action = TurnAction.PlayWords(
                placements = listOf(
                    TilePlacementInput(Coord(3, 4), tileD.id),
                    TilePlacementInput(Coord(4, 4), tileO.id),
                    TilePlacementInput(Coord(5, 4), tileG.id)
                )
            ),
            formedWords = listOf(
                FormedWord(
                    word = "DOG",
                    axis = Axis.HORIZONTAL,
                    coords = listOf(Coord(3, 4), Coord(4, 4), Coord(5, 4)),
                    score = 10,
                    tileSnapshots = emptyList()
                )
            ),
            scoreDelta = 10,
            timestampEpochMs = 1_000L
        )

        val inspection = TileInspector.inspectPlayedTile(
            board = shiftedBoard,
            turnHistory = listOf(legacyTurn),
            playerNamesBySeat = mapOf(0 to "Alice"),
            rackSize = 7,
            fullRackBonus = 50,
            coord = Coord(3, 5),
            tileDistribution = LanguageRegistry.resolveTileDistribution(ruleset)
        )
        assertNotNull(inspection)
        assertEquals("Alice", inspection!!.placedByName)
        assertEquals(1, inspection.words.size)
        val dogBreakdown = inspection.words.first()
        assertEquals("DOG", dogBreakdown.word)
        // Even though 'O' is gone from the board, fallback recovers 'O' with its distribution points (1), never "?"
        val middlePart = dogBreakdown.letterParts[1]
        assertEquals("O", middlePart.symbol)
        assertEquals(1, middlePart.basePoints)
        assertEquals("D", dogBreakdown.letterParts[0].symbol)
        assertEquals(2, dogBreakdown.letterParts[0].basePoints)
    }
}
