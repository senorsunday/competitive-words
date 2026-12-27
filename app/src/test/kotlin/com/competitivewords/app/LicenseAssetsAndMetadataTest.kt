package com.competitivewords.app

import com.competitivewords.app.data.WordDefinitionRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM verification of bundled license assets, Wikimedia User-Agent compliance,
 * and CC BY-SA 4.0 / CC0 1.0 attribution metadata (decoupled from Robolectric for speed).
 */
class LicenseAssetsAndMetadataTest {

    private fun readBundledLicense(fileName: String): String {
        val file = requireNotNull(AppTestFixtures.resolveAssetFile("licenses/$fileName")) {
            "Missing bundled license asset: licenses/$fileName"
        }
        return file.readText()
    }

    @Test
    fun bundledApkLicenseAssetsContainAllMandatoryNotices() {
        val ofl = readBundledLicense("OFL-1.1.txt")
        assertTrue("OFL-1.1.txt must include SIL Open Font License 1.1", ofl.contains("SIL OPEN FONT LICENSE Version 1.1"))
        assertTrue("OFL-1.1.txt must include Fraunces copyright", ofl.contains("The Fraunces Project Authors"))
        assertTrue("OFL-1.1.txt must include Plus Jakarta Sans copyright", ofl.contains("The Plus Jakarta Sans Project Authors"))

        val scowl = readBundledLicense("SCOWL-COPYRIGHT.txt")
        assertTrue("SCOWL-COPYRIGHT.txt must include Kevin Atkinson notice", scowl.contains("Kevin Atkinson"))
        assertTrue(
            "SCOWL-COPYRIGHT.txt must include verbatim UKACD copyright notice",
            scowl.contains("J Ross Beresford 1993-1999")
        )
        assertTrue("SCOWL-COPYRIGHT.txt must include ENABLE1 Public Domain notice", scowl.contains("ENABLE1"))
        assertTrue("SCOWL-COPYRIGHT.txt must reference CC BY-SA 4.0", scowl.contains("CC BY-SA 4.0"))

        val apache = readBundledLicense("APACHE-2.0.txt")
        assertTrue("APACHE-2.0.txt must contain official Apache 2.0 header", apache.contains("Apache License"))
        assertTrue("APACHE-2.0.txt must contain Version 2.0", apache.contains("Version 2.0"))
        assertTrue("APACHE-2.0.txt must be full license text (>10KB)", apache.length > 10_000)

        val wordLists = readBundledLicense("WORD-LISTS.txt")
        for (notice in listOf(
            "The Android Open Source Project", "Google Books Ngram", "Simon Brouwer", "Alexander I. Lebedev",
            "Marcin Miłkowski", "Sun Junyi", "CanCLID", "UA-GEC",
            "https://creativecommons.org/licenses/by/3.0/", "https://creativecommons.org/licenses/by/4.0/",
            "Neither the name of the copyright holder nor the names of its"
        )) {
            assertTrue("WORD-LISTS.txt must include '$notice'", wordLists.contains(notice))
        }

        val bsdMitMpl = readBundledLicense("BSD-MIT-MPL-NOTICES.txt")
        assertTrue("BSD-MIT-MPL-NOTICES.txt must include Zstd-JNI Luben Karavelov", bsdMitMpl.contains("Luben Karavelov"))
        assertTrue("BSD-MIT-MPL-NOTICES.txt must include Meta Platforms Zstandard", bsdMitMpl.contains("Meta Platforms"))
        assertTrue("BSD-MIT-MPL-NOTICES.txt must include Protobuf notice", bsdMitMpl.contains("Google Inc."))
        assertTrue("BSD-MIT-MPL-NOTICES.txt must include RE2J Go Authors", bsdMitMpl.contains("Go Authors"))
        assertTrue("BSD-MIT-MPL-NOTICES.txt must include animal-sniffer MIT", bsdMitMpl.contains("codehaus"))
        assertTrue(
            "BSD-MIT-MPL-NOTICES.txt must include Mozilla Public Suffix List source URL",
            bsdMitMpl.contains("public_suffix_list.dat")
        )
        assertTrue(
            "BSD-MIT-MPL-NOTICES.txt must include verbatim BSD warranty disclaimer",
            bsdMitMpl.contains("THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS \"AS IS\"")
        )
        assertTrue(
            "BSD-MIT-MPL-NOTICES.txt must include verbatim MIT warranty disclaimer",
            bsdMitMpl.contains("THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND")
        )
        assertTrue(
            "BSD-MIT-MPL-NOTICES.txt must include trademark independence notice",
            bsdMitMpl.contains("TRADEMARK & INDEPENDENCE NOTICE")
        )
        assertTrue("BSD-MIT-MPL-NOTICES.txt must disclaim Zynga affiliation", bsdMitMpl.contains("Zynga"))
        assertTrue("BSD-MIT-MPL-NOTICES.txt must disclaim Collins affiliation", bsdMitMpl.contains("Collins"))
    }

    @Test
    fun wikimediaUserAgentAndAttributionMetadataMeetComplianceRequirements() {
        assertTrue(
            "Wikimedia User-Agent must include an https:// contact URL per Wikimedia User-Agent Policy",
            WordDefinitionRepository.WIKIMEDIA_USER_AGENT.contains("https://")
        )

        val offline = WordDefinitionRepository.lookupOffline("QI")
        assertNotNull("Built-in CC0 glossary should define 'QI'", offline)
        assertTrue("Offline definition must attribute CC0 1.0", offline!!.licenseAttribution.contains("CC0 1.0"))
        assertEquals(WordDefinitionRepository.CC0_LICENSE_URL, offline.licenseUrl)
        assertNull("Offline CC0 definition should not carry an external Wiktionary sourceUrl", offline.sourceUrl)
        assertFalse("Offline CC0 definition is not an HTML adaptation", offline.isAdaptedPlainText)

        val sampleJson = """
            {
              "en": [
                {
                  "partOfSpeech": "Noun",
                  "definitions": [
                    { "definition": "A <i>vital</i> life force &amp; energy." }
                  ]
                }
              ]
            }
        """.trimIndent()
        val wiktionaryUrl = "https://en.wiktionary.org/wiki/qi"
        val parsed = WordDefinitionRepository.parseWiktionaryJson("qi", "en", sampleJson, wiktionaryUrl)
        assertNotNull("Wiktionary JSON parser must extract definition", parsed)
        assertEquals("A vital life force & energy.", parsed!!.definition)
        assertEquals("Noun", parsed.partOfSpeech)
        assertEquals(wiktionaryUrl, parsed.sourceUrl)
        assertEquals(WordDefinitionRepository.WIKTIONARY_CC_BY_SA_URL, parsed.licenseUrl)
        assertTrue("Wiktionary attribution must credit contributors", parsed.licenseAttribution.contains("Wiktionary contributors"))
        assertTrue("Wiktionary attribution must state CC BY-SA 4.0", parsed.licenseAttribution.contains("CC BY-SA 4.0"))
        assertTrue("Wiktionary plain-text excerpt must flag adaptation", parsed.isAdaptedPlainText)
    }
}
