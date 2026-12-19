package com.competitivewords.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.content.Intent
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.ColorVisionPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.app.ui.theme.ReadingFont
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.engine.LetterScorePart
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.TileBagTracker
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.engine.WordScoreBreakdown
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
internal fun resolveDarkTheme(accessibility: AccessibilitySettings): Boolean {
    val sys = isSystemInDarkTheme()
    return when (accessibility.themePreference) {
        ThemePreference.SYSTEM -> sys
        ThemePreference.LIGHT -> false
        ThemePreference.DARK -> true
    }
}

/** Converts a 0-based board column index to A..Z, AA..AZ, ... for coordinate rulers & accessibility. */
internal fun boardColumnLabel(colIndex: Int): String {
    if (colIndex < 0) return ""
    val sb = StringBuilder()
    var n = colIndex + 1
    while (n > 0) {
        val rem = (n - 1) % 26
        sb.append(('A'.code + rem).toChar())
        n = (n - 1) / 26
    }
    return sb.reverse().toString()
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoardControlsBar(
    scale: Float,
    showZoomControls: Boolean,
    isZoomedOrPanned: Boolean,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onResetZoom: () -> Unit,
    onFocusLastPlay: (() -> Unit)? = null,
    onShuffleRack: (() -> Unit)? = null,
    rackSortLabel: String? = null,
    onCycleRackSort: (() -> Unit)? = null,
    cursorAxis: Axis? = null,
    cursorStepDir: Int = 1,
    highContrast: Boolean = false,
    onToggleDirection: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val accessibility = LocalAccessibilitySettings.current
    val iconBtnSize = if (accessibility.largeTouchTargets) 56.dp else 48.dp
    val actionBtnMinHeight = if (accessibility.largeTouchTargets) 56.dp else 48.dp
    val iconGlyphSize = if (accessibility.largeTouchTargets) 24.dp else 20.dp
    val pct = (scale * 100f).roundToInt()
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (showZoomControls || onFocusLastPlay != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (showZoomControls) {
                    FilledTonalIconButton(
                        onClick = onZoomOut,
                        enabled = scale > 1.01f,
                        modifier = Modifier.size(iconBtnSize)
                    ) {
                        Icon(AppIcons.Remove, contentDescription = tr(R.string.match_a11y_zoom_out), modifier = Modifier.size(iconGlyphSize))
                    }
                    Text(
                        "$pct%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FilledTonalIconButton(
                        onClick = onZoomIn,
                        enabled = scale < 7.9f,
                        modifier = Modifier.size(iconBtnSize)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = tr(R.string.match_a11y_zoom_in), modifier = Modifier.size(iconGlyphSize))
                    }
                    if (isZoomedOrPanned) {
                        FilledTonalIconButton(
                            onClick = onResetZoom,
                            modifier = Modifier.size(iconBtnSize)
                        ) {
                            Icon(AppIcons.CenterFocusStrong, contentDescription = tr(R.string.match_a11y_reset_zoom), modifier = Modifier.size(iconGlyphSize))
                        }
                    }
                }
                if (onFocusLastPlay != null) {
                    FilledTonalIconButton(
                        onClick = onFocusLastPlay,
                        modifier = Modifier.size(iconBtnSize)
                    ) {
                        Icon(
                            AppIcons.MyLocation,
                            contentDescription = tr(R.string.match_a11y_focus_last_play),
                            modifier = Modifier.size(iconGlyphSize)
                        )
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (onShuffleRack != null) {
                FilledTonalIconButton(
                    onClick = onShuffleRack,
                    modifier = Modifier.size(iconBtnSize)
                ) {
                    Icon(AppIcons.Shuffle, contentDescription = tr(R.string.match_a11y_shuffle_rack), modifier = Modifier.size(iconGlyphSize))
                }
            }
            if (onCycleRackSort != null && rackSortLabel != null) {
                OutlinedButton(
                    onClick = onCycleRackSort,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = actionBtnMinHeight)
                ) {
                    Icon(AppIcons.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(rackSortLabel, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (cursorAxis != null && onToggleDirection != null) {
                val dirIcon = when {
                    cursorAxis == Axis.HORIZONTAL && cursorStepDir < 0 -> Icons.AutoMirrored.Filled.ArrowBack
                    cursorAxis == Axis.HORIZONTAL -> Icons.AutoMirrored.Filled.ArrowForward
                    cursorStepDir < 0 -> AppIcons.ArrowUpward
                    else -> AppIcons.ArrowDownward
                }
                val dirLabel = AppLocalization.cursorDirectionLabel(LocalAppResources.current, cursorAxis, cursorStepDir)
                OutlinedButton(
                    onClick = onToggleDirection,
                    border = BorderStroke(
                        width = if (highContrast) 2.5.dp else 1.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = actionBtnMinHeight)
                ) {
                    Icon(
                        imageVector = dirIcon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        dirLabel,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun SeatScoreCard(
    match: MatchState,
    seat: PlayerSeat,
    highContrast: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val isActive = seat.seatIndex == match.activeSeatIndex && match.status == MatchStatus.IN_PROGRESS
    val score = match.scores[seat.seatIndex] ?: 0
    val clockMs = match.remainingClockMillis[seat.seatIndex]
    val roleLabel = seat.displayName
    val desc = if (isActive) {
        tr(R.string.match_a11y_score_card_active, roleLabel, score)
    } else {
        tr(R.string.match_a11y_score_card, roleLabel, score)
    }

    OutlinedCard(
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier
                        .testTag("match_score_card_${seat.seatIndex}")
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .semantics(mergeDescendants = true) { contentDescription = desc },
        shape = RoundedCornerShape(if (compact) 10.dp else 12.dp),
        border = BorderStroke(
            width = if (isActive) (if (highContrast) 3.dp else 2.dp) else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        )
    ) {
        if (compact) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isActive) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.size(8.dp)
                    ) {}
                }
                Text(
                    text = roleLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 104.dp)
                )
                Text(
                    text = score.toString(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                if (match.ruleset.matchClock.mode != MatchClockMode.NONE && clockMs != null) {
                    val isLowTime = clockMs <= 15_000L
                    Surface(
                        color = when {
                            isLowTime -> MaterialTheme.colorScheme.error
                            isActive -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = AppLocalization.formatClockMillis(clockMs, LocalAppResources.current.configuration.locales[0]),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                isLowTime -> MaterialTheme.colorScheme.onError
                                isActive -> MaterialTheme.colorScheme.onSecondary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = roleLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isActive) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = tr(R.string.match_turn_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(R.string.unit_pts, score), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (match.ruleset.matchClock.mode != MatchClockMode.NONE && clockMs != null) {
                        val isLowTime = clockMs <= 15_000L
                        Surface(
                            color = when {
                                isLowTime -> MaterialTheme.colorScheme.error
                                isActive -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Timer,
                                    contentDescription = null,
                                    tint = when {
                                        isLowTime -> MaterialTheme.colorScheme.onError
                                        isActive -> MaterialTheme.colorScheme.onSecondary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = AppLocalization.formatClockMillis(clockMs, LocalAppResources.current.configuration.locales[0]),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        isLowTime -> MaterialTheme.colorScheme.onError
                                        isActive -> MaterialTheme.colorScheme.onSecondary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InteractiveBoardCanvas(
    board: Board,
    draftMap: Map<Coord, DraftPlacement>,
    selectedCursor: Coord?,
    cursorAxis: Axis,
    cursorStepDir: Int = 1,
    isDark: Boolean,
    highContrast: Boolean,
    scale: Float,
    pan: Offset,
    dragHoverCoord: Coord? = null,
    dragHoverValid: Boolean = false,
    dragHoverSymbol: String? = null,
    lastPlayTurn: Int? = null,
    lastReversedArrows: Map<Coord, String> = emptyMap(),
    hintCoords: Set<Coord> = emptySet(),
    hintAnchorCoord: Coord? = null,
    hintDirectionGlyph: String? = null,
    coachGhostTiles: Map<Coord, Tile> = emptyMap(),
    stealableBlankCoords: Set<Coord> = emptySet(),
    mysteryBonusSquares: Boolean = false,
    heatmapScores: Map<Coord, Int> = emptyMap(),
    decayActive: Boolean = false,
    decaySecondsRemaining: Int = 0,
    decayGraceSecondsRemaining: Int = 0,
    decayResetSeconds: Int = 30,
    decayDangerRingCoords: Set<Coord> = emptySet(),
    decayedBlockedCoords: Set<Coord> = emptySet(),
    decayPulse: Float = 0f,
    itemDropCoords: Set<Coord> = emptySet(),
    cagedCoords: Set<Coord> = emptySet(),
    itemTargetHighlightCoords: Set<Coord> = emptySet(),
    emphasizeLastMove: Boolean = false,
    pendingBoardShift: ScheduledBoardShift? = null,
    turnsUntilShift: Int? = null,
    lastBoardShift: ExecutedBoardShift? = null,
    justShiftedThisTurn: Boolean = false,
    previewingShift: Boolean = false,
    onTransform: (zoom: Float, panDelta: Offset) -> Unit,
    onTapSquare: (Coord) -> Unit,
    onDoubleTapSquare: ((Coord) -> Unit)? = null
) {
    val ghostMarginX = if (board.topology.wrapHorizontal) 1 else 0
    val ghostMarginY = if (board.topology.wrapVertical) 1 else 0
    val totalCols = board.width + ghostMarginX * 2
    val totalRows = board.height + ghostMarginY * 2

    val res = LocalAppResources.current
    val context = LocalContext.current
    val accessibility = LocalAccessibilitySettings.current
    val boardTheme = accessibility.boardTheme
    val tileTheme = accessibility.tileTheme
    val colorVisionPalette = accessibility.colorVisionPalette
    val drawBonusPatterns = accessibility.showBonusPatterns || colorVisionPalette == ColorVisionPalette.MONOCHROME
    val showBoardCoordinates = accessibility.showBoardCoordinates
    val simplifiedTiles = accessibility.simplifiedTileFaces
    val thickGrid = accessibility.thickBoardGridlines
    val canvasTypeface = remember(context, accessibility.readingFont) {
        when (accessibility.readingFont) {
            ReadingFont.HYPERLEGIBLE -> runCatching { ResourcesCompat.getFont(context, R.font.atkinson_hyperlegible) }.getOrNull()
            ReadingFont.DYSLEXIA_FRIENDLY -> runCatching { ResourcesCompat.getFont(context, R.font.lexend) }.getOrNull()
            ReadingFont.DEFAULT -> null
        }
    }
    val boardA11yDesc = buildString {
        append(
            res.getString(
                R.string.match_a11y_board_desc,
                board.width,
                board.height,
                AppLocalization.topologyLabel(res, board.topology),
                board.placedTiles.size,
                draftMap.size
            )
        )
        if (selectedCursor != null) {
            val dir = AppLocalization.cursorDirectionLabel(res, cursorAxis, cursorStepDir)
            append(res.getString(R.string.match_a11y_board_cursor, selectedCursor.y + 1, selectedCursor.x + 1, dir))
        }
    }

    // Preview next 2 empty non-blocked squares in the active typing direction (→, ↓, ←, or ↑)
    val directionLaneCoords: Set<Coord> = remember(selectedCursor, cursorAxis, cursorStepDir, board.width, board.height, board.topology, board.bonusSquares) {
        if (selectedCursor == null) emptySet()
        else buildSet {
            var cur: Coord = selectedCursor
            for (i in 0 until 2) {
                val next = board.topology.step(cur, cursorAxis, cursorStepDir, board.width, board.height) ?: break
                if (next == selectedCursor || board.isBlocked(next)) break
                add(next)
                cur = next
            }
        }
    }
    val maxHeatmapScore = remember(heatmapScores) { heatmapScores.values.maxOrNull()?.coerceAtLeast(1) ?: 1 }
    val currentOnTapSquare by rememberUpdatedState(onTapSquare)
    val currentOnDoubleTapSquare by rememberUpdatedState(onDoubleTapSquare)
    val currentOnTransform by rememberUpdatedState(onTransform)

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .semantics { contentDescription = boardA11yDesc }
            .pointerInput(board.width, board.height) {
                detectTransformGestures { _, panChange, zoomChange, _ ->
                    currentOnTransform(zoomChange, panChange)
                }
            }
            .pointerInput(board.width, board.height, scale, pan, onDoubleTapSquare != null) {
                detectTapGestures(
                    onDoubleTap = if (onDoubleTapSquare != null) {
                        { tap ->
                            BoardCoordinateMapper.coordAtCanvasPoint(
                                board = board,
                                canvasWidth = size.width.toFloat(),
                                canvasHeight = size.height.toFloat(),
                                scale = scale,
                                panX = pan.x,
                                panY = pan.y,
                                pointX = tap.x,
                                pointY = tap.y
                            )?.let { currentOnDoubleTapSquare?.invoke(it) }
                        }
                    } else null,
                    onTap = { tap ->
                        BoardCoordinateMapper.coordAtCanvasPoint(
                            board = board,
                            canvasWidth = size.width.toFloat(),
                            canvasHeight = size.height.toFloat(),
                            scale = scale,
                            panX = pan.x,
                            panY = pan.y,
                            pointX = tap.x,
                            pointY = tap.y
                        )?.let { currentOnTapSquare(it) }
                    }
                )
            }
    ) {
        val baseCell = minOf(size.width / totalCols, size.height / totalRows)
        val cell = baseCell * scale
        val originX = (size.width - cell * totalCols) / 2f + pan.x
        val originY = (size.height - cell * totalRows) / 2f + pan.y

        // Viewport culling so 100x100 boards render smoothly at 60fps
        val minDrawCol = maxOf(-ghostMarginX, floor((-originX) / cell).toInt() - ghostMarginX - 1)
        val maxDrawCol = minOf(board.width - 1 + ghostMarginX, floor((size.width - originX) / cell).toInt() - ghostMarginX + 1)
        val minDrawRow = maxOf(-ghostMarginY, floor((-originY) / cell).toInt() - ghostMarginY - 1)
        val maxDrawRow = minOf(board.height - 1 + ghostMarginY, floor((size.height - originY) / cell).toInt() - ghostMarginY + 1)

        val textPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
            if (canvasTypeface != null) typeface = canvasTypeface
        }
        val gridColor = BoardPalette.gridLineColor(isDark, highContrast || thickGrid, boardTheme)
        val gridStroke = when {
            thickGrid -> maxOf(if (highContrast) 3.4f else 2.6f, cell * 0.055f)
            highContrast -> maxOf(2.2f, cell * 0.032f)
            else -> maxOf(1.2f, cell * 0.02f)
        }

        var selectedSquareRect: Pair<Offset, Boolean>? = null // topLeft + isBonus
        var dragHoverRect: Offset? = null
        val shiftImminent = turnsUntilShift == 1
        val shiftAccentColor = when {
            previewingShift -> Color(0xFF7C4DFF)
            shiftImminent -> Color(0xFFFF6D00)
            else -> Color(0xFF00ACC1)
        }
        val movedShiftCoords = if (justShiftedThisTurn && !previewingShift) {
            lastBoardShift?.movedTileCoords.orEmpty()
        } else {
            emptySet()
        }

        // Pass 1: Board squares, Start Zone, Bonus labels, and Tiles
        for (vy in minDrawRow..maxDrawRow) {
            for (vx in minDrawCol..maxDrawCol) {
                val isGhost = vx !in 0 until board.width || vy !in 0 until board.height
                val coord = board.topology.normalize(vx, vy, board.width, board.height) ?: continue
                val left = originX + (vx + ghostMarginX) * cell
                val top = originY + (vy + ghostMarginY) * cell
                val alpha = if (isGhost) 0.35f else 1f

                // Square background (WCAG AAA Bonus Square colors; mystery ? masks unrevealed bonuses)
                val bonus = board.bonusAt(coord)
                val placedForBonus = board.tileAt(coord)
                val isHiddenMystery = mysteryBonusSquares &&
                    bonus != BonusSquareType.NONE &&
                    bonus != BonusSquareType.BLOCKED &&
                    placedForBonus == null
                val squareBgColor = if (isHiddenMystery) {
                    BoardPalette.mysteryBonusColor(highContrast)
                } else {
                    BoardPalette.bonusColor(bonus, isDark, highContrast, boardTheme, colorVisionPalette)
                }
                drawRect(
                    color = squareBgColor.copy(alpha = alpha),
                    topLeft = Offset(left + 0.5f, top + 0.5f),
                    size = Size(cell - 1f, cell - 1f)
                )
                // Beveled diagonal hatch for impassable obstacle squares; charred cracked rubble for decayed squares
                if (bonus == BonusSquareType.BLOCKED && cell >= 10f) {
                    val isDecayedRubble = !isGhost && coord in decayedBlockedCoords
                    if (isDecayedRubble) {
                        // Deep charred obsidian-ash rubble fill + fracture cracks + ember edge
                        drawRect(
                            color = Color(0xFF1E1722).copy(alpha = alpha),
                            topLeft = Offset(left + 0.5f, top + 0.5f),
                            size = Size(cell - 1f, cell - 1f)
                        )
                        drawRect(
                            color = Color(0xFF3A2429).copy(alpha = alpha * 0.9f),
                            topLeft = Offset(left + cell * 0.10f, top + cell * 0.10f),
                            size = Size(cell * 0.80f, cell * 0.80f)
                        )
                        val crackW = maxOf(1.3f, cell * 0.048f)
                        val crackDark = Color(0xFF0B080D).copy(alpha = alpha * 0.85f)
                        val emberColor = Color(0xFFFF6E40).copy(alpha = alpha * 0.42f)
                        // Jagged rubble fracture lines
                        drawLine(crackDark, Offset(left + cell * 0.12f, top + cell * 0.24f), Offset(left + cell * 0.48f, top + cell * 0.52f), crackW)
                        drawLine(crackDark, Offset(left + cell * 0.48f, top + cell * 0.52f), Offset(left + cell * 0.86f, top + cell * 0.34f), crackW)
                        drawLine(crackDark, Offset(left + cell * 0.48f, top + cell * 0.52f), Offset(left + cell * 0.34f, top + cell * 0.88f), crackW)
                        drawLine(emberColor, Offset(left + cell * 0.14f, top + cell * 0.82f), Offset(left + cell * 0.82f, top + cell * 0.14f), maxOf(1f, cell * 0.032f))
                        drawRect(
                            color = Color(0xFF5D2A2C).copy(alpha = alpha * 0.72f),
                            topLeft = Offset(left + 1.5f, top + 1.5f),
                            size = Size(cell - 3f, cell - 3f),
                            style = Stroke(width = maxOf(1.2f, cell * 0.04f))
                        )
                    } else {
                        val hatchColor = Color(0xFFFFFFFF).copy(alpha = alpha * 0.16f)
                        val hatchW = maxOf(1.2f, cell * 0.045f)
                        drawLine(hatchColor, Offset(left + cell * 0.18f, top + cell * 0.82f), Offset(left + cell * 0.82f, top + cell * 0.18f), hatchW)
                        drawLine(hatchColor, Offset(left + cell * 0.18f, top + cell * 0.45f), Offset(left + cell * 0.45f, top + cell * 0.18f), hatchW)
                        drawLine(hatchColor, Offset(left + cell * 0.55f, top + cell * 0.82f), Offset(left + cell * 0.82f, top + cell * 0.55f), hatchW)
                    }
                }

                // Shifty Mode telegraphed lane or ring wash (non-blocked squares affected by upcoming shift)
                val isOnPendingShiftLine = !isGhost &&
                    pendingBoardShift != null &&
                    bonus != BonusSquareType.BLOCKED &&
                    if (pendingBoardShift.isRing) {
                        val rx = coord.x - pendingBoardShift.ringMinX
                        val ry = coord.y - pendingBoardShift.ringMinY
                        val sz = pendingBoardShift.ringSize
                        rx in 0 until sz && ry in 0 until sz &&
                            (rx == 0 || rx == sz - 1 || ry == 0 || ry == sz - 1)
                    } else {
                        when (pendingBoardShift.axis) {
                            Axis.HORIZONTAL -> coord.y == pendingBoardShift.index
                            Axis.VERTICAL -> coord.x == pendingBoardShift.index
                        }
                    }
                if (isOnPendingShiftLine) {
                    val washAlpha = when {
                        previewingShift -> 0.16f
                        shiftImminent -> if (highContrast) 0.26f else 0.19f
                        else -> if (highContrast) 0.18f else 0.12f
                    }
                    drawRect(
                        color = shiftAccentColor.copy(alpha = washAlpha),
                        topLeft = Offset(left + 0.5f, top + 0.5f),
                        size = Size(cell - 1f, cell - 1f)
                    )
                }

                // Endangered outer ring base tint & crumbling cracks (Hard Mode Decay)
                val isEndangeredCell = !isGhost && decayActive && coord in decayDangerRingCoords
                if (isEndangeredCell) {
                    val urgency = when {
                        decaySecondsRemaining <= 10 -> 1f
                        decaySecondsRemaining <= 20 -> 0.65f
                        else -> 0.32f
                    }
                    val pulseBoost = decayPulse * (0.22f + urgency * 0.25f)
                    val dangerColor = when {
                        decaySecondsRemaining <= 10 -> Color(0xFFFF1744)
                        decaySecondsRemaining <= 20 -> Color(0xFFFF5722)
                        else -> Color(0xFFFF9100)
                    }
                    // Warm danger wash over endangered empty/bonus squares
                    drawRect(
                        color = dangerColor.copy(alpha = (0.14f + urgency * 0.18f + pulseBoost * 0.55f).coerceIn(0.10f, 0.54f)),
                        topLeft = Offset(left + 0.5f, top + 0.5f),
                        size = Size(cell - 1f, cell - 1f)
                    )
                    // Subtle diagonal hazard corner slashes + fracture cracks as timer drops
                    if (cell >= 14f) {
                        val crackAlpha = (0.28f + urgency * 0.42f + pulseBoost * 0.3f).coerceIn(0.20f, 0.92f)
                        val crackStroke = maxOf(1.2f, cell * 0.045f)
                        drawLine(
                            color = dangerColor.copy(alpha = crackAlpha),
                            start = Offset(left + cell * 0.08f, top + cell * 0.24f),
                            end = Offset(left + cell * 0.24f, top + cell * 0.08f),
                            strokeWidth = crackStroke
                        )
                        drawLine(
                            color = dangerColor.copy(alpha = crackAlpha),
                            start = Offset(left + cell * 0.76f, top + cell * 0.92f),
                            end = Offset(left + cell * 0.92f, top + cell * 0.76f),
                            strokeWidth = crackStroke
                        )
                        if (decaySecondsRemaining <= 18) {
                            // Fracturing corner fissure creeping inward
                            drawLine(
                                color = Color(0xFF4A0A0A).copy(alpha = crackAlpha * 0.85f),
                                start = Offset(left + cell * 0.04f, top + cell * 0.04f),
                                end = Offset(left + cell * 0.26f, top + cell * 0.30f),
                                strokeWidth = maxOf(1.3f, cell * 0.042f)
                            )
                            drawLine(
                                color = Color(0xFF4A0A0A).copy(alpha = crackAlpha * 0.85f),
                                start = Offset(left + cell * 0.96f, top + cell * 0.96f),
                                end = Offset(left + cell * 0.72f, top + cell * 0.70f),
                                strokeWidth = maxOf(1.3f, cell * 0.042f)
                            )
                        }
                    }
                }

                // Stage 1 Hint Coach: golden anchor highlight + direction cue (without spoiling the word)
                if (!isGhost && hintAnchorCoord == coord) {
                    drawRect(
                        color = Color(0xFFFFB300).copy(alpha = 0.34f),
                        topLeft = Offset(left + 1f, top + 1f),
                        size = Size(cell - 2f, cell - 2f)
                    )
                    drawRect(
                        color = Color(0xFFE65100),
                        topLeft = Offset(left + 2f, top + 2f),
                        size = Size(cell - 4f, cell - 4f),
                        style = Stroke(width = maxOf(3.5f, cell * 0.085f))
                    )
                    if (hintDirectionGlyph != null && cell >= 20f) {
                        val bRad = cell * 0.22f
                        val bCenter = Offset(left + bRad * 1.15f, top + bRad * 1.15f)
                        drawCircle(color = Color(0xFFE65100), radius = bRad, center = bCenter)
                        textPaint.color = android.graphics.Color.WHITE
                        textPaint.textSize = bRad * 1.35f
                        textPaint.isFakeBoldText = true
                        drawContext.canvas.nativeCanvas.drawText(
                            hintDirectionGlyph,
                            bCenter.x,
                            bCenter.y + bRad * 0.45f,
                            textPaint
                        )
                    }
                }

                // Stage 2 Solo Hint suggested squares highlight
                if (!isGhost && coord in hintCoords && board.tileAt(coord) == null && coord !in draftMap) {
                    drawRect(
                        color = Color(0xFF00C853).copy(alpha = 0.28f),
                        topLeft = Offset(left + 1f, top + 1f),
                        size = Size(cell - 2f, cell - 2f)
                    )
                    val hintDash = PathEffect.dashPathEffect(floatArrayOf(maxOf(7f, cell * 0.14f), maxOf(4f, cell * 0.08f)), 0f)
                    drawRect(
                        color = Color(0xFF008A3A),
                        topLeft = Offset(left + 2f, top + 2f),
                        size = Size(cell - 4f, cell - 4f),
                        style = Stroke(width = maxOf(3f, cell * 0.07f), pathEffect = hintDash)
                    )
                }

                // Subtle directional lane highlight for the next 2 squares along cursorAxis
                if (!isGhost && coord in directionLaneCoords && board.tileAt(coord) == null && coord !in draftMap) {
                    drawRect(
                        color = BoardPalette.CursorInnerRing.copy(alpha = 0.16f),
                        topLeft = Offset(left + 1f, top + 1f),
                        size = Size(cell - 2f, cell - 2f)
                    )
                    val laneDash = PathEffect.dashPathEffect(floatArrayOf(maxOf(6f, cell * 0.12f), maxOf(4f, cell * 0.08f)), 0f)
                    drawRect(
                        color = BoardPalette.CursorOuterRing.copy(alpha = 0.45f),
                        topLeft = Offset(left + 2f, top + 2f),
                        size = Size(cell - 4f, cell - 4f),
                        style = Stroke(width = maxOf(2f, cell * 0.04f), pathEffect = laneDash)
                    )
                }

                if (cell >= 12f) {
                    drawRect(
                        color = gridColor.copy(alpha = alpha * 0.72f),
                        topLeft = Offset(left, top),
                        size = Size(cell, cell),
                        style = Stroke(width = gridStroke)
                    )
                }

                // Start Zone amber outline
                val isStart = !isGhost && board.startZone.contains(coord)
                if (isStart) {
                    val startStroke = maxOf(2.5f, cell * if (highContrast) 0.07f else 0.055f)
                    drawRect(
                        color = BoardPalette.StartZoneBorder,
                        topLeft = Offset(left + startStroke / 2f, top + startStroke / 2f),
                        size = Size(cell - startStroke, cell - startStroke),
                        style = Stroke(width = startStroke)
                    )
                }

                // Tile (committed or draft)
                val placed = board.tileAt(coord)
                val committed = placed?.tile
                val draft = draftMap[coord]
                val isLastMove = draft == null && placed != null && lastPlayTurn != null && placed.placedOnTurn == lastPlayTurn
                val symbol = draft?.let { if (it.tile.isBlank) it.assignedBlankSymbol else it.tile.symbol }
                    ?: committed?.effectiveSymbol
                val points = draft?.tile?.points ?: committed?.points

                if (symbol != null) {
                    val inset = maxOf(1.5f, cell * 0.04f)
                    val isCommittedStandard = draft == null && !isLastMove
                    val face = when {
                        draft != null -> BoardPalette.TileFaceDraft
                        isLastMove -> BoardPalette.TileFaceLastMove
                        else -> BoardPalette.tileFaceColor(tileTheme)
                    }.copy(alpha = alpha)
                    drawRect(face, Offset(left + inset, top + inset), Size(cell - inset * 2f, cell - inset * 2f))
                    // Crisp tile outline (distinct cobalt on last move, stronger on draft tiles, high contrast, or Emphasize Last Move mode)
                    val strongLastMove = isLastMove && (emphasizeLastMove || accessibility.emphasizeLastMoveTiles)
                    val tileBorderW = when {
                        draft != null -> maxOf(2.5f, cell * 0.055f)
                        strongLastMove -> maxOf(3.8f, cell * 0.095f)
                        isLastMove -> maxOf(if (highContrast) 3.0f else 2.2f, cell * 0.052f)
                        highContrast -> maxOf(2.5f, cell * 0.04f)
                        else -> maxOf(1.4f, cell * 0.032f)
                    }
                    val tileBorderColor = when {
                        strongLastMove -> Color(0xFF0057FF)
                        isLastMove -> BoardPalette.TileBorderLastMove
                        isCommittedStandard -> BoardPalette.tileBorderColor(tileTheme)
                        else -> Color(0xFF1A140C)
                    }.copy(alpha = alpha)
                    drawRect(
                        color = tileBorderColor,
                        topLeft = Offset(left + inset, top + inset),
                        size = Size(cell - inset * 2f, cell - inset * 2f),
                        style = Stroke(width = tileBorderW)
                    )
                    if (strongLastMove && !isGhost) {
                        // Outer contrasting halo + bright top-right corner indicator for crystal-clear turn visibility
                        drawRect(
                            color = Color(0xFFFFD600).copy(alpha = 0.92f),
                            topLeft = Offset(left + 0.5f, top + 0.5f),
                            size = Size(cell - 1f, cell - 1f),
                            style = Stroke(width = maxOf(1.8f, cell * 0.045f))
                        )
                        if (cell >= 20f) {
                            val pipR = cell * 0.13f
                            val pipCenter = Offset(left + cell - inset - pipR * 0.9f, top + inset + pipR * 0.9f)
                            drawCircle(color = Color(0xFF0057FF), radius = pipR, center = pipCenter)
                            drawCircle(color = Color(0xFFFFD600), radius = pipR * 0.52f, center = pipCenter)
                        }
                    }
                    val isBlankTile = draft?.tile?.isBlank == true || (draft == null && committed?.isBlank == true)
                    if (isBlankTile && !isGhost) {
                        val blankInset = inset + maxOf(2.2f, cell * 0.065f)
                        val blankDash = PathEffect.dashPathEffect(
                            floatArrayOf(maxOf(4f, cell * 0.10f), maxOf(3f, cell * 0.07f)),
                            0f
                        )
                        val blankInkHex = if (isCommittedStandard) BoardPalette.tileTextHex(tileTheme) else BoardPalette.TILE_TEXT_HEX
                        val blankStroke = if (simplifiedTiles || drawBonusPatterns || highContrast) {
                            maxOf(2.2f, cell * 0.055f)
                        } else {
                            maxOf(1.4f, cell * 0.038f)
                        }
                        drawRect(
                            color = Color(blankInkHex).copy(alpha = 0.72f * alpha),
                            topLeft = Offset(left + blankInset, top + blankInset),
                            size = Size((cell - blankInset * 2f).coerceAtLeast(2f), (cell - blankInset * 2f).coerceAtLeast(2f)),
                            style = Stroke(width = blankStroke, pathEffect = blankDash)
                        )
                    }
                    if (cell >= 16f) {
                        val inkHex = if (isCommittedStandard) BoardPalette.tileTextHex(tileTheme) else BoardPalette.TILE_TEXT_HEX
                        val rInk = ((inkHex shr 16) and 0xFF).toInt()
                        val gInk = ((inkHex shr 8) and 0xFF).toInt()
                        val bInk = (inkHex and 0xFF).toInt()
                        textPaint.color = android.graphics.Color.argb((255 * alpha).toInt(), rInk, gInk, bInk)
                        if (simplifiedTiles) {
                            textPaint.textSize = cell * if (symbol.length > 1) 0.56f else 0.68f
                            textPaint.isFakeBoldText = true
                            drawContext.canvas.nativeCanvas.drawText(symbol, left + cell / 2f, top + cell * 0.74f, textPaint)
                        } else {
                            textPaint.textSize = cell * 0.56f
                            textPaint.isFakeBoldText = true
                            drawContext.canvas.nativeCanvas.drawText(symbol, left + cell / 2f, top + cell * 0.68f, textPaint)
                            if (points != null && cell >= 24f) {
                                textPaint.textSize = cell * 0.27f
                                textPaint.isFakeBoldText = true
                                drawContext.canvas.nativeCanvas.drawText(points.toString(), left + cell * 0.80f, top + cell * 0.89f, textPaint)
                            }
                        }
                        if (isBlankTile && !isGhost && cell >= 22f) {
                            // Subtle corner blank pip so played blank tiles are distinct even in simplified mode
                            val pipR = maxOf(2.2f, cell * 0.065f)
                            drawCircle(
                                color = Color(inkHex).copy(alpha = 0.82f * alpha),
                                radius = pipR,
                                center = Offset(left + inset + pipR * 1.9f, top + cell - inset - pipR * 1.9f)
                            )
                        }
                        // Reverse-word reading direction cue (← or ↑) on the leading tile of newly played reversed words
                        val revArrow = if (!isGhost && isLastMove) lastReversedArrows[coord] else null
                        if (revArrow != null && cell >= 20f) {
                            val pillSize = cell * 0.34f
                            val pillTopLeft = Offset(left + inset + 1f, top + inset + 1f)
                            drawRect(
                                color = BoardPalette.TileBorderLastMove.copy(alpha = alpha),
                                topLeft = pillTopLeft,
                                size = Size(pillSize, pillSize)
                            )
                            textPaint.color = android.graphics.Color.argb((255 * alpha).toInt(), 255, 255, 255)
                            textPaint.textSize = pillSize * 0.78f
                            textPaint.isFakeBoldText = true
                            drawContext.canvas.nativeCanvas.drawText(
                                revArrow,
                                pillTopLeft.x + pillSize / 2f,
                                pillTopLeft.y + pillSize * 0.76f,
                                textPaint
                            )
                        }
                        // Steal-the-Blank indicator: crisp emerald dashed ring + corner ⇄ badge when player holds the matching letter
                        if (!isGhost && draft == null && coord in stealableBlankCoords) {
                            val stealDash = PathEffect.dashPathEffect(
                                floatArrayOf(maxOf(6f, cell * 0.13f), maxOf(4f, cell * 0.08f)),
                                0f
                            )
                            drawRect(
                                color = Color(0xFF00C853),
                                topLeft = Offset(left + inset, top + inset),
                                size = Size(cell - inset * 2f, cell - inset * 2f),
                                style = Stroke(width = maxOf(3f, cell * 0.07f), pathEffect = stealDash)
                            )
                            if (cell >= 20f) {
                                val badgeSize = cell * 0.34f
                                val badgeTopLeft = Offset(left + inset + 1f, top + inset + 1f)
                                drawRect(
                                    color = Color(0xFF008A3A),
                                    topLeft = badgeTopLeft,
                                    size = Size(badgeSize, badgeSize)
                                )
                                textPaint.color = android.graphics.Color.WHITE
                                textPaint.textSize = badgeSize * 0.78f
                                textPaint.isFakeBoldText = true
                                drawContext.canvas.nativeCanvas.drawText(
                                    "⇄",
                                    badgeTopLeft.x + badgeSize / 2f,
                                    badgeTopLeft.y + badgeSize * 0.76f,
                                    textPaint
                                )
                            }
                        }
                    }
                    // Caged Words visual cage bars & lock badge (cannot be played off of!)
                    if (!isGhost && draft == null && coord in cagedCoords) {
                        val cageBarColor = if (highContrast) Color(0xFFB71C1C) else Color(0xFF37474F)
                        val barStroke = maxOf(1.8f, cell * 0.055f)
                        // Vertical iron bars flanking the letter
                        drawLine(
                            color = cageBarColor.copy(alpha = 0.85f),
                            start = Offset(left + inset + cell * 0.14f, top + inset),
                            end = Offset(left + inset + cell * 0.14f, top + cell - inset),
                            strokeWidth = barStroke
                        )
                        drawLine(
                            color = cageBarColor.copy(alpha = 0.85f),
                            start = Offset(left + cell - inset - cell * 0.14f, top + inset),
                            end = Offset(left + cell - inset - cell * 0.14f, top + cell - inset),
                            strokeWidth = barStroke
                        )
                        // Heavy crimson/iron outer cage border
                        drawRect(
                            color = Color(0xFFC62828).copy(alpha = 0.90f),
                            topLeft = Offset(left + inset, top + inset),
                            size = Size(cell - inset * 2f, cell - inset * 2f),
                            style = Stroke(width = maxOf(2.4f, cell * 0.068f))
                        )
                        if (cell >= 20f) {
                            val badgeSize = cell * 0.34f
                            val badgeTopLeft = Offset(left + inset + 1f, top + inset + 1f)
                            drawRect(
                                color = Color(0xFFC62828),
                                topLeft = badgeTopLeft,
                                size = Size(badgeSize, badgeSize)
                            )
                            textPaint.color = android.graphics.Color.WHITE
                            textPaint.textSize = badgeSize * 0.70f
                            textPaint.isFakeBoldText = true
                            drawContext.canvas.nativeCanvas.drawText(
                                "⛓",
                                badgeTopLeft.x + badgeSize / 2f,
                                badgeTopLeft.y + badgeSize * 0.76f,
                                textPaint
                            )
                        }
                    }
                } else {
                    val coachGhost = if (!isGhost) coachGhostTiles[coord] else null
                    if (coachGhost != null) {
                        val inset = maxOf(1.5f, cell * 0.045f)
                        drawRect(
                            color = Color(0xFF5C6BC0).copy(alpha = 0.84f),
                            topLeft = Offset(left + inset, top + inset),
                            size = Size(cell - inset * 2f, cell - inset * 2f)
                        )
                        val ghostDash = PathEffect.dashPathEffect(
                            floatArrayOf(maxOf(6f, cell * 0.14f), maxOf(3f, cell * 0.07f)),
                            0f
                        )
                        drawRect(
                            color = Color(0xFFFFD54F),
                            topLeft = Offset(left + inset, top + inset),
                            size = Size(cell - inset * 2f, cell - inset * 2f),
                            style = Stroke(width = maxOf(2.4f, cell * 0.06f), pathEffect = ghostDash)
                        )
                        if (cell >= 16f) {
                            textPaint.color = android.graphics.Color.WHITE
                            textPaint.textSize = cell * 0.56f
                            textPaint.isFakeBoldText = true
                            drawContext.canvas.nativeCanvas.drawText(
                                coachGhost.effectiveSymbol,
                                left + cell / 2f,
                                top + cell * 0.68f,
                                textPaint
                            )
                            if (cell >= 24f) {
                                textPaint.textSize = cell * 0.27f
                                textPaint.isFakeBoldText = true
                                drawContext.canvas.nativeCanvas.drawText(
                                    coachGhost.points.toString(),
                                    left + cell * 0.80f,
                                    top + cell * 0.89f,
                                    textPaint
                                )
                            }
                        }
                    } else if (!isGhost && coord in itemDropCoords) {
                        // Sparse Item Drop bonus square (replaces letter/word multipliers in Item Mode)
                        val dropFill = if (isDark) Color(0xFFFFB300).copy(alpha = 0.28f) else Color(0xFFFFCA28).copy(alpha = 0.34f)
                        val dropBorder = if (highContrast) Color(0xFFFF6F00) else Color(0xFFD84315)
                        drawRect(
                            color = dropFill,
                            topLeft = Offset(left + 1.5f, top + 1.5f),
                            size = Size(cell - 3f, cell - 3f)
                        )
                        val dropDash = PathEffect.dashPathEffect(
                            floatArrayOf(maxOf(5f, cell * 0.14f), maxOf(3f, cell * 0.08f)),
                            0f
                        )
                        drawRect(
                            color = dropBorder.copy(alpha = 0.90f),
                            topLeft = Offset(left + 2f, top + 2f),
                            size = Size(cell - 4f, cell - 4f),
                            style = Stroke(width = maxOf(2.0f, cell * 0.055f), pathEffect = dropDash)
                        )
                        if (cell >= 16f) {
                            textPaint.color = if (isDark) android.graphics.Color.rgb(255, 224, 130) else android.graphics.Color.rgb(191, 54, 12)
                            textPaint.textSize = cell * 0.48f
                            textPaint.isFakeBoldText = true
                            drawContext.canvas.nativeCanvas.drawText("★", left + cell / 2f, top + cell * 0.67f, textPaint)
                        }
                    } else if (bonus != BonusSquareType.NONE && cell >= 16f) {
                        if (drawBonusPatterns && !isHiddenMystery && bonus != BonusSquareType.BLOCKED) {
                            val patColor = Color.White.copy(alpha = alpha * if (highContrast) 0.72f else 0.52f)
                            val patStroke = maxOf(1.2f, cell * 0.042f)
                            val pIn = maxOf(2.2f, cell * 0.11f)
                            val dotR = maxOf(1.4f, cell * 0.055f)
                            when (bonus) {
                                BonusSquareType.TRIPLE_WORD -> {
                                    // 4 crisp corner brackets distinguish 3W purely by shape
                                    val len = cell * 0.18f
                                    drawLine(patColor, Offset(left + pIn, top + pIn), Offset(left + pIn + len, top + pIn), patStroke)
                                    drawLine(patColor, Offset(left + pIn, top + pIn), Offset(left + pIn, top + pIn + len), patStroke)
                                    drawLine(patColor, Offset(left + cell - pIn, top + pIn), Offset(left + cell - pIn - len, top + pIn), patStroke)
                                    drawLine(patColor, Offset(left + cell - pIn, top + pIn), Offset(left + cell - pIn, top + pIn + len), patStroke)
                                    drawLine(patColor, Offset(left + pIn, top + cell - pIn), Offset(left + pIn + len, top + cell - pIn), patStroke)
                                    drawLine(patColor, Offset(left + pIn, top + cell - pIn), Offset(left + pIn, top + cell - pIn - len), patStroke)
                                    drawLine(patColor, Offset(left + cell - pIn, top + cell - pIn), Offset(left + cell - pIn - len, top + cell - pIn), patStroke)
                                    drawLine(patColor, Offset(left + cell - pIn, top + cell - pIn), Offset(left + cell - pIn, top + cell - pIn - len), patStroke)
                                }
                                BonusSquareType.DOUBLE_WORD -> {
                                    // Dashed inset frame distinguishes 2W by shape
                                    val dwDash = PathEffect.dashPathEffect(floatArrayOf(maxOf(4f, cell * 0.12f), maxOf(3f, cell * 0.09f)), 0f)
                                    drawRect(
                                        color = patColor,
                                        topLeft = Offset(left + pIn, top + pIn),
                                        size = Size(cell - pIn * 2f, cell - pIn * 2f),
                                        style = Stroke(width = patStroke, pathEffect = dwDash)
                                    )
                                }
                                BonusSquareType.QUADRUPLE_LETTER -> {
                                    // Solid inner frame + 4 top-row dots distinguish 4L by shape
                                    drawRect(
                                        color = patColor,
                                        topLeft = Offset(left + pIn, top + pIn),
                                        size = Size(cell - pIn * 2f, cell - pIn * 2f),
                                        style = Stroke(width = patStroke)
                                    )
                                    val yDot = top + pIn + dotR * 1.4f
                                    for (k in 0..3) {
                                        val cx = left + cell * (0.24f + k * 0.173f)
                                        drawCircle(patColor, dotR, Offset(cx, yDot))
                                    }
                                }
                                BonusSquareType.TRIPLE_LETTER -> {
                                    // 3 crisp top-edge dots distinguish 3L by shape
                                    val yDot = top + pIn + dotR
                                    drawCircle(patColor, dotR, Offset(left + cell * 0.30f, yDot))
                                    drawCircle(patColor, dotR, Offset(left + cell * 0.50f, yDot))
                                    drawCircle(patColor, dotR, Offset(left + cell * 0.70f, yDot))
                                }
                                BonusSquareType.DOUBLE_LETTER -> {
                                    // 2 crisp top-edge dots distinguish 2L by shape
                                    val yDot = top + pIn + dotR
                                    drawCircle(patColor, dotR, Offset(left + cell * 0.38f, yDot))
                                    drawCircle(patColor, dotR, Offset(left + cell * 0.62f, yDot))
                                }
                                BonusSquareType.NONE, BonusSquareType.BLOCKED -> Unit
                            }
                        }
                        textPaint.color = android.graphics.Color.argb((255 * alpha).toInt(), 255, 255, 255)
                        textPaint.textSize = if (isHiddenMystery) cell * 0.50f else cell * 0.38f
                        textPaint.isFakeBoldText = true
                        val badgeLabel = if (isHiddenMystery) "?" else bonus.code
                        drawContext.canvas.nativeCanvas.drawText(badgeLabel, left + cell / 2f, top + cell * 0.65f, textPaint)
                    } else if (isStart && selectedCursor != coord && cell >= 16f) {
                        // Geometric origin ring on empty Start Zone squares
                        val ringColor = if (isDark) Color(0xFFFFD54F) else Color(0xFFA05200)
                        val center = Offset(left + cell / 2f, top + cell / 2f)
                        drawCircle(
                            color = ringColor,
                            radius = cell * 0.22f,
                            center = center,
                            style = Stroke(width = maxOf(1.6f, cell * 0.06f))
                        )
                        drawCircle(
                            color = ringColor,
                            radius = maxOf(1.8f, cell * 0.065f),
                            center = center
                        )
                    }
                }

                // Endangered tile overlay: clearly flag placed/draft tiles sitting on the decaying outer ring
                if (isEndangeredCell && symbol != null) {
                    val urgent = decaySecondsRemaining <= 12
                    val tileWarnColor = if (urgent) Color(0xFFFF1744) else Color(0xFFFF6D00)
                    val warnAlpha = (0.68f + decayPulse * 0.32f).coerceIn(0.55f, 1f)
                    drawRect(
                        color = tileWarnColor.copy(alpha = if (urgent) 0.20f + decayPulse * 0.14f else 0.11f),
                        topLeft = Offset(left + 1.5f, top + 1.5f),
                        size = Size(cell - 3f, cell - 3f)
                    )
                    drawRect(
                        color = tileWarnColor.copy(alpha = warnAlpha),
                        topLeft = Offset(left + 2f, top + 2f),
                        size = Size(cell - 4f, cell - 4f),
                        style = Stroke(width = maxOf(2.2f, cell * 0.07f))
                    )
                    if (cell >= 22f) {
                        val pipR = cell * 0.14f
                        val pipCenter = Offset(left + pipR * 1.15f, top + pipR * 1.15f)
                        drawCircle(color = tileWarnColor, radius = pipR, center = pipCenter)
                        textPaint.color = android.graphics.Color.WHITE
                        textPaint.textSize = pipR * 1.45f
                        textPaint.isFakeBoldText = true
                        drawContext.canvas.nativeCanvas.drawText("!", pipCenter.x, pipCenter.y + pipR * 0.48f, textPaint)
                    }
                }

                // Optional Post-Game Scoring Heatmap Overlay
                if (!isGhost && heatmapScores.isNotEmpty()) {
                    val heatVal = heatmapScores[coord] ?: 0
                    if (heatVal > 0) {
                        val intensity = (heatVal.toFloat() / maxHeatmapScore.toFloat()).coerceIn(0.15f, 1f)
                        val heatColor = when {
                            intensity >= 0.72f -> Color(0xFFD50000) // Vivid crimson hot spot
                            intensity >= 0.42f -> Color(0xFFFF6D00) // Warm orange-coral
                            else -> Color(0xFFFFC107)               // Soft gold-amber
                        }
                        drawRect(
                            color = heatColor.copy(alpha = 0.22f + intensity * 0.34f),
                            topLeft = Offset(left + 1f, top + 1f),
                            size = Size(cell - 2f, cell - 2f)
                        )
                        drawRect(
                            color = heatColor.copy(alpha = 0.75f),
                            topLeft = Offset(left + 1.5f, top + 1.5f),
                            size = Size(cell - 3f, cell - 3f),
                            style = Stroke(width = maxOf(1.8f, cell * 0.055f))
                        )
                    }
                }

                // Shifty Mode directional chevron hint on empty telegraphed cells + imminent tile slide pill + post-shift trail
                if (isOnPendingShiftLine && !previewingShift) {
                    val arrow = pendingBoardShift.direction.arrowGlyph
                    if (symbol == null && cell >= 18f) {
                        val arrowColor = if (shiftImminent) {
                            if (isDark) android.graphics.Color.argb(185, 255, 183, 77) else android.graphics.Color.argb(175, 230, 81, 0)
                        } else {
                            if (isDark) android.graphics.Color.argb(150, 77, 208, 225) else android.graphics.Color.argb(145, 0, 131, 143)
                        }
                        textPaint.color = arrowColor
                        textPaint.isFakeBoldText = true
                        if (bonus != BonusSquareType.NONE || isStart) {
                            textPaint.textSize = cell * 0.28f
                            drawContext.canvas.nativeCanvas.drawText(
                                arrow,
                                left + cell * 0.80f,
                                top + cell * 0.30f,
                                textPaint
                            )
                        } else {
                            textPaint.textSize = cell * 0.38f
                            drawContext.canvas.nativeCanvas.drawText(
                                arrow,
                                left + cell * 0.50f,
                                top + cell * 0.62f,
                                textPaint
                            )
                        }
                    } else if (symbol != null && shiftImminent && cell >= 20f) {
                        val badgeSize = cell * 0.32f
                        val badgeLeft = left + maxOf(1.5f, cell * 0.04f) + 1f
                        val badgeTop = top + cell - maxOf(1.5f, cell * 0.04f) - badgeSize - 1f
                        drawRect(
                            color = Color(0xFFE65100),
                            topLeft = Offset(badgeLeft, badgeTop),
                            size = Size(badgeSize, badgeSize)
                        )
                        textPaint.color = android.graphics.Color.WHITE
                        textPaint.textSize = badgeSize * 0.78f
                        textPaint.isFakeBoldText = true
                        drawContext.canvas.nativeCanvas.drawText(
                            arrow,
                            badgeLeft + badgeSize / 2f,
                            badgeTop + badgeSize * 0.78f,
                            textPaint
                        )
                    }
                }
                if (!isGhost && symbol != null && coord in movedShiftCoords) {
                    drawRect(
                        color = Color(0xFF00BFA5).copy(alpha = 0.92f),
                        topLeft = Offset(left + 1.5f, top + 1.5f),
                        size = Size(cell - 3f, cell - 3f),
                        style = Stroke(width = maxOf(2.4f, cell * 0.072f))
                    )
                }

                // Active Item Mode board-targeting highlight (Hotspot Seeds & Cage Breaker)
                if (!isGhost && coord in itemTargetHighlightCoords) {
                    val targetAccent = if (highContrast) Color(0xFF00E676) else Color(0xFF00C853)
                    drawRect(
                        color = targetAccent.copy(alpha = 0.24f),
                        topLeft = Offset(left + 1.5f, top + 1.5f),
                        size = Size(cell - 3f, cell - 3f)
                    )
                    drawRect(
                        color = targetAccent.copy(alpha = 0.92f),
                        topLeft = Offset(left + 2f, top + 2f),
                        size = Size(cell - 4f, cell - 4f),
                        style = Stroke(width = maxOf(2.2f, cell * 0.068f))
                    )
                }

                if (!isGhost && selectedCursor == coord) {
                    selectedSquareRect = Offset(left, top) to (bonus != BonusSquareType.NONE || symbol != null)
                }
                if (!isGhost && dragHoverCoord == coord) {
                    dragHoverRect = Offset(left, top)
                }
            }
        }

        // Pass 2: Dashed wrap seam boundary lines & Shifty Mode telegraph rail
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
        val boardLeft = originX + ghostMarginX * cell
        val boardTop = originY + ghostMarginY * cell
        val boardW = board.width * cell
        val boardH = board.height * cell
        if (pendingBoardShift != null) {
            val railStroke = if (shiftImminent) maxOf(3.0f, cell * 0.085f) else maxOf(2.2f, cell * 0.06f)
            val railDash = PathEffect.dashPathEffect(
                floatArrayOf(maxOf(8f, cell * 0.22f), maxOf(5f, cell * 0.12f)),
                0f
            )
            if (pendingBoardShift.isRing) {
                val rLeft = boardLeft + pendingBoardShift.ringMinX * cell
                val rTop = boardTop + pendingBoardShift.ringMinY * cell
                val rSpan = pendingBoardShift.ringSize * cell
                drawRect(
                    color = shiftAccentColor.copy(alpha = if (shiftImminent) 0.96f else 0.82f),
                    topLeft = Offset(rLeft + 1f, rTop + 1f),
                    size = Size(rSpan - 2f, rSpan - 2f),
                    style = Stroke(width = railStroke, pathEffect = railDash)
                )
                if (pendingBoardShift.ringSize >= 3) {
                    val innerLeft = rLeft + cell
                    val innerTop = rTop + cell
                    val innerSpan = (pendingBoardShift.ringSize - 2) * cell
                    drawRect(
                        color = shiftAccentColor.copy(alpha = if (shiftImminent) 0.78f else 0.60f),
                        topLeft = Offset(innerLeft + 1f, innerTop + 1f),
                        size = Size(innerSpan - 2f, innerSpan - 2f),
                        style = Stroke(width = railStroke * 0.85f, pathEffect = railDash)
                    )
                }
                if (cell >= 14f) {
                    val capRadius = (cell * 0.32f).coerceIn(7f, 17f)
                    val inset = capRadius * 0.9f
                    val capCenters = if (pendingBoardShift.ringSize == 2) {
                        listOf(
                            Offset(rLeft + inset, rTop + inset),
                            Offset(rLeft + rSpan - inset, rTop + rSpan - inset)
                        )
                    } else {
                        listOf(
                            Offset(rLeft + inset, rTop + inset),
                            Offset(rLeft + rSpan - inset, rTop + inset),
                            Offset(rLeft + rSpan - inset, rTop + rSpan - inset),
                            Offset(rLeft + inset, rTop + rSpan - inset)
                        )
                    }
                    for (center in capCenters) {
                        drawCircle(
                            color = shiftAccentColor,
                            radius = capRadius,
                            center = center
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.92f),
                            radius = capRadius,
                            center = center,
                            style = Stroke(width = maxOf(1.5f, capRadius * 0.14f))
                        )
                        textPaint.color = android.graphics.Color.WHITE
                        textPaint.textSize = capRadius * 1.32f
                        textPaint.isFakeBoldText = true
                        drawContext.canvas.nativeCanvas.drawText(
                            pendingBoardShift.direction.arrowGlyph,
                            center.x,
                            center.y + capRadius * 0.45f,
                            textPaint
                        )
                    }
                }
            } else {
                val laneLeft: Float
                val laneTop: Float
                val laneW: Float
                val laneH: Float
                if (pendingBoardShift.axis == Axis.HORIZONTAL) {
                    laneLeft = boardLeft
                    laneTop = boardTop + pendingBoardShift.index * cell
                    laneW = boardW
                    laneH = cell
                } else {
                    laneLeft = boardLeft + pendingBoardShift.index * cell
                    laneTop = boardTop
                    laneW = cell
                    laneH = boardH
                }
                drawRect(
                    color = shiftAccentColor.copy(alpha = if (shiftImminent) 0.95f else 0.78f),
                    topLeft = Offset(laneLeft + 1f, laneTop + 1f),
                    size = Size(laneW - 2f, laneH - 2f),
                    style = Stroke(width = railStroke, pathEffect = railDash)
                )
                // Bold end-cap directional arrow badges at both ends of the telegraphed lane
                if (cell >= 14f) {
                    val capRadius = (cell * 0.34f).coerceIn(7f, 18f)
                    val capCenters = if (pendingBoardShift.axis == Axis.HORIZONTAL) {
                        listOf(
                            Offset(laneLeft + capRadius * 0.95f, laneTop + cell / 2f),
                            Offset(laneLeft + laneW - capRadius * 0.95f, laneTop + cell / 2f)
                        )
                    } else {
                        listOf(
                            Offset(laneLeft + cell / 2f, laneTop + capRadius * 0.95f),
                            Offset(laneLeft + cell / 2f, laneTop + laneH - capRadius * 0.95f)
                        )
                    }
                    for (center in capCenters) {
                        drawCircle(
                            color = shiftAccentColor,
                            radius = capRadius,
                            center = center
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.92f),
                            radius = capRadius,
                            center = center,
                            style = Stroke(width = maxOf(1.5f, capRadius * 0.14f))
                        )
                        textPaint.color = android.graphics.Color.WHITE
                        textPaint.textSize = capRadius * 1.32f
                        textPaint.isFakeBoldText = true
                        drawContext.canvas.nativeCanvas.drawText(
                            pendingBoardShift.direction.arrowGlyph,
                            center.x,
                            center.y + capRadius * 0.45f,
                            textPaint
                        )
                    }
                }
            }
        }
        if (previewingShift) {
            drawRect(
                color = Color(0xFF7C4DFF).copy(alpha = 0.90f),
                topLeft = Offset(boardLeft, boardTop),
                size = Size(boardW, boardH),
                style = Stroke(width = maxOf(3.5f, cell * 0.09f), pathEffect = dash)
            )
        }
        if (board.topology.wrapHorizontal) {
            drawLine(BoardPalette.WrapSeamLine, Offset(boardLeft, boardTop), Offset(boardLeft, boardTop + boardH), maxOf(3.5f, cell * 0.08f), pathEffect = dash)
            drawLine(BoardPalette.WrapSeamLine, Offset(boardLeft + boardW, boardTop), Offset(boardLeft + boardW, boardTop + boardH), maxOf(3.5f, cell * 0.08f), pathEffect = dash)
        }
        if (board.topology.wrapVertical) {
            drawLine(BoardPalette.WrapSeamLine, Offset(boardLeft, boardTop), Offset(boardLeft + boardW, boardTop), maxOf(3.5f, cell * 0.08f), pathEffect = dash)
            drawLine(BoardPalette.WrapSeamLine, Offset(boardLeft, boardTop + boardH), Offset(boardLeft + boardW, boardTop + boardH), maxOf(3.5f, cell * 0.08f), pathEffect = dash)
        }

        // Pass 2b: Hard Mode Decay perimeter danger frame + draining fuse bar directly on the active board rim
        if (decayActive && decayDangerRingCoords.isNotEmpty()) {
            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            for (c in decayDangerRingCoords) {
                if (c.x < minX) minX = c.x
                if (c.x > maxX) maxX = c.x
                if (c.y < minY) minY = c.y
                if (c.y > maxY) maxY = c.y
            }
            if (minX <= maxX && minY <= maxY) {
                val rLeft = originX + (minX + ghostMarginX) * cell
                val rTop = originY + (minY + ghostMarginY) * cell
                val rW = (maxX - minX + 1) * cell
                val rH = (maxY - minY + 1) * cell
                val urgent = decaySecondsRemaining <= 12
                val rimColor = when {
                    decaySecondsRemaining <= 10 -> Color(0xFFFF1744)
                    decaySecondsRemaining <= 20 -> Color(0xFFFF5722)
                    else -> Color(0xFFFF9100)
                }
                val frameStroke = maxOf(3.5f, cell * 0.085f)
                val decayDash = PathEffect.dashPathEffect(floatArrayOf(maxOf(10f, cell * 0.24f), maxOf(6f, cell * 0.14f)), 0f)

                // Dark contrast backing + pulsing dashed danger border along the outer rim of the active ring
                drawRect(
                    color = Color(0xFF1A0707).copy(alpha = 0.72f),
                    topLeft = Offset(rLeft, rTop),
                    size = Size(rW, rH),
                    style = Stroke(width = frameStroke * 1.35f)
                )
                drawRect(
                    color = rimColor.copy(alpha = (0.72f + decayPulse * 0.28f).coerceIn(0.65f, 1f)),
                    topLeft = Offset(rLeft, rTop),
                    size = Size(rW, rH),
                    style = Stroke(width = frameStroke, pathEffect = decayDash)
                )

                // Inner dotted line separating the doomed outer ring from the safe inner sanctuary
                if (maxX - minX >= 2 && maxY - minY >= 2) {
                    val innerDash = PathEffect.dashPathEffect(floatArrayOf(maxOf(6f, cell * 0.14f), maxOf(6f, cell * 0.14f)), 0f)
                    drawRect(
                        color = rimColor.copy(alpha = 0.62f + decayPulse * 0.25f),
                        topLeft = Offset(rLeft + cell, rTop + cell),
                        size = Size(rW - cell * 2f, rH - cell * 2f),
                        style = Stroke(width = maxOf(2f, cell * 0.048f), pathEffect = innerDash)
                    )
                }

                // Live burning fuse progress bar draining along the top edge of the active ring
                val fuseFraction = (decaySecondsRemaining.toFloat() / decayResetSeconds.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                val fuseH = maxOf(4.5f, cell * 0.10f)
                drawRect(
                    color = Color(0xFF2B0909).copy(alpha = 0.85f),
                    topLeft = Offset(rLeft, rTop),
                    size = Size(rW, fuseH)
                )
                drawRect(
                    color = rimColor,
                    topLeft = Offset(rLeft, rTop),
                    size = Size(rW * fuseFraction, fuseH)
                )

                // Compact live on-board countdown badge centered on the top rim of the active ring
                if (cell >= 16f && rW >= 96f) {
                    val inGrace = decayGraceSecondsRemaining > 0
                    val pillH = maxOf(18f, minOf(cell * 0.42f, 28f))
                    val pillText = when {
                        inGrace -> res.getString(R.string.decay_badge_grace, decayGraceSecondsRemaining)
                        urgent -> res.getString(R.string.decay_badge_urgent, decaySecondsRemaining)
                        else -> res.getString(R.string.decay_badge_regular, decaySecondsRemaining)
                    }
                    textPaint.textSize = pillH * 0.64f
                    textPaint.isFakeBoldText = true
                    val textW = textPaint.measureText(pillText)
                    val pillW = (textW + pillH * 0.9f).coerceAtMost(rW - 8f)
                    val pillLeft = rLeft + (rW - pillW) / 2f
                    val pillTop = rTop + fuseH + 2f
                    drawRoundRect(
                        color = when {
                            inGrace -> Color(0xFF006064).copy(alpha = 0.94f)
                            urgent -> Color(0xFFD50000)
                            else -> Color(0xFF2B1208).copy(alpha = 0.90f)
                        },
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(pillH / 2f, pillH / 2f)
                    )
                    drawRoundRect(
                        color = if (inGrace) Color(0xFF4DD0E1) else rimColor,
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(pillH / 2f, pillH / 2f),
                        style = Stroke(width = 1.8f)
                    )
                    textPaint.color = android.graphics.Color.WHITE
                    drawContext.canvas.nativeCanvas.drawText(
                        pillText,
                        pillLeft + pillW / 2f,
                        pillTop + pillH * 0.72f,
                        textPaint
                    )
                }
            }
        }

        // Pass 3 (Topmost Overlay): Unmistakable High-Visibility Selected Square Spotlight
        // Scales proportionally with `cell` so it stays bold and thick even at 4x–8x zoom!
        selectedSquareRect?.let { (topLeft, hasContentUnderneath) ->
            val left = topLeft.x
            val top = topLeft.y
            val outerStroke = maxOf(8f, cell * if (highContrast) 0.19f else 0.15f)
            val innerStroke = maxOf(4.5f, outerStroke * 0.54f)

            // 1. Luminous spotlight tint on empty squares so the whole cell pops immediately
            if (!hasContentUnderneath) {
                drawRect(
                    color = BoardPalette.CursorInnerRing.copy(alpha = if (highContrast) 0.42f else 0.34f),
                    topLeft = Offset(left + 1f, top + 1f),
                    size = Size(cell - 2f, cell - 2f)
                )
            }

            // 2. Thick solid black outer halo ring (guaranteed high contrast on ivory, gold, dark, red, blue, teal, plum)
            drawRect(
                color = BoardPalette.CursorOuterRing,
                topLeft = Offset(left - outerStroke * 0.12f, top - outerStroke * 0.12f),
                size = Size(cell + outerStroke * 0.24f, cell + outerStroke * 0.24f),
                style = Stroke(width = outerStroke)
            )

            // 3. Thick vivid yellow inner ring centered inside the black halo (17.4:1 contrast vs black!)
            drawRect(
                color = BoardPalette.CursorInnerRing,
                topLeft = Offset(left - outerStroke * 0.12f, top - outerStroke * 0.12f),
                size = Size(cell + outerStroke * 0.24f, cell + outerStroke * 0.24f),
                style = Stroke(width = innerStroke)
            )

            // 4. Bold inner corner brackets for spatial anchoring when zoomed far in
            if (cell >= 76f) {
                val bracketLen = cell * 0.22f
                val bInset = outerStroke * 0.7f
                val bWidth = maxOf(3.5f, cell * 0.06f)
                val x0 = left + bInset
                val y0 = top + bInset
                val x1 = left + cell - bInset
                val y1 = top + cell - bInset
                drawLine(BoardPalette.CursorOuterRing, Offset(x0, y0), Offset(x0 + bracketLen, y0), bWidth, StrokeCap.Square)
                drawLine(BoardPalette.CursorOuterRing, Offset(x0, y0), Offset(x0, y0 + bracketLen), bWidth, StrokeCap.Square)
                drawLine(BoardPalette.CursorOuterRing, Offset(x1, y0), Offset(x1 - bracketLen, y0), bWidth, StrokeCap.Square)
                drawLine(BoardPalette.CursorOuterRing, Offset(x1, y0), Offset(x1, y0 + bracketLen), bWidth, StrokeCap.Square)
                drawLine(BoardPalette.CursorOuterRing, Offset(x0, y1), Offset(x0 + bracketLen, y1), bWidth, StrokeCap.Square)
                drawLine(BoardPalette.CursorOuterRing, Offset(x0, y1), Offset(x0, y1 - bracketLen), bWidth, StrokeCap.Square)
                drawLine(BoardPalette.CursorOuterRing, Offset(x1, y1), Offset(x1 - bracketLen, y1), bWidth, StrokeCap.Square)
                drawLine(BoardPalette.CursorOuterRing, Offset(x1, y1), Offset(x1, y1 - bracketLen), bWidth, StrokeCap.Square)
            }

            // 5. High-contrast circular Direction Badge (black circle + vivid yellow arrow)
            // Centered on plain empty squares, or tucked in top-right corner on Bonus Squares so the bonus label stays visible!
            if (cell >= 22f) {
                val badgeRadius = if (hasContentUnderneath) cell * 0.21f else cell * 0.29f
                val badgeCenter = if (hasContentUnderneath) {
                    Offset(left + cell - badgeRadius * 1.15f, top + badgeRadius * 1.15f)
                } else {
                    Offset(left + cell / 2f, top + cell / 2f)
                }
                drawCircle(
                    color = BoardPalette.CursorBadgeBg,
                    radius = badgeRadius,
                    center = badgeCenter
                )
                drawCircle(
                    color = BoardPalette.CursorInnerRing,
                    radius = badgeRadius,
                    center = badgeCenter,
                    style = Stroke(width = maxOf(2f, badgeRadius * 0.16f))
                )
                textPaint.color = android.graphics.Color.rgb(255, 234, 0)
                textPaint.textSize = badgeRadius * 1.38f
                textPaint.isFakeBoldText = true
                val arrowGlyph = when {
                    cursorAxis == Axis.HORIZONTAL && cursorStepDir < 0 -> "←"
                    cursorAxis == Axis.HORIZONTAL -> "→"
                    cursorStepDir < 0 -> "↑"
                    else -> "↓"
                }
                drawContext.canvas.nativeCanvas.drawText(
                    arrowGlyph,
                    badgeCenter.x,
                    badgeCenter.y + badgeRadius * 0.46f,
                    textPaint
                )
            }
        }

        // Pass 4 (Drag-and-Drop Hover Target): Full row & column crosshair guide beams + vivid unobstructed target square
        dragHoverRect?.let { topLeft ->
            val left = topLeft.x
            val top = topLeft.y
            val outerW = maxOf(10f, cell * 0.20f)
            val innerW = maxOf(5.5f, outerW * 0.56f)
            val accent = if (dragHoverValid) Color(0xFF00E676) else Color(0xFFFF1744)

            // 1. Subtle full-row and full-column crosshair guide beams intersecting on the exact target square
            drawRect(
                color = accent.copy(alpha = 0.14f),
                topLeft = Offset(boardLeft, top),
                size = Size(boardW, cell)
            )
            drawRect(
                color = accent.copy(alpha = 0.14f),
                topLeft = Offset(left, boardTop),
                size = Size(cell, boardH)
            )

            // 2. Crisp high-contrast target square fill (solid pale mint if open, translucent crimson if blocked)
            drawRect(
                color = if (dragHoverValid) Color(0xFFD9FFE6) else accent.copy(alpha = 0.45f),
                topLeft = Offset(left + 1f, top + 1f),
                size = Size(cell - 2f, cell - 2f)
            )

            // 3. Thick black outer halo + vivid emerald/red inner ring
            drawRect(
                color = BoardPalette.CursorOuterRing,
                topLeft = Offset(left - outerW * 0.12f, top - outerW * 0.12f),
                size = Size(cell + outerW * 0.24f, cell + outerW * 0.24f),
                style = Stroke(width = outerW)
            )
            drawRect(
                color = accent,
                topLeft = Offset(left - outerW * 0.12f, top - outerW * 0.12f),
                size = Size(cell + outerW * 0.24f, cell + outerW * 0.24f),
                style = Stroke(width = innerW)
            )

            // 4. Crisp letter preview inside the target square itself
            if (dragHoverValid && dragHoverSymbol != null && cell >= 16f) {
                textPaint.color = android.graphics.Color.rgb(17, 17, 17)
                textPaint.textSize = cell * 0.60f
                textPaint.isFakeBoldText = true
                drawContext.canvas.nativeCanvas.drawText(dragHoverSymbol, left + cell / 2f, top + cell * 0.70f, textPaint)
            }
        }

        // Pass 4: Pinned A-Z / 1-N Board Coordinate Ruler Overlay (never shifts tap/drag hit targets)
        if (showBoardCoordinates && cell >= 12f) {
            val rulerThickness = (cell * 0.44f).coerceIn(14f, 24f)
            val pillBg = if (isDark || highContrast) Color(0xD90E1117) else Color(0xE0F5F2EB)
            val pillTextArgb = if (isDark || highContrast) android.graphics.Color.WHITE else android.graphics.Color.rgb(20, 20, 20)
            val labelSize = (rulerThickness * 0.64f).coerceIn(9f, 15f)
            textPaint.color = pillTextArgb
            textPaint.textSize = labelSize
            textPaint.isFakeBoldText = true

            // Top column headers (A, B, C...)
            val startCol = maxOf(0, minDrawCol)
            val endCol = minOf(board.width - 1, maxDrawCol)
            val topY = maxOf(0f, boardTop)
            val colBandLeft = maxOf(0f, boardLeft)
            val colBandRight = minOf(size.width, boardLeft + boardW)
            if (colBandRight > colBandLeft) {
                drawRect(
                    color = pillBg,
                    topLeft = Offset(colBandLeft, topY),
                    size = Size(colBandRight - colBandLeft, rulerThickness)
                )
                for (c in startCol..endCol) {
                    val cx = boardLeft + (c + 0.5f) * cell
                    if (cx in (colBandLeft + rulerThickness * 0.4f)..(colBandRight - 4f)) {
                        drawContext.canvas.nativeCanvas.drawText(
                            boardColumnLabel(c),
                            cx,
                            topY + rulerThickness * 0.76f,
                            textPaint
                        )
                    }
                }
            }

            // Left row numbers (1, 2, 3...)
            val startRow = maxOf(0, minDrawRow)
            val endRow = minOf(board.height - 1, maxDrawRow)
            val leftX = maxOf(0f, boardLeft)
            val rowBandTop = maxOf(topY + rulerThickness, boardTop + rulerThickness)
            val rowBandBottom = minOf(size.height, boardTop + boardH)
            if (rowBandBottom > rowBandTop) {
                drawRect(
                    color = pillBg,
                    topLeft = Offset(leftX, rowBandTop),
                    size = Size(rulerThickness, rowBandBottom - rowBandTop)
                )
                for (r in startRow..endRow) {
                    val cy = boardTop + (r + 0.5f) * cell
                    // A row whose center sits under the column ruler but whose lower part is
                    // still visible keeps its label, nudged down into the row band, as long as
                    // that leaves room before the next row's label.
                    val minLabelY = rowBandTop + labelSize * 0.5f
                    val rowBottom = boardTop + (r + 1) * cell
                    val labelY = when {
                        cy >= minLabelY -> cy
                        rowBottom >= minLabelY + labelSize * 0.35f &&
                            (cy + cell) - minLabelY >= labelSize * 1.1f -> minLabelY
                        else -> Float.NaN
                    }
                    if (!labelY.isNaN() && labelY <= rowBandBottom - 2f) {
                        drawContext.canvas.nativeCanvas.drawText(
                            (r + 1).toString(),
                            leftX + rulerThickness * 0.5f,
                            labelY + labelSize * 0.35f,
                            textPaint
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoardMinimap(
    board: Board,
    draftCoords: Set<Coord>,
    modifier: Modifier = Modifier
) {
    val mapDesc = tr(R.string.match_a11y_board_overview)
    Surface(
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 6.dp,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.semantics { contentDescription = mapDesc }
    ) {
        Canvas(Modifier.fillMaxSize().padding(4.dp)) {
            val cellW = size.width / board.width
            val cellH = size.height / board.height
            for (c in board.startZone.squares()) {
                drawRect(BoardPalette.StartZoneBorder, Offset(c.x * cellW, c.y * cellH), Size(maxOf(2f, cellW), maxOf(2f, cellH)))
            }
            for (c in board.placedTiles.keys) {
                drawRect(Color(0xFF00527A), Offset(c.x * cellW, c.y * cellH), Size(maxOf(2f, cellW), maxOf(2f, cellH)))
            }
            for (c in draftCoords) {
                drawRect(BoardPalette.CursorInnerRing, Offset(c.x * cellW, c.y * cellH), Size(maxOf(3f, cellW), maxOf(3f, cellH)))
            }
        }
    }
}

