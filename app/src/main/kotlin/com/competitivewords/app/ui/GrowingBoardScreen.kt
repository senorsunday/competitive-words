package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.data.SavedGrowingBoardSummary
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.engine.GrowingBoardEngine.StageRewardType
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay

/**
 * **Growing Board** game mode screen.
 *
 * - Starts at 5×5 and scales up to 51×51 with strictly alternating Board Size & Tile Bag rewards.
 * - Supports Solo, Cooperative (shared growing board with live Show All Racks toggle),
 *   and Competitive (shared board with individual expanding boundaries).
 * - Optional **Hard Mode (Decaying Board)** where the outer ring disappears when the countdown
 *   hits 0, +1 second is added per point scored, and fallen tiles become permanently unusable.
 * - Supports pausing and resuming multiple Growing Board game types independently, plus full
 *   turn-by-turn Replay & GIF export. Strictly provides NO hints and NO coaching.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GrowingBoardScreen(
    viewModel: AppViewModel,
    uiState: AppUiState,
    onBack: () -> Unit,
    onOpenReplay: (String) -> Unit = {}
) {
    val session = uiState.growingBoardSession
    val drafts = uiState.growingBoardDrafts
    val preview = uiState.growingBoardPreview
    val busy = uiState.growingBoardBusy
    val savedSlots = uiState.savedGrowingBoardSlots
    val a11y = uiState.accessibilitySettings
    val isDark = resolveDarkTheme(a11y)

    // Setup configuration state
    var selectedMode by remember { mutableStateOf(GrowingBoardMode.SOLO) }
    var hardModeDecay by remember { mutableStateOf(false) }
    var playerCount by remember { mutableIntStateOf(2) }
    var aiCount by remember { mutableIntStateOf(1) }
    var aiTier by remember { mutableIntStateOf(uiState.quickPlaySettings.aiTier) }
    var setupShowAllRacks by remember { mutableStateOf(true) }

    // Active board interaction state
    var viewedSeatIndex by remember(session?.sessionId) { mutableIntStateOf(0) }
    var cursor by remember(session?.sessionId) { mutableStateOf(Coord(2, 2)) }
    var axis by remember { mutableStateOf(Axis.HORIZONTAL) }
    var stepDir by remember { mutableIntStateOf(1) }
    var scale by remember(session?.sessionId) { mutableFloatStateOf(1f) }
    var pan by remember(session?.sessionId) { mutableStateOf(Offset.Zero) }
    var pendingBlank by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }
    var swapMode by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(false) }
    var selectedSwapIds by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(setOf<Int>()) }
    var exportEntry by remember { mutableStateOf<MatchHistoryEntry?>(null) }
    var inspectedTile by remember { mutableStateOf<PlayedTileInspection?>(null) }
    var rackOrderIds by remember(session?.sessionId, session?.activeSeatIndex, session?.turnNumber) {
        mutableStateOf<List<Int>>(emptyList())
    }
    var rackSortMode by remember { mutableStateOf(RackSortMode.SHUFFLE) }

    // Keep viewed boundary and cursor valid when turn or board dimensions change
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.turnNumber, session?.sharedSlot()?.board?.width) {
        if (session != null) {
            viewedSeatIndex = session.activeSeatIndex
            val b = session.sharedSlot().board
            if (cursor.x !in 0 until b.width || cursor.y !in 0 until b.height) {
                cursor = Coord(b.width / 2, b.height / 2)
            } else if (drafts.isEmpty()) {
                cursor = Coord(b.width / 2, b.height / 2)
            }
        }
    }

    // Automatically step AI turns cleanly
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.turnNumber, session?.isFinished, busy) {
        if (session != null && !session.isFinished && !busy) {
            val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
            if (activeSeat?.kind == PlayerKind.AI) {
                delay(420L)
                viewModel.stepGrowingBoardAiTurn()
            }
        }
    }

    // Hard Mode Decaying Board 1-second countdown ticker during an active human turn
    LaunchedEffect(
        session?.sessionId,
        session?.hardModeDecay,
        session?.activeSeatIndex,
        session?.isFinished,
        busy
    ) {
        if (session != null && session.hardModeDecay && !session.isFinished && !busy) {
            val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
            if (activeSeat?.kind == PlayerKind.HUMAN) {
                while (true) {
                    delay(1_000L)
                    viewModel.tickGrowingBoardDecay()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.gb_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (session != null && !session.isFinished) {
                                viewModel.clearGrowingBoardSession()
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.action_back))
                    }
                },
                actions = {
                    if (session != null) {
                        IconButton(
                            onClick = { viewModel.clearGrowingBoardSession() },
                            modifier = Modifier.size(48.dp).testTag("gb_change_setup_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = tr(R.string.gb_new_setup_btn))
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (session == null) {
            GrowingBoardSetupContent(
                modifier = Modifier.fillMaxSize().padding(pad),
                savedSlots = savedSlots,
                onResumeSlot = { viewModel.resumeGrowingBoardSlot(it) },
                onDeleteSlot = { viewModel.deleteGrowingBoardSlot(it) },
                selectedMode = selectedMode,
                onSelectMode = {
                    selectedMode = it
                    aiCount = aiCount.coerceIn(0, (playerCount - 1).coerceAtLeast(1))
                },
                hardModeDecay = hardModeDecay,
                onToggleHardModeDecay = { hardModeDecay = it },
                playerCount = playerCount,
                onSelectPlayerCount = { cnt ->
                    playerCount = cnt
                    aiCount = aiCount.coerceIn(0, cnt - 1)
                },
                aiCount = aiCount,
                onSelectAiCount = { aiCount = it },
                aiTier = aiTier,
                onSelectAiTier = { aiTier = it },
                showAllRacks = setupShowAllRacks,
                onToggleShowAllRacks = { setupShowAllRacks = it },
                busy = busy,
                onStart = {
                    val humans = if (selectedMode == GrowingBoardMode.SOLO) 1 else (playerCount - aiCount).coerceAtLeast(1)
                    viewModel.startGrowingBoardSession(
                        mode = selectedMode,
                        playerCount = playerCount,
                        humanCount = humans,
                        aiTier = aiTier,
                        showAllRacks = setupShowAllRacks,
                        hardModeDecay = hardModeDecay
                    )
                }
            )
            return@Scaffold
        }

        val displaySlot = session.sharedSlot()
        val displayBoundarySeat = if (session.mode == GrowingBoardMode.COMPETITIVE) {
            viewedSeatIndex.coerceIn(0, session.seats.lastIndex)
        } else {
            session.activeSeatIndex
        }
        val isViewingActiveBoundary = displayBoundarySeat == session.activeSeatIndex
        val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
        val isHumanTurn = !session.isFinished && activeSeat?.kind == PlayerKind.HUMAN && isViewingActiveBoundary
        val displayBoard = remember(displaySlot.board, session.playerStages, displayBoundarySeat, session.mode) {
            GrowingBoardEngine.boardMaskedForSeat(session, displayBoundarySeat)
        }

        val draftMap = remember(drafts, isViewingActiveBoundary) {
            if (isViewingActiveBoundary) drafts.associateBy { it.coord } else emptyMap()
        }
        val usedIds = remember(drafts) { drafts.map { it.tile.id }.toSet() }
        val activeRack = session.activeRack()
        val orderedActiveRack = remember(activeRack, rackOrderIds, rackSortMode) {
            SharedBoardControls.applyRackOrder(activeRack, rackOrderIds, rackSortMode)
        }
        val remainingRack = remember(orderedActiveRack, usedIds) {
            orderedActiveRack.filterNot { it.id in usedIds }
        }
        val canSwap = isHumanTurn && GrowingBoardEngine.canSeatSwap(session, session.activeSeatIndex)

        fun advanceCursorFrom(start: Coord) {
            SharedBoardControls.advanceCursorPast(
                board = displayBoard,
                draftCoords = draftMap.keys,
                start = start,
                axis = axis,
                stepDir = stepDir
            )?.let { cursor = it }
        }

        fun findNextPlaceableCoord(from: Coord): Coord? =
            SharedBoardControls.findNextPlaceableCoord(
                board = displayBoard,
                draftCoords = draftMap.keys,
                from = from,
                axis = axis,
                stepDir = stepDir
            )

        @Composable
        fun GrowingBoardStatusAndHud(modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // 1. Progress, Score & Hard Mode Decay HUD Card
                GrowingBoardHudCard(
                    session = session,
                    displaySeatIndex = displayBoundarySeat,
                    displaySlot = displaySlot,
                    onSelectCompetitiveSeat = { seatIdx -> viewedSeatIndex = seatIdx },
                    onToggleAllRacks = { viewModel.toggleGrowingBoardShowAllRacks() }
                )

                // 2. Hard Mode Outer Ring Decayed Warning Banner
                session.lastDecayEvent?.let { decay ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("gb_decay_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (decay.collapsed) {
                                    tr(R.string.gb_decay_collapsed_banner, decay.fallenTilesCount)
                                } else {
                                    tr(R.string.gb_decay_ring_banner, decay.fromSize, decay.toSize, decay.fallenTilesCount)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 3. Board Expansion / Tile Refill Celebration Banner
                session.lastExpansionEvent?.let { ev ->
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("gb_expansion_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                AppIcons.TrendingUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            val bannerText = when {
                                ev.toSize > ev.fromSize && ev.tilesAdded > 0 ->
                                    tr(R.string.gb_expanded_banner, ev.fromSize, ev.fromSize, ev.toSize, ev.toSize, ev.tilesAdded)
                                ev.toSize > ev.fromSize ->
                                    tr(R.string.gb_expanded_size_only_banner, ev.fromSize, ev.fromSize, ev.toSize, ev.toSize)
                                else ->
                                    tr(R.string.gb_expanded_tiles_only_banner, ev.tilesAdded)
                            }
                            Text(
                                text = bannerText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 4. Competitive boundary preview banner or No-Word-Play swap notice
                if (!isViewingActiveBoundary && !session.isFinished) {
                    val ownerName = session.seats.firstOrNull { it.seatIndex == displayBoundarySeat }?.displayName ?: "P${displayBoundarySeat + 1}"
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewedSeatIndex = session.activeSeatIndex }
                    ) {
                        Text(
                            text = tr(R.string.gb_viewing_other_board, ownerName),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                } else if (isHumanTurn && !session.activePlayerHasWordPlay && canSwap) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(R.string.gb_no_word_must_swap),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        @Composable
        fun GrowingBoardCanvasAndControls(modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    InteractiveBoardCanvas(
                        board = displayBoard,
                        draftMap = draftMap,
                        selectedCursor = if (isHumanTurn) cursor else null,
                        cursorAxis = axis,
                        cursorStepDir = stepDir,
                        isDark = isDark,
                        highContrast = a11y.highContrast,
                        scale = scale,
                        pan = pan,
                        lastPlayTurn = displaySlot.turnHistory.lastOrNull()?.turnNumber,
                        onTransform = { z, d ->
                            val next = SharedBoardControls.applyPinchTransform(scale, pan, z, d)
                            scale = next.scale
                            pan = next.pan
                        },
                        onTapSquare = { coord ->
                            if (isHumanTurn && draftMap.containsKey(coord)) {
                                viewModel.removeGrowingBoardDraftAt(coord)
                                cursor = coord
                                return@InteractiveBoardCanvas
                            }
                            if (displayBoard.tileAt(coord) != null) {
                                val synthetic = GrowingBoardEngine.asSyntheticMatchState(session, displayBoundarySeat)
                                    .copy(turnHistory = displaySlot.turnHistory)
                                TileInspector.inspectPlayedTile(synthetic, coord)?.let { inspectedTile = it }
                                return@InteractiveBoardCanvas
                            }
                            if (!isHumanTurn) return@InteractiveBoardCanvas
                            if (displayBoard.isBlocked(coord)) return@InteractiveBoardCanvas
                            if (cursor == coord) {
                                axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                                stepDir = 1
                            } else {
                                cursor = coord
                            }
                        }
                    )
                }

                val res = LocalAppResources.current
                BoardControlsBar(
                    scale = scale,
                    showZoomControls = true,
                    isZoomedOrPanned = scale > 1.01f || pan != Offset.Zero,
                    onZoomIn = {
                        val next = SharedBoardControls.zoomIn(scale, pan)
                        scale = next.scale
                        pan = next.pan
                    },
                    onZoomOut = {
                        val next = SharedBoardControls.zoomOut(scale, pan)
                        scale = next.scale
                        pan = next.pan
                    },
                    onResetZoom = {
                        scale = 1f
                        pan = Offset.Zero
                    },
                    onShuffleRack = if (isHumanTurn) {
                        {
                            rackOrderIds = SharedBoardControls.sortRackTiles(orderedActiveRack, RackSortMode.SHUFFLE).map { it.id }
                            rackSortMode = RackSortMode.SHUFFLE
                        }
                    } else null,
                    rackSortLabel = if (isHumanTurn) AppLocalization.rackSortLabel(res, rackSortMode) else null,
                    onCycleRackSort = if (isHumanTurn) {
                        {
                            val next = rackSortMode.next()
                            rackSortMode = next
                            rackOrderIds = SharedBoardControls.sortRackTiles(orderedActiveRack, next).map { it.id }
                        }
                    } else null,
                    cursorAxis = if (isHumanTurn) axis else null,
                    cursorStepDir = stepDir,
                    highContrast = a11y.highContrast,
                    onToggleDirection = if (isHumanTurn) {
                        {
                            axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                            stepDir = 1
                        }
                    } else null
                )
            }
        }

        @Composable
        fun GrowingBoardRackAndActions(useFlowRack: Boolean, modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (session.mode == GrowingBoardMode.COOPERATIVE && session.showAllRacks && !session.isFinished) {
                    CooperativeTeammateRacksStrip(
                        session = session,
                        tileTheme = a11y.tileTheme
                    )
                }

                if (session.isFinished) {
                    GrowingBoardFinishedCard(
                        session = session,
                        onWatchReplay = { onOpenReplay(session.sessionId) },
                        onExportReplay = {
                            exportEntry = viewModel.buildGrowingBoardReplayEntry(GrowingBoardEngine.SHARED_SLOT_KEY)
                        },
                        onPlayAgain = {
                            val humans = session.seats.count { it.kind == PlayerKind.HUMAN }.coerceAtLeast(1)
                            val tier = session.seats.firstOrNull { it.kind == PlayerKind.AI }?.aiTier
                                ?: uiState.quickPlaySettings.aiTier
                            viewModel.startGrowingBoardSession(
                                mode = session.mode,
                                playerCount = session.seats.size,
                                humanCount = humans,
                                aiTier = tier,
                                showAllRacks = session.showAllRacks,
                                hardModeDecay = session.hardModeDecay
                            )
                        },
                        onChangeMode = { viewModel.clearGrowingBoardSession() }
                    )
                } else if (activeSeat?.kind == PlayerKind.AI) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                tr(R.string.gb_ai_thinking, activeSeat.displayName),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else if (isHumanTurn) {
                    val previewText = when (preview) {
                        is MatchEngine.MovePreviewResult.Valid ->
                            "${preview.formedWords.joinToString(" + ") { it.displayLabel() }}  (+${preview.totalScore})"
                        is MatchEngine.MovePreviewResult.Invalid -> preview.reason
                        else -> ""
                    }
                    if (previewText.isNotEmpty() && !swapMode) {
                        Text(
                            previewText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (preview is MatchEngine.MovePreviewResult.Valid) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val tilesToShow = if (swapMode) orderedActiveRack else remainingRack
                    @Composable
                    fun RenderRackTile(tile: Tile) {
                        val isSelectedForSwap = swapMode && tile.id in selectedSwapIds
                        Surface(
                            color = if (isSelectedForSwap) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                BoardPalette.tileFaceColor(a11y.tileTheme)
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                width = if (isSelectedForSwap) 2.5.dp else 1.5.dp,
                                color = if (isSelectedForSwap) MaterialTheme.colorScheme.primary else BoardPalette.tileBorderColor(a11y.tileTheme)
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .clickable(enabled = !busy) {
                                    if (swapMode) {
                                        selectedSwapIds = if (tile.id in selectedSwapIds) {
                                            selectedSwapIds - tile.id
                                        } else {
                                            selectedSwapIds + tile.id
                                        }
                                    } else {
                                        val target = findNextPlaceableCoord(cursor)
                                        if (target != null) {
                                            if (tile.isBlank) {
                                                pendingBlank = target to tile
                                            } else {
                                                viewModel.placeGrowingBoardDraft(target, tile, null)
                                                advanceCursorFrom(target)
                                            }
                                        }
                                    }
                                }
                        ) {
                            val tileText = if (isSelectedForSwap) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                BoardPalette.tileTextColor(a11y.tileTheme)
                            }
                            Box(Modifier.fillMaxSize()) {
                                Text(
                                    text = if (tile.isBlank) "?" else tile.symbol,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = tileText,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                                Text(
                                    text = tile.points.toString(),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = tileText,
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp)
                                )
                            }
                        }
                    }

                    if (useFlowRack) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            tilesToShow.forEach { tile -> RenderRackTile(tile) }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                        ) {
                            tilesToShow.forEach { tile -> RenderRackTile(tile) }
                        }
                    }

                    if (swapMode) {
                        val maxSwappable = displaySlot.tileBag.size
                        val swapCount = selectedSwapIds.size
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    swapMode = false
                                    selectedSwapIds = emptySet()
                                },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(tr(R.string.action_cancel), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Button(
                                onClick = {
                                    viewModel.submitGrowingBoardSwap(selectedSwapIds.toList())
                                    swapMode = false
                                    selectedSwapIds = emptySet()
                                },
                                enabled = swapCount in 1..maxSwappable && !busy,
                                modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = 48.dp).testTag("gb_confirm_swap_btn")
                            ) {
                                Text(
                                    tr(R.string.gb_swap_confirm_btn, swapCount),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val removedCoord = viewModel.undoLastGrowingBoardDraft()
                                    if (removedCoord != null) {
                                        cursor = removedCoord
                                    }
                                },
                                enabled = drafts.isNotEmpty() && !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.size(48.dp).testTag("gb_undo_btn")
                            ) {
                                Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(20.dp))
                            }
                            if (drafts.size >= 2) {
                                OutlinedButton(
                                    onClick = {
                                        val firstCoord = drafts.firstOrNull()?.coord
                                        viewModel.recallGrowingBoardDrafts()
                                        if (firstCoord != null) cursor = firstCoord
                                    },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                    modifier = Modifier.size(48.dp).testTag("gb_clear_all_btn")
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = tr(R.string.match_btn_clear), modifier = Modifier.size(20.dp))
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.recallGrowingBoardDrafts()
                                    swapMode = true
                                    selectedSwapIds = emptySet()
                                },
                                enabled = canSwap && !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.size(48.dp).testTag("gb_swap_btn")
                            ) {
                                Icon(AppIcons.SwapHoriz, contentDescription = tr(R.string.gb_swap_btn), modifier = Modifier.size(20.dp))
                            }
                            Button(
                                onClick = { viewModel.submitGrowingBoardPlay() },
                                enabled = preview is MatchEngine.MovePreviewResult.Valid && !busy,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("gb_play_btn")
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text(tr(R.string.gb_play_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        AdaptiveScreenContainer(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
        ) { metrics ->
            if (metrics.useTwoPaneLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("gb_two_pane_layout"),
                    horizontalArrangement = Arrangement.spacedBy(metrics.paneSpacing)
                ) {
                    GrowingBoardCanvasAndControls(
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight()
                    )
                    Column(
                        modifier = Modifier
                            .widthIn(min = 300.dp, max = 440.dp)
                            .weight(0.85f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(end = 4.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GrowingBoardStatusAndHud(modifier = Modifier.fillMaxWidth())
                        HorizontalDivider()
                        GrowingBoardRackAndActions(useFlowRack = true, modifier = Modifier.fillMaxWidth())
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GrowingBoardStatusAndHud(modifier = Modifier.fillMaxWidth())
                    GrowingBoardCanvasAndControls(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                    GrowingBoardRackAndActions(useFlowRack = false, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    // Blank Letter Picker (advances cursor cleanly after selection!)
    pendingBlank?.let { (coord, tile) ->
        val symbols = remember(session?.ruleset) {
            session?.let { LanguageRegistry.resolveTileDistribution(it.ruleset).nonBlankSymbols } ?: emptyList()
        }
        AlertDialog(
            onDismissRequest = { pendingBlank = null },
            title = { Text(tr(R.string.match_blank_picker_title)) },
            text = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    symbols.forEach { sym ->
                        FilledTonalButton(
                            onClick = {
                                viewModel.placeGrowingBoardDraft(coord, tile, sym)
                                pendingBlank = null
                                session?.sharedSlot()?.board?.let { b ->
                                    val nx = if (axis == Axis.HORIZONTAL) coord.x + stepDir else coord.x
                                    val ny = if (axis == Axis.VERTICAL) coord.y + stepDir else coord.y
                                    b.topology.normalize(nx, ny, b.width, b.height)?.let { cursor = it }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) { Text(sym, fontWeight = FontWeight.Bold) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pendingBlank = null }) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    // Tapped committed tile word inspector (with definitions!)
    inspectedTile?.let { inspection ->
        PlayedTileInspectionDialog(
            inspection = inspection,
            highContrast = uiState.accessibilitySettings.highContrast,
            languageCode = session?.ruleset?.languageCodes?.firstOrNull() ?: "en",
            onDismiss = { inspectedTile = null }
        )
    }

    // Export / Share Replay Dialog (Code + GIF)
    exportEntry?.let { entry ->
        ReplayExportDialog(
            entry = entry,
            onDismiss = { exportEntry = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GrowingBoardSetupContent(
    modifier: Modifier,
    savedSlots: List<SavedGrowingBoardSummary>,
    onResumeSlot: (String) -> Unit,
    onDeleteSlot: (String) -> Unit,
    selectedMode: GrowingBoardMode,
    onSelectMode: (GrowingBoardMode) -> Unit,
    hardModeDecay: Boolean,
    onToggleHardModeDecay: (Boolean) -> Unit,
    playerCount: Int,
    onSelectPlayerCount: (Int) -> Unit,
    aiCount: Int,
    onSelectAiCount: (Int) -> Unit,
    aiTier: Int,
    onSelectAiTier: (Int) -> Unit,
    showAllRacks: Boolean,
    onToggleShowAllRacks: (Boolean) -> Unit,
    busy: Boolean,
    onStart: () -> Unit
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Multi-slot Saved Growing Board Games (Resume any paused mode/difficulty independently!)
        if (savedSlots.isNotEmpty()) {
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                ),
                modifier = Modifier.fillMaxWidth().testTag("gb_saved_slots_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        tr(R.string.gb_resume_section_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        tr(R.string.gb_resume_section_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                    )
                    savedSlots.forEach { slot ->
                        val modeLabel = when (slot.mode) {
                            GrowingBoardMode.SOLO -> tr(R.string.gb_mode_solo_title)
                            GrowingBoardMode.COOPERATIVE -> tr(R.string.gb_mode_coop_title)
                            GrowingBoardMode.COMPETITIVE -> tr(R.string.gb_mode_comp_title)
                        }
                        val diffLabel = if (slot.hardModeDecay) {
                            tr(R.string.gb_hard_mode_badge)
                        } else {
                            tr(R.string.gb_normal_mode_badge)
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "$modeLabel · $diffLabel",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val decayPart = if (slot.hardModeDecay) " · ⏱ ${slot.decaySecondsRemaining}s" else ""
                                    Text(
                                        "${slot.boardSize}×${slot.boardSize} · ${tr(R.string.gb_hud_score, slot.scoreSummary)} · T${slot.turnNumber}$decayPart",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteSlot(slot.slotKey) },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = tr(R.string.action_delete),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { onResumeSlot(slot.slotKey) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("gb_resume_${slot.slotKey}")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr(R.string.action_resume), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        ElevatedCard(
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        AppIcons.TrendingUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        tr(R.string.gb_setup_hero_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Text(
                    tr(R.string.gb_setup_hero_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        // Mode Picker (Solo / Cooperative / Competitive)
        Text(
            tr(R.string.gb_mode_section_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Triple(GrowingBoardMode.SOLO, R.string.gb_mode_solo_title, R.string.gb_mode_solo_desc),
                Triple(GrowingBoardMode.COOPERATIVE, R.string.gb_mode_coop_title, R.string.gb_mode_coop_desc),
                Triple(GrowingBoardMode.COMPETITIVE, R.string.gb_mode_comp_title, R.string.gb_mode_comp_desc)
            ).forEach { (mode, titleRes, descRes) ->
                val selected = selectedMode == mode
                val tag = when (mode) {
                    GrowingBoardMode.SOLO -> "gb_mode_solo"
                    GrowingBoardMode.COOPERATIVE -> "gb_mode_coop"
                    GrowingBoardMode.COMPETITIVE -> "gb_mode_comp"
                }
                OutlinedCard(
                    border = BorderStroke(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(tag)
                        .clickable { onSelectMode(mode) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr(titleRes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(tr(descRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (selected) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }

        // Hard Mode (Decaying Board) Toggle Card
        OutlinedCard(
            border = BorderStroke(
                width = if (hardModeDecay) 2.dp else 1.dp,
                color = if (hardModeDecay) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant
            ),
            colors = CardDefaults.outlinedCardColors(
                containerColor = if (hardModeDecay) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleHardModeDecay(!hardModeDecay) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        tr(R.string.gb_hard_mode_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (hardModeDecay) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        tr(R.string.gb_hard_mode_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = hardModeDecay,
                    onCheckedChange = onToggleHardModeDecay,
                    modifier = Modifier.testTag("gb_hard_mode_switch")
                )
            }
        }

        // Multi-player options for Cooperative / Competitive
        if (selectedMode != GrowingBoardMode.SOLO) {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(tr(R.string.gb_players_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (cnt in 2..4) {
                            FilterChip(
                                selected = playerCount == cnt,
                                onClick = { onSelectPlayerCount(cnt) },
                                label = { Text(tr(R.string.gb_players_count, cnt)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Text(
                        tr(R.string.gb_ai_seats_heading, aiCount, playerCount - aiCount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (bots in 0 until playerCount) {
                            FilterChip(
                                selected = aiCount == bots,
                                onClick = { onSelectAiCount(bots) },
                                label = {
                                    Text(
                                        if (bots == 0) tr(R.string.gb_all_human_chip) else tr(R.string.gb_bots_chip, bots),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }

                    if (aiCount > 0) {
                        Text(
                            tr(R.string.gb_ai_level_label, aiTier),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = aiTier.toFloat(),
                            onValueChange = { onSelectAiTier(it.toInt().coerceIn(1, PlayerSeat.MAX_AI_LEVEL)) },
                            valueRange = 1f..PlayerSeat.MAX_AI_LEVEL.toFloat(),
                            steps = PlayerSeat.MAX_AI_LEVEL - 2
                        )
                    }

                    if (selectedMode == GrowingBoardMode.COOPERATIVE) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(tr(R.string.gb_show_all_racks_label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.gb_show_all_racks_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = showAllRacks,
                                onCheckedChange = onToggleShowAllRacks,
                                modifier = Modifier.testTag("gb_setup_show_all_racks_switch")
                            )
                        }
                    }
                }
            }
        }

        // Fixed Alternating Milestones Strip (5x5 -> 51x51)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                tr(R.string.gb_stages_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GrowingBoardEngine.STAGES.take(15).forEach { st ->
                    Surface(
                        color = when (st.rewardType) {
                            StageRewardType.BOARD_SIZE -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            StageRewardType.TILES -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                            StageRewardType.START -> MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = when (st.rewardType) {
                                    StageRewardType.START -> "${st.boardSize}×${st.boardSize}"
                                    StageRewardType.BOARD_SIZE -> "↗ ${st.boardSize}×${st.boardSize}"
                                    StageRewardType.TILES -> "+${st.bagTilesAdded} tiles"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = if (st.stageIndex == 0) {
                                    tr(R.string.gb_stage_start, st.bagTilesAdded)
                                } else {
                                    "${st.scoreThreshold} pts"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("… → 51×51", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold)
                        Text("${GrowingBoardEngine.STAGES.size - 1} steps", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Button(
            onClick = onStart,
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .testTag("gb_start_btn")
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Text(tr(R.string.gb_start_btn), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun GrowingBoardHudCard(
    session: GrowingBoardSession,
    displaySeatIndex: Int,
    displaySlot: GrowingBoardEngine.BoardSlotState,
    onSelectCompetitiveSeat: (Int) -> Unit,
    onToggleAllRacks: () -> Unit
) {
    val seatScore = session.effectiveScoreForSeat(displaySeatIndex)
    val currentStage = session.currentStageForSeat(displaySeatIndex)
    val nextStage = session.nextStageForSeat(displaySeatIndex)
    val progress = if (nextStage == null) {
        1f
    } else {
        val span = (nextStage.scoreThreshold - currentStage.scoreThreshold).coerceAtLeast(1)
        ((seatScore - currentStage.scoreThreshold).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "${displaySlot.board.width}×${displaySlot.board.height}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (session.hardModeDecay) {
                        val urgent = session.decaySecondsRemaining <= 12
                        Surface(
                            color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.testTag("gb_decay_timer_pill")
                        ) {
                            Text(
                                text = "⏱ ${session.decaySecondsRemaining}s",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (urgent) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = when (session.mode) {
                            GrowingBoardMode.SOLO -> tr(R.string.gb_hud_score, seatScore)
                            GrowingBoardMode.COOPERATIVE -> tr(R.string.gb_hud_team_score, session.teamScore())
                            GrowingBoardMode.COMPETITIVE -> {
                                val owner = session.seats.firstOrNull { it.seatIndex == displaySeatIndex }?.displayName ?: "P${displaySeatIndex + 1}"
                                tr(R.string.gb_hud_player_score, owner, seatScore)
                            }
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (session.voidedTilesCount > 0) {
                        Text(
                            text = tr(R.string.gb_voided_tiles_badge, session.voidedTilesCount),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        text = tr(R.string.gb_hud_bag, displaySlot.tileBag.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // Expansion threshold bar (shows next alternating reward: Board Size OR +Tiles)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    text = when {
                        nextStage == null ->
                            tr(R.string.gb_max_size_reached, displaySlot.board.width, displaySlot.board.height)
                        nextStage.rewardType == StageRewardType.BOARD_SIZE ->
                            tr(R.string.gb_next_size_progress, seatScore, nextStage.scoreThreshold, nextStage.boardSize, nextStage.boardSize)
                        else ->
                            tr(R.string.gb_next_tiles_progress, seatScore, nextStage.scoreThreshold, nextStage.bagTilesAdded)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Cooperative: active player + live Show All Racks toggle chip
            if (session.mode == GrowingBoardMode.COOPERATIVE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val activeName = session.seats.getOrNull(session.activeSeatIndex)?.displayName ?: ""
                    Text(
                        text = tr(R.string.gb_active_turn_label, activeName),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = session.showAllRacks,
                        onClick = onToggleAllRacks,
                        leadingIcon = {
                            Icon(
                                if (session.showAllRacks) Icons.Default.Check else AppIcons.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(tr(R.string.gb_show_all_racks_chip), maxLines = 1) },
                        modifier = Modifier.testTag("gb_toggle_all_racks_chip")
                    )
                }
            }

            // Competitive: shared board with per-player expanding boundary chips
            if (session.mode == GrowingBoardMode.COMPETITIVE) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    session.seats.forEach { seat ->
                        val isSelected = seat.seatIndex == displaySeatIndex
                        val isTurn = seat.seatIndex == session.activeSeatIndex && !session.isFinished
                        val sz = session.unlockedSizeForSeat(seat.seatIndex)
                        val sc = session.scores[seat.seatIndex] ?: 0
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectCompetitiveSeat(seat.seatIndex) },
                            label = {
                                Text(
                                    text = "${if (isTurn) "▶ " else ""}${seat.displayName} · $sc (${sz}×${sz})",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CooperativeTeammateRacksStrip(
    session: GrowingBoardSession,
    tileTheme: com.competitivewords.app.ui.theme.TileTheme
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().testTag("gb_all_racks_strip")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                tr(R.string.gb_teammate_racks_heading),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            session.seats.filter { it.seatIndex != session.activeSeatIndex }.forEach { seat ->
                val rack = session.racks[seat.seatIndex].orEmpty()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    Text(
                        "${seat.displayName}:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.widthIn(min = 56.dp)
                    )
                    rack.forEach { tile ->
                        Surface(
                            color = BoardPalette.tileFaceColor(tileTheme),
                            shape = RoundedCornerShape(5.dp),
                            border = BorderStroke(1.dp, BoardPalette.tileBorderColor(tileTheme)),
                            modifier = Modifier.size(26.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (tile.isBlank) "?" else tile.symbol,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = BoardPalette.tileTextColor(tileTheme)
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
internal fun GrowingBoardFinishedCard(
    session: GrowingBoardSession,
    onWatchReplay: () -> Unit,
    onExportReplay: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeMode: () -> Unit
) {
    val maxBoard = session.maxBoardSizeReached()
    val summaryScore = when (session.mode) {
        GrowingBoardMode.COOPERATIVE -> session.teamScore()
        else -> session.scores.values.maxOrNull() ?: 0
    }
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        ),
        modifier = Modifier.fillMaxWidth().testTag("gb_finished_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = tr(R.string.gb_finished_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                text = tr(R.string.gb_finished_summary, summaryScore, maxBoard, maxBoard),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            if (session.mode != GrowingBoardMode.SOLO) {
                val sorted = session.seats.sortedByDescending { session.scores[it.seatIndex] ?: 0 }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sorted.forEachIndexed { rank, seat ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "#${rank + 1} ${seat.displayName}: ${session.scores[seat.seatIndex] ?: 0} (${session.unlockedSizeForSeat(seat.seatIndex)}×${session.unlockedSizeForSeat(seat.seatIndex)})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onWatchReplay,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("gb_watch_replay_btn")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.gb_watch_replay_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onExportReplay,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("gb_export_replay_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.replay_export_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onChangeMode,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                ) {
                    Text(tr(R.string.gb_new_setup_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = onPlayAgain,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("gb_play_again_btn")
                ) {
                    Text(tr(R.string.gb_play_again_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
