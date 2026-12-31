package com.competitivewords.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Padding for buttons that share a line, so their labels get more of the narrow width of a dialog. */
internal val SharedLineButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/** A button label that always shows in full: it continues on another line instead of ending in dots. */
@Composable
internal fun FullButtonLabel(text: String) {
    Text(text, textAlign = TextAlign.Center)
}

/**
 * Lays its buttons out side by side at equal widths, or below each other at full width when some label's
 * longest word doesn't fit its share. Labels differ in length between the app's languages and grow with
 * the text size, so neither arrangement suits every phone.
 */
@Composable
internal fun SideBySideOrStacked(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    content: @Composable () -> Unit
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        if (measurables.isEmpty()) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        val gap = spacing.roundToPx()
        val gaps = gap * (measurables.size - 1)
        val widest = measurables.maxOf { it.minIntrinsicWidth(Constraints.Infinity) }
        val totalWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else widest * measurables.size + gaps
        val share = (totalWidth - gaps) / measurables.size
        if (widest <= share) {
            // Neighbours keep one height when only one of their labels needs a second line.
            val tallest = measurables.maxOf { it.minIntrinsicHeight(share) }
            val placeables = measurables.map { it.measure(Constraints(share, share, tallest, Constraints.Infinity)) }
            layout(totalWidth, placeables.maxOf { it.height }) {
                placeables.forEachIndexed { index, placeable -> placeable.placeRelative(index * (share + gap), 0) }
            }
        } else {
            val placeables = measurables.map { it.measure(Constraints.fixedWidth(totalWidth)) }
            layout(totalWidth, placeables.sumOf { it.height } + gaps) {
                var y = 0
                placeables.forEach { placeable ->
                    placeable.placeRelative(0, y)
                    y += placeable.height + gap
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
