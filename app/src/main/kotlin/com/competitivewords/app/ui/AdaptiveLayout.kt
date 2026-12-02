package com.competitivewords.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Window size classification aligned with Material 3 / Android Large Screen & Foldable guidelines:
 * - COMPACT: < 600dp (phones, folded cover screens)
 * - MEDIUM: 600dp..839dp (unfolded foldables, portrait tablets, split-screen)
 * - EXPANDED: >= 840dp (landscape tablets, large displays, desktops)
 */
enum class AdaptiveWidthClass { COMPACT, MEDIUM, EXPANDED }

data class AdaptiveWindowMetrics(
    val maxWidth: Dp,
    val maxHeight: Dp,
    val widthClass: AdaptiveWidthClass
) {
    /**
     * True when screen is wide enough for a comfortable side-by-side two-pane layout
     * (unfolded foldables, tablets, and landscape large displays).
     */
    val useTwoPaneLayout: Boolean
        get() = widthClass == AdaptiveWidthClass.EXPANDED ||
            (widthClass == AdaptiveWidthClass.MEDIUM && maxWidth >= 600.dp)

    /**
     * Generous center gutter to avoid placing controls directly across a foldable hinge crease.
     */
    val paneSpacing: Dp
        get() = if (widthClass == AdaptiveWidthClass.EXPANDED) 24.dp else 16.dp

    val horizontalPadding: Dp
        get() = when (widthClass) {
            AdaptiveWidthClass.COMPACT -> 16.dp
            AdaptiveWidthClass.MEDIUM -> 24.dp
            AdaptiveWidthClass.EXPANDED -> 32.dp
        }
}

fun classifyWidth(maxWidth: Dp): AdaptiveWidthClass = when {
    maxWidth >= 840.dp -> AdaptiveWidthClass.EXPANDED
    maxWidth >= 600.dp -> AdaptiveWidthClass.MEDIUM
    else -> AdaptiveWidthClass.COMPACT
}

@Composable
fun AdaptiveScreenContainer(
    modifier: Modifier = Modifier,
    content: @Composable (AdaptiveWindowMetrics) -> Unit
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val metrics = AdaptiveWindowMetrics(
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            widthClass = classifyWidth(maxWidth)
        )
        content(metrics)
    }
}

/**
 * Centers single-column reading/form screens on tablets and large displays so text lines
 * stay comfortably scannable (WCAG 1.4.8 / Material 3 large-screen guidance).
 */
@Composable
fun CenteredReadableColumn(
    maxWidth: Dp = 840.dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = maxWidth)
                .fillMaxWidth(),
            content = content
        )
    }
}
