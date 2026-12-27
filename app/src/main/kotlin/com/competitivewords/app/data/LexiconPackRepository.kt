package com.competitivewords.app.data

import android.content.Context
import android.net.Uri
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.WordOverrideList
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class DownloadablePackDescriptor(
    val id: String,
    val languageCode: String,
    val displayName: String,
    val downloadUrl: String,
    val sha256: String,
    val wordCount: Int
)

/**
 * Manages bundled open-license English Lexicon, on-demand downloadable open-license
 * major-language Lexicon Packs (hosted statically via GitHub Releases/Pages and cached offline),
 * and local-only SAF import of user-owned official word lists (.txt / .dawg) (ADR-0004).
 */
class LexiconPackRepository(private val context: Context) {

    private data class BundledPackSpec(
        val id: String,
        val languageCode: String,
        val displayName: String,
        val assetPath: String
    )

    companion object {
        const val BUNDLED_EN_ID = "en-open-bundled"
        const val BUNDLED_ES_ID = "es-starter-bundled"
        const val BUNDLED_FR_ID = "fr-starter-bundled"
        const val BUNDLED_DE_ID = "de-starter-bundled"
        const val BUNDLED_IT_ID = "it-starter-bundled"
        const val BUNDLED_PT_ID = "pt-starter-bundled"
        const val BUNDLED_NL_ID = "nl-starter-bundled"
        const val BUNDLED_PL_ID = "pl-starter-bundled"
        const val BUNDLED_SV_ID = "sv-starter-bundled"
        const val BUNDLED_RU_ID = "ru-starter-bundled"
        const val BUNDLED_EL_ID = "el-starter-bundled"
        const val BUNDLED_UK_ID = "uk-starter-bundled"
        const val BUNDLED_ZH_PINYIN_ID = "zh-pinyin-starter-bundled"
        const val BUNDLED_ZH_HANZI_ID = "zh-hanzi-starter-bundled"
        const val BUNDLED_YUE_JYUTPING_ID = "yue-jyutping-starter-bundled"
        const val BUNDLED_YUE_HANZI_ID = "yue-hanzi-starter-bundled"
        /** Every pack shipped inside the app uses an ID ending in "-bundled". */
        fun isBundledId(id: String): Boolean = id.endsWith("-bundled")

        const val DEFAULT_MANIFEST_URL =
            "https://senorsunday.github.io/competitive-words/lexicons/manifest.json"

        private const val MAX_MANIFEST_BYTES = 512 * 1024L
        private const val MAX_LEXICON_STREAM_BYTES = 16 * 1024 * 1024L
        private const val MAX_INSTALLED_INDEX_ENTRIES = 256
        /** SHA-256 of each bundled list, written by scripts/build-world-lexicons.py. */
        private const val BUNDLED_CHECKSUMS_ASSET = "lexicons/checksums.json"
        /** Full lists take tens of megabytes each once loaded, so only the most recently used ones stay in memory. */
        internal const val MAX_LEXICONS_IN_MEMORY = 4
        private val PACK_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private val ALLOWED_PACK_HOSTS = setOf(
            "senorsunday.github.io",
            "github.com",
            "raw.githubusercontent.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        fun isValidPackId(packId: String): Boolean =
            PACK_ID_REGEX.matches(packId) && !packId.contains("..")

        fun isValidSha256Hex(sha256: String): Boolean =
            SHA256_HEX_REGEX.matches(sha256.trim())

        fun isAllowedRemotePackUrl(url: String): Boolean {
            val parsed = url.trim().toHttpUrlOrNull() ?: return false
            if (!parsed.isHttps) return false
            if (parsed.port != 443) return false
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
            val host = parsed.host.lowercase()
            return host in ALLOWED_PACK_HOSTS
        }

        private val BUNDLED_SPECS = listOf(
            BundledPackSpec(BUNDLED_EN_ID, "en", "English (ENABLE1 Open)", "lexicons/en-open.lex"),
            BundledPackSpec(BUNDLED_ES_ID, "es", "Español (Open)", "lexicons/es-starter.lex"),
            BundledPackSpec(BUNDLED_FR_ID, "fr", "Français (Open)", "lexicons/fr-starter.lex"),
            BundledPackSpec(BUNDLED_DE_ID, "de", "Deutsch (Open)", "lexicons/de-starter.lex"),
            BundledPackSpec(BUNDLED_IT_ID, "it", "Italiano (Open)", "lexicons/it-starter.lex"),
            BundledPackSpec(BUNDLED_PT_ID, "pt", "Português (Open)", "lexicons/pt-starter.lex"),
            BundledPackSpec(BUNDLED_NL_ID, "nl", "Nederlands (Open)", "lexicons/nl-starter.lex"),
            BundledPackSpec(BUNDLED_PL_ID, "pl", "Polski (Open)", "lexicons/pl-starter.lex"),
            BundledPackSpec(BUNDLED_SV_ID, "sv", "Svenska (Open)", "lexicons/sv-starter.lex"),
            BundledPackSpec(BUNDLED_RU_ID, "ru", "Русский (Open)", "lexicons/ru-starter.lex"),
            BundledPackSpec(BUNDLED_EL_ID, "el", "Ελληνικά (Open)", "lexicons/el-starter.lex"),
            BundledPackSpec(BUNDLED_UK_ID, "uk", "Українська (Open)", "lexicons/uk-starter.lex"),
            BundledPackSpec(BUNDLED_ZH_PINYIN_ID, "zh-pinyin", "普通话 · 拼音 (Open)", "lexicons/zh-pinyin-starter.lex"),
            BundledPackSpec(BUNDLED_ZH_HANZI_ID, "zh-hanzi", "普通话 · 汉字 (Open)", "lexicons/zh-hanzi-starter.lex"),
            BundledPackSpec(BUNDLED_YUE_JYUTPING_ID, "yue-jyutping", "粵語 · 粵拼 (Open)", "lexicons/yue-jyutping-starter.lex"),
            BundledPackSpec(BUNDLED_YUE_HANZI_ID, "yue-hanzi", "粵語 · 漢字 (Open)", "lexicons/yue-hanzi-starter.lex")
        )
        private val BUNDLED_BY_ID = BUNDLED_SPECS.associateBy { it.id }
    }

    private val packDir = File(context.applicationContext.filesDir, "lexicon_packs").apply { mkdirs() }
    private val indexFile = File(packDir, "installed_index.json")
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            if (!isAllowedRemotePackUrl(req.url.toString())) {
                throw IOException("Blocked untrusted lexicon host: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()
    private val memoryCache: MutableMap<String, SingleLexicon> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, SingleLexicon>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SingleLexicon>?): Boolean =
                size > MAX_LEXICONS_IN_MEMORY
        }
    )
    private val indexLock = Any()
    private val bundledRefCache = java.util.concurrent.ConcurrentHashMap<String, LexiconRef>()

