package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.util.MessageTurnCodec
import org.junit.Assert.*
import org.junit.Test

class MessageTurnCodecTest {

    @Test
    fun messageTurnCodecRoundTripsActiveMatchAndDeepLink() {
        val ruleset = Ruleset(
            id = "custom-sms",
            name = "SMS Classic: Test, 15x15",
            boardWidth = 15,
            boardHeight = 15,
            languageCodes = listOf("en"),
            allowReverseHorizontal = true,
            doubleBidirectionalWords = true,
            allowStealBlank = true
        )
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice;1", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob:2", PlayerKind.HUMAN)
        )
        val rack0 = listOf(
            Tile(1, "Q", 10),
            Tile(2, "", 0, isBlank = true),
            Tile(3, "E", 1)
        )
        val rack1 = listOf(
            Tile(4, "C", 3),
            Tile(5, "A", 1),
            Tile(6, "T", 1)
        )
        val bag = listOf(
            Tile(7, "R", 1),
            Tile(8, "S", 1),
            Tile(9, "", 0, isBlank = true)
        )
        val base = MatchEngine.createInitialState(
            matchId = "match-sms-001",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = bag.size
        )
        val withTiles = base.copy(
            board = base.board.withPlacements(
                listOf(
                    PlacedTile(Coord(7, 7), Tile(10, "H", 4), placedOnTurn = 1),
                    PlacedTile(Coord(8, 7), Tile(11, "", 0, isBlank = true, assignedBlankSymbol = "I"), placedOnTurn = 1)
                )
            ),
            scores = mapOf(0 to 10, 1 to 0),
            activeSeatIndex = 1,
            turnNumber = 1,
            turnHistory = listOf(
                TurnRecord(
                    turnNumber = 1,
                    seatIndex = 0,
                    playerId = "p1",
                    action = TurnAction.PlayWords(
                        listOf(
                            TilePlacementInput(Coord(7, 7), 10),
                            TilePlacementInput(Coord(8, 7), 11, "I")
                        )
                    ),
                    formedWords = listOf(
                        FormedWord("HI", Axis.HORIZONTAL, listOf(Coord(7, 7), Coord(8, 7)), 10)
                    ),
                    scoreDelta = 10,
                    timestampEpochMs = 1_700_000_000_000L
                )
            )
        )

        val code = MessageTurnCodec.encode(withTiles, bag)
        assertTrue(code.startsWith(MessageTurnCodec.PREFIX))

        val smsText = MessageTurnCodec.formatShareMessage(withTiles, code)
        assertTrue(smsText.contains("HI (+10)"))
        assertTrue(smsText.contains("competitivewords://turn?data="))

        val decoded = MessageTurnCodec.decode(smsText)
        assertEquals(withTiles.matchId, decoded.state.matchId)
        assertEquals(withTiles.ruleset.name, decoded.state.ruleset.name)
        assertEquals(withTiles.ruleset.allowReverseHorizontal, decoded.state.ruleset.allowReverseHorizontal)
        assertEquals(withTiles.ruleset.doubleBidirectionalWords, decoded.state.ruleset.doubleBidirectionalWords)
        assertEquals(withTiles.ruleset.allowStealBlank, decoded.state.ruleset.allowStealBlank)
        assertEquals(withTiles.activeSeatIndex, decoded.state.activeSeatIndex)
        assertEquals(withTiles.scores, decoded.state.scores)
        assertEquals(withTiles.racks, decoded.state.racks)
        assertEquals(bag, decoded.remainingBagTiles)
        assertEquals(withTiles.board.placedTiles, decoded.state.board.placedTiles)
        assertEquals(withTiles.board.bonusSquares, decoded.state.board.bonusSquares)
        assertEquals("I", decoded.state.board.placedTiles[Coord(8, 7)]?.tile?.effectiveSymbol)
        assertEquals(1, decoded.state.turnHistory.size)
        assertEquals("HI", decoded.state.turnHistory[0].formedWords[0].word)
    }

    @Test
    fun seededTurnCodecDramaticallyShrinksSmsPayloadAndRoundTripsExactState() {

        val ruleset = Ruleset.classic()
        val seed = 42_1337L
        val seats = listOf(
            PlayerSeat(0, "alice0123456789ab", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "bob9876543210cdef", "Bob", PlayerKind.HUMAN)
        )
        val initBag = com.competitivewords.core.util.DeterministicTileBag.initialBag(ruleset, seed)
        val deal = com.competitivewords.core.engine.DeterministicBagReplay.createMatchFromOrderedBag(
            matchId = "sms12345",
            ruleset = ruleset,
            seats = seats,
            orderedBag = initBag
        )
        var state = deal.state.copy(bagSeed = seed)
        var bag = deal.remainingBag
        val honorLex = CoreTestFixtures.EMPTY_LEXICON

        // Turn 1: Seat 0 plays 3 tiles horizontally across center (7,7)
        val r0 = state.racks[0]!!
        val p1 = listOf(
            TilePlacementInput(Coord(6, 7), r0[0].id, if (r0[0].isBlank) "A" else null),
            TilePlacementInput(Coord(7, 7), r0[1].id, if (r0[1].isBlank) "E" else null),
            TilePlacementInput(Coord(8, 7), r0[2].id, if (r0[2].isBlank) "R" else null)
        )
        val (d1, b1) = com.competitivewords.core.engine.DeterministicBagReplay.drawNext(bag, 3)
        bag = b1
        state = MatchEngine.applyPlayWords(
            state = state.copy(ruleset = ruleset.copy(freePlayHonorRules = true)),
            seatIndex = 0,
            action = TurnAction.PlayWords(p1),
            lexicon = honorLex,
            drawnReplacementTiles = d1
        ).copy(ruleset = ruleset, bagSeed = seed)

        // Turn 2: Seat 1 swaps 2 tiles deterministically
        val r1 = state.racks[1]!!
        val swapTiles = listOf(r1[0], r1[2])
        bag = com.competitivewords.core.util.DeterministicTileBag.shuffleAfterSwap(bag, swapTiles, seed, state.turnNumber)
        val (d2, b2) = com.competitivewords.core.engine.DeterministicBagReplay.drawNext(bag, swapTiles.size)
        bag = b2
        state = MatchEngine.applyTileSwap(state, 1, swapTiles.map { it.id }, d2).copy(bagSeed = seed)

        // Turn 3: Seat 0 passes
        state = MatchEngine.applyPass(state, 0).copy(bagSeed = seed)

        val cwt3 = MessageTurnCodec.encode(state, bag)
        val unseededCwt3 = MessageTurnCodec.encode(state.copy(bagSeed = null), bag)
        assertTrue("Seeded match must encode as CWT3:", cwt3.startsWith(MessageTurnCodec.PREFIX_V3))
        // Both the seeded and the full-state branches emit CWT3, so unframe the payload and check
        // that its body is the seeded bit-packed format rather than the 0x05 full-state fallback.
        val framed = java.util.Base64.getUrlDecoder().decode(cwt3.removePrefix(MessageTurnCodec.PREFIX_V3))
        assertEquals("CWT3 payload must carry the CRC envelope", 0x5B.toByte(), framed[0])
        val compressedBody = framed.copyOfRange(5, framed.size)
        assertTrue(
            "Compression tag must be raw, Deflate or Zstd",
            compressedBody[0] in setOf(
                com.competitivewords.core.util.CompactCompression.ALGO_RAW,
                com.competitivewords.core.util.CompactCompression.ALGO_DEFLATE,
                com.competitivewords.core.util.CompactCompression.ALGO_ZSTD_22
            )
        )
        val body = com.competitivewords.core.util.CompactCompression.decompress(compressedBody)
        assertNotEquals("Seeded match must not fall back to the full-state format", 0x05.toByte(), body[0])
        val seededDecoded = com.competitivewords.core.util.SeededTurnCodec.decodeDecompressedBytes(body)
        assertEquals(state.turnNumber, seededDecoded.state.turnNumber)
        assertTrue(
            "Expected seeded CWT3 (${cwt3.length} chars) to be less than 35% of unseeded CWT3 (${unseededCwt3.length} chars)",
            cwt3.length < unseededCwt3.length * 0.35
        )

        val smsText = MessageTurnCodec.formatShareMessage(state, cwt3)
        assertTrue(
            "SMS share text must be pure GSM-7 ASCII (no UCS-2 Unicode chars): $smsText",
            smsText.all { it.code in 0x0A..0x7E }
        )

        val decoded = MessageTurnCodec.decode(smsText)
        assertEquals(seed, decoded.state.bagSeed)
        assertEquals(state.turnNumber, decoded.state.turnNumber)
        assertEquals(state.activeSeatIndex, decoded.state.activeSeatIndex)
        assertEquals(state.scores, decoded.state.scores)
        assertEquals(state.racks, decoded.state.racks)
        assertEquals(bag, decoded.remainingBagTiles)
        assertEquals(state.board.placedTiles, decoded.state.board.placedTiles)
        assertEquals(3, decoded.state.turnHistory.size)
        state.turnHistory.zip(decoded.state.turnHistory).forEach { (expected, actual) ->
            assertEquals(expected.turnNumber, actual.turnNumber)
            assertEquals(expected.seatIndex, actual.seatIndex)
            assertEquals(expected.playerId, actual.playerId)
            assertEquals(expected.action, actual.action)
            assertEquals(expected.formedWords, actual.formedWords)
            assertEquals(expected.scoreDelta, actual.scoreDelta)
        }
        assertTrue(decoded.state.turnHistory[1].action is TurnAction.TileSwap)
        assertEquals(TurnAction.Pass, decoded.state.turnHistory[2].action)
    }

    @Test
    fun messageTurnCodecRejectsInvalidInput() {
        var threw = false
        try {
            MessageTurnCodec.decode("hello world without code")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }
}
