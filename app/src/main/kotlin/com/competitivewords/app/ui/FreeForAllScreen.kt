package com.competitivewords.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.FreeForAllEngine.BotPhase
import com.competitivewords.core.engine.FreeForAllEngine.EventKind
import com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.ScoreBreakdownBuilder
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay

private enum class FfaOpponentMode {
    VS_BOTS,
    SAME_ROOM,
    ONLINE_HUMANS
}

/**
 * **Free-for-All (No Turns)** real-time simultaneous game screen.
 *
 * Supports solo racing against 1–3 AI bots (with word-length scaled delays and collision
 * reconsideration), real-time Same-Room multiplayer (LAN Wi-Fi, Local Web Host, Nearby Offline,
 * USB Direct), and real-time Online multiplayer against 2–4 human players via Firestore.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FreeForAllScreen(
    viewModel: AppViewModel,
    uiState: AppUiState,
    initialGrowingBoard: Boolean = false,
    onRequestSignIn: () -> Unit = {},
    onBack: () -> Unit,
    onOpenReplay: (String) -> Unit = {}
) {
    val session = uiState.freeForAllSession
    val drafts = uiState.freeForAllDrafts
    val blankExchanges = uiState.freeForAllBlankExchanges
    val preview = uiState.freeForAllPreview
    val busy = uiState.freeForAllBusy
    val paused = uiState.freeForAllPaused
    val onlineRoom = uiState.ffaOnlineRoom
    val isOnline = onlineRoom != null
    val sameRoom = uiState.ffaSameRoom
    val isSameRoom = sameRoom.isActive
    val isMultiplayerLive = isOnline || isSameRoom
    val a11y = uiState.accessibilitySettings
    val isDark = resolveDarkTheme(a11y)

    DisposableEffect(uiState.authenticatedUid) {
        if (uiState.authenticatedUid.isNotBlank()) {
            viewModel.startObservingFfaOpenRooms()
        }
        onDispose {
            viewModel.stopObservingFfaOpenRooms()
        }
    }

    var opponentMode by remember {
        mutableStateOf(
            when {
                sameRoom.isActive -> FfaOpponentMode.SAME_ROOM
                onlineRoom != null -> FfaOpponentMode.ONLINE_HUMANS
                else -> FfaOpponentMode.VS_BOTS
            }
        )
    }
    LaunchedEffect(onlineRoom?.id, sameRoom.isActive) {
        when {
            sameRoom.isActive -> opponentMode = FfaOpponentMode.SAME_ROOM
            onlineRoom != null -> opponentMode = FfaOpponentMode.ONLINE_HUMANS
        }
    }
    var onlineMaxPlayers by remember { mutableIntStateOf(4) }
    var joinCodeInput by remember { mutableStateOf("") }

    // Setup state
    var boardChoice by remember(initialGrowingBoard) {
        mutableStateOf(if (initialGrowingBoard) FfaBoardChoice.GROWING else FfaBoardChoice.BLITZ_11)
    }
    var botCount by remember { mutableIntStateOf(2) }
    var aiTier by remember { mutableIntStateOf(uiState.quickPlaySettings.aiTier) }

    // Active board interaction state
    var cursor by remember(session?.sessionId) { mutableStateOf(Coord(2, 2)) }
    var axis by remember { mutableStateOf(Axis.HORIZONTAL) }
    var stepDir by remember { mutableIntStateOf(1) }
    var scale by remember(session?.sessionId) { mutableFloatStateOf(1f) }
    var pan by remember(session?.sessionId) { mutableStateOf(Offset.Zero) }
    var pendingBlank by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }
    // A growing board shifts every coordinate, so a blank choice made before it grew is stale.
    LaunchedEffect(session?.board?.width, session?.board?.height) { pendingBlank = null }
    var swapMode by remember(session?.sessionId) { mutableStateOf(false) }
    var selectedSwapIds by remember(session?.sessionId) { mutableStateOf(setOf<Int>()) }
    var inspectedTile by remember { mutableStateOf<PlayedTileInspection?>(null) }
    var scoreBreakdownSeat by remember(session?.sessionId) { mutableStateOf<Int?>(null) }
    var exportEntry by remember { mutableStateOf<MatchHistoryEntry?>(null) }
    var showFinishDialog by remember { mutableStateOf(false) }
    var showCollisionBanner by remember { mutableStateOf(false) }
    var rackOrderIds by remember(session?.sessionId) { mutableStateOf<List<Int>>(emptyList()) }
    var rackSortMode by remember { mutableStateOf(RackSortMode.SHUFFLE) }
    var selectedTapTileId by remember(session?.sessionId) { mutableStateOf<Int?>(null) }
    var showFfaPlayConfirm by remember(session?.sessionId) { mutableStateOf(false) }
    // The confirmation shows one specific draft; any change to it (including a board-growth shift)
    // closes the dialog so the player confirms again.
    LaunchedEffect(drafts) { showFfaPlayConfirm = false }
    var showFfaSwapConfirm by remember(session?.sessionId) { mutableStateOf(false) }
    val speakFfa = rememberLocalizedTtsSpeaker(
        enabled = a11y.announceTurnsAloud || a11y.showAccessibleNavigator,
        speechRate = a11y.speechRate,
        appLanguageCode = a11y.appLanguageCode
    )

    // Center cursor when session starts or board resizes
    LaunchedEffect(session?.sessionId, session?.board?.width) {
        if (session != null) {
            val b = session.board
            if (cursor.x !in 0 until b.width || cursor.y !in 0 until b.height) {
                cursor = Coord(b.width / 2, b.height / 2)
            } else if (session.turnHistory.isEmpty() && drafts.isEmpty()) {
                cursor = Coord(b.width / 2, b.height / 2)
            }
        }
    }

    // Flash collision notice briefly when a bot claims a square holding a human draft tile
    LaunchedEffect(uiState.freeForAllCollisionSeq) {
        if (uiState.freeForAllCollisionSeq > 0) {
            showCollisionBanner = true
            delay(2_600L)
            showCollisionBanner = false
        }
    }

    // Real-time 250ms simulation ticker (bot mode only; paused whenever game is paused or finished)
    LaunchedEffect(session?.sessionId, session?.isFinished, paused, busy, isMultiplayerLive) {
        if (session != null && !session.isFinished && !paused && !busy && !isMultiplayerLive && session.botCount() > 0) {
            while (true) {
                delay(250L)
                viewModel.tickFreeForAll(250L)
            }
        }
    }

    BackHandler(
        enabled = (session != null && !session.isFinished) ||
            sameRoom.isActive ||
            onlineRoom != null
    ) {
        if (session != null && !session.isFinished) {
            viewModel.clearFreeForAllSession()
        } else if (sameRoom.isActive) {
            viewModel.leaveFfaSameRoom()
        } else if (onlineRoom != null) {
            viewModel.leaveOnlineFreeForAllRoom()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.ffa_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (session != null && !session.isFinished) {
                                viewModel.clearFreeForAllSession()
                            } else if (sameRoom.isActive) {
                                viewModel.leaveFfaSameRoom()
                            } else if (onlineRoom != null) {
                                viewModel.leaveOnlineFreeForAllRoom()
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
                    if (session != null && !session.isFinished) {
                        if (!isMultiplayerLive) {
                            IconButton(
                                onClick = { viewModel.setFreeForAllPaused(!paused) },
                                modifier = Modifier.size(48.dp).testTag("ffa_pause_btn")
                            ) {
                                Icon(
                                    if (paused) Icons.Default.PlayArrow else AppIcons.Pause,
                                    contentDescription = if (paused) tr(R.string.action_resume) else tr(R.string.ffa_pause_btn)
                                )
                            }
                        }
                        TextButton(
                            onClick = { showFinishDialog = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("ffa_end_btn")
                        ) {
                            Text(tr(R.string.ffa_end_match_btn), maxLines = 1)
                        }
                    } else if (session != null) {
                        IconButton(
                            onClick = { viewModel.clearFreeForAllSession() },
                            modifier = Modifier.size(48.dp).testTag("ffa_new_setup_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = tr(R.string.gb_new_setup_btn))
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (session == null) {
            val isGrowingSelected = boardChoice == FfaBoardChoice.GROWING
            val sizeOverrideSelected = when (boardChoice) {
                FfaBoardChoice.BLITZ_11 -> 11
                FfaBoardChoice.CLASSIC_15 -> 15
                FfaBoardChoice.GROWING -> null
            }
            FreeForAllSetupContent(
                modifier = Modifier.fillMaxSize().padding(pad),
                opponentMode = opponentMode,
                onSelectOpponentMode = { opponentMode = it },
                boardChoice = boardChoice,
                onSelectBoardChoice = { boardChoice = it },
                botCount = botCount,
                onSelectBotCount = { botCount = it },
                aiTier = aiTier,
                onSelectAiTier = { aiTier = it },
                busy = busy,
                authenticatedUid = uiState.authenticatedUid,
                onlineRoom = onlineRoom,
                openOnlineRooms = uiState.ffaOpenRooms,
                onlineStatus = uiState.ffaOnlineStatus,
                onlineBusy = uiState.ffaOnlineBusy,
                onlineMaxPlayers = onlineMaxPlayers,
                onSelectOnlineMaxPlayers = { onlineMaxPlayers = it },
                joinCodeInput = joinCodeInput,
                onJoinCodeChange = { joinCodeInput = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(6) },
                onRequestSignIn = onRequestSignIn,
                onHostOnline = {
                    viewModel.hostOnlineFreeForAllRoom(
                        maxPlayers = onlineMaxPlayers,
                        growingBoard = isGrowingSelected,
                        boardSizeOverride = sizeOverrideSelected
                    )
                },
                onJoinByCode = { viewModel.joinOnlineFreeForAllByCode(joinCodeInput) },
                onJoinOpenRoom = { roomId -> viewModel.joinOnlineFreeForAllRoom(roomId) },
                onStartOnlineMatch = { viewModel.startOnlineFreeForAllMatch() },
                onLeaveOnlineRoom = { viewModel.leaveOnlineFreeForAllRoom() },
                sameRoom = sameRoom,
                onSelectSameRoomTransport = { viewModel.selectFfaSameRoomTransport(it) },
                onToggleWebPin = { viewModel.setFfaWebHostRequirePin(it) },
                onRegenerateWebPin = { viewModel.regenerateFfaWebHostPin() },
                onStartLanHost = {
                    viewModel.startFfaLanHost(
                        maxPlayers = onlineMaxPlayers,
                        growingBoard = isGrowingSelected,
                        boardSizeOverride = sizeOverrideSelected
                    )
                },
                onStartLanDiscover = { viewModel.startFfaLanDiscovery() },
                onConnectLanHost = { host, port -> viewModel.connectFfaLanHost(host, port) },
                onStartLocalWebHost = {
                    viewModel.startFfaLocalWebHost(
                        maxPlayers = onlineMaxPlayers,
                        growingBoard = isGrowingSelected,
                        boardSizeOverride = sizeOverrideSelected
                    )
                },
                onStartNearbyHost = {
                    viewModel.startFfaNearbyHost(
                        maxPlayers = onlineMaxPlayers,
                        growingBoard = isGrowingSelected,
                        boardSizeOverride = sizeOverrideSelected
                    )
                },
                onStartNearbyDiscover = { viewModel.startFfaNearbyDiscovery() },
                onJoinNearbyEndpoint = { endpointId -> viewModel.joinFfaNearbyEndpoint(endpointId) },
                onStartUsbHost = {
                    viewModel.startFfaUsbHost(
                        maxPlayers = onlineMaxPlayers,
                        growingBoard = isGrowingSelected,
                        boardSizeOverride = sizeOverrideSelected
                    )
                },
                onConnectUsbHost = { ip -> viewModel.connectFfaUsbHost(ip) },
                onStartSameRoomMatch = { viewModel.startFfaSameRoomMatch() },
                onLeaveSameRoom = { viewModel.leaveFfaSameRoom() },
                onStart = {
                    viewModel.startFreeForAllSession(
                        botCount = botCount,
                        aiTier = aiTier,
                        growingBoard = isGrowingSelected,
                        boardSizeOverride = sizeOverrideSelected
                    )
                }
            )
            return@Scaffold
        }

        // Opaque full-screen pause cover so the board cannot be scanned while paused
        if (paused && !session.isFinished) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .testTag("ffa_pause_cover")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.size(56.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Text(
                            text = tr(R.string.ffa_paused_title),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = tr(R.string.ffa_paused_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                        )
                        Button(
                            onClick = { viewModel.setFreeForAllPaused(false) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .testTag("ffa_resume_btn")
                        ) {
                            Text(tr(R.string.ffa_resume_btn), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            return@Scaffold
        }

        val isActive = !session.isFinished
        val localPlayerId = when {
            isOnline -> uiState.authenticatedUid.ifBlank { null }
            isSameRoom -> uiState.profile.publicKeyHex.ifBlank { null }
            else -> uiState.authenticatedUid.ifBlank { null }
        }
        val localSeatIndex = session.seatIndexForPlayer(localPlayerId)
        val draftMap = remember(drafts) { drafts.associateBy { it.coord } }
        val usedIds = remember(drafts) { drafts.map { it.tile.id }.toSet() }
        val humanRack = session.rackForSeat(localSeatIndex)
        val effectivePair = remember(session.board, humanRack, blankExchanges) {
            if (blankExchanges.isNotEmpty()) {
                MatchEngine.applyBlankExchanges(session.board, humanRack, blankExchanges) ?: (session.board to humanRack)
            } else {
                session.board to humanRack
            }
        }
        val effectiveBoard = effectivePair.first
        val effectiveRack = effectivePair.second
        val stealableBlankCoords: Set<Coord> = remember(effectiveBoard, effectiveRack, usedIds, isActive) {
            if (isActive && session.ruleset.allowStealBlank) {
                val available = effectiveRack.filterNot { it.id in usedIds }
                MatchEngine.findStealableBlanks(effectiveBoard, available).map { it.boardCoord }.toSet()
            } else {
                emptySet()
            }
        }
        val orderedRack = remember(effectiveRack, rackOrderIds, rackSortMode) {
            SharedBoardControls.applyRackOrder(effectiveRack, rackOrderIds, rackSortMode)
        }
        val remainingRack = remember(orderedRack, usedIds) {
            orderedRack.filterNot { it.id in usedIds }
        }
        val canSwap = isActive && session.tileBag.isNotEmpty() && effectiveRack.isNotEmpty()

        fun advanceCursorFrom(start: Coord) {
            SharedBoardControls.advanceCursorPast(
                board = effectiveBoard,
                draftCoords = draftMap.keys,
                start = start,
                axis = axis,
                stepDir = stepDir
            )?.let { cursor = it }
        }

        fun findNextPlaceableCoord(from: Coord): Coord? =
            SharedBoardControls.findNextPlaceableCoord(
                board = effectiveBoard,
                draftCoords = draftMap.keys,
                from = from,
                axis = axis,
                stepDir = stepDir
            )

        @Composable
        fun FfaHudSection(modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FreeForAllHudCard(
                    session = session,
                    localSeatIndex = localSeatIndex,
                    isOnline = isOnline,
                    sameRoomTransport = if (isSameRoom) sameRoom.transport else null,
                    onClickScore = { seatIdx -> scoreBreakdownSeat = seatIdx }
                )
                if (showCollisionBanner) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().testTag("ffa_collision_banner")
                    ) {
                        Text(
                            text = tr(R.string.ffa_draft_collision_notice),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                val liveErr = uiState.ffaOnlineStatus ?: sameRoom.errorMessage
                liveErr?.let { errMsg ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errMsg,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        @Composable
        fun FfaBoardSection(modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    InteractiveBoardCanvas(
                        board = effectiveBoard,
                        draftMap = draftMap,
                        selectedCursor = if (isActive) cursor else null,
                        cursorAxis = axis,
                        cursorStepDir = stepDir,
                        isDark = isDark,
                        highContrast = a11y.highContrast,
                        scale = scale,
                        pan = pan,
                        lastPlayTurn = session.turnHistory.lastOrNull()?.turnNumber,
                        emphasizeLastMove = a11y.emphasizeLastMoveTiles,
                        stealableBlankCoords = stealableBlankCoords,
                        mysteryBonusSquares = false,
                        onTransform = { z, d ->
                            val next = SharedBoardControls.applyPinchTransform(scale, pan, z, d)
                            scale = next.scale
                            pan = next.pan
                        },
                        onTapSquare = { coord ->
                            if (isActive && draftMap.containsKey(coord)) {
                                viewModel.removeFreeForAllDraftAt(coord)
                                cursor = coord
                                return@InteractiveBoardCanvas
                            }
                            if (isActive && coord in stealableBlankCoords) {
                                if (viewModel.stealFreeForAllBlankAt(coord)) {
                                    return@InteractiveBoardCanvas
                                }
                            }
                            if (effectiveBoard.tileAt(coord) != null) {
                                val synthetic = FreeForAllEngine.asSyntheticMatchState(session, localSeatIndex)
                                TileInspector.inspectPlayedTile(synthetic, coord)?.let { inspectedTile = it }
                                return@InteractiveBoardCanvas
                            }
                            if (!isActive || effectiveBoard.isBlocked(coord)) return@InteractiveBoardCanvas
                            val tapTile = if (a11y.tapTileFirstMode && !swapMode) {
                                remainingRack.firstOrNull { it.id == selectedTapTileId }
                            } else null
                            if (tapTile != null) {
                                cursor = coord
                                selectedTapTileId = null
                                if (tapTile.isBlank) {
                                    pendingBlank = coord to tapTile
                                } else {
                                    viewModel.placeFreeForAllDraft(coord, tapTile, null)
                                    advanceCursorFrom(coord)
                                }
                                return@InteractiveBoardCanvas
                            }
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
                    onShuffleRack = if (isActive) {
                        {
                            rackOrderIds = SharedBoardControls.sortRackTiles(orderedRack, RackSortMode.SHUFFLE).map { it.id }
                            rackSortMode = RackSortMode.SHUFFLE
                        }
                    } else null,
                    rackSortLabel = if (isActive) AppLocalization.rackSortLabel(res, rackSortMode) else null,
                    onCycleRackSort = if (isActive) {
                        {
                            val next = rackSortMode.next()
                            rackSortMode = next
                            rackOrderIds = SharedBoardControls.sortRackTiles(orderedRack, next).map { it.id }
                        }
                    } else null,
                    cursorAxis = if (isActive) axis else null,
                    cursorStepDir = stepDir,
                    highContrast = a11y.highContrast,
                    onToggleDirection = if (isActive) {
                        {
                            axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                            stepDir = 1
                        }
                    } else null
                )

                if (a11y.visualAudioCues && !session.isFinished && isActive) {
                    val ffaCue: Pair<String, VisualCueKind>? = when (preview) {
                        is MatchEngine.MovePreviewResult.Invalid -> preview.reason to VisualCueKind.ERROR_ALERT
                        is MatchEngine.MovePreviewResult.Valid -> tr(
                            R.string.match_preview_valid,
                            preview.formedWords.joinToString(" + ") { it.displayLabel() },
                            preview.totalScore
                        ) to VisualCueKind.VALID_PLAY
                        else -> null
                    }
                    ffaCue?.let { (text, kind) ->
                        VisualAudioCueBanner(
                            cueText = text,
                            kind = kind,
                            highContrast = a11y.highContrast,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                if (a11y.showAccessibleNavigator && !session.isFinished && isActive) {
                    val lastMoveCoords = remember(session.turnHistory) {
                        val lastPlay = session.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }?.action as? TurnAction.PlayWords
                        lastPlay?.placements?.map { it.coord }?.toSet().orEmpty()
                    }
                    val lastMoveCenter = lastMoveCoords.firstOrNull()
                    val squareDesc = describeBoardSquare(res, effectiveBoard, draftMap, cursor, cursor in lastMoveCoords)
                    AccessibleBoardNavigatorPanel(
                        squareDescription = squareDesc,
                        directionLabel = AppLocalization.cursorDirectionLabel(res, axis, stepDir),
                        hasLastMove = lastMoveCenter != null,
                        largeTouchTargets = a11y.largeTouchTargets,
                        highContrast = a11y.highContrast,
                        onStep = { dx, dy ->
                            val nextCoord = stepBoardCursor(effectiveBoard, cursor, dx, dy)
                            cursor = nextCoord
                            if (a11y.announceTurnsAloud) {
                                speakFfa(describeBoardSquare(res, effectiveBoard, draftMap, nextCoord, nextCoord in lastMoveCoords))
                            }
                        },
                        onToggleDirection = {
                            axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                            stepDir = 1
                        },
                        onJumpNextAnchor = {
                            findNextAnchorSquare(effectiveBoard, cursor)?.let { anchor ->
                                cursor = anchor
                                speakFfa(describeBoardSquare(res, effectiveBoard, draftMap, anchor, anchor in lastMoveCoords))
                            }
                        },
                        onJumpLastPlay = {
                            lastMoveCenter?.let { target ->
                                cursor = target
                                speakFfa(describeBoardSquare(res, effectiveBoard, draftMap, target, isLastMove = true))
                            }
                        },
                        onReadSquare = { speakFfa(squareDesc) },
                        onReadRack = { speakFfa(describeRack(res, remainingRack)) },
                        onReadBoardSummary = {
                            val synthetic = FreeForAllEngine.asSyntheticMatchState(session, localSeatIndex)
                            speakFfa(describeBoardSummary(res, synthetic, localSeatIndex))
                        },
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        @Composable
        fun FfaRackSection(useFlowRack: Boolean, modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (session.isFinished) {
                    val canRematchLive = (isOnline && onlineRoom.hostUid == uiState.authenticatedUid) ||
                        (isSameRoom && sameRoom.isHost && sameRoom.players.size >= 2)
                    FreeForAllFinishedCard(
                        session = session,
                        isLiveMultiplayer = isMultiplayerLive,
                        canRematchLive = canRematchLive,
                        onShowScoreBreakdown = { scoreBreakdownSeat = localSeatIndex },
                        onWatchReplay = { onOpenReplay(session.sessionId) },
                        onExportReplay = { exportEntry = viewModel.buildFreeForAllReplayEntry() },
                        onPlayAgain = {
                            when {
                                isSameRoom -> if (canRematchLive) viewModel.rematchFfaSameRoom()
                                isOnline -> if (canRematchLive) viewModel.rematchOnlineFreeForAll()
                                else -> {
                                    val sizeOverride = if (session.growingBoard) null else session.ruleset.boardWidth
                                    viewModel.startFreeForAllSession(
                                        botCount = session.botCount(),
                                        aiTier = session.seats.firstOrNull { it.kind == PlayerKind.AI }?.aiTier
                                            ?: uiState.quickPlaySettings.aiTier,
                                        growingBoard = session.growingBoard,
                                        boardSizeOverride = sizeOverride
                                    )
                                }
                            }
                        },
                        onChangeSetup = { viewModel.clearFreeForAllSession() }
                    )
                } else {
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

                    val tilesToShow = if (swapMode) orderedRack else remainingRack
                    val tileSizeDp = if (a11y.largeTouchTargets) 56.dp else 48.dp
                    val tileGapDp = if (a11y.largeTouchTargets) 10.dp else 6.dp
                    val actionBtnSize = if (a11y.largeTouchTargets) 56.dp else 48.dp
                    if (a11y.tapTileFirstMode && !a11y.distractionFreeHud && !swapMode) {
                        val tapTileSelected = remainingRack.firstOrNull { it.id == selectedTapTileId }
                        Text(
                            text = if (tapTileSelected != null) {
                                tr(R.string.a11y_tap_tile_first_selected_hint, if (tapTileSelected.isBlank) "?" else tapTileSelected.symbol)
                            } else {
                                tr(R.string.a11y_tap_tile_first_idle_hint)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    @Composable
                    fun RenderTile(tile: Tile) {
                        val isSelectedForSwap = swapMode && tile.id in selectedSwapIds
                        val isSelectedForTap = !swapMode && a11y.tapTileFirstMode && selectedTapTileId == tile.id
                        val isHighlighted = isSelectedForSwap || isSelectedForTap
                        Surface(
                            color = if (isHighlighted) MaterialTheme.colorScheme.primaryContainer else BoardPalette.tileFaceColor(a11y.tileTheme),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                width = if (isHighlighted) 3.dp else 1.5.dp,
                                color = if (isHighlighted) MaterialTheme.colorScheme.primary else BoardPalette.tileBorderColor(a11y.tileTheme)
                            ),
                            modifier = Modifier
                                .size(tileSizeDp)
                                .clickable(enabled = !busy) {
                                    if (swapMode) {
                                        selectedSwapIds = if (tile.id in selectedSwapIds) {
                                            selectedSwapIds - tile.id
                                        } else {
                                            selectedSwapIds + tile.id
                                        }
                                    } else if (a11y.tapTileFirstMode) {
                                        selectedTapTileId = if (selectedTapTileId == tile.id) null else tile.id
                                    } else {
                                        val target = findNextPlaceableCoord(cursor)
                                        if (target != null) {
                                            if (tile.isBlank) {
                                                pendingBlank = target to tile
                                            } else {
                                                viewModel.placeFreeForAllDraft(target, tile, null)
                                                advanceCursorFrom(target)
                                            }
                                        }
                                    }
                                }
                        ) {
                            val tileText = if (isHighlighted) MaterialTheme.colorScheme.onPrimaryContainer else BoardPalette.tileTextColor(a11y.tileTheme)
                            Box(Modifier.fillMaxSize()) {
                                Text(
                                    text = if (tile.isBlank) "?" else tile.symbol,
                                    fontSize = if (a11y.largeTouchTargets) 22.sp else 19.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = tileText,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                                Text(
                                    text = tile.points.toString(),
                                    fontSize = if (a11y.largeTouchTargets) 11.sp else 9.sp,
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
                            horizontalArrangement = Arrangement.spacedBy(tileGapDp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(tileGapDp)
                        ) {
                            tilesToShow.forEach { RenderTile(it) }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(tileGapDp, Alignment.CenterHorizontally)
                        ) {
                            tilesToShow.forEach { RenderTile(it) }
                        }
                    }

                    if (showFfaPlayConfirm) {
                        val validPreview = preview as? MatchEngine.MovePreviewResult.Valid
                        AlertDialog(
                            onDismissRequest = { showFfaPlayConfirm = false },
                            title = { Text(tr(R.string.match_confirm_play_title), fontWeight = FontWeight.Bold) },
                            text = {
                                Text(
                                    if (validPreview != null) {
                                        tr(
                                            R.string.match_confirm_play_body,
                                            validPreview.formedWords.joinToString(" + ") { it.displayLabel() },
                                            validPreview.totalScore
                                        )
                                    } else {
                                        tr(R.string.match_confirm_play_review)
                                    }
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showFfaPlayConfirm = false
                                        viewModel.submitFreeForAllPlay()
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.gb_play_btn)) }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showFfaPlayConfirm = false },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.action_cancel)) }
                            }
                        )
                    }
                    if (showFfaSwapConfirm) {
                        AlertDialog(
                            onDismissRequest = { showFfaSwapConfirm = false },
                            title = { Text(tr(R.string.a11y_confirm_swap_title), fontWeight = FontWeight.Bold) },
                            text = { Text(tr(R.string.a11y_confirm_swap_body, selectedSwapIds.size)) },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showFfaSwapConfirm = false
                                        viewModel.submitFreeForAllSwap(selectedSwapIds.toList())
                                        swapMode = false
                                        selectedSwapIds = emptySet()
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.gb_swap_confirm_btn, selectedSwapIds.size)) }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showFfaSwapConfirm = false },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.action_cancel)) }
                            }
                        )
                    }

                    if (swapMode) {
                        val maxSwappable = session.tileBag.size
                        val swapCount = selectedSwapIds.size
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    swapMode = false
                                    selectedSwapIds = emptySet()
                                },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize)
                            ) {
                                Text(tr(R.string.action_cancel), maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    if (a11y.confirmPassAndSwap || a11y.confirmBeforePlay) {
                                        showFfaSwapConfirm = true
                                    } else {
                                        viewModel.submitFreeForAllSwap(selectedSwapIds.toList())
                                        swapMode = false
                                        selectedSwapIds = emptySet()
                                    }
                                },
                                enabled = swapCount in 1..maxSwappable && !busy,
                                modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = actionBtnSize).testTag("ffa_confirm_swap_btn")
                            ) {
                                Text(tr(R.string.gb_swap_confirm_btn, swapCount), maxLines = 1)
                            }
                        }
                    } else {
                        @Composable
                        fun FfaSecondaryActions() {
                            OutlinedButton(
                                onClick = {
                                    val removed = viewModel.undoLastFreeForAllDraft()
                                    if (removed != null) cursor = removed
                                },
                                enabled = drafts.isNotEmpty() && !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.size(actionBtnSize).testTag("ffa_undo_btn")
                            ) {
                                Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(20.dp))
                            }
                            if (drafts.size >= 2 || blankExchanges.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        val first = drafts.firstOrNull()?.coord
                                        viewModel.recallFreeForAllDrafts()
                                        if (first != null) cursor = first
                                    },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                    modifier = Modifier.size(actionBtnSize).testTag("ffa_clear_btn")
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = tr(R.string.match_btn_clear), modifier = Modifier.size(20.dp))
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.recallFreeForAllDrafts()
                                    swapMode = true
                                    selectedSwapIds = emptySet()
                                },
                                enabled = canSwap && !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.size(actionBtnSize).testTag("ffa_swap_btn")
                            ) {
                                Icon(AppIcons.SwapHoriz, contentDescription = tr(R.string.gb_swap_btn), modifier = Modifier.size(20.dp))
                            }
                        }
                        val onFfaPlayClick: () -> Unit = {
                            if (a11y.confirmBeforePlay) {
                                showFfaPlayConfirm = true
                            } else {
                                viewModel.submitFreeForAllPlay()
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (a11y.leftHandedControls) {
                                Button(
                                    onClick = onFfaPlayClick,
                                    enabled = preview is MatchEngine.MovePreviewResult.Valid && !busy,
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize).testTag("ffa_play_btn")
                                ) {
                                    Text(tr(R.string.gb_play_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                FfaSecondaryActions()
                            } else {
                                FfaSecondaryActions()
                                Button(
                                    onClick = onFfaPlayClick,
                                    enabled = preview is MatchEngine.MovePreviewResult.Valid && !busy,
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize).testTag("ffa_play_btn")
                                ) {
                                    Text(tr(R.string.gb_play_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        AdaptiveScreenContainer(modifier = Modifier.fillMaxSize().padding(pad)) { metrics ->
            if (metrics.useTwoPaneLayout) {
                HingeAwareTwoPaneRow(
                    metrics = metrics,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
                    firstWeight = 1.35f,
                    secondWeight = 0.85f,
                    secondMinWidth = 300.dp,
                    secondMaxWidth = 440.dp,
                    first = { FfaBoardSection(modifier = Modifier.fillMaxSize()) },
                    second = {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(end = 4.dp, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FfaHudSection(modifier = Modifier.fillMaxWidth())
                            HorizontalDivider()
                            FfaRackSection(useFlowRack = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FfaHudSection(modifier = Modifier.fillMaxWidth())
                    FfaBoardSection(modifier = Modifier.fillMaxWidth().weight(1f))
                    FfaRackSection(useFlowRack = false, modifier = Modifier.fillMaxWidth())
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
                                viewModel.placeFreeForAllDraft(coord, tile, sym)
                                pendingBlank = null
                                session?.board?.let { b ->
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

    if (showFinishDialog) {
        AlertDialog(
            onDismissRequest = { showFinishDialog = false },
            title = { Text(tr(R.string.ffa_end_confirm_title)) },
            text = { Text(tr(R.string.ffa_end_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showFinishDialog = false
                        viewModel.finishFreeForAllSession()
                    }
                ) { Text(tr(R.string.ffa_end_match_btn)) }
            },
            dismissButton = {
                TextButton(onClick = { showFinishDialog = false }) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    inspectedTile?.let { inspection ->
        PlayedTileInspectionDialog(
            inspection = inspection,
            highContrast = uiState.accessibilitySettings.highContrast,
            languageCode = session?.ruleset?.languageCodes?.firstOrNull() ?: "en",
            onDismiss = { inspectedTile = null }
        )
    }

    exportEntry?.let { entry ->
        ReplayExportDialog(
            entry = entry,
            onDismiss = { exportEntry = null }
        )
    }

    scoreBreakdownSeat?.let { initialSeat ->
        session?.let { activeSession ->
            PlayerScoreBreakdownDialog(
                seats = activeSession.seats,
                scores = activeSession.scores,
                initialSeatIndex = initialSeat,
                entriesForSeat = { seatIdx -> ScoreBreakdownBuilder.fromFreeForAllSession(activeSession, seatIdx) },
                onDismiss = { scoreBreakdownSeat = null }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FreeForAllSetupContent(
    modifier: Modifier,
    opponentMode: FfaOpponentMode,
    onSelectOpponentMode: (FfaOpponentMode) -> Unit,
    boardChoice: FfaBoardChoice,
    onSelectBoardChoice: (FfaBoardChoice) -> Unit,
    botCount: Int,
    onSelectBotCount: (Int) -> Unit,
    aiTier: Int,
    onSelectAiTier: (Int) -> Unit,
    busy: Boolean,
    authenticatedUid: String,
    onlineRoom: MultiplayerRoomDoc?,
    openOnlineRooms: List<MultiplayerRoomDoc>,
    onlineStatus: String?,
    onlineBusy: Boolean,
    onlineMaxPlayers: Int,
    onSelectOnlineMaxPlayers: (Int) -> Unit,
    joinCodeInput: String,
    onJoinCodeChange: (String) -> Unit,
    onRequestSignIn: () -> Unit,
    onHostOnline: () -> Unit,
    onJoinByCode: () -> Unit,
    onJoinOpenRoom: (String) -> Unit,
    onStartOnlineMatch: () -> Unit,
    onLeaveOnlineRoom: () -> Unit,
    sameRoom: FfaSameRoomState,
    onSelectSameRoomTransport: (FfaSameRoomTransport) -> Unit,
    onToggleWebPin: (Boolean) -> Unit,
    onRegenerateWebPin: () -> Unit,
    onStartLanHost: () -> Unit,
    onStartLanDiscover: () -> Unit,
    onConnectLanHost: (String, Int) -> Unit,
    onStartLocalWebHost: () -> Unit,
    onStartNearbyHost: () -> Unit,
    onStartNearbyDiscover: () -> Unit,
    onJoinNearbyEndpoint: (String) -> Unit,
    onStartUsbHost: () -> Unit,
    onConnectUsbHost: (String) -> Unit,
    onStartSameRoomMatch: () -> Unit,
    onLeaveSameRoom: () -> Unit,
    onStart: () -> Unit
) {
    val lockedInRoom = onlineRoom != null || sameRoom.isActive

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ElevatedCard(
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(AppIcons.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    Text(
                        tr(R.string.ffa_setup_hero_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
                Text(
                    tr(R.string.ffa_setup_hero_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
        }

        // 3-way mode switcher: vs Bots | Same Room | Online
        val modeOptions = listOf(
            Triple(FfaOpponentMode.VS_BOTS, R.string.ffa_mode_vs_bots, "ffa_mode_bots_chip"),
            Triple(FfaOpponentMode.SAME_ROOM, R.string.ffa_mode_same_room, "ffa_mode_sameroom_chip"),
            Triple(FfaOpponentMode.ONLINE_HUMANS, R.string.ffa_mode_online_humans, "ffa_mode_online_chip")
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            modeOptions.forEachIndexed { idx, (mode, labelRes, tag) ->
                val selected = opponentMode == mode
                SegmentedButton(
                    selected = selected,
                    onClick = { if (!lockedInRoom) onSelectOpponentMode(mode) },
                    enabled = !lockedInRoom || selected,
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = modeOptions.size),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag(tag)
                ) {
                    Text(
                        text = tr(labelRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (opponentMode == FfaOpponentMode.SAME_ROOM) {
            FreeForAllSameRoomPanel(
                sameRoom = sameRoom,
                maxPlayers = onlineMaxPlayers,
                onSelectMaxPlayers = onSelectOnlineMaxPlayers,
                boardFormatSelector = {
                    FfaBoardFormatSelector(boardChoice = boardChoice, onSelectBoardChoice = onSelectBoardChoice)
                },
                onSelectTransport = onSelectSameRoomTransport,
                onToggleWebPin = onToggleWebPin,
                onRegenerateWebPin = onRegenerateWebPin,
                onStartLanHost = onStartLanHost,
                onStartLanDiscover = onStartLanDiscover,
                onConnectLanHost = onConnectLanHost,
                onStartLocalWebHost = onStartLocalWebHost,
                onStartNearbyHost = onStartNearbyHost,
                onStartNearbyDiscover = onStartNearbyDiscover,
                onJoinNearbyEndpoint = onJoinNearbyEndpoint,
                onStartUsbHost = onStartUsbHost,
                onConnectUsbHost = onConnectUsbHost,
                onStartMatch = onStartSameRoomMatch,
                onLeaveRoom = onLeaveSameRoom
            )
            return@Column
        }

        if (opponentMode == FfaOpponentMode.ONLINE_HUMANS) {
            FfaOnlineSetupPanel(
                boardChoice = boardChoice,
                onSelectBoardChoice = onSelectBoardChoice,
                authenticatedUid = authenticatedUid,
                onlineRoom = onlineRoom,
                openOnlineRooms = openOnlineRooms,
                onlineStatus = onlineStatus,
                onlineBusy = onlineBusy,
                onlineMaxPlayers = onlineMaxPlayers,
                onSelectOnlineMaxPlayers = onSelectOnlineMaxPlayers,
                joinCodeInput = joinCodeInput,
                onJoinCodeChange = onJoinCodeChange,
                onRequestSignIn = onRequestSignIn,
                onHostOnline = onHostOnline,
                onJoinByCode = onJoinByCode,
                onJoinOpenRoom = onJoinOpenRoom,
                onStartOnlineMatch = onStartOnlineMatch,
                onLeaveOnlineRoom = onLeaveOnlineRoom,
                showBoardFormatSelector = true
            )
            return@Column
        }

        // Board Format (vs Bots)
        Text(tr(R.string.ffa_board_section_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        FfaBoardFormatSelector(boardChoice = boardChoice, onSelectBoardChoice = onSelectBoardChoice)

        FfaBotsSetupPanel(
            botCount = botCount,
            onSelectBotCount = onSelectBotCount,
            aiTier = aiTier,
            onSelectAiTier = onSelectAiTier,
            busy = busy,
            startButtonTag = "ffa_start_btn",
            onStart = onStart
        )
    }
}

@Composable
internal fun FfaOnlineSetupPanel(
    boardChoice: FfaBoardChoice,
    onSelectBoardChoice: (FfaBoardChoice) -> Unit,
    authenticatedUid: String,
    onlineRoom: MultiplayerRoomDoc?,
    openOnlineRooms: List<MultiplayerRoomDoc>,
    onlineStatus: String?,
    onlineBusy: Boolean,
    onlineMaxPlayers: Int,
    onSelectOnlineMaxPlayers: (Int) -> Unit,
    joinCodeInput: String,
    onJoinCodeChange: (String) -> Unit,
    onRequestSignIn: () -> Unit,
    onHostOnline: () -> Unit,
    onJoinByCode: () -> Unit,
    onJoinOpenRoom: (String) -> Unit,
    onStartOnlineMatch: () -> Unit,
    onLeaveOnlineRoom: () -> Unit,
    showBoardFormatSelector: Boolean = true
) {
    val clipboard = LocalClipboardManager.current
    var copiedCode by remember(onlineRoom?.roomCode) { mutableStateOf(false) }

    if (onlineStatus != null) {
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = onlineStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(12.dp)
            )
        }
    }

    if (authenticatedUid.isBlank()) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = tr(R.string.ffa_online_sign_in_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = tr(R.string.ffa_online_sign_in_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onRequestSignIn,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("ffa_online_signin_btn")
                ) {
                    Text(tr(R.string.ffa_online_sign_in_btn), fontWeight = FontWeight.Bold)
                }
            }
        }
    } else if (onlineRoom != null) {
        val isHost = onlineRoom.hostUid == authenticatedUid
        ElevatedCard(
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth().testTag("ffa_online_waiting_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr(R.string.ffa_online_waiting_title, onlineRoom.roomCode),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "${onlineRoom.rulesetName} · ${tr(R.string.ffa_online_players_joined, onlineRoom.members.size, onlineRoom.maxPlayers)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(onlineRoom.roomCode))
                            copiedCode = true
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("ffa_copy_code_btn")
                    ) {
                        Text(if (copiedCode) tr(R.string.ffa_online_code_copied) else tr(R.string.ffa_online_copy_code_btn))
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    onlineRoom.members.forEach { member ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = member.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (member.uid == onlineRoom.hostUid) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = tr(R.string.ffa_online_host_badge),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (!isHost) {
                    Text(
                        text = tr(R.string.ffa_online_waiting_for_host),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onLeaveOnlineRoom,
                        enabled = !onlineBusy,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ffa_leave_room_btn")
                    ) {
                        Text(tr(R.string.ffa_online_leave_btn), maxLines = 1)
                    }
                    if (isHost) {
                        Button(
                            onClick = onStartOnlineMatch,
                            enabled = onlineRoom.members.size >= 2 && !onlineBusy,
                            modifier = Modifier.weight(1.4f).defaultMinSize(minHeight = 48.dp).testTag("ffa_start_online_btn")
                        ) {
                            if (onlineBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Text(tr(R.string.ffa_online_start_match_btn), fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    } else {
        if (showBoardFormatSelector) {
            Text(tr(R.string.ffa_board_section_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            FfaBoardFormatSelector(boardChoice = boardChoice, onSelectBoardChoice = onSelectBoardChoice)
        }

        // Host Real-Time Room Card
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.ffa_online_host_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(tr(R.string.ffa_online_max_players_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (cnt in 2..4) {
                        FilterChip(
                            selected = onlineMaxPlayers == cnt,
                            onClick = { onSelectOnlineMaxPlayers(cnt) },
                            label = { Text(tr(R.string.ffa_online_players_chip, cnt), maxLines = 1) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }
                Button(
                    onClick = onHostOnline,
                    enabled = !onlineBusy,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("ffa_host_online_btn")
                ) {
                    if (onlineBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(tr(R.string.ffa_online_host_btn), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Join by Room Code Card
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.ffa_online_join_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = joinCodeInput,
                        onValueChange = onJoinCodeChange,
                        label = { Text(tr(R.string.ffa_online_code_label)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("ffa_join_code_input")
                    )
                    Button(
                        onClick = onJoinByCode,
                        enabled = joinCodeInput.length == 6 && !onlineBusy,
                        modifier = Modifier.defaultMinSize(minHeight = 52.dp).testTag("ffa_join_code_btn")
                    ) {
                        Text(tr(R.string.ffa_online_join_btn), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Open Online Free-for-All Rooms
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr(R.string.ffa_online_open_rooms_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (openOnlineRooms.isEmpty()) {
                    Text(
                        text = tr(R.string.ffa_online_no_open_rooms),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    openOnlineRooms.forEach { room ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${room.hostName} · ${room.roomCode}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${room.rulesetName} · ${tr(R.string.ffa_online_players_joined, room.members.size, room.maxPlayers)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { onJoinOpenRoom(room.id) },
                                    enabled = !onlineBusy,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text(tr(R.string.ffa_online_join_btn), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FfaBotsSetupPanel(
    botCount: Int,
    onSelectBotCount: (Int) -> Unit,
    aiTier: Int,
    onSelectAiTier: (Int) -> Unit,
    busy: Boolean,
    startButtonTag: String = "ffa_start_btn",
    onStart: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr(R.string.ffa_bots_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (cnt in 1..3) {
                    FilterChip(
                        selected = botCount == cnt,
                        onClick = { onSelectBotCount(cnt) },
                        label = { Text(tr(R.string.gb_bots_chip, cnt), maxLines = 1) },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ffa_bot_count_$cnt")
                    )
                }
            }

            Text(
                tr(R.string.gb_ai_level_label, aiTier),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Slider(
                value = aiTier.toFloat(),
                onValueChange = { onSelectAiTier(it.toInt().coerceIn(1, PlayerSeat.MAX_AI_LEVEL)) },
                valueRange = 1f..PlayerSeat.MAX_AI_LEVEL.toFloat(),
                steps = PlayerSeat.MAX_AI_LEVEL - 2
            )
            val shortSec = (FreeForAllEngine.computePlayDelayMs(aiTier, 3, 2, botCount, applyJitter = false) / 100L) / 10.0
            val longSec = (FreeForAllEngine.computePlayDelayMs(aiTier, 7, 7, botCount, applyJitter = false) / 100L) / 10.0
            Text(
                tr(R.string.ffa_ai_pacing_note, String.format(java.util.Locale.US, "%.1f", shortSec), String.format(java.util.Locale.US, "%.1f", longSec)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Button(
        onClick = onStart,
        enabled = !busy,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .testTag(startButtonTag)
    ) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Default.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(tr(R.string.ffa_start_btn), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun FfaBoardFormatSelector(
    boardChoice: FfaBoardChoice,
    onSelectBoardChoice: (FfaBoardChoice) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple(FfaBoardChoice.BLITZ_11, R.string.ffa_board_blitz_title, R.string.ffa_board_blitz_desc),
            Triple(FfaBoardChoice.CLASSIC_15, R.string.ffa_board_classic_title, R.string.ffa_board_classic_desc),
            Triple(FfaBoardChoice.GROWING, R.string.ffa_board_growing_title, R.string.ffa_board_growing_desc)
        ).forEach { (choice, titleRes, descRes) ->
            val selected = boardChoice == choice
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
                    .testTag("ffa_board_${choice.name.lowercase()}")
                    .clickable { onSelectBoardChoice(choice) }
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
}

@Composable
private fun FreeForAllHudCard(
    session: FreeForAllSession,
    localSeatIndex: Int,
    isOnline: Boolean,
    sameRoomTransport: FfaSameRoomTransport? = null,
    onClickScore: (Int) -> Unit = {}
) {
    val totalSec = (session.elapsedMillis / 1_000L).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    val elapsedLabel = String.format(java.util.Locale.US, "%d:%02d", min, sec)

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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(6.dp)) {
                        Text(
                            text = "${session.board.width}×${session.board.height}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (isOnline || sameRoomTransport != null) {
                        val livePrefix = if (sameRoomTransport != null) {
                            "● ${tr(R.string.ffa_online_live_badge)} · ${ffaSameRoomTransportShortLabel(sameRoomTransport)}"
                        } else {
                            "● ${tr(R.string.ffa_online_live_badge)}"
                        }
                        Surface(color = MaterialTheme.colorScheme.tertiary, shape = RoundedCornerShape(6.dp)) {
                            Text(
                                text = "$livePrefix · ${tr(R.string.ffa_online_moves_badge, session.turnHistory.size)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    } else {
                        Surface(color = MaterialTheme.colorScheme.tertiary, shape = RoundedCornerShape(6.dp)) {
                            Text(
                                text = "⚡ $elapsedLabel",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = tr(R.string.gb_hud_bag, session.tileBag.size),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            // Live Scoreboard & Bot Status Strip
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                session.seats.forEach { seat ->
                    val score = session.scores[seat.seatIndex] ?: 0
                    val botState = session.botStates[seat.seatIndex]
                    val isRethinking = botState?.phase == BotPhase.RECONSIDERING
                    val isLocal = seat.seatIndex == localSeatIndex
                    val chipContainer = when {
                        isLocal -> MaterialTheme.colorScheme.surface
                        isRethinking -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                    Surface(
                        color = chipContainer,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            width = if (isLocal) 2.dp else 1.dp,
                            color = if (isLocal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .testTag("ffa_score_chip_${seat.seatIndex}")
                            .clickable { onClickScore(seat.seatIndex) }
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).widthIn(min = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "${seat.displayName} · $score",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (botState != null && !session.isFinished) {
                                val phaseLabel = when (botState.phase) {
                                    BotPhase.SCANNING -> tr(R.string.ffa_bot_scanning)
                                    BotPhase.PLACING -> tr(R.string.ffa_bot_placing, botState.plannedWordLength)
                                    BotPhase.RECONSIDERING -> tr(R.string.ffa_bot_reconsidering)
                                    BotPhase.SWAPPING -> tr(R.string.ffa_bot_swapping)
                                    BotPhase.STUCK -> tr(R.string.ffa_bot_stuck)
                                }
                                Text(
                                    text = phaseLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.sp,
                                    color = if (isRethinking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                                if (botState.totalPhaseDelayMs > 0L && (botState.phase == BotPhase.PLACING || botState.phase == BotPhase.RECONSIDERING)) {
                                    val frac = (1f - botState.remainingDelayMs.toFloat() / botState.totalPhaseDelayMs.toFloat()).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        color = if (isRethinking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Most recent live event line
            session.recentEvents.lastOrNull()?.let { ev ->
                val text = when (ev.kind) {
                    EventKind.WORD_PLAYED -> tr(R.string.ffa_event_word, ev.actorName, ev.summaryWord, ev.scoreDelta)
                    EventKind.BOT_RECONSIDERING -> tr(R.string.ffa_event_reconsidering, ev.actorName)
                    EventKind.TILES_SWAPPED -> tr(R.string.ffa_event_swap, ev.actorName, ev.scoreDelta)
                    EventKind.BOARD_EXPANDED -> tr(R.string.ffa_event_expand, ev.boardExpandedFrom, ev.boardExpandedTo)
                    EventKind.BAG_REFILLED -> tr(R.string.ffa_event_refill, ev.scoreDelta)
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ffa_live_event")
                )
            }
        }
    }
}

@Composable
internal fun FreeForAllFinishedCard(
    session: FreeForAllSession,
    isLiveMultiplayer: Boolean = false,
    canRematchLive: Boolean = false,
    onShowScoreBreakdown: () -> Unit = {},
    onWatchReplay: () -> Unit,
    onExportReplay: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeSetup: () -> Unit
) {
    val sorted = session.seats.sortedByDescending { session.scores[it.seatIndex] ?: 0 }
    val winner = sorted.firstOrNull()
    val topScore = winner?.let { session.scores[it.seatIndex] ?: 0 }
    val leaders = sorted.filter { (session.scores[it.seatIndex] ?: 0) == topScore }
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("ffa_finished_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = tr(R.string.ffa_finished_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            if (winner != null) {
                Text(
                    text = if (leaders.size > 1) {
                        tr(R.string.ffa_finished_tie, leaders.joinToString(", ") { it.displayName }, topScore ?: 0)
                    } else {
                        tr(R.string.ffa_finished_winner, winner.displayName, topScore ?: 0)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sorted.forEach { seat ->
                    // Equal scores share a rank (1, 1, 3).
                    val seatScore = session.scores[seat.seatIndex] ?: 0
                    val rank = sorted.count { (session.scores[it.seatIndex] ?: 0) > seatScore }
                    val pen = session.endgameRackPenalties[seat.seatIndex] ?: 0
                    val penPart = if (pen > 0) " · ${tr(R.string.gb_endgame_rack_penalty, pen)}" else ""
                    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = "#${rank + 1} ${seat.displayName}: ${session.scores[seat.seatIndex] ?: 0}$penPart",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = onShowScoreBreakdown,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("ffa_score_breakdown_btn")
            ) {
                Text(tr(R.string.score_breakdown_open_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onWatchReplay,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("ffa_watch_replay_btn")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.gb_watch_replay_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onExportReplay,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("ffa_export_replay_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.replay_export_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onChangeSetup,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                ) {
                    Text(tr(R.string.gb_new_setup_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!isLiveMultiplayer || canRematchLive) {
                    Button(
                        onClick = onPlayAgain,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("ffa_play_again_btn")
                    ) {
                        Text(
                            if (isLiveMultiplayer) tr(R.string.ffa_online_rematch_btn) else tr(R.string.gb_play_again_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
