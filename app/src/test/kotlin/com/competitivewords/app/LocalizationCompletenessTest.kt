package com.competitivewords.app

import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Verifies complete localization parity across all 14 UI languages backed by [LanguageRegistry]:
 * - Android string resources (`values/strings.xml`, `values-<lang>/strings.xml`, and `values-b+yue/strings.xml`)
 * - Placeholder parity (`%1$s`, `%2$d`, etc.) and non-empty translations
 * - Android 13+ per-app `res/xml/locales_config.xml`
 * - Local Wi-Fi Web Browser interface (`assets/web/index.html`)
 */
class LocalizationCompletenessTest {

    private fun resolveAppMainDir(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate app/src/main from ${File(".").absolutePath}")
    }

    private fun androidValuesFolderFor(code: String): String = when {
        code == "en" -> "values"
        code.length >= 3 -> "values-b+$code"
        else -> "values-$code"
    }

    private fun parseStringsXml(file: File): Map<String, String> {
        assertTrue("Missing localization file: ${file.path}", file.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val result = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            val name = el.getAttribute("name")
            assertTrue("Empty string name in ${file.path}", name.isNotBlank())
            assertFalse("Duplicate string key '$name' in ${file.path}", name in result)
            result[name] = el.textContent ?: ""
        }
        return result
    }

    @Test
    fun allSupportedLanguagesHaveCompleteValidAndroidStringResources() {
        val mainDir = resolveAppMainDir()
        val resDir = File(mainDir, "res")
        val supportedCodes = LanguageRegistry.UI_LANGUAGE_CODES
        assertEquals(14, supportedCodes.size)

        val masterFile = File(resDir, "values/strings.xml")
        val master = parseStringsXml(masterFile)
        assertTrue("Expected at least 350 localized UI strings, got ${master.size}", master.size >= 350)

        val placeholderRegex = Regex("%\\d+\\$[sd]")
        val unescapedApostropheRegex = Regex("(?<!\\\\)'")

        for (code in supportedCodes) {
            val folder = androidValuesFolderFor(code)
            val file = File(resDir, "$folder/strings.xml")
            val localized = parseStringsXml(file)

            val missing = master.keys - localized.keys
            val extra = localized.keys - master.keys
            assertTrue("[$code] Missing keys: $missing", missing.isEmpty())
            assertTrue("[$code] Extra keys: $extra", extra.isEmpty())

            for ((key, enValue) in master) {
                val locValue = localized.getValue(key)
                assertTrue("[$code] Blank translation for '$key'", locValue.isNotBlank())
                assertFalse(
                    "[$code] Unescaped apostrophe in '$key': $locValue",
                    unescapedApostropheRegex.containsMatchIn(locValue)
                )

                val enPlaceholders = placeholderRegex.findAll(enValue).map { it.value }.sorted().toList()
                val locPlaceholders = placeholderRegex.findAll(locValue).map { it.value }.sorted().toList()
                assertEquals(
                    "[$code] Format placeholder mismatch on '$key'",
                    enPlaceholders,
                    locPlaceholders
                )
            }
        }
    }

    @Test
    fun androidLocalesConfigDeclaresAllSupportedLanguages() {
        val mainDir = resolveAppMainDir()
        val configFile = File(mainDir, "res/xml/locales_config.xml")
        assertTrue("Expected locales_config.xml at ${configFile.path}", configFile.exists())
        val text = configFile.readText(Charsets.UTF_8)
        for (code in LanguageRegistry.UI_LANGUAGE_CODES) {
            assertTrue(
                "locales_config.xml must declare locale '$code'",
                text.contains("""android:name="$code"""")
            )
        }
        val manifest = File(mainDir, "AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            "AndroidManifest.xml must reference @xml/locales_config",
            manifest.contains("""android:localeConfig="@xml/locales_config"""")
        )
    }

    @Test
    fun webBrowserClientIncludesAllSupportedLanguagesAndBrowserDefaultDetection() {
        val mainDir = resolveAppMainDir()
        val html = File(mainDir, "assets/web/index.html").readText(Charsets.UTF_8)
        assertTrue("Web client should inspect navigator.languages for system default", html.contains("navigator.languages"))
        assertTrue("Web client should fall back to hostLanguage", html.contains("hostLanguage"))
        for (code in LanguageRegistry.UI_LANGUAGE_CODES) {
            assertTrue(
                "Web client I18N dictionary missing language block for '$code'",
                Regex("""\b$code:\s*\{""").containsMatchIn(html)
            )
        }
    }
}
