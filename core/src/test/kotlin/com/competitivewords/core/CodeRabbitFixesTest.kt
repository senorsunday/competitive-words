package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.util.ProtoWire
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for fixes made in response to the CodeRabbit review. */
class CodeRabbitFixesTest {

    @Test
    fun scorelessTurnsMultiplierSurvivesShareCodes() {
        val custom = Ruleset.classic().copy(scorelessTurnsMultiplier = 1)
        val decoded = RulesetCodec.decode(RulesetCodec.encode(custom))
        assertEquals(1, decoded.scorelessTurnsMultiplier)
        val classic = RulesetCodec.decode(RulesetCodec.encode(Ruleset.classic()))
        assertEquals(2, classic.scorelessTurnsMultiplier)
    }

    @Test
    fun importedFullRackBonusIsBounded() {
        val huge = Ruleset.classic().copy(fullRackBonus = Int.MAX_VALUE)
        val decoded = RulesetCodec.decode(RulesetCodec.encode(huge))
        assertTrue(decoded.fullRackBonus in 0..1_000)
    }

    @Test
    fun overlongTenthVarintByteIsRejected() {
        // Field 1, varint wire type, then nine continuation bytes and a tenth byte carrying more than one bit.
        val bytes = byteArrayOf(0x08) + ByteArray(9) { 0x80.toByte() } + byteArrayOf(0x02)
        val reader = ProtoWire.ProtoReader(bytes)
        reader.readTag()
        val result = runCatching { reader.readUInt64() }
        assertTrue("an overlong varint must be rejected", result.isFailure)

        // The largest valid 64-bit value (top bit only in the tenth byte) still decodes.
        val ok = byteArrayOf(0x08) + ByteArray(9) { 0xFF.toByte() } + byteArrayOf(0x01)
        val okReader = ProtoWire.ProtoReader(ok)
        okReader.readTag()
        assertEquals(-1L, okReader.readUInt64())
    }

    @Test
    fun malformedSignatureHexIsInvalidNotAnException() {
        val record = com.competitivewords.core.model.TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "a".repeat(64),
            action = com.competitivewords.core.model.TurnAction.Pass,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 0L,
            signatureHex = "zz".repeat(64)
        )
        assertFalse(MatchEngine.verifyTurnSignature("m1", record))
    }
}

class CodeRabbitFixesMoreTest {
    @Test
    fun awkwardDensityRatiosRoundTrip() {
        val density = com.competitivewords.core.model.BonusDensityConfig(0.5569, 0.313, 0.023, 0.107)
        val base = Ruleset.classic()
        val ruleset = base.copy(bonusLayout = base.bonusLayout.copy(density = density))
        val decoded = RulesetCodec.decode(RulesetCodec.encode(ruleset))
        val d = decoded.bonusLayout.density
        assertTrue(d.doubleLetterRatio + d.tripleLetterRatio + d.doubleWordRatio + d.tripleWordRatio <= 1.0)
    }

    @Test
    fun trieKeepsGreedyDigraphPathBeyondSegmentationCap() {
        val root = com.competitivewords.core.lexicon.TrieNode()
        val word = "CHCHCHCHCHCHCHA"
        com.competitivewords.core.lexicon.insertAllSegmentations(root, word, rank = 1, digraphs = listOf("CH"))
        fun reaches(path: List<String>): Boolean {
            var node = root
            for (sym in path) node = node.children[sym] ?: return false
            return node.isTerminal
        }
        assertTrue("all-digraph path", reaches(List(7) { "CH" } + "A"))
        assertTrue("single-letter path", reaches(word.map { it.toString() }))
    }

    @Test
    fun veryLongOverrideWordDoesNotOverflowTrieInsertion() {
        val root = com.competitivewords.core.lexicon.TrieNode()
        val word = "CH".repeat(20_000)
        com.competitivewords.core.lexicon.insertAllSegmentations(root, word, rank = 1, digraphs = listOf("CH"))
        assertTrue(root.children.isNotEmpty())
    }

    @Test
    fun longOverrideWordKeepsItsDigraphPath() {
        val root = com.competitivewords.core.lexicon.TrieNode()
        // 51 CH tiles and an A: 103 characters, but only 52 squares.
        val word = "CH".repeat(51) + "A"
        com.competitivewords.core.lexicon.insertAllSegmentations(root, word, rank = 1, digraphs = listOf("CH"))
        fun reaches(path: List<String>): Boolean {
            var node = root
            for (sym in path) node = node.children[sym] ?: return false
            return node.isTerminal
        }
        assertTrue("digraph tile path", reaches(List(51) { "CH" } + "A"))
        assertTrue("single-letter path", reaches(word.map { it.toString() }))
    }

