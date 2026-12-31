package com.competitivewords.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlin.math.roundToInt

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
    val widthClass: AdaptiveWidthClass,
    /** A vertical fold or hinge that separates the window, in window pixels; null when there is none. */
    val separatingVerticalHinge: Rect? = null
) {
    /**
     * True when screen is wide enough for a comfortable side-by-side two-pane layout
     * (unfolded foldables, tablets, and landscape large displays).
     */
    val useTwoPaneLayout: Boolean
        get() = widthClass == AdaptiveWidthClass.EXPANDED ||
            (widthClass == AdaptiveWidthClass.MEDIUM && maxWidth >= 600.dp)

    /**
     * Gutter between panes when the window has no separating hinge; [HingeAwareTwoPaneRow] puts
     * the gutter over the hinge itself when there is one.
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
    val hinge = rememberSeparatingVerticalHinge()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val metrics = AdaptiveWindowMetrics(
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            widthClass = classifyWidth(maxWidth),
            separatingVerticalHinge = hinge
        )
        content(metrics)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Bounds (window pixels) of a vertical fold or hinge that separates the window, if any. */
@Composable
fun rememberSeparatingVerticalHinge(): Rect? {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val hinge by produceState<Rect?>(initialValue = null, activity) {
        if (activity == null) return@produceState
        val _ = runCatching {
            WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { info ->
                value = info.displayFeatures
                    .filterIsInstance<FoldingFeature>()
                    .firstOrNull { it.isSeparating && it.orientation == FoldingFeature.Orientation.VERTICAL }
                    ?.bounds
                    ?.let { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
            }
        }
    }
    return hinge
}

/**
 * Two side-by-side panes. When a separating vertical hinge crosses this row, the first pane ends
 * at the hinge, the gutter covers the hinge and the second pane starts after it, so neither pane
 * spans the crease. Otherwise the panes share the width by weight with [AdaptiveWindowMetrics.paneSpacing]
 * between them, the second pane clamped to [secondMinWidth]..[secondMaxWidth].
 * Each pane's content should fill the size it is given.
 */
@Composable
fun HingeAwareTwoPaneRow(
    metrics: AdaptiveWindowMetrics,
    modifier: Modifier = Modifier,
    firstWeight: Float = 1f,
    secondWeight: Float = 1f,
    secondMinWidth: Dp = 0.dp,
    secondMaxWidth: Dp = Dp.Infinity,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit
) {
    var rowOrigin by remember { mutableStateOf(Offset.Zero) }
    Layout(
        content = {
            Box(propagateMinConstraints = true) { first() }
            Box(propagateMinConstraints = true) { second() }
        },
        modifier = modifier.onGloballyPositioned { rowOrigin = it.positionInWindow() }
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val hinge = metrics.separatingVerticalHinge
        val hingeLeft = hinge?.let { (it.left - rowOrigin.x).roundToInt() }
        val hingeRight = hinge?.let { (it.right - rowOrigin.x).roundToInt() }
        val (firstWidth, secondStart) = if (hingeLeft != null && hingeRight != null && hingeLeft > 0 && hingeRight < width) {
            // Hinge strictly inside the row: split around it.
            hingeLeft to hingeRight
        } else {
            val gap = metrics.paneSpacing.roundToPx().coerceAtMost(width)
            val shared = (width - gap).coerceAtLeast(0)
            val byWeight = (shared * secondWeight / (firstWeight + secondWeight)).roundToInt()
            val minSecond = secondMinWidth.roundToPx().coerceAtMost(shared)
            val maxSecond = if (secondMaxWidth == Dp.Infinity) shared else secondMaxWidth.roundToPx()
            val secondW = byWeight.coerceIn(minSecond, maxOf(minSecond, maxSecond)).coerceAtMost(shared)
            (shared - secondW) to (width - secondW)
        }
        val secondWidth = (width - secondStart).coerceAtLeast(0)
        val firstPlaceable = measurables[0].measure(androidx.compose.ui.unit.Constraints.fixed(firstWidth.coerceAtLeast(0), height))
        val secondPlaceable = measurables[1].measure(androidx.compose.ui.unit.Constraints.fixed(secondWidth, height))
        layout(width, height) {
            firstPlaceable.place(0, 0)
            secondPlaceable.place(secondStart, 0)
        }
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
