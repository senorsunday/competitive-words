package com.competitivewords.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The usual pill at one line of text. A taller button keeps these corners, so they never cut into its label. */
internal val FullLabelShape = RoundedCornerShape(24.dp)

/** Narrower than the default at the sides, so labels get more of a dialog's width. */
internal val FullLabelPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/** A button label that always shows in full: it continues on another line instead of ending in dots. */
@Composable
internal fun FullButtonLabel(text: String, style: TextStyle = LocalTextStyle.current, fontWeight: FontWeight? = null) {
    Text(
        text,
        modifier = Modifier.keepingHyphenatedWords(text, style.copy(fontWeight = fontWeight ?: style.fontWeight)),
        style = style,
        fontWeight = fontWeight,
        textAlign = TextAlign.Center
    )
}

/**
 * Android doesn't start a new line after the hyphen of "90°-Ringe" but breaks a letter off "Ringe", while
 * Compose counts the two halves as words of their own when it says how narrow the label can get.
 * So the longest hyphenated word sets the least width, and a row that is too narrow for it can tell.
 */
@Composable
private fun Modifier.keepingHyphenatedWords(text: String, style: TextStyle): Modifier {
    val hyphenated = text.split(' ').filter { '-' in it }
    if (hyphenated.isEmpty()) return this
    val measurer = rememberTextMeasurer()
    val widest = hyphenated.maxOf { measurer.measure(it, style, softWrap = false).size.width }
    return widthIn(min = with(LocalDensity.current) { widest.toDp() })
}

/** The same for a chip. The space above and below keeps a second line off the chip's border. */
@Composable
internal fun ChipLabel(text: String, fontWeight: FontWeight? = null) {
    val style = LocalTextStyle.current
    Text(
        text,
        modifier = Modifier
            .padding(vertical = 4.dp)
            .keepingHyphenatedWords(text, style.copy(fontWeight = fontWeight ?: style.fontWeight)),
        fontWeight = fontWeight
    )
}

/**
 * A chip's label with an icon before it, for chips in [SideBySideOrStacked]. A chip's own `leadingIcon`
 * won't do there: asked how tall it would be, the chip counts no width for the label and answers far too much.
 * [highlightIcon] colors the icon as `leadingIcon` does on a chip that can still be chosen.
 */
@Composable
internal fun IconChipLabel(icon: ImageVector, text: String, highlightIcon: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (highlightIcon) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        ChipLabel(text)
    }
}

/**
 * Lays its buttons out side by side at equal widths, and on more rows when some label would need a third
 * line or a word of it doesn't fit: four become two and two, three become two and one, two go below each
 * other. Labels differ in length between the app's languages and grow with the text size, so no single
 * arrangement suits every phone.
 */
@Composable
internal fun SideBySideOrStacked(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    content: @Composable () -> Unit
) {
    val lineHeight = MaterialTheme.typography.labelLarge.lineHeight
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        if (measurables.isEmpty()) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        val gap = spacing.roundToPx()
        val count = measurables.size
        val totalWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            measurables.maxOf { it.minIntrinsicWidth(Constraints.Infinity) } * count + gap * (count - 1)
        }
        val twoLines = maxOf(lineHeight.roundToPx() * 2 + 16.dp.roundToPx(), 48.dp.roundToPx()) + 2 // rounding
        fun share(inRow: Int) = (totalWidth - gap * (inRow - 1)) / inRow
        val columns = (1..count).map { rows -> (count + rows - 1) / rows }.first { columns ->
            columns == 1 || measurables.chunked(columns).all { row ->
                val width = share(row.size)
                row.all {
                    // Taller than two lines is fine for a button that is as tall without wrapping anything.
                    it.minIntrinsicWidth(Constraints.Infinity) <= width &&
                        it.minIntrinsicHeight(width) <= maxOf(twoLines, it.minIntrinsicHeight(Constraints.Infinity) + 2)
                }
            }
        }
        val rows = measurables.chunked(columns).map { row ->
            val width = share(row.size)
            // Neighbours keep one height when only one of their labels needs a second line.
            val tallest = row.maxOf { it.minIntrinsicHeight(width) }
            row.map { it.measure(Constraints(width, width, tallest, Constraints.Infinity)) }
        }
        layout(totalWidth, rows.sumOf { row -> row.maxOf { it.height } } + gap * (rows.size - 1)) {
            var y = 0
            rows.forEach { row ->
                row.forEachIndexed { index, placeable -> placeable.placeRelative(index * (share(row.size) + gap), y) }
                y += row.maxOf { it.height } + gap
            }
        }
    }
}