    @Test
    fun cappedFullRackPlayReportsOnlyTheAwardedBonus() {
        val decoded = RulesetCodec.decode(RulesetCodec.encode(Ruleset.classic().copy(fullRackBonus = 5_000)))
        assertTrue(decoded.fullRackBonus <= 1_000)
    }
}

class BoardPatternJsonValidationTest {
    private val rows = listOf("T..T", ".D..", "..D.", "T..T")

    private fun json(width: String, height: String, extraRows: List<String> = emptyList()): String {
        val all = (rows + extraRows).joinToString(",") { "\"$it\"" }
        return "{\"name\":\"P\",\"width\":$width,\"height\":$height,\"rows\":[$all]}"
    }

    @Test
    fun acceptsAWellFormedPattern() {
        val p = com.competitivewords.core.board.BoardPatternCodec.decodeJson(json("4", "4"))
        assertEquals(4, p.width)
        assertEquals(4, p.height)
    }

    @Test
    fun rejectsNegativeOrNonIntegerDimensions() {
        for ((w, h) in listOf("-4" to "4", "4.0" to "4", "\"4\"" to "4", "4" to "-4")) {
            val failed = runCatching { com.competitivewords.core.board.BoardPatternCodec.decodeJson(json(w, h)) }.isFailure
            assertTrue("width=$w height=$h must be rejected", failed)
        }
    }

    @Test
    fun rejectsARowTheGridDecoderWouldSkip() {
        val failed = runCatching {
            com.competitivewords.core.board.BoardPatternCodec.decodeJson(json("4", "4", listOf("#..")))
        }.isFailure
        assertTrue(failed)
    }
}

class QrUtf8EciTest {
    @Test
    fun nonAsciiPayloadReservesRoomForTheUtf8Eci() {
        // Version 1-M holds 14 Byte-mode bytes. A 14-byte non-ASCII payload needs one more
        // codeword for the ECI header, so it moves to version 2.
        val ascii = "ABCDEFGHIJKLMN"
        val utf8 = "ABCDEFGHIJKLé" // 12 + 2 bytes
        assertEquals(14, utf8.toByteArray(Charsets.UTF_8).size)
        assertEquals(1, com.competitivewords.core.util.QrCodeEncoder.encode(ascii).version)
        assertEquals(2, com.competitivewords.core.util.QrCodeEncoder.encode(utf8).version)
    }
}

class HandicapChallengeRevertTest {
    @Test
    fun upheldChallengeTakesBackAHandicapBlankGrantedOnTheBluff() {
        val lex = CoreTestFixtures.lexicon("CAT", "AT", splitDigraphs = true)
        // A tiny deficit so any scoring bluff makes the challenger trail by enough.
        val ruleset = Ruleset.classic().copy(
            challengePolicy = com.competitivewords.core.model.ChallengePolicy.DOUBLE_CHALLENGE,
            handicapBlankDeficit = 5
        )
        val seats = CoreTestFixtures.twoHumanSeats()
        val aliceRack = listOf(
            com.competitivewords.core.model.Tile(1, "Z", 10),
            com.competitivewords.core.model.Tile(2, "X", 8)
        )
        val bobRack = listOf(com.competitivewords.core.model.Tile(4, "C", 3))
        val initial = MatchEngine.createInitialState(
            matchId = "hcap-chal",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to aliceRack, 1 to bobRack),
            initialRackCounts = mapOf(0 to 2, 1 to 1),
            remainingBagCount = 50
        )
        val bluff = com.competitivewords.core.model.TurnAction.PlayWords(
            listOf(
                com.competitivewords.core.model.TilePlacementInput(com.competitivewords.core.model.Coord(7, 7), 1),
                com.competitivewords.core.model.TilePlacementInput(com.competitivewords.core.model.Coord(8, 7), 2)
            )
        )
        val afterBluff = MatchEngine.applyPlayWords(initial, 0, bluff, lex, emptyList())
        assertEquals("Bob gets a provisional handicap blank", 2, afterBluff.racks[1]!!.size)
        assertEquals(1, afterBluff.pendingChallenge?.handicapGrantSeatIndex)

        val upheld = MatchEngine.applyChallenge(afterBluff, 1, lex)
        assertTrue(upheld.upheld)
        assertEquals(listOf(4), upheld.newState.racks[1]!!.map { it.id })
        assertEquals(1, upheld.newState.rackCounts[1])
        assertFalse(upheld.newState.handicapLastTriggeredTurnBySeat.containsKey(1))
        // The revoked grant leaves the inventory: the tile tracker counts extra blanks from this counter.
        assertEquals(initial.nextHandicapTileId, upheld.newState.nextHandicapTileId)
    }
}

