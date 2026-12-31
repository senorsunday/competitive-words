package com.competitivewords.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.AppTestFixtures
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The export dialogs must show every button label in full: a label ending in dots doesn't tell the
 * player what the button saves or shares. Checked on a narrow phone in all of the app's languages.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = NARROW_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // measures text with the app's real fonts
class ExportDialogLabelsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val entry = AppTestFixtures.sampleMatchHistoryEntry(matchId = "labels", withFinalBoard = true)

    private val buttonOrChipLabel = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        .and(hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.Role)))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun labelLayouts(): List<TextLayoutResult> =
        composeRule.onAllNodes(buttonOrChipLabel, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
            results.single()
        }

    // Not hasVisualOverflow: rounding a label's width to whole pixels is enough to set it.
    private fun TextLayoutResult.isCutOff(): Boolean = didOverflowHeight || (0 until lineCount).any { line ->
        isLineEllipsized(line) || getLineRight(line) - getLineLeft(line) > size.width + 1f
    }

    /** Shows [dialog] in each language and checks at least [minLabels] labels, so an empty dialog can't pass. */
    private fun assertLabelsShowInFull(minLabels: Int, dialog: @Composable () -> Unit) {
        val languages = AppLocalization.SUPPORTED_LANGUAGE_CODES
        assertEquals(14, languages.size)
        var language by mutableStateOf(languages.first())
        composeRule.setContent {
            CompetitiveWordsTheme {
                key(language) {
                    CompositionLocalProvider(
                        LocalAppResources provides AppLocalization.localizedResourcesFor(context, language)
                    ) { dialog() }
                }
            }
        }
        val cutOff = mutableListOf<String>()
        languages.forEach { code ->
            language = code
            composeRule.waitForIdle()
            val layouts = labelLayouts()
            assertTrue("Expected $minLabels labels in $code, found ${layouts.size}", layouts.size >= minLabels)
            layouts.filter { it.isCutOff() }.mapTo(cutOff) { "$code: ${it.layoutInput.text}" }
        }
        assertEquals("Labels cut off", emptyList<String>(), cutOff)
    }

    @Test
    fun replayExportDialog_showsEveryLabelInFull() =
        assertLabelsShowInFull(minLabels = 18) { ReplayExportDialog(entry, onDismiss = {}) }

    @Test
    @Config(fontScale = 2f)
    fun replayExportDialog_showsEveryLabelInFull_atDoubleTextSize() =
        assertLabelsShowInFull(minLabels = 18) { ReplayExportDialog(entry, onDismiss = {}) }

    @Test
    fun wordSearchExportDialog_showsEveryLabelInFull() =
        assertLabelsShowInFull(minLabels = 9) { WordSearchExportDialog(entry, onDismiss = {}) }

    @Test
    fun crosswordExportDialog_showsEveryLabelInFull() =
        assertLabelsShowInFull(minLabels = 11) { CrosswordExportDialog(entry, onDismiss = {}) }

    @Test
    fun gifExportOptionsDialog_showsEveryLabelInFull() =
        assertLabelsShowInFull(minLabels = 20) { GifExportOptionsDialog(entry, onDismiss = {}) }

    @Test
    fun replayExportDialog_lastButtonsCanBeScrolledTo() {
        composeRule.setContent {
            CompetitiveWordsTheme {
                CompositionLocalProvider(LocalAppResources provides context.resources) {
                    ReplayExportDialog(entry, onDismiss = {})
                }
            }
        }
        composeRule.onNodeWithTag("replay_export_copy_code_btn").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun sideBySideOrStacked_stacksWhenALabelNeedsMoreThanTwoLines() {
        composeRule.setContent {
            CompetitiveWordsTheme {
                Column(Modifier.width(240.dp)) {
                    SideBySideOrStacked {
                        Button({}, Modifier.testTag("short1"), contentPadding = ExportButtonPadding) { FullButtonLabel("Save") }
                        Button({}, Modifier.testTag("short2"), contentPadding = ExportButtonPadding) {
                            FullButtonLabel("Save this")
                        }
                    }
                    SideBySideOrStacked {
                        Button({}, Modifier.testTag("long1"), contentPadding = ExportButtonPadding) { FullButtonLabel("Save") }
                        Button({}, Modifier.testTag("long2"), contentPadding = ExportButtonPadding) { FullButtonLabel("Share App Replay Code & Link") }
                    }
                }
            }
        }
        val short1 = composeRule.onNodeWithTag("short1").getUnclippedBoundsInRoot()
        val short2 = composeRule.onNodeWithTag("short2").getUnclippedBoundsInRoot()
        assertEquals(short1.top, short2.top)
        assertEquals("Neighbours share one height", short1.bottom, short2.bottom)
        assertTrue(short1.right < short2.left)
        val long1 = composeRule.onNodeWithTag("long1").getUnclippedBoundsInRoot()
        val long2 = composeRule.onNodeWithTag("long2").getUnclippedBoundsInRoot()
        assertTrue(long1.bottom < long2.top)
        assertEquals(long1.left, long2.left)
        assertEquals(long1.right, long2.right)
    }

    /** The check itself: the label style the dialogs used before has to be reported as cut off. */
    @Test
    fun oneLineLabelWithDots_isReportedAsCutOff() {
        composeRule.setContent {
            CompetitiveWordsTheme {
                Button({}, Modifier.width(120.dp).defaultMinSize(minHeight = 48.dp)) {
                    Text("Share Plain-Text Summary", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        assertTrue(labelLayouts().single().isCutOff())
    }
}

private const val NARROW_PHONE = "w320dp-h640dp-xhdpi"
