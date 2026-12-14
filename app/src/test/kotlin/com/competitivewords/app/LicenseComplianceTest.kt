package com.competitivewords.app

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.data.WordDefinitionRepository
import com.competitivewords.app.ui.LocalAppResources
import com.competitivewords.app.ui.WordDefinitionAttributionFooter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose UI attribution tests for clickable license/source links on [WordDefinitionAttributionFooter].
 * Pure-JVM bundled license asset and Wikimedia metadata checks live in [LicenseAssetsAndMetadataTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LicenseComplianceTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun wordDefinitionAttributionFooter_opensWiktionaryAndCcBySaLinks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val openedUrls = mutableListOf<String>()
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls.add(uri)
            }
        }
        val wikiDef = WordDefinitionRepository.WordDefinition(
            word = "QI",
            languageCode = "en",
            partOfSpeech = "Noun",
            definition = "Circulating life force.",
            licenseAttribution = "EN Wiktionary contributors (CC BY-SA 4.0 · plain-text excerpt)",
            sourceUrl = "https://en.wiktionary.org/wiki/qi",
            licenseUrl = WordDefinitionRepository.WIKTIONARY_CC_BY_SA_URL,
            isAdaptedPlainText = true
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalAppResources provides context.resources,
                LocalUriHandler provides fakeUriHandler
            ) {
                MaterialTheme {
                    WordDefinitionAttributionFooter(def = wikiDef)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("word_def_source_link").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("word_def_license_link").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf("https://en.wiktionary.org/wiki/qi", WordDefinitionRepository.WIKTIONARY_CC_BY_SA_URL),
            openedUrls
        )
    }

    @Test
    fun wordDefinitionAttributionFooter_offlineCc0ShowsOnlyLicenseLink() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val openedUrls = mutableListOf<String>()
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls.add(uri)
            }
        }
        val offlineDef = WordDefinitionRepository.lookupOffline("QI")!!

        composeRule.setContent {
            CompositionLocalProvider(
                LocalAppResources provides context.resources,
                LocalUriHandler provides fakeUriHandler
            ) {
                MaterialTheme {
                    WordDefinitionAttributionFooter(def = offlineDef)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("word_def_source_link").assertDoesNotExist()
        composeRule.onNodeWithTag("word_def_license_link").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(WordDefinitionRepository.CC0_LICENSE_URL), openedUrls)
    }
}
