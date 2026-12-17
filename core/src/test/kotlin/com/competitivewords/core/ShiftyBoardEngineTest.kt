package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.engine.ShiftyBoardEngine
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.util.MessageTurnCodec
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.*
import org.junit.Test

class ShiftyBoardEngineTest {

    private fun testLexicon(words: List<String>): CompositeLexicon =
        CoreTestFixtures.lexicon(words, splitDigraphs = true, id = "en")

    private fun twoSeats(): List<PlayerSeat> = CoreTestFixtures.twoHumanSeats()

    private fun shiftyPreset(): Ruleset =
        RulesetPresets.allPresets().first { it.id == RulesetPresets.PresetId.SHIFTY_BOARD }.ruleset

    @Test
    fun cyclicShiftAllFourDirectionsPreservesTilesAndKeepsBonusSquaresAnchored() {
        val ruleset = Ruleset(
            id = "shifty-dir-test",
            name = "Shifty 5x5",
            boardWidth = 5,
            boardHeight = 5,
            shiftyIntervalTurns = 3
        )
        val baseBoard = MatchEngine.createInitialState(
            matchId = "dir-1",
            ruleset = ruleset,
            seats = twoSeats(),
            initialRacks = emptyMap(),
            initialRackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 0
        ).board.withPlacements(
            listOf(
                PlacedTile(Coord(0, 2), Tile(1, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(4, 2), Tile(2, "Z", 10), placedOnTurn = 2),
                PlacedTile(Coord(2, 0), Tile(3, "T", 1), placedOnTurn = 1),
                PlacedTile(Coord(2, 4), Tile(4, "B", 3), placedOnTurn = 2)
            )
        )
        val originalBonusMap = baseBoard.bonusSquares.toMap()

        // 1. Shift Row 2 RIGHT: (0,2)->(1,2), (4,2) wraps to (0,2); column tiles untouched
        val rightShift = ScheduledBoardShift(Axis.HORIZONTAL, 2, ShiftDirection.RIGHT, triggerAfterTurnNumber = 3)
        val (afterRight, eventRight) = ShiftyBoardEngine.applyShift(baseBoard, rightShift, executedAfterTurnNumber = 3)
        assertEquals(4, afterRight.placedTiles.size)
        assertEquals("A", afterRight.tileAt(Coord(1, 2))?.tile?.symbol)
        assertEquals(1, afterRight.tileAt(Coord(1, 2))?.placedOnTurn)
        assertEquals("Z", afterRight.tileAt(Coord(0, 2))?.tile?.symbol)
        assertEquals(2, afterRight.tileAt(Coord(0, 2))?.placedOnTurn)
        assertEquals(setOf(Coord(1, 2), Coord(0, 2)), eventRight.movedTileCoords)
        assertEquals(originalBonusMap, afterRight.bonusSquares)

        // 2. Shift Row 2 LEFT back to original positions
        val leftShift = ScheduledBoardShift(Axis.HORIZONTAL, 2, ShiftDirection.LEFT, triggerAfterTurnNumber = 6)
        val (afterLeft, _) = ShiftyBoardEngine.applyShift(afterRight, leftShift, executedAfterTurnNumber = 6)
        assertEquals("A", afterLeft.tileAt(Coord(0, 2))?.tile?.symbol)
        assertEquals("Z", afterLeft.tileAt(Coord(4, 2))?.tile?.symbol)

        // 3. Shift Col 2 DOWN: (2,0)->(2,1), (2,4) wraps to (2,0)
        val downShift = ScheduledBoardShift(Axis.VERTICAL, 2, ShiftDirection.DOWN, triggerAfterTurnNumber = 3)
        val (afterDown, eventDown) = ShiftyBoardEngine.applyShift(baseBoard, downShift, executedAfterTurnNumber = 3)
        assertEquals("T", afterDown.tileAt(Coord(2, 1))?.tile?.symbol)
        assertEquals("B", afterDown.tileAt(Coord(2, 0))?.tile?.symbol)
        assertEquals(setOf(Coord(2, 1), Coord(2, 0)), eventDown.movedTileCoords)
        assertEquals(originalBonusMap, afterDown.bonusSquares)

        // 4. Shift Col 2 UP back to original positions
        val upShift = ScheduledBoardShift(Axis.VERTICAL, 2, ShiftDirection.UP, triggerAfterTurnNumber = 6)
        val (afterUp, _) = ShiftyBoardEngine.applyShift(afterDown, upShift, executedAfterTurnNumber = 6)
        assertEquals("T", afterUp.tileAt(Coord(2, 0))?.tile?.symbol)
        assertEquals("B", afterUp.tileAt(Coord(2, 4))?.tile?.symbol)
    }

    @Test
    fun cyclicShiftSkipsBlockedSquaresCleanly() {
        val board = Board(
            width = 5,
            height = 5,
            topology = BoardTopology(),
            bonusSquares = mapOf(Coord(2, 1) to BonusSquareType.BLOCKED),
            startZone = StartZone(2..2, 2..2),
            placedTiles = mapOf(
                Coord(1, 1) to PlacedTile(Coord(1, 1), Tile(1, "K", 5), placedOnTurn = 1),
                Coord(4, 1) to PlacedTile(Coord(4, 1), Tile(2, "M", 3), placedOnTurn = 1)
            )
        )
        val shift = ScheduledBoardShift(Axis.HORIZONTAL, 1, ShiftDirection.RIGHT, triggerAfterTurnNumber = 3)
        assertEquals(Coord(3, 1), ShiftyBoardEngine.previewDestination(board, Coord(1, 1), shift))
        assertEquals(Coord(0, 1), ShiftyBoardEngine.previewDestination(board, Coord(4, 1), shift))
        assertNull(ShiftyBoardEngine.previewDestination(board, Coord(2, 1), shift))

        val (shifted, event) = ShiftyBoardEngine.applyShift(board, shift, executedAfterTurnNumber = 3)
        assertNull(shifted.tileAt(Coord(2, 1)))
        assertEquals("K", shifted.tileAt(Coord(3, 1))?.tile?.symbol)
        assertEquals("M", shifted.tileAt(Coord(0, 1))?.tile?.symbol)
        assertEquals(setOf(Coord(3, 1), Coord(0, 1)), event.movedTileCoords)
    }

    @Test
    fun turnOrderBalanceHelperMatchesCoprimeRule() {
        assertEquals(3, ShiftyBoardEngine.recommendedIntervalForPlayerCount(2))
        assertEquals(4, ShiftyBoardEngine.recommendedIntervalForPlayerCount(3))
        assertEquals(3, ShiftyBoardEngine.recommendedIntervalForPlayerCount(4))

        assertTrue(ShiftyBoardEngine.isTurnOrderBalanced(3, 2))
        assertFalse(ShiftyBoardEngine.isTurnOrderBalanced(2, 2))
        assertFalse(ShiftyBoardEngine.isTurnOrderBalanced(4, 2))
        assertTrue(ShiftyBoardEngine.isTurnOrderBalanced(5, 2))
        assertFalse(ShiftyBoardEngine.isTurnOrderBalanced(3, 3))
        assertTrue(ShiftyBoardEngine.isTurnOrderBalanced(4, 3))
        assertTrue(ShiftyBoardEngine.isTurnOrderBalanced(2, 1))
    }

    @Test
    fun matchEngineTelegraphsFromTurnOneExecutesExactlyOnIntervalAndIsDeterministic() {
        val lex = testLexicon(listOf("CAT", "AT", "TA", "CATS", "DO", "DOG"))
        val ruleset = shiftyPreset().copy(shiftyIntervalTurns = 3)
        val rack0 = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1))
        val rack1 = listOf(Tile(3, "S", 1), Tile(4, "D", 2), Tile(5, "O", 1))