    /** Checksums of the bundled lists by asset path, so nothing has to load a whole list just to name it. */
    private val bundledChecksums: Map<String, String> by lazy {
        runCatching {
            val table = JSONObject(context.assets.open(BUNDLED_CHECKSUMS_ASSET).bufferedReader().use { it.readText() })
            table.keys().asSequence()
                .associate { name -> "lexicons/$name" to table.getJSONObject(name).getString("sha256") }
                .filterValues { isValidSha256Hex(it) }
        }.getOrDefault(emptyMap())
    }

    private fun bundledRef(spec: BundledPackSpec): LexiconRef? {
        bundledRefCache[spec.id]?.let { return it }
        val sha = bundledChecksums[spec.assetPath]
            ?: return runCatching { loadBundledSpec(spec).ref }.getOrNull()
        return LexiconRef(spec.id, spec.languageCode, spec.displayName, sha, isUserImported = false)
            .also { bundledRefCache[spec.id] = it }
    }

    private fun safePackFile(packId: String): File {
        require(isValidPackId(packId)) { "Invalid lexicon pack ID" }
        val canonicalRoot = packDir.canonicalFile
        val target = File(canonicalRoot, "$packId.cwlx").canonicalFile
        require(target.path.startsWith(canonicalRoot.path + File.separator)) {
            "Lexicon pack path escapes storage directory"
        }
        return target
    }

