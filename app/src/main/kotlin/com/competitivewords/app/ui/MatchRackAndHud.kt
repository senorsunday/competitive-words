package com.competitivewords.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.Tile
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact floating live-score pill anchored right beside the last placed draft tile on the board.
 * Keeps the player's eyes on the board while arranging letters.
 */
@Composable
internal fun MatchFloatingScoreBadge(
    board: Board,
    boardBoundsInRoot: Rect?,
    scale: Float,
    pan: Offset,
    anchorCoord: Coord?,
    livePreview: MatchEngine.MovePreviewResult?,
    highContrast: Boolean,
    visible: Boolean,
    onClick: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    val bounds = boardBoundsInRoot
    val center = if (visible && anchorCoord != null && bounds != null && bounds.width > 0f && bounds.height > 0f) {
        BoardCoordinateMapper.squareCenterOnCanvas(
            board = board,
            canvasWidth = bounds.width,
            canvasHeight = bounds.height,
            scale = scale,
            panX = pan.x,
            panY = pan.y,
            coord = anchorCoord
        )
    } else null

    val isValid = livePreview is MatchEngine.MovePreviewResult.Valid
    val score = (livePreview as? MatchEngine.MovePreviewResult.Valid)?.totalScore
    val pillW = with(density) { 86.dp.toPx() }
    val pillH = with(density) { 30.dp.toPx() }
    val marginPx = with(density) { 8.dp.toPx() }

    val reduceMotion = LocalAccessibilitySettings.current.reduceMotion
    AnimatedVisibility(
        visible = visible && center != null && livePreview != null,
        // Pin to the physical top-left: the badge uses an absolute offset, and the board's Box would
        // otherwise place this root at its right edge in RTL.
        modifier = Modifier.fillMaxSize().wrapContentSize(AbsoluteAlignment.TopLeft),
        enter = if (reduceMotion) {
            EnterTransition.None
        } else {
            fadeIn() + scaleIn(
                initialScale = 0.72f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
            )
        },
        exit = if (reduceMotion) ExitTransition.None else fadeOut() + scaleOut(targetScale = 0.8f)
    ) {
        if (center != null && bounds != null && livePreview != null) {
            val rawX = center.first + with(density) { 14.dp.toPx() }
            val rawY = center.second - pillH - with(density) { 10.dp.toPx() }
            val clampedX = rawX.coerceIn(marginPx, (bounds.width - pillW - marginPx).coerceAtLeast(marginPx))
            val clampedY = rawY.coerceIn(marginPx, (bounds.height - pillH - with(density) { 64.dp.toPx() }).coerceAtLeast(marginPx))

            val bgColor = when (livePreview) {
                is MatchEngine.MovePreviewResult.Valid -> BoardPalette.validBadgeBg(highContrast)
                is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> BoardPalette.warningBadgeBg(highContrast)
                is MatchEngine.MovePreviewResult.Invalid -> BoardPalette.errorBadgeBg(highContrast)
            }
            val badgeText = when {
                isValid && score != null -> "+$score"
                livePreview is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> "?"
                else -> "!"
            }

            Surface(
                color = bgColor,
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 6.dp,
                border = BorderStroke(1.5.dp, Color.White),
                modifier = Modifier
                    .absoluteOffset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
                    .clip(RoundedCornerShape(16.dp))
                    .then(
                        if (isValid && onClick != null) Modifier.clickable(onClick = onClick) else Modifier
                    )
                    .testTag("board_floating_score_badge")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (isValid) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    } else {
                        Icon(
                            AppIcons.ErrorOutline,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = badgeText,
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

/**
 * Modularized bottom rack, spring-animated tile tray, board toolbar, and turn action controls
 * extracted from MatchScreen.kt for maintainability and tactile tabletop polish.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun MatchRackAndActionsPanel(
    match: MatchState,
    uiState: AppUiState,
    viewModel: AppViewModel,
    accessibility: AccessibilitySettings,
    highContrast: Boolean,
    isLocalTurn: Boolean,
    activeRack: List<Tile>,
    tileDp: Dp,
    useFlowRack: Boolean,
    scale: Float,
    defaultScale: Float,
    pan: Offset,
    lastPlayCenterCoord: Coord?,
    swapMode: Boolean,
    selectedSwapIds: Set<Int>,
    draggedTile: Tile?,
    rackReorderTargetTileId: Int?,
    rackTileBounds: MutableMap<Int, Rect>,
    onRackBoundsChanged: (Rect) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onResetZoom: () -> Unit,
    onFocusLastPlay: (Coord) -> Unit,
    onSetSwapMode: (Boolean) -> Unit,
    onSetSelectedSwapIds: (Set<Int>) -> Unit,
    onShowPassConfirm: () -> Unit,
    onStartTileDrag: (Tile, Offset) -> Unit,
    onUpdateTileDrag: (Offset) -> Unit,
    onFinishTileDrag: (Offset) -> Unit,
    onCancelTileDrag: () -> Unit,
    onHapticTick: () -> Unit,
    onHapticConfirm: () -> Unit,
    onHapticReject: () -> Unit,
    onShowSummary: () -> Unit,
    onReplaySameTiles: () -> Unit,
    onRematch: () -> Unit,
    onBackToLobby: (() -> Unit)? = null,
    onExitToHome: () -> Unit,
    onPlayConfirmVisibleChanged: (Boolean) -> Unit = {}
) {
    val res = LocalAppResources.current
    val board = match.board
    var shufflePulseCount by remember { mutableIntStateOf(0) }
    val animatedShuffleScale by animateFloatAsState(
        targetValue = if (!accessibility.reduceMotion && shufflePulseCount % 2 == 1) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "rack_shuffle_spring"
    )
    val shuffleScale = if (accessibility.reduceMotion) 1f else animatedShuffleScale
    LaunchedEffect(shufflePulseCount, accessibility.reduceMotion) {
        if (!accessibility.reduceMotion && shufflePulseCount % 2 == 1) {
            kotlinx.coroutines.delay(130L)
            shufflePulseCount++
        }
    }
    var showPlayConfirmDialog by remember { mutableStateOf(false) }
    var showSwapConfirmDialog by remember { mutableStateOf(false) }
    // If the previewed play stops being valid (e.g. the turn expired), drop the confirmation so
    // the effect below reports it closed and the clock resumes.
    val hasValidPreview = uiState.livePreview is MatchEngine.MovePreviewResult.Valid
    LaunchedEffect(hasValidPreview) {
        if (!hasValidPreview) showPlayConfirmDialog = false
    }
    LaunchedEffect(showPlayConfirmDialog, showSwapConfirmDialog) {
        onPlayConfirmVisibleChanged(showPlayConfirmDialog || showSwapConfirmDialog)
    }
    DisposableEffect(Unit) {
        onDispose { onPlayConfirmVisibleChanged(false) }
    }

    if (showSwapConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showSwapConfirmDialog = false },
            modifier = Modifier.testTag("match_confirm_swap_dialog"),
            title = { Text(tr(R.string.a11y_confirm_swap_title), fontWeight = FontWeight.Bold) },
            text = { Text(tr(R.string.a11y_confirm_swap_body, selectedSwapIds.size)) },
            confirmButton = {
                Button(
                    onClick = {
                        showSwapConfirmDialog = false
                        onHapticConfirm()
                        viewModel.swapAllOrSelectedTiles(selectedSwapIds.toList())
                        onSetSwapMode(false)
                        onSetSelectedSwapIds(emptySet())
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("match_confirm_swap_ok")
                ) {
                    Text(tr(R.string.match_btn_swap_count, selectedSwapIds.size))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSwapConfirmDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.action_cancel))
                }
            }
        )
    }

    if (match.status == MatchStatus.FINISHED) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(tr(R.string.match_game_finished), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(AppLocalization.matchEndReason(res, match), style = MaterialTheme.typography.bodyMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (viewModel.canReplayCurrentMatchWithSameTiles()) {
                        OutlinedButton(
                            onClick = onReplaySameTiles,
                            modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 52.dp)
                        ) {
                            Icon(AppIcons.Replay, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.replay_same_tiles_btn))
                        }
                    }
                    if (viewModel.canRematch(match)) {
                        Button(
                            onClick = onRematch,
                            modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 52.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.match_btn_rematch))
                        }
                    }
                    FilledTonalButton(
                        onClick = onShowSummary,
                        modifier = Modifier.defaultMinSize(minWidth = 130.dp, minHeight = 52.dp)
                    ) {
                        Icon(AppIcons.EmojiEvents, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.match_summary_view_btn))
                    }
                    if (onBackToLobby != null) BackToLobbyButton(onBackToLobby)
                    OutlinedButton(
                        onClick = onExitToHome,
                        modifier = Modifier.defaultMinSize(minWidth = 130.dp, minHeight = 52.dp)
                    ) { Text(tr(R.string.match_return_home)) }
                }
            }
        }
    } else if (uiState.handoffSeatName != null) {
        Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    tr(R.string.match_handoff_hidden, uiState.handoffSeatName),
                    style = MaterialTheme.typography.titleSmall
                )
            }
        }
    } else {
        val validPreview = uiState.livePreview as? MatchEngine.MovePreviewResult.Valid
        val validScore = validPreview?.totalScore
        val isZoomedOrPanned = abs(scale - defaultScale) > 0.08f || pan != Offset.Zero
        val useReflowActionButtons = accessibility.fontScaleMultiplier >= 1.5f
        val requestPlayWord: () -> Unit = {
            if (validScore != null) {
                if (accessibility.confirmBeforePlay) {
                    onHapticTick()
                    showPlayConfirmDialog = true
                } else {
                    onHapticConfirm()
                    viewModel.submitDraftPlay()
                }
            } else {
                onHapticReject()
                viewModel.submitDraftPlay()
            }
        }

        if (showPlayConfirmDialog && validPreview != null) {
            val wordsText = validPreview.formedWords.joinToString(" + ") { it.displayLabel() }
            AlertDialog(
                onDismissRequest = { showPlayConfirmDialog = false },
                title = { Text(tr(R.string.match_confirm_play_title)) },
                text = {
                    Text(
                        tr(R.string.match_confirm_play_body, wordsText, validPreview.totalScore),
                        style = MaterialTheme.typography.bodyLarge
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showPlayConfirmDialog = false
                            onHapticConfirm()
                            viewModel.submitDraftPlay()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("match_confirm_play_submit_btn")
                    ) {
                        Text(tr(R.string.match_confirm_play_confirm))
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showPlayConfirmDialog = false },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("match_confirm_play_review_btn")
                    ) {
                        Text(tr(R.string.match_confirm_play_review))
                    }
                }
            )
        }

        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (accessibility.showZoomControls || lastPlayCenterCoord != null || uiState.selectedCursor != null || activeRack.size > 1) {
                    BoardControlsBar(
                        scale = scale,
                        showZoomControls = accessibility.showZoomControls,
                        isZoomedOrPanned = isZoomedOrPanned,
                        onZoomIn = onZoomIn,
                        onZoomOut = onZoomOut,
                        onResetZoom = onResetZoom,
                        onFocusLastPlay = lastPlayCenterCoord?.let { focusCoord ->
                            {
                                onHapticTick()
                                onFocusLastPlay(focusCoord)
                            }
                        },
                        onShuffleRack = if (!swapMode && activeRack.size > 1) ({
                            onHapticTick()
                            shufflePulseCount++
                            viewModel.shuffleActiveRack()
                        }) else null,
                        rackSortLabel = AppLocalization.rackSortLabel(res, uiState.rackSortMode),
                        onCycleRackSort = if (!swapMode && activeRack.size > 1) ({
                            onHapticTick()
                            shufflePulseCount++
                            viewModel.cycleRackSort()
                        }) else null,
                        cursorAxis = if (!swapMode && uiState.selectedCursor != null) uiState.cursorAxis else null,
                        cursorStepDir = uiState.cursorStepDir,
                        highContrast = highContrast,
                        onToggleDirection = { viewModel.toggleCursorDirection() }
                    )
                }

                if (!isLocalTurn) {
                    Text(
                        tr(R.string.match_waiting_turn, match.activePlayerSeat.displayName),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (swapMode) {
                    Text(
                        tr(R.string.match_swap_instructions),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (accessibility.tapTileFirstMode && !accessibility.distractionFreeHud) {
                    val selectedTile = activeRack.firstOrNull { it.id == uiState.selectedRackTileId }
                    val tapHintText = if (selectedTile != null) {
                        val sym = if (selectedTile.isBlank) tr(R.string.label_blank) else selectedTile.symbol
                        tr(R.string.a11y_tap_tile_first_selected_hint, sym)
                    } else {
                        tr(R.string.a11y_tap_tile_first_idle_hint)
                    }
                    Text(
                        tapHintText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selectedTile != null) FontWeight.Bold else FontWeight.Medium,
                        color = if (selectedTile != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("tap_tile_first_hint")
                    )
                } else if (accessibility.showStepHints && !accessibility.distractionFreeHud && uiState.draftPlacements.isEmpty()) {
                    val hintText = when {
                        uiState.selectedCursor == null && board.placedTiles.isEmpty() ->
                            if (accessibility.enableDragAndDrop) tr(R.string.match_hint_start_drag)
                            else tr(R.string.match_hint_start_tap)
                        uiState.selectedCursor == null ->
                            if (accessibility.enableDragAndDrop) tr(R.string.match_hint_any_drag)
                            else tr(R.string.match_hint_any_tap)
                        else ->
                            if (accessibility.enableDragAndDrop) tr(R.string.match_hint_cursor_drag)
                            else tr(R.string.match_hint_cursor_tap)
                    }
                    Text(
                        hintText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                @Composable
                fun RackTileButton(tile: Tile, sizeDp: Dp, allowHorizontalScrollYield: Boolean) {
                    val chosenForSwap = tile.id in selectedSwapIds
                    val chosenForTapPlace = !swapMode && accessibility.tapTileFirstMode && uiState.selectedRackTileId == tile.id
                    val isBeingDragged = draggedTile?.id == tile.id
                    val isReorderTarget = rackReorderTargetTileId == tile.id
                    var tileOriginInRoot by remember { mutableStateOf(Offset.Zero) }
                    var appeared by remember(tile.id) { mutableStateOf(false) }
                    LaunchedEffect(tile.id) { appeared = true }
                    val animatedTilePopScale by animateFloatAsState(
                        targetValue = when {
                            accessibility.reduceMotion -> 1f
                            !appeared -> 0.82f
                            chosenForSwap || chosenForTapPlace -> 1.08f
                            isReorderTarget -> 1.06f
                            else -> shuffleScale
                        },
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "rack_tile_pop_${tile.id}"
                    )
                    val tilePopScale = if (accessibility.reduceMotion) 1f else animatedTilePopScale

                    val swapSuffix = when {
                        chosenForSwap -> tr(R.string.match_a11y_selected_swap)
                        chosenForTapPlace -> ", " + tr(R.string.a11y_tap_tile_selected_state)
                        else -> ""
                    }
                    val tileDescription = (if (tile.isBlank) {
                        tr(R.string.match_a11y_blank_tile)
                    } else {
                        tr(R.string.match_a11y_letter_tile, tile.symbol, tile.points)
                    }) + swapSuffix
                    val tileDragDesc = tr(R.string.match_a11y_tile_drag_hint, tileDescription)
                    val placeTileLabel = tr(R.string.match_a11y_place_tile)
                    val allowDrag = accessibility.enableDragAndDrop && !swapMode && !accessibility.tapTileFirstMode
                    val handleTileTap: () -> Unit = {
                        onHapticTick()
                        if (swapMode) {
                            if (chosenForSwap) {
                                onSetSelectedSwapIds(selectedSwapIds - tile.id)
                            } else if (selectedSwapIds.size < match.remainingBagCount && viewModel.canPickTileForSwap(tile.id)) {
                                onSetSelectedSwapIds(selectedSwapIds + tile.id)
                            }
                        } else if (accessibility.tapTileFirstMode) {
                            viewModel.selectRackTileForTap(tile.id)
                        } else {
                            viewModel.placeRackTileAtCursor(tile)
                        }
                    }
                    val interactionModifier = if (allowDrag) {
                        Modifier
                            .onGloballyPositioned { coords ->
                                tileOriginInRoot = coords.positionInRoot()
                                rackTileBounds[tile.id] = coords.boundsInRoot()
                            }
                            .semantics {
                                contentDescription = tileDragDesc
                                onClick(label = placeTileLabel) {
                                    handleTileTap()
                                    true
                                }
                            }
                            .pointerInput(tile.id, allowHorizontalScrollYield, allowDrag) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val pointerId = down.id
                                    val startPos = down.position
                                    val slop = viewConfiguration.touchSlop
                                    val downTimeMs = System.currentTimeMillis()
                                    var draggingThis = false
                                    var yieldedToScroll = false
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                            if (!change.pressed) {
                                                if (draggingThis) {
                                                    change.consume()
                                                    draggingThis = false
                                                    onFinishTileDrag(tileOriginInRoot + change.position)
                                                } else if (!yieldedToScroll) {
                                                    change.consume()
                                                    handleTileTap()
                                                }
                                                break
                                            }
                                            val totalDelta = change.position - startPos
                                            if (!draggingThis && !yieldedToScroll) {
                                                val dist = totalDelta.getDistance()
                                                val heldLongEnough = (System.currentTimeMillis() - downTimeMs) >= 200L
                                                if (dist >= slop || heldLongEnough) {
                                                    val horizontalSwipe = allowHorizontalScrollYield &&
                                                        !heldLongEnough &&
                                                        abs(totalDelta.x) > abs(totalDelta.y) * 1.45f &&
                                                        totalDelta.y > -slop * 0.6f
                                                    if (horizontalSwipe) {
                                                        yieldedToScroll = true
                                                    } else {
                                                        draggingThis = true
                                                        change.consume()
                                                        onHapticTick()
                                                        onStartTileDrag(tile, tileOriginInRoot + change.position)
                                                    }
                                                }
                                            } else if (draggingThis) {
                                                change.consume()
                                                onUpdateTileDrag(tileOriginInRoot + change.position)
                                            }
                                        }
                                    } finally {
                                        if (draggingThis) {
                                            onCancelTileDrag()
                                        }
                                    }
                                }
                            }
                    } else {
                        Modifier
                            .semantics { contentDescription = tileDescription }
                            .clickable(onClick = handleTileTap)
                    }

                    val letterSp = (sizeDp.value * 0.41f).coerceIn(18f, 28f).sp
                    val pointsSp = (sizeDp.value * 0.22f).coerceIn(10f, 15f).sp
                    val tileTheme = accessibility.tileTheme
                    val tileInkColor = when {
                        chosenForSwap -> MaterialTheme.colorScheme.onTertiaryContainer
                        chosenForTapPlace || isReorderTarget -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> BoardPalette.tileTextColor(tileTheme)
                    }

                    Surface(
                        color = when {
                            chosenForSwap -> MaterialTheme.colorScheme.tertiaryContainer
                            chosenForTapPlace || isReorderTarget -> MaterialTheme.colorScheme.primaryContainer
                            else -> BoardPalette.tileFaceColor(tileTheme)
                        },
                        shape = RoundedCornerShape(10.dp),
                        shadowElevation = if (chosenForSwap || chosenForTapPlace || isReorderTarget) 6.dp else 2.dp,
                        border = BorderStroke(
                            width = if (chosenForSwap || chosenForTapPlace || isReorderTarget || highContrast) 3.dp else 2.dp,
                            color = when {
                                chosenForTapPlace || isReorderTarget -> MaterialTheme.colorScheme.primary
                                chosenForSwap -> MaterialTheme.colorScheme.tertiary
                                else -> BoardPalette.tileBorderColor(tileTheme)
                            }
                        ),
                        modifier = Modifier
                            .size(sizeDp)
                            .graphicsLayer(
                                alpha = if (isBeingDragged) 0.25f else 1f,
                                scaleX = tilePopScale,
                                scaleY = tilePopScale
                            )
                            .then(interactionModifier)
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Text(
                                text = if (tile.isBlank) "?" else tile.symbol,
                                color = tileInkColor,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = letterSp,
                                modifier = Modifier.align(Alignment.Center)
                            )
                            Text(
                                text = tile.points.toString(),
                                color = tileInkColor,
                                fontSize = pointsSp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 4.dp, bottom = 2.dp)
                            )
                        }
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { onRackBoundsChanged(it.boundsInRoot()) }
                ) {
                    val gap = if (accessibility.largeTouchTargets) 10.dp else 6.dp
                    val targetTileDp = if (accessibility.largeTouchTargets) maxOf(tileDp, 56.dp) else tileDp
                    val count = maxOf(activeRack.size, 1)
                    val maxSingleRowTile = ((maxWidth - gap * (count - 1)) / count)
                    val minRowTile = if (accessibility.largeTouchTargets) 52.dp else 44.dp
                    val fitSingleRow = !useFlowRack &&
                        count <= 7 &&
                        accessibility.fontScaleMultiplier <= 1.25f &&
                        maxSingleRowTile >= minRowTile

                    if (fitSingleRow) {
                        val effectiveSize = minOf(targetTileDp, maxSingleRowTile)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
                        ) {
                            for (tile in activeRack) {
                                key(tile.id) {
                                    RackTileButton(tile = tile, sizeDp = effectiveSize, allowHorizontalScrollYield = false)
                                }
                            }
                        }
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(if (accessibility.largeTouchTargets) 10.dp else 8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(if (accessibility.largeTouchTargets) 10.dp else 8.dp)
                        ) {
                            for (tile in activeRack) {
                                key(tile.id) {
                                    RackTileButton(tile = tile, sizeDp = targetTileDp, allowHorizontalScrollYield = false)
                                }
                            }
                        }
                    }
                }

                if (swapMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSetSwapMode(false); onSetSelectedSwapIds(emptySet()) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 52.dp)
                        ) { Text(tr(R.string.action_cancel), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Button(
                            onClick = {
                                if (accessibility.confirmPassAndSwap || accessibility.confirmBeforePlay) {
                                    showSwapConfirmDialog = true
                                } else {
                                    viewModel.swapAllOrSelectedTiles(selectedSwapIds.toList())
                                    onSetSwapMode(false)
                                    onSetSelectedSwapIds(emptySet())
                                }
                            },
                            enabled = selectedSwapIds.isNotEmpty(),
                            modifier = Modifier.weight(1.4f).defaultMinSize(minHeight = 52.dp)
                        ) {
                            Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.match_btn_swap_count, selectedSwapIds.size), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else if (useReflowActionButtons) {
                    val undoEnabled = isLocalTurn && uiState.draftPlacements.isNotEmpty()
                    val undoLabel = tr(R.string.match_btn_undo)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Color.Transparent,
                            border = BorderStroke(
                                1.dp,
                                if (undoEnabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .combinedClickable(
                                    enabled = undoEnabled,
                                    onClickLabel = undoLabel,
                                    onLongClickLabel = undoLabel,
                                    onClick = {
                                        onHapticTick()
                                        viewModel.recallLastDraftTile()
                                    },
                                    onLongClick = {
                                        onHapticConfirm()
                                        viewModel.recallDraftTiles()
                                    }
                                )
                                .testTag("match_undo_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                val tint = if (undoEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                Icon(AppIcons.Undo, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(undoLabel, color = tint, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        OutlinedButton(
                            onClick = { onSetSwapMode(true); onSetSelectedSwapIds(emptySet()) },
                            enabled = isLocalTurn && match.remainingBagCount >= match.ruleset.minBagSizeForSwap,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                        ) {
                            Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.match_btn_swap))
                        }
                        OutlinedButton(
                            onClick = onShowPassConfirm,
                            enabled = isLocalTurn,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                        ) {
                            Icon(AppIcons.SkipNext, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.match_btn_pass))
                        }
                    }
                    Button(
                        onClick = requestPlayWord,
                        enabled = isLocalTurn && uiState.draftPlacements.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 54.dp)
                            .testTag("match_play_word_button")
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (validScore != null) tr(R.string.match_btn_play_word_pts, validScore) else tr(R.string.match_btn_play_word))
                    }
                } else {
                    val undoEnabled = isLocalTurn && uiState.draftPlacements.isNotEmpty()
                    val undoLabel = tr(R.string.match_btn_undo)
                    val actionCircleSize = if (accessibility.largeTouchTargets) 56.dp else 48.dp
                    val primaryBtnMinHeight = if (accessibility.largeTouchTargets) 56.dp else 48.dp
                    @Composable
                    fun SecondaryActionButtons() {
                        Surface(
                            shape = CircleShape,
                            color = if (undoEnabled) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                            },
                            modifier = Modifier
                                .size(actionCircleSize)
                                .clip(CircleShape)
                                .combinedClickable(
                                    enabled = undoEnabled,
                                    onClickLabel = undoLabel,
                                    onLongClickLabel = undoLabel,
                                    onClick = {
                                        onHapticTick()
                                        viewModel.recallLastDraftTile()
                                    },
                                    onLongClick = {
                                        onHapticConfirm()
                                        viewModel.recallDraftTiles()
                                    }
                                )
                                .testTag("match_undo_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    AppIcons.Undo,
                                    contentDescription = undoLabel,
                                    tint = if (undoEnabled) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        FilledTonalIconButton(
                            onClick = { onSetSwapMode(true); onSetSelectedSwapIds(emptySet()) },
                            enabled = isLocalTurn && match.remainingBagCount >= match.ruleset.minBagSizeForSwap,
                            modifier = Modifier
                                .size(actionCircleSize)
                                .testTag("match_swap_button")
                        ) {
                            Icon(AppIcons.SwapHoriz, contentDescription = tr(R.string.match_btn_swap), modifier = Modifier.size(22.dp))
                        }
                        FilledTonalIconButton(
                            onClick = onShowPassConfirm,
                            enabled = isLocalTurn,
                            modifier = Modifier
                                .size(actionCircleSize)
                                .testTag("match_pass_button")
                        ) {
                            Icon(AppIcons.SkipNext, contentDescription = tr(R.string.match_btn_pass), modifier = Modifier.size(22.dp))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (accessibility.leftHandedControls) {
                            Button(
                                onClick = requestPlayWord,
                                enabled = isLocalTurn && uiState.draftPlacements.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = primaryBtnMinHeight)
                                    .testTag("match_play_word_button")
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (validScore != null) tr(R.string.match_btn_play_word_pts, validScore) else tr(R.string.match_btn_play_word),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            SecondaryActionButtons()
                        } else {
                            SecondaryActionButtons()
                            Button(
                                onClick = requestPlayWord,
                                enabled = isLocalTurn && uiState.draftPlacements.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = primaryBtnMinHeight)
                                    .testTag("match_play_word_button")
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (validScore != null) tr(R.string.match_btn_play_word_pts, validScore) else tr(R.string.match_btn_play_word),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
