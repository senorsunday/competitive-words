package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.MessageTurnCodec
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Walks payloads produced by the Kotlin writers against core/src/main/proto/competitive_words.proto:
 * every tag a writer emits must be declared in the right message with a matching wire type, so the
 * schema stays usable by readers generated from it.
 */
class ProtoSchemaCompatibilityTest {

    private data class Field(val name: String, val type: String, val repeated: Boolean)

    private val schema: Map<String, Map<Int, Field>> by lazy { parseSchema(schemaFile().readText()) }
    private val visited = HashMap<String, MutableSet<Int>>()

    private fun schemaFile(): File =
        listOf("src/main/proto/competitive_words.proto", "core/src/main/proto/competitive_words.proto")
            .map(::File).firstOrNull { it.isFile } ?: error("competitive_words.proto not found from ${File(".").absolutePath}")

    private fun parseSchema(text: String): Map<String, Map<Int, Field>> {
        val out = LinkedHashMap<String, MutableMap<Int, Field>>()
        var current: MutableMap<Int, Field>? = null
        val fieldRe = Regex("""^\s*(repeated\s+)?([A-Za-z0-9_]+)\s+([a-z0-9_]+)\s*=\s*(\d+)\s*;""")
        for (raw in text.lines()) {
            val line = raw.substringBefore("//")
            Regex("""^\s*message\s+([A-Za-z0-9_]+)\s*\{""").find(line)?.let {
                current = LinkedHashMap<Int, Field>().also { m -> out[it.groupValues[1]] = m }
                return@let
            }
            if (line.trim() == "}") { current = null; continue }
            fieldRe.find(line)?.let { m ->
                val f = Field(m.groupValues[3], m.groupValues[2], m.groupValues[1].isNotBlank())
                val num = m.groupValues[4].toInt()
                val target = current ?: error("Field outside a message: $raw")
                if (target.put(num, f) != null) error("Duplicate tag $num: $raw")
            }
        }
        return out
    }

    private val scalarVarint = setOf("uint32", "uint64", "sint32", "sint64", "int32", "int64", "bool")

    private class Reader(val b: ByteArray, var pos: Int, val end: Int) {
        fun varint(): Long {
            var shift = 0; var result = 0L
            while (true) {
                val x = b[pos++].toInt()
                result = result or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return result
                shift += 7
            }
        }
    }

    private fun walk(message: String, bytes: ByteArray, from: Int = 0, to: Int = bytes.size) {
        val fields = schema[message] ?: error("Message $message is not in the schema")
        val r = Reader(bytes, from, to)
        while (r.pos < to) {
            val tag = r.varint().toInt()
            val num = tag ushr 3
            val wire = tag and 7
            val field = fields[num] ?: fail("$message: tag $num is written but not declared").let { return }
            visited.getOrPut(message) { HashSet() } += num
            when (wire) {
                0 -> {
                    assertTrue("$message.${field.name}: varint on a ${field.type} field", field.type in scalarVarint)
                    r.varint()
                }
                2 -> {
                    val len = r.varint().toInt()
                    val start = r.pos
                    when {
                        field.type == "string" || field.type == "bytes" -> Unit
                        field.type in scalarVarint ->
                            assertTrue("$message.${field.name}: packed data on a non-repeated field", field.repeated)
                        schema.containsKey(field.type) -> walk(field.type, bytes, start, start + len)
                        else -> fail("$message.${field.name}: unknown type ${field.type}")
                    }
                    r.pos = start + len
                }
                else -> fail("$message.${field.name}: unexpected wire type $wire")
            }
        }
    }

