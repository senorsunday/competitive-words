package com.competitivewords.app

import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * End-to-end HTTP integration test for [LocalWebHostServer]:
 * verifies serving index.html, browser player join, strict rack privacy,
 * live preview, authoritative word play, played-tile score inspection, and state polling.
 */
class LocalWebHostServerTest {

    private fun testLexicon(): CompositeLexicon {
        val single = LexiconLoader.loadFromText("en", "en", "English", "CAT\nCATS\nAT\nTEA")
        return CompositeLexicon(listOf(single), splitDigraphs = true)
    }

    @Test
    fun localWebHostServesClientEnforcesRackPrivacyAndHandlesGameplayOverHttp() {
        val htmlCandidates = listOf(
            File("src/main/assets/web/index.html"),
            File("app/src/main/assets/web/index.html")
        )
        val htmlFile = htmlCandidates.firstOrNull { it.exists() }
        assertNotNull("Expected web client asset at assets/web/index.html", htmlFile)
        val htmlBytes = htmlFile!!.readBytes()

        val lex = testLexicon()
        val ruleset = Ruleset.classic()
        val version = AtomicLong(1L)
        var lobbySeats = listOf(PlayerSeat(0, "host-pk", "Host", PlayerKind.HUMAN))
        var matchState: MatchState? = null
        var joinedToken: String? = null

        val bridge = object : WebHostBridge {
            override fun currentStateVersion(): Long = version.get()
            override fun currentLobbySnapshot() = WebLobbySnapshot(
                hostDisplayName = "Host",
                rulesetName = ruleset.name,
                boardWidth = ruleset.boardWidth,
                boardHeight = ruleset.boardHeight,
                topologyLabel = ruleset.topology.label,
                seats = lobbySeats
            )
            override fun currentMatchState(): MatchState? = matchState
            override fun currentAiCommentary(): AiCommentaryMessage? = null
            override fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult {
                val tok = "tok-grandma"
                joinedToken = tok
                lobbySeats = lobbySeats + PlayerSeat(1, "web-grandma", displayName, PlayerKind.HUMAN)
                version.incrementAndGet()
                return WebJoinResult(true, token = tok, seatIndex = 1, displayName = displayName)
            }
            override fun resolveSeatForToken(token: String): Pair<Int, String>? =
                if (token == joinedToken) 1 to "Grandma" else null

            override fun previewBrowserPlay(
                token: String,
                placements: List<TilePlacementInput>,
                chosenLoopStarts: Map<String, Int>
            ): MatchEngine.MovePreviewResult {
                val m = matchState ?: return MatchEngine.MovePreviewResult.Invalid("No match")
                return MatchEngine.previewPlay(m, 1, TurnAction.PlayWords(placements, chosenLoopStarts), lex)
            }

            override fun submitBrowserPlay(
                token: String,
                placements: List<TilePlacementInput>,
                chosenLoopStarts: Map<String, Int>
            ): WebActionResult {
                val m = matchState ?: return WebActionResult(false, error = "No match")
                val action = TurnAction.PlayWords(placements, chosenLoopStarts)
                val prev = MatchEngine.previewPlay(m, 1, action, lex)
                if (prev !is MatchEngine.MovePreviewResult.Valid) {
                    return WebActionResult(false, error = "Invalid")
                }
                matchState = MatchEngine.applyPlayWords(m, 1, action, lex, emptyList())
                version.incrementAndGet()
                return WebActionResult(true, scoreDelta = prev.totalScore, formedWords = prev.formedWords.map { it.word })
            }

            override fun submitBrowserSwap(token: String, tileIds: List<Int>) = WebActionResult(true)
            override fun submitBrowserPass(token: String) = WebActionResult(true)
            override fun submitBrowserResign(token: String): WebActionResult {
                val m = matchState ?: return WebActionResult(false, error = "No match")
                matchState = MatchEngine.applyResign(m, 1)
                version.incrementAndGet()
                return WebActionResult(true)
            }
            override fun submitBrowserOverride(token: String, word: String, isBan: Boolean) = WebActionResult(true)
            override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? =
                matchState?.let { TileInspector.inspectPlayedTile(it, coord) }
        }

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
        assertTrue("Server should start within 5s", started.await(5, TimeUnit.SECONDS))
        assertTrue("Server should bind to a valid port", boundPort > 0)

        try {
            val base = "http://127.0.0.1:$boundPort"

            // 1. GET / serves self-contained HTML client
            val (htmlCode, htmlBody) = httpGet("$base/")
            assertEquals(200, htmlCode)
            assertTrue(htmlBody.contains("Competitive Words"))
            assertTrue(htmlBody.contains("/api/join"))

            // 2. POST /api/join adds Grandma as Seat 1
            val (joinCode, joinBody) = httpPost("$base/api/join", """{"name":"Grandma"}""")
            assertEquals(200, joinCode)
            val joinJson = JSONObject(joinBody)
            assertTrue(joinJson.getBoolean("ok"))
            val token = joinJson.getString("token")
            assertEquals(1, joinJson.getInt("seatIndex"))

            // 3. Start match where Host has secret tile 'Z' and Grandma has C, A, T; Host passes so it's Grandma's turn
            val hostRack = listOf(Tile(10, "Z", 10))
            val grandmaRack = listOf(Tile(20, "C", 3), Tile(21, "A", 1), Tile(22, "T", 1))
            matchState = MatchEngine.createInitialState(
                matchId = "web-test-1",
                ruleset = ruleset,
                seats = lobbySeats,
                initialRacks = mapOf(0 to hostRack, 1 to grandmaRack),
                initialRackCounts = mapOf(0 to 1, 1 to 3),
                remainingBagCount = 50
            ).let { MatchEngine.applyPass(it, 0) }
            version.incrementAndGet()

            // 4. GET /api/state returns ONLY Grandma's rack (strict privacy: Host's Z is never in yourRack,
            //    and Host's Z remains remaining=1 in unseenSummary so Grandma cannot deduce Host's hand!)
            val (stateCode, stateBody) = httpGet("$base/api/state?token=$token")
            assertEquals(200, stateCode)
            val stateJson = JSONObject(stateBody)
            assertEquals("IN_PROGRESS", stateJson.getString("phase"))
            assertEquals("CLASSIC_IVORY", stateJson.getString("hostBoardTheme"))
            assertTrue(stateJson.getJSONObject("you").getBoolean("isYourTurn"))
            val matchObj = stateJson.getJSONObject("match")
            val yourRack = matchObj.getJSONArray("yourRack")
            assertEquals(3, yourRack.length())
            assertFalse("Host's secret Z tile must never appear in browser yourRack", yourRack.toString().contains("\"symbol\":\"Z\""))
            val unseenEntries = matchObj.getJSONObject("unseenSummary").getJSONArray("entries")
            var unseenZ = -1
            for (i in 0 until unseenEntries.length()) {
                val e = unseenEntries.getJSONObject(i)
                if (e.getString("symbol") == "Z") unseenZ = e.getInt("remaining")
            }
            assertEquals("Host's hidden Z must remain unseen (remaining=1) to Grandma", 1, unseenZ)
            val symbolPoints = matchObj.getJSONObject("symbolPoints")
            assertEquals("symbolPoints must expose point values for grouped blank picking", 10, symbolPoints.getInt("Z"))
            assertEquals(1, symbolPoints.getInt("A"))

            // 4b. Spectator GET /api/state (no token) sees live board/scores with ZERO player rack tiles leaked (Issue #13)
            val (specCode, specBody) = httpGet("$base/api/state")
            assertEquals(200, specCode)
            val specJson = JSONObject(specBody)
            assertTrue("Spectator must have null you object", specJson.isNull("you"))
            assertEquals("Spectator must never receive any player's rack", 0, specJson.getJSONObject("match").getJSONArray("yourRack").length())

            // 5. Polling with same version returns unchanged=true; long-polling (?waitMs) wakes immediately on notifyStateChanged() (Issue #14)
            val curVer = stateJson.getLong("version")
            val (_, unchangedBody) = httpGet("$base/api/state?token=$token&version=$curVer")
            assertTrue(JSONObject(unchangedBody).getBoolean("unchanged"))

            val wakeTrigger = Thread {
                Thread.sleep(150)
                version.incrementAndGet()
                server.notifyStateChanged()
            }.apply { start() }
            val lpStart = System.currentTimeMillis()
            val (lpCode, lpBody) = httpGet("$base/api/state?token=$token&version=$curVer&waitMs=3500")
            val lpElapsed = System.currentTimeMillis() - lpStart
            wakeTrigger.join(2000)
            assertEquals(200, lpCode)
            val lpJson = JSONObject(lpBody)
            assertFalse("Long-poll should return updated state, not unchanged", lpJson.getBoolean("unchanged"))
            assertEquals(curVer + 1, lpJson.getLong("version"))
            assertTrue("Long-poll should wake well before 3500ms timeout (took ${lpElapsed}ms)", lpElapsed < 2000)

            // 5b. POST /api/preview for an invalid off-center placement returns structured code
            val badPreviewPayload = """{
                "token": "$token",
                "placements": [
                    {"x": 0, "y": 0, "tileId": 20},
                    {"x": 1, "y": 0, "tileId": 21}
                ]
            }"""
            val (badPrevCode, badPrevBody) = httpPost("$base/api/preview", badPreviewPayload)
            assertEquals(200, badPrevCode)
            val badPrevJson = JSONObject(badPrevBody)
            assertEquals("INVALID", badPrevJson.getString("kind"))
            assertEquals("FIRST_PLAY_START_ZONE", badPrevJson.getString("code"))
            assertEquals("NONE", matchObj.getString("clockMode"))

            // 6. POST /api/preview & POST /api/play CAT across center (7,7)..(9,7)
            val playPayload = """{
                "token": "$token",
                "placements": [
                    {"x": 7, "y": 7, "tileId": 20},
                    {"x": 8, "y": 7, "tileId": 21},
                    {"x": 9, "y": 7, "tileId": 22}
                ]
            }"""
            val (prevCode, prevBody) = httpPost("$base/api/preview", playPayload)
            assertEquals(200, prevCode)
            val prevJson = JSONObject(prevBody)
            assertEquals("VALID", prevJson.getString("kind"))
            assertEquals(10, prevJson.getInt("totalScore")) // (3+1+1) * 2W center = 10

            val (playCode, playBody) = httpPost("$base/api/play", playPayload)
            assertEquals(200, playCode)
            val playJson = JSONObject(playBody)
            assertTrue(playJson.getBoolean("ok"))
            assertEquals(10, playJson.getInt("scoreDelta"))

            // 6b. State now exposes lastPlayTurn == 2 and structured turnHistory entries
            val (_, afterPlayBody) = httpGet("$base/api/state?token=$token")
            val afterMatch = JSONObject(afterPlayBody).getJSONObject("match")
            assertEquals(2, afterMatch.getInt("lastPlayTurn"))
            val historyArr = afterMatch.getJSONArray("turnHistory")
            assertEquals(2, historyArr.length())
            assertEquals("PASS", historyArr.getJSONObject(0).getString("kind"))
            assertEquals("PLAY", historyArr.getJSONObject(1).getString("kind"))

            // 7. GET /api/inspect returns played-tile breakdown for C at (7,7)
            val (inspCode, inspBody) = httpGet("$base/api/inspect?x=7&y=7")
            assertEquals(200, inspCode)
            val inspJson = JSONObject(inspBody)
            assertEquals("C", inspJson.getString("symbol"))
            assertEquals("Grandma", inspJson.getString("placedByName"))
            assertEquals(1, inspJson.getJSONArray("words").length())
            assertEquals("CAT", inspJson.getJSONArray("words").getJSONObject(0).getString("word"))

            // 8. POST /api/resign finishes the match cleanly (Issue #13)
            val (resignCode, resignBody) = httpPost("$base/api/resign", """{"token":"$token"}""")
            assertEquals(200, resignCode)
            assertTrue(JSONObject(resignBody).getBoolean("ok"))
            val (_, finishedBody) = httpGet("$base/api/state?token=$token")
            val finishedMatch = JSONObject(finishedBody).getJSONObject("match")
            assertEquals("FINISHED", finishedMatch.getString("status"))
            assertEquals("ALL_OPPONENTS_RESIGNED", finishedMatch.getString("endCode"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun localWebHostSupportsChallengeModeOverHttp() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic().copy(challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE)
        val version = AtomicLong(1L)
        val seats = listOf(
            PlayerSeat(0, "host-pk", "Host", PlayerKind.HUMAN),
            PlayerSeat(1, "web-guest", "Guest", PlayerKind.HUMAN)
        )
        var matchState: MatchState = MatchEngine.createInitialState(
            matchId = "web-chal-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(
                0 to listOf(Tile(1, "Z", 10), Tile(2, "X", 8)),
                1 to listOf(Tile(3, "C", 3), Tile(4, "A", 1), Tile(5, "T", 1))
            ),
            initialRackCounts = mapOf(0 to 2, 1 to 3),
            remainingBagCount = 50
        ).let {
            // Host bluffs "ZX" across center — provisionally placed with pendingChallenge!
            MatchEngine.applyPlayWords(
                it,
                0,
                TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 1), TilePlacementInput(Coord(8, 7), 2))),
                lex,
                emptyList()
            )
        }

