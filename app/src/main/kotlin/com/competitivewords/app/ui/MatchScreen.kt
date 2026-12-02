package com.competitivewords.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MatchScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onExitToHome: () -> Unit,
    onOpenGuide: () -> Unit = {}
) {
    val res = LocalAppResources.current
    val match = uiState.activeMatch
    if (match == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr(R.string.match_none_active), style = MaterialTheme.typography.titleMedium)
                Button(
                    onClick = onExitToHome,
                    modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 52.dp)
                ) { Text(tr(R.string.action_back_home)) }
            }
        }
        return
    }

    val accessibility = LocalAccessibilitySettings.current
    val hostView = LocalView.current
    fun hapticTick() {
        if (accessibility.enableHaptics) {
            hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
    fun hapticConfirm() {
        if (accessibility.enableHaptics) {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            hostView.performHapticFeedback(code)
        }
    }
    fun hapticReject() {
        if (accessibility.enableHaptics) {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
            hostView.performHapticFeedback(code)
        }
    }
    val isDark = resolveDarkTheme(accessibility)
    val highContrast = accessibility.highContrast
    val board = match.board
    val defaultScale = if (board.width > 20) 1.5f else 1f
    var scale by remember(match.matchId) { mutableFloatStateOf(defaultScale) }
    var pan by remember(match.matchId) { mutableStateOf(Offset.Zero) }
    var showMinimap by remember(match.matchId) { mutableStateOf(board.width > 20 || board.height > 20) }
    var showOverrideDialog by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showPassConfirmDialog by remember { mutableStateOf(false) }
    var showWebHostDialog by remember { mutableStateOf(false) }
    var showBagHistoryDialog by remember { mutableStateOf(false) }
    var dismissedSummaryMatchId by remember { mutableStateOf<String?>(null) }
    var forceShowSummary by remember { mutableStateOf(false) }
    var swapMode by remember { mutableStateOf(false) }
    var selectedSwapIds by remember { mutableStateOf(setOf<Int>()) }

    val lastPlayTurn = remember(match.turnHistory) {
        match.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }?.turnNumber
    }
    var scorePopup by remember(match.matchId) { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var lastPopupTurnNumber by remember(match.matchId) { mutableIntStateOf(match.turnHistory.size) }
    LaunchedEffect(match.matchId, match.turnHistory.size) {
        if (match.turnHistory.size > lastPopupTurnNumber) {
            lastPopupTurnNumber = match.turnHistory.size
            val latest = match.turnHistory.lastOrNull()
            val play = latest?.action as? TurnAction.PlayWords
            if (play != null && latest.scoreDelta > 0) {
                val isBingo = match.ruleset.fullRackBonus > 0 && play.placements.size >= match.ruleset.rackSize
                scorePopup = latest.scoreDelta to isBingo
                delay(1800L)
                scorePopup = null
            }
        }
    }
    val hintCoords = remember(uiState.activeHint) {
        uiState.activeHint?.placements?.map { it.coord }?.toSet().orEmpty()
    }

    val draftMap = remember(uiState.draftPlacements) {
        uiState.draftPlacements.associateBy { it.coord }
    }
    val draftTileIds = remember(uiState.draftPlacements) {
        uiState.draftPlacements.map { it.tile.id }.toSet()
    }
    val visibleSeatIndex = viewModel.visibleLocalSeatIndex(match)
    val isLocalTurn = viewModel.isLocalHumansTurn(match)
    val activeRack = match.racks[visibleSeatIndex].orEmpty().filterNot { it.id in draftTileIds }
    val tileDp: Dp = (54f * accessibility.fontScaleMultiplier.coerceIn(1f, 1.45f)).dp
    val density = LocalDensity.current
    val dragLiftPx = with(density) { 48.dp.toPx() }
    val rackDragLiftPx = with(density) { 18.dp.toPx() }
    val dropPinHeightPx = with(density) { 26.dp.toPx() }
    val rackHitPadPx = with(density) { 28.dp.toPx() }
    val dragGhostDp: Dp = (tileDp.value * 1.05f).dp
    val dragGhostPx = with(density) { dragGhostDp.toPx() }

    // Drag-and-drop overlay state (board placement + rack rearrangement across all layouts)
    var rootOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var boardBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    var rackBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val rackTileBounds = remember(match.matchId) { mutableStateMapOf<Int, Rect>() }
    var draggedTile by remember(match.matchId) { mutableStateOf<Tile?>(null) }
    var dragPointerInRoot by remember { mutableStateOf(Offset.Zero) }

    val currentBoard by rememberUpdatedState(board)
    val currentCursor by rememberUpdatedState(uiState.selectedCursor)
    val dragAimPointInRoot = if (draggedTile != null) dragPointerInRoot - Offset(0f, dragLiftPx) else Offset.Zero
    val dragHoverCoord: Coord? = remember(draggedTile, dragAimPointInRoot, boardBoundsInRoot, board, scale, pan) {
        if (draggedTile == null || boardBoundsInRoot.isEmpty) null
        else if (!boardBoundsInRoot.contains(dragAimPointInRoot)) null
        else BoardCoordinateMapper.coordAtCanvasPoint(
            board = board,
            canvasWidth = boardBoundsInRoot.width,
            canvasHeight = boardBoundsInRoot.height,
            scale = scale,
            panX = pan.x,
            panY = pan.y,
            pointX = dragAimPointInRoot.x - boardBoundsInRoot.left,
            pointY = dragAimPointInRoot.y - boardBoundsInRoot.top
        )
    }
    val dragHoverValid: Boolean = dragHoverCoord != null && viewModel.canDropTileAt(dragHoverCoord)

    fun findRackReorderTarget(pointerInRoot: Offset, draggedId: Int): Int? {
        if (rackBoundsInRoot.isEmpty) return null
        val expandedRack = Rect(
            left = rackBoundsInRoot.left - rackHitPadPx,
            top = rackBoundsInRoot.top - rackHitPadPx,
            right = rackBoundsInRoot.right + rackHitPadPx,
            bottom = rackBoundsInRoot.bottom + rackHitPadPx
        )
        if (!expandedRack.contains(pointerInRoot)) return null
        var bestId: Int? = null
        var bestDistSq = Float.MAX_VALUE
        for ((tileId, rect) in rackTileBounds) {
            if (tileId == draggedId || rect.isEmpty) continue
            val dx = pointerInRoot.x - rect.center.x
            val dy = pointerInRoot.y - rect.center.y
            val distSq = dx * dx + dy * dy
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                bestId = tileId
            }
        }
        return bestId
    }

    val rackReorderTargetTileId: Int? = if (draggedTile != null && dragHoverCoord == null) {
        findRackReorderTarget(dragPointerInRoot, draggedTile!!.id)
    } else null

    fun zoomPreservingCursor(nextScale: Float, extraPanDelta: Offset = Offset.Zero) {
        val clampedScale = nextScale.coerceIn(1f, 8f)
        val bounds = boardBoundsInRoot
        val (anchoredX, anchoredY) = BoardCoordinateMapper.panPreservingCoordOnZoom(
            board = currentBoard,
            canvasWidth = bounds.width,
            canvasHeight = bounds.height,
            oldScale = scale,
            newScale = clampedScale,
            oldPanX = pan.x,
            oldPanY = pan.y,
            anchorCoord = currentCursor
        )
        val (finalX, finalY) = BoardCoordinateMapper.clampPan(
            board = currentBoard,
            canvasWidth = bounds.width,
            canvasHeight = bounds.height,
            scale = clampedScale,
            panX = anchoredX + extraPanDelta.x,
            panY = anchoredY + extraPanDelta.y
        )
        scale = clampedScale
        pan = Offset(finalX, finalY)
    }

    fun finishTileDrag(releasePointerInRoot: Offset) {
        val tile = draggedTile ?: return
        draggedTile = null
        val aimPoint = releasePointerInRoot - Offset(0f, dragLiftPx)
        val bounds = boardBoundsInRoot
        if (!bounds.isEmpty && bounds.contains(aimPoint)) {
            val dropCoord = BoardCoordinateMapper.coordAtCanvasPoint(
                board = currentBoard,
                canvasWidth = bounds.width,
                canvasHeight = bounds.height,
                scale = scale,
                panX = pan.x,
                panY = pan.y,
                pointX = aimPoint.x - bounds.left,
                pointY = aimPoint.y - bounds.top
            )
            if (dropCoord != null) {
                if (viewModel.canDropTileAt(dropCoord)) hapticTick() else hapticReject()
                viewModel.placeRackTileAtCoord(tile, dropCoord, advanceCursor = true)
                return
            }
        }
        val reorderTarget = findRackReorderTarget(releasePointerInRoot, tile.id)
        if (reorderTarget != null) {
            hapticTick()
            viewModel.reorderActiveRackTile(tile.id, reorderTarget)
        }
    }

    @Composable
    fun ScoreboardSection(verticalList: Boolean) {
        if (verticalList) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(R.string.match_players_scores),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() }
                )
                for (seat in match.seats) {
                    SeatScoreCard(match = match, seat = seat, highContrast = highContrast, modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(match.seats) { seat ->
                    SeatScoreCard(match = match, seat = seat, highContrast = highContrast)
                }
            }
        }
    }

    @Composable
    fun BoardArea(modifier: Modifier) {
        Box(
            modifier = modifier
                .clipToBounds()
                .onGloballyPositioned { boardBoundsInRoot = it.boundsInRoot() }
                .background(
                    when {
                        highContrast && isDark -> Color(0xFF000000)
                        highContrast && !isDark -> Color(0xFFF5F5F5)
                        isDark -> Color(0xFF0E1114)
                        else -> Color(0xFFDAD5C9)
                    }
                )
        ) {
            InteractiveBoardCanvas(
                board = board,
                draftMap = draftMap,
                selectedCursor = uiState.selectedCursor,
                cursorAxis = uiState.cursorAxis,
                isDark = isDark,
                highContrast = highContrast,
                scale = scale,
                pan = pan,
                dragHoverCoord = dragHoverCoord,
                dragHoverValid = dragHoverValid,
                dragHoverSymbol = draggedTile?.let { if (it.isBlank) "?" else it.symbol },
                lastPlayTurn = lastPlayTurn,
                hintCoords = hintCoords,
                onTransform = { zoomDelta, panDelta ->
                    zoomPreservingCursor(scale * zoomDelta, extraPanDelta = panDelta)
                },
                onTapSquare = { coord -> viewModel.tapBoardSquare(coord) }
            )

            // Toggleable Corner Minimap (auto-enabled on boards > 20x20)
            if (showMinimap) {
                BoardMinimap(
                    board = board,
                    draftCoords = draftMap.keys,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(110.dp)
                )
            }

            // Floating animated score / BINGO! popup
            val activePopup = scorePopup
            AnimatedVisibility(
                visible = activePopup != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
            ) {
                if (activePopup != null) {
                    val (pts, isBingo) = activePopup
                    Surface(
                        color = if (isBingo) Color(0xFFD4AF37) else MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(24.dp),
                        shadowElevation = 8.dp,
                        border = BorderStroke(2.dp, Color.White)
                    ) {
                        Text(
                            text = if (isBingo) tr(R.string.match_popup_bingo, pts) else tr(R.string.match_popup_score, pts),
                            color = if (isBingo) Color(0xFF1F1A12) else MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Floating Solo Hint overlay OR AI commentary overlay (does NOT resize or change board zoom)
            if (draggedTile == null) {
                if (uiState.hintLoading || uiState.activeHint != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        shadowElevation = 6.dp,
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.tertiary),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(
                                top = 8.dp,
                                start = 10.dp,
                                end = if (showMinimap) 126.dp else 10.dp
                            )
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                AppIcons.Lightbulb,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                            val hint = uiState.activeHint
                            Text(
                                text = when {
                                    uiState.hintLoading -> tr(R.string.match_hint_thinking)
                                    hint != null && !hint.isSwapOrPass -> tr(
                                        R.string.match_hint_play_suggestion,
                                        hint.words.joinToString(" + "),
                                        hint.score
                                    )
                                    else -> tr(R.string.match_hint_swap_suggestion)
                                },
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f)
                            )
                            if (hint != null && !hint.isSwapOrPass) {
                                Button(
                                    onClick = {
                                        hapticConfirm()
                                        viewModel.applySoloHintToDraft()
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp)
                                ) { Text(tr(R.string.match_hint_apply_btn)) }
                            }
                            if (!uiState.hintLoading) {
                                IconButton(
                                    onClick = { viewModel.dismissSoloHint() },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = tr(R.string.action_close),
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                            }
                        }
                    }
                } else {
                    uiState.aiCommentary?.let { msg ->
                        AiCommentaryBanner(
                            message = msg,
                            highContrast = highContrast,
                            onDismiss = { viewModel.dismissAiCommentary() },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .padding(
                                    top = 8.dp,
                                    start = 10.dp,
                                    end = if (showMinimap) 126.dp else 10.dp
                                )
                        )
                    }
                }
            }

            // Live Drag Drop-Target Callout OR Word Validity & Score Preview Pill (WCAG 4.1.3 Polite LiveRegion)
            val dragStatusBanner: Triple<ImageVector, String, Color>? = draggedTile?.let { tile ->
                val sym = if (tile.isBlank) res.getString(R.string.label_blank) else "\"${tile.symbol}\""
                when {
                    dragHoverCoord != null && dragHoverValid -> {
                        val bonus = board.bonusAt(dragHoverCoord)
                        val bonusTag = if (bonus != BonusSquareType.NONE) " (${bonus.code})" else ""
                        Triple(
                            AppIcons.MyLocation,
                            res.getString(R.string.match_drag_drop_on, sym, dragHoverCoord.y + 1, dragHoverCoord.x + 1, bonusTag),
                            BoardPalette.validBadgeBg(highContrast)
                        )
                    }
                    dragHoverCoord != null -> {
                        val occupied = board.tileAt(dragHoverCoord) != null || dragHoverCoord in draftMap
                        val reason = if (occupied) res.getString(R.string.match_drag_square_occupied)
                        else res.getString(R.string.match_drag_single_line)
                        Triple(
                            AppIcons.Block,
                            res.getString(R.string.match_drag_move_open, reason),
                            BoardPalette.errorBadgeBg(highContrast)
                        )
                    }
                    rackReorderTargetTileId != null -> Triple(
                        AppIcons.SwapHoriz,
                        res.getString(R.string.match_drag_reorder_tray, sym),
                        MaterialTheme.colorScheme.primary
                    )
                    else -> null
                }
            }

            val statusBanner: Triple<ImageVector, String, Color>? = dragStatusBanner
                ?: uiState.statusMessage?.let {
                    Triple(Icons.Default.Warning, it, BoardPalette.warningBadgeBg(highContrast))
                } ?: when (val preview = uiState.livePreview) {
                    is MatchEngine.MovePreviewResult.Valid ->
                        Triple(
                            Icons.Default.CheckCircle,
                            res.getString(
                                R.string.match_preview_valid,
                                preview.formedWords.joinToString(" + ") { it.word },
                                preview.totalScore
                            ),
                            BoardPalette.validBadgeBg(highContrast)
                        )
                    is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop ->
                        Triple(
                            AppIcons.HelpOutline,
                            res.getString(R.string.match_preview_loop),
                            BoardPalette.warningBadgeBg(highContrast)
                        )
                    is MatchEngine.MovePreviewResult.Invalid ->
                        Triple(
                            AppIcons.ErrorOutline,
                            res.getString(R.string.match_preview_invalid, AppLocalization.invalidMoveMessage(res, preview)),
                            BoardPalette.errorBadgeBg(highContrast)
                        )
                    null -> null
                }

            statusBanner?.let { (icon, label, bg) ->
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = 4.dp,
                    border = BorderStroke(if (highContrast) 2.5.dp else 1.5.dp, Color.White),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Text(
                            label,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun RackAndActionsArea(useFlowRack: Boolean) {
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
                                onClick = {
                                    forceShowSummary = false
                                    dismissedSummaryMatchId = null
                                    viewModel.replayCurrentMatchWithSameTiles()
                                },
                                modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 52.dp)
                            ) {
                                Icon(AppIcons.Replay, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.replay_same_tiles_btn))
                            }
                        }
                        if (viewModel.canRematch(match)) {
                            Button(
                                onClick = {
                                    forceShowSummary = false
                                    viewModel.rematchCurrentMatch()
                                },
                                modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 52.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.match_btn_rematch))
                            }
                        }
                        FilledTonalButton(
                            onClick = { forceShowSummary = true },
                            modifier = Modifier.defaultMinSize(minWidth = 130.dp, minHeight = 52.dp)
                        ) {
                            Icon(AppIcons.EmojiEvents, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.match_summary_view_btn))
                        }
                        OutlinedButton(
                            onClick = onExitToHome,
                            modifier = Modifier.defaultMinSize(minWidth = 130.dp, minHeight = 52.dp)
                        ) { Text(tr(R.string.match_return_home)) }
                    }
                }
            }
        } else if (uiState.handoffSeatName != null) {
            // Do not render any Rack tray at all while passing device to another human player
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
            val validScore = (uiState.livePreview as? MatchEngine.MovePreviewResult.Valid)?.totalScore
            val isZoomedOrPanned = abs(scale - defaultScale) > 0.08f || pan != Offset.Zero
            val useReflowActionButtons = accessibility.fontScaleMultiplier >= 1.5f

            Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Clean single toolbar for Zoom Controls, Shuffle Rack, and Direction Switcher
                    if (accessibility.showZoomControls || uiState.selectedCursor != null || activeRack.size > 1) {
                        BoardControlsBar(
                            scale = scale,
                            showZoomControls = accessibility.showZoomControls,
                            isZoomedOrPanned = isZoomedOrPanned,
                            onZoomIn = { zoomPreservingCursor(scale * 1.3f) },
                            onZoomOut = { zoomPreservingCursor(scale / 1.3f) },
                            onResetZoom = {
                                scale = defaultScale
                                pan = Offset.Zero
                            },
                            onShuffleRack = if (!swapMode && activeRack.size > 1) ({
                                hapticTick()
                                viewModel.shuffleActiveRack()
                            }) else null,
                            rackSortLabel = AppLocalization.rackSortLabel(res, uiState.rackSortMode),
                            onCycleRackSort = if (!swapMode && activeRack.size > 1) ({
                                hapticTick()
                                viewModel.cycleRackSort()
                            }) else null,
                            cursorAxis = if (!swapMode && uiState.selectedCursor != null) uiState.cursorAxis else null,
                            highContrast = highContrast,
                            onToggleDirection = { viewModel.toggleCursorDirection() }
                        )
                    }

                    // Plain-language Step Hint or Waiting Banner
                    if (!isLocalTurn) {
                        Text(
                            tr(R.string.match_waiting_turn, match.activePlayerSeat.displayName),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (swapMode) {
                        Text(
                            tr(R.string.match_swap_instructions),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else if (accessibility.showStepHints) {
                        val hintText = when {
                            uiState.selectedCursor == null && board.placedTiles.isEmpty() ->
                                if (accessibility.enableDragAndDrop) tr(R.string.match_hint_start_drag)
                                else tr(R.string.match_hint_start_tap)
                            uiState.selectedCursor == null ->
                                if (accessibility.enableDragAndDrop) tr(R.string.match_hint_any_drag)
                                else tr(R.string.match_hint_any_tap)
                            uiState.draftPlacements.isEmpty() ->
                                if (accessibility.enableDragAndDrop) tr(R.string.match_hint_cursor_drag)
                                else tr(R.string.match_hint_cursor_tap)
                            else ->
                                tr(R.string.match_hint_pickup)
                        }
                        Text(
                            hintText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    @Composable
                    fun RackTileButton(tile: Tile, sizeDp: Dp, allowHorizontalScrollYield: Boolean) {
                        val chosenForSwap = tile.id in selectedSwapIds
                        val isBeingDragged = draggedTile?.id == tile.id
                        val isReorderTarget = rackReorderTargetTileId == tile.id
                        var tileOriginInRoot by remember { mutableStateOf(Offset.Zero) }
                        val swapSuffix = if (chosenForSwap) tr(R.string.match_a11y_selected_swap) else ""
                        val tileDescription = (if (tile.isBlank) {
                            tr(R.string.match_a11y_blank_tile)
                        } else {
                            tr(R.string.match_a11y_letter_tile, tile.symbol, tile.points)
                        }) + swapSuffix
                        val tileDragDesc = tr(R.string.match_a11y_tile_drag_hint, tileDescription)
                        val placeTileLabel = tr(R.string.match_a11y_place_tile)
                        val allowDrag = accessibility.enableDragAndDrop && !swapMode
                        val interactionModifier = if (allowDrag) {
                            Modifier
                                .onGloballyPositioned { coords ->
                                    tileOriginInRoot = coords.positionInRoot()
                                    rackTileBounds[tile.id] = coords.boundsInRoot()
                                }
                                .semantics {
                                    contentDescription = tileDragDesc
                                    onClick(label = placeTileLabel) {
                                        hapticTick()
                                        viewModel.placeRackTileAtCursor(tile)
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
                                                        finishTileDrag(tileOriginInRoot + change.position)
                                                    } else if (!yieldedToScroll) {
                                                        change.consume()
                                                        hapticTick()
                                                        viewModel.placeRackTileAtCursor(tile)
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
                                                            hapticTick()
                                                            draggedTile = tile
                                                            dragPointerInRoot = tileOriginInRoot + change.position
                                                        }
                                                    }
                                                } else if (draggingThis) {
                                                    change.consume()
                                                    dragPointerInRoot = tileOriginInRoot + change.position
                                                }
                                            }
                                        } finally {
                                            if (draggingThis) {
                                                draggedTile = null
                                            }
                                        }
                                    }
                                }
                        } else {
                            Modifier
                                .semantics { contentDescription = tileDescription }
                                .clickable {
                                    hapticTick()
                                    if (swapMode) {
                                        selectedSwapIds = if (chosenForSwap) selectedSwapIds - tile.id else selectedSwapIds + tile.id
                                    } else {
                                        viewModel.placeRackTileAtCursor(tile)
                                    }
                                }
                        }

                        val letterSp = (sizeDp.value * 0.41f).coerceIn(18f, 28f).sp
                        val pointsSp = (sizeDp.value * 0.22f).coerceIn(10f, 15f).sp

                        val tileTheme = accessibility.tileTheme
                        val tileInkColor = when {
                            chosenForSwap -> MaterialTheme.colorScheme.onTertiaryContainer
                            isReorderTarget -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> BoardPalette.tileTextColor(tileTheme)
                        }

                        Surface(
                            color = when {
                                chosenForSwap -> MaterialTheme.colorScheme.tertiaryContainer
                                isReorderTarget -> MaterialTheme.colorScheme.primaryContainer
                                else -> BoardPalette.tileFaceColor(tileTheme)
                            },
                            shape = RoundedCornerShape(10.dp),
                            shadowElevation = if (chosenForSwap || isReorderTarget) 5.dp else 2.dp,
                            border = BorderStroke(
                                width = if (chosenForSwap || isReorderTarget || highContrast) 3.dp else 2.dp,
                                color = when {
                                    isReorderTarget -> MaterialTheme.colorScheme.primary
                                    chosenForSwap -> MaterialTheme.colorScheme.tertiary
                                    else -> BoardPalette.tileBorderColor(tileTheme)
                                }
                            ),
                            modifier = Modifier
                                .size(sizeDp)
                                .graphicsLayer(alpha = if (isBeingDragged) 0.25f else 1f)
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

                    // Adaptive Rack: fits all 7 tiles cleanly side-by-side on portrait phones (zero cutoff!),
                    // or wraps neatly into centered rows on narrow two-pane sidebars / 150%+ huge text mode.
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { rackBoundsInRoot = it.boundsInRoot() }
                    ) {
                        val gap = 6.dp
                        val count = maxOf(activeRack.size, 1)
                        val maxSingleRowTile = ((maxWidth - gap * (count - 1)) / count)
                        val fitSingleRow = !useFlowRack &&
                            count <= 7 &&
                            accessibility.fontScaleMultiplier <= 1.25f &&
                            maxSingleRowTile >= 44.dp

                        if (fitSingleRow) {
                            val effectiveSize = minOf(tileDp, maxSingleRowTile)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
                            ) {
                                for (tile in activeRack) {
                                    RackTileButton(tile = tile, sizeDp = effectiveSize, allowHorizontalScrollYield = false)
                                }
                            }
                        } else {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                for (tile in activeRack) {
                                    RackTileButton(tile = tile, sizeDp = tileDp, allowHorizontalScrollYield = false)
                                }
                            }
                        }
                    }

                    // Balanced Action Buttons:
                    // - Equal-width secondary controls (Undo, Swap, Pass) across one clean row
                    // - Dominant full-width primary CTA (Play Word) below so it's never orphaned!
                    if (swapMode) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { swapMode = false; selectedSwapIds = emptySet() },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 52.dp)
                            ) { Text(tr(R.string.action_cancel), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            Button(
                                onClick = {
                                    viewModel.swapAllOrSelectedTiles(selectedSwapIds.toList())
                                    swapMode = false
                                    selectedSwapIds = emptySet()
                                },
                                enabled = selectedSwapIds.isNotEmpty(),
                                modifier = Modifier.weight(1.4f).defaultMinSize(minHeight = 52.dp)
                            ) {
                                Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.match_btn_swap_count, selectedSwapIds.size), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    } else {
                        if (useReflowActionButtons) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.recallDraftTiles() },
                                    enabled = isLocalTurn && uiState.draftPlacements.isNotEmpty(),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                ) {
                                    Icon(AppIcons.Undo, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.match_btn_undo))
                                }
                                OutlinedButton(
                                    onClick = { swapMode = true; selectedSwapIds = emptySet() },
                                    enabled = isLocalTurn && match.remainingBagCount >= match.ruleset.minBagSizeForSwap,
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                ) {
                                    Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.match_btn_swap))
                                }
                                OutlinedButton(
                                    onClick = { showPassConfirmDialog = true },
                                    enabled = isLocalTurn,
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                ) {
                                    Icon(AppIcons.SkipNext, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.match_btn_pass))
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.recallDraftTiles() },
                                    enabled = isLocalTurn && uiState.draftPlacements.isNotEmpty(),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 50.dp)
                                ) {
                                    Icon(AppIcons.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr(R.string.match_btn_undo), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { swapMode = true; selectedSwapIds = emptySet() },
                                    enabled = isLocalTurn && match.remainingBagCount >= match.ruleset.minBagSizeForSwap,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 50.dp)
                                ) {
                                    Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr(R.string.match_btn_swap), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { showPassConfirmDialog = true },
                                    enabled = isLocalTurn,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 50.dp)
                                ) {
                                    Icon(AppIcons.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr(R.string.match_btn_pass), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        Button(
                            onClick = {
                                if (validScore != null) hapticConfirm() else hapticReject()
                                viewModel.submitDraftPlay()
                            },
                            enabled = isLocalTurn && uiState.draftPlacements.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 54.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (validScore != null) tr(R.string.match_btn_play_word_pts, validScore) else tr(R.string.match_btn_play_word))
                        }
                    }
                }
            }
        }
    }

    val keyboardFocusRequester = remember { FocusRequester() }
    val anyModalOpen = showOverrideDialog || showHelpDialog || showPassConfirmDialog ||
        showBagHistoryDialog || showWebHostDialog || uiState.pendingBlankCoord != null ||
        uiState.pendingAmbiguousLoop != null || uiState.inspectedTile != null ||
        uiState.handoffSeatName != null || (match.status == MatchStatus.FINISHED && (dismissedSummaryMatchId != match.matchId || forceShowSummary))

    LaunchedEffect(match.matchId, anyModalOpen) {
        if (!anyModalOpen) {
            runCatching { keyboardFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(keyboardFocusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (anyModalOpen || swapMode || ev.type != KeyEventType.KeyDown ||
                    ev.isCtrlPressed || ev.isAltPressed || ev.isMetaPressed
                ) {
                    return@onPreviewKeyEvent false
                }
                when (ev.key) {
                    Key.DirectionLeft -> { viewModel.moveCursorBy(-1, 0); true }
                    Key.DirectionRight -> { viewModel.moveCursorBy(1, 0); true }
                    Key.DirectionUp -> { viewModel.moveCursorBy(0, -1); true }
                    Key.DirectionDown -> { viewModel.moveCursorBy(0, 1); true }
                    Key.Spacebar, Key.Tab -> { viewModel.toggleCursorDirection(); true }
                    Key.Backspace, Key.Delete -> {
                        if (viewModel.recallLastDraftTile()) {
                            hapticTick()
                            true
                        } else false
                    }
                    Key.Escape -> {
                        if (uiState.draftPlacements.isNotEmpty()) {
                            hapticTick()
                            viewModel.recallDraftTiles()
                            true
                        } else false
                    }
                    Key.Enter, Key.NumPadEnter -> {
                        if (isLocalTurn && uiState.draftPlacements.isNotEmpty()) {
                            if (uiState.livePreview is MatchEngine.MovePreviewResult.Valid) hapticConfirm() else hapticReject()
                            viewModel.submitDraftPlay()
                            true
                        } else false
                    }
                    else -> {
                        val cp = ev.utf16CodePoint
                        if (isLocalTurn && cp > 0 && Character.isLetter(cp)) {
                            val placed = viewModel.typeSymbolFromKeyboard(cp.toChar().toString())
                            if (placed) hapticTick()
                            placed
                        } else false
                    }
                }
            }
            .onGloballyPositioned { rootOriginInRoot = it.positionInRoot() }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column(modifier = Modifier.clickable { showBagHistoryDialog = true }) {
                            Text(match.ruleset.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            val bagLine = tr(R.string.match_tiles_left_bag, match.remainingBagCount)
                            Text(
                                if (uiState.isReplayingSameTiles) "$bagLine  •  ${tr(R.string.replay_same_tiles_badge)}" else bagLine,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onExitToHome, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.ArrowBack, tr(R.string.action_back_home))
                        }
                    },
                    actions = {
                        if (viewModel.canUseSoloHint(match)) {
                            IconButton(
                                onClick = {
                                    hapticTick()
                                    viewModel.requestSoloHint()
                                },
                                enabled = !uiState.hintLoading,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(AppIcons.Lightbulb, tr(R.string.match_hint_btn))
                            }
                        }
                        IconButton(
                            onClick = { showBagHistoryDialog = true },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(AppIcons.History, tr(R.string.match_bag_history_btn))
                        }
                        if (uiState.webHostRunning && uiState.webHostUrls.isNotEmpty()) {
                            IconButton(
                                onClick = { showWebHostDialog = true },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(AppIcons.Language, tr(R.string.match_a11y_web_address))
                            }
                        }
                        if (!match.ruleset.overrideLock) {
                            TextButton(
                                onClick = { showOverrideDialog = true },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(AppIcons.Rule, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr(R.string.match_words_btn))
                            }
                        }
                        IconButton(
                            onClick = onOpenGuide,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(AppIcons.MenuBook, contentDescription = tr(R.string.guide_home_btn))
                        }
                        TextButton(
                            onClick = { showHelpDialog = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.HelpOutline, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.match_help_btn))
                        }
                        if (board.width > 15 || board.height > 15) {
                            IconButton(onClick = { showMinimap = !showMinimap }, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    AppIcons.Map,
                                    if (showMinimap) tr(R.string.match_a11y_hide_map) else tr(R.string.match_a11y_show_map)
                                )
                            }
                        }
                    }
                )
            }
        ) { padding ->
            AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
                Column(Modifier.fillMaxSize()) {
                    // Best-of-3 Series Tracker Banner (Issue #34)
                    uiState.activeSeries?.let { series ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    AppIcons.EmojiEvents,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                val seriesLabel = when {
                                    series.isComplete && series.humanWonSeries ->
                                        tr(R.string.series_won_banner, series.humanWins, series.opponentWins)
                                    series.isComplete ->
                                        tr(R.string.series_lost_banner, series.humanWins, series.opponentWins)
                                    else ->
                                        tr(R.string.series_scoreboard, series.bestOfTotal, series.humanWins, series.opponentWins)
                                }
                                Text(
                                    text = seriesLabel,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // Tournament Challenge Banner (Issue #17)
                    val pendingChallenge = match.pendingChallenge
                    if (pendingChallenge != null &&
                        isLocalTurn &&
                        pendingChallenge.moverSeatIndex != match.activeSeatIndex &&
                        match.status == MatchStatus.IN_PROGRESS
                    ) {
                        val moverName = match.seats.getOrNull(pendingChallenge.moverSeatIndex)?.displayName ?: "Player"
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    AppIcons.Gavel,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = tr(
                                        R.string.match_challenge_banner,
                                        moverName,
                                        pendingChallenge.formedWords.joinToString(" + "),
                                        pendingChallenge.scoreDelta
                                    ),
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        hapticConfirm()
                                        viewModel.challengeLastPlay()
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp)
                                ) {
                                    Text(tr(R.string.match_challenge_btn))
                                }
                            }
                        }
                    }

                    // Pause / Disconnected Banner
                    if (match.status == MatchStatus.PAUSED_DISCONNECTED) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    tr(R.string.match_paused_banner),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }

                    if (metrics.useTwoPaneLayout) {
                        // Two-Pane Foldable / Tablet / Large Display Layout (hinge-safe center gutter)
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(metrics.paneSpacing)
                        ) {
                            BoardArea(
                                modifier = Modifier
                                    .weight(1.35f)
                                    .fillMaxHeight()
                            )
                            Column(
                                modifier = Modifier
                                    .widthIn(min = 310.dp, max = 440.dp)
                                    .weight(0.85f)
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                                    .padding(end = 12.dp, top = 8.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ScoreboardSection(verticalList = true)
                                HorizontalDivider()
                                RackAndActionsArea(useFlowRack = true)
                            }
                        }
                    } else {
                        // Compact Portrait Phone Layout
                        ScoreboardSection(verticalList = false)
                        BoardArea(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                        RackAndActionsArea(useFlowRack = false)
                    }
                }
            }
        }

        draggedTile?.let { tile ->
            DragTilePinOverlay(
                tile = tile,
                dragHoverCoord = dragHoverCoord,
                dragHoverValid = dragHoverValid,
                rackReorderTargetTileId = rackReorderTargetTileId,
                dragAimPointInRoot = dragAimPointInRoot,
                dragPointerInRoot = dragPointerInRoot,
                rootOriginInRoot = rootOriginInRoot,
                dragGhostDp = dragGhostDp,
                dragGhostPx = dragGhostPx,
                dropPinHeightPx = dropPinHeightPx,
                rackDragLiftPx = rackDragLiftPx
            )
        }
    }

    // Local Web Server Address Dialog (for players rejoining from a browser mid-match)
    if (showWebHostDialog) {
        val clipboard = LocalClipboardManager.current
        val primaryUrl = uiState.webHostUrls.firstOrNull() ?: "http://localhost:8080"
        AlertDialog(
            onDismissRequest = { showWebHostDialog = false },
            title = { Text(tr(R.string.match_web_dialog_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        tr(R.string.match_web_dialog_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    QrCodeCard(
                        url = primaryUrl,
                        caption = tr(R.string.web_server_scan_qr),
                        qrSize = 168.dp
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (url in uiState.webHostUrls) {
                                Text(
                                    text = url,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(primaryUrl))
                        showWebHostDialog = false
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                ) { Text(tr(R.string.action_copy_link)) }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showWebHostDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                ) { Text(tr(R.string.action_close)) }
            }
        )
    }

    // Friendly "How to Play" Large-Print Guide Dialog
    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = { Text(tr(R.string.match_help_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(tr(R.string.match_help_1), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.match_help_2), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.match_help_3), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.match_help_4), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.match_help_5), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.match_help_6), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                Button(
                    onClick = { showHelpDialog = false },
                    modifier = Modifier.defaultMinSize(minWidth = 100.dp, minHeight = 52.dp)
                ) { Text(tr(R.string.match_help_got_it)) }
            }
        )
    }

    // Played Tile Inspector Dialog (shows who played words with that letter & exact score breakdown)
    uiState.inspectedTile?.let { inspection ->
        PlayedTileInspectionDialog(
            inspection = inspection,
            highContrast = highContrast,
            isWordBookmarked = { w -> viewModel.isWordBookmarked(w) },
            onBookmarkWord = { word, score ->
                if (viewModel.isWordBookmarked(word)) {
                    viewModel.removeBookmarkedWord(word)
                } else {
                    viewModel.bookmarkWord(word, bestScore = score)
                }
            },
            onDismiss = { viewModel.dismissTileInspection() }
        )
    }

    // Pass Turn Confirmation Dialog (prevents accidental turn skip)
    if (showPassConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showPassConfirmDialog = false },
            title = { Text(tr(R.string.match_pass_title)) },
            text = { Text(tr(R.string.match_pass_body), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(
                    onClick = {
                        showPassConfirmDialog = false
                        viewModel.passTurn()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                ) { Text(tr(R.string.match_pass_confirm)) }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showPassConfirmDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                ) { Text(tr(R.string.match_pass_keep)) }
            }
        )
    }

    // Blank Tile Symbol Picker Dialog (with point-value grouping & quick filter for large alphabets like Hanzi)
    uiState.pendingBlankCoord?.let { (_, _) ->
        val symbolSpecs = remember(match.ruleset) {
            LanguageRegistry.resolveTileDistribution(match.ruleset)
                .specs
                .filter { !it.isBlank && it.count > 0 }
                .distinctBy { it.symbol }
        }
        val useGroupedSearch = symbolSpecs.size > 36
        var searchQuery by remember(uiState.pendingBlankCoord) { mutableStateOf("") }
        val filteredSpecs = remember(symbolSpecs, searchQuery) {
            val q = searchQuery.trim()
            if (q.isEmpty()) symbolSpecs
            else {
                val qPts = q.toIntOrNull()
                symbolSpecs.filter { spec ->
                    spec.symbol.contains(q, ignoreCase = true) || (qPts != null && spec.points == qPts)
                }
            }
        }
        val groupedByPts = remember(filteredSpecs) {
            filteredSpecs.groupBy { it.points }.toSortedMap()
        }
        AlertDialog(
            onDismissRequest = { viewModel.recallDraftTiles() },
            title = { Text(tr(R.string.match_blank_picker_title)) },
            text = {
                if (useGroupedSearch) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it.replace("\r", "").replace("\n", "") },
                            placeholder = { Text(tr(R.string.match_blank_search_hint)) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 310.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            for ((pts, specsInGroup) in groupedByPts) {
                                Text(
                                    text = tr(R.string.match_blank_group_pts, pts),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    for (spec in specsInGroup) {
                                        FilledTonalButton(
                                            onClick = {
                                                hapticTick()
                                                viewModel.assignPendingBlankSymbol(spec.symbol)
                                            },
                                            contentPadding = PaddingValues(4.dp),
                                            modifier = Modifier.defaultMinSize(minWidth = 52.dp, minHeight = 52.dp)
                                        ) {
                                            Text(spec.symbol, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(56.dp),
                        modifier = Modifier.heightIn(max = 320.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(symbolSpecs) { spec ->
                            FilledTonalButton(
                                onClick = {
                                    hapticTick()
                                    viewModel.assignPendingBlankSymbol(spec.symbol)
                                },
                                contentPadding = PaddingValues(4.dp),
                                modifier = Modifier.defaultMinSize(minWidth = 52.dp, minHeight = 52.dp)
                            ) {
                                Text(spec.symbol, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    // Closed-Loop Cyclic Rotation Disambiguation Dialog
    uiState.pendingAmbiguousLoop?.let { loop ->
        AlertDialog(
            onDismissRequest = { viewModel.recallDraftTiles() },
            title = { Text(tr(R.string.match_loop_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(R.string.match_loop_body))
                    for (cand in loop.validRotations) {
                        Button(
                            onClick = { viewModel.submitDraftPlay(mapOf(loop.spanKey to cand.rotationStart)) },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Text(cand.word)
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    // Mid-Match Word Override Proposal Dialog
    if (showOverrideDialog) {
        var wordInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showOverrideDialog = false },
            title = { Text(tr(R.string.match_override_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(R.string.match_override_body))
                    OutlinedTextField(
                        value = wordInput,
                        onValueChange = { wordInput = it.replace("\r", "").replace("\n", "").uppercase() },
                        label = { Text(tr(R.string.match_override_input_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (wordInput.length >= 2) viewModel.proposeMidMatchOverride(wordInput, isBan = true)
                            showOverrideDialog = false
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text(tr(R.string.match_override_ban)) }
                    Button(
                        onClick = {
                            if (wordInput.length >= 2) viewModel.proposeMidMatchOverride(wordInput, isBan = false)
                            showOverrideDialog = false
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text(tr(R.string.match_override_allow)) }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showOverrideDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    // Pass-and-Play Privacy Handoff Overlay
    uiState.handoffSeatName?.let { nextName ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(tr(R.string.match_handoff_title, nextName)) },
            text = { Text(tr(R.string.match_handoff_body, nextName)) },
            confirmButton = {
                Button(
                    onClick = { viewModel.dismissHandoffScreen() },
                    modifier = Modifier.defaultMinSize(minWidth = 120.dp, minHeight = 52.dp)
                ) { Text(tr(R.string.match_handoff_ready)) }
            }
        )
    }

    // Mid-game Fair Tile Bag & Turn History Dialog (Issue #7)
    if (showBagHistoryDialog) {
        BagAndHistoryDialog(
            match = match,
            viewerSeatIndex = visibleSeatIndex,
            onDismiss = { showBagHistoryDialog = false }
        )
    }

    // End-of-Game Summary & One-Tap Rematch Dialog (Issues #8, #11, #31, #34)
    if (match.status == MatchStatus.FINISHED && (dismissedSummaryMatchId != match.matchId || forceShowSummary)) {
        MatchSummaryDialog(
            match = match,
            canRematch = viewModel.canRematch(match),
            isSoloVsAi = viewModel.isSoloVsAiMatch(match),
            coachingLoading = uiState.coachingLoading,
            missedPlay = uiState.missedPlayCoaching,
            coachingEvaluated = uiState.coachingEvaluatedMatchId == match.matchId,
            newlyUnlockedBadges = if (uiState.newlyUnlockedMatchId == match.matchId) uiState.newlyUnlockedBadges else emptyList(),
            activeSeries = uiState.activeSeries,
            isReplay = uiState.isReplayingSameTiles,
            canReplaySameTiles = viewModel.canReplayCurrentMatchWithSameTiles(),
            onReplaySameTiles = {
                forceShowSummary = false
                dismissedSummaryMatchId = null
                viewModel.replayCurrentMatchWithSameTiles()
            },
            onRematch = {
                forceShowSummary = false
                dismissedSummaryMatchId = null
                viewModel.rematchCurrentMatch()
            },
            onInspectBoard = {
                forceShowSummary = false
                dismissedSummaryMatchId = match.matchId
            },
            onExitToHome = {
                forceShowSummary = false
                dismissedSummaryMatchId = match.matchId
                onExitToHome()
            }
        )
    }
}