    private fun richRuleset(): Ruleset = Ruleset.classic().copy(
        name = "Schema Check",
        bonusLayout = Ruleset.classic().bonusLayout.copy(
            seed = 7L,
            customOverrides = mapOf(Coord(1, 1) to BonusSquareType.TRIPLE_WORD),
            density = BonusDensityConfig(0.1, 0.05, 0.07, 0.03)
        ),
        rackSize = 8,
        fullRackBonus = 40,
        minBagSizeForSwap = 5,
        matchClock = MatchClockConfig(MatchClockMode.CHESS_CLOCK, perTurnSeconds = 45, chessTotalSeconds = 600, overtimePenaltyPerMinute = 15),
        handicapBlankDeficit = 60,
        customTileDistribution = TileDistribution(listOf(TileSpec("", 2, 0, isBlank = true), TileSpec("A", 9, 1))),
        shiftyIntervalTurns = 4,
        scorelessTurnsMultiplier = 3,
        wordOverrides = WordOverrideList("ovr", "Overrides", addedWords = setOf("QOPH"), bannedWords = setOf("ZA"))
    )

    private val playRecord = TurnRecord(
        turnNumber = 1, seatIndex = 0, playerId = "p0",
        action = TurnAction.PlayWords(
            listOf(TilePlacementInput(Coord(7, 7), 1), TilePlacementInput(Coord(8, 7), 2, "T")),
            blankExchanges = listOf(BlankExchange(Coord(3, 3), 9))
        ),
        formedWords = listOf(FormedWord("AT", Axis.HORIZONTAL, listOf(Coord(7, 7), Coord(8, 7)), score = 2)),
        scoreDelta = 2, timestampEpochMs = 1L
    )
    private val swapRecord = TurnRecord(2, 1, "p1", TurnAction.TileSwap(listOf(4, 5)), emptyList(), 0, 2L)
    private val lineShift = ExecutedBoardShift(Axis.HORIZONTAL, 7, ShiftDirection.RIGHT, 1, setOf(Coord(7, 7), Coord(8, 7)))
    private val ringShift = ExecutedBoardShift(
        Axis.HORIZONTAL, 0, ShiftDirection.CLOCKWISE, 2, setOf(Coord(6, 6)), ShiftKind.RING, 5, 5, 3
    )

    @Test
    fun rulesetPayloadMatchesSchema() {
        val bytes = RulesetCodec.encodeProtoBytes(richRuleset())
        walk("RulesetProto", bytes)
        assertTrue(visited.getValue("RulesetProto").containsAll((25..34).toList()))
        assertEquals(richRuleset().matchClock, RulesetCodec.decodeProtoBytes(bytes).matchClock)
    }

    @Test
    fun replayPayloadMatchesSchema() {
        val replay = ReplayCodec.PortableReplay(
            rulesetName = "Schema", boardWidth = 15, boardHeight = 15, topology = BoardTopology(),
            bonusSquares = mapOf(Coord(0, 0) to BonusSquareType.TRIPLE_WORD),
            placedTiles = listOf(PlacedTile(Coord(7, 7), Tile(1, "?", 0, isBlank = true, assignedBlankSymbol = "A"), 1)),
            playerNamesBySeat = mapOf(0 to "A", 1 to "B"), finalScores = mapOf(0 to 2, 1 to 0),
            highestWord = "AT", highestWordScore = 2, totalTurns = 2, endReason = "Done",
            playTurnRecords = listOf(playRecord, swapRecord), completedEpochMs = 5L,
            shiftHistory = listOf(lineShift, ringShift)
        )
        walk("ReplayProto", ReplayCodec.encodeProtoBytes(replay))
        assertTrue(7 in visited.getValue("ReplayTurnRecordProto"))
        assertTrue(8 in visited.getValue("ReplayTurnRecordProto"))
        assertTrue(visited.getValue("ReplayShiftProto").containsAll(listOf(5, 6, 9)))
    }

