package com.competitivewords.app

import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.WasmBundleRepository
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.NetworkSettings
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.TilePlacementInput
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class WasmBundleAndServingTest {

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class TinyStaticHttpServer(
        private val routes: MutableMap<String, Pair<String, ByteArray>>
    ) {
        private val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        @Volatile private var running = true
        val port: Int get() = ss.localPort

        fun start() {
            pool.execute {
                while (running && !ss.isClosed) {
                    val sock = runCatching { ss.accept() }.getOrNull() ?: break
                    pool.execute {
                        sock.use { s ->
                            s.soTimeout = 5_000
                            val input = BufferedInputStream(s.getInputStream())
                            val lineBuf = ByteArrayOutputStream()
                            while (true) {
                                val b = input.read()
                                if (b == -1 || b == '\n'.code) break
                                if (b != '\r'.code) lineBuf.write(b)
                            }
                            val reqLine = lineBuf.toString(StandardCharsets.US_ASCII.name())
                            val rawPath = reqLine.split(" ").getOrNull(1)?.substringBefore('?').orEmpty()
                            val entry = routes[rawPath]
                            val out = s.getOutputStream()
                            if (entry != null) {
                                val (ct, body) = entry
                                val header = "HTTP/1.1 200 OK\r\nContent-Type: $ct\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                                out.write(body)
                            } else {
                                val body = "Not found".toByteArray(StandardCharsets.UTF_8)
                                val header = "HTTP/1.1 404 Not Found\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                                out.write(body)
                            }
                            out.flush()
                        }
                    }
                }
            }
        }

        fun stop() {
            running = false
            val _ = runCatching { ss.close() }
            pool.shutdownNow()
        }
    }

    private fun stubBridge(): WebHostBridge = object : WebHostBridge {
        override fun currentStateVersion(): Long = 1L
        override fun currentLobbySnapshot(): WebLobbySnapshot = WebLobbySnapshot(
            hostDisplayName = "Host",
            rulesetName = "Standard 15x15",
            boardWidth = 15,
            boardHeight = 15,
            topologyLabel = "Flat",
            seats = emptyList()
        )
        override fun currentMatchState(): MatchState? = null
        override fun currentAiCommentary(): AiCommentaryMessage? = null
        override fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult =
            WebJoinResult(ok = false, error = "Closed")
        override fun resolveSeatForToken(token: String): Pair<Int, String>? = null
        override fun previewBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): MatchEngine.MovePreviewResult = MatchEngine.MovePreviewResult.Invalid("N/A")
        override fun submitBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): WebActionResult = WebActionResult(false, "N/A")
        override fun submitBrowserSwap(token: String, tileIds: List<Int>): WebActionResult = WebActionResult(false, "N/A")
        override fun submitBrowserPass(token: String): WebActionResult = WebActionResult(false, "N/A")
        override fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult = WebActionResult(false, "N/A")
        override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
    }

    private fun httpGet(url: String): Triple<Int, Map<String, String>, ByteArray> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = 5_000
            readTimeout = 5_000
        }
        return try {
            val status = conn.responseCode
            val stream = if (status in 200..399) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes() } ?: ByteArray(0)
            val headers = LinkedHashMap<String, String>()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && !v.isNullOrEmpty()) headers[k.lowercase()] = v.first()
            }
            Triple(status, headers, body)
        } finally {
            conn.disconnect()
        }
    }

    @Test
    fun remoteBundleUrlAndAssetPathValidationEnforcesAllowlists() {
        assertTrue(WasmBundleRepository.isAllowedRemoteBundleUrl(WasmBundleRepository.DEFAULT_MANIFEST_URL))
        assertTrue(WasmBundleRepository.isAllowedRemoteBundleUrl("https://github.com/senorsunday/competitive-words/releases/download/v1/app.wasm"))
        assertFalse(WasmBundleRepository.isAllowedRemoteBundleUrl("http://senorsunday.github.io/competitive-words/wasm-manifest.json"))
        assertFalse(WasmBundleRepository.isAllowedRemoteBundleUrl("https://senorsunday.github.io:8443/competitive-words/wasm-manifest.json"))
        assertFalse(WasmBundleRepository.isAllowedRemoteBundleUrl("https://user:pass@senorsunday.github.io/competitive-words/wasm-manifest.json"))
        assertFalse(WasmBundleRepository.isAllowedRemoteBundleUrl("https://evil.example.com/wasm-manifest.json"))
        assertFalse(WasmBundleRepository.isAllowedRemoteBundleUrl("http://127.0.0.1:8080/wasm-manifest.json"))

        assertTrue(WasmBundleRepository.isValidRelativeAssetPath("index.html"))
        assertTrue(WasmBundleRepository.isValidRelativeAssetPath("styles.css"))
        assertTrue(WasmBundleRepository.isValidRelativeAssetPath("e84eef638950a38fc04e.wasm"))
        assertTrue(WasmBundleRepository.isValidRelativeAssetPath("sub/app.mjs"))
        assertTrue(WasmBundleRepository.isValidRelativeAssetPath("fonts/fraunces.ttf"))
        assertEquals("font/ttf", WasmBundleRepository.contentTypeForPath("fonts/fraunces.ttf"))
        assertFalse(WasmBundleRepository.isValidRelativeAssetPath(""))
        assertFalse(WasmBundleRepository.isValidRelativeAssetPath("/etc/passwd"))
        assertFalse(WasmBundleRepository.isValidRelativeAssetPath("../secret.html"))
        assertFalse(WasmBundleRepository.isValidRelativeAssetPath("sub/../index.html"))
        assertFalse(WasmBundleRepository.isValidRelativeAssetPath("dir\\app.js"))
        assertFalse(WasmBundleRepository.isValidRelativeAssetPath("payload.dex"))
        assertFalse(WasmBundleRepository.isValidRelativeAssetPath("native.so"))
    }

    @Test
    fun downloadVerifyServeStandaloneAndCohostedWasmBundleEndToEnd() {
        val indexBytes = "<!doctype html><html><body>WASM_BUNDLE_OK</body></html>".toByteArray(StandardCharsets.UTF_8)
        val jsBytes = "console.log('wasm-loader-ok');".toByteArray(StandardCharsets.UTF_8)
        val wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00)
        val bundledLexBytes = "FAKE_GZIP_LEXICON_BYTES".toByteArray(StandardCharsets.UTF_8)

        val routes = mutableMapOf<String, Pair<String, ByteArray>>()
        val remoteServer = TinyStaticHttpServer(routes)
        remoteServer.start()
        val tempRoot = Files.createTempDirectory("cw-wasm-bundle-test").toFile()
        try {
            val baseUrl = "http://127.0.0.1:${remoteServer.port}"
            val manifestJson = JSONObject().apply {
                put("version", 1)
                put("generatedAtUtc", "2026-12-18T12:00:00Z")
                put("baseUrl", baseUrl)
                put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", sha256Hex(indexBytes)).put("size", indexBytes.size))
                    put(JSONObject().put("path", "competitive-words-wasm.js").put("sha256", sha256Hex(jsBytes)).put("size", jsBytes.size))
                    put(JSONObject().put("path", "abc123.wasm").put("sha256", sha256Hex(wasmBytes)).put("size", wasmBytes.size))
                })
            }.toString()
            routes["/wasm-manifest.json"] = "application/json" to manifestJson.toByteArray(StandardCharsets.UTF_8)
            routes["/index.html"] = "text/html" to indexBytes
            routes["/competitive-words-wasm.js"] = "application/javascript" to jsBytes
            routes["/abc123.wasm"] = "application/wasm" to wasmBytes

            val repo = WasmBundleRepository(
                bundleRootDir = File(tempRoot, "wasm_bundle"),
                assetBytesLoader = { path -> if (path == "lexicons/en-open.lex") bundledLexBytes else null },
                manifestUrl = "$baseUrl/wasm-manifest.json",
                enforceRemoteHostAllowlist = false
            )
            assertFalse(repo.getStatus().isInstalled)

            val progressSeen = mutableListOf<String>()
            val downloadRes = repo.downloadOrUpdate { progressSeen.add(it.currentFile) }
            assertTrue("Download should succeed: ${downloadRes.exceptionOrNull()}", downloadRes.isSuccess)
            val status = downloadRes.getOrThrow()
            assertTrue(status.isInstalled)
            assertEquals(3, status.fileCount)
            assertEquals((indexBytes.size + jsBytes.size + wasmBytes.size).toLong(), status.totalBytes)
            assertTrue(progressSeen.contains("abc123.wasm"))

            // Verify static asset resolution & path traversal confinement
            val resolvedWasm = repo.resolveStaticAsset("abc123.wasm")
            assertNotNull(resolvedWasm)
            assertEquals("application/wasm", resolvedWasm!!.contentType)
            assertArrayEquals(wasmBytes, resolvedWasm.body)
            assertArrayEquals(bundledLexBytes, repo.resolveStaticAsset("lexicons/bundled/en-open.lex")?.body)
            assertNull(repo.resolveStaticAsset("../installed_manifest.json"))
            assertNull(repo.resolveStaticAsset("lexicons/bundled/../../secret.lex"))

            // Tampered SHA-256 on update must fail closed and keep existing verified bundle intact
            routes["/abc123.wasm"] = "application/wasm" to byteArrayOf(0x00, 0x01, 0x02, 0x03)
            val tamperedManifest = JSONObject(manifestJson).apply {
                getJSONArray("files").getJSONObject(2).put("size", 4)
            }.toString()
            routes["/wasm-manifest.json"] = "application/json" to tamperedManifest.toByteArray(StandardCharsets.UTF_8)
            val tamperedRes = repo.downloadOrUpdate()
            assertTrue("Tampered WASM binary must fail SHA-256 verification", tamperedRes.isFailure)
            assertArrayEquals(wasmBytes, repo.resolveStaticAsset("abc123.wasm")?.body)

            // 1. Standalone WASM server serves directly at "/"
            val standalone = LocalWebHostServer(
                indexHtmlProvider = { "LAN_CLIENT".toByteArray(StandardCharsets.UTF_8) },
                bridge = stubBridge(),
                tls = null,
                staticAssetProvider = repo::resolveStaticAsset,
                serveStaticAtRoot = true
            )
            try {
                val startedLatch = CountDownLatch(1)
                val portRef = AtomicReference<Int>()
                standalone.start(
                    preferredPort = 0,
                    bindAddress = InetAddress.getByName("127.0.0.1"),
                    onStarted = { p, _ -> portRef.set(p); startedLatch.countDown() }
                )
                assertTrue(startedLatch.await(5, TimeUnit.SECONDS))
                val p = portRef.get()

                val (rootStatus, rootHeaders, rootBody) = httpGet("http://127.0.0.1:$p/")
                assertEquals(200, rootStatus)
                assertArrayEquals(indexBytes, rootBody)
                val rootCsp = rootHeaders["content-security-policy"].orEmpty()
                assertTrue("WASM root response must allow wasm-unsafe-eval: $rootCsp", rootCsp.contains("'wasm-unsafe-eval'"))

                val (wasmStatus, wasmHeaders, wasmRespBody) = httpGet("http://127.0.0.1:$p/abc123.wasm")
                assertEquals(200, wasmStatus)
                assertEquals("application/wasm", wasmHeaders["content-type"])
                assertArrayEquals(wasmBytes, wasmRespBody)

                val (lexStatus, _, lexBody) = httpGet("http://127.0.0.1:$p/lexicons/bundled/en-open.lex")
                assertEquals(200, lexStatus)
                assertArrayEquals(bundledLexBytes, lexBody)

                val (travStatus, _, _) = httpGet("http://127.0.0.1:$p/../installed_manifest.json")
                assertEquals(404, travStatus)

                // The WASM app server is static-only: the native match API is never on its origin.
                val (apiStatus, _, _) = httpGet("http://127.0.0.1:$p/api/info")
                assertEquals(404, apiStatus)
                val (apiStateStatus, _, _) = httpGet("http://127.0.0.1:$p/api/state")
                assertEquals(404, apiStateStatus)
            } finally {
                standalone.close()
            }

            // 2. The Match Web Host serves the LAN client at "/" and never the downloaded WASM build,
            //    even when given an asset provider, so downloaded code never shares the seat-token origin.
            val cohosted = LocalWebHostServer(
                indexHtmlProvider = { "<html>LAN_MATCH_CLIENT</html>".toByteArray(StandardCharsets.UTF_8) },
                bridge = stubBridge(),
                tls = null,
                staticAssetProvider = repo::resolveStaticAsset,
                serveStaticAtRoot = false
            )
            try {
                val startedLatch = CountDownLatch(1)
                val portRef = AtomicReference<Int>()
                cohosted.start(
                    preferredPort = 0,
                    bindAddress = InetAddress.getByName("127.0.0.1"),
                    onStarted = { p, _ -> portRef.set(p); startedLatch.countDown() }
                )
                assertTrue(startedLatch.await(5, TimeUnit.SECONDS))
                val p = portRef.get()

                val (lanStatus, lanHeaders, lanBody) = httpGet("http://127.0.0.1:$p/")
                assertEquals(200, lanStatus)
                assertTrue(String(lanBody, StandardCharsets.UTF_8).contains("LAN_MATCH_CLIENT"))
                assertFalse(lanHeaders["content-security-policy"].orEmpty().contains("wasm-unsafe-eval"))

                val (redirStatus, _, _) = httpGet("http://127.0.0.1:$p/wasm")
                assertEquals(404, redirStatus)

                val (subIndexStatus, _, _) = httpGet("http://127.0.0.1:$p/wasm/")
                assertEquals(404, subIndexStatus)

                val (subWasmStatus, _, _) = httpGet("http://127.0.0.1:$p/wasm/abc123.wasm")
                assertEquals(404, subWasmStatus)

                val (apiInfoStatus, _, _) = httpGet("http://127.0.0.1:$p/api/info")
                assertEquals(200, apiInfoStatus)
            } finally {
                cohosted.close()
            }

            // Delete removes cached files cleanly
            repo.deleteBundle()
            assertFalse(repo.getStatus().isInstalled)
            assertNull(repo.resolveStaticAsset("index.html"))
        } finally {
            remoteServer.stop()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun incrementalUpdateReusesUnchangedFilesAndHandlesCorruptionAndHttpFailures() {
        val indexV1 = "<!doctype html><html>V1</html>".toByteArray(StandardCharsets.UTF_8)
        val indexV2 = "<!doctype html><html>V2_UPDATED</html>".toByteArray(StandardCharsets.UTF_8)
        val jsBytes = "console.log('unchanged-js');".toByteArray(StandardCharsets.UTF_8)
        val wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00, 0x07)

        val requestCounts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        val routes = mutableMapOf<String, Pair<String, ByteArray>>()
        val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val pool = Executors.newCachedThreadPool()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        pool.execute {
            while (running.get() && !ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                pool.execute {
                    sock.use { s ->
                        s.soTimeout = 5_000
                        val input = BufferedInputStream(s.getInputStream())
                        val lineBuf = ByteArrayOutputStream()
                        while (true) {
                            val b = input.read()
                            if (b == -1 || b == '\n'.code) break
                            if (b != '\r'.code) lineBuf.write(b)
                        }
                        val rawPath = lineBuf.toString(StandardCharsets.US_ASCII.name())
                            .split(" ").getOrNull(1)?.substringBefore('?').orEmpty()
                        requestCounts.computeIfAbsent(rawPath) { java.util.concurrent.atomic.AtomicInteger(0) }.incrementAndGet()
                        val entry = routes[rawPath]
                        val out = s.getOutputStream()
                        if (entry != null) {
                            val (ct, body) = entry
                            val header = "HTTP/1.1 200 OK\r\nContent-Type: $ct\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            out.write(header.toByteArray(StandardCharsets.US_ASCII))
                            out.write(body)
                        } else {
                            val body = "Server Error".toByteArray(StandardCharsets.UTF_8)
                            val header = "HTTP/1.1 500 Internal Server Error\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            out.write(header.toByteArray(StandardCharsets.US_ASCII))
                            out.write(body)
                        }
                        out.flush()
                    }
                }
            }
        }

        val tempRoot = Files.createTempDirectory("cw-wasm-incremental-test").toFile()
        try {
            val baseUrl = "http://127.0.0.1:${ss.localPort}"
            fun buildManifest(indexBytes: ByteArray): String = JSONObject().apply {
                put("version", 1)
                put("generatedAtUtc", "2026-12-18T12:00:00Z")
                put("baseUrl", baseUrl)
                put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", sha256Hex(indexBytes)).put("size", indexBytes.size))
                    put(JSONObject().put("path", "app.js").put("sha256", sha256Hex(jsBytes)).put("size", jsBytes.size))
                    put(JSONObject().put("path", "core.wasm").put("sha256", sha256Hex(wasmBytes)).put("size", wasmBytes.size))
                })
            }.toString()

            routes["/wasm-manifest.json"] = "application/json" to buildManifest(indexV1).toByteArray(StandardCharsets.UTF_8)
            routes["/index.html"] = "text/html" to indexV1
            routes["/app.js"] = "application/javascript" to jsBytes
            routes["/core.wasm"] = "application/wasm" to wasmBytes

            val bundleDir = File(tempRoot, "wasm_bundle")
            val repo = WasmBundleRepository(
                bundleRootDir = bundleDir,
                assetBytesLoader = { null },
                manifestUrl = "$baseUrl/wasm-manifest.json",
                enforceRemoteHostAllowlist = false
            )

            // Initial install fetches all 3 assets once
            assertTrue(repo.downloadOrUpdate().isSuccess)
            assertEquals(1, requestCounts["/index.html"]?.get())
            assertEquals(1, requestCounts["/app.js"]?.get())
            assertEquals(1, requestCounts["/core.wasm"]?.get())

            // Incremental update: only index.html changes -> app.js and core.wasm MUST be reused locally
            routes["/wasm-manifest.json"] = "application/json" to buildManifest(indexV2).toByteArray(StandardCharsets.UTF_8)
            routes["/index.html"] = "text/html" to indexV2
            val updateRes = repo.downloadOrUpdate()
            assertTrue("Incremental update should succeed: ${updateRes.exceptionOrNull()}", updateRes.isSuccess)
            assertEquals(2, requestCounts["/index.html"]?.get())
            assertEquals("Unchanged JS must not be re-downloaded", 1, requestCounts["/app.js"]?.get())
            assertEquals("Unchanged WASM must not be re-downloaded", 1, requestCounts["/core.wasm"]?.get())
            assertArrayEquals(indexV2, repo.resolveStaticAsset("index.html")?.body)
            assertArrayEquals(wasmBytes, repo.resolveStaticAsset("core.wasm")?.body)

            // Remote HTTP 500 during subsequent update must preserve V2 bundle intact
            routes.remove("/index.html")
            routes["/wasm-manifest.json"] = "application/json" to buildManifest(indexV1).toByteArray(StandardCharsets.UTF_8)
            assertTrue(repo.downloadOrUpdate().isFailure)
            assertTrue(repo.getStatus().isInstalled)
            assertArrayEquals(indexV2, repo.resolveStaticAsset("index.html")?.body)

            // Deleting a verified file on disk invalidates installed status
            val wasmOnDisk = File(File(bundleDir, "current"), "core.wasm")
            assertTrue(wasmOnDisk.delete())
            assertFalse(repo.getStatus().isInstalled)
        } finally {
            running.set(false)
            val _ = runCatching { ss.close() }
            pool.shutdownNow()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun malformedOrOutOfPolicyManifestsAreRejected() {
        val routes = mutableMapOf<String, Pair<String, ByteArray>>()
        val remoteServer = TinyStaticHttpServer(routes)
        remoteServer.start()
        val tempRoot = Files.createTempDirectory("cw-wasm-manifest-reject").toFile()
        try {
            val baseUrl = "http://127.0.0.1:${remoteServer.port}"
            val dummyHash = sha256Hex("ok".toByteArray(StandardCharsets.UTF_8))

            val repo = WasmBundleRepository(
                bundleRootDir = File(tempRoot, "wasm_bundle"),
                assetBytesLoader = { null },
                manifestUrl = "$baseUrl/wasm-manifest.json",
                enforceRemoteHostAllowlist = false
            )

            val badManifests = listOf(
                // Unsupported manifest version
                JSONObject().put("version", 99).put("baseUrl", baseUrl).put("files", JSONArray()),
                // Missing index.html
                JSONObject().put("version", 1).put("baseUrl", baseUrl).put("files", JSONArray().apply {
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "mod.wasm").put("sha256", dummyHash).put("size", 2))
                }),
                // Missing .wasm
                JSONObject().put("version", 1).put("baseUrl", baseUrl).put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                }),
                // Missing .js
                JSONObject().put("version", 1).put("baseUrl", baseUrl).put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "mod.wasm").put("sha256", dummyHash).put("size", 2))
                }),
                // Duplicate path
                JSONObject().put("version", 1).put("baseUrl", baseUrl).put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "mod.wasm").put("sha256", dummyHash).put("size", 2))
                }),
                // Invalid SHA-256 format
                JSONObject().put("version", 1).put("baseUrl", baseUrl).put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", "not-a-hex-digest").put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "mod.wasm").put("sha256", dummyHash).put("size", 2))
                }),
                // Single file exceeding 25 MB cap
                JSONObject().put("version", 1).put("baseUrl", baseUrl).put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "mod.wasm").put("sha256", dummyHash).put("size", 30L * 1024L * 1024L))
                }),
                // Exceeding 32-file cap
                JSONObject().put("version", 1).put("baseUrl", baseUrl).put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "mod.wasm").put("sha256", dummyHash).put("size", 2))
                    for (i in 1..31) {
                        put(JSONObject().put("path", "extra_$i.js").put("sha256", dummyHash).put("size", 2))
                    }
                })
            )

            badManifests.forEachIndexed { idx, manifestObj ->
                routes["/wasm-manifest.json"] = "application/json" to manifestObj.toString().toByteArray(StandardCharsets.UTF_8)
                val res = repo.downloadOrUpdate()
                assertTrue("Manifest #$idx must be rejected", res.isFailure)
            }

            // Enforcing remote host allowlist blocks localhost manifest URL immediately
            val strictRepo = WasmBundleRepository(
                bundleRootDir = File(tempRoot, "wasm_strict"),
                assetBytesLoader = { null },
                manifestUrl = "$baseUrl/wasm-manifest.json",
                enforceRemoteHostAllowlist = true
            )
            assertTrue(strictRepo.downloadOrUpdate().isFailure)
        } finally {
            remoteServer.stop()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun localWebHostServerWasmEdgeCasesAndDnsRebindingProtection() {
        val tempRoot = Files.createTempDirectory("cw-wasm-server-edge").toFile()
        try {
            val emptyRepo = WasmBundleRepository(
                bundleRootDir = File(tempRoot, "empty_bundle"),
                assetBytesLoader = { null },
                enforceRemoteHostAllowlist = false
            )

            // 1. Standalone WASM mode with uninstalled bundle returns 503 at "/" and 302 from "/wasm" -> "/"
            val server = LocalWebHostServer(
                indexHtmlProvider = { "LAN_CLIENT".toByteArray(StandardCharsets.UTF_8) },
                bridge = stubBridge(),
                tls = null,
                staticAssetProvider = emptyRepo::resolveStaticAsset,
                serveStaticAtRoot = true
            )
            try {
                val startedLatch = CountDownLatch(1)
                val portRef = AtomicReference<Int>()
                server.start(
                    preferredPort = 0,
                    bindAddress = InetAddress.getByName("127.0.0.1"),
                    onStarted = { p, _ -> portRef.set(p); startedLatch.countDown() }
                )
                assertTrue(startedLatch.await(5, TimeUnit.SECONDS))
                val p = portRef.get()

                val (root503, _, body503) = httpGet("http://127.0.0.1:$p/")
                assertEquals(503, root503)
                assertTrue(String(body503, StandardCharsets.UTF_8).contains("WebAssembly bundle is not installed"))

                val (redirStatus, redirHeaders, _) = httpGet("http://127.0.0.1:$p/wasm")
                assertEquals(302, redirStatus)
                assertEquals("/", redirHeaders["location"])

                // Bundled lexicon manifest endpoint always returns valid JSON manifest
                val (lexManStatus, lexManHeaders, lexManBody) = httpGet("http://127.0.0.1:$p/lexicons/manifest.json")
                assertEquals(200, lexManStatus)
                assertTrue(lexManHeaders["content-type"].orEmpty().contains("application/json"))
                val parsedMan = JSONObject(String(lexManBody, StandardCharsets.UTF_8))
                assertEquals(1, parsedMan.getInt("version"))

                // Unknown bundled lexicon returns 404
                val (unknownLexStatus, _, _) = httpGet("http://127.0.0.1:$p/lexicons/bundled/not-in-allowlist.lex")
                assertEquals(404, unknownLexStatus)

                // OPTIONS preflight returns 204; POST to static root returns 404
                val optConn = (URL("http://127.0.0.1:$p/").openConnection() as HttpURLConnection).apply {
                    requestMethod = "OPTIONS"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                }
                assertEquals(204, optConn.responseCode)
                optConn.disconnect()

                val postConn = (URL("http://127.0.0.1:$p/index.html").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 5_000
                    readTimeout = 5_000
                }
                postConn.outputStream.use { it.write("{}".toByteArray()) }
                assertEquals(404, postConn.responseCode)
                postConn.disconnect()

                // DNS-rebinding attack (forged Host header) MUST be rejected with 403 on WASM routes
                java.net.Socket("127.0.0.1", p).use { sock ->
                    sock.soTimeout = 5_000
                    val req = "GET / HTTP/1.1\r\nHost: evil.example.com\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(req.toByteArray(StandardCharsets.US_ASCII))
                    sock.getOutputStream().flush()
                    val respText = sock.getInputStream().bufferedReader(StandardCharsets.US_ASCII).readText()
                    assertTrue("Forged Host header must receive 403, got: $respText", respText.startsWith("HTTP/1.1 403"))
                }
            } finally {
                server.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun serveWasmWebAppSettingPersistsAndRoundTripsInBackup() {
        val dir = Files.createTempDirectory("cw-wasm-setting-test").toFile()
        val restoreDir = Files.createTempDirectory("cw-wasm-setting-restore").toFile()
        try {
            val repo = LocalStorageRepository(File(dir, "data"), File(dir, "secrets"))
            assertFalse(repo.loadNetworkSettings().serveWasmWebApp)

            repo.saveNetworkSettings(NetworkSettings(serveWasmWebApp = true))
            assertTrue(repo.loadNetworkSettings().serveWasmWebApp)

            val backup = repo.exportBackupJson()
            val restored = LocalStorageRepository(File(restoreDir, "data"), File(restoreDir, "secrets"))
            assertTrue(restored.importBackupJson(backup).isSuccess)
            assertTrue(restored.loadNetworkSettings().serveWasmWebApp)
        } finally {
            dir.deleteRecursively()
            restoreDir.deleteRecursively()
        }
    }

    @Test
    fun allSixteenBundledLexiconsMimeTypesAndCorruptedMetadataRecovery() {
        val tempRoot = Files.createTempDirectory("cw-wasm-lex-mime-test").toFile()
        try {
            // 1. MIME types for all allowed static extensions
            assertEquals("text/html; charset=utf-8", WasmBundleRepository.contentTypeForPath("index.html"))
            assertEquals("application/javascript; charset=utf-8", WasmBundleRepository.contentTypeForPath("app.js"))
            assertEquals("application/javascript; charset=utf-8", WasmBundleRepository.contentTypeForPath("mod.mjs"))
            assertEquals("text/css; charset=utf-8", WasmBundleRepository.contentTypeForPath("styles.css"))
            assertEquals("application/wasm", WasmBundleRepository.contentTypeForPath("core.wasm"))
            assertEquals("application/json; charset=utf-8", WasmBundleRepository.contentTypeForPath("manifest.json"))
            assertEquals("image/svg+xml", WasmBundleRepository.contentTypeForPath("logo.svg"))
            assertEquals("image/png", WasmBundleRepository.contentTypeForPath("icon.png"))
            assertEquals("image/x-icon", WasmBundleRepository.contentTypeForPath("favicon.ico"))
            assertEquals("application/octet-stream", WasmBundleRepository.contentTypeForPath("en-open.lex"))
            assertEquals("text/plain; charset=utf-8", WasmBundleRepository.contentTypeForPath("notes.txt"))

            // 2. Every bundled lexicon in core GameCatalog resolves via WasmBundleRepository
            val expectedLexFiles = com.competitivewords.core.engine.GameCatalog.bundledLexiconFiles.values
            assertEquals(16, expectedLexFiles.size)
            val bundleDir = File(tempRoot, "wasm_bundle")
            val repo = WasmBundleRepository(
                bundleRootDir = bundleDir,
                assetBytesLoader = { path -> "BYTES:$path".toByteArray(StandardCharsets.UTF_8) },
                enforceRemoteHostAllowlist = false
            )
            for (fileName in expectedLexFiles) {
                val asset = repo.resolveStaticAsset("lexicons/bundled/$fileName")
                assertNotNull("Bundled lexicon $fileName must resolve", asset)
                assertEquals("application/octet-stream", asset!!.contentType)
                assertEquals("BYTES:lexicons/$fileName", String(asset.body, StandardCharsets.UTF_8))
            }

            // 3. Leading slash / empty path resolution & corrupted installed_manifest.json recovery
            val currentDir = File(bundleDir, "current").apply { mkdirs() }
            val indexBytes = "<html>ROOT_OK</html>".toByteArray(StandardCharsets.UTF_8)
            File(currentDir, "index.html").writeBytes(indexBytes)
            assertArrayEquals(indexBytes, repo.resolveStaticAsset("")?.body)
            assertArrayEquals(indexBytes, repo.resolveStaticAsset("/")?.body)
            assertArrayEquals(indexBytes, repo.resolveStaticAsset("/index.html")?.body)

            // Malformed JSON metadata -> getStatus() returns isInstalled == false without throwing
            File(bundleDir, "installed_manifest.json").writeText("{not-valid-json", Charsets.UTF_8)
            assertFalse(repo.getStatus().isInstalled)

            // Traversal path inside installed_manifest.json -> rejected by getStatus()
            File(bundleDir, "installed_manifest.json").writeText(
                JSONObject().put("files", JSONArray().put(JSONObject().put("path", "../escape.html"))).toString(),
                Charsets.UTF_8
            )
            assertFalse(repo.getStatus().isInstalled)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun untrustedManifestBaseUrlOversizedManifestAndDisallowedPathsAreRejected() {
        val tempRoot = Files.createTempDirectory("cw-wasm-policy-test").toFile()
        try {
            val dummyHash = sha256Hex("ok".toByteArray(StandardCharsets.UTF_8))

            // 1. Trusted manifest URL returning untrusted baseUrl MUST fail when enforceRemoteHostAllowlist = true
            val untrustedBaseManifest = JSONObject().apply {
                put("version", 1)
                put("baseUrl", "https://evil.example.com/payload")
                put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "core.wasm").put("sha256", dummyHash).put("size", 2))
                })
            }.toString()

            val fakeClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(untrustedBaseManifest.toByteArray(StandardCharsets.UTF_8).toResponseBody())
                        .build()
                }
                .build()

            val strictRepo = WasmBundleRepository(
                bundleRootDir = File(tempRoot, "strict"),
                assetBytesLoader = { null },
                manifestUrl = WasmBundleRepository.DEFAULT_MANIFEST_URL,
                enforceRemoteHostAllowlist = true,
                customHttpClient = fakeClient
            )
            val untrustedRes = strictRepo.downloadOrUpdate()
            assertTrue("Untrusted baseUrl inside trusted manifest must be rejected", untrustedRes.isFailure)

            // 2. Oversized manifest (>256 KB) MUST be rejected before parsing
            val oversizedBytes = ByteArray(300 * 1024) { 'a'.code.toByte() }
            val oversizedClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(oversizedBytes.toResponseBody())
                        .build()
                }
                .build()
            val oversizedRepo = WasmBundleRepository(
                bundleRootDir = File(tempRoot, "oversized"),
                assetBytesLoader = { null },
                manifestUrl = WasmBundleRepository.DEFAULT_MANIFEST_URL,
                enforceRemoteHostAllowlist = true,
                customHttpClient = oversizedClient
            )
            assertTrue("Manifest > 256 KB must fail bounded read", oversizedRepo.downloadOrUpdate().isFailure)

            // 3. Disallowed asset paths (traversal, .dex, size=0, empty baseUrl) rejected
            val badCases = listOf(
                JSONObject().put("version", 1).put("baseUrl", "").put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "core.wasm").put("sha256", dummyHash).put("size", 2))
                }),
                JSONObject().put("version", 1).put("baseUrl", "https://senorsunday.github.io/competitive-words").put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 0))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "core.wasm").put("sha256", dummyHash).put("size", 2))
                }),
                JSONObject().put("version", 1).put("baseUrl", "https://senorsunday.github.io/competitive-words").put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "app.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "core.wasm").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "evil.dex").put("sha256", dummyHash).put("size", 2))
                }),
                JSONObject().put("version", 1).put("baseUrl", "https://senorsunday.github.io/competitive-words").put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "../escape.js").put("sha256", dummyHash).put("size", 2))
                    put(JSONObject().put("path", "core.wasm").put("sha256", dummyHash).put("size", 2))
                })
            )
            for ((idx, bad) in badCases.withIndex()) {
                val c = okhttp3.OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        okhttp3.Response.Builder()
                            .request(chain.request())
                            .protocol(okhttp3.Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(bad.toString().toByteArray(StandardCharsets.UTF_8).toResponseBody())
                            .build()
                    }
                    .build()
                val r = WasmBundleRepository(
                    bundleRootDir = File(tempRoot, "bad_$idx"),
                    assetBytesLoader = { null },
                    manifestUrl = WasmBundleRepository.DEFAULT_MANIFEST_URL,
                    enforceRemoteHostAllowlist = true,
                    customHttpClient = c
                )
                assertTrue("Bad manifest case #$idx must fail", r.downloadOrUpdate().isFailure)
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun httpsTlsWasmServingQueryStringsConcurrentLoadsAndCohostedApiCoexistence() {
        val tempRoot = Files.createTempDirectory("cw-wasm-tls-concurrent").toFile()
        try {
            val indexBytes = "<!doctype html><html>TLS_WASM_OK</html>".toByteArray(StandardCharsets.UTF_8)
            val jsBytes = "console.log('tls-app-js');".toByteArray(StandardCharsets.UTF_8)
            val wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00, 0x42)
            val lexBytes = "GZIP_LEX_TLS".toByteArray(StandardCharsets.UTF_8)

            val bundleDir = File(tempRoot, "wasm_bundle")
            val currentDir = File(bundleDir, "current").apply { mkdirs() }
            File(currentDir, "index.html").writeBytes(indexBytes)
            File(currentDir, "app.js").writeBytes(jsBytes)
            File(currentDir, "abc123.wasm").writeBytes(wasmBytes)

            val repo = WasmBundleRepository(
                bundleRootDir = bundleDir,
                assetBytesLoader = { path -> if (path == "lexicons/en-open.lex") lexBytes else null },
                enforceRemoteHostAllowlist = false
            )

            // Build self-signed TLS context via LocalWebHostTls (if crypto provider available in JVM)
            val tlsDir = File(tempRoot, "tls").apply { mkdirs() }
            val tls = runCatching { com.competitivewords.app.network.LocalWebHostTls.loadOrCreate(tlsDir) }.getOrNull()
            val trustAllSsl = if (tls != null) {
                val tm = object : javax.net.ssl.X509TrustManager {
                    override fun checkClientTrusted(c: Array<java.security.cert.X509Certificate>?, a: String?) {}
                    override fun checkServerTrusted(c: Array<java.security.cert.X509Certificate>?, a: String?) {}
                    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
                }
                javax.net.ssl.SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf<javax.net.ssl.TrustManager>(tm), java.security.SecureRandom())
                }
            } else null

            fun fetchUrl(url: String): Triple<Int, Map<String, String>, ByteArray> {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    if (this is javax.net.ssl.HttpsURLConnection && trustAllSsl != null) {
                        sslSocketFactory = trustAllSsl.socketFactory
                        hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
                    }
                }
                return try {
                    val status = conn.responseCode
                    val stream = if (status in 200..399) conn.inputStream else conn.errorStream
                    val body = stream?.use { it.readBytes() } ?: ByteArray(0)
                    val headers = LinkedHashMap<String, String>()
                    conn.headerFields.forEach { (k, v) ->
                        if (k != null && !v.isNullOrEmpty()) headers[k.lowercase()] = v.first()
                    }
                    Triple(status, headers, body)
                } finally {
                    conn.disconnect()
                }
            }

            // 1. Standalone WASM server over HTTPS (or HTTP fallback) with query strings & 8 parallel requests
            val standalone = LocalWebHostServer(
                indexHtmlProvider = { "LAN".toByteArray(StandardCharsets.UTF_8) },
                bridge = stubBridge(),
                tls = tls?.sslContext,
                staticAssetProvider = repo::resolveStaticAsset,
                serveStaticAtRoot = true
            )
            val workers = Executors.newFixedThreadPool(8)
            try {
                val startedLatch = CountDownLatch(1)
                val portRef = AtomicReference<Int>()
                standalone.start(
                    preferredPort = 0,
                    bindAddress = InetAddress.getByName("127.0.0.1"),
                    onStarted = { p, _ -> portRef.set(p); startedLatch.countDown() }
                )
                assertTrue(startedLatch.await(5, TimeUnit.SECONDS))
                val p = portRef.get()
                val scheme = standalone.scheme

                val targets = listOf(
                    "/?room=TEST99" to indexBytes,
                    "/app.js?v=42" to jsBytes,
                    "/abc123.wasm" to wasmBytes,
                    "/lexicons/bundled/en-open.lex" to lexBytes,
                    "/?room=OTHER1&relay=wss%3A%2F%2Fexample" to indexBytes,
                    "/app.js" to jsBytes,
                    "/abc123.wasm?cache=1" to wasmBytes,
                    "/lexicons/bundled/en-open.lex" to lexBytes
                )
                val futures = targets.map { (path, expected) ->
                    workers.submit<Pair<Int, ByteArray>> {
                        val (status, _, body) = fetchUrl("$scheme://127.0.0.1:$p$path")
                        status to body
                    } to expected
                }
                for ((fut, expected) in futures) {
                    val (status, body) = fut.get(10, TimeUnit.SECONDS)
                    assertEquals(200, status)
                    assertArrayEquals(expected, body)
                }
            } finally {
                workers.shutdownNow()
                standalone.close()
            }

            // 2. Match host mode: the API stays up, and none of the downloaded WASM files are served on its origin
            val cohosted = LocalWebHostServer(
                indexHtmlProvider = { "<html>LAN_MATCH</html>".toByteArray(StandardCharsets.UTF_8) },
                bridge = stubBridge(),
                tls = null,
                staticAssetProvider = repo::resolveStaticAsset,
                serveStaticAtRoot = false
            )
            try {
                val startedLatch = CountDownLatch(1)
                val portRef = AtomicReference<Int>()
                cohosted.start(
                    preferredPort = 0,
                    bindAddress = InetAddress.getByName("127.0.0.1"),
                    onStarted = { p, _ -> portRef.set(p); startedLatch.countDown() }
                )
                assertTrue(startedLatch.await(5, TimeUnit.SECONDS))
                val p = portRef.get()

                val (subQueryStatus, _, _) = httpGet("http://127.0.0.1:$p/wasm/?room=ABC123")
                assertEquals(404, subQueryStatus)

                val (subManStatus, _, _) = httpGet("http://127.0.0.1:$p/wasm/lexicons/manifest.json")
                assertEquals(404, subManStatus)

                val (subLexStatus, _, _) = httpGet("http://127.0.0.1:$p/wasm/lexicons/bundled/en-open.lex")
                assertEquals(404, subLexStatus)

                val (apiInfoStatus, _, apiInfoBody) = httpGet("http://127.0.0.1:$p/api/info")
                assertEquals(200, apiInfoStatus)
                val infoJson = JSONObject(String(apiInfoBody, StandardCharsets.UTF_8))
                assertTrue(infoJson.getBoolean("ok"))
                assertEquals("LOBBY", infoJson.getString("phase"))
            } finally {
                cohosted.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun concurrentDownloadAndDeleteAreSerializedByWriteLock() {
        val indexBytes = "<!doctype html><html><body>LOCK_OK</body></html>".toByteArray(StandardCharsets.UTF_8)
        val jsBytes = "console.log('lock-ok');".toByteArray(StandardCharsets.UTF_8)
        val wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00)
        val routes = mutableMapOf<String, Pair<String, ByteArray>>()
        val remoteServer = TinyStaticHttpServer(routes)
        remoteServer.start()
        val tempRoot = Files.createTempDirectory("cw-wasm-lock-test").toFile()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val baseUrl = "http://127.0.0.1:${remoteServer.port}"
            val manifestJson = JSONObject().apply {
                put("version", 1)
                put("generatedAtUtc", "2026-12-22T00:00:00Z")
                put("baseUrl", baseUrl)
                put("files", JSONArray().apply {
                    put(JSONObject().put("path", "index.html").put("sha256", sha256Hex(indexBytes)).put("size", indexBytes.size))
                    put(JSONObject().put("path", "competitive-words-wasm.js").put("sha256", sha256Hex(jsBytes)).put("size", jsBytes.size))
                    put(JSONObject().put("path", "abc123.wasm").put("sha256", sha256Hex(wasmBytes)).put("size", wasmBytes.size))
                })
            }.toString()
            routes["/wasm-manifest.json"] = "application/json" to manifestJson.toByteArray(StandardCharsets.UTF_8)
            routes["/index.html"] = "text/html" to indexBytes
            routes["/competitive-words-wasm.js"] = "application/javascript" to jsBytes
            routes["/abc123.wasm"] = "application/wasm" to wasmBytes

            val bundleRoot = File(tempRoot, "wasm_bundle")
            val repo = WasmBundleRepository(
                bundleRootDir = bundleRoot,
                assetBytesLoader = { null },
                manifestUrl = "$baseUrl/wasm-manifest.json",
                enforceRemoteHostAllowlist = false
            )

            val downloadInsideLock = CountDownLatch(1)
            val allowDownloadFinish = CountDownLatch(1)
            val deleteFinished = CountDownLatch(1)

            val downloadFuture = pool.submit(java.util.concurrent.Callable {
                repo.downloadOrUpdate { progress ->
                    if (progress.currentFile == "abc123.wasm") {
                        downloadInsideLock.countDown()
                        allowDownloadFinish.await(5, TimeUnit.SECONDS)
                    }
                }
            })

            assertTrue("Download should enter writeLock and report progress", downloadInsideLock.await(5, TimeUnit.SECONDS))

            val deleteFuture = pool.submit {
                repo.deleteBundle()
                deleteFinished.countDown()
            }

            // While downloadOrUpdate still holds writeLock, deleteBundle must remain blocked
            assertFalse(
                "deleteBundle must wait for downloadOrUpdate to release writeLock",
                deleteFinished.await(250, TimeUnit.MILLISECONDS)
            )

            allowDownloadFinish.countDown()

            val downloadResult = downloadFuture.get(5, TimeUnit.SECONDS)
            deleteFuture.get(5, TimeUnit.SECONDS)

            assertTrue("Download should finish cleanly before delete runs: ${downloadResult.exceptionOrNull()}", downloadResult.isSuccess)
            assertFalse("After serialized delete completes, bundle must not be installed", repo.getStatus().isInstalled)
            assertNull(repo.resolveStaticAsset("abc123.wasm"))
            val leftoverTemp = bundleRoot.listFiles().orEmpty().filter {
                it.name.startsWith("staging-") || it.name.endsWith(".tmp")
            }
            assertTrue("No staging or temp files should remain: $leftoverTemp", leftoverTemp.isEmpty())
        } finally {
            pool.shutdownNow()
            remoteServer.stop()
            tempRoot.deleteRecursively()
        }
    }
}


