package com.competitivewords.app.network

import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Authoritative bridge connecting [LocalWebHostServer] HTTP endpoints to [com.competitivewords.app.ui.AppViewModel].
 */
interface WebHostBridge {
    fun currentStateVersion(): Long
    fun currentLobbySnapshot(): WebLobbySnapshot
    fun currentMatchState(): MatchState?
    fun currentAiCommentary(): AiCommentaryMessage?
    fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult
    fun resolveSeatForToken(token: String): Pair<Int, String>?
    fun previewBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>): MatchEngine.MovePreviewResult
    fun submitBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>): WebActionResult
    fun submitBrowserSwap(token: String, tileIds: List<Int>): WebActionResult
    fun submitBrowserPass(token: String): WebActionResult
    fun submitBrowserResign(token: String): WebActionResult = WebActionResult(false, error = "Resign not supported")
    fun submitBrowserChallenge(token: String): WebActionResult = WebActionResult(false, error = "Challenge not supported")
    fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult
    fun inspectPlayedTile(coord: Coord): PlayedTileInspection?
}

data class WebLobbySnapshot(
    val hostDisplayName: String,
    val rulesetName: String,
    val boardWidth: Int,
    val boardHeight: Int,
    val topologyLabel: String,
    val seats: List<PlayerSeat>,
    val hostLanguageCode: String = "en",
    val hostBoardTheme: String = "CLASSIC_IVORY",
    val hostTileTheme: String = "CLASSIC_IVORY",
    val allowReverseHorizontal: Boolean = false,
    val allowReverseVertical: Boolean = false,
    val doubleBidirectionalWords: Boolean = false,
    val triplePalindromeWords: Boolean = false
)

data class WebJoinResult(
    val ok: Boolean,
    val error: String? = null,
    val token: String? = null,
    val seatIndex: Int? = null,
    val displayName: String? = null
)

data class WebActionResult(
    val ok: Boolean,
    val error: String? = null,
    val scoreDelta: Int? = null,
    val formedWords: List<String> = emptyList(),
    val invalidCode: MatchEngine.InvalidMoveCode? = null,
    val invalidWords: List<String> = emptyList()
)

/**
 * Lightweight, zero-dependency embedded HTTP/1.1 server that lets other players on the same
 * local Wi-Fi network join and play Competitive Words directly from any web browser without
 * installing the Android app.
 */