    @Test
    fun turnPacketPayloadMatchesSchema() {
        val ruleset = richRuleset().copy(challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE)
        val seats = listOf(PlayerSeat(0, "p0", "A", PlayerKind.HUMAN), PlayerSeat(1, "p1", "B", PlayerKind.AI, aiTier = 5))
        val base = MatchEngine.createInitialState(
            "schema", ruleset, seats, mapOf(0 to listOf(Tile(3, "C", 3)), 1 to emptyList()), mapOf(0 to 1, 1 to 1), 10
        )
        val board = base.board.withPlacements(listOf(PlacedTile(Coord(7, 7), Tile(1, "A", 1), 1)))
        val state = base.copy(
            board = board,
            turnHistory = listOf(playRecord, swapRecord),
            resignedSeats = setOf(1),
            pendingBoardShift = ScheduledBoardShift(Axis.VERTICAL, 2, ShiftDirection.UP, 4, ShiftKind.RING, 1, 1, 4),
            lastBoardShift = ringShift,
            shiftHistory = listOf(lineShift, ringShift),
            pendingChallenge = PendingChallenge(
                turnNumber = 2, moverSeatIndex = 1, placedCoords = listOf(Coord(7, 7)),
                playedTiles = listOf(Tile(1, "A", 1)), drawnReplacementTiles = listOf(Tile(6, "E", 1)),
                scoreDelta = 2, formedWords = listOf("AT"), unverifiedWords = listOf("AT"),
                boardBeforePlay = base.board.withPlacements(listOf(PlacedTile(Coord(8, 7), Tile(2, "T", 1), 1))),
                moverRackBeforePlay = listOf(Tile(1, "A", 1)), moverRackCountBeforePlay = 1,
                pendingBoardShiftBeforePlay = ScheduledBoardShift(Axis.HORIZONTAL, 3, ShiftDirection.RIGHT, 3),
                lastBoardShiftBeforePlay = lineShift, shiftHistorySizeBeforePlay = 1,
                handicapGrantSeatIndex = 1, handicapGrantTileId = 9001, handicapPrevTriggeredTurn = 1
            ),
            handicapLastTriggeredTurnBySeat = mapOf(1 to 2),
            remainingClockMillis = mapOf(0 to 61_500L, 1 to -2_000L),
            scoreAdjustments = listOf(ScoreAdjustmentRecord(2, 1, -10))
        )
        val bytes = MessageTurnCodec.encodeProtoBytes(state, listOf(Tile(7, "Q", 10)))
        walk("TurnPacketProto", bytes)
        // The full-state format keeps the clock and its penalties.
        val decoded = MessageTurnCodec.decodeProtoBytes(bytes).state
        assertEquals(state.ruleset.matchClock, decoded.ruleset.matchClock)
        assertEquals(state.remainingClockMillis, decoded.remainingClockMillis)
        assertEquals(state.scoreAdjustments, decoded.scoreAdjustments)
        // The same through the shareable turn code when it falls back to the full-state format.
        val viaCode = MessageTurnCodec.decode(MessageTurnCodec.encode(state.copy(bagSeed = null), listOf(Tile(7, "Q", 10)))).state
        assertEquals(state.ruleset.matchClock, viaCode.ruleset.matchClock)
        assertEquals(state.remainingClockMillis, viaCode.remainingClockMillis)
        val top = visited.getValue("TurnPacketProto")
        assertTrue(top.containsAll((25..29).toList() + (40..52).toList()))
        assertTrue(7 in visited.getValue("PacketTurnRecordProto"))
        assertEquals((1..19).toSet(), visited.getValue("PendingChallengeProto"))
    }

    @Test
    fun joinInvitePayloadMatchesSchema() {
        val invite = JoinInviteCodec.JoinInvite(
            channel = JoinInviteCodec.JoinChannel.values().last(), hostName = "H", roomCode = "R", webUrl = "u",
            lanHost = "h", lanPort = 9000, rulesetName = "n", rulesetCode = "c", turnCode = "t",
            uhfBandOrdinal = 1, sessionId = "s"
        )
        walk("JoinInviteProto", JoinInviteCodec.encodeBytes(invite))
        assertEquals((1..11).toSet(), visited.getValue("JoinInviteProto"))
    }
}