        var s1 = MatchEngine.createInitialState(
            matchId = "det-shifty-42",
            ruleset = ruleset,
            seats = twoSeats(),
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 3, 1 to 3),
            remainingBagCount = 30
        )
        val s2 = MatchEngine.createInitialState(
            matchId = "det-shifty-42",
            ruleset = ruleset,
            seats = twoSeats(),
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 3, 1 to 3),
            remainingBagCount = 30
        )

        val openingTelegraph = s1.pendingBoardShift
        assertNotNull("Turn 1 must telegraph opening shift", openingTelegraph)
        assertEquals(openingTelegraph, s2.pendingBoardShift)
        assertEquals(3, openingTelegraph!!.triggerAfterTurnNumber)
        assertEquals(3, ShiftyBoardEngine.turnsUntilShift(s1))
        assertNull(s1.lastBoardShift)
        // Opening telegraph targets Start Zone center (row 5 or col 5 on 11x11)
        assertEquals(5, openingTelegraph.index)

        // Turn 1: Alice plays CAT across (4,5), (5,5), (6,5)
        val play1 = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(4, 5), 0),
                TilePlacementInput(Coord(5, 5), 1),
                TilePlacementInput(Coord(6, 5), 2)
            )
        )
        s1 = MatchEngine.applyPlayWords(s1, 0, play1, lex, drawnReplacementTiles = emptyList())
        assertEquals("Telegraph must never secretly mutate before firing", openingTelegraph, s1.pendingBoardShift)
        assertEquals(2, ShiftyBoardEngine.turnsUntilShift(s1))
        assertNull(s1.lastBoardShift)

        // Turn 2: Bob passes -> 1 turn left (imminent!)
        s1 = MatchEngine.applyPass(s1, 1)
        assertEquals(openingTelegraph, s1.pendingBoardShift)
        assertEquals(1, ShiftyBoardEngine.turnsUntilShift(s1))
        assertNull(s1.lastBoardShift)

        // Turn 3: Alice passes -> shift fires immediately after Turn 3!
        s1 = MatchEngine.applyPass(s1, 0)
        val executed = s1.lastBoardShift
        assertNotNull("Shift must execute right after Turn 3", executed)
        assertEquals(openingTelegraph.axis, executed!!.axis)
        assertEquals(openingTelegraph.index, executed.index)
        assertEquals(openingTelegraph.direction, executed.direction)
        assertEquals(3, executed.executedAfterTurnNumber)
        assertTrue("Opening CAT tiles must have moved", executed.movedTileCoords.isNotEmpty())

        val nextTelegraph = s1.pendingBoardShift
        assertNotNull("A new telegraph must be scheduled immediately after shift", nextTelegraph)
        assertEquals(6, nextTelegraph!!.triggerAfterTurnNumber)
        assertEquals(3, ShiftyBoardEngine.turnsUntilShift(s1))
        assertFalse(
            "Anti-repetition should avoid picking the exact same line back-to-back when other lines hold tiles",
            nextTelegraph.axis == executed.axis && nextTelegraph.index == executed.index
        )
        val nextLineCoords = ShiftyBoardEngine.lineCoords(s1.board, nextTelegraph.axis, nextTelegraph.index)
        assertTrue(
            "Next telegraphed line must contain at least one placed tile",
            nextLineCoords.any { s1.board.tileAt(it) != null }
        )
    }

    @Test
    fun shiftyDefersExecutionWhileChallengeIsPending() {
        val lex = testLexicon(listOf("CAT", "AT", "TA"))
        val ruleset = shiftyPreset().copy(
            shiftyIntervalTurns = 2,
            challengePolicy = ChallengePolicy.FIVE_POINT_PENALTY
        )
        val rack0 = listOf(Tile(3, "S", 1))
        val rack1 = listOf(Tile(0, "C", 3), Tile(1, "A", 1), Tile(2, "T", 1))

        var state = MatchEngine.createInitialState(
            matchId = "challenge-shifty-2",
            ruleset = ruleset,
            seats = twoSeats(),
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 1, 1 to 3),
            remainingBagCount = 20
        )
        state = MatchEngine.applyPass(state, 0) // Turn 1 done; now Turn 2 (Bob)
        val bobPlay = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(4, 5), 0),
                TilePlacementInput(Coord(5, 5), 1),
                TilePlacementInput(Coord(6, 5), 2)
            )
        )
        state = MatchEngine.applyPlayWords(state, 1, bobPlay, lex, drawnReplacementTiles = emptyList())
        assertNotNull("Play under FIVE_POINT_PENALTY creates a PendingChallenge", state.pendingChallenge)
        assertNull("Shift must be deferred while a challenge is pending", state.lastBoardShift)

        // Alice challenges valid word CAT -> fails under FIVE_POINT_PENALTY -> challenge resolves & deferred shift executes!
        val outcome = MatchEngine.applyChallenge(state, 0, lex)
        assertFalse(outcome.upheld)
        assertNull(outcome.newState.pendingChallenge)
        assertNotNull("Deferred shift must execute once challenge resolves", outcome.newState.lastBoardShift)
    }

    @Test
    fun rulesetCodecAndMessageTurnCodecRoundTripShiftyFields() {
        val shiftyRuleset = shiftyPreset().copy(shiftyIntervalTurns = 5)
        assertTrue(shiftyRuleset.isShiftyMode)

        // RulesetCodec proto v2 round-trip
        val encodedV2 = RulesetCodec.encode(shiftyRuleset)
        val decodedV2 = RulesetCodec.decode(encodedV2)
        assertEquals(5, decodedV2.shiftyIntervalTurns)

        // MessageTurnCodec round-trip including pendingBoardShift & lastBoardShift
        val seats = twoSeats()
        val rack0 = listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1))
        val rack1 = listOf(Tile(4, "D", 2), Tile(5, "O", 1), Tile(6, "G", 2))
        val bag = listOf(Tile(7, "R", 1), Tile(8, "S", 1))
        val base = MatchEngine.createInitialState(
            matchId = "sms-shifty-1",
            ruleset = shiftyRuleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 3, 1 to 3),
            remainingBagCount = bag.size
        )
        val pending = ScheduledBoardShift(Axis.VERTICAL, 4, ShiftDirection.UP, triggerAfterTurnNumber = 10)
        val last = ExecutedBoardShift(
            axis = Axis.HORIZONTAL,
            index = 5,
            direction = ShiftDirection.RIGHT,
            executedAfterTurnNumber = 5,
            movedTileCoords = setOf(Coord(5, 5), Coord(6, 5))
        )
        val modified = base.copy(
            turnNumber = 6,
            pendingBoardShift = pending,
            lastBoardShift = last
        )

        val code = MessageTurnCodec.encode(modified, bag)
        val decoded = MessageTurnCodec.decode(code)
        assertEquals(5, decoded.state.ruleset.shiftyIntervalTurns)
        assertEquals(pending, decoded.state.pendingBoardShift)
        assertEquals(last.axis, decoded.state.lastBoardShift?.axis)
        assertEquals(last.index, decoded.state.lastBoardShift?.index)
        assertEquals(last.direction, decoded.state.lastBoardShift?.direction)
        assertEquals(last.executedAfterTurnNumber, decoded.state.lastBoardShift?.executedAfterTurnNumber)
        assertEquals(last.movedTileCoords, decoded.state.lastBoardShift?.movedTileCoords)
    }

    @Test
    fun shiftyPresetHasBalancedDefaults() {
        val preset = shiftyPreset()
        assertEquals(11, preset.boardWidth)
        assertEquals(11, preset.boardHeight)
        assertEquals(3, preset.shiftyIntervalTurns)
        assertTrue(preset.isShiftyMode)
        assertTrue(ShiftyBoardEngine.isTurnOrderBalanced(preset.shiftyIntervalTurns, 2))
    }

    @Test
    fun ringRotation2x2ClockwiseAndCounterClockwiseIsExactBijection() {
        val ruleset = Ruleset(
            id = "ring-2x2",
            name = "Ring 5x5",
            boardWidth = 5,
            boardHeight = 5,
            shiftyIntervalTurns = 3,
            shiftyLineShiftsEnabled = false,
            shiftyRingRotationEnabled = true
        )
        val baseBoard = MatchEngine.createInitialState(
            matchId = "ring-2x2-1",
            ruleset = ruleset,
            seats = twoSeats(),
            initialRacks = emptyMap(),
            initialRackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 0
        ).board.withPlacements(
            listOf(
                PlacedTile(Coord(1, 1), Tile(1, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(2, 1), Tile(2, "B", 3), placedOnTurn = 1),
                PlacedTile(Coord(2, 2), Tile(3, "C", 3), placedOnTurn = 1),
                PlacedTile(Coord(1, 2), Tile(4, "D", 2), placedOnTurn = 1),
                PlacedTile(Coord(4, 4), Tile(5, "Z", 10), placedOnTurn = 1) // Outside ring
            )
        )
        val cwShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 1,
            direction = ShiftDirection.CLOCKWISE,
            triggerAfterTurnNumber = 3,
            kind = ShiftKind.RING,
            ringMinX = 1,
            ringMinY = 1,
            ringSize = 2
        )
        val (afterCw, eventCw) = ShiftyBoardEngine.applyShift(baseBoard, cwShift, executedAfterTurnNumber = 3)
        assertTrue(eventCw.isRing)
        assertEquals(2, eventCw.ringSize)
        assertEquals("A", afterCw.tileAt(Coord(2, 1))?.tile?.symbol)
        assertEquals("B", afterCw.tileAt(Coord(2, 2))?.tile?.symbol)
        assertEquals("C", afterCw.tileAt(Coord(1, 2))?.tile?.symbol)
        assertEquals("D", afterCw.tileAt(Coord(1, 1))?.tile?.symbol)
        assertEquals("Z", afterCw.tileAt(Coord(4, 4))?.tile?.symbol)

        // Counter-clockwise reverses CW back to identity
        val ccwShift = cwShift.copy(direction = ShiftDirection.COUNTER_CLOCKWISE)
        val (afterCcw, _) = ShiftyBoardEngine.applyShift(afterCw, ccwShift, executedAfterTurnNumber = 6)
        assertEquals("A", afterCcw.tileAt(Coord(1, 1))?.tile?.symbol)
        assertEquals("B", afterCcw.tileAt(Coord(2, 1))?.tile?.symbol)
        assertEquals("C", afterCcw.tileAt(Coord(2, 2))?.tile?.symbol)
        assertEquals("D", afterCcw.tileAt(Coord(1, 2))?.tile?.symbol)

        // Four CW rotations return to identity
        var cur = baseBoard
        repeat(4) { cur = ShiftyBoardEngine.applyShift(cur, cwShift, executedAfterTurnNumber = 3 + it).first }
        assertEquals("A", cur.tileAt(Coord(1, 1))?.tile?.symbol)
        assertEquals("B", cur.tileAt(Coord(2, 1))?.tile?.symbol)
        assertEquals("C", cur.tileAt(Coord(2, 2))?.tile?.symbol)
        assertEquals("D", cur.tileAt(Coord(1, 2))?.tile?.symbol)
    }

    @Test
    fun ringRotation3x3LeavesInteriorUntouchedAndRotatesPerimeter90Degrees() {
        val board = Board(
            width = 5,
            height = 5,
            topology = BoardTopology(),
            bonusSquares = emptyMap(),
            startZone = StartZone(2..2, 2..2),
            placedTiles = mapOf(
                Coord(1, 1) to PlacedTile(Coord(1, 1), Tile(1, "A", 1), placedOnTurn = 1),
                Coord(2, 1) to PlacedTile(Coord(2, 1), Tile(2, "B", 1), placedOnTurn = 1),
                Coord(3, 1) to PlacedTile(Coord(3, 1), Tile(3, "C", 1), placedOnTurn = 1),
                Coord(2, 2) to PlacedTile(Coord(2, 2), Tile(4, "X", 8), placedOnTurn = 1) // Interior center!
            )
        )
        val cwShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 1,
            direction = ShiftDirection.CLOCKWISE,
            triggerAfterTurnNumber = 3,
            kind = ShiftKind.RING,
            ringMinX = 1,
            ringMinY = 1,
            ringSize = 3
        )
        // Top edge (1,1), (2,1), (3,1) rotates 90 deg CW onto right edge (3,1), (3,2), (3,3)
        val (rotated, event) = ShiftyBoardEngine.applyShift(board, cwShift, executedAfterTurnNumber = 3)
        assertEquals("A", rotated.tileAt(Coord(3, 1))?.tile?.symbol)
        assertEquals("B", rotated.tileAt(Coord(3, 2))?.tile?.symbol)
        assertEquals("C", rotated.tileAt(Coord(3, 3))?.tile?.symbol)
        assertEquals("Interior center tile must never move", "X", rotated.tileAt(Coord(2, 2))?.tile?.symbol)
        assertNull(rotated.tileAt(Coord(1, 1)))
        assertNull(rotated.tileAt(Coord(2, 1)))
        assertEquals(setOf(Coord(3, 1), Coord(3, 2), Coord(3, 3)), event.movedTileCoords)
        assertNull("Interior coord has no preview destination", ShiftyBoardEngine.previewDestination(board, Coord(2, 2), cwShift))
    }

    @Test
    fun ringCenterOnlyAndFullyRandomSelectionRespectConstraints() {
        val oddBoard = Board(
            width = 7,
            height = 7,
            topology = BoardTopology(),
            bonusSquares = emptyMap(),
            startZone = StartZone(3..3, 3..3),
            placedTiles = mapOf(
                Coord(3, 2) to PlacedTile(Coord(3, 2), Tile(1, "A", 1), placedOnTurn = 1),
                Coord(0, 0) to PlacedTile(Coord(0, 0), Tile(2, "B", 1), placedOnTurn = 1)
            )
        )
        val centerSpecsOdd = ShiftyBoardEngine.centerRingSpecs(oddBoard)
        assertEquals(listOf(3, 5, 7), centerSpecsOdd.map { it.third })
        // On even 6x6 board, center rings are 2x2, 4x4, 6x6
        val evenBoard = oddBoard.copy(width = 6, height = 6, placedTiles = emptyMap())
        assertEquals(listOf(2, 4, 6), ShiftyBoardEngine.centerRingSpecs(evenBoard).map { it.third })

        val centerOnlyRules = Ruleset(
            id = "ring-center",
            name = "Center Rings",
            boardWidth = 7,
            boardHeight = 7,
            shiftyIntervalTurns = 3,
            shiftyLineShiftsEnabled = false,
            shiftyRingRotationEnabled = true,
            shiftyRingCenterOnly = true
        )
        val validCenterSet = centerSpecsOdd.toSet()
        for (seed in 1..20) {
            val picked = ShiftyBoardEngine.pickNextShift(
                matchId = "center-$seed",
                board = oddBoard,
                ruleset = centerOnlyRules,
                triggerAfterTurnNumber = seed * 3,
                previousShift = null
            )
            assertNotNull(picked)
            assertTrue("Ring-only ruleset must only produce RING shifts", picked!!.isRing)
            assertTrue(
                "Center-only ring must be concentric around board center",
                Triple(picked.ringMinX, picked.ringMinY, picked.ringSize) in validCenterSet
            )
            assertTrue(
                picked.direction == ShiftDirection.CLOCKWISE ||
                    picked.direction == ShiftDirection.COUNTER_CLOCKWISE
            )
        }

        // Fully random rings allow 2x2 up to border max anywhere within bounds
        val randomRingRules = centerOnlyRules.copy(shiftyRingCenterOnly = false)
        val observedSizes = mutableSetOf<Int>()
        for (seed in 1..60) {
            val picked = ShiftyBoardEngine.pickNextShift(
                matchId = "rand-ring-$seed",
                board = oddBoard,
                ruleset = randomRingRules,
                triggerAfterTurnNumber = seed * 3,
                previousShift = null
            )!!
            assertTrue(picked.isRing)
            assertTrue(picked.ringSize in 2..7)
            assertTrue(picked.ringMinX >= 0 && picked.ringMinX + picked.ringSize <= 7)
            assertTrue(picked.ringMinY >= 0 && picked.ringMinY + picked.ringSize <= 7)
            observedSizes.add(picked.ringSize)
        }
        assertTrue("Fully random ring selection should sample multiple sizes including 2x2", 2 in observedSizes && observedSizes.size >= 3)
    }

    /** Ring picks on random 12x9 boards with blocked squares, as "minX,minY,size,dir" per seed. */
    private fun randomRingPicks(): List<String> {
        val rules = Ruleset(
            id = "ring-any",
            name = "Any Rings",
            boardWidth = 12,
            boardHeight = 9,
            shiftyIntervalTurns = 3,
            shiftyLineShiftsEnabled = false,
            shiftyRingRotationEnabled = true,
            shiftyRingCenterOnly = false
        )
        return (1..40).map { seed ->
            val rng = kotlin.random.Random(seed)
            val base = MatchEngine.createBoard(rules)
            val blockedSquares = (0 until 4).associate {
                Coord(rng.nextInt(12), rng.nextInt(9)) to BonusSquareType.BLOCKED
            }
            val board = base.copy(bonusSquares = base.bonusSquares + blockedSquares)
            val tiles = (0 until 3 + rng.nextInt(25)).mapNotNull { i ->
                val c = Coord(rng.nextInt(12), rng.nextInt(9))
                if (board.isBlocked(c)) null else PlacedTile(c, Tile(i + 1, "A", 1), 1)
            }
            val picked = ShiftyBoardEngine.pickNextShift(
                board = board.withPlacements(tiles),
                matchId = "perim-$seed",
                ruleset = rules,
                triggerAfterTurnNumber = seed * 3,
                previousShift = null
            )
            picked?.let { "${it.ringMinX},${it.ringMinY},${it.ringSize},${it.direction}" } ?: "none"
        }
    }

    @Test
    fun ringPickWithPrefixCountsMatchesThePerTileScan() {
        // Picks recorded with the earlier per-tile perimeter scan: the faster count must not
        // change deterministic shift selection.
        assertEquals(GOLDEN_RING_PICKS, randomRingPicks().joinToString(";"))
    }

    @Test
    fun codecsRoundTripRingRotationOptionsAndShifts() {
        val ringRuleset = shiftyPreset().copy(
            shiftyIntervalTurns = 4,
            shiftyLineShiftsEnabled = false,
            shiftyRingRotationEnabled = true,
            shiftyRingCenterOnly = true
        )
        val decodedRuleset = RulesetCodec.decode(RulesetCodec.encode(ringRuleset))
        assertEquals(4, decodedRuleset.shiftyIntervalTurns)
        assertFalse(decodedRuleset.shiftyLineShiftsEnabled)
        assertTrue(decodedRuleset.shiftyRingRotationEnabled)
        assertTrue(decodedRuleset.shiftyRingCenterOnly)

        val seats = twoSeats()
        val rack0 = listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1))
        val rack1 = listOf(Tile(4, "D", 2), Tile(5, "O", 1), Tile(6, "G", 2))
        val bag = listOf(Tile(7, "R", 1))
        val base = MatchEngine.createInitialState(
            matchId = "sms-ring-1",
            ruleset = ringRuleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 3, 1 to 3),
            remainingBagCount = bag.size
        )
        val pendingRing = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 3,
            direction = ShiftDirection.CLOCKWISE,
            triggerAfterTurnNumber = 8,
            kind = ShiftKind.RING,
            ringMinX = 3,
            ringMinY = 3,
            ringSize = 5
        )
        val lastRing = ExecutedBoardShift(
            axis = Axis.HORIZONTAL,
            index = 4,
            direction = ShiftDirection.COUNTER_CLOCKWISE,
            executedAfterTurnNumber = 4,
            movedTileCoords = setOf(Coord(4, 4), Coord(6, 4)),
            kind = ShiftKind.RING,
            ringMinX = 4,
            ringMinY = 4,
            ringSize = 3
        )
        val modified = base.copy(
            turnNumber = 5,
            pendingBoardShift = pendingRing,
            lastBoardShift = lastRing
        )
        val decoded = MessageTurnCodec.decode(MessageTurnCodec.encode(modified, bag))
        assertFalse(decoded.state.ruleset.shiftyLineShiftsEnabled)
        assertTrue(decoded.state.ruleset.shiftyRingRotationEnabled)
        assertTrue(decoded.state.ruleset.shiftyRingCenterOnly)
        assertEquals(pendingRing, decoded.state.pendingBoardShift)
        assertEquals(lastRing.kind, decoded.state.lastBoardShift?.kind)
        assertEquals(lastRing.ringMinX, decoded.state.lastBoardShift?.ringMinX)
        assertEquals(lastRing.ringMinY, decoded.state.lastBoardShift?.ringMinY)
        assertEquals(lastRing.ringSize, decoded.state.lastBoardShift?.ringSize)
        assertEquals(lastRing.direction, decoded.state.lastBoardShift?.direction)
        // The whole executed event, including its turn and moved coordinates, must survive.
        assertEquals(lastRing, decoded.state.lastBoardShift)
    }

    @Test
    fun tileInspectionPreservesExactLettersAndOrderAfterColumnShiftAndRingRotation() {
        val lex = testLexicon(listOf("WAX", "VOW"))
        val ruleset = shiftyPreset().copy(shiftyIntervalTurns = 10)
        // Turn 1: Alice plays WAX across (5,5), (6,5), (7,5)
        val rack0 = listOf(
            Tile(10, "W", 4),
            Tile(11, "A", 1),
            Tile(12, "X", 8)
        )
        // Turn 2: Bob plays VOW down col 5 using W at (5,5): V(5,3), O(5,4), W(5,5)
        val rack1 = listOf(
            Tile(20, "V", 4),
            Tile(21, "O", 1)
        )
        var state = MatchEngine.createInitialState(
            matchId = "inspect-shift-wax-vow",
            ruleset = ruleset,
            seats = twoSeats(),
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 3, 1 to 2),
            remainingBagCount = 20
        )
        state = MatchEngine.applyPlayWords(
            state = state,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(5, 5), 10),
                    TilePlacementInput(Coord(6, 5), 11),
                    TilePlacementInput(Coord(7, 5), 12)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        state = MatchEngine.applyPlayWords(
            state = state,
            seatIndex = 1,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(5, 3), 20),
                    TilePlacementInput(Coord(5, 4), 21)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )

        // Shift column 5 UP by 1: V(5,3)->(5,2), O(5,4)->(5,3), W(5,5)->(5,4); (5,5) is now EMPTY!
        val colShift = ScheduledBoardShift(Axis.VERTICAL, 5, ShiftDirection.UP, triggerAfterTurnNumber = 2)
        val (shiftedBoard, _) = ShiftyBoardEngine.applyShift(state.board, colShift, executedAfterTurnNumber = 2)
        assertNull(shiftedBoard.tileAt(Coord(5, 5)))
        assertEquals("V", shiftedBoard.tileAt(Coord(5, 2))?.tile?.symbol)
        assertEquals("O", shiftedBoard.tileAt(Coord(5, 3))?.tile?.symbol)
        assertEquals("W", shiftedBoard.tileAt(Coord(5, 4))?.tile?.symbol)
        val shiftedState = state.copy(board = shiftedBoard)

        fun assertInspectionClean(testState: MatchState) {
            // Tap A in WAX at (6,5): W must be "W" (4 pts), NOT "?"!
            val tapA = TileInspector.inspectPlayedTile(testState, Coord(6, 5))!!
            assertEquals("A", tapA.symbol)
            assertEquals(1, tapA.words.size)
            val wax = tapA.words.first()
            assertEquals("WAX", wax.rawWord)
            assertEquals(listOf("W", "A", "X"), wax.letterParts.map { it.symbol })
            assertEquals(listOf(4, 1, 8), wax.letterParts.map { it.basePoints })
            assertFalse(wax.letterParts.any { it.symbol == "?" })

            // Tap W (now shifted to (5,4)): must show BOTH WAX and VOW with exact letters in exact order!
            val tapW = TileInspector.inspectPlayedTile(testState, Coord(5, 4))!!
            assertEquals("W", tapW.symbol)
            assertEquals(10, tapW.tileId)
            assertEquals("Alice", tapW.placedByName)
            assertEquals(1, tapW.placedOnTurn)
            assertEquals(listOf("WAX", "VOW"), tapW.words.map { it.rawWord })
            val vowFromW = tapW.words.first { it.rawWord == "VOW" }
            assertEquals(listOf("V", "O", "W"), vowFromW.letterParts.map { it.symbol })
            assertEquals(listOf(4, 1, 4), vowFromW.letterParts.map { it.basePoints })
            assertEquals(10, vowFromW.letterParts[2].tileId)

            // Tap V (now shifted to (5,2)): must show Bob on Turn 2 and VOW = [V, O, W] (NO "?" as 3rd letter!)
            val tapV = TileInspector.inspectPlayedTile(testState, Coord(5, 2))!!
            assertEquals("V", tapV.symbol)
            assertEquals(20, tapV.tileId)
            assertEquals("Bob", tapV.placedByName)
            assertEquals(2, tapV.placedOnTurn)
            assertEquals(1, tapV.words.size)
            val vowFromV = tapV.words.first()
            assertEquals(listOf("V", "O", "W"), vowFromV.letterParts.map { it.symbol })
            assertEquals(listOf(4, 1, 4), vowFromV.letterParts.map { it.basePoints })
            assertEquals(20, vowFromV.letterParts[0].tileId)

            // Tap O (now shifted to (5,3)): must show Bob on Turn 2 and VOW = [V, O, W]
            val tapO = TileInspector.inspectPlayedTile(testState, Coord(5, 3))!!
            assertEquals("O", tapO.symbol)
            assertEquals("Bob", tapO.placedByName)
            assertEquals(listOf("V", "O", "W"), tapO.words.first().letterParts.map { it.symbol })
        }

        // 1. Verify with new immutable tileSnapshots
        assertInspectionClean(shiftedState)

        // 2. Verify legacy fallback when tileSnapshots are stripped (pre-existing saved games!)
        val legacyHistory = shiftedState.turnHistory.map { rec ->
            rec.copy(formedWords = rec.formedWords.map { it.copy(tileSnapshots = emptyList()) })
        }
        assertInspectionClean(shiftedState.copy(turnHistory = legacyHistory))

        // 3. Verify after an additional 90-degree ring rotation moving tiles further!
        val ringShift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 3,
            direction = ShiftDirection.CLOCKWISE,
            triggerAfterTurnNumber = 3,
            kind = ShiftKind.RING,
            ringMinX = 4,
            ringMinY = 3,
            ringSize = 3
        )
        val (rotatedBoard, _) = ShiftyBoardEngine.applyShift(shiftedBoard, ringShift, executedAfterTurnNumber = 3)
        val rotatedState = shiftedState.copy(board = rotatedBoard)
        // W was at (5,4) -> on ring (4..6, 3..5): local (1,1) is interior -> stays (5,4).
        // O was at (5,3) -> local (1,0) rotates 90 CW to local (2,1) = (6,4)!
        assertEquals("O", rotatedBoard.tileAt(Coord(6, 4))?.tile?.symbol)
        val tapRotatedO = TileInspector.inspectPlayedTile(rotatedState, Coord(6, 4))!!
        assertEquals("O", tapRotatedO.symbol)
        assertEquals("Bob", tapRotatedO.placedByName)
        assertEquals(listOf("V", "O", "W"), tapRotatedO.words.first().letterParts.map { it.symbol })
    }
}

