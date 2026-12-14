package com.competitivewords.app

import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream

/**
 * Shared test fixtures for `:app` unit tests.
 * Caches the compressed bundled English lexicon once per JVM run and provides temp-storage
 * and match-history builders so tests stay fast and DRY.
 */
object AppTestFixtures {

    fun resolveAssetFile(relativePath: String): File? = listOf(
        File("src/main/assets/$relativePath"),
        File("app/src/main/assets/$relativePath")
    ).firstOrNull { it.exists() }

    /** Parses the full bundled ENABLE1 English lexicon once per JVM run. */
    val bundledEnglishSingleLexicon: SingleLexicon by lazy {
        val lexFile = requireNotNull(resolveAssetFile("lexicons/en-open.lex")) {
            "Expected bundled ENABLE1 lexicon at src/main/assets/lexicons/en-open.lex"
        }
        lexFile.inputStream().use { raw ->
            GZIPInputStream(raw).use { gz ->
                LexiconLoader.loadFromStream("en-open", "en", "English (ENABLE1 Open)", gz)
            }
        }
    }

    /** Shared warm [CompositeLexicon] backed by [bundledEnglishSingleLexicon]. */
    val bundledEnglishLexicon: CompositeLexicon by lazy {
        CompositeLexicon(listOf(bundledEnglishSingleLexicon), splitDigraphs = true)
    }

    /** Creates an isolated temporary [LocalStorageRepository] directory. */
    fun tempStorageRepo(prefix: String = "cw-storage-test"): LocalStorageRepository =
        LocalStorageRepository(Files.createTempDirectory(prefix).toFile())

    /** Builds a clean 2-player [MatchState] with real dealt racks from Classic English rules. */
    fun sampleMatchState(matchId: String = "app-test-match-1"): MatchState {
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "peer-device-a", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "peer-device-b", "Bob", PlayerKind.HUMAN)
        )
        val fullBag = LanguageRegistry.resolveTileDistribution(ruleset).expandToBagTiles()
        val rack0 = fullBag.take(7)
        val rack1 = fullBag.drop(7).take(7)
        val remaining = fullBag.drop(14)
        return MatchEngine.createInitialState(
            matchId = matchId,
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = remaining.size
        )
    }

    /** Builds a realistic completed [MatchHistoryEntry] with final board and turn records. */
    fun sampleMatchHistoryEntry(
        matchId: String = "hist-sample-1",
        withFinalBoard: Boolean = true
    ): MatchHistoryEntry {
        val placed = mapOf(
            Coord(3, 3) to PlacedTile(Coord(3, 3), Tile(1, "C", 3), placedOnTurn = 1),
            Coord(4, 3) to PlacedTile(Coord(4, 3), Tile(2, "A", 1), placedOnTurn = 1),
            Coord(5, 3) to PlacedTile(Coord(5, 3), Tile(3, "", 0, isBlank = true, assignedBlankSymbol = "T"), placedOnTurn = 1),
            Coord(4, 4) to PlacedTile(Coord(4, 4), Tile(4, "R", 1), placedOnTurn = 2),
            Coord(4, 5) to PlacedTile(Coord(4, 5), Tile(5, "T", 1), placedOnTurn = 2)
        )
        val board = Board(
            width = 7,
            height = 7,
            topology = BoardTopology(),
            bonusSquares = mapOf(Coord(3, 3) to BonusSquareType.DOUBLE_WORD),
            startZone = StartZone(3..3, 3..3),
            placedTiles = placed
        )
        val records = listOf(
            TurnRecord(
                turnNumber = 1,
                seatIndex = 0,
                playerId = "p0",
                action = TurnAction.PlayWords(
                    listOf(
                        TilePlacementInput(Coord(3, 3), 1),
                        TilePlacementInput(Coord(4, 3), 2),
                        TilePlacementInput(Coord(5, 3), 3, "T")
                    )
                ),
                formedWords = listOf(
                    FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(3, 3), Coord(4, 3), Coord(5, 3)), score = 10)
                ),
                scoreDelta = 10,
                timestampEpochMs = 1_700_000_000_000L
            ),
            TurnRecord(
                turnNumber = 2,
                seatIndex = 1,
                playerId = "p1",
                action = TurnAction.PlayWords(
                    listOf(
                        TilePlacementInput(Coord(4, 4), 4),
                        TilePlacementInput(Coord(4, 5), 5)
                    )
                ),
                formedWords = listOf(
                    FormedWord("ART", Axis.VERTICAL, listOf(Coord(4, 3), Coord(4, 4), Coord(4, 5)), score = 6)
                ),
                scoreDelta = 6,
                timestampEpochMs = 1_700_000_005_000L
            )
        )
        return MatchHistoryEntry(
            matchId = matchId,
            rulesetName = "Classic 7×7",
            boardSizeLabel = "7×7",
            topologyLabel = "Flat",
            completedEpochMs = 1_700_000_010_000L,
            playerNamesBySeat = mapOf(0 to "Alice", 1 to "Bob"),
            playerIdsBySeat = mapOf(0 to "p0", 1 to "p1"),
            finalScores = mapOf(0 to 10, 1 to 6),
            highestWord = "CAT",
            highestWordScore = 10,
            totalTurns = 2,
            endReason = "Bag empty",
            finalBoard = if (withFinalBoard) board else null,
            turnSummaries = listOf("#1 Alice: CAT (+10)", "#2 Bob: ART (+6)"),
            playTurnRecords = records
        )
    }
}
