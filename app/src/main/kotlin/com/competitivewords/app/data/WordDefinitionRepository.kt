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
        val sourceUrl: String? = null
    )

    private val cache = ConcurrentHashMap<String, WordDefinition?>()

    private val htmlTagRegex = Regex("<[^>]+>")
    private val whitespaceRegex = Regex("\\s+")

    /**
     * Immediate synchronous lookup from the bundled public-domain (CC0) glossary.
     */
    fun lookupOffline(word: String): WordDefinition? {
        val entry = WordGlossary.lookup(word) ?: return null
        return WordDefinition(
            word = entry.word,
            languageCode = "en",
            partOfSpeech = entry.partOfSpeech,
            definition = entry.definition,
            licenseAttribution = "Public Domain (CC0) Built-in Glossary"
        )
    }

    /**
     * Looks up a word definition using Wiktionary's Wikimedia REST API (CC BY-SA 4.0)
     * with automatic fallback to the bundled CC0 offline glossary.
     */
    suspend fun lookup(word: String, languageCode: String = "en"): WordDefinition? {
        val clean = word.trim()
        if (clean.isEmpty()) return null
        val wikiLang = mapToWiktionarySubdomain(languageCode)
        val cacheKey = "$wikiLang:${clean.lowercase()}"
        if (cache.containsKey(cacheKey)) {
            return cache[cacheKey] ?: lookupOffline(clean)
        }

        val remote = withContext(Dispatchers.IO) {
            fetchWiktionaryDefinition(clean, wikiLang)
        }
        if (remote != null) {
            cache[cacheKey] = remote
            return remote
        }
        val offline = lookupOffline(clean)
        if (offline != null) {
            cache[cacheKey] = offline
            return offline
        }
        return null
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
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "CompetitiveWordsAndroid/1.0 (CC BY-SA 4.0 Wiktionary Client)")
            }
            try {
                if (conn.responseCode !in 200..299) return null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseWiktionaryJson(word, wikiLang, body, "https://$wikiLang.wiktionary.org/wiki/$encoded")
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseWiktionaryJson(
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
                        licenseAttribution = "Wiktionary (CC BY-SA 4.0)",
                        sourceUrl = sourceUrl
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