private const val GOLDEN_RING_PICKS =
    "0,1,8,CLOCKWISE;4,0,6,CLOCKWISE;7,4,2,CLOCKWISE;4,0,8,COUNTER_CLOCKWISE;6,2,4,COUNTER_CLOCKWISE;" +
    "2,0,6,COUNTER_CLOCKWISE;7,2,2,CLOCKWISE;3,0,8,CLOCKWISE;0,4,5,COUNTER_CLOCKWISE;1,3,5,CLOCKWISE;" +
    "7,1,4,CLOCKWISE;2,0,5,COUNTER_CLOCKWISE;5,4,5,CLOCKWISE;0,4,2,COUNTER_CLOCKWISE;6,2,6,CLOCKWISE;" +
    "3,4,5,CLOCKWISE;5,1,7,COUNTER_CLOCKWISE;9,2,3,COUNTER_CLOCKWISE;5,2,5,COUNTER_CLOCKWISE;5,4,5,CLOCKWISE;" +
    "4,3,6,COUNTER_CLOCKWISE;4,0,7,CLOCKWISE;3,0,6,COUNTER_CLOCKWISE;0,0,7,CLOCKWISE;1,2,3,CLOCKWISE;" +
    "5,1,6,CLOCKWISE;4,4,5,CLOCKWISE;3,1,4,COUNTER_CLOCKWISE;4,0,8,CLOCKWISE;3,0,6,CLOCKWISE;" +
    "2,0,3,COUNTER_CLOCKWISE;2,0,2,COUNTER_CLOCKWISE;0,1,7,CLOCKWISE;6,5,4,CLOCKWISE;8,0,2,COUNTER_CLOCKWISE;" +
    "1,2,6,CLOCKWISE;4,0,7,COUNTER_CLOCKWISE;1,1,3,COUNTER_CLOCKWISE;1,4,5,COUNTER_CLOCKWISE;8,0,3,COUNTER_CLOCKWISE"
