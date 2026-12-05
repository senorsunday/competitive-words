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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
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
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay

/**
 * **Growing Board** game mode screen.
 *
 * Supports Solo, Cooperative (shared growing board with live Show All Racks toggle),
 * and Competitive (each player expands their own individual board & bag independently).
 * Strictly provides NO hints and NO coaching. Ends automatically when no legal moves remain.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GrowingBoardScreen(
    viewModel: AppViewModel,
    uiState: AppUiState,
    onBack: () -> Unit
) {
    val session = uiState.growingBoardSession
    val drafts = uiState.growingBoardDrafts
    val preview = uiState.growingBoardPreview
    val busy = uiState.growingBoardBusy
    val a11y = uiState.accessibilitySettings
    val isDark = resolveDarkTheme(a11y)

    // Setup configuration state
    var selectedMode by remember { mutableStateOf(GrowingBoardMode.SOLO) }
    var playerCount by remember { mutableIntStateOf(2) }
    var aiCount by remember { mutableIntStateOf(1) }
    var aiTier by remember { mutableIntStateOf(uiState.quickPlaySettings.aiTier) }
    var setupShowAllRacks by remember { mutableStateOf(true) }

    // Active board interaction state (in Competitive mode, viewedSeat lets you preview any player's boundary on the shared board)
    var viewedSeatIndex by remember(session?.sessionId) { mutableIntStateOf(0) }
    var cursor by remember(session?.sessionId) { mutableStateOf(Coord(3, 3)) }
    var axis by remember { mutableStateOf(Axis.HORIZONTAL) }
    var stepDir by remember { mutableIntStateOf(1) }
    var scale by remember(session?.sessionId) { mutableFloatStateOf(1f) }
    var pan by remember(session?.sessionId) { mutableStateOf(Offset.Zero) }
    var pendingBlank by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }
    var swapMode by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(false) }
    var selectedSwapIds by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(setOf<Int>()) }
    var exportEntry by remember { mutableStateOf<MatchHistoryEntry?>(null) }

    // Keep viewed boundary synchronized with active player's turn
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.turnNumber) {
        if (session != null) {
            viewedSeatIndex = session.activeSeatIndex
            val b = session.sharedSlot().board
            cursor = Coord(b.width / 2, b.height / 2)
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
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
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
                selectedMode = selectedMode,
                onSelectMode = {
                    selectedMode = it
                    aiCount = aiCount.coerceIn(0, (playerCount - 1).coerceAtLeast(1))
                },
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
                        showAllRacks = setupShowAllRacks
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
        val remainingRack = remember(activeRack, usedIds) {
            activeRack.filterNot { it.id in usedIds }
        }
        val canSwap = isHumanTurn && GrowingBoardEngine.canSeatSwap(session, session.activeSeatIndex)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // 1. Progress & Score HUD Card
            GrowingBoardHudCard(
                session = session,
                displaySeatIndex = displayBoundarySeat,
                displaySlot = displaySlot,
                onSelectCompetitiveSeat = { seatIdx ->
                    viewedSeatIndex = seatIdx
                },
                onToggleAllRacks = { viewModel.toggleGrowingBoardShowAllRacks() }
            )

            // 2. Board Expansion Celebration Banner (when a threshold was just crossed)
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
                        Text(
                            text = tr(
                                R.string.gb_expanded_banner,
                                ev.fromSize,
                                ev.fromSize,
                                ev.toSize,
                                ev.toSize,
                                ev.tilesAdded
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 3. Competitive boundary preview banner or No-Word-Play swap notice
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

            // 4. Interactive Board Canvas (shared board masked to active/previewed player's boundary)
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
                        scale = (scale * z).coerceIn(1f, 5f)
                        pan = if (scale <= 1.01f) Offset.Zero else pan + d
                    },
                    onTapSquare = { coord ->
                        if (!isHumanTurn) return@InteractiveBoardCanvas
                        if (draftMap.containsKey(coord)) {
                            viewModel.removeGrowingBoardDraftAt(coord)
                            cursor = coord
                        } else if (cursor == coord) {
                            axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                            stepDir = 1
                        } else {
                            cursor = coord
                        }
                    }
                )
            }

            // 5. Cooperative Show-All-Racks Teammate Strip (when toggled ON)
            if (session.mode == GrowingBoardMode.COOPERATIVE && session.showAllRacks && !session.isFinished) {
                CooperativeTeammateRacksStrip(
                    session = session,
                    tileTheme = a11y.tileTheme
                )
            }

            // 6. Finished Summary OR Active Controls
            if (session.isFinished) {
                GrowingBoardFinishedCard(
                    session = session,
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
                            showAllRacks = session.showAllRacks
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
                // Live validation & score preview line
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Active player rack (supports tap-to-place OR swap-selection mode)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                ) {
                    val tilesToShow = if (swapMode) activeRack else remainingRack
                    tilesToShow.forEach { tile ->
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
                                .size(46.dp)
                                .clickable(enabled = !busy) {
                                    if (swapMode) {
                                        selectedSwapIds = if (tile.id in selectedSwapIds) {
                                            selectedSwapIds - tile.id
                                        } else {
                                            selectedSwapIds + tile.id
                                        }
                                    } else {
                                        var target: Coord? = cursor
                                        var steps = 0
                                        val b = displaySlot.board
                                        while (target != null && (b.tileAt(target) != null || draftMap.containsKey(target)) && steps < b.width + b.height) {
                                            val nx = if (axis == Axis.HORIZONTAL) target.x + stepDir else target.x
                                            val ny = if (axis == Axis.VERTICAL) target.y + stepDir else target.y
                                            target = b.topology.normalize(nx, ny, b.width, b.height)
                                            steps++
                                        }
                                        if (target != null) {
                                            if (tile.isBlank) {
                                                pendingBlank = target to tile
                                            } else {
                                                viewModel.placeGrowingBoardDraft(target, tile, null)
                                                val nx = if (axis == Axis.HORIZONTAL) target.x + stepDir else target.x
                                                val ny = if (axis == Axis.VERTICAL) target.y + stepDir else target.y
                                                b.topology.normalize(nx, ny, b.width, b.height)?.let { cursor = it }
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
                }

                // Action Row (NO Hints, NO Coach)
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.recallGrowingBoardDrafts() },
                            enabled = drafts.isNotEmpty() && !busy,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(18.dp))
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.recallGrowingBoardDrafts()
                                swapMode = true
                                selectedSwapIds = emptySet()
                            },
                            enabled = canSwap && !busy,
                            modifier = Modifier.weight(0.95f).defaultMinSize(minHeight = 48.dp).testTag("gb_swap_btn")
                        ) {
                            Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.gb_swap_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = { viewModel.submitGrowingBoardPlay() },
                            enabled = preview is MatchEngine.MovePreviewResult.Valid && !busy,
                            modifier = Modifier.weight(1.25f).defaultMinSize(minHeight = 48.dp).testTag("gb_play_btn")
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

    // Blank Letter Picker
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

    // Export / Share Replay Dialog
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
    selectedMode: GrowingBoardMode,
    onSelectMode: (GrowingBoardMode) -> Unit,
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
                            Text(
                                tr(titleRes),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                tr(descRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (selected) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // Multi-player options for Cooperative / Competitive
        if (selectedMode != GrowingBoardMode.SOLO) {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        tr(R.string.gb_players_heading),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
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
                                Text(
                                    tr(R.string.gb_show_all_racks_label),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    tr(R.string.gb_show_all_racks_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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

        // Fixed Expansion Milestones Strip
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
                GrowingBoardEngine.STAGES.forEach { st ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "${st.boardSize}×${st.boardSize}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                if (st.stageIndex == 0) tr(R.string.gb_stage_start, st.bagTilesAdded)
                                else tr(R.string.gb_stage_threshold, st.scoreThreshold, st.bagTilesAdded),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "${currentStage.boardSize}×${currentStage.boardSize}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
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
                Text(
                    text = tr(R.string.gb_hud_bag, displaySlot.tileBag.size),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            // Expansion threshold bar
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    text = if (nextStage != null) {
                        tr(
                            R.string.gb_next_expansion_progress,
                            seatScore,
                            nextStage.scoreThreshold,
                            nextStage.boardSize,
                            nextStage.boardSize,
                            nextStage.bagTilesAdded
                        )
                    } else {
                        tr(R.string.gb_max_size_reached, currentStage.boardSize, currentStage.boardSize)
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
                        val sScore = session.scores[seat.seatIndex] ?: 0
                        val sSize = session.unlockedSizeForSeat(seat.seatIndex)
                        val isTurn = !session.isFinished && session.activeSeatIndex == seat.seatIndex
                        val selected = displaySeatIndex == seat.seatIndex
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectCompetitiveSeat(seat.seatIndex) },
                            label = {
                                val prefix = if (isTurn) "▶ " else ""
                                Text(
                                    "$prefix${seat.displayName}: $sScore (${sSize}×${sSize})",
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
    val teammates = session.seats.filter { it.seatIndex != session.activeSeatIndex }
    if (teammates.isEmpty()) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().testTag("gb_all_racks_strip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            teammates.forEach { seat ->
                val rack = session.racks[seat.seatIndex].orEmpty()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "${seat.displayName}:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    rack.forEach { tile ->
                        Surface(
                            color = BoardPalette.tileFaceColor(tileTheme),
                            shape = RoundedCornerShape(4.dp),
                            border = BorderStroke(1.dp, BoardPalette.tileBorderColor(tileTheme)),
                            modifier = Modifier.size(24.dp)
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (tile.isBlank) "?" else tile.symbol,
                                    fontSize = 11.sp,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GrowingBoardFinishedCard(
    session: GrowingBoardSession,
    onExportReplay: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeMode: () -> Unit
) {
    val peakSize = session.maxBoardSizeReached()
    ElevatedCard(modifier = Modifier.fillMaxWidth().testTag("gb_finished_card")) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                tr(R.string.gb_finished_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                tr(R.string.gb_finished_subtitle, peakSize, peakSize, session.turnNumber - 1),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when (session.mode) {
                GrowingBoardMode.SOLO -> {
                    Text(
                        tr(R.string.gb_hud_score, session.scores[0] ?: 0),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                GrowingBoardMode.COOPERATIVE -> {
                    Text(
                        tr(R.string.gb_hud_team_score, session.teamScore()),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                GrowingBoardMode.COMPETITIVE -> {
                    val ranked = session.seats.sortedByDescending { session.scores[it.seatIndex] ?: 0 }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ranked.forEachIndexed { idx, seat ->
                            val s = session.scores[seat.seatIndex] ?: 0
                            val w = session.unlockedSizeForSeat(seat.seatIndex)
                            Text(
                                "#${idx + 1} ${seat.displayName}: $s (${w}×${w})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (idx == 0) FontWeight.ExtraBold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onExportReplay,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("gb_export_replay_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.replay_export_btn))
                }
                Button(
                    onClick = onPlayAgain,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("gb_play_again_btn")
                ) {
                    Text(tr(R.string.gb_play_again_btn))
                }
                OutlinedButton(
                    onClick = onChangeMode,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.gb_new_setup_btn))
                }
            }
        }
    }
}
