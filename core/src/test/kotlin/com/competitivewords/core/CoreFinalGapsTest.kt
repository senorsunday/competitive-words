package com.competitivewords.core

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.toHex
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.BlankExchange
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord
import com.competitivewords.core.util.ScriptSafeJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Targeted `:core` edge-case tests closing remaining helper/parity gaps:
 * - [ScriptSafeJson] HTML script-injection and control-character escaping
 * - [GrowingBoardEngine.decayBoardRingInPlace], [GrowingBoardEngine.decayOuterRing], and [GrowingBoardEngine.decayedBlockedCoords]
 * - [ItemModeEngine.expandBoardByOneRing] and [ItemModeEngine.generateSparseItemDropCoords]
 * - [MatchEngine.applyBlankExchanges] and [MatchEngine.verifyTurnSignature]
 * - [AiPlayerEngine.maskUnrevealedMysteryBonuses] and [AiPlayerEngine.sanitizeStateForSeat]
 */
class CoreFinalGapsTest {

    @Test
    fun scriptSafeJson_escapesHtmlDelimitersLineSeparatorsAndControlChars() {
        val malicious = "</script><img src='x' onerror=\"alert(&)\">\n\r\t\\\u2028\u2029\u0000\u001F"
        val escaped = ScriptSafeJson.escape(malicious)

        assertFalse("Must not contain raw '<'", escaped.contains('<'))
        assertFalse("Must not contain raw '>'", escaped.contains('>'))
        assertFalse("Must not contain raw '&'", escaped.contains('&'))
        assertFalse("Must not contain raw single quote", escaped.contains('\''))
        assertTrue(escaped.contains("\\u003C/script\\u003E"))
        assertTrue(escaped.contains("\\u0026"))
        assertTrue(escaped.contains("\\u0027"))
        assertTrue(escaped.contains("\\\""))
        assertTrue(escaped.contains("\\n\\r\\t\\\\"))
        assertTrue(escaped.contains("\\u2028\\u2029"))
        assertTrue(escaped.contains("\\u0000\\u001f"))

        val quoted = ScriptSafeJson.quote("a<b>c")
        assertEquals("\"a\\u003Cb\\u003Ec\"", quoted)
    }

    @Test
    fun growingBoardEngine_decayBoardRingInPlaceAndDecayOuterRingHandleCollapseAndBlockedCoords() {
        // 5×5 board with one tile on the outer ring (0,2) and one tile in the inner 3×3 (2,2)
        val outerTile = PlacedTile(Coord(0, 2), Tile(1, "C", 3), placedOnTurn = 1)
        val innerTile = PlacedTile(Coord(2, 2), Tile(2, "A", 1), placedOnTurn = 1)
        val board5 = CoreTestFixtures.makeBoard(
            size = 5,
            bonusSquares = mapOf(Coord(0, 0) to BonusSquareType.TRIPLE_WORD),
            tiles = mapOf(outerTile.coord to outerTile, innerTile.coord to innerTile)
        )

        val (decayed, fallenCount, fallenCoords) = GrowingBoardEngine.decayBoardRingInPlace(board5, ringInset = 0)
        assertEquals(1, fallenCount)
        assertEquals(setOf(Coord(0, 2)), fallenCoords)
        assertNull("Outer-ring tile must be voided", decayed.tileAt(Coord(0, 2)))
        assertEquals(innerTile, decayed.tileAt(Coord(2, 2)))
        assertEquals(BonusSquareType.BLOCKED, decayed.bonusAt(Coord(0, 0)))
        assertEquals(BonusSquareType.BLOCKED, decayed.bonusAt(Coord(4, 4)))
        assertEquals(BonusSquareType.NONE, decayed.bonusAt(Coord(2, 2)))

        // Excessive ringInset safely no-ops
        val (noopBoard, noopCount, noopCoords) = GrowingBoardEngine.decayBoardRingInPlace(board5, ringInset = 5)
        assertEquals(board5, noopBoard)
        assertEquals(0, noopCount)
        assertTrue(noopCoords.isEmpty())

        // Full Hard-Mode session decay: 5×5 -> 3×3 -> full collapse
        val lex = CoreTestFixtures.lexicon("CAT", "AT", "TA", "DOG", "GO", "DO", "ATE", "TEA")
        val session = GrowingBoardEngine.startSession(
            sessionId = "gb-decay-1",
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = listOf(PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN)),
            showAllRacks = false,
            hardModeDecay = true
        )
        val afterFirstDecay = GrowingBoardEngine.decayOuterRing(session, lex)
        assertFalse(afterFirstDecay.isFinished)
        assertEquals(1, afterFirstDecay.decayRingsLost)
        assertEquals(3, afterFirstDecay.sharedSlot().activePlayableSize)
        assertEquals(false, afterFirstDecay.lastDecayEvent?.collapsed)
        val blockedAfterFirst = GrowingBoardEngine.decayedBlockedCoords(afterFirstDecay.sharedSlot())
        assertEquals("Outer perimeter of 5x5 has 16 blocked squares", 16, blockedAfterFirst.size)

