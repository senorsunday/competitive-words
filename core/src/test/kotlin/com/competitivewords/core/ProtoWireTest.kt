package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.util.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Verifies Protocol Buffers v3 wire encoding/decoding, forward compatibility (skipping unknown future
 * fields across all wire types), and backward compatibility with legacy CW1:/CWR1:/CWT1: payloads.
 */
class ProtoWireTest {

    @Test
    fun protoWireRoundTripsAllPrimitivesAndSkipsUnknownFutureFields() {
        val bytes = ProtoWire.encode {
            writeString(1, "Competitive Words")
            writeUInt32(2, 15)
            writeSInt32(3, -42)
            writeSInt64(4, -9876543210L)
            writeBool(5, true)
            writePackedUInt32(6, listOf(1, 2, 3, 128, 16384))
            // Inject unknown future fields covering every wire type (0, 1, 2, 5)
            writeUInt32(99, 999999)
            writeFixed64(100, 0x1122334455667788L)
            writeString(101, "future-version-metadata")
            writeFixed32(102, 0x12345678)
        }

        val reader = ProtoWire.ProtoReader(bytes)
        var s = ""
        var u = 0
        var si = 0
        var sl = 0L
        var b = false
        val packed = mutableListOf<Int>()

        while (reader.hasRemaining()) {
            val tag = reader.readTag()
            when (reader.fieldNumber(tag)) {
                1 -> s = reader.readString()
                2 -> u = reader.readUInt32()
                3 -> si = reader.readSInt32()
                4 -> sl = reader.readSInt64()
                5 -> b = reader.readBool()
                6 -> reader.readPackedUInt32(packed)
                else -> reader.skipField(reader.wireType(tag))
            }
        }

        assertEquals("Competitive Words", s)
        assertEquals(15, u)
        assertEquals(-42, si)
        assertEquals(-9876543210L, sl)
        assertTrue(b)
        assertEquals(listOf(1, 2, 3, 128, 16384), packed)
    }

    @Test
    fun rulesetCodecSupportsProtobufForwardCompatAndLegacyV1BackwardCompat() {
        val ruleset = Ruleset(
            id = "test-id",
            name = "Toroidal Reverse 11x11",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            bonusLayout = BonusLayoutSpec(
                kind = BonusLayoutKind.REPEATING_GEOMETRIC,
                geometricPattern = GeometricPattern.DIAGONALS,
                seed = 777L,
                customOverrides = mapOf(Coord(0, 0) to BonusSquareType.TRIPLE_WORD)
            ),
            languageCodes = listOf("en", "es"),
            rackSize = 8,
            fullRackBonus = 60,
            allowReverseHorizontal = true,
            doubleBidirectionalWords = true,
            allowStealBlank = true,
            mysteryBonusSquares = true
        )

        // 1. Default encode produces CW2: protobuf
        val v2Code = RulesetCodec.encode(ruleset)
        assertTrue(v2Code.startsWith("CW2:"))
        val decodedV2 = RulesetCodec.decode(v2Code, newId = "test-id")
        assertEquals(ruleset.name, decodedV2.name)
        assertEquals(ruleset.boardWidth, decodedV2.boardWidth)
        assertEquals(ruleset.topology, decodedV2.topology)
        assertEquals(ruleset.bonusLayout, decodedV2.bonusLayout)
        assertEquals(ruleset.languageCodes, decodedV2.languageCodes)
        assertEquals(ruleset.allowReverseHorizontal, decodedV2.allowReverseHorizontal)
        assertEquals(ruleset.doubleBidirectionalWords, decodedV2.doubleBidirectionalWords)
        assertEquals(ruleset.allowStealBlank, decodedV2.allowStealBlank)
        assertEquals(ruleset.mysteryBonusSquares, decodedV2.mysteryBonusSquares)

        // 2. Legacy CW1: still decodes cleanly
        val v1Code = RulesetCodec.encodeLegacyV1(ruleset)
        assertTrue(v1Code.startsWith("CW1:"))
        val decodedV1 = RulesetCodec.decode(v1Code, newId = "test-id")
        assertEquals(ruleset.name, decodedV1.name)
        assertEquals(ruleset.bonusLayout, decodedV1.bonusLayout)

        // 3. Forward-compatibility: appending future fields to protobuf bytes still decodes identically
        val futureBytes = RulesetCodec.encodeProtoBytes(ruleset) + ProtoWire.encode {
            writeString(90, "future-ruleset-field")
            writeUInt32(91, 42)
            writeFixed64(92, 123456L)
        }
        val decodedFuture = RulesetCodec.decodeProtoBytes(futureBytes, newId = "test-id")
        assertEquals(ruleset.name, decodedFuture.name)
        assertEquals(ruleset.fullRackBonus, decodedFuture.fullRackBonus)
    }