class LocalWebHostServer(
    private val indexHtmlProvider: () -> ByteArray,
    private val bridge: WebHostBridge
) {
    private val executor = Executors.newCachedThreadPool()
    private val versionLock = ReentrantLock()
    private val versionChanged = versionLock.newCondition()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    val isRunning: Boolean get() = running && serverSocket?.isClosed == false
    val port: Int get() = serverSocket?.localPort ?: -1

    /** Wakes all long-polling `/api/state?waitMs=...` clients immediately when state changes (Issue #14). */
    fun notifyStateChanged() {
        versionLock.withLock {
            versionChanged.signalAll()
        }
    }

    /**
     * Starts listening on [preferredPort] (or fallback ports if busy) and invokes [onStarted] with
     * the resolved LAN URL(s) and bound port.
     */
    fun start(
        preferredPort: Int = 8080,
        bindAddress: java.net.InetAddress? = null,
        onStarted: (port: Int, urls: List<String>) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        if (isRunning) {
            onStarted(port, buildReachableUrls(port))
            return
        }
        running = true
        executor.execute {
            try {
                val ss = openServerSocket(preferredPort, bindAddress)
                serverSocket = ss
                val boundPort = ss.localPort
                val urls = if (bindAddress != null && bindAddress.isLoopbackAddress) {
                    listOf("http://127.0.0.1:$boundPort")
                } else {
                    buildReachableUrls(boundPort)
                }
                onStarted(boundPort, urls)
                while (running && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    executor.execute { handleClient(client) }
                }
            } catch (e: Exception) {
                if (running) {
                    running = false
                    onError(e.message ?: "Could not start local web server")
                }
            }
        }
    }

    fun stop() {
        running = false
        notifyStateChanged()
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun openServerSocket(preferredPort: Int, bindAddress: java.net.InetAddress?): ServerSocket {
        if (preferredPort > 0) {
            for (candidate in preferredPort..(preferredPort + 10)) {
                try {
                    return if (bindAddress != null) ServerSocket(candidate, 50, bindAddress)
                    else ServerSocket(candidate, 50)
                } catch (_: Exception) {
                    // Try next port
                }
            }
        }
        return if (bindAddress != null) ServerSocket(0, 50, bindAddress) else ServerSocket(0, 50)
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 25_000
            val input = BufferedInputStream(s.getInputStream())
            val req = readHttpRequest(input) ?: return
            val response = try {
                routeRequest(req)
            } catch (e: Exception) {
                jsonResponse(500, JSONObject().put("ok", false).put("error", e.message ?: "Server error"))
            }
            val out = s.getOutputStream()
            val header = buildString {
                append("HTTP/1.1 ").append(response.status).append(' ').append(statusText(response.status)).append("\r\n")
                append("Content-Type: ").append(response.contentType).append("\r\n")
                append("Content-Length: ").append(response.body.size).append("\r\n")
                append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Access-Control-Allow-Headers: Content-Type\r\n")
                append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(StandardCharsets.US_ASCII))
            out.write(response.body)
            out.flush()
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: String
    )

    private data class HttpResponse(
        val status: Int,
        val contentType: String,
        val body: ByteArray
    )

    private fun readHttpRequest(input: InputStream): HttpRequest? {
        val headerBytes = ByteArrayOutputStream()
        var state = 0
        while (headerBytes.size() < 64 * 1024) {
            val b = input.read()
            if (b == -1) break
            headerBytes.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                else -> 0
            }
            if (state == 4) break
        }
        val rawHeader = headerBytes.toString(StandardCharsets.ISO_8859_1.name())
        if (rawHeader.isBlank()) return null
        val lines = rawHeader.split("\r\n")
        val requestLine = lines.firstOrNull()?.split(" ") ?: return null
        if (requestLine.size < 2) return null
        val method = requestLine[0].uppercase()
        val rawTarget = requestLine[1]
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
        val query = parseQuery(queryStr)

        var contentLength = 0
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon > 0 && line.substring(0, colon).trim().equals("Content-Length", ignoreCase = true)) {
                contentLength = line.substring(colon + 1).trim().toIntOrNull()?.coerceIn(0, 1024 * 1024) ?: 0
            }
        }
        val bodyBytes = ByteArray(contentLength)
        var readTotal = 0
        while (readTotal < contentLength) {
            val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
            if (n <= 0) break
            readTotal += n
        }
        val body = String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8)
        return HttpRequest(method, path, query, body)
    }

    private fun parseQuery(queryStr: String): Map<String, String> {
        if (queryStr.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in queryStr.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, "UTF-8")
            val v = if (eq >= 0) URLDecoder.decode(pair.substring(eq + 1), "UTF-8") else ""
            out[k] = v
        }
        return out
    }

    private fun routeRequest(req: HttpRequest): HttpResponse {
        if (req.method == "OPTIONS") {
            return HttpResponse(204, "text/plain; charset=utf-8", ByteArray(0))
        }
        return when {
            req.method == "GET" && (req.path == "/" || req.path == "/index.html") -> {
                HttpResponse(200, "text/html; charset=utf-8", indexHtmlProvider())
            }
            req.method == "GET" && req.path == "/api/info" -> {
                val lobby = bridge.currentLobbySnapshot()
                val match = bridge.currentMatchState()
                val phase = when {
                    match == null -> "LOBBY"
                    match.status == MatchStatus.FINISHED -> "FINISHED"
                    else -> "IN_PROGRESS"
                }
                val o = JSONObject().apply {
                    put("ok", true)
                    put("phase", phase)
                    put("hostName", lobby.hostDisplayName)
                    put("hostLanguage", lobby.hostLanguageCode)
                    put("rulesetName", match?.ruleset?.name ?: lobby.rulesetName)
                    put("boardWidth", match?.board?.width ?: lobby.boardWidth)
                    put("boardHeight", match?.board?.height ?: lobby.boardHeight)
                    put("topology", match?.board?.topology?.label ?: lobby.topologyLabel)
                    put("allowReverseHorizontal", match?.ruleset?.allowReverseHorizontal ?: lobby.allowReverseHorizontal)
                    put("allowReverseVertical", match?.ruleset?.allowReverseVertical ?: lobby.allowReverseVertical)
                    put("doubleBidirectionalWords", match?.ruleset?.isBidirectionalDoubleEffective() ?: lobby.doubleBidirectionalWords)
                    put("triplePalindromeWords", match?.ruleset?.isPalindromeTripleEffective() ?: lobby.triplePalindromeWords)
                    put("openSlots", (4 - lobby.seats.size).coerceAtLeast(0))
                    put("seats", encodeSeats(match?.seats ?: lobby.seats))
                }
                jsonResponse(200, o)
            }
            req.method == "POST" && req.path == "/api/join" -> {
                val payload = runCatching { JSONObject(req.body.ifBlank { "{}" }) }.getOrElse { JSONObject() }
                val name = payload.optString("name", "").trim()
                val existingToken = payload.optString("token", "").takeIf { it.isNotBlank() }
                val res = bridge.joinBrowserPlayer(name, existingToken)
                val o = JSONObject().apply {
                    put("ok", res.ok)
                    res.error?.let { put("error", it) }
                    res.token?.let { put("token", it) }
                    res.seatIndex?.let { put("seatIndex", it) }
                    res.displayName?.let { put("displayName", it) }
                }
                jsonResponse(if (res.ok) 200 else 400, o)
            }
            req.method == "GET" && req.path == "/api/state" -> {
                val token = req.query["token"].orEmpty()
                val clientVer = req.query["version"]?.toLongOrNull()
                val waitMs = (req.query["waitMs"]?.toLongOrNull() ?: 0L).coerceIn(0L, 15_000L)
                var serverVer = bridge.currentStateVersion()
                if (clientVer != null && clientVer == serverVer && waitMs > 0L) {
                    val deadline = System.currentTimeMillis() + waitMs
                    versionLock.withLock {
                        while (running) {
                            serverVer = bridge.currentStateVersion()
                            if (serverVer != clientVer) break
                            val remaining = deadline - System.currentTimeMillis()
                            if (remaining <= 0L) break
                            try {
                                versionChanged.await(remaining, TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                    }
                    serverVer = bridge.currentStateVersion()
                }
                if (clientVer != null && clientVer == serverVer) {
                    return jsonResponse(200, JSONObject().put("ok", true).put("unchanged", true).put("version", serverVer))
                }
                val seatInfo = if (token.isNotBlank()) bridge.resolveSeatForToken(token) else null
                val lobby = bridge.currentLobbySnapshot()
                val match = bridge.currentMatchState()
                val commentary = bridge.currentAiCommentary()
                val o = buildStateJson(serverVer, seatInfo, lobby, match, commentary)
                jsonResponse(200, o)
            }
            req.method == "POST" && req.path == "/api/preview" -> {
                val payload = JSONObject(req.body)
                val token = payload.optString("token", "")
                val placements = decodePlacements(payload.optJSONArray("placements"))
                val loopChoices = decodeLoopChoices(payload.optJSONObject("chosenLoopStarts"))
                val preview = bridge.previewBrowserPlay(token, placements, loopChoices)
                val o = when (preview) {
                    is MatchEngine.MovePreviewResult.Valid -> JSONObject().apply {
                        put("ok", true)
                        put("kind", "VALID")
                        put("totalScore", preview.totalScore)
                        put("fullRackBonus", preview.fullRackBonusAwarded)
                        put("formedWords", JSONArray().apply {
                            for (fw in preview.formedWords) {
                                put(
                                    JSONObject()
                                        .put("word", fw.displayLabel())
                                        .put("score", fw.score)
                                        .put("isReversed", fw.isReversed)
                                )
                            }
                        })
                    }
                    is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> JSONObject().apply {
                        put("ok", true)
                        put("kind", "AMBIGUOUS_LOOP")
                        put("spanKey", preview.spanKey)
                        put("validRotations", JSONArray().apply {
                            for (c in preview.validRotations) {
                                put(JSONObject().put("word", c.word).put("rotationStart", c.rotationStart))
                            }
                        })
                    }
                    is MatchEngine.MovePreviewResult.Invalid -> JSONObject().apply {
                        put("ok", true)
                        put("kind", "INVALID")
                        put("reason", preview.reason)
                        put("code", preview.code.name)
                        if (preview.invalidWords.isNotEmpty()) {
                            put("invalidWords", JSONArray(preview.invalidWords))
                        }
                    }
                }
                jsonResponse(200, o)
            }
            req.method == "POST" && req.path == "/api/play" -> {
                val payload = JSONObject(req.body)
                val token = payload.optString("token", "")
                val placements = decodePlacements(payload.optJSONArray("placements"))
                val loopChoices = decodeLoopChoices(payload.optJSONObject("chosenLoopStarts"))
                val res = bridge.submitBrowserPlay(token, placements, loopChoices)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/swap" -> {
                val payload = JSONObject(req.body)
                val token = payload.optString("token", "")
                val ids = buildList {
                    val arr = payload.optJSONArray("tileIds") ?: JSONArray()
                    for (i in 0 until arr.length()) add(arr.getInt(i))
                }
                val res = bridge.submitBrowserSwap(token, ids)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/pass" -> {
                val payload = JSONObject(req.body)
                val token = payload.optString("token", "")
                val res = bridge.submitBrowserPass(token)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/resign" -> {
                val payload = JSONObject(req.body)
                val token = payload.optString("token", "")
                val res = bridge.submitBrowserResign(token)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/challenge" -> {
                val payload = JSONObject(req.body)
                val token = payload.optString("token", "")
                val res = bridge.submitBrowserChallenge(token)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/override" -> {
                val payload = JSONObject(req.body)
                val token = payload.optString("token", "")
                val word = payload.optString("word", "").trim().uppercase()
                val isBan = payload.optBoolean("isBan", false)
                val res = bridge.submitBrowserOverride(token, word, isBan)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "GET" && req.path == "/api/inspect" -> {
                val x = req.query["x"]?.toIntOrNull()
                val y = req.query["y"]?.toIntOrNull()
                if (x == null || y == null) {
                    return jsonResponse(400, JSONObject().put("ok", false).put("error", "Missing x or y"))
                }
                val inspection = bridge.inspectPlayedTile(Coord(x, y))
                    ?: return jsonResponse(404, JSONObject().put("ok", false).put("error", "No played tile at ($x,$y)"))
                jsonResponse(200, encodeInspection(inspection))
            }
            else -> jsonResponse(404, JSONObject().put("ok", false).put("error", "Not found: ${req.path}"))
        }
    }

    private fun buildStateJson(
        version: Long,
        seatInfo: Pair<Int, String>?,
        lobby: WebLobbySnapshot,
        match: MatchState?,
        commentary: AiCommentaryMessage?
    ): JSONObject = JSONObject().apply {
        put("ok", true)
        put("unchanged", false)
        put("version", version)
        put("hostLanguage", lobby.hostLanguageCode)
        put("hostBoardTheme", lobby.hostBoardTheme)
        put("hostTileTheme", lobby.hostTileTheme)
        val phase = when {
            match == null -> "LOBBY"
            match.status == MatchStatus.FINISHED -> "FINISHED"
            else -> "IN_PROGRESS"
        }
        put("phase", phase)
        if (seatInfo != null) {
            put("you", JSONObject().apply {
                put("seatIndex", seatInfo.first)
                put("displayName", seatInfo.second)
                put("isYourTurn", match != null && match.status == MatchStatus.IN_PROGRESS && match.activeSeatIndex == seatInfo.first)
            })
        } else {
            put("you", JSONObject.NULL)
        }
        put("lobby", JSONObject().apply {
            put("hostName", lobby.hostDisplayName)
            put("hostLanguage", lobby.hostLanguageCode)
            put("rulesetName", lobby.rulesetName)
            put("boardWidth", lobby.boardWidth)
            put("boardHeight", lobby.boardHeight)
            put("topology", lobby.topologyLabel)
            put("allowReverseHorizontal", lobby.allowReverseHorizontal)
            put("allowReverseVertical", lobby.allowReverseVertical)
            put("doubleBidirectionalWords", lobby.doubleBidirectionalWords)
            put("triplePalindromeWords", lobby.triplePalindromeWords)
            put("seats", encodeSeats(lobby.seats))
        })
        if (match != null) {
            val mySeat = seatInfo?.first
            val myRack = if (mySeat != null) match.racks[mySeat].orEmpty() else emptyList()
            val tileDist = LanguageRegistry.resolveTileDistribution(match.ruleset)
            val nonBlankSymbols = tileDist.nonBlankSymbols
            put("match", JSONObject().apply {
                put("matchId", match.matchId)
                put("rulesetName", match.ruleset.name)
                put("boardWidth", match.board.width)
                put("boardHeight", match.board.height)
                put("wrapHorizontal", match.board.topology.wrapHorizontal)
                put("wrapVertical", match.board.topology.wrapVertical)
                put("rackSize", match.ruleset.rackSize)
                put("minBagSizeForSwap", match.ruleset.minBagSizeForSwap)
                put("overrideLock", match.ruleset.overrideLock)
                put("freePlayHonorRules", match.ruleset.freePlayHonorRules)
                put("challengePolicy", match.ruleset.challengePolicy.name)
                put("allowReverseHorizontal", match.ruleset.allowReverseHorizontal)
                put("allowReverseVertical", match.ruleset.allowReverseVertical)
                put("doubleBidirectionalWords", match.ruleset.hasOppositeDirections && match.ruleset.doubleBidirectionalWords)
                put("triplePalindromeWords", match.ruleset.hasOppositeDirections && match.ruleset.triplePalindromeWords)
                match.pendingChallenge?.let { pc ->
                    put("pendingChallenge", JSONObject().apply {
                        put("turnNumber", pc.turnNumber)
                        put("moverSeatIndex", pc.moverSeatIndex)
                        put("moverName", match.seats.getOrNull(pc.moverSeatIndex)?.displayName ?: "Player")
                        put("words", JSONArray(pc.formedWords))
                        put("scoreDelta", pc.scoreDelta)
                    })
                }
                put("remainingBagCount", match.remainingBagCount)
                put("activeSeatIndex", match.activeSeatIndex)
                put("turnNumber", match.turnNumber)
                put("status", match.status.name)
                put("clockMode", match.ruleset.matchClock.mode.name)
                put("clocks", JSONObject().apply {
                    for ((s, ms) in match.remainingClockMillis) put(s.toString(), ms)
                })
                match.endReason?.let { put("endReason", it) }
                match.endCode?.let { put("endCode", it.name) }
                match.endActorName?.let { put("endActorName", it) }
                put("consecutiveScorelessTurns", match.consecutiveScorelessTurns)
                put("startZone", JSONArray().apply {
                    for (c in match.board.startZone.squares()) {
                        put(JSONObject().put("x", c.x).put("y", c.y))
                    }
                })
                put("bonusSquares", JSONArray().apply {
                    for ((c, b) in match.board.bonusSquares) {
                        if (b != BonusSquareType.NONE) {
                            put(JSONObject().put("x", c.x).put("y", c.y).put("code", b.code))
                        }
                    }
                })
                put("placedTiles", JSONArray().apply {
                    for ((c, p) in match.board.placedTiles) {
                        put(JSONObject().apply {
                            put("x", c.x)
                            put("y", c.y)
                            put("symbol", p.tile.effectiveSymbol)
                            put("points", p.tile.points)
                            put("isBlank", p.tile.isBlank)
                            put("turn", p.placedOnTurn)
                        })
                    }
                })
                put("seats", encodeSeats(match.seats))
                put("scores", JSONObject().apply {
                    for ((s, sc) in match.scores) put(s.toString(), sc)
                })
                put("rackCounts", JSONObject().apply {
                    for ((s, cnt) in match.rackCounts) put(s.toString(), cnt)
                })
                put("yourRack", JSONArray().apply {
                    for (t in myRack) {
                        put(JSONObject().apply {
                            put("id", t.id)
                            put("symbol", t.symbol)
                            put("points", t.points)
                            put("isBlank", t.isBlank)
                        })
                    }
                })
                put("nonBlankSymbols", JSONArray(nonBlankSymbols))
                put("symbolPoints", JSONObject().apply {
                    for (spec in tileDist.specs) {
                        if (!spec.isBlank && spec.count > 0) put(spec.symbol, spec.points)
                    }
                })
                put("lastTurnSummary", formatLastTurnSummary(match))
                val lastPlayTurn = match.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }?.turnNumber ?: 0
                put("lastPlayTurn", lastPlayTurn)
                val unseen = com.competitivewords.core.engine.TileBagTracker.computeUnseenTiles(match, mySeat)
                put("unseenSummary", JSONObject().apply {
                    put("totalUnseen", unseen.totalUnseen)
                    put("bagCount", unseen.bagCount)
                    put("opponentRackCount", unseen.opponentRackCount)
                    put("entries", JSONArray().apply {
                        for (e in unseen.entries) {
                            put(JSONObject().apply {
                                put("symbol", e.symbol)
                                put("isBlank", e.isBlank)
                                put("points", e.points)
                                put("remaining", e.remainingCount)
                                put("total", e.totalCount)
                            })
                        }
                    })
                })
                put("turnHistory", JSONArray().apply {
                    val names = match.seats.associate { it.seatIndex to it.displayName }
                    for (rec in match.turnHistory) {
                        put(JSONObject().apply {
                            put("turnNumber", rec.turnNumber)
                            put("seatIndex", rec.seatIndex)
                            put("actorName", names[rec.seatIndex] ?: "Player")
                            put("scoreDelta", rec.scoreDelta)
                            when (val act = rec.action) {
                                is TurnAction.PlayWords -> {
                                    put("kind", "PLAY")
                                    put("words", JSONArray(rec.formedWords.map { it.displayLabel() }))
                                }
                                is TurnAction.TileSwap -> {
                                    put("kind", "SWAP")
                                    put("swapCount", act.tileIds.size)
                                }
                                is TurnAction.Pass -> put("kind", "PASS")
                                is TurnAction.Resign -> put("kind", "RESIGN")
                            }
                        })
                    }
                })
                if (commentary != null) {
                    put("aiCommentary", JSONObject().apply {
                        put("id", "${commentary.templateId}:${match.turnHistory.size}")
                        put("text", commentary.text)
                    })
                } else {
                    put("aiCommentary", JSONObject.NULL)
                }
            })
        } else {
            put("match", JSONObject.NULL)
        }
    }

    private fun formatLastTurnSummary(match: MatchState): String {
        val last = match.turnHistory.lastOrNull() ?: return ""
        val actor = match.seats.firstOrNull { it.seatIndex == last.seatIndex }?.displayName ?: "Player"
        return when (val a = last.action) {
            is TurnAction.PlayWords -> {
                val words = last.formedWords.joinToString(" + ") { it.displayLabel() }
                "$actor played $words (+${last.scoreDelta} pts)"
            }
            is TurnAction.TileSwap -> "$actor swapped ${a.tileIds.size} tile(s)"
            is TurnAction.Pass -> "$actor passed"
            is TurnAction.Resign -> "$actor resigned"
        }
    }

    private fun encodeSeats(seats: List<PlayerSeat>): JSONArray = JSONArray().apply {
        for (s in seats) {
            put(JSONObject().apply {
                put("seatIndex", s.seatIndex)
                put("displayName", s.displayName)
                put("kind", s.kind.name)
                put("isWebPlayer", s.playerId.startsWith("web-"))
                s.aiTier?.let { put("aiTier", it) }
                if (s.kind == PlayerKind.AI && s.aiStyle != AiStyle.BALANCED) {
                    put("aiStyle", AiDifficulty.styleName(s.aiStyle))
                }
            })
        }
    }

    private fun decodePlacements(arr: JSONArray?): List<TilePlacementInput> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            add(
                TilePlacementInput(
                    coord = Coord(o.getInt("x"), o.getInt("y")),
                    tileId = o.getInt("tileId"),
                    assignedBlankSymbol = o.optString("assignedBlankSymbol", "").takeIf { it.isNotBlank() }
                )
            )
        }
    }

    private fun decodeLoopChoices(obj: JSONObject?): Map<String, Int> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = obj.getInt(k)
        }
        return out
    }

    private fun encodeActionResult(res: WebActionResult): JSONObject = JSONObject().apply {
        put("ok", res.ok)
        res.error?.let { put("error", it) }
        res.invalidCode?.let { put("invalidCode", it.name) }
        if (res.invalidWords.isNotEmpty()) put("invalidWords", JSONArray(res.invalidWords))
        res.scoreDelta?.let { put("scoreDelta", it) }
        if (res.formedWords.isNotEmpty()) put("formedWords", JSONArray(res.formedWords))
    }

    private fun encodeInspection(insp: PlayedTileInspection): JSONObject = JSONObject().apply {
        put("ok", true)
        put("x", insp.coord.x)
        put("y", insp.coord.y)
        put("symbol", insp.symbol)
        put("points", insp.points)
        put("isBlank", insp.isBlank)
        put("placedOnTurn", insp.placedOnTurn)
        put("placedByName", insp.placedByName)
        put("words", JSONArray().apply {
            for (w in insp.words) {
                put(JSONObject().apply {
                    put("word", w.word)
                    put("playerName", w.playerName)
                    put("turnNumber", w.turnNumber)
                    put("axis", w.axis.name)
                    put("totalWordScore", w.totalWordScore)
                    put("turnFullRackBonus", w.turnFullRackBonus)
                    put("turnTotalScore", w.turnTotalScore)
                    put("formula", w.formulaText())
                    put("letters", JSONArray().apply {
                        for (p in w.letterParts) {
                            put(JSONObject().apply {
                                put("x", p.coord.x)
                                put("y", p.coord.y)
                                put("symbol", p.symbol)
                                put("basePoints", p.basePoints)
                                put("effectivePoints", p.effectivePoints)
                                put("letterMultiplier", p.letterMultiplier)
                                put("wordMultiplier", p.wordMultiplierOnSquare)
                                put("isBlank", p.isBlank)
                                put("isNewlyPlaced", p.isNewlyPlaced)
                            })
                        }
                    })
                })
            }
        })
    }

    private fun jsonResponse(status: Int, obj: JSONObject): HttpResponse =
        HttpResponse(status, "application/json; charset=utf-8", obj.toString().toByteArray(StandardCharsets.UTF_8))

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        404 -> "Not Found"
        else -> "Internal Server Error"
    }

    companion object {
        /**
         * Discovers all non-loopback local IPv4 addresses (prioritizing Wi-Fi / private LAN interfaces)
         * and formats them as reachable `http://<ip>:<port>` URLs.
         */
        fun buildReachableUrls(port: Int): List<String> {
            val ranked = mutableListOf<Pair<Int, String>>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val nameLower = iface.name.lowercase()
                    val priority = when {
                        nameLower.startsWith("wlan") || nameLower.startsWith("wifi") || nameLower.startsWith("ap") -> 0
                        nameLower.startsWith("eth") || nameLower.startsWith("en") -> 1
                        else -> 2
                    }
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            ranked.add(priority to "http://$ip:$port")
                        }
                    }
                }
            }
            val unique = ranked.sortedBy { it.first }.map { it.second }.distinct()
            return if (unique.isNotEmpty()) unique else listOf("http://127.0.0.1:$port")
        }
    }
}