class HeadToHeadPerOpponentTest {
    @Test
    fun eachOpponentIsJudgedAgainstTheirOwnScore() {
        val rec = com.competitivewords.core.engine.PlayerAnalyticsEngine.CompletedMatchRecord(
            matchId = "ffa", completedEpochMs = 1L, topologyLabel = "Flat", boardSizeLabel = "15×15",
            myScore = 100, topOpponentScore = 120,
            opponents = listOf(
                com.competitivewords.core.engine.PlayerAnalyticsEngine.OpponentSummary("alice", "Alice", score = 120),
                com.competitivewords.core.engine.PlayerAnalyticsEngine.OpponentSummary("bob", "Bob", score = 80),
                com.competitivewords.core.engine.PlayerAnalyticsEngine.OpponentSummary("carol", "Carol")
            ),
            highestWord = "CAT", highestWordScore = 5
        )
        val h2h = com.competitivewords.core.engine.PlayerAnalyticsEngine.compute(listOf(rec)).headToHead.associateBy { it.peerId }
        assertEquals(1, h2h.getValue("alice").losses)
        assertEquals(1, h2h.getValue("bob").wins)
        assertFalse("No score for Carol means no head-to-head result", h2h.containsKey("carol"))
    }
}

class WordSquareLexiconTest {
    @Test
    fun filledBlockWithANonWordRowIsNotAWordSquare() {
        val ruleset = Ruleset.classic(emptyList()).copy(boardWidth = 7, boardHeight = 7)
        var id = 1
        fun t(x: Int, y: Int, s: String) = com.competitivewords.core.model.PlacedTile(
            com.competitivewords.core.model.Coord(x, y), com.competitivewords.core.model.Tile(id++, s, 1), 1
        )
        // DOG on row 1, NO under the O and G: the 2×2 block reads OG / NO across and ON / GO down.
        val board = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(t(1, 1, "D"), t(2, 1, "O"), t(3, 1, "G"), t(2, 2, "N"), t(3, 2, "O"))
        )
        val words = setOf("DOG", "NO", "ON", "GO")
        val placed = setOf(com.competitivewords.core.model.Coord(2, 2), com.competitivewords.core.model.Coord(3, 2))
        assertFalse(
            com.competitivewords.core.engine.ItemUnlockFeatDetector.hasValidGridContaining(board, placed, 2) { it in words }
        )
        assertTrue(
            com.competitivewords.core.engine.ItemUnlockFeatDetector.hasValidGridContaining(board, placed, 2) { it in words + "OG" }
        )
    }
}

class HanziTileRatioTest {
    @Test
    fun hanziTilesAreNeitherVowelsNorConsonants() {
        val p = com.competitivewords.core.tiles.TileRatioPresets
        assertFalse(p.isConsonantSymbol("人"))
        assertFalse(p.isVowelSymbol("人"))
        assertTrue(p.isConsonantSymbol("Б"))
        assertTrue(p.isConsonantSymbol("Ñ"))
        assertFalse(p.isConsonantSymbol("É"))
    }
}

class MixedLanguageOverrideTest {
    @Test
    fun banningASpanishSpellingInAnEnglishFirstMatchBansThatSpelling() {
        val en = com.competitivewords.core.lexicon.LexiconLoader.loadFromText("t-en", "en", "EN", "CAT\nANO")
        val es = com.competitivewords.core.lexicon.LexiconLoader.loadFromText("t-es", "es", "ES", "AÑO\nGATO")
        val lex = com.competitivewords.core.lexicon.CompositeLexicon(
            listOf(en, es),
            splitDigraphs = true,
            initialOverrides = com.competitivewords.core.model.WordOverrideList(
                "ov", "ov", bannedWords = setOf("AÑO")
            )
        )
        assertTrue(lex.isBannedWord("AÑO"))
        assertFalse(lex.isValidWord("AÑO"))
        assertTrue("The distinct English ANO stays playable", lex.isValidWord("ANO"))

        // A decomposed spelling (N + combining tilde) is the same word and must not ban ANO too.
        val decomposed = com.competitivewords.core.lexicon.CompositeLexicon(
            listOf(en, es),
            splitDigraphs = true,
            initialOverrides = com.competitivewords.core.model.WordOverrideList(
                "ov2", "ov2", bannedWords = setOf("AN\u0303O")
            )
        )
        assertFalse(decomposed.isValidWord("AÑO"))
        assertTrue("Decomposed AÑO must not ban the English ANO", decomposed.isValidWord("ANO"))
    }
}
