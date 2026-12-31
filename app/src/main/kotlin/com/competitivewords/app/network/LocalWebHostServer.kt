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
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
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
    fun previewBrowserPlay(
        token: String,
        placements: List<TilePlacementInput>,
        chosenLoopStarts: Map<String, Int>,
        blankExchanges: List<BlankExchange>
    ): MatchEngine.MovePreviewResult = previewBrowserPlay(token, placements, chosenLoopStarts)
    fun submitBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>): WebActionResult
    fun submitBrowserPlay(
        token: String,
        placements: List<TilePlacementInput>,
        chosenLoopStarts: Map<String, Int>,
        blankExchanges: List<BlankExchange>
    ): WebActionResult = submitBrowserPlay(token, placements, chosenLoopStarts)
    fun submitBrowserSwap(token: String, tileIds: List<Int>): WebActionResult
    fun submitBrowserPass(token: String): WebActionResult
    fun submitBrowserResign(token: String): WebActionResult = WebActionResult(false, error = "Resign not supported")
    fun submitBrowserChallenge(token: String): WebActionResult = WebActionResult(false, error = "Challenge not supported")
    fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult
    fun inspectPlayedTile(coord: Coord): PlayedTileInspection?
    fun isSimultaneousTurnlessMode(): Boolean = false
    fun requiredJoinPin(): String? = null
    fun invalidPinErrorMessage(): String = "Invalid 4-digit PIN"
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

data class StaticHttpAsset(
    val contentType: String,
    val body: ByteArray
)

/**
 * Lightweight, zero-dependency embedded HTTP/1.1 server that lets other players on the same
 * local Wi-Fi network join and play Competitive Words directly from any web browser without
 * installing the Android app.
 */
