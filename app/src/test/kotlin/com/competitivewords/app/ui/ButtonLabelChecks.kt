package com.competitivewords.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult

/** A narrow phone, where labels have the least room. */
internal const val NARROW_PHONE = "w320dp-h640dp-xhdpi"

private val buttonOrChipLabel = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
    .and(hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.Role)))

/** The text layout of every button, chip and tab label on screen, scrolled into view or not. */
internal fun ComposeContentTestRule.labelLayouts(): List<TextLayoutResult> =
    onAllNodes(buttonOrChipLabel, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
        val results = mutableListOf<TextLayoutResult>()
        check(node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results))
        results.single()
    }

// Not hasVisualOverflow: rounding a label's width to whole pixels is enough to set it.
internal fun TextLayoutResult.isCutOff(): Boolean =
    multiParagraph.didExceedMaxLines || losesHeight() || (0 until lineCount).any { line ->
        isLineEllipsized(line) || getLineRight(line) - getLineLeft(line) > size.width + 1f
    }

/** A line that mixes scripts can be a few pixels taller than the label. Only empty space is lost below its letters. */
private fun TextLayoutResult.losesHeight(): Boolean {
    val lastLine = lineCount - 1
    return multiParagraph.height - size.height > (getLineBottom(lastLine) - getLineTop(lastLine)) * 0.1f
}

/** What a cut label measures in pixels, for the test's report. */
internal fun TextLayoutResult.measures(): String =
    "[$size for a text height of ${multiParagraph.height}, line widths ${(0 until lineCount).map { getLineRight(it) - getLineLeft(it) }}]"

/** A line that ends in the middle of a word: "Spee" above "len". Chinese may break between any two characters. */
internal fun TextLayoutResult.splitsAWord(): Boolean {
    val text = layoutInput.text.text
    return (0 until lineCount - 1).any { line ->
        val end = getLineEnd(line)
        end in 1 until text.length && text[end - 1].isAlphabetic() && text[end].isAlphabetic()
    }
}

private fun Char.isAlphabetic() = isLetter() && !Character.isIdeographic(code)