        val bridge = object : WebHostBridge {
            override fun currentStateVersion(): Long = version.get()
            override fun currentLobbySnapshot() = WebLobbySnapshot("Host", ruleset.name, 15, 15, "Flat", seats)
            override fun currentMatchState(): MatchState = matchState
            override fun currentAiCommentary(): AiCommentaryMessage? = null
            override fun joinBrowserPlayer(displayName: String, existingToken: String?) = WebJoinResult(true, token = "tok-1", seatIndex = 1, displayName = "Guest")
            override fun resolveSeatForToken(token: String) = if (token == "tok-1") 1 to "Guest" else null
            override fun previewBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                MatchEngine.previewPlay(matchState, 1, TurnAction.PlayWords(placements, chosenLoopStarts), lex)
            override fun submitBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) = WebActionResult(true)
            override fun submitBrowserSwap(token: String, tileIds: List<Int>) = WebActionResult(true)
            override fun submitBrowserPass(token: String) = WebActionResult(true)
            override fun submitBrowserChallenge(token: String): WebActionResult {
                val outcome = MatchEngine.applyChallenge(matchState, 1, lex)
                matchState = outcome.newState
                version.incrementAndGet()
                return WebActionResult(ok = true)
            }
            override fun submitBrowserOverride(token: String, word: String, isBan: Boolean) = WebActionResult(true)
            override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
        }

        val server = LocalWebHostServer({ "<html></html>".toByteArray() }, bridge)
        val started = CountDownLatch(1)
        var boundPort = -1
        server.start(0, InetAddress.getLoopbackAddress(), onStarted = { p, _ -> boundPort = p; started.countDown() })
        assertTrue(started.await(5, TimeUnit.SECONDS))
        try {
            val base = "http://127.0.0.1:$boundPort"
            val (_, stBody) = httpGet("$base/api/state?token=tok-1")
            val m = JSONObject(stBody).getJSONObject("match")
            assertEquals("DOUBLE_CHALLENGE", m.getString("challengePolicy"))
            val pc = m.getJSONObject("pendingChallenge")
            assertEquals(0, pc.getInt("moverSeatIndex"))
            assertEquals("ZX", pc.getJSONArray("words").getString(0))

            // Browser guest challenges Host's bluff via POST /api/challenge -> board cleared!
            val (code, body) = httpPost("$base/api/challenge", """{"token":"tok-1"}""")
            assertEquals(200, code)
            assertTrue(JSONObject(body).getBoolean("ok"))
            val (_, afterBody) = httpGet("$base/api/state?token=tok-1")
            val afterMatch = JSONObject(afterBody).getJSONObject("match")
            assertEquals(0, afterMatch.getJSONArray("placedTiles").length())
            assertFalse(afterMatch.has("pendingChallenge"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun localWebHostEnforcesJoinPinAndSecurityHeaders() {
        val ruleset = Ruleset.classic()
        val version = AtomicLong(1L)
        var lobbySeats = listOf(PlayerSeat(0, "host-pk", "Host", PlayerKind.HUMAN))
        var issuedToken: String? = null

        val bridge = object : WebHostBridge {
            override fun currentStateVersion(): Long = version.get()
            override fun currentLobbySnapshot() = WebLobbySnapshot("Host", ruleset.name, 15, 15, "Flat", lobbySeats)
            override fun currentMatchState(): MatchState? = null
            override fun currentAiCommentary(): AiCommentaryMessage? = null
            override fun requiredJoinPin(): String = "4829"
            override fun invalidPinErrorMessage(): String = "Wrong PIN"
            override fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult {
                val tok = existingToken ?: "tok-pin-1"
                issuedToken = tok
                if (lobbySeats.none { it.seatIndex == 1 }) {
                    lobbySeats = lobbySeats + PlayerSeat(1, "web-1", displayName, PlayerKind.HUMAN)
                }
                version.incrementAndGet()
                return WebJoinResult(true, token = tok, seatIndex = 1, displayName = displayName)
            }
            override fun resolveSeatForToken(token: String): Pair<Int, String>? =
                if (token == issuedToken) 1 to "Guest" else null
            override fun previewBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                MatchEngine.MovePreviewResult.Invalid("No match")
            override fun submitBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                WebActionResult(false)
            override fun submitBrowserSwap(token: String, tileIds: List<Int>) = WebActionResult(false)
            override fun submitBrowserPass(token: String) = WebActionResult(false)
            override fun submitBrowserOverride(token: String, word: String, isBan: Boolean) = WebActionResult(false)
            override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
        }

        val server = LocalWebHostServer({ "<html>ok</html>".toByteArray() }, bridge)
        val started = CountDownLatch(1)
        var boundPort = -1
        server.start(0, InetAddress.getLoopbackAddress(), onStarted = { p, _ -> boundPort = p; started.countDown() })
        assertTrue(started.await(5, TimeUnit.SECONDS))
        try {
            val base = "http://127.0.0.1:$boundPort"

            // Security headers and requiresPin=true in /api/info
            val infoConn = (URL("$base/api/info").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
            }
            assertEquals(200, infoConn.responseCode)
            assertEquals("nosniff", infoConn.getHeaderField("X-Content-Type-Options"))
            assertEquals("DENY", infoConn.getHeaderField("X-Frame-Options"))
            assertEquals("no-referrer", infoConn.getHeaderField("Referrer-Policy"))
            val infoJson = JSONObject(infoConn.inputStream.bufferedReader(StandardCharsets.UTF_8).readText())
            infoConn.disconnect()
            assertTrue(infoJson.getBoolean("requiresPin"))

            // Missing or wrong PIN rejected with 403
            val (noPinCode, noPinBody) = httpPost("$base/api/join", """{"name":"Guest"}""")
            assertEquals(403, noPinCode)
            assertEquals("Wrong PIN", JSONObject(noPinBody).getString("error"))

            val (badPinCode, _) = httpPost("$base/api/join", """{"name":"Guest","pin":"0000"}""")
            assertEquals(403, badPinCode)

            // Correct PIN joins successfully
            val (okCode, okBody) = httpPost("$base/api/join", """{"name":"Guest","pin":"4829"}""")
            assertEquals(200, okCode)
            val tok = JSONObject(okBody).getString("token")
            assertEquals("tok-pin-1", tok)

            // Authorized reconnect token bypasses PIN requirement
            val (reconnectCode, reconnectBody) = httpPost("$base/api/join", """{"name":"Guest","token":"$tok"}""")
            assertEquals(200, reconnectCode)
            assertTrue(JSONObject(reconnectBody).getBoolean("ok"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun localWebHostExposesStealBlankAndForwardsBlankExchangesOverHttp() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic().copy(allowStealBlank = true)
        val version = AtomicLong(1L)
        val seats = listOf(
            PlayerSeat(0, "host-pk", "Host", PlayerKind.HUMAN),
            PlayerSeat(1, "web-guest", "Guest", PlayerKind.HUMAN)
        )
        var matchState: MatchState = MatchEngine.createInitialState(
            matchId = "web-steal-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(
                0 to listOf(Tile(1, "C", 3), Tile(2, "", 0, isBlank = true), Tile(3, "T", 1)),
                1 to listOf(Tile(20, "A", 1))
            ),
            initialRackCounts = mapOf(0 to 3, 1 to 1),
            remainingBagCount = 50
        ).let {
            // Host plays C[blank=A]T across center (7,7)..(9,7)
            MatchEngine.applyPlayWords(
                it,
                0,
                TurnAction.PlayWords(
                    listOf(
                        TilePlacementInput(Coord(7, 7), 1),
                        TilePlacementInput(Coord(8, 7), 2, assignedBlankSymbol = "A"),
                        TilePlacementInput(Coord(9, 7), 3)
                    )
                ),
                lex,
                emptyList()
            )
        }
        var lastPreviewExchanges: List<BlankExchange> = emptyList()
        var lastPlayExchanges: List<BlankExchange> = emptyList()

        val bridge = object : WebHostBridge {
            override fun currentStateVersion(): Long = version.get()
            override fun currentLobbySnapshot() = WebLobbySnapshot("Host", ruleset.name, 15, 15, "Flat", seats)
            override fun currentMatchState(): MatchState = matchState
            override fun currentAiCommentary(): AiCommentaryMessage? = null
            override fun joinBrowserPlayer(displayName: String, existingToken: String?) =
                WebJoinResult(true, token = "tok-steal", seatIndex = 1, displayName = "Guest")
            override fun resolveSeatForToken(token: String) =
                if (token == "tok-steal") 1 to "Guest" else null
            override fun previewBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                previewBrowserPlay(token, placements, chosenLoopStarts, emptyList())
            override fun previewBrowserPlay(
                token: String,
                placements: List<TilePlacementInput>,
                chosenLoopStarts: Map<String, Int>,
                blankExchanges: List<BlankExchange>
            ): MatchEngine.MovePreviewResult {
                lastPreviewExchanges = blankExchanges
                return MatchEngine.previewPlay(
                    matchState,
                    1,
                    TurnAction.PlayWords(placements, chosenLoopStarts, blankExchanges),
                    lex
                )
            }
            override fun submitBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                submitBrowserPlay(token, placements, chosenLoopStarts, emptyList())
            override fun submitBrowserPlay(
                token: String,
                placements: List<TilePlacementInput>,
                chosenLoopStarts: Map<String, Int>,
                blankExchanges: List<BlankExchange>
            ): WebActionResult {
                lastPlayExchanges = blankExchanges
                val action = TurnAction.PlayWords(placements, chosenLoopStarts, blankExchanges)
                val prev = MatchEngine.previewPlay(matchState, 1, action, lex)
                if (prev !is MatchEngine.MovePreviewResult.Valid) return WebActionResult(false, error = "Invalid")
                matchState = MatchEngine.applyPlayWords(matchState, 1, action, lex, emptyList())
                version.incrementAndGet()
                return WebActionResult(true, scoreDelta = prev.totalScore, formedWords = prev.formedWords.map { it.word })
            }
            override fun submitBrowserSwap(token: String, tileIds: List<Int>) = WebActionResult(true)
            override fun submitBrowserPass(token: String) = WebActionResult(true)
            override fun submitBrowserOverride(token: String, word: String, isBan: Boolean) = WebActionResult(true)
            override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
        }

        val server = LocalWebHostServer({ "<html></html>".toByteArray() }, bridge)
        val started = CountDownLatch(1)
        var boundPort = -1
        server.start(0, InetAddress.getLoopbackAddress(), onStarted = { p, _ -> boundPort = p; started.countDown() })
        assertTrue(started.await(5, TimeUnit.SECONDS))
        try {
            val base = "http://127.0.0.1:$boundPort"
            val (_, stBody) = httpGet("$base/api/state?token=tok-steal")
            val matchJson = JSONObject(stBody).getJSONObject("match")
            assertTrue("allowStealBlank must be exposed to browser client", matchJson.getBoolean("allowStealBlank"))
            val placed = matchJson.getJSONArray("placedTiles")
            var blankTileId = -1
            for (i in 0 until placed.length()) {
                val p = placed.getJSONObject(i)
                if (p.getInt("x") == 8 && p.getInt("y") == 7) {
                    blankTileId = p.getInt("tileId")
                    assertTrue(p.getBoolean("isBlank"))
                }
            }
            assertEquals("Placed blank tile must expose tileId", 2, blankTileId)

            // Browser steals blank at (8,7) with rack tile 20 ('A') and plays stolen blank (id=2) as 'S' at (10,7) -> CATS
            val stealPayload = """{
                "token": "tok-steal",
                "blankExchanges": [{"x": 8, "y": 7, "rackTileId": 20}],
                "placements": [{"x": 10, "y": 7, "tileId": 2, "assignedBlankSymbol": "S"}]
            }"""
            val (prevCode, prevBody) = httpPost("$base/api/preview", stealPayload)
            assertEquals(200, prevCode)
            assertEquals("VALID", JSONObject(prevBody).getString("kind"))
            assertEquals(listOf(BlankExchange(Coord(8, 7), 20)), lastPreviewExchanges)

            val (playCode, playBody) = httpPost("$base/api/play", stealPayload)
            assertEquals(200, playCode)
            val playJson = JSONObject(playBody)
            assertTrue(playJson.getBoolean("ok"))
            assertEquals(listOf(BlankExchange(Coord(8, 7), 20)), lastPlayExchanges)
            assertEquals("CATS", playJson.getJSONArray("formedWords").getString(0))

            // Verify state reflects swapped real 'A' at (8,7) and stolen blank 'S' at (10,7)
            val (_, afterBody) = httpGet("$base/api/state?token=tok-steal")
            val afterPlaced = JSONObject(afterBody).getJSONObject("match").getJSONArray("placedTiles")
            var tileAt87: JSONObject? = null
            var tileAt107: JSONObject? = null
            for (i in 0 until afterPlaced.length()) {
                val p = afterPlaced.getJSONObject(i)
                if (p.getInt("x") == 8 && p.getInt("y") == 7) tileAt87 = p
                if (p.getInt("x") == 10 && p.getInt("y") == 7) tileAt107 = p
            }
            assertNotNull(tileAt87)
            assertEquals(20, tileAt87!!.getInt("tileId"))
            assertFalse(tileAt87.getBoolean("isBlank"))
            assertNotNull(tileAt107)
            assertEquals(2, tileAt107!!.getInt("tileId"))
            assertTrue(tileAt107.getBoolean("isBlank"))
            assertEquals("S", tileAt107.getString("symbol"))
        } finally {
            server.stop()
        }
    }

    private fun httpGet(urlStr: String): Pair<Int, String> {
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

    private fun httpPost(urlStr: String, jsonBody: String): Pair<Int, String> {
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
}