    @Test
    fun replayAndTurnCodecsDecodeBothProtobufV2AndLegacyV1() {
        val replay = ReplayCodec.PortableReplay(
            rulesetName = "Proto Replay",
            boardWidth = 9,
            boardHeight = 9,
            topology = BoardTopology(),
            bonusSquares = mapOf(Coord(4, 4) to BonusSquareType.DOUBLE_WORD),
            placedTiles = listOf(PlacedTile(Coord(4, 4), Tile(1, "Z", 10), 1)),
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob"),
            finalScores = mapOf(0 to 20, 1 to 15),
            highestWord = "ZA",
            highestWordScore = 20,
            totalTurns = 2,
            endReason = "Done",
            playTurnRecords = listOf(
                TurnRecord(
                    turnNumber = 1,
                    seatIndex = 0,
                    playerId = "replay-seat-0",
                    action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(4, 4), 1))),
                    formedWords = listOf(FormedWord("ZA", Axis.HORIZONTAL, listOf(Coord(4, 4)), 20)),
                    scoreDelta = 20,
                    timestampEpochMs = 1_700_000_000L
                )
            ),
            completedEpochMs = 1_700_000_000L
        )
        val rV2 = ReplayCodec.encode(replay)
        val rV1 = ReplayCodec.encodeLegacyV1(replay)
        assertTrue(rV2.startsWith("CWR2:"))
        assertTrue(rV1.startsWith("CWR1:"))
        assertEquals(replay, ReplayCodec.decode(rV2))
        assertEquals(replay, ReplayCodec.decode(rV1))

        val state = MatchEngine.createInitialState(
            matchId = "proto-turn-1",
            ruleset = Ruleset.classic(),
            seats = listOf(
                PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
                PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
            ),
            initialRacks = mapOf(0 to listOf(Tile(1, "A", 1)), 1 to listOf(Tile(2, "B", 3))),
            initialRackCounts = mapOf(0 to 1, 1 to 1),
            remainingBagCount = 1
        )
        val bag = listOf(Tile(3, "C", 3))
        val tV3 = MessageTurnCodec.encode(state, bag)
        val tV2 = MessageTurnCodec.encodeV2(state, bag)
        val tV1 = MessageTurnCodec.encodeLegacyV1(state, bag)
        assertTrue(tV3.startsWith("CWT3:"))
        assertTrue(tV2.startsWith("CWT2:"))
        assertTrue(tV1.startsWith("CWT1:"))
        assertEquals(state.matchId, MessageTurnCodec.decode(tV3).state.matchId)
        assertEquals(state.matchId, MessageTurnCodec.decode(tV2).state.matchId)
        assertEquals(state.matchId, MessageTurnCodec.decode(tV1).state.matchId)
        assertEquals(bag, MessageTurnCodec.decode(tV3).remainingBagTiles)
        assertEquals(bag, MessageTurnCodec.decode(tV2).remainingBagTiles)
    }

    @Test
    fun joinInviteCodecRoundTripsAndSkipsUnknownFutureFields() {
        val invite = JoinInviteCodec.JoinInvite(
            channel = JoinInviteCodec.JoinChannel.UHF_RADIO,
            hostName = "Alice",
            roomCode = "ABC123",
            webUrl = "http://192.168.1.5:8080",
            lanHost = "192.168.1.5",
            lanPort = 4242,
            rulesetName = "Classic 15×15",
            uhfBandOrdinal = 0,
            sessionId = "uhf-99"
        )
        val code = JoinInviteCodec.encode(invite)
        assertTrue(code.startsWith("CWJ2:"))
        assertEquals(invite, JoinInviteCodec.decode(JoinInviteCodec.buildDeepLink(code)))

        val futureBytes = JoinInviteCodec.encodeBytes(invite) + ProtoWire.encode {
            writeString(50, "future-nfc-field")
        }
        assertEquals(invite, JoinInviteCodec.decodeBytes(futureBytes))
    }
}
