package com.competitivewords.core

import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.util.QrCodeEncoder
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.*
import org.junit.Test

class ReplayAndRulesetCodecTest {

    @Test
    fun matchReplayReconstructsTurnByTurnBoardsScoresAndShareSummary() {
        val lex = CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "English", "CAT\nAT\nTEA\nEAT")),
            splitDigraphs = true
        )
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1))
        val rack1 = listOf(Tile(4, "E", 1), Tile(5, "A", 1))
        var state = MatchEngine.createInitialState(
            matchId = "replay-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to 3, 1 to 2),
            remainingBagCount = 50
        )

        // Turn 1: Alice plays CAT across (7,7)..(9,7) -> 10 pts
        state = MatchEngine.applyPlayWords(
            state = state,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 2),
                    TilePlacementInput(Coord(9, 7), 3)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        // Turn 2: Bob plays TEA vertically using T at (9,7): E(9,8), A(9,9)
        state = MatchEngine.applyPlayWords(
            state = state,
            seatIndex = 1,
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(9, 8), 4),
                    TilePlacementInput(Coord(9, 9), 5)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )

        val playRecords = state.turnHistory.filter { it.action is TurnAction.PlayWords }
        val frames = MatchReplay.buildFrames(state.board, playRecords, listOf(0, 1))
        assertEquals(3, frames.size)

        // Step 0: empty board, 0-0
        assertEquals(0, frames[0].board.placedTiles.size)
        assertEquals(0, frames[0].scoresBySeat[0])
        assertEquals(0, frames[0].scoresBySeat[1])
        assertNull(frames[0].highlightedTurnNumber)

        // Step 1: only Alice's 3 tiles, Alice has 10 pts, Bob has 0
        assertEquals(3, frames[1].board.placedTiles.size)
        assertEquals(10, frames[1].scoresBySeat[0])
        assertEquals(0, frames[1].scoresBySeat[1])
        assertEquals(1, frames[1].highlightedTurnNumber)

        // Step 2: all 5 tiles, matches final match scores
        assertEquals(5, frames[2].board.placedTiles.size)
        assertEquals(state.scores[0], frames[2].scoresBySeat[0])
        assertEquals(state.scores[1], frames[2].scoresBySeat[1])
        assertEquals(2, frames[2].highlightedTurnNumber)

        val summary = MatchReplay.formatShareSummary(
            rulesetName = ruleset.name,
            boardSizeLabel = "15×15",
            topologyLabel = "Flat",
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob"),
            finalScores = state.scores,
            highestWord = "CAT",
            highestWordScore = 10,
            totalTurns = 2,
            endReason = "Match finished",
            playRecords = playRecords,
            finalBoard = state.board
        )
        assertTrue(summary.contains("Alice"))
        assertTrue(summary.contains("Bob"))
        assertTrue(summary.contains("Best Word: CAT (+10 pts)"))
        assertTrue(summary.contains("Final Board:"))
        assertTrue(summary.contains("#1 Alice: CAT (+10)"))
        assertTrue(summary.contains("#2 Bob: TEA"))

        val csv = MatchReplay.exportTurnLogCsv(ruleset.name, mapOf(0 to "Alice", 1 to "Bob"), playRecords)
        assertTrue(csv.startsWith("Turn,Ruleset,Seat,Player,Action,Words,TilesPlaced,ScoreDelta,CumulativeScore"))
        assertTrue(csv.contains(",Alice,PLAY,CAT,"))

        val json = MatchReplay.exportMatchJson(
            matchId = "m-test",
            rulesetName = ruleset.name,
            boardSizeLabel = "15×15",
            topologyLabel = "Flat",
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob"),
            finalScores = state.scores,
            highestWord = "CAT",
            highestWordScore = 10,
            totalTurns = 2,
            endReason = "Match finished",
            playRecords = playRecords,
            finalBoard = state.board
        )
        assertTrue(json.contains("\"matchId\": \"m-test\""))
        assertTrue(json.contains("\"letter\": \"C\""))
    }

    @Test
    fun customBonusLayoutAndRulesetCodecRoundTripAndFitInQrCode() {
        val customMap = mapOf(
            Coord(0, 0) to BonusSquareType.TRIPLE_WORD,
            Coord(10, 0) to BonusSquareType.TRIPLE_WORD,
            Coord(3, 3) to BonusSquareType.DOUBLE_LETTER,
            Coord(5, 5) to BonusSquareType.NONE // erase center 2W
        )
        val generated = BonusLayoutGenerator.generate(
            width = 11,
            height = 11,
            spec = BonusLayoutSpec(kind = BonusLayoutKind.CUSTOM, customOverrides = customMap)
        )
        assertEquals(BonusSquareType.TRIPLE_WORD, generated[Coord(0, 0)])
        assertEquals(BonusSquareType.DOUBLE_LETTER, generated[Coord(3, 3)])
        assertNull("Explicit NONE override should erase start-zone 2W", generated[Coord(5, 5)])

        val original = Ruleset(
            id = "orig-id",
            name = "Custom Torus Blitz",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.CUSTOM, customOverrides = customMap),
            languageCodes = listOf("en", "es"),
            splitDigraphsInMixedLanguage = false,
            autoScaleTileBag = false,
            targetTileBagSize = 120,
            rackSize = 8,
            fullRackBonus = 60,
            minBagSizeForSwap = 5,
            matchClock = MatchClockConfig(
                mode = MatchClockMode.CHESS_CLOCK,
                chessTotalSeconds = 600,
                overtimePolicy = ChessOvertimePolicy.FORFEIT_ON_EXPIRY
            ),
            wordOverrides = WordOverrideList(
                id = "ov1",
                name = "House",
                addedWords = setOf("ZORBLE"),
                bannedWords = setOf("QI")
            ),
            overrideLock = true,
            freePlayHonorRules = true,
            allowReverseHorizontal = true,
            allowReverseVertical = true
        )

        val code = RulesetCodec.encode(original)
        assertTrue("Share code must start with CW2:", code.startsWith("CW2:"))
        val decoded = RulesetCodec.decode(code, newId = "decoded-id")
        val legacyCode = RulesetCodec.encodeLegacyV1(original)
        assertTrue("Legacy share code must start with CW1:", legacyCode.startsWith("CW1:"))
        assertEquals(original.name, RulesetCodec.decode(legacyCode, newId = "legacy-id").name)

        assertEquals("decoded-id", decoded.id)
        assertEquals(original.name, decoded.name)
        assertEquals(original.boardWidth, decoded.boardWidth)
        assertEquals(original.boardHeight, decoded.boardHeight)
        assertEquals(original.topology, decoded.topology)
        assertEquals(original.bonusLayout.kind, decoded.bonusLayout.kind)
        assertEquals(original.bonusLayout.customOverrides, decoded.bonusLayout.customOverrides)
        assertEquals(original.languageCodes, decoded.languageCodes)
        assertEquals(original.splitDigraphsInMixedLanguage, decoded.splitDigraphsInMixedLanguage)
        assertEquals(original.autoScaleTileBag, decoded.autoScaleTileBag)
        assertEquals(original.targetTileBagSize, decoded.targetTileBagSize)
        assertEquals(original.rackSize, decoded.rackSize)
        assertEquals(original.fullRackBonus, decoded.fullRackBonus)
        assertEquals(original.minBagSizeForSwap, decoded.minBagSizeForSwap)
        assertEquals(original.matchClock.mode, decoded.matchClock.mode)
        assertEquals(original.matchClock.chessTotalSeconds, decoded.matchClock.chessTotalSeconds)
        assertEquals(original.matchClock.overtimePolicy, decoded.matchClock.overtimePolicy)
        assertEquals(original.wordOverrides.addedWords, decoded.wordOverrides.addedWords)
        assertEquals(original.wordOverrides.bannedWords, decoded.wordOverrides.bannedWords)
        assertEquals(original.overrideLock, decoded.overrideLock)
        assertEquals(original.freePlayHonorRules, decoded.freePlayHonorRules)
        assertEquals(original.allowReverseHorizontal, decoded.allowReverseHorizontal)
        assertEquals(original.allowReverseVertical, decoded.allowReverseVertical)

        // Compact procedural ruleset share code should fit inside QrCodeEncoder (<= 106 bytes)
        val compactCode = RulesetCodec.encode(Ruleset.classic().copy(name = "Club Classic"))
        assertTrue("Expected compact code <= 106 bytes, got ${compactCode.length}", compactCode.length <= 106)
        val qr = QrCodeEncoder.encode(compactCode)
        assertTrue(qr.version in 1..6)

        // Invalid prefix must throw IllegalArgumentException
        try {
            RulesetCodec.decode("BAD:12345")
            fail("Expected decode to reject invalid prefix")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
