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
            runCatching { ss.close() }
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
            } finally {
                standalone.close()
            }

            // 2. Co-hosted Match Web Host serves LAN client at "/" and full WASM build at "/wasm/"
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

                val (redirStatus, redirHeaders, _) = httpGet("http://127.0.0.1:$p/wasm")
                assertEquals(302, redirStatus)
                assertEquals("/wasm/", redirHeaders["location"])

                val (subIndexStatus, subIndexHeaders, subIndexBody) = httpGet("http://127.0.0.1:$p/wasm/")
                assertEquals(200, subIndexStatus)
                assertArrayEquals(indexBytes, subIndexBody)
                assertTrue(subIndexHeaders["content-security-policy"].orEmpty().contains("'wasm-unsafe-eval'"))

                val (subWasmStatus, subWasmHeaders, subWasmBody) = httpGet("http://127.0.0.1:$p/wasm/abc123.wasm")
                assertEquals(200, subWasmStatus)
                assertEquals("application/wasm", subWasmHeaders["content-type"])
                assertArrayEquals(wasmBytes, subWasmBody)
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
}
