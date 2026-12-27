package com.competitivewords.app.data

import android.content.Context
import com.competitivewords.app.network.StaticHttpAsset
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class WasmBundleFileEntry(
    val path: String,
    val sha256: String,
    val size: Long
)

data class WasmBundleStatus(
    val isInstalled: Boolean = false,
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
    val installedAtEpochMs: Long = 0L,
    val generatedAtUtc: String = ""
)

data class WasmDownloadProgress(
    val completedFiles: Int,
    val totalFiles: Int,
    val currentFile: String
)

/**
 * Downloads, SHA-256 verifies, caches offline, and serves the static Kotlin/Wasm web distribution
 * for the embedded [com.competitivewords.app.network.LocalWebHostServer].
 *
 * The Android app never executes downloaded JS or WebAssembly code; files are strictly stored as
 * static HTTP assets and served to browsers on the local Wi-Fi network when the user opts in.
 * Bundled lexicon requests (`/lexicons/bundled/<name>.lex`) are fulfilled directly from Android's
 * own packaged assets so the served WASM app runs completely offline across all 16 languages.
 */
class WasmBundleRepository internal constructor(
    private val bundleRootDir: File,
    private val assetBytesLoader: (String) -> ByteArray?,
    private val manifestUrl: String = DEFAULT_MANIFEST_URL,
    private val enforceRemoteHostAllowlist: Boolean = true,
    customHttpClient: OkHttpClient? = null
) {
    constructor(context: Context) : this(
        bundleRootDir = File(context.applicationContext.filesDir, "wasm_bundle"),
        assetBytesLoader = { assetPath ->
            runCatching {
                context.applicationContext.assets.open(assetPath).use { it.readBytes() }
            }.getOrNull()
        },
        manifestUrl = DEFAULT_MANIFEST_URL,
        enforceRemoteHostAllowlist = true,
        customHttpClient = null
    )

    companion object {
        const val DEFAULT_MANIFEST_URL =
            "https://senorsunday.github.io/competitive-words/wasm-manifest.json"

        private const val MAX_MANIFEST_BYTES = 256 * 1024L
        private const val MAX_SINGLE_FILE_BYTES = 16 * 1024 * 1024L
        private const val MAX_TOTAL_BUNDLE_BYTES = 32 * 1024 * 1024L
        private const val MAX_BUNDLE_FILES = 32

        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private val SAFE_RELATIVE_PATH_REGEX = Regex("^[A-Za-z0-9._/-]{1,128}$")

        private val ALLOWED_BUNDLE_HOSTS = setOf(
            "senorsunday.github.io",
            "github.com",
            "raw.githubusercontent.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        private val ALLOWED_STATIC_EXTENSIONS = setOf(
            ".html", ".js", ".mjs", ".css", ".wasm", ".json", ".svg", ".png", ".ico", ".txt", ".ttf"
        )

        private val BUNDLED_LEXICON_FILENAMES = setOf(
            "en-open.lex",
            "es-starter.lex",
            "fr-starter.lex",
            "de-starter.lex",
            "it-starter.lex",
            "pt-starter.lex",
            "nl-starter.lex",
            "pl-starter.lex",
            "sv-starter.lex",
            "ru-starter.lex",
            "el-starter.lex",
            "uk-starter.lex",
            "zh-pinyin-starter.lex",
            "zh-hanzi-starter.lex",
            "yue-jyutping-starter.lex",
            "yue-hanzi-starter.lex"
        )

        fun isAllowedRemoteBundleUrl(url: String): Boolean {
            val parsed = url.trim().toHttpUrlOrNull() ?: return false
            if (!parsed.isHttps) return false
            if (parsed.port != 443) return false
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
            return parsed.host.lowercase() in ALLOWED_BUNDLE_HOSTS
        }

        fun isValidRelativeAssetPath(rawPath: String): Boolean {
            val path = rawPath.trim()
            if (path.isEmpty() || path.startsWith("/") || path.endsWith("/")) return false
            if (path.contains("\\") || path.contains("..") || path.contains("//")) return false
            if (!SAFE_RELATIVE_PATH_REGEX.matches(path)) return false
            val segments = path.split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
            val dot = path.lastIndexOf('.')
            if (dot <= 0) return false
            val ext = path.substring(dot).lowercase()
            return ext in ALLOWED_STATIC_EXTENSIONS
        }

        fun contentTypeForPath(path: String): String {
            val lower = path.lowercase()
            return when {
                lower.endsWith(".html") -> "text/html; charset=utf-8"
                lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript; charset=utf-8"
                lower.endsWith(".css") -> "text/css; charset=utf-8"
                lower.endsWith(".wasm") -> "application/wasm"
                lower.endsWith(".json") -> "application/json; charset=utf-8"
                lower.endsWith(".svg") -> "image/svg+xml"
                lower.endsWith(".png") -> "image/png"
                lower.endsWith(".ico") -> "image/x-icon"
                lower.endsWith(".ttf") -> "font/ttf"
                lower.endsWith(".lex") || lower.endsWith(".gz") -> "application/octet-stream"
                else -> "text/plain; charset=utf-8"
            }
        }
    }

    private val currentDir = File(bundleRootDir, "current")
    private val stagingDir = File(bundleRootDir, "staging")
    private val backupDir = File(bundleRootDir, "previous")
    private val installedMetaFile = File(bundleRootDir, "installed_manifest.json")
    private val bundleLock = Any()
    private val writeLock = Any()

    private val httpClient: OkHttpClient = customHttpClient ?: OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            if (enforceRemoteHostAllowlist && !isAllowedRemoteBundleUrl(req.url.toString())) {
                throw IOException("Blocked untrusted WASM bundle host: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()

    fun getStatus(): WasmBundleStatus = synchronized(bundleLock) {
        if (!installedMetaFile.exists() || !currentDir.isDirectory) return WasmBundleStatus()
        val indexFile = File(currentDir, "index.html")
        if (!indexFile.isFile) return WasmBundleStatus()
        return runCatching {
            val meta = JSONObject(installedMetaFile.readText(Charsets.UTF_8))
            val files = meta.optJSONArray("files") ?: return WasmBundleStatus()
            var count = 0
            var total = 0L
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                val rel = f.optString("path", "")
                if (!isValidRelativeAssetPath(rel)) return WasmBundleStatus()
                val disk = resolveConfinedFile(currentDir, rel) ?: return WasmBundleStatus()
                if (!disk.isFile) return WasmBundleStatus()
                count++
                total += disk.length()
            }
            if (count == 0) return WasmBundleStatus()
            WasmBundleStatus(
                isInstalled = true,
                fileCount = count,
                totalBytes = total,
                installedAtEpochMs = meta.optLong("installedAtEpochMs", 0L),
                generatedAtUtc = meta.optString("generatedAtUtc", "")
            )
        }.getOrDefault(WasmBundleStatus())
    }

    /**
     * Downloads the latest WASM web distribution described by [manifestUrl], verifies the SHA-256
     * checksum of every file against the manifest, and atomically activates the bundle.
     */
    fun downloadOrUpdate(
        onProgress: (WasmDownloadProgress) -> Unit = {}
    ): Result<WasmBundleStatus> = synchronized(writeLock) {
        runCatching {
            if (enforceRemoteHostAllowlist) {
                require(isAllowedRemoteBundleUrl(manifestUrl)) {
                    "Untrusted WASM manifest URL"
                }
            }
            val manifestBody = fetchBoundedBytes(manifestUrl, MAX_MANIFEST_BYTES)
            val manifest = JSONObject(manifestBody.toString(Charsets.UTF_8))
            val version = manifest.optInt("version", 0)
            require(version == 1) { "Unsupported WASM manifest version: $version" }

            val rawBaseUrl = manifest.optString("baseUrl", "").trim().trimEnd('/')
            require(rawBaseUrl.isNotEmpty()) { "WASM manifest missing baseUrl" }
            if (enforceRemoteHostAllowlist) {
                require(isAllowedRemoteBundleUrl("$rawBaseUrl/index.html")) {
                    "WASM manifest baseUrl is not on an allowed host"
                }
            }

            val filesArr = manifest.optJSONArray("files")
                ?: throw IllegalArgumentException("WASM manifest missing files list")
            require(filesArr.length() in 1..MAX_BUNDLE_FILES) {
                "WASM manifest file count out of bounds: ${filesArr.length()}"
            }

            val entries = mutableListOf<WasmBundleFileEntry>()
            val seenPaths = HashSet<String>()
            var declaredTotal = 0L
            for (i in 0 until filesArr.length()) {
                val obj = filesArr.getJSONObject(i)
                val path = obj.optString("path", "").trim()
                val sha = obj.optString("sha256", "").trim().lowercase()
                val size = obj.optLong("size", -1L)
                require(isValidRelativeAssetPath(path)) { "Invalid WASM asset path: $path" }
                require(seenPaths.add(path)) { "Duplicate WASM asset path: $path" }
                require(SHA256_HEX_REGEX.matches(sha)) { "Invalid SHA-256 for $path" }
                require(size in 1L..MAX_SINGLE_FILE_BYTES) { "Invalid size for $path" }
                declaredTotal += size
                require(declaredTotal <= MAX_TOTAL_BUNDLE_BYTES) { "WASM bundle exceeds maximum allowed size" }
                entries.add(WasmBundleFileEntry(path = path, sha256 = sha, size = size))
            }
            require(entries.any { it.path == "index.html" }) { "WASM bundle missing index.html" }
            require(entries.any { it.path.endsWith(".wasm") }) { "WASM bundle missing .wasm binary" }
            require(entries.any { it.path.endsWith(".js") || it.path.endsWith(".mjs") }) {
                "WASM bundle missing JS loader"
            }

            val generatedAtUtc = manifest.optString("generatedAtUtc", "").trim().take(64)

            bundleRootDir.mkdirs()
            val runStagingDir = File(bundleRootDir, "staging-${System.nanoTime()}")
            runStagingDir.deleteRecursively()
            runStagingDir.mkdirs()
            val tmpMeta = File(bundleRootDir, "installed_manifest-${System.nanoTime()}.json.tmp")

            var actualTotal = 0L
            try {
                entries.forEachIndexed { idx, entry ->
                    onProgress(WasmDownloadProgress(idx, entries.size, entry.path))
                    val target = resolveConfinedFile(runStagingDir, entry.path)
                        ?: throw IllegalArgumentException("WASM asset path escapes staging directory: ${entry.path}")
                    target.parentFile?.mkdirs()

                    // Briefly copy any same-sized existing file under bundleLock, then verify its SHA-256 outside the lock.
                    val copiedCandidate = synchronized(bundleLock) {
                        val existing = resolveConfinedFile(currentDir, entry.path)
                        if (existing != null && existing.isFile && existing.length() == entry.size) {
                            existing.copyTo(target, overwrite = true)
                            true
                        } else {
                            false
                        }
                    }
                    if (copiedCandidate && sha256File(target) == entry.sha256) {
                        actualTotal += target.length()
                    } else {
                        if (copiedCandidate) target.delete()
                        val fileUrl = "$rawBaseUrl/${entry.path}"
                        if (enforceRemoteHostAllowlist) {
                            require(isAllowedRemoteBundleUrl(fileUrl)) {
                                "Untrusted WASM asset URL: $fileUrl"
                            }
                        }
                        val written = downloadAndVerifyFile(fileUrl, target, entry.sha256, MAX_SINGLE_FILE_BYTES)
                        actualTotal += written
                    }
                    require(actualTotal <= MAX_TOTAL_BUNDLE_BYTES) {
                        "Downloaded WASM bundle exceeds maximum size"
                    }
                }
                onProgress(WasmDownloadProgress(entries.size, entries.size, ""))

                // Verify the complete staged manifest exists intact before activating.
                var verifiedTotal = 0L
                for (entry in entries) {
                    val staged = resolveConfinedFile(runStagingDir, entry.path)
                        ?: throw IOException("Staged WASM asset path invalid: ${entry.path}")
                    if (!staged.isFile || staged.length() != entry.size || sha256File(staged) != entry.sha256) {
                        throw IOException("Staged WASM bundle incomplete or modified before activation: ${entry.path}")
                    }
                    verifiedTotal += staged.length()
                }
                actualTotal = verifiedTotal

                val installedAt = System.currentTimeMillis()
                val metaObj = JSONObject().apply {
                    put("version", version)
                    put("generatedAtUtc", generatedAtUtc)
                    put("installedAtEpochMs", installedAt)
                    put("totalBytes", actualTotal)
                    put("files", JSONArray().apply {
                        for (e in entries) {
                            put(JSONObject().apply {
                                put("path", e.path)
                                put("sha256", e.sha256)
                                put("size", e.size)
                            })
                        }
                    })
                }
                val metaJsonText = metaObj.toString(2)
                tmpMeta.writeText(metaJsonText, Charsets.UTF_8)

                synchronized(bundleLock) {
                    // Atomic directory + metadata swap: keep backupDir intact until metadata commits cleanly.
                    backupDir.deleteRecursively()
                    val hadCurrent = currentDir.exists()
                    if (hadCurrent && !currentDir.renameTo(backupDir)) {
                        throw IOException("Failed to stage existing WASM bundle backup")
                    }
                    if (!runStagingDir.renameTo(currentDir)) {
                        if (hadCurrent) backupDir.renameTo(currentDir)
                        throw IOException("Failed to activate downloaded WASM bundle")
                    }
                    try {
                        if (!tmpMeta.renameTo(installedMetaFile)) {
                            installedMetaFile.writeText(metaJsonText, Charsets.UTF_8)
                            tmpMeta.delete()
                        }
                    } catch (metaErr: Throwable) {
                        // Roll back activated directory so previous live bundle stays intact.
                        currentDir.renameTo(runStagingDir)
                        if (hadCurrent) backupDir.renameTo(currentDir)
                        throw metaErr
                    }
                    backupDir.deleteRecursively()
                }

                WasmBundleStatus(
                    isInstalled = true,
                    fileCount = entries.size,
                    totalBytes = actualTotal,
                    installedAtEpochMs = installedAt,
                    generatedAtUtc = generatedAtUtc
                )
            } catch (t: Throwable) {
                runStagingDir.deleteRecursively()
                tmpMeta.delete()
                throw t
            }
        }
    }

    fun deleteBundle(): Unit = synchronized(writeLock) {
        synchronized(bundleLock) {
            currentDir.deleteRecursively()
            stagingDir.deleteRecursively()
            backupDir.deleteRecursively()
            bundleRootDir.listFiles { f ->
                f.name.startsWith("staging-") || f.name.startsWith("installed_manifest-")
            }?.forEach { it.deleteRecursively() }
            installedMetaFile.delete()
        }
    }

    /**
     * Resolves a relative static HTTP path (e.g. `"index.html"`, `"app.js"`, `"<hash>.wasm"`,
     * or `"lexicons/bundled/en-open.lex"`) for [com.competitivewords.app.network.LocalWebHostServer].
     */
    fun resolveStaticAsset(rawRelativePath: String): StaticHttpAsset? {
        val clean = rawRelativePath.trim().removePrefix("/")
        val effective = if (clean.isEmpty()) "index.html" else clean

        // Serve Android's own bundled lexicons directly so the WASM build works 100% offline.
        if (effective == "lexicons/manifest.json") {
            return StaticHttpAsset(
                contentType = "application/json; charset=utf-8",
                body = """{"version":1,"packs":[]}""".toByteArray(Charsets.UTF_8)
            )
        }
        if (effective.startsWith("lexicons/bundled/")) {
            val fileName = effective.removePrefix("lexicons/bundled/")
            if (fileName == "WORD-LISTS.txt") {
                val notices = assetBytesLoader("licenses/$fileName") ?: return null
                return StaticHttpAsset(contentType = "text/plain; charset=utf-8", body = notices)
            }
            if (fileName in BUNDLED_LEXICON_FILENAMES) {
                val bytes = assetBytesLoader("lexicons/$fileName") ?: return null
                return StaticHttpAsset(
                    contentType = "application/octet-stream",
                    body = bytes
                )
            }
            return null
        }

        if (!isValidRelativeAssetPath(effective)) return null
        val file = synchronized(bundleLock) {
            val candidate = resolveConfinedFile(currentDir, effective) ?: return null
            if (!candidate.isFile || candidate.length() > MAX_SINGLE_FILE_BYTES) return null
            candidate
        }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return StaticHttpAsset(
            contentType = contentTypeForPath(effective),
            body = bytes
        )
    }

    private fun resolveConfinedFile(root: File, relativePath: String): File? {
        val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val target = runCatching { File(canonicalRoot, relativePath).canonicalFile }.getOrNull() ?: return null
        val prefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
        if (!target.path.startsWith(prefix)) return null
        return target
    }

    private fun fetchBoundedBytes(url: String, maxBytes: Long): ByteArray {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} fetching $url")
            }
            val body = resp.body ?: throw IOException("Empty response body from $url")
            return readStreamBounded(body.byteStream(), maxBytes)
        }
    }

    private fun downloadAndVerifyFile(
        url: String,
        target: File,
        expectedSha256: String,
        maxBytes: Long
    ): Long {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} downloading ${target.name}")
            }
            val body = resp.body ?: throw IOException("Empty response body for ${target.name}")
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            body.byteStream().use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) {
                            throw IOException("WASM file ${target.name} exceeds size limit")
                        }
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                target.delete()
                throw IOException("SHA-256 verification failed for ${target.name}")
            }
            return total
        }
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("Response exceeds maximum allowed size ($maxBytes bytes)")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
