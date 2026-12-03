package com.competitivewords.app.data

import android.content.Context
import android.net.Uri
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.WordOverrideList
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
        const val DEFAULT_MANIFEST_URL =
            "https://senorsunday.github.io/competitive-words/lexicons/manifest.json"

        private val BUNDLED_SPECS = listOf(
            BundledPackSpec(BUNDLED_EN_ID, "en", "English (ENABLE1 Open)", "lexicons/en-open.lex"),
            BundledPackSpec(BUNDLED_ES_ID, "es", "Español (Starter)", "lexicons/es-starter.lex"),
            BundledPackSpec(BUNDLED_FR_ID, "fr", "Français (Starter)", "lexicons/fr-starter.lex"),
            BundledPackSpec(BUNDLED_DE_ID, "de", "Deutsch (Starter)", "lexicons/de-starter.lex"),
            BundledPackSpec(BUNDLED_IT_ID, "it", "Italiano (Starter)", "lexicons/it-starter.lex"),
            BundledPackSpec(BUNDLED_PT_ID, "pt", "Português (Starter)", "lexicons/pt-starter.lex"),
            BundledPackSpec(BUNDLED_NL_ID, "nl", "Nederlands (Starter)", "lexicons/nl-starter.lex"),
            BundledPackSpec(BUNDLED_PL_ID, "pl", "Polski (Starter)", "lexicons/pl-starter.lex"),
            BundledPackSpec(BUNDLED_SV_ID, "sv", "Svenska (Starter)", "lexicons/sv-starter.lex"),
            BundledPackSpec(BUNDLED_RU_ID, "ru", "Русский (Starter)", "lexicons/ru-starter.lex"),
            BundledPackSpec(BUNDLED_EL_ID, "el", "Ελληνικά (Starter)", "lexicons/el-starter.lex"),
            BundledPackSpec(BUNDLED_UK_ID, "uk", "Українська (Starter)", "lexicons/uk-starter.lex"),
            BundledPackSpec(BUNDLED_ZH_PINYIN_ID, "zh-pinyin", "普通话 · 拼音 (Starter)", "lexicons/zh-pinyin-starter.lex"),
            BundledPackSpec(BUNDLED_ZH_HANZI_ID, "zh-hanzi", "普通话 · 汉字 (Starter)", "lexicons/zh-hanzi-starter.lex"),
            BundledPackSpec(BUNDLED_YUE_JYUTPING_ID, "yue-jyutping", "粵語 · 粵拼 (Starter)", "lexicons/yue-jyutping-starter.lex"),
            BundledPackSpec(BUNDLED_YUE_HANZI_ID, "yue-hanzi", "粵語 · 漢字 (Starter)", "lexicons/yue-hanzi-starter.lex")
        )
        private val BUNDLED_BY_ID = BUNDLED_SPECS.associateBy { it.id }
    }

    private val packDir = File(context.applicationContext.filesDir, "lexicon_packs").apply { mkdirs() }
    private val indexFile = File(packDir, "installed_index.json")
    private val httpClient = OkHttpClient()
    private val memoryCache = HashMap<String, SingleLexicon>()
    private val bundledRefCache = java.util.concurrent.ConcurrentHashMap<String, LexiconRef>()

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
        val bundled = BUNDLED_SPECS.mapNotNull { spec ->
            bundledRefCache[spec.id] ?: runCatching { loadBundledSpec(spec).ref }.getOrNull()
        }
        val saved = readInstalledIndex()
        return (bundled + saved).distinctBy { it.id }.associate { it.id to it.sha256 }
    }

    fun resolveRefWithChecksum(ref: LexiconRef): LexiconRef {
        if (ref.sha256.isNotBlank()) return ref
        bundledRefCache[ref.id]?.let { return it }
        return runCatching { loadLexicon(ref.id).ref }.getOrDefault(ref)
    }

    @Synchronized
    fun loadLexicon(id: String): SingleLexicon {
        BUNDLED_BY_ID[id]?.let { spec ->
            return runCatching { loadBundledSpec(spec) }.getOrElse { ensureBundledEnglishLoaded() }
        }
        memoryCache[id]?.let { return it }
        val ref = readInstalledIndex().firstOrNull { it.id == id }
            ?: return ensureBundledEnglishLoaded()
        val file = File(packDir, "$id.cwlx")
        if (!file.exists()) return ensureBundledEnglishLoaded()
        val loaded = file.inputStream().use {
            LexiconLoader.loadFromStream(ref.id, ref.languageCode, ref.displayName, it, ref.isUserImported)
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
        val id = "user-${languageCode.lowercase()}-${System.currentTimeMillis()}"
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) {
            "Unable to open selected word list file"
        }
        val parsed = input.use {
            LexiconLoader.loadFromStream(id, languageCode, displayName, it, isUserImported = true)
        }
        val outFile = File(packDir, "$id.cwlx")
        outFile.writeBytes(LexiconLoader.exportBinary(parsed))
        memoryCache[id] = parsed
        saveToInstalledIndex(parsed.ref)
        return parsed.ref
    }

    /**
     * Fetches the static open-license Lexicon Pack catalog from GitHub Pages / Releases.
     */
    fun fetchRemoteCatalog(manifestUrl: String = DEFAULT_MANIFEST_URL): List<DownloadablePackDescriptor> {
        val req = Request.Builder().url(manifestUrl).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Catalog request failed: HTTP ${resp.code}")
            val body = resp.body?.string() ?: error("Empty manifest")
            val arr = JSONObject(body).getJSONArray("packs")
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DownloadablePackDescriptor(
                    id = o.getString("id"),
                    languageCode = o.getString("languageCode"),
                    displayName = o.getString("displayName"),
                    downloadUrl = o.getString("url"),
                    sha256 = o.getString("sha256"),
                    wordCount = o.optInt("wordCount", 0)
                )
            }
        }
    }

    /**
     * Downloads and caches an open-license Lexicon Pack for offline use, verifying SHA-256 integrity.
     */
    fun downloadOpenPack(pack: DownloadablePackDescriptor): LexiconRef {
        val req = Request.Builder().url(pack.downloadUrl).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Download failed: HTTP ${resp.code}")
            val rawStream = resp.body?.byteStream() ?: error("Empty download body")
            val stream = if (pack.downloadUrl.endsWith(".gz")) GZIPInputStream(rawStream) else rawStream
            val loaded = stream.use {
                LexiconLoader.loadFromStream(pack.id, pack.languageCode, pack.displayName, it, isUserImported = false)
            }
            if (pack.sha256.isNotBlank() && loaded.ref.sha256 != pack.sha256) {
                error("Downloaded Lexicon Pack SHA-256 mismatch (expected ${pack.sha256}, got ${loaded.ref.sha256})")
            }
            File(packDir, "${pack.id}.cwlx").writeBytes(LexiconLoader.exportBinary(loaded))
            memoryCache[pack.id] = loaded
            saveToInstalledIndex(loaded.ref)
            return loaded.ref
        }
    }

    private fun readInstalledIndex(): List<LexiconRef> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                LexiconRef(
                    id = o.getString("id"),
                    languageCode = o.getString("lang"),
                    displayName = o.getString("name"),
                    sha256 = o.getString("sha"),
                    isUserImported = o.optBoolean("imp", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveToInstalledIndex(ref: LexiconRef) {
        val updated = readInstalledIndex().filterNot { it.id == ref.id } + ref
        val arr = JSONArray().apply {
            updated.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("lang", r.languageCode)
                    put("name", r.displayName); put("sha", r.sha256); put("imp", r.isUserImported)
                })
            }
        }
        indexFile.writeText(arr.toString(2))
    }
}