        // Decaying again at MIN_DECAY_BOARD_SIZE (3×3) collapses the board and finishes the match
        val afterCollapse = GrowingBoardEngine.decayOuterRing(afterFirstDecay, lex)
        assertTrue(afterCollapse.isFinished)
        assertEquals(true, afterCollapse.lastDecayEvent?.collapsed)
        assertEquals(0, afterCollapse.lastDecayEvent?.toSize)
        assertEquals(25, GrowingBoardEngine.decayedBlockedCoords(afterCollapse.sharedSlot()).size)
    }

    @Test
    fun itemModeEngine_expandsBoardByOneRingAndGeneratesSparseItemDropCoordsSafely() {
        val board5 = CoreTestFixtures.makeBoard(
            size = 5,
            bonusSquares = mapOf(
                Coord(0, 0) to BonusSquareType.TRIPLE_WORD,
                Coord(4, 4) to BonusSquareType.BLOCKED
            ),
            tiles = mapOf(
                Coord(2, 2) to PlacedTile(Coord(2, 2), Tile(10, "T", 1), placedOnTurn = 1)
            )
        )

        val expanded = ItemModeEngine.expandBoardByOneRing(board5)
        assertEquals(7, expanded.width)
        assertEquals(7, expanded.height)
        assertEquals(BonusSquareType.TRIPLE_WORD, expanded.bonusAt(Coord(1, 1)))
        assertEquals(BonusSquareType.BLOCKED, expanded.bonusAt(Coord(5, 5)))
        assertEquals(BonusSquareType.NONE, expanded.bonusAt(Coord(0, 0)))
        assertEquals(Coord(3, 3), expanded.tileAt(Coord(3, 3))?.coord)
        assertNull(expanded.tileAt(Coord(2, 2)))

        // Sparse item drops respect <= 10% cap and avoid start zone, blocked squares, and placed tiles
        val board11 = CoreTestFixtures.makeBoard(
            size = 11,
            bonusSquares = mapOf(Coord(1, 1) to BonusSquareType.BLOCKED),
            tiles = mapOf(Coord(2, 2) to PlacedTile(Coord(2, 2), Tile(11, "A", 1), placedOnTurn = 1))
        )
        val drops = ItemModeEngine.generateSparseItemDropCoords(board11, Random(42))
        assertTrue(drops.isNotEmpty())
        assertTrue("Drops must stay <= 10% of board cells", drops.size <= 12)
        assertTrue(drops.none { board11.startZone.contains(it) })
        assertTrue(drops.none { board11.isBlocked(it) })
        assertTrue(drops.none { board11.tileAt(it) != null })

        // Completely blocked board returns empty drop set
        val allBlocked = CoreTestFixtures.makeBoard(
            size = 5,
            bonusSquares = (0 until 5).flatMap { y -> (0 until 5).map { x -> Coord(x, y) to BonusSquareType.BLOCKED } }.toMap()
        )
        assertTrue(ItemModeEngine.generateSparseItemDropCoords(allBlocked, Random(7)).isEmpty())
    }

    @Test
    fun matchEngine_applyBlankExchangesAndVerifyTurnSignatureHandleValidAndInvalidInputs() {
        val blankOnBoard = PlacedTile(
            coord = Coord(7, 7),
            tile = Tile(id = 100, symbol = "?", points = 0, isBlank = true, assignedBlankSymbol = "A"),
            placedOnTurn = 3
        )
        val regularOnBoard = PlacedTile(
            coord = Coord(7, 8),
            tile = Tile(id = 101, symbol = "T", points = 1, isBlank = false),
            placedOnTurn = 3
        )
        val board = CoreTestFixtures.makeBoard(
            size = 15,
            tiles = mapOf(blankOnBoard.coord to blankOnBoard, regularOnBoard.coord to regularOnBoard)
        )
        val tileA = Tile(id = 1, symbol = "A", points = 1)
        val tileB = Tile(id = 2, symbol = "B", points = 3)
        val rackBlank = Tile(id = 3, symbol = "?", points = 0, isBlank = true)
        val rack = listOf(tileB, tileA, rackBlank)

        // Valid blank exchange preserves rack slot position & board placedOnTurn
        val swapped = MatchEngine.applyBlankExchanges(board, rack, listOf(BlankExchange(Coord(7, 7), tileA.id)))
        assertNotNull(swapped)
        val (newBoard, newRack) = swapped!!
        assertEquals(tileA, newBoard.tileAt(Coord(7, 7))?.tile)
        assertEquals(3, newBoard.tileAt(Coord(7, 7))?.placedOnTurn)
        assertEquals(100, newRack[1].id)
        assertTrue(newRack[1].isBlank)
        assertNull(newRack[1].assignedBlankSymbol)

        // Invalid cases return null cleanly
        assertNull("Mismatched letter", MatchEngine.applyBlankExchanges(board, rack, listOf(BlankExchange(Coord(7, 7), tileB.id))))
        assertNull("Blank for blank", MatchEngine.applyBlankExchanges(board, rack, listOf(BlankExchange(Coord(7, 7), rackBlank.id))))
        assertNull("Non-blank board square", MatchEngine.applyBlankExchanges(board, rack, listOf(BlankExchange(Coord(7, 8), tileA.id))))
        assertNull("Duplicate coord", MatchEngine.applyBlankExchanges(board, rack, listOf(BlankExchange(Coord(7, 7), tileA.id), BlankExchange(Coord(7, 7), tileB.id))))

        // Ed25519 turn signature verification
        val keyPair = Ed25519.generateKeyPair()
        val pubHex = keyPair.publicKey.toHex()
        val privHex = keyPair.privateSeed.toHex()
        val record = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = pubHex,
            action = TurnAction.Pass,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 1_700_000_000_000L
        )
        val signed = MatchEngine.signTurnRecord("match-sig-1", record, privHex)
        assertTrue(MatchEngine.verifyTurnSignature("match-sig-1", signed))
        assertFalse("Wrong matchId fails verification", MatchEngine.verifyTurnSignature("other-match", signed))
        assertFalse("Tampered score fails verification", MatchEngine.verifyTurnSignature("match-sig-1", signed.copy(scoreDelta = 99)))
        assertFalse("Malformed hex fails gracefully", MatchEngine.verifyTurnSignature("match-sig-1", signed.copy(signatureHex = "z".repeat(128))))
        assertFalse("Short key fails gracefully", MatchEngine.verifyTurnSignature("match-sig-1", signed.copy(playerId = "abcd")))
    }

    @Test
    fun aiPlayerEngine_masksMysteryBonusesAndSanitizesOpponentRacksForSeat() {
        val coveredBonus = Coord(7, 7)
        val hiddenBonus = Coord(0, 0)
        val blockedCoord = Coord(1, 1)
        val board = CoreTestFixtures.makeBoard(
            size = 15,
            bonusSquares = mapOf(
                coveredBonus to BonusSquareType.DOUBLE_WORD,
                hiddenBonus to BonusSquareType.TRIPLE_WORD,
                blockedCoord to BonusSquareType.BLOCKED
            ),
            tiles = mapOf(
                coveredBonus to PlacedTile(coveredBonus, Tile(1, "A", 1), placedOnTurn = 1)
            )
        )

        val masked = AiPlayerEngine.maskUnrevealedMysteryBonuses(board)
        assertEquals(BonusSquareType.DOUBLE_WORD, masked.bonusAt(coveredBonus))
        assertEquals(BonusSquareType.BLOCKED, masked.bonusAt(blockedCoord))
        assertEquals("Empty mystery bonus must be hidden", BonusSquareType.NONE, masked.bonusAt(hiddenBonus))

        val mysteryState = MatchState(
            matchId = "ai-parity-1",
            ruleset = Ruleset.classic().copy(mysteryBonusSquares = true),
            board = board,
            seats = listOf(
                PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
                PlayerSeat(1, "p1", "Bot", PlayerKind.AI, aiTier = 5)
            ),
            racks = mapOf(
                0 to listOf(Tile(10, "Z", 10)),
                1 to listOf(Tile(11, "E", 1))
            ),
            rackCounts = mapOf(0 to 1, 1 to 1),
            scores = mapOf(0 to 0, 1 to 0),
            activeSeatIndex = 1,
            turnNumber = 1,
            remainingBagCount = 80,
            consecutiveScorelessTurns = 0
        )

        val sanitized = AiPlayerEngine.sanitizeStateForSeat(mysteryState, seatIndex = 1)
        assertEquals(setOf(1), sanitized.racks.keys)
        assertNull("Opponent rack must be stripped", sanitized.racks[0])
        assertEquals(BonusSquareType.NONE, sanitized.board.bonusAt(hiddenBonus))
        assertEquals(BonusSquareType.BLOCKED, sanitized.board.bonusAt(blockedCoord))

        // When mysteryBonusSquares is false, board bonuses remain intact while opponent rack is still stripped
        val standardSanitized = AiPlayerEngine.sanitizeStateForSeat(
            mysteryState.copy(ruleset = Ruleset.classic().copy(mysteryBonusSquares = false)),
            seatIndex = 1
        )
        assertEquals(setOf(1), standardSanitized.racks.keys)
        assertEquals(BonusSquareType.TRIPLE_WORD, standardSanitized.board.bonusAt(hiddenBonus))
    }
}
