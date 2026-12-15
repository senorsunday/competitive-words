package com.competitivewords.app

import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.assertTrue
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Shared test fixtures for `:app` unit tests.
 * Caches the compressed bundled English lexicon and web-host client asset once per JVM run,
 * and provides reusable builders, HTTP/server harnesses, and parallel runners so tests stay fast and DRY.
 */
object AppTestFixtures {

    fun resolveAssetFile(relativePath: String): File? = listOf(
        File("src/main/assets/$relativePath"),
        File("app/src/main/assets/$relativePath")
    ).firstOrNull { it.exists() }

    /** Cached raw bytes of the bundled web-host client (`assets/web/index.html`). */
    val webClientHtmlBytes: ByteArray by lazy {
        requireNotNull(resolveAssetFile("web/index.html")) {
            "Expected bundled web client asset at src/main/assets/web/index.html"
        }.readBytes()
    }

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

    /** Builds a lightweight in-memory English [CompositeLexicon] for focused app unit tests. */
    fun lexicon(vararg words: String, splitDigraphs: Boolean = true): CompositeLexicon {
        val single = LexiconLoader.loadFromText("en", "en", "English", words.joinToString("\n"))
        return CompositeLexicon(listOf(single), splitDigraphs = splitDigraphs)
    }

    /** Standard 2-player human seats for `:app` codec and match tests. */
    fun twoHumanSeats(
        first: String = "Alice",
        second: String = "Bob",
        firstPeerId: String = "peer-a",
        secondPeerId: String = "peer-b"
    ): List<PlayerSeat> = listOf(
        PlayerSeat(0, firstPeerId, first, PlayerKind.HUMAN),
        PlayerSeat(1, secondPeerId, second, PlayerKind.HUMAN)
    )

    /** Creates an isolated temporary [LocalStorageRepository] directory. */
    fun tempStorageRepo(prefix: String = "cw-storage-test"): LocalStorageRepository =
        LocalStorageRepository(Files.createTempDirectory(prefix).toFile())

    /**
     * Minimal default [WebHostBridge] implementation so web-host tests only override
     * the methods relevant to the scenario under test.
     */
    open class StubWebHostBridge(
        private val ruleset: Ruleset = Ruleset.classic(),
        private val hostName: String = "Host",
        private val seatsProvider: () -> List<PlayerSeat> = {
            listOf(PlayerSeat(0, "host-pk", hostName, PlayerKind.HUMAN))
        },
        private val versionProvider: () -> Long = { 1L },
        private val matchProvider: () -> MatchState? = { null },
        private val joinPin: String? = null,
        private val defaultToken: String = "tok-ok",
        private val actionDefaultOk: Boolean = false
    ) : WebHostBridge {
        override fun currentStateVersion(): Long = versionProvider()
        override fun currentLobbySnapshot(): WebLobbySnapshot = WebLobbySnapshot(
            hostDisplayName = hostName,
            rulesetName = ruleset.name,
            boardWidth = ruleset.boardWidth,
            boardHeight = ruleset.boardHeight,
            topologyLabel = ruleset.topology.label,
            seats = seatsProvider()
        )
        override fun currentMatchState(): MatchState? = matchProvider()
        override fun currentAiCommentary(): AiCommentaryMessage? = null
        override fun requiredJoinPin(): String? = joinPin
        override fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult =
            WebJoinResult(true, token = defaultToken, seatIndex = 1, displayName = displayName)
        override fun resolveSeatForToken(token: String): Pair<Int, String>? =
            if (token == defaultToken) 1 to "Guest" else null
        override fun previewBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): MatchEngine.MovePreviewResult = MatchEngine.MovePreviewResult.Invalid("No match")
        override fun submitBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): WebActionResult = WebActionResult(actionDefaultOk)
        override fun submitBrowserSwap(token: String, tileIds: List<Int>): WebActionResult =
            WebActionResult(actionDefaultOk)
        override fun submitBrowserPass(token: String): WebActionResult = WebActionResult(actionDefaultOk)
        override fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult =
            WebActionResult(actionDefaultOk)
        override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
    }

    /** Starts an ephemeral loopback [LocalWebHostServer], runs [block], and guarantees clean shutdown. */
    inline fun withLocalWebHostServer(
        bridge: WebHostBridge,
        htmlBytes: ByteArray = "<html>ok</html>".toByteArray(),
        block: (server: LocalWebHostServer, port: Int) -> Unit
    ) {
        val server = LocalWebHostServer({ htmlBytes }, bridge)
        val started = CountDownLatch(1)
        var boundPort = -1
        server.start(
            preferredPort = 0,
            bindAddress = InetAddress.getLoopbackAddress(),
            onStarted = { p, _ ->
                boundPort = p
                started.countDown()
            }
        )
        assertTrue("LocalWebHostServer should start within 5s", started.await(5, TimeUnit.SECONDS))
        assertTrue("LocalWebHostServer should bind to a valid port", boundPort > 0)
        try {
            block(server, boundPort)
        } finally {
            server.stop()
        }
    }

    fun httpGet(urlStr: String): Pair<Int, String> {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.readText().orEmpty()
        conn.disconnect()
        return code to body
    }

    fun httpPost(urlStr: String, jsonBody: String): Pair<Int, String> {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.outputStream.use { it.write(jsonBody.toByteArray(StandardCharsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.readText().orEmpty()
        conn.disconnect()
        return code to body
    }

    /** Executes independent CPU-bound test cases in parallel and rethrows the first failure cleanly. */
    fun <T> runParallel(items: List<T>, maxThreads: Int = 3, task: (T) -> Unit) {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, maxThreads)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val futures = items.map { item -> pool.submit(Callable { task(item) }) }
            for (future in futures) {
                try {
                    future.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            pool.shutdown()
        }
    }

    /** Builds a clean 2-player [MatchState] with real dealt racks from Classic English rules. */
    fun sampleMatchState(matchId: String = "app-test-match-1"): MatchState {
        val ruleset = Ruleset.classic()
        val seats = twoHumanSeats(firstPeerId = "peer-device-a", secondPeerId = "peer-device-b")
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
