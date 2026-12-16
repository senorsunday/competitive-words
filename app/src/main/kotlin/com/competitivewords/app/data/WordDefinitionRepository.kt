package com.competitivewords.app.data

import com.competitivewords.core.lexicon.WordGlossary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves public-domain (CC0) offline and CC BY-SA 4.0 online (Wiktionary REST API)
 * definitions for tapped words across all 14 supported app languages.
 */
object WordDefinitionRepository {

    data class WordDefinition(
        val word: String,
        val languageCode: String,
        val partOfSpeech: String,
        val definition: String,
        val licenseAttribution: String,
        val sourceUrl: String? = null,
        val licenseUrl: String = CC0_LICENSE_URL,
        val isAdaptedPlainText: Boolean = false
    )

    const val WIKTIONARY_CC_BY_SA_URL = "https://creativecommons.org/licenses/by-sa/4.0/"
    const val CC0_LICENSE_URL = "https://creativecommons.org/publicdomain/zero/1.0/"
    const val WIKIMEDIA_USER_AGENT =
        "CompetitiveWordsAndroid/1.0 (https://github.com/senorsunday/competitive-words; CC BY-SA 4.0 Wiktionary Client)"

    private const val MAX_CACHE_ENTRIES = 256
    private const val MAX_RESPONSE_BYTES = 256 * 1024

    private val cache = ConcurrentHashMap<String, WordDefinition?>()

    private val htmlTagRegex = Regex("<[^>]+>")
    private val whitespaceRegex = Regex("\\s+")

    /**
     * Immediate synchronous lookup from the bundled public-domain (CC0 1.0) glossary.
     */
    fun lookupOffline(word: String, languageCode: String = "en"): WordDefinition? {
        // The bundled glossary is English; it would mislabel a same-spelled word in another language.
        if (mapToWiktionarySubdomain(languageCode) != "en") return null
        val entry = WordGlossary.lookup(word) ?: return null
        return WordDefinition(
            word = entry.word,
            languageCode = "en",
            partOfSpeech = entry.partOfSpeech,
            definition = entry.definition,
            licenseAttribution = "Built-in Glossary (Public Domain / CC0 1.0)",
            sourceUrl = null,
            licenseUrl = CC0_LICENSE_URL,
            isAdaptedPlainText = false
        )
    }

    /**
     * Looks up a word definition using Wiktionary's Wikimedia REST API (CC BY-SA 4.0)
     * with automatic fallback to the bundled CC0 offline glossary.
     */
    suspend fun lookup(word: String, languageCode: String = "en"): WordDefinition? {
        val clean = word.trim()
        if (clean.isEmpty() || clean.length > 64) return null
        val wikiLang = mapToWiktionarySubdomain(languageCode)
        val cacheKey = "$wikiLang:${clean.lowercase()}"
        if (cache.containsKey(cacheKey)) {
            return cache[cacheKey] ?: lookupOffline(clean, languageCode)
        }

        val remote = withContext(Dispatchers.IO) {
            fetchWiktionaryDefinition(clean, wikiLang)
        }
        if (remote != null) {
            putCacheEntry(cacheKey, remote)
            return remote
        }
        // Not cached: an offline fallback shouldn't stop a later Wiktionary retry once back online.
        return lookupOffline(clean, languageCode)
    }

    private fun putCacheEntry(key: String, value: WordDefinition) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.keys.firstOrNull()?.let { cache.remove(it) }
        }
        cache[key] = value
    }

    private fun mapToWiktionarySubdomain(languageCode: String): String {
        val base = languageCode.lowercase().substringBefore('-').substringBefore('_')
        return when (base) {
            "yue", "zh" -> "zh"
            "en", "es", "fr", "de", "it", "pt", "nl", "pl", "sv", "ru", "el", "uk" -> base
            else -> "en"
        }
    }

    private fun fetchWiktionaryDefinition(word: String, wikiLang: String): WordDefinition? {
        return try {
            val encoded = URLEncoder.encode(word.lowercase(), "UTF-8").replace("+", "%20")
            val endpoint = "https://$wikiLang.wiktionary.org/api/rest_v1/page/definition/$encoded"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3500
                readTimeout = 3500
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", WIKIMEDIA_USER_AGENT)
            }
            try {
                if (conn.responseCode !in 200..299) return null
                val body = conn.inputStream.use { inp ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_RESPONSE_BYTES) return null
                        out.write(buf, 0, n)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
                parseWiktionaryJson(word, wikiLang, body, "https://$wikiLang.wiktionary.org/wiki/$encoded")
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            null
        }
    }

    internal fun parseWiktionaryJson(
        word: String,
        wikiLang: String,
        jsonBody: String,
        sourceUrl: String
    ): WordDefinition? {
        val root = JSONObject(jsonBody)
        val sections = root.optJSONArray(wikiLang)
            ?: root.optJSONArray("en")
            ?: run {
                val firstKey = root.keys().asSequence().firstOrNull() ?: return null
                root.optJSONArray(firstKey)
            }
            ?: return null

        for (i in 0 until sections.length()) {
            val section = sections.optJSONObject(i) ?: continue
            val pos = section.optString("partOfSpeech", "").trim()
            val defs = section.optJSONArray("definitions") ?: continue
            for (j in 0 until defs.length()) {
                val defObj = defs.optJSONObject(j) ?: continue
                val rawDef = defObj.optString("definition", "")
                val cleaned = stripHtml(rawDef)
                if (cleaned.isNotBlank()) {
                    return WordDefinition(
                        word = word.uppercase(),
                        languageCode = wikiLang,
                        partOfSpeech = pos.ifBlank { "term" },
                        definition = cleaned,
                        licenseAttribution = "${wikiLang.uppercase()} Wiktionary contributors (CC BY-SA 4.0 · plain-text excerpt)",
                        sourceUrl = sourceUrl,
                        licenseUrl = WIKTIONARY_CC_BY_SA_URL,
                        isAdaptedPlainText = true
                    )
                }
            }
        }
        return null
    }

    private fun stripHtml(raw: String): String {
        val noTags = htmlTagRegex.replace(raw, " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
        return whitespaceRegex.replace(noTags, " ").trim()
    }
}