/**
 * A game's main button in the space beside its small ones, or below them at full width when a word of its
 * label doesn't fit there. [mainFirst] puts it on the other side, for left-handed play.
 */
@Composable
internal fun MainButtonRow(
    mainFirst: Boolean = false,
    otherButtons: @Composable () -> Unit,
    mainButton: @Composable () -> Unit
) {
    Layout(
        content = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { otherButtons() }
            Box(propagateMinConstraints = true) { mainButton() }
        },
        modifier = Modifier.fillMaxWidth()
    ) { (othersMeasurable, mainMeasurable), constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val others = othersMeasurable.measure(Constraints(maxWidth = width))
        val beside = width - others.width - gap
        val fits = mainMeasurable.minIntrinsicWidth(Constraints.Infinity) <= beside
        val main = mainMeasurable.measure(Constraints.fixedWidth(if (fits) beside else width))
        val height = if (fits) maxOf(others.height, main.height) else others.height + gap + main.height
        layout(width, height) {
            if (fits) {
                val mainX = if (mainFirst) 0 else others.width + gap
                val othersX = if (mainFirst) main.width + gap else 0
                others.placeRelative(othersX, (height - others.height) / 2)
                main.placeRelative(mainX, (height - main.height) / 2)
            } else {
                others.placeRelative(if (mainFirst) width - others.width else 0, 0)
                main.placeRelative(0, others.height + gap)
            }
        }
    }
}

internal data class SingleChoiceOption<T>(
    val value: T,
    val label: String,
    val testTag: String,
    val enabled: Boolean = true
)

/**
 * One choice out of a few: a segmented control while every label fits its segment on one line, next to
 * the check mark the chosen one gets. Otherwise the same options as chips, which have room for a second
 * line and for more rows. Whether the labels fit doesn't depend on the choice, so choosing never moves them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> SingleChoiceButtons(
    options: List<SingleChoiceOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val labelWidth = with(LocalDensity.current) {
            options.maxOf { measurer.measure(it.label, labelStyle, softWrap = false).size.width }.toDp()
        }
        // The segment's own side padding, and its check mark with the space after it.
        if (labelWidth + 24.dp + 26.dp + 1.dp <= maxWidth / options.size) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = option.value == selected,
                        onClick = { onSelect(option.value) },
                        enabled = option.enabled,
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag(option.testTag)
                    ) {
                        Text(option.label)
                    }
                }
            }
        } else {
            SideBySideOrStacked(Modifier.selectableGroup()) {
                options.forEach { option ->
                    FilterChip(
                        selected = option.value == selected,
                        onClick = { onSelect(option.value) },
                        enabled = option.enabled,
                        label = { ChipLabel(option.label) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { role = Role.RadioButton }
                            .testTag(option.testTag)
                    )
                }
            }
        }
    }
}

/**
 * Fades the bottom edge into [background] while there is more to scroll to. Goes before `verticalScroll`.
 * Without it, a dialog cut between two buttons looks finished and the ones below are never found.
 */
internal fun Modifier.fadeWhileMoreBelow(scrollState: ScrollState, background: Color): Modifier = drawWithContent {
    drawContent()
    if (scrollState.canScrollForward) {
        val fadeHeight = 40.dp.toPx().coerceAtMost(size.height)
        val top = size.height - fadeHeight
        drawRect(
            brush = Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), startY = top, endY = size.height),
            topLeft = Offset(0f, top),
            size = Size(size.width, fadeHeight)
        )
    }
}
