package com.competitivewords.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.firebase.QuickReactionId
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.LetterScorePart
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.ScoreBreakdownBuilder
import com.competitivewords.core.engine.ShiftyBoardEngine
import com.competitivewords.core.engine.TileBagTracker
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.engine.WordScoreBreakdown
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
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
    var showDraftBreakdownDialog by remember { mutableStateOf(false) }
    var showMatchOverflowMenu by remember { mutableStateOf(false) }
    var showSmsSendTurnDialog by remember { mutableStateOf(false) }
    var smsSendSwitchesSyncMode by remember { mutableStateOf(false) }
    var showSmsImportTurnDialog by remember { mutableStateOf(false) }
    var showNfcTurnDialog by remember { mutableStateOf(false) }
    var showQrTurnSendDialog by remember { mutableStateOf(false) }
    var showQrTurnScanDialog by remember { mutableStateOf(false) }
    var showSeatScopeSwitchDialog by remember { mutableStateOf(false) }
    var showChangeSyncMethodDialog by remember { mutableStateOf(false) }
    var scoreBreakdownSeat by remember(match.matchId) { mutableStateOf<Int?>(null) }
    var dismissedSummaryMatchId by remember { mutableStateOf<String?>(null) }
    var forceShowSummary by remember { mutableStateOf(false) }
    var swapMode by remember { mutableStateOf(false) }
    var selectedSwapIds by remember { mutableStateOf(setOf<Int>()) }

    val lastPlayTurn = remember(match.turnHistory) {
        match.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }?.turnNumber
    }
    val lastPlayCenterCoord = remember(match.turnHistory) {
        val play = match.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }?.action as? TurnAction.PlayWords
        val placements = play?.placements.orEmpty()
        if (placements.isEmpty()) null else placements[placements.size / 2].coord
    }
    val lastMoveCoords = remember(match.turnHistory) {
        val play = match.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }?.action as? TurnAction.PlayWords
        play?.placements?.map { it.coord }?.toSet().orEmpty()
    }
    val lastReversedArrows = remember(match.turnHistory) {
        val latestPlay = match.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }
            ?: return@remember emptyMap<Coord, String>()
        buildMap {
            for (fw in latestPlay.formedWords) {
                if (fw.isReversed && fw.coords.isNotEmpty()) {
                    put(fw.coords.first(), if (fw.axis == Axis.HORIZONTAL) "←" else "↑")
                }
            }
        }
    }
    var scorePopup by remember(match.matchId) { mutableStateOf<ScoreCelebrationPopup?>(null) }
    var lastPopupTurnNumber by remember(match.matchId) { mutableIntStateOf(match.turnHistory.size) }
    var previewingShift by remember(match.matchId, match.turnNumber) { mutableStateOf(false) }
    BackHandler {
        when {
            swapMode -> {
                swapMode = false
                selectedSwapIds = emptySet()
            }
            previewingShift -> {
                previewingShift = false
            }
            else -> onExitToHome()
        }
    }
    val pendingBoardShift = if (match.ruleset.isShiftyMode && match.status == MatchStatus.IN_PROGRESS) {
        match.pendingBoardShift
    } else null
    val turnsUntilShift = remember(match.turnNumber, match.status, match.ruleset.shiftyIntervalTurns, pendingBoardShift) {
        ShiftyBoardEngine.turnsUntilShift(match)
    }
    val justShiftedThisTurn = match.lastBoardShift?.executedAfterTurnNumber == match.turnNumber - 1
    var shiftExecutedBanner by remember(match.matchId) { mutableStateOf<String?>(null) }
    var lastNotifiedShiftTurn by remember(match.matchId) { mutableIntStateOf(match.lastBoardShift?.executedAfterTurnNumber ?: 0) }
    LaunchedEffect(match.matchId, match.lastBoardShift?.executedAfterTurnNumber) {
        val shifted = match.lastBoardShift ?: return@LaunchedEffect
        if (shifted.executedAfterTurnNumber > lastNotifiedShiftTurn && shifted.executedAfterTurnNumber == match.turnNumber - 1) {
            lastNotifiedShiftTurn = shifted.executedAfterTurnNumber
            val lineLabel = when {
                shifted.isRing -> res.getString(R.string.shifty_ring_label, shifted.ringSize, shifted.ringSize)
                shifted.axis == Axis.HORIZONTAL -> res.getString(R.string.shifty_row_label, shifted.index + 1)
                else -> res.getString(R.string.shifty_col_label, shiftyColLabel(shifted.index))
            }
            shiftExecutedBanner = res.getString(R.string.shifty_executed_toast, lineLabel, shifted.direction.arrowGlyph)
            hapticTick()
            delay(2600L)
            shiftExecutedBanner = null
        }
    }
    LaunchedEffect(match.matchId, match.turnHistory.size) {
        if (match.turnHistory.size > lastPopupTurnNumber) {
            lastPopupTurnNumber = match.turnHistory.size
            val latest = match.turnHistory.lastOrNull()
            val play = latest?.action as? TurnAction.PlayWords
            if (play != null && latest.scoreDelta > 0) {
                val palindromeWord = latest.formedWords
                    .filter { it.bidirectionalBonus == BidirectionalWordBonus.PALINDROME_TRIPLE }
                    .maxByOrNull { it.score }
                val bidirectionalWord = latest.formedWords
                    .filter { it.bidirectionalBonus == BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE }
                    .maxByOrNull { it.score }
                val isBingo = match.ruleset.fullRackBonus > 0 && play.placements.size >= match.ruleset.rackSize
                val popup = when {
                    palindromeWord != null -> {
                        if (accessibility.enableSoundEffects) GameSoundEffects.playPalindromeBonus()
                        ScoreCelebrationPopup(
                            scoreDelta = latest.scoreDelta,
                            kind = SpecialPlayKind.PALINDROME_TRIPLE,
                            highlightWord = palindromeWord.word
                        )
                    }
                    bidirectionalWord != null -> {
                        if (accessibility.enableSoundEffects) GameSoundEffects.playBidirectionalBonus()
                        ScoreCelebrationPopup(
                            scoreDelta = latest.scoreDelta,
                            kind = SpecialPlayKind.BIDIRECTIONAL_DOUBLE,
                            highlightWord = bidirectionalWord.reverseWord?.let { "${bidirectionalWord.word}/$it" }
                                ?: bidirectionalWord.word
                        )
                    }
                    isBingo -> ScoreCelebrationPopup(
                        scoreDelta = latest.scoreDelta,
                        kind = SpecialPlayKind.BINGO
                    )
                    else -> ScoreCelebrationPopup(
                        scoreDelta = latest.scoreDelta,
                        kind = SpecialPlayKind.STANDARD
                    )
                }
                scorePopup = popup
                delay(if (popup.kind == SpecialPlayKind.STANDARD) 1800L else 2500L)
                scorePopup = null
            }
        }
    }
    val hintCoords = remember(uiState.activeHint) {
        val hint = uiState.activeHint
        if (hint != null && hint.stage >= 2) hint.placements.map { it.coord }.toSet() else emptySet()
    }
    val hintAnchorCoord = remember(uiState.activeHint) {
        val hint = uiState.activeHint
        if (hint != null && hint.stage == 1 && !hint.isSwapOrPass) hint.anchorCoord else null
    }
    val hintDirectionGlyph = remember(uiState.activeHint) {
        val hint = uiState.activeHint ?: return@remember null
        when {
            hint.axis == Axis.HORIZONTAL && hint.isReversed -> "←"
            hint.axis == Axis.HORIZONTAL -> "→"
            hint.isReversed -> "↑"
            else -> "↓"
        }
    }

    val draftMap = remember(uiState.draftPlacements) {
        uiState.draftPlacements.associateBy { it.coord }
    }
    val draftTileIds = remember(uiState.draftPlacements) {
        uiState.draftPlacements.map { it.tile.id }.toSet()
    }
    val visibleSeatIndex = viewModel.visibleLocalSeatIndex(match)
    val isLocalTurn = viewModel.isLocalHumansTurn(match)
    val isPrivacyHandoffPending = uiState.handoffSeatName != null
    val lastTurnRecap = remember(match.turnHistory, match.seats, recapLanguageKey(res)) {
        match.turnHistory.lastOrNull()?.let { buildTurnRecapInfo(it, match.seats, res) }
    }
    val speakTurn = rememberLocalizedTtsSpeaker(
        enabled = accessibility.announceTurnsAloud || accessibility.showAccessibleNavigator,
        speechRate = accessibility.speechRate,
        appLanguageCode = accessibility.appLanguageCode
    )
    var pendingTurnRecap by remember(match.matchId) { mutableStateOf<TurnRecapInfo?>(null) }
    var playConfirmDialogVisible by remember(match.matchId) { mutableStateOf(false) }
    var showKeyboardShortcutsDialog by remember { mutableStateOf(false) }
    LaunchedEffect(pendingTurnRecap, playConfirmDialogVisible, showPassConfirmDialog, showKeyboardShortcutsDialog) {
        viewModel.setAccessibilityDialogClockPause(
            pendingTurnRecap != null || playConfirmDialogVisible || showPassConfirmDialog || showKeyboardShortcutsDialog
        )
    }
    DisposableEffect(match.matchId) {
        onDispose { viewModel.setAccessibilityDialogClockPause(false) }
    }
    var lastClarityTurnCount by remember(match.matchId) { mutableIntStateOf(match.turnHistory.size) }
    LaunchedEffect(match.matchId, match.turnHistory.size, accessibility.announceTurnsAloud, accessibility.pauseForTurnRecap) {
        if (match.turnHistory.size > lastClarityTurnCount) {
            lastClarityTurnCount = match.turnHistory.size
            val latest = match.turnHistory.lastOrNull()
            if (latest != null) {
                val recap = buildTurnRecapInfo(latest, match.seats, res)
                if (accessibility.announceTurnsAloud) {
                    speakTurn("${recap.headline}. ${recap.detail}")
                }
                if (accessibility.pauseForTurnRecap &&
                    !isPrivacyHandoffPending &&
                    match.status == MatchStatus.IN_PROGRESS &&
                    latest.seatIndex != visibleSeatIndex
                ) {
                    pendingTurnRecap = recap
                }
            }
        }
    }
    val rawSeatRack = if (isPrivacyHandoffPending) emptyList() else match.racks[visibleSeatIndex].orEmpty()
    val appliedBlankState = remember(match.board, rawSeatRack, uiState.draftBlankExchanges, isLocalTurn) {
        if (isLocalTurn && uiState.draftBlankExchanges.isNotEmpty()) {
            MatchEngine.applyBlankExchanges(match.board, rawSeatRack, uiState.draftBlankExchanges)
        } else null
    }
    val effectiveBoard = appliedBlankState?.first ?: board
    val effectiveSeatRack = remember(appliedBlankState, rawSeatRack, uiState.rackSortMode) {
        val base = appliedBlankState?.second ?: rawSeatRack
        if (appliedBlankState != null && uiState.rackSortMode.isDeterministic) {
            SharedBoardControls.sortRackTiles(base, uiState.rackSortMode)
        } else {
            base
        }
    }
    val activeRack = effectiveSeatRack.filterNot { it.id in draftTileIds }
    val stealableBlankCoords = remember(effectiveBoard, activeRack, match.ruleset.allowStealBlank, isLocalTurn) {
        if (match.ruleset.allowStealBlank && isLocalTurn) {
            MatchEngine.findStealableBlanks(effectiveBoard, activeRack).map { it.boardCoord }.toSet()
        } else emptySet()
    }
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
    val rackPriorityPadPx = with(density) { 12.dp.toPx() }
    val pointerInsideRackBand: Boolean = draggedTile != null &&
        !rackBoundsInRoot.isEmpty &&
        dragPointerInRoot.y >= rackBoundsInRoot.top - rackPriorityPadPx &&
        dragPointerInRoot.y <= rackBoundsInRoot.bottom + rackPriorityPadPx
    val dragAimPointInRoot = if (draggedTile != null) dragPointerInRoot - Offset(0f, dragLiftPx) else Offset.Zero
    val dragHoverCoord: Coord? = remember(draggedTile, pointerInsideRackBand, dragAimPointInRoot, boardBoundsInRoot, board, scale, pan) {
        if (draggedTile == null || pointerInsideRackBand || boardBoundsInRoot.isEmpty) null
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

    fun focusOnCoord(coord: Coord, targetScale: Float) {
        val clampedScale = targetScale.coerceIn(1f, 8f)
        val bounds = boardBoundsInRoot
        val (cx, cy) = BoardCoordinateMapper.panCenteringCoord(
            board = currentBoard,
            canvasWidth = bounds.width,
            canvasHeight = bounds.height,
            scale = clampedScale,
            coord = coord
        )
        scale = clampedScale
        pan = Offset(cx, cy)
    }

    fun toggleDoubleTapZoom(coord: Coord) {
        hapticTick()
        if (scale > defaultScale + 0.15f) {
            scale = defaultScale
            pan = Offset.Zero
        } else {
            focusOnCoord(coord, maxOf(defaultScale * 2.15f, 2.25f))
        }
    }

    fun finishTileDrag(releasePointerInRoot: Offset) {
        val tile = draggedTile ?: return
        draggedTile = null
        val releasedInRackBand = !rackBoundsInRoot.isEmpty &&
            releasePointerInRoot.y >= rackBoundsInRoot.top - rackPriorityPadPx &&
            releasePointerInRoot.y <= rackBoundsInRoot.bottom + rackPriorityPadPx
        if (releasedInRackBand) {
            val reorderTarget = findRackReorderTarget(releasePointerInRoot, tile.id)
            if (reorderTarget != null) {
                hapticTick()
                viewModel.reorderActiveRackTile(tile.id, reorderTarget)
            }
            return
        }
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
                    SeatScoreCard(
                        match = match,
                        seat = seat,
                        highContrast = highContrast,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { scoreBreakdownSeat = seat.seatIndex }
                    )
                }
            }
        } else {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(match.seats) { seat ->
                    SeatScoreCard(
                        match = match,
                        seat = seat,
                        highContrast = highContrast,
                        compact = true,
                        onClick = { scoreBreakdownSeat = seat.seatIndex }
                    )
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
            val displayBoard = remember(effectiveBoard, draftMap, previewingShift, pendingBoardShift, match.turnNumber) {
                if (previewingShift && pendingBoardShift != null) {
                    val withDrafts = if (draftMap.isEmpty()) {
                        effectiveBoard
                    } else {
                        val draftPlaced = draftMap.values.map { dp ->
                            val t = if (dp.tile.isBlank && !dp.assignedBlankSymbol.isNullOrEmpty()) {
                                dp.tile.copy(assignedBlankSymbol = dp.assignedBlankSymbol)
                            } else dp.tile
                            PlacedTile(dp.coord, t, match.turnNumber)
                        }
                        effectiveBoard.withPlacements(draftPlaced)
                    }
                    ShiftyBoardEngine.applyShift(withDrafts, pendingBoardShift, match.turnNumber).first
                } else {
                    effectiveBoard
                }
            }
            InteractiveBoardCanvas(
                board = displayBoard,
                draftMap = if (previewingShift) emptyMap() else draftMap,
                selectedCursor = if (previewingShift) null else uiState.selectedCursor,
                cursorAxis = uiState.cursorAxis,
                cursorStepDir = uiState.cursorStepDir,
                isDark = isDark,
                highContrast = highContrast,
                scale = scale,
                pan = pan,
                dragHoverCoord = if (previewingShift) null else dragHoverCoord,
                dragHoverValid = dragHoverValid,
                dragHoverSymbol = draggedTile?.let { if (it.isBlank) "?" else it.symbol },
                lastPlayTurn = lastPlayTurn,
                lastReversedArrows = lastReversedArrows,
                hintCoords = if (previewingShift) emptySet() else hintCoords,
                hintAnchorCoord = if (previewingShift) null else hintAnchorCoord,
                hintDirectionGlyph = hintDirectionGlyph,
                stealableBlankCoords = if (previewingShift) emptySet() else stealableBlankCoords,
                mysteryBonusSquares = match.ruleset.mysteryBonusSquares && match.status != MatchStatus.FINISHED,
                pendingBoardShift = pendingBoardShift,
                turnsUntilShift = turnsUntilShift,
                lastBoardShift = match.lastBoardShift,
                justShiftedThisTurn = justShiftedThisTurn,
                previewingShift = previewingShift,
                onTransform = { zoomDelta, panDelta ->
                    zoomPreservingCursor(scale * zoomDelta, extraPanDelta = panDelta)
                },
                onTapSquare = { coord ->
                    if (previewingShift) {
                        previewingShift = false
                        hapticTick()
                    } else if (coord in stealableBlankCoords && viewModel.stealBlankAt(coord)) {
                        hapticConfirm()
                    } else {
                        viewModel.tapBoardSquare(coord)
                    }
                },
                onDoubleTapSquare = { coord -> toggleDoubleTapZoom(coord) }
            )

            // Floating Live Score Badge anchored right beside the last placed draft tile (tap to inspect math)
            MatchFloatingScoreBadge(
                board = effectiveBoard,
                boardBoundsInRoot = boardBoundsInRoot,
                scale = scale,
                pan = pan,
                anchorCoord = uiState.draftPlacements.lastOrNull()?.coord,
                livePreview = uiState.livePreview,
                highContrast = highContrast,
                visible = draggedTile == null && uiState.draftPlacements.isNotEmpty(),
                onClick = { showDraftBreakdownDialog = true }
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

            // Floating animated score / BINGO / Palindrome ×3 / Mirror Pair ×2 celebration popup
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
                    SpecialPlayCelebrationBanner(popup = activePopup)
                }
            }

            // Shifty Mode executed shift toast pill
            val shiftToast = shiftExecutedBanner
            AnimatedVisibility(
                visible = shiftToast != null && activePopup == null,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
            ) {
                if (shiftToast != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary),
                        shadowElevation = 4.dp,
                        modifier = Modifier.testTag("match_shifty_toast")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                AppIcons.SwapHoriz,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = shiftToast,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }

            // Floating Progressive Hint Coach overlay OR AI commentary overlay (does NOT resize or change board zoom)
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
                            .testTag("match_hint_coach_banner")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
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
                                val hintText = when {
                                    uiState.hintLoading -> tr(R.string.match_hint_thinking)
                                    hint != null && !hint.isSwapOrPass && hint.stage == 1 -> {
                                        val coord = hint.anchorCoord
                                        val dirText = "${hintDirectionGlyph ?: "→"} ${
                                            AppLocalization.cursorDirectionLabel(
                                                res,
                                                hint.axis,
                                                if (hint.isReversed) -1 else 1
                                            )
                                        }"
                                        if (coord != null) {
                                            tr(R.string.match_hint_anchor_suggestion, dirText, coord.y + 1, coord.x + 1)
                                        } else {
                                            tr(R.string.match_hint_play_suggestion, hint.words.joinToString(" + "), hint.score)
                                        }
                                    }
                                    hint != null && !hint.isSwapOrPass -> tr(
                                        R.string.match_hint_play_suggestion,
                                        hint.words.joinToString(" + "),
                                        hint.score
                                    )
                                    else -> tr(R.string.match_hint_swap_suggestion)
                                }
                                Text(
                                    text = hintText,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f)
                                )
                                if (hint != null && !hint.isSwapOrPass && hint.stage == 1) {
                                    Button(
                                        onClick = {
                                            hapticTick()
                                            viewModel.revealSoloHintMove()
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("hint_reveal_move_button")
                                    ) { Text(tr(R.string.match_hint_reveal_btn)) }
                                } else if (hint != null && !hint.isSwapOrPass) {
                                    Button(
                                        onClick = {
                                            hapticConfirm()
                                            viewModel.applySoloHintToDraft()
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("hint_apply_button")
                                    ) { Text(tr(R.string.match_hint_apply_btn)) }
                                }
                                if (!uiState.hintLoading) {
                                    IconButton(
                                        onClick = { viewModel.dismissSoloHint() },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = tr(R.string.action_close),
                                            tint = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                }
                            }
                            val hint = uiState.activeHint
                            if (!uiState.hintLoading && hint != null && !hint.isSwapOrPass && hint.stage >= 2 && hint.leaveReasonCode != null) {
                                val reasonLine = AppLocalization.leaveReasonLabel(res, hint.leaveReasonCode, hint.keptLeaveSymbols)
                                val equityStr = if (hint.leaveEquity >= 0.0) "+%.1f".format(hint.leaveEquity) else "%.1f".format(hint.leaveEquity)
                                Text(
                                    text = tr(R.string.coach_leave_summary_line, reasonLine, equityStr),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FilterChip(
                                    selected = uiState.coachMode == RackLeaveEvaluator.CoachMode.MAX_POINTS,
                                    onClick = {
                                        hapticTick()
                                        viewModel.setCoachMode(RackLeaveEvaluator.CoachMode.MAX_POINTS)
                                    },
                                    label = {
                                        Text(
                                            tr(R.string.coach_mode_max_points),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("coach_mode_max_points_chip")
                                )
                                FilterChip(
                                    selected = uiState.coachMode == RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE,
                                    onClick = {
                                        hapticTick()
                                        viewModel.setCoachMode(RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE)
                                    },
                                    label = {
                                        Text(
                                            tr(R.string.coach_mode_strategic_leave),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("coach_mode_strategic_chip")
                                )
                                FilterChip(
                                    selected = uiState.coachMode == RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL,
                                    onClick = {
                                        hapticTick()
                                        viewModel.setCoachMode(RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL)
                                    },
                                    label = {
                                        Text(
                                            tr(R.string.coach_mode_defensive),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("coach_mode_defensive_chip")
                                )
                                FilterChip(
                                    selected = uiState.coachMode == RackLeaveEvaluator.CoachMode.BINGO_HUNTER,
                                    onClick = {
                                        hapticTick()
                                        viewModel.setCoachMode(RackLeaveEvaluator.CoachMode.BINGO_HUNTER)
                                    },
                                    label = {
                                        Text(
                                            tr(R.string.coach_mode_bingo_hunter),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("coach_mode_bingo_hunter_chip")
                                )
                            }
                            if (uiState.usedHintsInActiveMatch) {
                                Text(
                                    text = tr(R.string.match_hint_elo_frozen_note),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }
                } else if (uiState.activeCloudReaction != null) {
                    val reactionEvent = uiState.activeCloudReaction
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp, start = 16.dp, end = if (showMinimap) 126.dp else 16.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("cloud_reaction_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.ThumbUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = tr(
                                    R.string.reaction_banner_format,
                                    reactionEvent.senderName,
                                    AppLocalization.quickReactionLabel(res, reactionEvent.reactionId)
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            IconButton(
                                onClick = { viewModel.dismissCloudReaction() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = tr(R.string.action_close),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                } else if (!accessibility.distractionFreeHud) {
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
                        val blocked = board.isBlocked(dragHoverCoord)
                        val occupied = board.tileAt(dragHoverCoord) != null || dragHoverCoord in draftMap
                        val reason = when {
                            blocked -> res.getString(R.string.err_move_square_blocked)
                            occupied -> res.getString(R.string.match_drag_square_occupied)
                            else -> res.getString(R.string.match_drag_single_line)
                        }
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
                                preview.formedWords.joinToString(" + ") { it.displayLabel() },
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
        MatchRackAndActionsPanel(
            match = match,
            uiState = uiState,
            viewModel = viewModel,
            accessibility = accessibility,
            highContrast = highContrast,
            isLocalTurn = isLocalTurn,
            activeRack = activeRack,
            tileDp = tileDp,
            useFlowRack = useFlowRack,
            scale = scale,
            defaultScale = defaultScale,
            pan = pan,
            lastPlayCenterCoord = lastPlayCenterCoord,
            swapMode = swapMode,
            selectedSwapIds = selectedSwapIds,
            draggedTile = draggedTile,
            rackReorderTargetTileId = rackReorderTargetTileId,
            rackTileBounds = rackTileBounds,
            onRackBoundsChanged = { rackBoundsInRoot = it },
            onZoomIn = { zoomPreservingCursor(scale * 1.3f) },
            onZoomOut = { zoomPreservingCursor(scale / 1.3f) },
            onResetZoom = {
                scale = defaultScale
                pan = Offset.Zero
            },
            onFocusLastPlay = { focusCoord ->
                val isZoomedOrPanned = abs(scale - defaultScale) > 0.08f || pan != Offset.Zero
                if (isZoomedOrPanned && scale >= 1.8f) {
                    scale = defaultScale
                    pan = Offset.Zero
                } else {
                    focusOnCoord(focusCoord, maxOf(defaultScale * 1.9f, 2.0f))
                }
            },
            onSetSwapMode = { swapMode = it },
            onSetSelectedSwapIds = { selectedSwapIds = it },
            onShowPassConfirm = { showPassConfirmDialog = true },
            onStartTileDrag = { tile, pos ->
                draggedTile = tile
                dragPointerInRoot = pos
            },
            onUpdateTileDrag = { pos -> dragPointerInRoot = pos },
            onFinishTileDrag = { pos -> finishTileDrag(pos) },
            onCancelTileDrag = { draggedTile = null },
            onHapticTick = { hapticTick() },
            onHapticConfirm = { hapticConfirm() },
            onHapticReject = { hapticReject() },
            onShowSummary = { forceShowSummary = true },
            onReplaySameTiles = {
                forceShowSummary = false
                dismissedSummaryMatchId = null
                viewModel.replayCurrentMatchWithSameTiles()
            },
            onRematch = {
                forceShowSummary = false
                viewModel.rematchCurrentMatch()
            },
            onExitToHome = onExitToHome,
            onPlayConfirmVisibleChanged = { playConfirmDialogVisible = it }
        )
    }

    @Composable
    fun AccessibleNavigatorArea(modifier: Modifier = Modifier) {
        if (!accessibility.showAccessibleNavigator || match.status != MatchStatus.IN_PROGRESS || isPrivacyHandoffPending) return
        val cursorCoord = uiState.selectedCursor ?: Coord(effectiveBoard.width / 2, effectiveBoard.height / 2)
        val squareDesc = describeBoardSquare(
            res = res,
            board = effectiveBoard,
            draftMap = draftMap,
            coord = cursorCoord,
            isLastMove = cursorCoord in lastMoveCoords,
            mysteryBonusSquares = match.ruleset.mysteryBonusSquares
        )
        val dirLabel = AppLocalization.cursorDirectionLabel(res, uiState.cursorAxis, uiState.cursorStepDir)
        AccessibleBoardNavigatorPanel(
            squareDescription = squareDesc,
            directionLabel = dirLabel,
            hasLastMove = lastPlayCenterCoord != null,
            largeTouchTargets = accessibility.largeTouchTargets,
            highContrast = highContrast,
            onStep = { dx, dy ->
                hapticTick()
                val nextCoord = stepBoardCursor(effectiveBoard, cursorCoord, dx, dy)
                viewModel.moveCursorBy(dx, dy)
                if (accessibility.announceTurnsAloud) {
                    speakTurn(
                        describeBoardSquare(
                            res = res,
                            board = effectiveBoard,
                            draftMap = draftMap,
                            coord = nextCoord,
                            isLastMove = nextCoord in lastMoveCoords,
                            mysteryBonusSquares = match.ruleset.mysteryBonusSquares
                        )
                    )
                }
            },
            onToggleDirection = {
                hapticTick()
                viewModel.toggleCursorDirection()
            },
            onJumpNextAnchor = {
                hapticTick()
                val anchor = findNextAnchorSquare(effectiveBoard, uiState.selectedCursor)
                if (anchor != null) {
                    viewModel.jumpCursorTo(anchor)
                    speakTurn(
                        describeBoardSquare(
                            res = res,
                            board = effectiveBoard,
                            draftMap = draftMap,
                            coord = anchor,
                            isLastMove = anchor in lastMoveCoords,
                            mysteryBonusSquares = match.ruleset.mysteryBonusSquares
                        )
                    )
                }
            },
            onJumpLastPlay = {
                hapticTick()
                lastPlayCenterCoord?.let { target ->
                    viewModel.jumpCursorTo(target)
                    focusOnCoord(target, maxOf(defaultScale * 1.7f, 1.8f))
                    speakTurn(
                        describeBoardSquare(
                            res = res,
                            board = effectiveBoard,
                            draftMap = draftMap,
                            coord = target,
                            isLastMove = true,
                            mysteryBonusSquares = match.ruleset.mysteryBonusSquares
                        )
                    )
                }
            },
            onReadSquare = {
                hapticTick()
                speakTurn(squareDesc)
            },
            onReadRack = {
                hapticTick()
                speakTurn(describeRack(res, activeRack))
            },
            onReadBoardSummary = {
                hapticTick()
                speakTurn(describeBoardSummary(res, match, visibleSeatIndex))
            },
            modifier = modifier
        )
    }

    LaunchedEffect(uiState.selectedCursor, accessibility.autoZoomToCursor) {
        if (accessibility.autoZoomToCursor && match.status == MatchStatus.IN_PROGRESS && !isPrivacyHandoffPending) {
            uiState.selectedCursor?.let { target ->
                focusOnCoord(target, maxOf(scale, defaultScale * 1.65f, 1.65f))
            }
        }
    }

    val keyboardFocusRequester = remember { FocusRequester() }
    val anyModalOpen = showOverrideDialog || showHelpDialog || showPassConfirmDialog || showKeyboardShortcutsDialog ||
        showBagHistoryDialog || showDraftBreakdownDialog || showWebHostDialog ||
        showSmsSendTurnDialog || showSmsImportTurnDialog || showNfcTurnDialog || uiState.pendingBlankCoord != null ||
        uiState.pendingAmbiguousLoop != null || uiState.inspectedTile != null ||
        uiState.handoffSeatName != null || (match.status == MatchStatus.FINISHED && (dismissedSummaryMatchId != match.matchId || forceShowSummary))

    LaunchedEffect(match.matchId, anyModalOpen) {
        if (!anyModalOpen) {
            try { keyboardFocusRequester.requestFocus() } catch (_: Throwable) {}
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(keyboardFocusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (anyModalOpen || swapMode || ev.type != KeyEventType.KeyDown) {
                    return@onPreviewKeyEvent false
                }
                if (ev.isCtrlPressed && !ev.isAltPressed && !ev.isMetaPressed && ev.key == Key.Z) {
                    if (viewModel.recallLastDraftTile()) {
                        hapticTick()
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (ev.isAltPressed && !ev.isCtrlPressed && !ev.isMetaPressed) {
                    return@onPreviewKeyEvent when (ev.key) {
                        Key.N -> {
                            val anchor = findNextAnchorSquare(effectiveBoard, uiState.selectedCursor)
                            if (anchor != null) {
                                hapticTick()
                                viewModel.jumpCursorTo(anchor)
                                speakTurn(
                                    describeBoardSquare(
                                        res = res,
                                        board = effectiveBoard,
                                        draftMap = draftMap,
                                        coord = anchor,
                                        isLastMove = anchor in lastMoveCoords,
                                        mysteryBonusSquares = match.ruleset.mysteryBonusSquares
                                    )
                                )
                                true
                            } else false
                        }
                        Key.L -> {
                            lastPlayCenterCoord?.let { target ->
                                hapticTick()
                                viewModel.jumpCursorTo(target)
                                focusOnCoord(target, maxOf(defaultScale * 1.7f, 1.8f))
                                speakTurn(
                                    describeBoardSquare(
                                        res = res,
                                        board = effectiveBoard,
                                        draftMap = draftMap,
                                        coord = target,
                                        isLastMove = true,
                                        mysteryBonusSquares = match.ruleset.mysteryBonusSquares
                                    )
                                )
                                true
                            } ?: false
                        }
                        Key.R -> {
                            hapticTick()
                            speakTurn(describeRack(res, activeRack))
                            true
                        }
                        Key.B -> {
                            hapticTick()
                            speakTurn(describeBoardSummary(res, match, visibleSeatIndex))
                            true
                        }
                        else -> false
                    }
                }
                if (ev.isCtrlPressed || ev.isAltPressed || ev.isMetaPressed) {
                    return@onPreviewKeyEvent false
                }
                when (ev.key) {
                    Key.F1 -> { showKeyboardShortcutsDialog = true; true }
                    Key.PageDown -> {
                        val anchor = findNextAnchorSquare(effectiveBoard, uiState.selectedCursor)
                        if (anchor != null) {
                            hapticTick()
                            viewModel.jumpCursorTo(anchor)
                            true
                        } else false
                    }
                    Key.PageUp -> {
                        lastPlayCenterCoord?.let { target ->
                            hapticTick()
                            viewModel.jumpCursorTo(target)
                            focusOnCoord(target, maxOf(defaultScale * 1.7f, 1.8f))
                            true
                        } ?: false
                    }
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
                        if (cp == '?'.code) {
                            showKeyboardShortcutsDialog = true
                            true
                        } else if (isLocalTurn && cp > 0 && Character.isLetter(cp)) {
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
                            Text(
                                match.ruleset.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val bagLine = tr(R.string.match_tiles_left_bag, match.remainingBagCount)
                            val dirTag = buildString {
                                if (match.ruleset.allowReverseHorizontal) append("←")
                                if (match.ruleset.allowReverseVertical) {
                                    if (isNotEmpty()) append(" ")
                                    append("↑")
                                }
                            }
                            val subtitleParts = buildList {
                                add(bagLine)
                                if (dirTag.isNotEmpty()) add(dirTag)
                                if (match.ruleset.hasOppositeDirections && match.ruleset.doubleBidirectionalWords) add("↔×2")
                                if (match.ruleset.hasOppositeDirections && match.ruleset.triplePalindromeWords) add("×3")
                                if (match.ruleset.allowStealBlank) add("⇄")
                                if (match.ruleset.isShiftyMode) add(tr(R.string.shifty_short_badge, match.ruleset.shiftyIntervalTurns))
                                if (uiState.isReplayingSameTiles) add(tr(R.string.replay_same_tiles_badge))
                                if (uiState.usedHintsInActiveMatch) add(tr(R.string.match_hints_unrated_badge))
                                if (match.eloFrozen) add(tr(R.string.elo_frozen_badge))
                            }.joinToString("  •  ")
                            Text(
                                subtitleParts,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onExitToHome, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back_home))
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
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("match_hint_button")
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
                        Box {
                            IconButton(
                                onClick = { showMatchOverflowMenu = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("match_overflow_menu_button")
                            ) {
                                Icon(Icons.Default.MoreVert, contentDescription = tr(R.string.match_help_btn))
                            }
                            DropdownMenu(
                                expanded = showMatchOverflowMenu,
                                onDismissRequest = { showMatchOverflowMenu = false }
                            ) {
                                if (uiState.webHostRunning && uiState.webHostUrls.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(tr(R.string.match_a11y_web_address)) },
                                        leadingIcon = { Icon(AppIcons.Language, contentDescription = null) },
                                        onClick = {
                                            showMatchOverflowMenu = false
                                            showWebHostDialog = true
                                        }
                                    )
                                }
                                if (match.status != MatchStatus.FINISHED && match.seats.count { it.kind == PlayerKind.HUMAN } >= 2) {
                                    DropdownMenuItem(
                                        text = { Text(tr(R.string.sync_method_menu_item)) },
                                        leadingIcon = { Icon(AppIcons.SwapHoriz, contentDescription = null) },
                                        onClick = {
                                            showMatchOverflowMenu = false
                                            showChangeSyncMethodDialog = true
                                        },
                                        modifier = Modifier.testTag("match_change_sync_method_menu_item")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.sms_turn_send_btn)) },
                                    leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        showSmsSendTurnDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.sms_turn_import_btn)) },
                                    leadingIcon = { Icon(AppIcons.ContentCopy, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        showSmsImportTurnDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.nfc_turn_handoff_title)) },
                                    leadingIcon = { Icon(AppIcons.Nfc, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        showNfcTurnDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.qr_turn_show_btn)) },
                                    leadingIcon = { Icon(AppIcons.QrCode, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        showQrTurnSendDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.qr_turn_scan_btn)) },
                                    leadingIcon = { Icon(AppIcons.QrCode, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        showQrTurnScanDialog = true
                                    }
                                )
                                if (uiState.connectionMode != ConnectionMode.UHF_RADIO) {
                                    DropdownMenuItem(
                                        text = { Text(tr(R.string.uhf_enable_in_match_btn)) },
                                        leadingIcon = { Icon(AppIcons.Sensors, contentDescription = null) },
                                        onClick = {
                                            showMatchOverflowMenu = false
                                            viewModel.switchActiveMatchSyncMode(ConnectionMode.UHF_RADIO)
                                        }
                                    )
                                }
                                if (match.status == MatchStatus.IN_PROGRESS && match.seats.count { it.kind == PlayerKind.HUMAN } >= 2) {
                                    DropdownMenuItem(
                                        text = { Text(tr(R.string.seat_switch_menu_item)) },
                                        leadingIcon = { Icon(AppIcons.Groups, contentDescription = null) },
                                        onClick = {
                                            showMatchOverflowMenu = false
                                            showSeatScopeSwitchDialog = true
                                        }
                                    )
                                }
                                if (!match.ruleset.overrideLock) {
                                    DropdownMenuItem(
                                        text = { Text(tr(R.string.match_words_btn)) },
                                        leadingIcon = { Icon(AppIcons.Rule, contentDescription = null) },
                                        onClick = {
                                            showMatchOverflowMenu = false
                                            showOverrideDialog = true
                                        }
                                    )
                                }
                                if (board.width > 15 || board.height > 15) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (showMinimap) tr(R.string.match_a11y_hide_map) else tr(R.string.match_a11y_show_map)
                                            )
                                        },
                                        leadingIcon = { Icon(AppIcons.Map, contentDescription = null) },
                                        onClick = {
                                            showMatchOverflowMenu = false
                                            showMinimap = !showMinimap
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.a11y_shortcuts_menu_item)) },
                                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        showKeyboardShortcutsDialog = true
                                    },
                                    modifier = Modifier.testTag("match_keyboard_shortcuts_menu_item")
                                )
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.guide_home_btn)) },
                                    leadingIcon = { Icon(AppIcons.MenuBook, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        onOpenGuide()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tr(R.string.match_help_btn)) },
                                    leadingIcon = { Icon(AppIcons.HelpOutline, contentDescription = null) },
                                    onClick = {
                                        showMatchOverflowMenu = false
                                        showHelpDialog = true
                                    }
                                )
                            }
                        }
                    }
                )
            }
        ) { padding ->
            AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
                Column(Modifier.fillMaxSize()) {
                    // Visible Sync Status Pill for non-same-device multiplayer (1-tap Change Sync Method)
                    val isRemoteMultiplayer = match.status != MatchStatus.FINISHED &&
                        uiState.connectionMode != ConnectionMode.PASS_AND_PLAY &&
                        match.seats.count { it.kind == PlayerKind.HUMAN } >= 2
                    if (isRemoteMultiplayer) {
                        MatchSyncStatusPill(
                            uiState = uiState,
                            isDisconnected = match.status == MatchStatus.PAUSED_DISCONNECTED,
                            onChangeSyncClick = { showChangeSyncMethodDialog = true }
                        )
                    }

                    // Pending Mid-Match Player Location Switch Proposal / Veto Banner
                    match.pendingSeatChangeProposal?.let { proposal ->
                        val targetName = match.seats.getOrNull(proposal.targetSeatIndex)?.displayName ?: "Player"
                        val scopeLabel = when (proposal.newScope) {
                            SeatControlScope.THIS_DEVICE -> tr(R.string.seat_scope_this_device)
                            SeatControlScope.SAME_ROOM -> tr(R.string.seat_scope_same_room)
                            SeatControlScope.REMOTE -> tr(R.string.seat_scope_remote)
                        }
                        val isVetoed = proposal.vetoedBySeat != null
                        Surface(
                            color = if (isVetoed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("seat_switch_proposal_banner")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (isVetoed) {
                                        val vetoName = match.seats.getOrNull(proposal.vetoedBySeat!!)?.displayName ?: "Player"
                                        tr(R.string.seat_switch_vetoed_status, vetoName)
                                    } else {
                                        tr(R.string.seat_switch_proposal_banner, targetName, scopeLabel)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isVetoed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isVetoed) {
                                    TextButton(onClick = { viewModel.dismissSeatScopeProposal() }) {
                                        Text(tr(R.string.action_close))
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = { viewModel.voteOnSeatScopeChange(approve = true) },
                                        modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("seat_switch_approve_btn")
                                    ) { Text(tr(R.string.seat_switch_approve_btn)) }
                                    OutlinedButton(
                                        onClick = { viewModel.voteOnSeatScopeChange(approve = false) },
                                        modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("seat_switch_veto_btn")
                                    ) { Text(tr(R.string.seat_switch_veto_btn)) }
                                }
                            }
                        }
                    }

                    // SMS / MMS / RCS Turn-by-Turn Action Bar
                    if (uiState.connectionMode == ConnectionMode.SMS_MMS_RCS) {
                        val waitingForRemote = !isLocalTurn && match.status == MatchStatus.IN_PROGRESS
                        Surface(
                            color = if (waitingForRemote) {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("match_sms_turn_bar")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Email,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = tr(
                                        if (waitingForRemote) R.string.sms_turn_waiting_bar_label else R.string.sms_turn_bar_label,
                                        match.activePlayerSeat.displayName
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (waitingForRemote) {
                                    Button(
                                        onClick = { showSmsSendTurnDialog = true },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 36.dp)
                                            .testTag("match_sms_send_turn_btn")
                                    ) {
                                        Text(
                                            tr(R.string.sms_turn_send_short_btn),
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = { showSmsSendTurnDialog = true },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 36.dp)
                                            .testTag("match_sms_send_turn_btn")
                                    ) {
                                        Text(
                                            tr(R.string.sms_turn_send_short_btn),
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = { showSmsImportTurnDialog = true },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 36.dp)
                                        .testTag("match_sms_import_turn_btn")
                                ) {
                                    Text(
                                        tr(R.string.sms_turn_import_short_btn),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }

                    // UHF / Narrowband Voice Audio Multiplayer Transceiver Bar
                    if (uiState.connectionMode == ConnectionMode.UHF_RADIO) {
                        UhfMatchTransceiverBar(
                            activePlayerName = match.activePlayerSeat.displayName,
                            selectedBand = uiState.uhfBand,
                            onToggleBand = {
                                val next = when (uiState.uhfBand) {
                                    com.competitivewords.core.util.UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC ->
                                        com.competitivewords.core.util.UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK
                                    com.competitivewords.core.util.UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK ->
                                        com.competitivewords.core.util.UhfAcousticModem.UhfBand.NARROWBAND_VOICE
                                    com.competitivewords.core.util.UhfAcousticModem.UhfBand.NARROWBAND_VOICE ->
                                        com.competitivewords.core.util.UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC
                                }
                                viewModel.setUhfBand(next)
                            },
                            onExportTurnBytes = { viewModel.exportActiveMatchUhfBytes() },
                            onImportTurnBytes = { bytes -> viewModel.importUhfTurnBytes(bytes) },
                            onOpenNfcHandoff = { showNfcTurnDialog = true },
                            onOpenQrTurn = { showQrTurnSendDialog = true }
                        )
                    }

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
                                        tr(R.string.series_scoreboard, series.targetWins, series.humanWins, series.opponentWins)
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

                    // Persistent Between-Turn Clarity Banner (Accessibility)
                    if (accessibility.showTurnSummaryBanner && !accessibility.distractionFreeHud && lastTurnRecap != null && !isPrivacyHandoffPending) {
                        LastTurnClarityBanner(
                            recap = lastTurnRecap,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }

                    // Visual Sound & Timer Status Cues for Deaf / Hard-of-Hearing players
                    if (accessibility.visualAudioCues && match.status == MatchStatus.IN_PROGRESS && !isPrivacyHandoffPending) {
                        val activeClockMs = match.remainingClockMillis[match.activeSeatIndex]
                        val isLowClock = match.ruleset.matchClock.mode != MatchClockMode.NONE &&
                            activeClockMs != null &&
                            activeClockMs in 1L..15_000L
                        val cuePair: Pair<String, VisualCueKind>? = when {
                            isLowClock -> tr(
                                R.string.a11y_visual_cue_low_clock,
                                (activeClockMs / 1000L).coerceAtLeast(1L).toInt()
                            ) to VisualCueKind.LOW_CLOCK
                            uiState.livePreview is MatchEngine.MovePreviewResult.Invalid -> tr(
                                R.string.match_preview_invalid,
                                AppLocalization.invalidMoveMessage(res, uiState.livePreview)
                            ) to VisualCueKind.ERROR_ALERT
                            uiState.livePreview is MatchEngine.MovePreviewResult.Valid -> tr(
                                R.string.match_preview_valid,
                                uiState.livePreview.formedWords.joinToString(" + ") { it.displayLabel() },
                                uiState.livePreview.totalScore
                            ) to VisualCueKind.VALID_PLAY
                            isLocalTurn -> tr(R.string.a11y_visual_cue_your_turn) to VisualCueKind.TURN_READY
                            else -> null
                        }
                        cuePair?.let { (cueText, cueKind) ->
                            VisualAudioCueBanner(
                                cueText = cueText,
                                kind = cueKind,
                                highContrast = highContrast,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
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
                                // The last play went out: the match ends once it is accepted (a pass).
                                if (MatchEngine.isGoingOutChallengePending(match)) {
                                    OutlinedButton(
                                        onClick = {
                                            hapticConfirm()
                                            viewModel.passTurn()
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.defaultMinSize(minHeight = 40.dp)
                                    ) {
                                        Text(tr(R.string.match_challenge_accept))
                                    }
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
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = { showChangeSyncMethodDialog = true },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 40.dp)
                                        .testTag("match_disconnected_switch_sync_btn")
                                ) {
                                    Text(tr(R.string.sync_method_menu_item), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    // Shifty Mode Live Telegraph Countdown & Post-Shift Preview Bar
                    if (pendingBoardShift != null && turnsUntilShift != null) {
                        val isImminent = turnsUntilShift == 1
                        val lineLabel = when {
                            pendingBoardShift.isRing -> tr(R.string.shifty_ring_label, pendingBoardShift.ringSize, pendingBoardShift.ringSize)
                            pendingBoardShift.axis == Axis.HORIZONTAL -> tr(R.string.shifty_row_label, pendingBoardShift.index + 1)
                            else -> tr(R.string.shifty_col_label, shiftyColLabel(pendingBoardShift.index))
                        }
                        val bannerContainer = when {
                            previewingShift -> MaterialTheme.colorScheme.primaryContainer
                            isImminent -> MaterialTheme.colorScheme.tertiaryContainer
                            else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                        }
                        val bannerOnContainer = when {
                            previewingShift -> MaterialTheme.colorScheme.onPrimaryContainer
                            isImminent -> MaterialTheme.colorScheme.onTertiaryContainer
                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                        }
                        Surface(
                            color = bannerContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("match_shifty_telegraph_bar")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = if (previewingShift) MaterialTheme.colorScheme.primary
                                    else if (isImminent) MaterialTheme.colorScheme.tertiary
                                    else MaterialTheme.colorScheme.secondary,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = pendingBoardShift.direction.arrowGlyph,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (previewingShift) MaterialTheme.colorScheme.onPrimary
                                        else if (isImminent) MaterialTheme.colorScheme.onTertiary
                                        else MaterialTheme.colorScheme.onSecondary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(1.dp)
                                ) {
                                    Text(
                                        text = if (previewingShift) {
                                            tr(R.string.shifty_previewing_banner, lineLabel, pendingBoardShift.direction.arrowGlyph)
                                        } else {
                                            tr(R.string.shifty_telegraph_banner, lineLabel, pendingBoardShift.direction.arrowGlyph)
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = bannerOnContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isImminent) {
                                            tr(R.string.shifty_countdown_imminent)
                                        } else {
                                            tr(R.string.shifty_countdown_turns, turnsUntilShift)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isImminent) FontWeight.ExtraBold else FontWeight.Medium,
                                        color = bannerOnContainer.copy(alpha = 0.88f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = {
                                        previewingShift = !previewingShift
                                        hapticTick()
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 36.dp)
                                        .testTag("match_shifty_preview_btn")
                                ) {
                                    Icon(
                                        AppIcons.Visibility,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = tr(if (previewingShift) R.string.shifty_preview_exit_btn else R.string.shifty_preview_btn),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    if (metrics.useTwoPaneLayout) {
                        // Two-Pane Foldable / Tablet / Large Display Layout (hinge-safe center gutter)
                        HingeAwareTwoPaneRow(
                            metrics = metrics,
                            modifier = Modifier.fillMaxSize(),
                            firstWeight = 1.35f,
                            secondWeight = 0.85f,
                            secondMinWidth = 310.dp,
                            secondMaxWidth = 440.dp,
                            first = { BoardArea(modifier = Modifier.fillMaxSize()) },
                            second = {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(end = 12.dp, top = 8.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    ScoreboardSection(verticalList = true)
                                    HorizontalDivider()
                                    AccessibleNavigatorArea()
                                    RackAndActionsArea(useFlowRack = true)
                                }
                            }
                        )
                    } else {
                        // Compact Portrait Phone Layout
                        ScoreboardSection(verticalList = false)
                        if (uiState.activeFirebaseRoom != null) {
                            CloudQuickReactionsBar(
                                onSendReaction = { reaction ->
                                    hapticTick()
                                    viewModel.sendCloudReaction(reaction)
                                }
                            )
                        }
                        BoardArea(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                        AccessibleNavigatorArea(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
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
        val basePrimaryUrl = uiState.webHostUrls.firstOrNull() ?: "http://localhost:8080"
        val shareablePrimaryUrl = if (uiState.webHostRequirePin && uiState.webHostJoinPin.isNotBlank()) {
            "$basePrimaryUrl/?pin=${uiState.webHostJoinPin}"
        } else {
            basePrimaryUrl
        }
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
                    if (uiState.webHostRequirePin && uiState.webHostJoinPin.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = tr(R.string.web_pin_badge, uiState.webHostJoinPin),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                    QrCodeCard(
                        url = shareablePrimaryUrl,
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
                    WebHostCertificateNote(uiState.webHostCertFingerprint)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(shareablePrimaryUrl))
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

    // Played Tile Inspector Dialog (shows who played words with that letter, score breakdown & licensed definitions)
    uiState.inspectedTile?.let { inspection ->
        PlayedTileInspectionDialog(
            inspection = inspection,
            highContrast = highContrast,
            languageCode = match.ruleset.languageCodes.firstOrNull() ?: "en",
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

    // Mid-Match Human Player Location Switch Dialog (Freeze Elo warning + min 1 This Device + Remote/Room veto)
    if (showSeatScopeSwitchDialog) {
        val humanSeats = match.seats.filter { it.kind == PlayerKind.HUMAN }
        AlertDialog(
            onDismissRequest = { showSeatScopeSwitchDialog = false },
            title = { Text(tr(R.string.seat_switch_dialog_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(R.string.seat_switch_elo_warning),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Text(
                        text = tr(R.string.seat_switch_veto_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    for (seat in humanSeats) {
                        val localHumanCount = humanSeats.count { it.controlScope == SeatControlScope.THIS_DEVICE }
                        val isOnlyLocal = seat.controlScope == SeatControlScope.THIS_DEVICE && localHumanCount <= 1
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(seat.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        SeatControlScope.THIS_DEVICE to tr(R.string.seat_scope_this_device),
                                        SeatControlScope.SAME_ROOM to tr(R.string.seat_scope_same_room),
                                        SeatControlScope.REMOTE to tr(R.string.seat_scope_remote)
                                    ).forEach { (scope, label) ->
                                        val selected = seat.controlScope == scope
                                        val disabled = isOnlyLocal && scope != SeatControlScope.THIS_DEVICE
                                        FilterChip(
                                            selected = selected,
                                            enabled = !disabled,
                                            onClick = {
                                                if (!selected) {
                                                    viewModel.proposeMidMatchSeatScopeChange(seat.seatIndex, scope)
                                                    showSeatScopeSwitchDialog = false
                                                }
                                            },
                                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showSeatScopeSwitchDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_close)) }
            }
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

    // Pass-and-Play Privacy Handoff Cover (opaque full-screen cover hides board & rack while clock stays paused)
    uiState.handoffSeatName?.let { nextName ->
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxSize()
                .testTag("match_handoff_cover")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = tr(R.string.match_handoff_title, nextName),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = tr(R.string.match_handoff_body, nextName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                        )
                        Button(
                            onClick = { viewModel.dismissHandoffScreen() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minWidth = 120.dp, minHeight = 56.dp)
                                .testTag("match_handoff_ready_btn")
                        ) {
                            Text(
                                text = tr(R.string.match_handoff_ready),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    // Manually dismissed Between-Turn Recap Dialog (Accessibility)
    pendingTurnRecap?.let { recap ->
        if (!isPrivacyHandoffPending) {
            BetweenTurnRecapDialog(
                recap = recap,
                onDismiss = { pendingTurnRecap = null }
            )
        }
    }

    // Mid-game Fair Tile Bag & Turn History Dialog (Issue #7) — suppressed during Pass-and-Play privacy handoff
    if (showBagHistoryDialog && !isPrivacyHandoffPending) {
        BagAndHistoryDialog(
            match = match,
            viewerSeatIndex = visibleSeatIndex,
            onDismiss = { showBagHistoryDialog = false }
        )
    }

    // Pre-Submit Score Breakdown Dialog (opened by tapping the floating +pts score pill)
    if (showDraftBreakdownDialog && !isPrivacyHandoffPending) {
        val validPreview = uiState.livePreview as? MatchEngine.MovePreviewResult.Valid
        if (validPreview != null && uiState.draftPlacements.isNotEmpty()) {
            val draftTilesByCoord = remember(uiState.draftPlacements) {
                uiState.draftPlacements.associate { dp ->
                    dp.coord to if (dp.tile.isBlank) dp.tile.copy(assignedBlankSymbol = dp.assignedBlankSymbol) else dp.tile
                }
            }
            val breakdowns = remember(match, draftTilesByCoord, validPreview, uiState.draftBlankExchanges) {
                TileInspector.buildDraftBreakdowns(
                    state = match,
                    draftPlacements = draftTilesByCoord,
                    preview = validPreview,
                    blankExchanges = uiState.draftBlankExchanges
                )
            }
            DraftScoreBreakdownDialog(
                breakdowns = breakdowns,
                fullRackBonus = validPreview.fullRackBonusAwarded,
                totalScore = validPreview.totalScore,
                highContrast = highContrast,
                mysteryBonusSquares = match.ruleset.mysteryBonusSquares,
                onDismiss = { showDraftBreakdownDialog = false }
            )
        } else {
            showDraftBreakdownDialog = false
        }
    }

    // End-of-Game Summary & One-Tap Rematch Dialog (Issues #8, #11, #31, #34)
    if (match.status == MatchStatus.FINISHED && (dismissedSummaryMatchId != match.matchId || forceShowSummary)) {
        MatchSummaryDialog(
            match = match,
            canRematch = viewModel.canRematch(match),
            isSoloVsAi = viewModel.isSoloVsAiMatch(match),
            coachingLoading = uiState.coachingLoading,
            missedPlay = uiState.missedPlayCoaching,
            missedPlays = uiState.missedPlaysCoaching,
            coachingEvaluated = uiState.coachingEvaluatedMatchId == match.matchId,
            newlyUnlockedBadges = if (uiState.newlyUnlockedMatchId == match.matchId) uiState.newlyUnlockedBadges else emptyList(),
            activeSeries = uiState.activeSeries,
            isReplay = uiState.isReplayingSameTiles,
            usedHints = uiState.usedHintsInActiveMatch,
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
            onShowScoreBreakdown = { seatIdx ->
                scoreBreakdownSeat = seatIdx
            },
            onExitToHome = {
                forceShowSummary = false
                dismissedSummaryMatchId = match.matchId
                onExitToHome()
            }
        )
    }

    // Complete Per-Player Score Breakdown Dialog (tapped from any score card or match summary)
    scoreBreakdownSeat?.let { initialSeat ->
        if (!isPrivacyHandoffPending) {
            PlayerScoreBreakdownDialog(
                seats = match.seats,
                scores = match.scores,
                initialSeatIndex = initialSeat,
                entriesForSeat = { seatIdx -> ScoreBreakdownBuilder.fromMatchState(match, seatIdx) },
                onDismiss = { scoreBreakdownSeat = null }
            )
        }
    }

    if (showSmsSendTurnDialog) {
        val exported = remember(match.matchId, match.turnNumber, match.activeSeatIndex, match.status) {
            viewModel.exportActiveMatchMessageTurn()
        }
        if (exported != null) {
            MessageTurnSendDialog(
                match = match,
                turnCode = exported.first,
                smsBody = exported.second,
                boardTheme = accessibility.boardTheme,
                tileTheme = accessibility.tileTheme,
                onDismiss = {
                    showSmsSendTurnDialog = false
                    smsSendSwitchesSyncMode = false
                },
                onSent = {
                    if (smsSendSwitchesSyncMode) viewModel.switchActiveMatchSyncMode(ConnectionMode.SMS_MMS_RCS)
                }
            )
        } else {
            showSmsSendTurnDialog = false
        }
    }

    if (showSmsImportTurnDialog) {
        MessageTurnImportDialog(
            onImport = { raw -> viewModel.importMessageTurn(raw) },
            onDismiss = { showSmsImportTurnDialog = false }
        )
    }

    if (showNfcTurnDialog) {
        val exported = remember(match.matchId, match.turnNumber, match.activeSeatIndex, match.status) {
            viewModel.exportActiveMatchMessageTurn()
        }
        val turnCode = exported?.first.orEmpty()
        val deepLink = remember(turnCode) {
            if (turnCode.isNotBlank()) com.competitivewords.core.util.MessageTurnCodec.buildDeepLink(turnCode) else ""
        }
        if (turnCode.isNotBlank()) {
            NfcJoinAndHandoffDialog(
                title = tr(R.string.nfc_turn_handoff_title),
                outboundPayloadText = deepLink,
                outboundDeepLinkUri = deepLink,
                onPayloadReceived = { raw -> viewModel.applyJoinInvitePayload(raw) != null },
                onDismiss = { showNfcTurnDialog = false }
            )
        } else {
            showNfcTurnDialog = false
        }
    }

    if (showQrTurnSendDialog) {
        val exported = remember(match.matchId, match.turnNumber, match.activeSeatIndex, match.status) {
            viewModel.exportActiveMatchMessageTurn()
        }
        val turnCode = exported?.first.orEmpty()
        if (turnCode.isNotBlank()) {
            QrCodeDisplayDialog(
                title = tr(R.string.qr_turn_dialog_title),
                subtitle = tr(R.string.qr_turn_dialog_subtitle),
                payload = turnCode,
                onScanAnother = {
                    showQrTurnSendDialog = false
                    showQrTurnScanDialog = true
                },
                onDismiss = { showQrTurnSendDialog = false }
            )
        } else {
            showQrTurnSendDialog = false
        }
    }

    if (showQrTurnScanDialog) {
        QrScannerDialog(
            title = tr(R.string.qr_scan_dialog_title),
            subtitle = tr(R.string.qr_scan_dialog_subtitle),
            onScanned = { scanned ->
                showQrTurnScanDialog = false
                viewModel.applyJoinInvitePayload(scanned)
            },
            onDismiss = { showQrTurnScanDialog = false }
        )
    }

    if (showChangeSyncMethodDialog) {
        MatchSyncMethodDialog(
            uiState = uiState,
            viewModel = viewModel,
            onOpenWebHostDialog = { showWebHostDialog = true },
            onOpenSmsSend = {
                smsSendSwitchesSyncMode = true
                showSmsSendTurnDialog = true
            },
            onOpenSmsImport = { showSmsImportTurnDialog = true },
            onOpenNfc = { showNfcTurnDialog = true },
            onOpenQrTurnSend = { showQrTurnSendDialog = true },
            onOpenQrTurnScan = { showQrTurnScanDialog = true },
            onDismiss = { showChangeSyncMethodDialog = false }
        )
    }

    if (showKeyboardShortcutsDialog) {
        KeyboardShortcutsDialog(onDismiss = { showKeyboardShortcutsDialog = false })
    }
}

@Composable
private fun CloudQuickReactionsBar(
    onSendReaction: (QuickReactionId) -> Unit,
    modifier: Modifier = Modifier
) {
    val res = LocalAppResources.current
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag("cloud_quick_reactions_bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(QuickReactionId.entries) { reaction ->
            AssistChip(
                onClick = { onSendReaction(reaction) },
                label = {
                    Text(
                        text = AppLocalization.quickReactionLabel(res, reaction),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .testTag("reaction_chip_${reaction.name.lowercase()}")
            )
        }
    }
}

private fun shiftyColLabel(colIndex: Int): String {
    var n = colIndex.coerceAtLeast(0)
    val sb = StringBuilder()
    while (true) {
        sb.append(('A'.code + (n % 26)).toChar())
        n = n / 26 - 1
        if (n < 0) break
    }
    return sb.reverse().toString()
}


