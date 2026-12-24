package com.competitivewords.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.filled.List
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinishedMatchBoardScreen(
    entry: MatchHistoryEntry?,
    accessibility: AccessibilitySettings,
    onReplaySameTiles: ((MatchHistoryEntry) -> Unit)? = null,
    onBranchFromHere: ((entry: MatchHistoryEntry, board: Board, scores: Map<Int, Int>, turnNumber: Int) -> Unit)? = null,
    onBranchDuplicateFromHere: ((entry: MatchHistoryEntry, board: Board, turnNumber: Int) -> Unit)? = null,
    onCloudRematch: ((MatchHistoryEntry) -> Unit)? = null,
    onBack: () -> Unit
) {
    if (entry == null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(tr(R.string.finished_title)) },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                        }
                    }
                )
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(tr(R.string.finished_not_found))
            }
        }
        return
    }

    val context = LocalContext.current
    val isDark = resolveDarkTheme(accessibility)
    val highContrast = accessibility.highContrast
    val finalBoard = entry.finalBoard
    val replayFrames = remember(entry.matchId, finalBoard, entry.playTurnRecords, entry.nonPlayTurnRecords, entry.shiftHistory, entry.scoreAdjustments, entry.removedTiles) {
        if (finalBoard != null && entry.playTurnRecords.isNotEmpty()) {
            MatchReplay.buildFrames(
                finalBoard = finalBoard,
                playRecords = entry.playTurnRecords,
                seatIndices = entry.playerNamesBySeat.keys,

                shiftHistory = entry.shiftHistory,

                scoreAdjustments = entry.scoreAdjustments,
                removedTiles = entry.removedTiles,
                nonPlayRecords = entry.nonPlayTurnRecords.orEmpty()
            )
        } else {
            emptyList()
        }
    }
    var replayStep by remember(entry.matchId, replayFrames.size) {
        mutableIntStateOf((replayFrames.size - 1).coerceAtLeast(0))
    }
    var isAutoPlaying by remember(entry.matchId) { mutableStateOf(false) }

    LaunchedEffect(isAutoPlaying, replayStep, replayFrames.size) {
        if (isAutoPlaying && replayFrames.isNotEmpty()) {
            if (replayStep >= replayFrames.lastIndex) {
                isAutoPlaying = false
            } else {
                delay(1100L)
                replayStep = (replayStep + 1).coerceAtMost(replayFrames.lastIndex)
            }
        }
    }

    var activeCoachGhost by remember(entry.matchId) { mutableStateOf<MatchCoach.MissedPlayHighlight?>(null) }
    val activeFrame = replayFrames.getOrNull(replayStep)
    // A coach suggestion is drawn on the board as it was when that turn began, which can differ
    // from the nearest frame when a later pass or swap triggered a Shifty shift.
    val coachBoard = remember(activeCoachGhost, finalBoard, entry.playTurnRecords, entry.shiftHistory, entry.removedTiles) {
        val mp = activeCoachGhost
        if (mp != null && finalBoard != null) {
            MatchReplay.boardBeforeTurn(finalBoard, entry.playTurnRecords, mp.turnNumber, entry.shiftHistory, entry.removedTiles)
        } else null
    }
    val board = coachBoard ?: activeFrame?.board ?: finalBoard
    val isViewingFinalStep = replayFrames.isEmpty() || replayStep >= replayFrames.lastIndex
    val displayedScores = if (isViewingFinalStep || activeFrame == null) entry.finalScores else activeFrame.scoresBySeat
    val defaultScale = if (board != null && board.width > 20) 1.5f else 1f
    var scale by remember(entry.matchId) { mutableFloatStateOf(defaultScale) }
    var pan by remember(entry.matchId) { mutableStateOf(Offset.Zero) }
    val analytics = remember(replayFrames) {
        MatchReplay.computeAnalytics(replayFrames, focusSeatIndex = 0)
    }
    var showHeatmap by remember(entry.matchId) { mutableStateOf(false) }
    var showMomentumSheet by remember(entry.matchId) { mutableStateOf(false) }
    var showMinimap by remember(entry.matchId) { mutableStateOf(board != null && (board.width > 20 || board.height > 20)) }
    var showTurnLog by remember { mutableStateOf(false) }
    var showMissedPlaysSheet by remember { mutableStateOf(false) }
    var showExportDialog by remember(entry.matchId) { mutableStateOf(false) }
    var showBranchModeDialog by remember(entry.matchId) { mutableStateOf(false) }
    var inspectedTile by remember(entry.matchId) { mutableStateOf<PlayedTileInspection?>(null) }
    BackHandler(enabled = activeCoachGhost != null || showMissedPlaysSheet || showMomentumSheet || showTurnLog) {
        when {
            activeCoachGhost != null -> activeCoachGhost = null
            showMissedPlaysSheet -> showMissedPlaysSheet = false
            showMomentumSheet -> showMomentumSheet = false
            showTurnLog -> showTurnLog = false
        }
    }
    val coachGhostTiles: Map<Coord, Tile> = remember(activeCoachGhost) {
        activeCoachGhost?.suggestedPlacements?.mapIndexed { idx, sp ->
            sp.coord to Tile(
                id = -(idx + 1),
                symbol = if (sp.isBlank) "?" else sp.symbol,
                points = sp.points,
                isBlank = sp.isBlank,
                assignedBlankSymbol = if (sp.isBlank) sp.symbol else null
            )
        }?.toMap().orEmpty()
    }

    fun jumpToMissedPlayInReplay(mp: MatchCoach.MissedPlayHighlight) {
        if (replayFrames.isNotEmpty()) {
            // Show the board right before the missed turn: the last frame strictly earlier than it,
            // or the opening frame when nothing came before. This also covers a missed pass or swap
            // after the final word play, where no later frame exists.
            val lastEarlier = replayFrames.indexOfLast { (it.activeRecord?.turnNumber ?: 0) < mp.turnNumber }
            isAutoPlaying = false
            replayStep = lastEarlier.coerceIn(0, replayFrames.lastIndex)
        }
        activeCoachGhost = mp
    }

    fun shareMatchSummary() {
        val text = MatchReplay.formatShareSummary(
            rulesetName = entry.rulesetName,
            boardSizeLabel = entry.boardSizeLabel,
            topologyLabel = entry.topologyLabel,
            playerNamesBySeat = entry.playerNamesBySeat,
            finalScores = entry.finalScores,
            highestWord = entry.highestWord,
            highestWordScore = entry.highestWordScore,
            totalTurns = entry.totalTurns,
            endReason = entry.endReason,
            playRecords = entry.playTurnRecords,
            finalBoard = finalBoard,
            rackSize = entry.rackSize,
            fullRackBonus = entry.fullRackBonus,
            resignedSeats = entry.resignedSeats
        )
        try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, entry.rulesetName)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(sendIntent, null))
        } catch (_: Throwable) {}
    }

    @Composable
    fun ReplayScrubberBar() {
        if (replayFrames.size <= 1) return
        val frame = activeFrame ?: return
        val rec = frame.activeRecord
        val moveCaption = if (rec == null) {
            tr(R.string.replay_start_board)
        } else {
            val actor = entry.playerNamesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"
            val words = rec.formedWords.joinToString(" + ") { it.displayLabel() }
            tr(R.string.match_history_play, rec.turnNumber, actor, words, rec.scoreDelta)
        }
        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            isAutoPlaying = false
                            activeCoachGhost = null
                            replayStep = (replayStep - 1).coerceAtLeast(0)
                        },
                        enabled = replayStep > 0,
                        modifier = Modifier.size(40.dp)
                    ) { Icon(AppIcons.SkipPrevious, tr(R.string.replay_prev_btn)) }
                    IconButton(
                        onClick = {
                            activeCoachGhost = null
                            if (isAutoPlaying) {
                                isAutoPlaying = false
                            } else {
                                if (replayStep >= replayFrames.lastIndex) replayStep = 0
                                isAutoPlaying = true
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            if (isAutoPlaying) AppIcons.Pause else Icons.Default.PlayArrow,
                            if (isAutoPlaying) tr(R.string.replay_pause_btn) else tr(R.string.replay_play_btn)
                        )
                    }
                    IconButton(
                        onClick = {
                            isAutoPlaying = false
                            activeCoachGhost = null
                            replayStep = (replayStep + 1).coerceAtMost(replayFrames.lastIndex)
                        },
                        enabled = replayStep < replayFrames.lastIndex,
                        modifier = Modifier.size(40.dp)
                    ) { Icon(AppIcons.SkipNext, tr(R.string.replay_next_btn)) }
                    Slider(
                        value = replayStep.toFloat(),
                        onValueChange = {
                            isAutoPlaying = false
                            activeCoachGhost = null
                            replayStep = it.roundToInt().coerceIn(0, replayFrames.lastIndex)
                        },
                        valueRange = 0f..replayFrames.lastIndex.toFloat(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr(R.string.replay_turn_indicator, replayStep, replayFrames.lastIndex),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = moveCaption,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    if (board != null && (onBranchFromHere != null || onBranchDuplicateFromHere != null)) {
                        FilledTonalButton(
                            onClick = {
                                isAutoPlaying = false
                                when {
                                    onBranchFromHere != null && onBranchDuplicateFromHere != null -> {
                                        showBranchModeDialog = true
                                    }
                                    onBranchFromHere != null -> {
                                        onBranchFromHere(
                                            entry,
                                            board,
                                            displayedScores,
                                            rec?.turnNumber ?: 0
                                        )
                                    }
                                    onBranchDuplicateFromHere != null -> {
                                        onBranchDuplicateFromHere(
                                            entry,
                                            board,
                                            rec?.turnNumber ?: 0
                                        )
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("replay_branch_from_here_btn")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                tr(R.string.replay_branch_from_here_btn),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun FinishedBoardArea(modifier: Modifier) {
        Column(modifier = modifier) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .background(if (isDark) Color(0xFF0E1114) else Color(0xFFDAD5C9))
            ) {
                if (board != null) {
                    InteractiveBoardCanvas(
                        board = board,
                        draftMap = emptyMap(),
                        selectedCursor = null,
                        cursorAxis = Axis.HORIZONTAL,
                        isDark = isDark,
                        highContrast = highContrast,
                        scale = scale,
                        pan = pan,
                        lastPlayTurn = activeFrame?.highlightedTurnNumber,
                        coachGhostTiles = coachGhostTiles,
                        mysteryBonusSquares = false,
                        heatmapScores = if (showHeatmap) analytics.squareScoreHeatmap else emptyMap(),
                        onTransform = { zoomDelta, panDelta ->
                            val nextScale = (scale * zoomDelta).coerceIn(1f, 8f)
                            scale = nextScale
                            pan = if (nextScale <= 1.02f) Offset.Zero else pan + panDelta
                        },
                        onTapSquare = { coord ->
                            if (board.tileAt(coord) != null) {
                                inspectedTile = TileInspector.inspectPlayedTile(
                                    board = board,
                                    turnHistory = entry.playTurnRecords,
                                    playerNamesBySeat = entry.playerNamesBySeat,
                                    rackSize = entry.rackSize,
                                    fullRackBonus = entry.fullRackBonus,
                                    coord = coord
                                )
                            }
                        }
                    )
                    activeCoachGhost?.let { mp ->
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .testTag("replay_coach_overlay_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    AppIcons.Lightbulb,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = tr(
                                        R.string.replay_coach_overlay_banner,
                                        mp.bestWords.joinToString(" + "),
                                        mp.bestScore
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                IconButton(
                                    onClick = { activeCoachGhost = null },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = tr(R.string.action_close),
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (showMinimap) {
                        BoardMinimap(
                            board = board,
                            draftCoords = emptySet(),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .size(110.dp)
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(tr(R.string.finished_no_board), modifier = Modifier.padding(16.dp))
                    }
                }
            }
            ReplayScrubberBar()
            if (board != null && accessibility.showZoomControls) {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    BoardControlsBar(
                        scale = scale,
                        showZoomControls = true,
                        isZoomedOrPanned = abs(scale - defaultScale) > 0.08f || pan != Offset.Zero,
                        onZoomIn = { scale = (scale * 1.3f).coerceIn(1f, 8f) },
                        onZoomOut = {
                            val next = (scale / 1.3f).coerceIn(1f, 8f)
                            scale = next
                            if (next <= 1.02f) pan = Offset.Zero
                        },
                        onResetZoom = {
                            scale = defaultScale
                            pan = Offset.Zero
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(entry.rulesetName, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(
                            tr(R.string.finished_header_sub, entry.boardSizeLabel, entry.totalTurns),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                },
                actions = {
                    if (analytics.squareScoreHeatmap.isNotEmpty()) {
                        FilterChip(
                            selected = showHeatmap,
                            onClick = { showHeatmap = !showHeatmap },
                            label = { Text(tr(R.string.replay_heatmap_btn), maxLines = 1) },
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .testTag("replay_heatmap_toggle_btn")
                        )
                    }
                    if (entry.cloudRoomId != null && onCloudRematch != null) {
                        IconButton(
                            onClick = { onCloudRematch(entry) },
                            modifier = Modifier.size(48.dp).testTag("replay_cloud_rematch_btn")
                        ) {
                            Icon(Icons.Default.Refresh, tr(R.string.replay_cloud_rematch_btn))
                        }
                    } else if (entry.canReplaySameTiles && onReplaySameTiles != null) {
                        IconButton(
                            onClick = { onReplaySameTiles(entry) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(AppIcons.Replay, tr(R.string.replay_same_tiles_btn))
                        }
                    }
                    IconButton(
                        onClick = {
                            ShareCardRenderer.shareMatchHistoryCard(
                                context = context,
                                entry = entry,
                                boardTheme = accessibility.boardTheme,
                                tileTheme = accessibility.tileTheme
                            )
                        },
                        modifier = Modifier.size(48.dp).testTag("replay_share_png_btn")
                    ) {
                        Icon(AppIcons.Image, tr(R.string.share_card_image_btn))
                    }
                    IconButton(
                        onClick = { showExportDialog = true },
                        modifier = Modifier.size(48.dp).testTag("replay_export_share_btn")
                    ) {
                        Icon(Icons.Default.Share, tr(R.string.finished_share_btn))
                    }
                    if (entry.turnSummaries.isNotEmpty()) {
                        TextButton(
                            onClick = { showTurnLog = !showTurnLog },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (showTurnLog) tr(R.string.finished_hide_log) else tr(R.string.finished_turns_btn))
                        }
                    }
                }
            )
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            if (metrics.useTwoPaneLayout) {
                HingeAwareTwoPaneRow(
                    metrics = metrics,
                    modifier = Modifier.fillMaxSize(),
                    firstWeight = 1.35f,
                    secondWeight = 0.85f,
                    secondMinWidth = 310.dp,
                    secondMaxWidth = 440.dp,
                    first = { FinishedBoardArea(Modifier.fillMaxSize()) }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(end = 12.dp, top = 8.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(tr(R.string.finished_final_scores), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        for ((seat, name) in entry.playerNamesBySeat.entries.sortedBy { it.key }) {
                            val score = displayedScores[seat] ?: 0
                            val isWinner = seat in entry.winningSeats && isViewingFinalStep
                            ElevatedCard(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = if (isWinner) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
                                )
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (isWinner) {
                                            Icon(AppIcons.EmojiEvents, contentDescription = tr(R.string.label_winner), tint = MaterialTheme.colorScheme.secondary)
                                        }
                                        Text(name, fontWeight = FontWeight.Bold)
                                    }
                                    Text(tr(R.string.unit_pts, score), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }
                        val bestSummary = tr(R.string.finished_best_word, entry.highestWord, entry.highestWordScore)
                        Text(
                            if (entry.endReason.isNotBlank()) "$bestSummary\n${entry.endReason}" else bestSummary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (analytics.momentumPoints.size > 1) {
                            HorizontalDivider()
                            MomentumGraphCard(
                                analytics = analytics,
                                currentStep = replayStep,
                                onJumpToStep = { targetStep ->
                                    isAutoPlaying = false
                                    activeCoachGhost = null
                                    replayStep = targetStep.coerceIn(0, replayFrames.lastIndex)
                                }
                            )
                        }
                        if (entry.missedPlays.isNotEmpty()) {
                            HorizontalDivider()
                            MissedPlaysReplayCard(
                                missedPlays = entry.missedPlays,
                                activeTurnNumber = activeCoachGhost?.turnNumber,
                                onSelectMissedPlay = { mp -> jumpToMissedPlayInReplay(mp) }
                            )
                        }
                        if (showTurnLog && entry.turnSummaries.isNotEmpty()) {
                            HorizontalDivider()
                            Text(tr(R.string.finished_turn_log), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                            for (line in entry.turnSummaries) {
                                Text(line, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val sortedSeats = entry.playerNamesBySeat.entries.sortedBy { it.key }
                        items(sortedSeats) { (seat, name) ->
                            val score = displayedScores[seat] ?: 0
                            val isWinner = seat in entry.winningSeats && isViewingFinalStep
                            ElevatedCard(
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = if (isWinner) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
                                )
                            ) {
                                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (isWinner) {
                                            Icon(AppIcons.EmojiEvents, contentDescription = tr(R.string.label_winner), tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                                        }
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (isWinner) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                    Text(tr(R.string.unit_pts, score), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    FinishedBoardArea(Modifier.weight(1f).fillMaxWidth())

                    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val bestSummary = tr(R.string.finished_best_word, entry.highestWord, entry.highestWordScore)
                                Text(
                                    if (entry.endReason.isNotBlank()) "$bestSummary • ${entry.endReason}" else bestSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                if (analytics.momentumPoints.size > 1) {
                                    TextButton(
                                        onClick = { showMomentumSheet = !showMomentumSheet },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("replay_momentum_toggle_btn")
                                    ) {
                                        Text(tr(R.string.replay_momentum_title), maxLines = 1)
                                    }
                                }
                                if (entry.missedPlays.isNotEmpty()) {
                                    TextButton(
                                        onClick = { showMissedPlaysSheet = !showMissedPlaysSheet },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(AppIcons.Lightbulb, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(tr(R.string.match_coach_top_missed_short, entry.missedPlays.size))
                                    }
                                }
                            }
                            if (showMomentumSheet && analytics.momentumPoints.size > 1) {
                                MomentumGraphCard(
                                    analytics = analytics,
                                    currentStep = replayStep,
                                    onJumpToStep = { targetStep ->
                                        isAutoPlaying = false
                                        activeCoachGhost = null
                                        replayStep = targetStep.coerceIn(0, replayFrames.lastIndex)
                                    }
                                )
                            }
                            if (showMissedPlaysSheet && entry.missedPlays.isNotEmpty()) {
                                MissedPlaysReplayCard(
                                    missedPlays = entry.missedPlays,
                                    activeTurnNumber = activeCoachGhost?.turnNumber,
                                    onSelectMissedPlay = { mp ->
                                        jumpToMissedPlayInReplay(mp)
                                        showMissedPlaysSheet = false
                                    }
                                )
                            }
                            if (showTurnLog && entry.turnSummaries.isNotEmpty()) {
                                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 180.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    for (line in entry.turnSummaries) {
                                        Text(line, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    inspectedTile?.let { inspection ->
        PlayedTileInspectionDialog(
            inspection = inspection,
            highContrast = highContrast,
            onDismiss = { inspectedTile = null }
        )
    }

    if (showExportDialog) {
        ReplayExportDialog(
            entry = entry,
            onDismiss = { showExportDialog = false },
            onShareImageCard = {
                ShareCardRenderer.shareMatchHistoryCard(
                    context = context,
                    entry = entry,
                    boardTheme = accessibility.boardTheme,
                    tileTheme = accessibility.tileTheme
                )
            },
            onShareTextSummary = { shareMatchSummary() }
        )
    }

    if (showBranchModeDialog && board != null) {
        val frameTurnNumber = activeFrame?.activeRecord?.turnNumber ?: 0
        AlertDialog(
            onDismissRequest = { showBranchModeDialog = false },
            modifier = Modifier.testTag("replay_branch_mode_dialog"),
            title = { Text(tr(R.string.replay_branch_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = tr(R.string.replay_branch_dialog_desc, frameTurnNumber),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (onBranchFromHere != null) {
                        OutlinedCard(
                            onClick = {
                                showBranchModeDialog = false
                                onBranchFromHere(entry, board, displayedScores, frameTurnNumber)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .testTag("replay_branch_standard_btn")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = tr(R.string.replay_branch_standard_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = tr(R.string.replay_branch_standard_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    if (onBranchDuplicateFromHere != null) {
                        OutlinedCard(
                            onClick = {
                                showBranchModeDialog = false
                                onBranchDuplicateFromHere(entry, board, frameTurnNumber)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .testTag("replay_branch_duplicate_btn")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    AppIcons.EmojiEvents,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = tr(R.string.replay_branch_duplicate_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = tr(R.string.replay_branch_duplicate_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showBranchModeDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun MomentumGraphCard(
    analytics: MatchReplay.ReplayAnalytics,
    currentStep: Int,
    onJumpToStep: (Int) -> Unit
) {
    val points = analytics.momentumPoints
    if (points.size <= 1) return
    val swing = analytics.biggestSwingPoint
    val positiveColor = MaterialTheme.colorScheme.primary
    val negativeColor = MaterialTheme.colorScheme.error
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val highlightColor = MaterialTheme.colorScheme.tertiary

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("replay_momentum_graph_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(R.string.replay_momentum_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                if (swing != null) {
                    Text(
                        text = tr(R.string.replay_momentum_swing_label, swing.turnNumber, swing.scoreDelta),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = highlightColor
                    )
                }
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clickable {
                        if (swing != null) onJumpToStep(swing.stepIndex)
                    }
                    .pointerInput(points) {
                        detectTapGestures { offset ->
                            // Same 12px inset and plot width the points are drawn with.
                            val plotW = (size.width - 24f).coerceAtLeast(1f)
                            val frac = ((offset.x - 12f) / plotW).coerceIn(0f, 1f)
                            val idx = (frac * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                            onJumpToStep(points[idx].stepIndex)
                        }
                    }
            ) {
                val maxAbs = points.maxOfOrNull { abs(it.lead) }?.coerceAtLeast(10) ?: 10
                val padX = 12f
                val padY = 12f
                val w = (size.width - padX * 2f).coerceAtLeast(1f)
                val h = (size.height - padY * 2f).coerceAtLeast(1f)
                val midY = padY + h / 2f

                // Zero baseline
                drawLine(
                    color = gridColor,
                    start = Offset(padX, midY),
                    end = Offset(padX + w, midY),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                )

                val coords = points.mapIndexed { idx, pt ->
                    val x = padX + (idx.toFloat() / (points.size - 1).coerceAtLeast(1)) * w
                    val y = midY - (pt.lead.toFloat() / maxAbs.toFloat()) * (h * 0.44f)
                    Offset(x, y)
                }

                for (i in 0 until coords.lastIndex) {
                    val segColor = if (points[i + 1].lead >= 0) positiveColor else negativeColor
                    drawLine(
                        color = segColor,
                        start = coords[i],
                        end = coords[i + 1],
                        strokeWidth = 5f,
                        cap = StrokeCap.Round
                    )
                }

                // Current step marker
                val curIdx = points.indexOfFirst { it.stepIndex == currentStep }.takeIf { it >= 0 }
                if (curIdx != null) {
                    drawCircle(
                        color = positiveColor,
                        radius = 7f,
                        center = coords[curIdx]
                    )
                }

                // Biggest swing marker
                if (swing != null) {
                    val sIdx = points.indexOfFirst { it.stepIndex == swing.stepIndex }
                    if (sIdx >= 0) {
                        drawCircle(
                            color = highlightColor,
                            radius = 9f,
                            center = coords[sIdx],
                            style = Stroke(width = 3.5f)
                        )
                    }
                }
            }
            Text(
                text = tr(R.string.replay_momentum_tap_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MissedPlaysReplayCard(
    missedPlays: List<MatchCoach.MissedPlayHighlight>,
    activeTurnNumber: Int? = null,
    onSelectMissedPlay: (MatchCoach.MissedPlayHighlight) -> Unit
) {
    val res = LocalAppResources.current
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    AppIcons.Lightbulb,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = tr(R.string.match_coach_top_missed_heading),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            missedPlays.forEach { mp ->
                val isSelected = activeTurnNumber == mp.turnNumber
                Surface(
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("replay_missed_play_turn_${mp.turnNumber}")
                        .clickable { onSelectMissedPlay(mp) }
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr(
                                R.string.match_coach_missed_play,
                                mp.turnNumber,
                                mp.bestWords.joinToString(" + "),
                                mp.bestScore,
                                mp.pointsMissed
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                        val leaveCode = mp.leaveReasonCode
                        if (leaveCode != null) {
                            val leaveReason = AppLocalization.leaveReasonLabel(res, leaveCode, mp.keptLeaveSymbols)
                            val sign = if (mp.leaveEquity >= 0.0) "+" else ""
                            Text(
                                text = tr(
                                    R.string.coach_leave_summary_line,
                                    leaveReason,
                                    "$sign${String.format(java.util.Locale.US, "%.1f", mp.leaveEquity)}"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