    private fun readBoundedString(stream: InputStream, maxBytes: Long): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("Remote lexicon manifest exceeds size limit")
            }
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private class BoundedInputStream(
        input: InputStream,
        private val maxBytes: Long
    ) : FilterInputStream(input) {
        private var bytesRead = 0L

        override fun read(): Int {
            val b = super.read()
            if (b != -1) {
                bytesRead++
                if (bytesRead > maxBytes) {
                    throw IOException("Lexicon stream exceeded maximum allowed size")
                }
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                bytesRead += n
                if (bytesRead > maxBytes) {
                    throw IOException("Lexicon stream exceeded maximum allowed size")
                }
            }
            return n
        }
    }

    @Synchronized
    private fun loadBundledSpec(spec: BundledPackSpec): SingleLexicon {
        memoryCache[spec.id]?.let { return it }
        val loaded = context.assets.open(spec.assetPath).use { raw ->
            GZIPInputStream(raw).use { gz ->
                LexiconLoader.loadFromStream(
                    id = spec.id,
                    languageCode = spec.languageCode,
                    displayName = spec.displayName,
                    input = gz,
                    isUserImported = false
                )
            }
        }
        memoryCache[spec.id] = loaded
        bundledRefCache[spec.id] = loaded.ref
        return loaded
    }

    @Synchronized
    fun ensureBundledEnglishLoaded(): SingleLexicon = loadBundledSpec(BUNDLED_BY_ID.getValue(BUNDLED_EN_ID))

    /**
     * Lists all bundled and user-installed lexicon descriptors without eagerly decompressing
     * all 16 bundled dictionaries on the calling thread. Full word lists and canonical checksums
     * are loaded lazily on demand.
     */
    fun listInstalledPacks(): List<LexiconRef> {
        val bundled = BUNDLED_SPECS.map { spec ->
            bundledRefCache[spec.id]
                ?: memoryCache[spec.id]?.ref
                ?: LexiconRef(
                    id = spec.id,
                    languageCode = spec.languageCode,
                    displayName = spec.displayName,
                    sha256 = "",
                    isUserImported = false
                )
        }
        val saved = readInstalledIndex()
        return (bundled + saved).distinctBy { it.id }
    }

    fun installedChecksums(): Map<String, String> {
        val bundled = BUNDLED_SPECS.mapNotNull { bundledRef(it) }
        val saved = readInstalledIndex()
        return (bundled + saved).distinctBy { it.id }.associate { it.id to it.sha256 }
    }

    /**
     * [ref] with the checksum of the list this device would use. A bundled list always reports the checksum of
     * this app version, because rules saved before an update can still carry the checksum of the older list.
     */
    fun resolveRefWithChecksum(ref: LexiconRef): LexiconRef {
        BUNDLED_BY_ID[ref.id]?.let { spec -> return bundledRef(spec) ?: ref }
        if (ref.sha256.isNotBlank()) return ref
        return runCatching { loadLexicon(ref.id).ref }.getOrDefault(ref)
    }

    /**
     * True when [id] names a bundled list or an installed pack whose file is present, i.e. when
     * [loadLexicon] would return that list rather than its bundled-English fallback.
     */
    /** ID of an installed pack with this content checksum, if any (imports get device-local IDs). */
    /**
     * An installed pack with the same content and language. The checksum covers only the word text,
     * so the same words imported as another language (with different tiles and digraphs) don't match.
     */
    fun installedIdForChecksum(sha256: String, languageCode: String): String? {
        if (sha256.isBlank()) return null
        return readInstalledIndex().firstOrNull {
            it.sha256.equals(sha256, ignoreCase = true) &&
                it.languageCode.equals(languageCode, ignoreCase = true) &&
                isLexiconAvailable(it.id)
        }?.id
    }

    /**
     * True when the pack installed as [id] has the content [sha256] names, in [languageCode]. Bundled
     * packs ship with the app and always match; a blank checksum on either side can't be compared.
     */
    fun installedPackMatches(id: String, sha256: String, languageCode: String): Boolean {
        if (BUNDLED_BY_ID.containsKey(id)) return true
        if (sha256.isBlank()) return true
        val ref = readInstalledIndex().firstOrNull { it.id == id } ?: return false
        if (!ref.languageCode.equals(languageCode, ignoreCase = true)) return false
        return ref.sha256.isBlank() || ref.sha256.equals(sha256, ignoreCase = true)
    }

    fun isLexiconAvailable(id: String): Boolean {
        if (BUNDLED_BY_ID.containsKey(id)) return true
        if (!isValidPackId(id)) return false
        if (memoryCache.containsKey(id)) return true
        if (readInstalledIndex().none { it.id == id }) return false
        // The same checks loadLexicon applies before reading: a pack it would refuse (and replace with
        // bundled English) is not available.
        return runCatching {
            val file = safePackFile(id)
            file.isFile && file.length() in 1..MAX_LEXICON_STREAM_BYTES
        }.getOrDefault(false)
    }

    @Synchronized
    fun loadLexicon(id: String): SingleLexicon {
        BUNDLED_BY_ID[id]?.let { spec ->
            return runCatching { loadBundledSpec(spec) }.getOrElse { ensureBundledEnglishLoaded() }
        }
        if (!isValidPackId(id)) return ensureBundledEnglishLoaded()
        memoryCache[id]?.let { return it }
        val ref = readInstalledIndex().firstOrNull { it.id == id }
            ?: return ensureBundledEnglishLoaded()
        val file = runCatching { safePackFile(id) }.getOrNull() ?: return ensureBundledEnglishLoaded()
        if (!file.exists() || file.length() > MAX_LEXICON_STREAM_BYTES) return ensureBundledEnglishLoaded()
        val loaded = file.inputStream().use { raw ->
            BoundedInputStream(raw, MAX_LEXICON_STREAM_BYTES).use { bounded ->
                LexiconLoader.loadFromStream(ref.id, ref.languageCode, ref.displayName, bounded, ref.isUserImported)
            }
        }
        memoryCache[id] = loaded
        return loaded
    }

    fun buildCompositeLexicon(
        lexiconIds: List<String>,
        splitDigraphs: Boolean,
        overrides: WordOverrideList
    ): CompositeLexicon {
        val ids = lexiconIds.ifEmpty { listOf(BUNDLED_EN_ID) }
        val loaded = ids.map { loadLexicon(it) }
        return CompositeLexicon(loaded, splitDigraphs = splitDigraphs, initialOverrides = overrides)
    }

    /**
     * Imports a user-owned local official word list (.txt or .dawg/.cwlx) via Android SAF Uri.
     * Stored strictly locally — never redistributed to peers; matched only by SHA-256 checksum.
     */
    fun importLocalWordList(
        uri: Uri,
        languageCode: String,
        displayName: String
    ): LexiconRef {
        val safeLang = languageCode.lowercase().replace(Regex("[^a-z0-9-]"), "").take(16).ifBlank { "custom" }
        val id = "user-$safeLang-${System.currentTimeMillis()}"
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) {
            "Unable to open selected word list file"
        }
        val parsed = input.use { raw ->
            BoundedInputStream(raw, MAX_LEXICON_STREAM_BYTES).use { bounded ->
                LexiconLoader.loadFromStream(id, safeLang, displayName.take(64), bounded, isUserImported = true)
            }
        }
        commitPack(id, parsed)
        return parsed.ref
    }

    /**
     * Fetches the static open-license Lexicon Pack catalog from GitHub Pages / Releases.
     */
    fun fetchRemoteCatalog(manifestUrl: String = DEFAULT_MANIFEST_URL): List<DownloadablePackDescriptor> {
        require(isAllowedRemotePackUrl(manifestUrl)) {
            "Catalog URL must use HTTPS on an approved lexicon host"
        }
        val req = Request.Builder().url(manifestUrl).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Catalog request failed: HTTP ${resp.code}")
            if (!isAllowedRemotePackUrl(resp.request.url.toString())) {
                error("Catalog redirect escaped trusted host allowlist")
            }
            val rawStream = resp.body?.byteStream() ?: error("Empty manifest")
            val body = rawStream.use { readBoundedString(it, MAX_MANIFEST_BYTES) }
            val arr = JSONObject(body).getJSONArray("packs")
            val cap = arr.length().coerceAtMost(128)
            return (0 until cap).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val id = o.optString("id", "").trim()
                val downloadUrl = o.optString("url", "").trim()
                val sha = o.optString("sha256", "").trim().lowercase()
                if (!isValidPackId(id) || !isAllowedRemotePackUrl(downloadUrl) || !isValidSha256Hex(sha)) {
                    return@mapNotNull null
                }
                DownloadablePackDescriptor(
                    id = id,
                    languageCode = o.optString("languageCode", "en").lowercase()
                        .replace(Regex("[^a-z0-9-]"), "").take(16).ifBlank { "en" },
                    displayName = o.optString("displayName", id).take(64),
                    downloadUrl = downloadUrl,
                    sha256 = sha,
                    wordCount = o.optInt("wordCount", 0).coerceAtLeast(0)
                )
            }
        }
    }

    /**
     * Downloads and caches an open-license Lexicon Pack for offline use, verifying SHA-256 integrity.
     */
    fun downloadOpenPack(pack: DownloadablePackDescriptor): LexiconRef {
        require(isValidPackId(pack.id)) { "Invalid lexicon pack ID" }
        require(isAllowedRemotePackUrl(pack.downloadUrl)) {
            "Lexicon download URL must use HTTPS on an approved host"
        }
        val expectedSha = pack.sha256.trim().lowercase()
        require(isValidSha256Hex(expectedSha)) {
            "Lexicon pack is missing a valid SHA-256 checksum"
        }
        safePackFile(pack.id)
        val req = Request.Builder().url(pack.downloadUrl).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Download failed: HTTP ${resp.code}")
            if (!isAllowedRemotePackUrl(resp.request.url.toString())) {
                error("Download redirect escaped trusted host allowlist")
            }
            val rawStream = resp.body?.byteStream() ?: error("Empty download body")
            val boundedRaw = BoundedInputStream(rawStream, MAX_LEXICON_STREAM_BYTES)
            val stream = if (pack.downloadUrl.endsWith(".gz", ignoreCase = true)) {
                BoundedInputStream(GZIPInputStream(boundedRaw), MAX_LEXICON_STREAM_BYTES)
            } else {
                boundedRaw
            }
            val loaded = stream.use {
                LexiconLoader.loadFromStream(
                    pack.id,
                    pack.languageCode,
                    pack.displayName.take(64),
                    it,
                    isUserImported = false
                )
            }
            if (!loaded.ref.sha256.equals(expectedSha, ignoreCase = true)) {
                error("Downloaded Lexicon Pack SHA-256 mismatch (expected $expectedSha, got ${loaded.ref.sha256})")
            }
            commitPack(pack.id, loaded)
            return loaded.ref
        }
    }

    private fun readInstalledIndex(): List<LexiconRef> {
        if (!indexFile.exists() || indexFile.length() > MAX_MANIFEST_BYTES) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            (0 until arr.length().coerceAtMost(MAX_INSTALLED_INDEX_ENTRIES)).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (!isValidPackId(id)) return@mapNotNull null
                LexiconRef(
                    id = id,
                    languageCode = o.getString("lang"),
                    displayName = o.getString("name"),
                    sha256 = o.getString("sha"),
                    isUserImported = o.optBoolean("imp", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Stores a parsed pack and records it in the installed index. The binary must fit the size that
     * [loadLexicon] will read back, and the index must have room, before anything is reported as installed.
     */
    private fun commitPack(id: String, lexicon: SingleLexicon) {
        val bytes = LexiconLoader.exportBinary(lexicon)
        require(bytes.size <= MAX_LEXICON_STREAM_BYTES) {
            "This word list is too large to store (${bytes.size / (1024 * 1024)} MiB after conversion)"
        }
        synchronized(indexLock) {
            val current = readInstalledIndex()
            require(current.any { it.id == id } || current.size < MAX_INSTALLED_INDEX_ENTRIES) {
                "This device already has the most word lists it can hold ($MAX_INSTALLED_INDEX_ENTRIES), so no more can be added"
            }
            writeAtomically(safePackFile(id), bytes)
            memoryCache[id] = lexicon
            saveToInstalledIndexLocked(current, lexicon.ref)
        }
    }

    private fun writeAtomically(target: java.io.File, bytes: ByteArray) {
        val tmp = java.io.File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        try {
            java.nio.file.Files.move(
                tmp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    /** Must hold [indexLock]: read, update and replace happen as one step so concurrent installs don't drop entries. */
    private fun saveToInstalledIndexLocked(current: List<LexiconRef>, ref: LexiconRef) {
        val updated = current.filterNot { it.id == ref.id } + ref
        val arr = JSONArray().apply {
            updated.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("lang", r.languageCode)
                    put("name", r.displayName); put("sha", r.sha256); put("imp", r.isUserImported)
                })
            }
        }
        writeAtomically(indexFile, arr.toString(2).toByteArray(Charsets.UTF_8))
    }
}