class LocalWebHostServer(
    private val indexHtmlProvider: () -> ByteArray,
    private val bridge: WebHostBridge,
    /**
     * Serves HTTPS with this context when set, so the join PIN, seat tokens and racks are encrypted
     * on the network. Null serves plain HTTP (tests).
     */
    private val tls: javax.net.ssl.SSLContext? = null,
    /**
     * Optional static asset resolver for serving the downloaded Kotlin/Wasm web build directly
     * over the local Wi-Fi network when enabled in Settings.
     */
    private val staticAssetProvider: ((String) -> StaticHttpAsset?)? = null,
    /**
     * When true (WASM app mode), serves [staticAssetProvider] at `/` and nothing else: every
     * `/api/` route answers 404, so the downloaded app never runs on an origin that holds seat tokens.
     * When false (match host mode), serves the LAN match client and its `/api/` routes only; the
     * downloaded WASM build is never served here; run a separate WASM app server on another port
     * ([DEFAULT_WASM_APP_PORT]) so the two stay on different origins.
     */
    private val serveStaticAtRoot: Boolean = false
) {
    /** "https" when [tls] is set, else "http". */
    val scheme: String get() = if (tls != null) "https" else "http"
    private data class PinFailureState(
        var attempts: Int = 0,
        var lockedUntilMs: Long = 0L,
        var lastAttemptMs: Long = 0L
    )

    private val acceptExecutor = Executors.newSingleThreadExecutor()
    // Bounded admission: when every worker is busy and the queue is full, new sockets are closed
    // (RejectedExecutionException in the accept loop) instead of piling up without limit.
    private val clientExecutor = java.util.concurrent.ThreadPoolExecutor(
        CLIENT_WORKERS,
        CLIENT_WORKERS,
        30L,
        TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(CLIENT_QUEUE_CAPACITY),
        java.util.concurrent.ThreadPoolExecutor.AbortPolicy()
    )
    private val versionLock = ReentrantLock()
    private val versionChanged = versionLock.newCondition()
    private val joinGateLock = Any()
    private val pinFailuresByIp = ConcurrentHashMap<String, PinFailureState>()
    private val activeClientSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val startGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    private val activeLongPolls = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    val isRunning: Boolean get() = running && serverSocket?.isClosed == false
    val port: Int get() = serverSocket?.localPort ?: -1

    /** Wakes all long-polling `/api/state?waitMs=...` clients immediately when state changes (Issue #14). */
    /**
     * Test hook: runs while a long poll holds the version lock and is about to wait for
     * [notifyStateChanged]. A signal sent after this runs is guaranteed to wake that poll.
     * Must not block.
     */
    @Volatile internal var onLongPollWaiting: (() -> Unit)? = null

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
            onStarted(port, buildReachableUrls(port, scheme))
            return
        }
        val gen = startGeneration.incrementAndGet()
        synchronized(joinGateLock) { running = true }
        acceptExecutor.execute {
            var ss: ServerSocket? = null
            try {
                if (!running || startGeneration.get() != gen) return@execute
                ss = openServerSocket(preferredPort, bindAddress)
                if (!running || startGeneration.get() != gen) {
                    try { ss.close() } catch (_: Throwable) {}
                    return@execute
                }
                serverSocket = ss
                val boundPort = ss.localPort
                val urls = when {
                    bindAddress != null && bindAddress.isLoopbackAddress -> listOf("$scheme://127.0.0.1:$boundPort")
                    bindAddress != null && !bindAddress.isAnyLocalAddress -> listOf("$scheme://${bindAddress.hostAddress}:$boundPort")
                    else -> buildReachableUrls(boundPort, scheme)
                }
                onStarted(boundPort, urls)
                while (running && startGeneration.get() == gen && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    // Track from acceptance so stop() also closes sockets still waiting in the queue.
                    // Admission is serialized with stop()'s snapshot: a socket accepted after a stop
                    // (stale generation) is closed here instead of being queued without an owner.
                    val admitted = synchronized(socketAdmissionLock) {
                        if (startGeneration.get() == gen) {
                            activeClientSockets.add(client)
                            true
                        } else false
                    }
                    if (!admitted) {
                        try { client.close() } catch (_: Throwable) {}
                        break
                    }
                    try {
                        clientExecutor.execute { handleClient(client) }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        activeClientSockets.remove(client)
                        try { client.close() } catch (_: Throwable) {}
                    }
                }
                // Stopped or superseded while this loop owned the socket: don't leave it listening.
                if (startGeneration.get() != gen) {
                    try { ss.close() } catch (_: Throwable) {}
                }
            } catch (e: Exception) {
                try { ss?.close() } catch (_: Throwable) {}
                if (running && startGeneration.get() == gen) {
                    synchronized(joinGateLock) { running = false }
                    onError(e.message ?: "Could not start local web server")
                }
            }
        }
    }

    private val socketAdmissionLock = Any()

    fun stop() {
        synchronized(socketAdmissionLock) { startGeneration.incrementAndGet() }
        // Synchronize with /api/join admission so no in-flight join can issue a token after stop() returns.
        synchronized(joinGateLock) {
            running = false
        }
        notifyStateChanged()
        try { serverSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        val clients = synchronized(socketAdmissionLock) {
            activeClientSockets.toList().also { activeClientSockets.clear() }
        }
        for (c in clients) {
            try { c.close() } catch (_: Throwable) {}
        }
        pinFailuresByIp.clear()
    }

    /**
     * Stops the server and retires its thread pools. Call when this instance is discarded (including
     * after a failed start); it can't be started again afterwards.
     */
    fun close() {
        stop()
        acceptExecutor.shutdownNow()
        // Handlers still queued never run; close their sockets (stop() already closed tracked ones).
        clientExecutor.shutdownNow()
    }

    private fun openServerSocket(preferredPort: Int, bindAddress: java.net.InetAddress?): ServerSocket {
        val factory = tls?.serverSocketFactory ?: javax.net.ServerSocketFactory.getDefault()
        fun open(port: Int): ServerSocket {
            val ss = if (bindAddress != null) factory.createServerSocket(port, 50, bindAddress)
            else factory.createServerSocket(port, 50)
            // The TLS handshake runs on the client worker at its first read, not in the accept loop.
            if (ss is javax.net.ssl.SSLServerSocket) ss.needClientAuth = false
            return ss
        }
        if (preferredPort > 0) {
            for (candidate in preferredPort..(preferredPort + 10)) {
                try {
                    return open(candidate)
                } catch (_: Exception) {
                    // Try next port
                }
            }
        }
        return open(0)
    }

    private fun handleClient(socket: Socket) {
        activeClientSockets.add(socket)
        try {
            socket.use { s ->
                s.soTimeout = 25_000
                val remoteIp = s.inetAddress?.hostAddress ?: return
                // Defense-in-depth: refuse any client outside loopback / private LAN ranges
                if (!isStrictLocalIpOrLoopback(remoteIp)) return
                if (s is javax.net.ssl.SSLSocket) {
                    // Finish the TLS handshake under its own short timeout before reading the request.
                    // A plain-HTTP request to this port, or a browser that refuses the certificate,
                    // fails here and frees the worker.
                    s.soTimeout = TLS_HANDSHAKE_TIMEOUT_MS
                    try {
                        s.startHandshake()
                    } catch (_: java.io.IOException) {
                        return
                    }
                    s.soTimeout = 25_000
                }
                // Absolute deadline for the whole request (headers + body), independent of per-read activity.
                // Long-poll waiting happens after parsing and is bounded separately.
                val input = BufferedInputStream(
                    DeadlineInputStream(s.getInputStream(), REQUEST_READ_DEADLINE_MS, s)
                )
                val parsed = try {
                    readHttpRequest(input, remoteIp)
                } catch (_: java.io.IOException) {
                    return // read timed out or the client went away; free the worker
                }
            val response = when (parsed) {
                is ParsedHttpRequest.Eof -> return
                is ParsedHttpRequest.Error -> jsonResponse(
                    parsed.status,
                    JSONObject().put("ok", false).put("error", parsed.message)
                )
                is ParsedHttpRequest.Ok -> {
                    val req = parsed.request
                    val hostHeader = req.headers["host"]
                    val originHeader = req.headers["origin"]
                    val fetchSiteHeader = req.headers["sec-fetch-site"]
                    when {
                        !hostHeader.isNullOrBlank() && !isAllowedLocalHostHeader(hostHeader) -> {
                            jsonResponse(403, JSONObject().put("ok", false).put("error", "Disallowed Host header"))
                        }
                        req.path.startsWith("/api/") && fetchSiteHeader.equals("cross-site", ignoreCase = true) -> {
                            jsonResponse(403, JSONObject().put("ok", false).put("error", "Cross-site API request rejected"))
                        }
                        req.path.startsWith("/api/") && !originHeader.isNullOrBlank() &&
                            (!isSameOriginAsHost(originHeader, hostHeader.orEmpty()) ||
                                !originHeader.trim().lowercase().startsWith("$scheme://")) -> {
                            jsonResponse(403, JSONObject().put("ok", false).put("error", "Cross-origin API request rejected"))
                        }
                        else -> try {
                            routeRequest(req)
                        } catch (_: Exception) {
                            jsonResponse(500, JSONObject().put("ok", false).put("error", "Internal server error"))
                        }
                    }
                }
            }
            val out = s.getOutputStream()
            val header = buildString {
                append("HTTP/1.1 ").append(response.status).append(' ').append(statusText(response.status)).append("\r\n")
                append("Content-Type: ").append(response.contentType).append("\r\n")
                append("Content-Length: ").append(response.body.size).append("\r\n")
                response.locationHeader?.let { loc ->
                    append("Location: ").append(loc).append("\r\n")
                }
                append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("X-Frame-Options: DENY\r\n")
                append("Referrer-Policy: no-referrer\r\n")
                append("Content-Security-Policy: ").append(response.cspHeader).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                out.write(response.body)
                out.flush()
            }
        } finally {
            activeClientSockets.remove(socket)
        }
    }

    private sealed class ParsedHttpRequest {
        object Eof : ParsedHttpRequest()
        data class Error(val status: Int, val message: String) : ParsedHttpRequest()
        data class Ok(val request: HttpRequest) : ParsedHttpRequest()
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: String,
        val remoteIp: String
    ) {
        fun headerToken(): String? = headers["x-cw-token"]?.trim()?.takeIf { it.isNotEmpty() }
    }

    private data class HttpResponse(
        val status: Int,
        val contentType: String,
        val body: ByteArray,
        val cspHeader: String = CSP_HEADER,
        val locationHeader: String? = null
    )

    private fun readHttpRequest(input: InputStream, remoteIp: String): ParsedHttpRequest {
        val headerBytes = ByteArrayOutputStream()
        var state = 0
        var headerOverflow = false
        while (true) {
            val b = input.read()
            if (b == -1) break
            if (headerBytes.size() >= MAX_HEADER_BYTES) {
                headerOverflow = true
                break
            }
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
        if (headerOverflow) {
            return ParsedHttpRequest.Error(431, "Request headers too large")
        }
        val rawHeader = headerBytes.toString(StandardCharsets.ISO_8859_1.name())
        if (rawHeader.isBlank()) return ParsedHttpRequest.Eof
        val lines = rawHeader.split("\r\n")
        val firstLine = lines.firstOrNull() ?: return ParsedHttpRequest.Eof
        if (firstLine.length > MAX_LINE_BYTES) {
            return ParsedHttpRequest.Error(431, "Request line too long")
        }
        val requestLine = firstLine.split(" ")
        if (requestLine.size < 2) return ParsedHttpRequest.Error(400, "Malformed request line")
        val method = requestLine[0].uppercase()
        val rawTarget = requestLine[1]
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
        val query = parseQuery(queryStr)
            ?: return ParsedHttpRequest.Error(400, "Malformed query string")

        val headers = LinkedHashMap<String, String>()
        var headerCount = 0
        var contentLength = 0
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            if (line.length > MAX_LINE_BYTES) {
                return ParsedHttpRequest.Error(431, "Header line too long")
            }
            headerCount++
            if (headerCount > MAX_HEADER_COUNT) {
                return ParsedHttpRequest.Error(431, "Too many headers")
            }
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[name] = value
                if (name == "content-length") {
                    val parsedLen = value.toLongOrNull()
                        ?: return ParsedHttpRequest.Error(400, "Invalid Content-Length")
                    if (parsedLen < 0L) {
                        return ParsedHttpRequest.Error(400, "Negative Content-Length")
                    }
                    if (parsedLen > MAX_BODY_BYTES) {
                        return ParsedHttpRequest.Error(413, "Request payload too large")
                    }
                    contentLength = parsedLen.toInt()
                }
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
        return ParsedHttpRequest.Ok(HttpRequest(method, path, query, headers, body, remoteIp))
    }

    private fun parseQuery(queryStr: String): Map<String, String>? {
        if (queryStr.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        var count = 0
        for (pair in queryStr.split('&')) {
            if (pair.isEmpty()) continue
            count++
            if (count > 64) return null
            val eq = pair.indexOf('=')
            val k = try {
                URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, "UTF-8")
            } catch (_: IllegalArgumentException) {
                return null
            }
            val v = try {
                if (eq >= 0) URLDecoder.decode(pair.substring(eq + 1), "UTF-8") else ""
            } catch (_: IllegalArgumentException) {
                return null
            }
            out[k] = v
        }
        return out
    }

    private fun checkPinLockout(remoteIp: String, nowMs: Long): Boolean {
        val state = pinFailuresByIp[remoteIp] ?: return false
        return synchronized(state) {
            if (state.lockedUntilMs > nowMs) {
                true
            } else {
                if (state.lockedUntilMs != 0L) {
                    state.attempts = 0
                    state.lockedUntilMs = 0L
                }
                false
            }
        }
    }

    private fun recordPinFailure(remoteIp: String, nowMs: Long) {
        if (pinFailuresByIp.size >= MAX_TRACKED_PIN_IPS && !pinFailuresByIp.containsKey(remoteIp)) {
            pinFailuresByIp.entries.removeIf { (_, st) ->
                synchronized(st) { nowMs - st.lastAttemptMs > PIN_LOCKOUT_MS * 2 }
            }
            if (pinFailuresByIp.size >= MAX_TRACKED_PIN_IPS) {
                val oldestKey = pinFailuresByIp.keys.firstOrNull()
                if (oldestKey != null) pinFailuresByIp.remove(oldestKey)
            }
        }
        val state = pinFailuresByIp.computeIfAbsent(remoteIp) { PinFailureState() }
        synchronized(state) {
            if (nowMs - state.lastAttemptMs > PIN_LOCKOUT_MS) {
                state.attempts = 0
            }
            state.attempts++
            state.lastAttemptMs = nowMs
            if (state.attempts >= MAX_FAILED_PIN_ATTEMPTS) {
                state.lockedUntilMs = nowMs + PIN_LOCKOUT_MS
            }
        }
    }

    private fun clearPinFailures(remoteIp: String) {
        pinFailuresByIp.remove(remoteIp)
    }

    private fun routeRequest(req: HttpRequest): HttpResponse {
        if (req.method == "OPTIONS") {
            return HttpResponse(204, "text/plain; charset=utf-8", ByteArray(0))
        }
        if (serveStaticAtRoot && (req.path == "/api" || req.path.startsWith("/api/"))) {
            // The WASM app server is static-only: the native match API lives on its own origin.
            return jsonResponse(404, JSONObject().put("ok", false).put("error", "Not found"))
        }
        val requiredPin = bridge.requiredJoinPin()?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            req.method == "GET" && (req.path == "/" || req.path == "/index.html") -> {
                if (serveStaticAtRoot && staticAssetProvider != null) {
                    val asset = staticAssetProvider.invoke("index.html")
                    if (asset != null) {
                        HttpResponse(200, asset.contentType, asset.body, cspHeader = WASM_CSP_HEADER)
                    } else {
                        jsonResponse(503, JSONObject().put("ok", false).put("error", "WebAssembly bundle is not installed"))
                    }
                } else {
                    HttpResponse(200, "text/html; charset=utf-8", indexHtmlProvider())
                }
            }
            req.method == "GET" && req.path == "/wasm" && serveStaticAtRoot && staticAssetProvider != null -> {
                HttpResponse(302, "text/plain; charset=utf-8", ByteArray(0), locationHeader = "/")
            }
            req.method == "GET" && req.path.startsWith("/wasm/") && serveStaticAtRoot && staticAssetProvider != null -> {
                val rel = req.path.removePrefix("/wasm/").ifEmpty { "index.html" }
                val asset = staticAssetProvider.invoke(rel)
                if (asset != null) {
                    HttpResponse(200, asset.contentType, asset.body, cspHeader = WASM_CSP_HEADER)
                } else {
                    jsonResponse(404, JSONObject().put("ok", false).put("error", "Not found"))
                }
            }
            req.method == "GET" && req.path == "/api/info" -> {
                val token = req.headerToken() ?: req.query["token"].orEmpty()
                val isAuthed = requiredPin == null || (token.isNotBlank() && bridge.resolveSeatForToken(token) != null)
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
                    put("hostName", if (isAuthed) lobby.hostDisplayName else "Host")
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
                    put("requiresPin", requiredPin != null)
                    put("seats", encodeSeats(match?.seats ?: lobby.seats, redactNames = !isAuthed))
                }
                jsonResponse(200, o)
            }
            req.method == "POST" && req.path == "/api/join" -> {
                val payload = runCatching { JSONObject(req.body.ifBlank { "{}" }) }.getOrElse { JSONObject() }
                val name = payload.optString("name", "").trim()
                val existingToken = req.headerToken()
                    ?: payload.optString("token", "").takeIf { it.isNotBlank() }
                val providedPin = payload.optString("pin", "").trim()
                val isAuthorizedReconnect = existingToken != null && bridge.resolveSeatForToken(existingToken) != null
                if (requiredPin != null && !isAuthorizedReconnect) {
                    val nowMs = System.currentTimeMillis()
                    if (checkPinLockout(req.remoteIp, nowMs)) {
                        return jsonResponse(
                            429,
                            JSONObject()
                                .put("ok", false)
                                .put("error", "Too many failed PIN attempts. Please wait 60 seconds.")
                        )
                    }
                    val expectedBytes = requiredPin.toByteArray(StandardCharsets.UTF_8)
                    val providedBytes = providedPin.toByteArray(StandardCharsets.UTF_8)
                    if (!MessageDigest.isEqual(expectedBytes, providedBytes)) {
                        recordPinFailure(req.remoteIp, nowMs)
                        return jsonResponse(
                            403,
                            JSONObject()
                                .put("ok", false)
                                .put("error", bridge.invalidPinErrorMessage())
                        )
                    }
                    clearPinFailures(req.remoteIp)
                }
                val res = synchronized(joinGateLock) {
                    if (!running) {
                        return jsonResponse(503, JSONObject().put("ok", false).put("error", "Web host stopped"))
                    }
                    bridge.joinBrowserPlayer(name, existingToken)
                }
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
                val token = req.headerToken() ?: req.query["token"].orEmpty()
                var seatInfo = if (token.isNotBlank()) bridge.resolveSeatForToken(token) else null
                var isAuthed = requiredPin == null || seatInfo != null
                val clientVer = req.query["version"]?.toLongOrNull()
                // Disallow unauthenticated long-polling when a join PIN is active to prevent worker starvation
                val waitMs = if (isAuthed) {
                    (req.query["waitMs"]?.toLongOrNull() ?: 0L).coerceIn(0L, 15_000L)
                } else {
                    0L
                }
                var serverVer = bridge.currentStateVersion()
                if (clientVer != null && clientVer == serverVer && waitMs > 0L) {
                    if (activeLongPolls.incrementAndGet() <= MAX_CONCURRENT_LONG_POLLS) {
                        try {
                            val deadline = System.currentTimeMillis() + waitMs
                            versionLock.withLock {
                                while (running) {
                                    serverVer = bridge.currentStateVersion()
                                    if (serverVer != clientVer) break
                                    val remaining = deadline - System.currentTimeMillis()
                                    if (remaining <= 0L) break
                                    try {
                                        onLongPollWaiting?.invoke()
                                        versionChanged.await(remaining, TimeUnit.MILLISECONDS)
                                    } catch (_: InterruptedException) {
                                        break
                                    }
                                }
                            }
                            serverVer = bridge.currentStateVersion()
                        } finally {
                            activeLongPolls.decrementAndGet()
                        }
                    } else {
                        activeLongPolls.decrementAndGet()
                    }
                }
                if (clientVer != null && clientVer == serverVer) {
                    return jsonResponse(200, JSONObject().put("ok", true).put("unchanged", true).put("version", serverVer))
                }
                // The token may have been revoked, or the PIN turned on, while this poll waited: authorize
                // against the current token and PIN policy, for anonymous polls too.
                if (waitMs > 0L) {
                    seatInfo = if (token.isNotBlank()) bridge.resolveSeatForToken(token) else null
                    val currentPin = bridge.requiredJoinPin()?.trim()?.takeIf { it.isNotEmpty() }
                    isAuthed = currentPin == null || seatInfo != null
                }
                val lobby = bridge.currentLobbySnapshot()
                val match = if (isAuthed) bridge.currentMatchState() else null
                val commentary = if (isAuthed) bridge.currentAiCommentary() else null
                val o = buildStateJson(serverVer, seatInfo, lobby, match, commentary, redactNames = !isAuthed)
                jsonResponse(200, o)
            }
            req.method == "POST" && req.path == "/api/preview" -> {
                val payload = parseJsonBodyOrNull(req.body)
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Malformed JSON body"))
                val token = req.headerToken() ?: payload.optString("token", "")
                val placements = runCatching { decodePlacements(payload.optJSONArray("placements")) }.getOrNull()
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Invalid placements"))
                val loopChoices = runCatching { decodeLoopChoices(payload.optJSONObject("chosenLoopStarts")) }.getOrNull()
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Invalid loop choices"))
                val blankExchanges = runCatching { decodeBlankExchanges(payload.optJSONArray("blankExchanges")) }.getOrNull()
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Invalid blank exchanges"))
                val preview = bridge.previewBrowserPlay(token, placements, loopChoices, blankExchanges)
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
                val payload = parseJsonBodyOrNull(req.body)
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Malformed JSON body"))
                val token = req.headerToken() ?: payload.optString("token", "")
                val placements = runCatching { decodePlacements(payload.optJSONArray("placements")) }.getOrNull()
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Invalid placements"))
                val loopChoices = runCatching { decodeLoopChoices(payload.optJSONObject("chosenLoopStarts")) }.getOrNull()
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Invalid loop choices"))
                val blankExchanges = runCatching { decodeBlankExchanges(payload.optJSONArray("blankExchanges")) }.getOrNull()
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Invalid blank exchanges"))
                val res = bridge.submitBrowserPlay(token, placements, loopChoices, blankExchanges)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/swap" -> {
                val payload = parseJsonBodyOrNull(req.body)
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Malformed JSON body"))
                val token = req.headerToken() ?: payload.optString("token", "")
                val ids = runCatching {
                    buildList {
                        val arr = payload.optJSONArray("tileIds") ?: JSONArray()
                        require(arr.length() <= MAX_API_LIST_ITEMS)
                        for (i in 0 until arr.length()) add(arr.getInt(i))
                    }
                }.getOrNull() ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Invalid tileIds"))
                val res = bridge.submitBrowserSwap(token, ids)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/pass" -> {
                val payload = parseJsonBodyOrNull(req.body.ifBlank { "{}" })
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Malformed JSON body"))
                val token = req.headerToken() ?: payload.optString("token", "")
                val res = bridge.submitBrowserPass(token)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/resign" -> {
                val payload = parseJsonBodyOrNull(req.body.ifBlank { "{}" })
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Malformed JSON body"))
                val token = req.headerToken() ?: payload.optString("token", "")
                val res = bridge.submitBrowserResign(token)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/challenge" -> {
                val payload = parseJsonBodyOrNull(req.body.ifBlank { "{}" })
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Malformed JSON body"))
                val token = req.headerToken() ?: payload.optString("token", "")
                val res = bridge.submitBrowserChallenge(token)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "POST" && req.path == "/api/override" -> {
                val payload = parseJsonBodyOrNull(req.body)
                    ?: return jsonResponse(400, JSONObject().put("ok", false).put("error", "Malformed JSON body"))
                val token = req.headerToken() ?: payload.optString("token", "")
                val word = payload.optString("word", "").trim().uppercase().take(48)
                val isBan = payload.optBoolean("isBan", false)
                val res = bridge.submitBrowserOverride(token, word, isBan)
                jsonResponse(if (res.ok) 200 else 400, encodeActionResult(res))
            }
            req.method == "GET" && req.path == "/api/inspect" -> {
                val token = req.headerToken() ?: req.query["token"].orEmpty()
                if (requiredPin != null && (token.isBlank() || bridge.resolveSeatForToken(token) == null)) {
                    return jsonResponse(403, JSONObject().put("ok", false).put("error", "PIN authentication required"))
                }
                val x = req.query["x"]?.toIntOrNull()
                val y = req.query["y"]?.toIntOrNull()
                if (x == null || y == null) {
                    return jsonResponse(400, JSONObject().put("ok", false).put("error", "Missing x or y"))
                }
                val inspection = bridge.inspectPlayedTile(Coord(x, y))
                    ?: return jsonResponse(404, JSONObject().put("ok", false).put("error", "No played tile at ($x,$y)"))
                jsonResponse(200, encodeInspection(inspection))
            }
            req.method == "GET" && serveStaticAtRoot && staticAssetProvider != null && !req.path.startsWith("/api/") -> {
                val rel = req.path.removePrefix("/")
                val asset = staticAssetProvider.invoke(rel)
                if (asset != null) {
                    HttpResponse(200, asset.contentType, asset.body, cspHeader = WASM_CSP_HEADER)
                } else {
                    jsonResponse(404, JSONObject().put("ok", false).put("error", "Not found"))
                }
            }
            else -> jsonResponse(404, JSONObject().put("ok", false).put("error", "Not found"))
        }
    }

    private fun buildStateJson(
        version: Long,
        seatInfo: Pair<Int, String>?,
        lobby: WebLobbySnapshot,
        match: MatchState?,
        commentary: AiCommentaryMessage?,
        redactNames: Boolean = false
    ): JSONObject = JSONObject().apply {
        put("ok", true)
        put("unchanged", false)
        put("version", version)
        put("requiresPin", !bridge.requiredJoinPin().isNullOrBlank())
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
                val turnless = bridge.isSimultaneousTurnlessMode()
                put("isYourTurn", match != null && match.status == MatchStatus.IN_PROGRESS && (turnless || match.activeSeatIndex == seatInfo.first))
            })
        } else {
            put("you", JSONObject.NULL)
        }
        put("lobby", JSONObject().apply {
            put("hostName", if (redactNames) "Host" else lobby.hostDisplayName)
            put("hostLanguage", lobby.hostLanguageCode)
            put("rulesetName", lobby.rulesetName)
            put("boardWidth", lobby.boardWidth)
            put("boardHeight", lobby.boardHeight)
            put("topology", lobby.topologyLabel)
            put("allowReverseHorizontal", lobby.allowReverseHorizontal)
            put("allowReverseVertical", lobby.allowReverseVertical)
            put("doubleBidirectionalWords", lobby.doubleBidirectionalWords)
            put("triplePalindromeWords", lobby.triplePalindromeWords)
            put("seats", encodeSeats(lobby.seats, redactNames = redactNames))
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
                put("allowStealBlank", match.ruleset.allowStealBlank)
                put("doubleBidirectionalWords", match.ruleset.hasOppositeDirections && match.ruleset.doubleBidirectionalWords)
                put("triplePalindromeWords", match.ruleset.hasOppositeDirections && match.ruleset.triplePalindromeWords)
                put("isItemMode", com.competitivewords.app.firebase.ItemModeSessionCodec.isItemModeRoomRuleset(match.ruleset.name))
                put("isShiftyMode", match.ruleset.isShiftyMode)
                put("shiftyIntervalTurns", match.ruleset.shiftyIntervalTurns)
                com.competitivewords.core.engine.ShiftyBoardEngine.turnsUntilShift(match)?.let {
                    put("turnsUntilShift", it)
                }
                match.pendingBoardShift?.let { ps ->
                    put("pendingBoardShift", JSONObject().apply {
                        put("kind", ps.kind.name)
                        put("axis", ps.axis.name)
                        put("index", ps.index)
                        put("direction", ps.direction.name)
                        put("glyph", ps.direction.arrowGlyph)
                        if (ps.isRing) {
                            put("ringMinX", ps.ringMinX)
                            put("ringMinY", ps.ringMinY)
                            put("ringSize", ps.ringSize)
                        }
                    })
                }
                match.lastBoardShift?.let { ls ->
                    put("lastBoardShift", JSONObject().apply {
                        put("kind", ls.kind.name)
                        put("axis", ls.axis.name)
                        put("index", ls.index)
                        put("direction", ls.direction.name)
                        put("glyph", ls.direction.arrowGlyph)
                        put("executedOnTurn", ls.executedAfterTurnNumber)
                        if (ls.isRing) {
                            put("ringMinX", ls.ringMinX)
                            put("ringMinY", ls.ringMinY)
                            put("ringSize", ls.ringSize)
                        }
                    })
                }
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
                put("isTurnless", bridge.isSimultaneousTurnlessMode())
                put("turnNumber", match.turnNumber)
                put("status", match.status.name)
                put("clockMode", match.ruleset.matchClock.mode.name)
                put("clocks", JSONObject().apply {
                    for ((s, ms) in match.remainingClockMillis) put(s.toString(), ms)
                })
                match.endReason?.let { put("endReason", it) }
                if (match.resignedSeats.isNotEmpty()) put("resignedSeats", JSONArray(match.resignedSeats.toList()))
                match.endCode?.let { put("endCode", it.name) }
                match.endActorName?.let { put("endActorName", it) }
                put("consecutiveScorelessTurns", match.consecutiveScorelessTurns)
                put("startZone", JSONArray().apply {
                    for (c in match.board.startZone.squares()) {
                        put(JSONObject().put("x", c.x).put("y", c.y))
                    }
                })
                put("bonusSquares", JSONArray().apply {
                    val hideMystery = match.ruleset.mysteryBonusSquares && match.status != MatchStatus.FINISHED
                    for ((c, b) in match.board.bonusSquares) {
                        if (b != BonusSquareType.NONE) {
                            val masked = hideMystery && b != BonusSquareType.BLOCKED && match.board.tileAt(c) == null
                            put(JSONObject().put("x", c.x).put("y", c.y).put("code", if (masked) "?" else b.code))
                        }
                    }
                })
                put("placedTiles", JSONArray().apply {
                    for ((c, p) in match.board.placedTiles) {
                        put(JSONObject().apply {
                            put("x", c.x)
                            put("y", c.y)
                            put("tileId", p.tile.id)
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

    private fun encodeSeats(seats: List<PlayerSeat>, redactNames: Boolean = false): JSONArray = JSONArray().apply {
        for (s in seats) {
            put(JSONObject().apply {
                put("seatIndex", s.seatIndex)
                put("displayName", if (redactNames) "Player ${s.seatIndex + 1}" else s.displayName)
                put("kind", s.kind.name)
                put("isWebPlayer", s.playerId.startsWith("web-"))
                s.aiTier?.let { put("aiTier", it) }
                if (s.kind == PlayerKind.AI && s.aiStyle != AiStyle.BALANCED) {
                    put("aiStyle", AiDifficulty.styleName(s.aiStyle))
                }
            })
        }
    }

    private fun parseJsonBodyOrNull(body: String): JSONObject? =
        runCatching { JSONObject(body) }.getOrNull()

    private fun decodePlacements(arr: JSONArray?): List<TilePlacementInput> = buildList {
        if (arr == null) return@buildList
        require(arr.length() <= MAX_API_LIST_ITEMS)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            add(
                TilePlacementInput(
                    coord = Coord(o.getInt("x"), o.getInt("y")),
                    tileId = o.getInt("tileId"),
                    assignedBlankSymbol = o.optString("assignedBlankSymbol", "").take(8).takeIf { it.isNotBlank() }
                )
            )
        }
    }

    private fun decodeBlankExchanges(arr: JSONArray?): List<BlankExchange> = buildList {
        if (arr == null) return@buildList
        require(arr.length() <= MAX_API_LIST_ITEMS)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            add(BlankExchange(Coord(o.getInt("x"), o.getInt("y")), o.getInt("rackTileId")))
        }
    }

    private fun decodeLoopChoices(obj: JSONObject?): Map<String, Int> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            require(out.size < MAX_API_LIST_ITEMS)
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
        302 -> "Found"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        431 -> "Request Header Fields Too Large"
        503 -> "Service Unavailable"
        else -> "Internal Server Error"
    }

    companion object {
        /** Preferred port of the LAN match server (LAN client + `/api/`). */
        const val DEFAULT_API_PORT = 8080
        /**
         * Preferred port of the static-only WASM app server. Its fallback range (+10) never overlaps
         * [DEFAULT_API_PORT]'s, so the downloaded app and the match API never share an origin.
         */
        const val DEFAULT_WASM_APP_PORT = 8180
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_HEADER_COUNT = 64
        private const val MAX_LINE_BYTES = 8 * 1024
        private const val MAX_API_LIST_ITEMS = 64
        private const val MAX_BODY_BYTES = 256 * 1024
        private const val MAX_FAILED_PIN_ATTEMPTS = 5
        private const val PIN_LOCKOUT_MS = 60_000L
        private const val MAX_TRACKED_PIN_IPS = 256
        private const val MAX_CONCURRENT_LONG_POLLS = 16
        private const val CLIENT_WORKERS = 32
        private const val CLIENT_QUEUE_CAPACITY = 64
        private const val REQUEST_READ_DEADLINE_MS = 10_000L
        private const val TLS_HANDSHAKE_TIMEOUT_MS = 10_000
        private const val CSP_HEADER =
            "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'"
        private const val WASM_CSP_HEADER =
            "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; connect-src 'self' wss: https:; img-src 'self' data:; frame-ancestors 'none'"

        /**
         * Returns true if [rawHost] is strictly a loopback address (`localhost`, `127.x.x.x`, `::1`)
         * or a private LAN IPv4/IPv6 literal (`10.x`, `192.168.x`, `172.16-31.x`, `169.254.x`, `fc/fd`, `fe80:`).
         */
        fun isStrictLocalIpOrLoopback(rawHost: String): Boolean {
            val host = rawHost.trim().lowercase().removePrefix("[").removeSuffix("]")
            if (host.isEmpty() || host.length > 45) return false
            if (host == "localhost" || host == "::1") return true
            if (host.contains(':')) {
                return isStrictLocalIpv6Literal(host)
            }
            val parts = host.split('.')
            if (parts.size != 4) return false
            val octets = parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            val (a, b) = octets[0] to octets[1]
            return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)
        }

        private fun isStrictLocalIpv6Literal(host: String): Boolean {
            if (host.startsWith(":") && !host.startsWith("::")) return false
            if (host.endsWith(":") && !host.endsWith("::")) return false
            if (host.contains(":::")) return false
            val doubleColonParts = host.split("::")
            if (doubleColonParts.size > 2) return false
            val leftGroups = if (doubleColonParts[0].isEmpty()) emptyList() else doubleColonParts[0].split(':')
            val rightGroups = if (doubleColonParts.size == 2 && doubleColonParts[1].isNotEmpty()) doubleColonParts[1].split(':') else emptyList()
            val allGroups = leftGroups + rightGroups
            val hasCompression = doubleColonParts.size == 2
            if (hasCompression) {
                if (allGroups.size >= 8) return false
            } else {
                if (allGroups.size != 8) return false
            }
            if (allGroups.any { g -> g.isEmpty() || g.length > 4 || !g.all { it.isDigit() || it in 'a'..'f' } }) {
                return false
            }
            val firstGroup = leftGroups.firstOrNull()?.toInt(16) ?: return false
            // ULA fc00::/7 (fc00..fdff) or Link-Local fe80::/10 (fe80..febf)
            return (firstGroup in 0xFC00..0xFDFF) || (firstGroup in 0xFE80..0xFEBF)
        }

        /**
         * Validates the HTTP `Host` header against DNS rebinding attacks by allowing only
         * loopback, private LAN IPs, or `.local` mDNS hostnames.
         */
        internal fun isAllowedLocalHostHeader(hostHeader: String): Boolean {
            val (host, port) = splitHostAndPort(hostHeader) ?: return false
            if (port != null && port !in 1..65535) return false
            return isStrictLocalIpOrLoopback(host) ||
                (host.endsWith(".local") && host.length in 7..128 && host.all { it.isLetterOrDigit() || it == '-' || it == '.' })
        }

        /**
         * Verifies that an HTTP `Origin` header matches the request `Host` header (same-origin CSRF defense).
         */
        internal fun isSameOriginAsHost(originHeader: String, hostHeader: String): Boolean {
            val uri = runCatching { URI(originHeader.trim()) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val originHost = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return false
            val originPort = if (uri.port != -1) uri.port else if (scheme == "https") 443 else 80
            val (reqHost, reqPortRaw) = splitHostAndPort(hostHeader) ?: return false
            val reqPort = reqPortRaw ?: if (scheme == "https") 443 else 80
            return originHost == reqHost && originPort == reqPort
        }

        private fun splitHostAndPort(raw: String): Pair<String, Int?>? {
            val trimmed = raw.trim().lowercase()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("[")) {
                val closeIdx = trimmed.indexOf(']')
                if (closeIdx <= 1) return null
                val host = trimmed.substring(1, closeIdx)
                val rest = trimmed.substring(closeIdx + 1)
                if (rest.isEmpty()) return host to null
                if (!rest.startsWith(":")) return null
                val port = rest.substring(1).toIntOrNull() ?: return null
                return host to port
            }
            val firstColon = trimmed.indexOf(':')
            if (firstColon < 0) return trimmed to null
            if (trimmed.indexOf(':', firstColon + 1) >= 0) return null // unbracketed IPv6 ambiguous with port
            val host = trimmed.substring(0, firstColon)
            val port = trimmed.substring(firstColon + 1).toIntOrNull() ?: return null
            return host to port
        }

        /**
         * Resolves the highest-priority local Wi-Fi / LAN IPv4 address so the embedded browser
         * server binds strictly to the local network interface instead of wildcard `0.0.0.0`.
         */
        fun resolvePreferredLanBindAddress(): java.net.InetAddress? {
            val ranked = mutableListOf<Pair<Int, java.net.InetAddress>>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                if (ifaces != null) {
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
                                if (isStrictLocalIpOrLoopback(ip)) {
                                    ranked.add(priority to addr)
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
            return ranked.minByOrNull { it.first }?.second
        }

        /**
         * Discovers all non-loopback local IPv4 addresses (prioritizing Wi-Fi / private LAN interfaces)
         * and formats them as reachable `http://<ip>:<port>` URLs.
         */
        fun buildReachableUrls(port: Int, scheme: String = "http"): List<String> {
            val ranked = mutableListOf<Pair<Int, String>>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                if (ifaces != null) {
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
                                if (isStrictLocalIpOrLoopback(ip)) {
                                    ranked.add(priority to "$scheme://$ip:$port")
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
            val unique = ranked.sortedBy { it.first }.map { it.second }.distinct()
            return if (unique.isNotEmpty()) unique else listOf("$scheme://127.0.0.1:$port")
        }
    }
}

/**
 * Fails reads once [budgetMs] has elapsed since it was created, so a slow client can't hold a worker
 * indefinitely. Elapsed time is measured on the monotonic clock, so a wall-clock change can't stretch it.
 */
private class DeadlineInputStream(
    private val delegate: java.io.InputStream,
    private val budgetMs: Long,
    private val socket: Socket? = null
) : java.io.InputStream() {
    private val startNs = System.nanoTime()

    /** Fails once the budget is spent; otherwise caps the next blocking read at the time left. */
    private fun check() {
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        val remaining = budgetMs - elapsedMs
        if (remaining <= 0) {
            throw java.net.SocketTimeoutException("Request read deadline exceeded")
        }
        socket?.let { val _ = runCatching { it.soTimeout = remaining.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt() } }
    }

    override fun read(): Int {
        check()
        return delegate.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        check()
        return delegate.read(b, off, len)
    }

    override fun available(): Int = delegate.available()

    override fun close() = delegate.close()
}
