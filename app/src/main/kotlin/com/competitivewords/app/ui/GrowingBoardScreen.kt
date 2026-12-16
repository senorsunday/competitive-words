package com.competitivewords.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.data.SavedGrowingBoardSummary
import com.competitivewords.app.firebase.GrowingBoardSessionCodec
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.engine.GrowingBoardEngine.StageRewardType
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.ScoreBreakdownBuilder
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay

private enum class GbHardOpponentMode {
    LOCAL,
    SAME_ROOM,
    ONLINE_HUMANS
}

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
    onOpenReplay: (String) -> Unit = {},
    onOpenFreeForAllGrowing: () -> Unit = {},
    onOpenMultiplayerLobby: (GrowingBoardMode) -> Unit = {},
    onRequestSignIn: () -> Unit = {}
) {
    val context = LocalContext.current
    val appRes = LocalAppResources.current
    val session = uiState.growingBoardSession
    val drafts = uiState.growingBoardDrafts
    val blankExchanges = uiState.growingBoardBlankExchanges
    val preview = uiState.growingBoardPreview
    val busy = uiState.growingBoardBusy
    val savedSlots = uiState.savedGrowingBoardSlots
    val a11y = uiState.accessibilitySettings
    val isDark = resolveDarkTheme(a11y)
    val hardOnlineRoom = uiState.growingHardOnlineRoom
    val hardSameRoom = uiState.growingHardSameRoom
    val isHardLiveMp = hardOnlineRoom != null || hardSameRoom.isActive
    val isNetworkSession = viewModel.isGrowingBoardNetworkSession(uiState)

    // Setup configuration state
    var selectedMode by remember {
        mutableStateOf(if (isHardLiveMp) GrowingBoardMode.COMPETITIVE else GrowingBoardMode.SOLO)
    }
    var hardModeDecay by remember { mutableStateOf(isHardLiveMp) }
    var hardOpponentMode by remember {
        mutableStateOf(
            when {
                hardSameRoom.isActive -> GbHardOpponentMode.SAME_ROOM
                hardOnlineRoom != null -> GbHardOpponentMode.ONLINE_HUMANS
                else -> GbHardOpponentMode.LOCAL
            }
        )
    }
    var hardMpStyle by remember { mutableStateOf(GrowingBoardMode.COMPETITIVE) }
    var hardOnlineMaxPlayers by remember { mutableIntStateOf(4) }
    var hardJoinCodeInput by remember { mutableStateOf("") }
    var playerCount by remember { mutableIntStateOf(2) }
    var aiCount by remember { mutableIntStateOf(1) }
    var aiTier by remember { mutableIntStateOf(uiState.quickPlaySettings.aiTier) }
    var setupShowAllRacks by remember { mutableStateOf(true) }

    LaunchedEffect(hardOnlineRoom?.id, hardSameRoom.isActive) {
        when {
            hardSameRoom.isActive -> {
                if (selectedMode == GrowingBoardMode.SOLO) selectedMode = hardMpStyle
                hardModeDecay = true
                hardOpponentMode = GbHardOpponentMode.SAME_ROOM
            }
            hardOnlineRoom != null -> {
                if (selectedMode == GrowingBoardMode.SOLO) selectedMode = hardMpStyle
                hardModeDecay = true
                hardOpponentMode = GbHardOpponentMode.ONLINE_HUMANS
            }
        }
    }

    DisposableEffect(uiState.authenticatedUid, selectedMode, hardModeDecay, hardOpponentMode) {
        if (uiState.authenticatedUid.isNotBlank() &&
            selectedMode != GrowingBoardMode.SOLO &&
            hardModeDecay &&
            hardOpponentMode == GbHardOpponentMode.ONLINE_HUMANS
        ) {
            viewModel.startObservingGrowingHardOpenRooms()
        }
        onDispose {
            viewModel.stopObservingGrowingHardOpenRooms()
        }
    }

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
    var scoreBreakdownSeat by remember(session?.sessionId) { mutableStateOf<Int?>(null) }
    var showGbImportTurnDialog by remember { mutableStateOf(false) }
    var showGbQrDisplayDialog by remember { mutableStateOf(false) }
    var showGbQrScanDialog by remember { mutableStateOf(false) }
    var showGbNfcDialog by remember { mutableStateOf(false) }
    var rackOrderIds by remember(session?.sessionId, session?.activeSeatIndex, session?.turnNumber) {
        mutableStateOf<List<Int>>(emptyList())
    }
    var rackSortMode by remember { mutableStateOf(RackSortMode.SHUFFLE) }
    var selectedTapTileId by remember(session?.sessionId, session?.turnNumber) { mutableStateOf<Int?>(null) }
    var showGbPlayConfirm by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(false) }
    var showGbSwapConfirm by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(false) }
    val speakGb = rememberLocalizedTtsSpeaker(
        enabled = a11y.announceTurnsAloud || a11y.showAccessibleNavigator,
        speechRate = a11y.speechRate,
        appLanguageCode = a11y.appLanguageCode
    )

    // Pass-and-play privacy handoff cover: hides board + rack & pauses timer until manually unpaused
    // Applies ONLY to local single-device Pass & Play (never multi-device network sessions)
    var lastConfirmedHumanSeat by remember(session?.sessionId) { mutableStateOf<Int?>(null) }
    var awaitingHandoff by remember(session?.sessionId) { mutableStateOf(false) }
    val requiresManualHandoff = session != null &&
        !session.isFinished &&
        !isNetworkSession &&
        session.seats.count { it.kind == PlayerKind.HUMAN } >= 2 &&
        (session.mode == GrowingBoardMode.COMPETITIVE || session.hardModeDecay)

    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.turnNumber, session?.isFinished, requiresManualHandoff) {
        if (session == null || session.isFinished || !requiresManualHandoff) {
            awaitingHandoff = false
            return@LaunchedEffect
        }
        val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
        if (activeSeat?.kind == PlayerKind.HUMAN) {
            if (lastConfirmedHumanSeat == null) {
                if (session.hardModeDecay && session.turnNumber > 0) {
                    // Resuming a timed session mid-game: pause until player taps Ready
                    awaitingHandoff = true
                } else {
                    lastConfirmedHumanSeat = session.activeSeatIndex
                    awaitingHandoff = false
                }
            } else if (lastConfirmedHumanSeat != session.activeSeatIndex) {
                awaitingHandoff = true
            }
        } else {
            awaitingHandoff = false
        }
    }

    // Keep viewed boundary and cursor valid when turn or board dimensions change
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.turnNumber, session?.sharedSlot()?.board?.width, isNetworkSession, uiState.growingBoardLocalSeatIndex) {
        if (session != null) {
            viewedSeatIndex = if (isNetworkSession) {
                viewModel.resolveGrowingBoardViewingSeat(session, uiState)
            } else {
                session.activeSeatIndex
            }
            val b = session.sharedSlot().board
            if (cursor.x !in 0 until b.width || cursor.y !in 0 until b.height) {
                cursor = Coord(b.width / 2, b.height / 2)
            } else if (drafts.isEmpty()) {
                cursor = Coord(b.width / 2, b.height / 2)
            }
        }
    }

    // Automatically step AI turns cleanly (host / local device only in multiplayer)
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.turnNumber, session?.isFinished, busy, isHardLiveMp, uiState.growingBoardLocalSeatIndex) {
        val canDriveAi = !isHardLiveMp && (uiState.growingBoardLocalSeatIndex == null || uiState.growingBoardLocalSeatIndex == 0)
        if (session != null && !session.isFinished && !busy && canDriveAi) {
            val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
            if (activeSeat?.kind == PlayerKind.AI) {
                delay(420L)
                viewModel.stepGrowingBoardAiTurn()
            }
        }
    }

    // A human seat that can't swap stays on turn when its word search ran out of time. Recheck now and then
    // with a longer search so a seat with no real play can't stall the game (the view model only acts on
    // the device that owns the session, and ignores the result if the turn changed meanwhile).
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.turnNumber, session?.isFinished) {
        val current = session ?: return@LaunchedEffect
        if (current.isFinished) return@LaunchedEffect
        if (current.seats.getOrNull(current.activeSeatIndex)?.kind != PlayerKind.HUMAN) return@LaunchedEffect
        if (GrowingBoardEngine.canSeatSwap(current, current.activeSeatIndex)) return@LaunchedEffect
        delay(15_000L)
        while (true) {
            viewModel.recheckGrowingBoardStuckSeat()
            delay(30_000L)
        }
    }

    // Hard Mode Decaying Board 1-second countdown ticker (authoritative device only; paused during local handoff)
    val shouldDriveDecay = session != null && viewModel.shouldLocalDeviceDriveGrowingBoardDecay(session, uiState)
    LaunchedEffect(
        session?.sessionId,
        session?.hardModeDecay,
        session?.activeSeatIndex,
        session?.isFinished,
        busy,
        awaitingHandoff,
        shouldDriveDecay
    ) {
        if (session != null && session.hardModeDecay && !session.isFinished && !busy && !awaitingHandoff && shouldDriveDecay) {
            val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
            if (activeSeat?.kind == PlayerKind.HUMAN) {
                while (true) {
                    delay(1_000L)
                    viewModel.tickGrowingBoardDecay()
                }
            }
        }
    }

    BackHandler(
        enabled = (session != null && !session.isFinished) ||
            hardSameRoom.isActive ||
            hardOnlineRoom != null
    ) {
        if (session != null && !session.isFinished) {
            viewModel.clearGrowingBoardSession()
        } else if (hardSameRoom.isActive) {
            viewModel.leaveGrowingHardSameRoom()
        } else if (hardOnlineRoom != null) {
            viewModel.leaveOnlineGrowingHardRoom()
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
                            } else if (hardSameRoom.isActive) {
                                viewModel.leaveGrowingHardSameRoom()
                            } else if (hardOnlineRoom != null) {
                                viewModel.leaveOnlineGrowingHardRoom()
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
                    if (!(isHardLiveMp && it == GrowingBoardMode.SOLO)) {
                        selectedMode = it
                        if (it == GrowingBoardMode.SOLO) {
                            hardOpponentMode = GbHardOpponentMode.LOCAL
                        } else {
                            hardMpStyle = it
                        }
                        aiCount = if (it == GrowingBoardMode.COOPERATIVE) {
                            0
                        } else {
                            aiCount.coerceIn(0, (playerCount - 1).coerceAtLeast(1))
                        }
                    }
                },
                hardModeDecay = hardModeDecay,
                onToggleHardModeDecay = { enabled ->
                    if (!isHardLiveMp) {
                        hardModeDecay = enabled
                    }
                },
                hardOpponentMode = hardOpponentMode,
                onSelectHardOpponentMode = { hardOpponentMode = it },
                hardMpStyle = hardMpStyle,
                onSelectHardMpStyle = {
                    hardMpStyle = it
                    if (selectedMode != GrowingBoardMode.SOLO) {
                        selectedMode = it
                    }
                },
                hardOnlineMaxPlayers = hardOnlineMaxPlayers,
                onSelectHardOnlineMaxPlayers = { hardOnlineMaxPlayers = it },
                hardJoinCodeInput = hardJoinCodeInput,
                onHardJoinCodeChange = { hardJoinCodeInput = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(6) },
                authenticatedUid = uiState.authenticatedUid,
                hardOnlineRoom = hardOnlineRoom,
                hardOpenRooms = uiState.growingHardOpenRooms,
                hardOnlineStatus = uiState.growingHardOnlineStatus,
                hardOnlineBusy = uiState.growingHardOnlineBusy,
                onRequestSignIn = onRequestSignIn,
                onHostHardOnline = { viewModel.hostOnlineGrowingHardRoom(hardOnlineMaxPlayers, hardMpStyle) },
                onJoinHardByCode = { viewModel.joinOnlineGrowingHardByCode(hardJoinCodeInput) },
                onJoinHardOpenRoom = { viewModel.joinOnlineGrowingHardRoom(it) },
                onStartHardOnlineMatch = { viewModel.startOnlineGrowingHardMatch() },
                onLeaveHardOnlineRoom = { viewModel.leaveOnlineGrowingHardRoom() },
                hardSameRoom = hardSameRoom,
                onSelectHardSameRoomTransport = { viewModel.selectGrowingHardSameRoomTransport(it) },
                onToggleHardWebPin = { viewModel.setGrowingHardWebHostRequirePin(it) },
                onRegenerateHardWebPin = { viewModel.regenerateGrowingHardWebHostPin() },
                onStartHardLanHost = { viewModel.startGrowingHardLanHost(hardOnlineMaxPlayers, hardMpStyle) },
                onStartHardLanDiscover = { viewModel.startGrowingHardLanDiscovery() },
                onConnectHardLanHost = { host, port -> viewModel.connectGrowingHardLanHost(host, port) },
                onStartHardLocalWebHost = { viewModel.startGrowingHardLocalWebHost(hardOnlineMaxPlayers, hardMpStyle) },
                onStartHardNearbyHost = { viewModel.startGrowingHardNearbyHost(hardOnlineMaxPlayers, hardMpStyle) },
                onStartHardNearbyDiscover = { viewModel.startGrowingHardNearbyDiscovery() },
                onJoinHardNearbyEndpoint = { viewModel.joinGrowingHardNearbyEndpoint(it) },
                onStartHardUsbHost = { viewModel.startGrowingHardUsbHost(hardOnlineMaxPlayers, hardMpStyle) },
                onConnectHardUsbHost = { hostIp -> viewModel.connectGrowingHardUsbHost(hostIp) },
                onStartHardSameRoomMatch = { viewModel.startGrowingHardSameRoomMatch() },
                onLeaveHardSameRoom = { viewModel.leaveGrowingHardSameRoom() },
                playerCount = playerCount,
                onSelectPlayerCount = { cnt ->
                    playerCount = cnt
                    aiCount = if (selectedMode == GrowingBoardMode.COOPERATIVE) 0 else aiCount.coerceIn(0, cnt - 1)
                },
                aiCount = aiCount,
                onSelectAiCount = { aiCount = if (selectedMode == GrowingBoardMode.COOPERATIVE) 0 else it },
                aiTier = aiTier,
                onSelectAiTier = { aiTier = it },
                showAllRacks = setupShowAllRacks,
                onToggleShowAllRacks = { setupShowAllRacks = it },
                busy = busy,
                onStart = {
                    val humans = when (selectedMode) {
                        GrowingBoardMode.SOLO -> 1
                        GrowingBoardMode.COOPERATIVE -> playerCount
                        GrowingBoardMode.COMPETITIVE -> (playerCount - aiCount).coerceAtLeast(1)
                    }
                    viewModel.startGrowingBoardSession(
                        mode = selectedMode,
                        playerCount = playerCount,
                        humanCount = humans,
                        aiTier = aiTier,
                        showAllRacks = setupShowAllRacks,
                        hardModeDecay = hardModeDecay
                    )
                },
                onOpenFreeForAllGrowing = onOpenFreeForAllGrowing,
                onOpenMultiplayerLobby = {
                    val lobbyMode = if (selectedMode == GrowingBoardMode.COOPERATIVE) {
                        GrowingBoardMode.COOPERATIVE
                    } else {
                        GrowingBoardMode.COMPETITIVE
                    }
                    onOpenMultiplayerLobby(lobbyMode)
                }
            )
            return@Scaffold
        }

        // Pass-and-Play privacy handoff cover: hides board & rack and pauses timer until manually unpaused
        if (awaitingHandoff && !session.isFinished) {
            val incomingSeat = session.seats.getOrNull(session.activeSeatIndex)
            val incomingName = incomingSeat?.displayName ?: "Player ${session.activeSeatIndex + 1}"
            val incomingTimer = session.decaySecondsForSeat(session.activeSeatIndex)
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
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .testTag("gb_handoff_cover")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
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
                            text = tr(R.string.gb_handoff_title, incomingName),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = tr(R.string.gb_handoff_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                        )
                        if (session.hardModeDecay) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiary,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = tr(R.string.gb_handoff_timer_label, incomingTimer),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onTertiary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                        Button(
                            onClick = {
                                lastConfirmedHumanSeat = session.activeSeatIndex
                                viewedSeatIndex = session.activeSeatIndex
                                awaitingHandoff = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .testTag("gb_handoff_ready_btn")
                        ) {
                            Text(
                                text = tr(R.string.gb_handoff_ready_btn),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
            return@Scaffold
        }

        val displaySlot = session.sharedSlot()
        val localViewingSeat = viewModel.resolveGrowingBoardViewingSeat(session, uiState)
        val isLocalTurn = viewModel.isLocalGrowingBoardPlayersTurn(session, uiState)
        val displayBoundarySeat = if (session.mode == GrowingBoardMode.COMPETITIVE) {
            viewedSeatIndex.coerceIn(0, session.seats.lastIndex)
        } else {
            session.activeSeatIndex
        }
        val isViewingActiveBoundary = displayBoundarySeat == session.activeSeatIndex
        val activeSeat = session.seats.getOrNull(session.activeSeatIndex)
        val isHumanTurn = !session.isFinished && activeSeat?.kind == PlayerKind.HUMAN && isViewingActiveBoundary && isLocalTurn
        val displayBoard = remember(displaySlot.board, session.playerStages, session.seatDecayRingsLost, displayBoundarySeat, session.mode) {
            GrowingBoardEngine.boardMaskedForSeat(session, displayBoundarySeat)
        }

        val draftMap = remember(drafts, isViewingActiveBoundary, isLocalTurn) {
            if (isViewingActiveBoundary && isLocalTurn) drafts.associateBy { it.coord } else emptyMap()
        }
        val usedIds = remember(drafts) { drafts.map { it.tile.id }.toSet() }
        val activeRack = if (isNetworkSession) {
            session.racks[localViewingSeat].orEmpty()
        } else {
            session.activeRack()
        }
        val effectiveBoardAndRack = remember(displayBoard, activeRack, blankExchanges, isViewingActiveBoundary, isLocalTurn) {
            if (isViewingActiveBoundary && isLocalTurn && blankExchanges.isNotEmpty()) {
                MatchEngine.applyBlankExchanges(displayBoard, activeRack, blankExchanges) ?: (displayBoard to activeRack)
            } else {
                displayBoard to activeRack
            }
        }
        val effectiveBoard = effectiveBoardAndRack.first
        val effectiveRack = effectiveBoardAndRack.second
        val stealableBlankCoords: Set<Coord> = remember(effectiveBoard, effectiveRack, usedIds, isHumanTurn, session.ruleset.allowStealBlank) {
            if (isHumanTurn && session.ruleset.allowStealBlank) {
                val availableRack = effectiveRack.filterNot { it.id in usedIds }
                MatchEngine.findStealableBlanks(effectiveBoard, availableRack)
                    .map { it.boardCoord }
                    .toSet()
            } else {
                emptySet()
            }
        }
        val orderedActiveRack = remember(effectiveRack, rackOrderIds, rackSortMode) {
            SharedBoardControls.applyRackOrder(effectiveRack, rackOrderIds, rackSortMode)
        }
        val remainingRack = remember(orderedActiveRack, usedIds) {
            orderedActiveRack.filterNot { it.id in usedIds }
        }
        val canSwap = isHumanTurn && GrowingBoardEngine.canSeatSwap(session, session.activeSeatIndex)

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
        fun GrowingBoardStatusAndHud(modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // 1. Progress, Score & Hard Mode Decay HUD Card
                GrowingBoardHudCard(
                    session = session,
                    displaySeatIndex = displayBoundarySeat,
                    displaySlot = displaySlot,
                    onSelectCompetitiveSeat = { seatIdx -> viewedSeatIndex = seatIdx },
                    onToggleAllRacks = { viewModel.toggleGrowingBoardShowAllRacks() },
                    onOpenScoreBreakdown = { seatIdx -> scoreBreakdownSeat = seatIdx }
                )

                // 1b. Multiplayer transport status & sync controls (Cloud, Wi-Fi, Web, Nearby, USB, WebRTC, SMS, UHF)
                if (isNetworkSession && !session.isFinished) {
                    val mpMode = uiState.growingBoardConnectionMode
                    val activeSeatName = activeSeat?.displayName ?: "Player ${session.activeSeatIndex + 1}"
                    if (mpMode == ConnectionMode.UHF_RADIO) {
                        UhfMatchTransceiverBar(
                            activePlayerName = activeSeatName,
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
                            onExportTurnBytes = { viewModel.exportActiveGrowingBoardUhfBytes() },
                            onImportTurnBytes = { bytes -> viewModel.importGrowingBoardUhfBytes(bytes) },
                            onOpenNfcHandoff = { showGbNfcDialog = true },
                            onOpenQrTurn = { showGbQrDisplayDialog = true }
                        )
                    } else {
                        val mpDetail = when {
                            hardOnlineRoom != null -> "#${hardOnlineRoom.roomCode}"
                            hardSameRoom.isActive && hardSameRoom.transport == FfaSameRoomTransport.LOCAL_WEB_HOST ->
                                hardSameRoom.webHostUrls.firstOrNull()
                            mpMode == ConnectionMode.FIREBASE_CLOUD -> uiState.growingBoardActiveFirebaseRoom?.roomCode?.let { "#$it" }
                            mpMode == ConnectionMode.LOCAL_WEB_HOST -> uiState.webHostUrls.firstOrNull()
                            mpMode == ConnectionMode.INTERNET_WEBRTC -> uiState.roomCode?.takeIf { it.isNotBlank() }?.let { "#$it" }
                            else -> null
                        }
                        Surface(
                            color = if (isLocalTurn) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gb_mp_sync_bar")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = buildString {
                                            append(AppLocalization.connectionModeLabel(appRes, mpMode))
                                            if (!mpDetail.isNullOrBlank()) append(" · ").append(mpDetail)
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isLocalTurn) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (isLocalTurn) {
                                            tr(R.string.item_mp_your_turn, activeSeatName)
                                        } else {
                                            tr(R.string.item_mp_waiting_for_player, activeSeatName)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isLocalTurn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1
                                    )
                                }
                                if (mpMode == ConnectionMode.SMS_MMS_RCS) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        FilledTonalButton(
                                            onClick = {
                                                val exported = viewModel.exportActiveGrowingBoardMessageTurn() ?: return@FilledTonalButton
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, exported.second)
                                                }
                                                context.startActivity(
                                                    Intent.createChooser(shareIntent, appRes.getString(R.string.item_mp_share_turn_btn))
                                                )
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("gb_mp_share_turn_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_share_turn_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { showGbImportTurnDialog = true },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("gb_mp_import_turn_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_import_turn_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { showGbQrDisplayDialog = true },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("gb_mp_qr_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_qr_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { showGbNfcDialog = true },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("gb_mp_nfc_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_nfc_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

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

                // 3b. Tactical Play Bonus Banner (Edge Save / Competitive Underdog / Expansion Time Bonus)
                session.lastPlayBonus?.takeIf { it.hasAnyBonus }?.let { bonus ->
                    val parts = buildList {
                        if (bonus.fullSpanScore > 0) {
                            add(tr(R.string.gb_bonus_full_span, bonus.fullSpanScore))
                        }
                        if (bonus.wordLengthSeconds > 0) {
                            add(tr(R.string.gb_bonus_word_length, bonus.wordLengthSeconds))
                        }
                        if (bonus.edgeSaveScore > 0 || bonus.edgeSaveSeconds > 0) {
                            add(tr(R.string.gb_bonus_edge_save, bonus.edgeSaveScore, bonus.edgeSaveSeconds))
                        }
                        if (bonus.underdogScore > 0) {
                            add(tr(R.string.gb_bonus_underdog, bonus.underdogScore))
                        }
                        if (bonus.frontierBonusScore > 0) {
                            add(tr(R.string.gb_bonus_frontier, bonus.frontierBonusScore))
                        }
                        if (bonus.expansionBonusSeconds > 0) {
                            add(tr(R.string.gb_bonus_expansion_time, bonus.expansionBonusSeconds))
                        }
                    }
                    if (parts.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().testTag("gb_play_bonus_banner")
                        ) {
                            Text(
                                text = parts.joinToString("  •  "),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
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
            val decayActive = session.hardModeDecay && !session.isFinished
            val seatDecaySec = session.decaySecondsForSeat(displayBoundarySeat)
            val seatGraceSec = session.decayGraceSecondsForSeat(displayBoundarySeat)
            val seatPlayableSize = if (session.mode == GrowingBoardMode.COMPETITIVE) {
                session.unlockedSizeForSeat(displayBoundarySeat)
            } else {
                displaySlot.activePlayableSize
            }
            val decayDangerRingCoords = remember(decayActive, displaySlot.board, displaySlot.decayedRingInset, session.playerStages, session.seatDecayRingsLost, displayBoundarySeat, session.mode) {
                if (decayActive) GrowingBoardEngine.outerActiveRingCoordsForSeat(session, displayBoundarySeat) else emptySet()
            }
            val decayedBlockedCoords = remember(displaySlot.board, displaySlot.decayedRingInset, displaySlot.decayedTileCoords) {
                GrowingBoardEngine.decayedBlockedCoords(displaySlot)
            }
            val reduceMotion = LocalAccessibilitySettings.current.reduceMotion
            val decayPulse = if (decayActive && !reduceMotion) {
                val transition = rememberInfiniteTransition(label = "gb_decay_pulse")
                val duration = if (seatDecaySec <= 12) 480 else 1050
                transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = duration),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "gb_decay_pulse_val"
                ).value
            } else if (decayActive) {
                0.35f
            } else {
                0f
            }

            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    InteractiveBoardCanvas(
                        board = effectiveBoard,
                        draftMap = draftMap,
                        selectedCursor = if (isHumanTurn) cursor else null,
                        cursorAxis = axis,
                        cursorStepDir = stepDir,
                        isDark = isDark,
                        highContrast = a11y.highContrast,
                        scale = scale,
                        pan = pan,
                        lastPlayTurn = displaySlot.turnHistory.lastOrNull()?.turnNumber,
                        stealableBlankCoords = stealableBlankCoords,
                        decayActive = decayActive,
                        decaySecondsRemaining = seatDecaySec,
                        decayGraceSecondsRemaining = seatGraceSec,
                        decayResetSeconds = GrowingBoardEngine.decayResetSecondsForSize(seatPlayableSize),
                        decayDangerRingCoords = decayDangerRingCoords,
                        decayedBlockedCoords = decayedBlockedCoords,
                        decayPulse = decayPulse,
                        mysteryBonusSquares = false,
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
                            if (isHumanTurn && coord in stealableBlankCoords) {
                                if (viewModel.stealGrowingBoardBlankAt(coord)) {
                                    return@InteractiveBoardCanvas
                                }
                            }
                            if (effectiveBoard.tileAt(coord) != null) {
                                val synthetic = GrowingBoardEngine.asSyntheticMatchState(session, displayBoundarySeat)
                                    .copy(turnHistory = displaySlot.turnHistory)
                                TileInspector.inspectPlayedTile(synthetic, coord)?.let { inspectedTile = it }
                                return@InteractiveBoardCanvas
                            }
                            if (!isHumanTurn) return@InteractiveBoardCanvas
                            if (effectiveBoard.isBlocked(coord)) return@InteractiveBoardCanvas
                            val tapTile = if (a11y.tapTileFirstMode && !swapMode) {
                                remainingRack.firstOrNull { it.id == selectedTapTileId }
                            } else null
                            if (tapTile != null) {
                                cursor = coord
                                selectedTapTileId = null
                                if (tapTile.isBlank) {
                                    pendingBlank = coord to tapTile
                                } else {
                                    viewModel.placeGrowingBoardDraft(coord, tapTile, null)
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

                if (a11y.visualAudioCues && !session.isFinished && isHumanTurn) {
                    val gbCue: Pair<String, VisualCueKind>? = when {
                        decayActive && seatDecaySec in 1..15 -> tr(R.string.a11y_visual_cue_low_clock, seatDecaySec) to VisualCueKind.LOW_CLOCK
                        preview is MatchEngine.MovePreviewResult.Invalid -> preview.reason to VisualCueKind.ERROR_ALERT
                        preview is MatchEngine.MovePreviewResult.Valid -> tr(
                            R.string.match_preview_valid,
                            preview.formedWords.joinToString(" + ") { it.displayLabel() },
                            preview.totalScore
                        ) to VisualCueKind.VALID_PLAY
                        else -> tr(R.string.a11y_visual_cue_your_turn) to VisualCueKind.TURN_READY
                    }
                    gbCue?.let { (text, kind) ->
                        VisualAudioCueBanner(
                            cueText = text,
                            kind = kind,
                            highContrast = a11y.highContrast,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                if (a11y.showAccessibleNavigator && !session.isFinished && isHumanTurn) {
                    val lastMoveCoords = remember(displaySlot.turnHistory) {
                        val lastPlay = displaySlot.turnHistory.lastOrNull { it.action is TurnAction.PlayWords }?.action as? TurnAction.PlayWords
                        lastPlay?.placements?.map { it.coord }?.toSet().orEmpty()
                    }
                    val lastMoveCenter = lastMoveCoords.firstOrNull()
                    val squareDesc = describeBoardSquare(
                        res = res,
                        board = effectiveBoard,
                        draftMap = draftMap,
                        coord = cursor,
                        isLastMove = cursor in lastMoveCoords
                    )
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
                                speakGb(describeBoardSquare(res, effectiveBoard, draftMap, nextCoord, nextCoord in lastMoveCoords))
                            }
                        },
                        onToggleDirection = {
                            axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                            stepDir = 1
                        },
                        onJumpNextAnchor = {
                            findNextAnchorSquare(effectiveBoard, cursor)?.let { anchor ->
                                cursor = anchor
                                speakGb(describeBoardSquare(res, effectiveBoard, draftMap, anchor, anchor in lastMoveCoords))
                            }
                        },
                        onJumpLastPlay = {
                            lastMoveCenter?.let { target ->
                                cursor = target
                                speakGb(describeBoardSquare(res, effectiveBoard, draftMap, target, isLastMove = true))
                            }
                        },
                        onReadSquare = { speakGb(squareDesc) },
                        onReadRack = { speakGb(describeRack(res, remainingRack)) },
                        onReadBoardSummary = {
                            val synthetic = GrowingBoardEngine.asSyntheticMatchState(session, displayBoundarySeat)
                                .copy(turnHistory = displaySlot.turnHistory)
                            speakGb(describeBoardSummary(res, synthetic, displayBoundarySeat))
                        },
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        @Composable
        fun GrowingBoardRackAndActions(useFlowRack: Boolean, modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Shown on this screen because it has no general status line: Play stays disabled while
                // a pack is missing, and a failed save would otherwise go unnoticed until the app closes.
                val missingPacks = remember(session.ruleset, uiState.installedLexicons) { viewModel.growingBoardMissingPackNames(session) }
                if (!session.isFinished && missingPacks.isNotEmpty()) {
                    Text(
                        tr(R.string.growing_board_missing_lexicon, missingPacks.joinToString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (uiState.growingBoardSaveFailed && !session.isFinished) {
                    Text(
                        tr(R.string.growing_board_save_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (session.mode == GrowingBoardMode.COOPERATIVE && session.showAllRacks && !session.isFinished) {
                    CooperativeTeammateRacksStrip(
                        session = session,
                        tileTheme = a11y.tileTheme
                    )
                }

                if (session.isFinished) {
                    GrowingBoardFinishedCard(
                        session = session,
                        onShowScoreBreakdown = { scoreBreakdownSeat = displayBoundarySeat },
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
                } else if (!isLocalTurn) {
                    val activeName = activeSeat?.displayName ?: "Player ${session.activeSeatIndex + 1}"
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("gb_waiting_remote_turn")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                tr(R.string.gb_waiting_remote_turn_banner, activeName),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    // Show local player's own rack read-only while waiting so they can plan ahead
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                    ) {
                        orderedActiveRack.forEach { tile ->
                            Surface(
                                color = BoardPalette.tileFaceColor(a11y.tileTheme).copy(alpha = 0.78f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.5.dp, BoardPalette.tileBorderColor(a11y.tileTheme)),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(Modifier.fillMaxSize()) {
                                    Text(
                                        text = if (tile.isBlank) "?" else tile.symbol,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = BoardPalette.tileTextColor(a11y.tileTheme),
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                    Text(
                                        text = tile.points.toString(),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = BoardPalette.tileTextColor(a11y.tileTheme),
                                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp)
                                    )
                                }
                            }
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
                    fun RenderRackTile(tile: Tile) {
                        val isSelectedForSwap = swapMode && tile.id in selectedSwapIds
                        val isSelectedForTap = !swapMode && a11y.tapTileFirstMode && selectedTapTileId == tile.id
                        val isHighlighted = isSelectedForSwap || isSelectedForTap
                        Surface(
                            color = if (isHighlighted) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                BoardPalette.tileFaceColor(a11y.tileTheme)
                            },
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
                                                viewModel.placeGrowingBoardDraft(target, tile, null)
                                                advanceCursorFrom(target)
                                            }
                                        }
                                    }
                                }
                        ) {
                            val tileText = if (isHighlighted) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                BoardPalette.tileTextColor(a11y.tileTheme)
                            }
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
                            tilesToShow.forEach { tile -> RenderRackTile(tile) }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(tileGapDp, Alignment.CenterHorizontally)
                        ) {
                            tilesToShow.forEach { tile -> RenderRackTile(tile) }
                        }
                    }

                    if (showGbPlayConfirm) {
                        val validPreview = preview as? MatchEngine.MovePreviewResult.Valid
                        AlertDialog(
                            onDismissRequest = { showGbPlayConfirm = false },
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
                                        showGbPlayConfirm = false
                                        viewModel.submitGrowingBoardPlay()
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.gb_play_btn)) }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showGbPlayConfirm = false },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.action_cancel)) }
                            }
                        )
                    }
                    if (showGbSwapConfirm) {
                        AlertDialog(
                            onDismissRequest = { showGbSwapConfirm = false },
                            title = { Text(tr(R.string.a11y_confirm_swap_title), fontWeight = FontWeight.Bold) },
                            text = { Text(tr(R.string.a11y_confirm_swap_body, selectedSwapIds.size)) },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showGbSwapConfirm = false
                                        viewModel.submitGrowingBoardSwap(selectedSwapIds.toList())
                                        swapMode = false
                                        selectedSwapIds = emptySet()
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.gb_swap_confirm_btn, selectedSwapIds.size)) }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showGbSwapConfirm = false },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.action_cancel)) }
                            }
                        )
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
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize)
                            ) {
                                Text(tr(R.string.action_cancel), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Button(
                                onClick = {
                                    if (a11y.confirmPassAndSwap || a11y.confirmBeforePlay) {
                                        showGbSwapConfirm = true
                                    } else {
                                        viewModel.submitGrowingBoardSwap(selectedSwapIds.toList())
                                        swapMode = false
                                        selectedSwapIds = emptySet()
                                    }
                                },
                                enabled = swapCount in 1..maxSwappable && !busy,
                                modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = actionBtnSize).testTag("gb_confirm_swap_btn")
                            ) {
                                Text(
                                    tr(R.string.gb_swap_confirm_btn, swapCount),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        @Composable
                        fun GbSecondaryActions() {
                            OutlinedButton(
                                onClick = {
                                    val removedCoord = viewModel.undoLastGrowingBoardDraft()
                                    if (removedCoord != null) {
                                        cursor = removedCoord
                                    }
                                },
                                enabled = drafts.isNotEmpty() && !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.size(actionBtnSize).testTag("gb_undo_btn")
                            ) {
                                Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(20.dp))
                            }
                            if (drafts.size >= 2 || blankExchanges.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        val firstCoord = drafts.firstOrNull()?.coord
                                        viewModel.recallGrowingBoardDrafts()
                                        if (firstCoord != null) cursor = firstCoord
                                    },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                    modifier = Modifier.size(actionBtnSize).testTag("gb_clear_all_btn")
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
                                modifier = Modifier.size(actionBtnSize).testTag("gb_swap_btn")
                            ) {
                                Icon(AppIcons.SwapHoriz, contentDescription = tr(R.string.gb_swap_btn), modifier = Modifier.size(20.dp))
                            }
                        }
                        val onGbPlayClick: () -> Unit = {
                            if (a11y.confirmBeforePlay) {
                                showGbPlayConfirm = true
                            } else {
                                viewModel.submitGrowingBoardPlay()
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (a11y.leftHandedControls) {
                                Button(
                                    onClick = onGbPlayClick,
                                    enabled = preview is MatchEngine.MovePreviewResult.Valid && !busy,
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize).testTag("gb_play_btn")
                                ) {
                                    if (busy) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text(tr(R.string.gb_play_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                GbSecondaryActions()
                            } else {
                                GbSecondaryActions()
                                Button(
                                    onClick = onGbPlayClick,
                                    enabled = preview is MatchEngine.MovePreviewResult.Valid && !busy,
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize).testTag("gb_play_btn")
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
        }

        AdaptiveScreenContainer(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
        ) { metrics ->
            if (metrics.useTwoPaneLayout) {
                HingeAwareTwoPaneRow(
                    metrics = metrics,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("gb_two_pane_layout"),
                    firstWeight = 1.35f,
                    secondWeight = 0.85f,
                    secondMinWidth = 300.dp,
                    secondMaxWidth = 440.dp,
                    first = { GrowingBoardCanvasAndControls(modifier = Modifier.fillMaxSize()) },
                    second = {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(end = 4.dp, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            GrowingBoardStatusAndHud(modifier = Modifier.fillMaxWidth())
                            HorizontalDivider()
                            GrowingBoardRackAndActions(useFlowRack = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                )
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

    scoreBreakdownSeat?.let { initialSeat ->
        session?.let { activeSession ->
            PlayerScoreBreakdownDialog(
                seats = activeSession.seats,
                scores = activeSession.scores,
                initialSeatIndex = initialSeat,
                entriesForSeat = { seatIdx -> ScoreBreakdownBuilder.fromGrowingBoardSession(activeSession, seatIdx) },
                onDismiss = { scoreBreakdownSeat = null }
            )
        }
    }

    if (showGbImportTurnDialog) {
        MessageTurnImportDialog(
            onImport = { raw -> viewModel.importGrowingBoardTurnCode(raw, uiState.growingBoardConnectionMode) },
            onDismiss = { showGbImportTurnDialog = false }
        )
    }

    if (showGbQrDisplayDialog && session != null) {
        val qrCode = remember(session.sessionId, session.turnNumber) {
            viewModel.exportActiveGrowingBoardMessageTurn()?.first.orEmpty()
        }
        if (qrCode.isNotEmpty()) {
            QrCodeDisplayDialog(
                title = tr(R.string.qr_turn_dialog_title),
                subtitle = tr(R.string.qr_turn_dialog_subtitle),
                payload = qrCode,
                onScanAnother = {
                    showGbQrDisplayDialog = false
                    showGbQrScanDialog = true
                },
                onDismiss = { showGbQrDisplayDialog = false }
            )
        }
    }

    if (showGbQrScanDialog) {
        QrScannerDialog(
            title = tr(R.string.qr_scan_dialog_title),
            subtitle = tr(R.string.qr_scan_dialog_subtitle),
            onScanned = { scanned ->
                showGbQrScanDialog = false
                viewModel.importGrowingBoardTurnCode(scanned, uiState.growingBoardConnectionMode)
            },
            onDismiss = { showGbQrScanDialog = false }
        )
    }

    if (showGbNfcDialog && session != null) {
        val code = remember(session.sessionId, session.turnNumber) {
            viewModel.exportActiveGrowingBoardMessageTurn()?.first.orEmpty()
        }
        val uri = remember(code) {
            if (code.isNotEmpty()) "${GrowingBoardSessionCodec.DEEP_LINK_PREFIX}$code" else ""
        }
        NfcJoinAndHandoffDialog(
            title = tr(R.string.nfc_turn_handoff_title),
            outboundPayloadText = uri,
            outboundDeepLinkUri = uri,
            onPayloadReceived = { payload ->
                viewModel.importGrowingBoardTurnCode(payload, uiState.growingBoardConnectionMode)
            },
            onDismiss = { showGbNfcDialog = false }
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
    hardOpponentMode: GbHardOpponentMode,
    onSelectHardOpponentMode: (GbHardOpponentMode) -> Unit,
    hardMpStyle: GrowingBoardMode,
    onSelectHardMpStyle: (GrowingBoardMode) -> Unit,
    hardOnlineMaxPlayers: Int,
    onSelectHardOnlineMaxPlayers: (Int) -> Unit,
    hardJoinCodeInput: String,
    onHardJoinCodeChange: (String) -> Unit,
    authenticatedUid: String,
    hardOnlineRoom: MultiplayerRoomDoc?,
    hardOpenRooms: List<MultiplayerRoomDoc>,
    hardOnlineStatus: String?,
    hardOnlineBusy: Boolean,
    onRequestSignIn: () -> Unit,
    onHostHardOnline: () -> Unit,
    onJoinHardByCode: () -> Unit,
    onJoinHardOpenRoom: (String) -> Unit,
    onStartHardOnlineMatch: () -> Unit,
    onLeaveHardOnlineRoom: () -> Unit,
    hardSameRoom: FfaSameRoomState,
    onSelectHardSameRoomTransport: (FfaSameRoomTransport) -> Unit,
    onToggleHardWebPin: (Boolean) -> Unit,
    onRegenerateHardWebPin: () -> Unit,
    onStartHardLanHost: () -> Unit,
    onStartHardLanDiscover: () -> Unit,
    onConnectHardLanHost: (String, Int) -> Unit,
    onStartHardLocalWebHost: () -> Unit,
    onStartHardNearbyHost: () -> Unit,
    onStartHardNearbyDiscover: () -> Unit,
    onJoinHardNearbyEndpoint: (String) -> Unit,
    onStartHardUsbHost: () -> Unit,
    onConnectHardUsbHost: (String) -> Unit,
    onStartHardSameRoomMatch: () -> Unit,
    onLeaveHardSameRoom: () -> Unit,
    playerCount: Int,
    onSelectPlayerCount: (Int) -> Unit,
    aiCount: Int,
    onSelectAiCount: (Int) -> Unit,
    aiTier: Int,
    onSelectAiTier: (Int) -> Unit,
    showAllRacks: Boolean,
    onToggleShowAllRacks: (Boolean) -> Unit,
    busy: Boolean,
    onStart: () -> Unit,
    onOpenFreeForAllGrowing: () -> Unit = {},
    onOpenMultiplayerLobby: () -> Unit = {}
) {
    val lockedInHardRoom = hardOnlineRoom != null || hardSameRoom.isActive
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
            // 4th quick option: Free-for-All (Real-Time, No Turns) Growing Board
            OutlinedCard(
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.65f)),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gb_mode_ffa_launch")
                    .clickable(onClick = onOpenFreeForAllGrowing)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(AppIcons.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr(R.string.ffa_gb_mode_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(tr(R.string.ffa_gb_mode_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(AppIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    enabled = !lockedInHardRoom,
                    onCheckedChange = onToggleHardModeDecay,
                    modifier = Modifier.testTag("gb_hard_mode_switch")
                )
            }
        }

        // Multiplayer options (hidden in Solo mode)
        if (selectedMode != GrowingBoardMode.SOLO || lockedInHardRoom) {
            if (!hardModeDecay) {
                // Non-Hard Growing Board: full Standard Multiplayer Lobby button (Cloud, Wi-Fi, Web, Nearby, USB, WebRTC, SMS, UHF, QR, NFC)
                FilledTonalButton(
                    onClick = onOpenMultiplayerLobby,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("gb_open_multiplayer_lobby_btn")
                ) {
                    Icon(AppIcons.Groups, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(R.string.gb_open_multiplayer_lobby_btn),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                // Hard Mode (Real-Time Decaying Board): Free-for-All-style 3-way real-time multiplayer switcher
                val hardMpTabs = listOf(
                    Triple(GbHardOpponentMode.LOCAL, R.string.gb_hard_mp_local_tab, "gb_hard_tab_local"),
                    Triple(GbHardOpponentMode.SAME_ROOM, R.string.ffa_mode_same_room, "gb_hard_tab_sameroom"),
                    Triple(GbHardOpponentMode.ONLINE_HUMANS, R.string.ffa_mode_online_humans, "gb_hard_tab_online")
                )
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gb_hard_mp_tabs")
                ) {
                    hardMpTabs.forEachIndexed { idx, (tab, labelRes, tag) ->
                        val selected = hardOpponentMode == tab
                        SegmentedButton(
                            selected = selected,
                            onClick = { if (!lockedInHardRoom) onSelectHardOpponentMode(tab) },
                            enabled = !lockedInHardRoom || selected,
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = hardMpTabs.size),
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

                if (hardOpponentMode == GbHardOpponentMode.SAME_ROOM) {
                    FreeForAllSameRoomPanel(
                        sameRoom = hardSameRoom,
                        maxPlayers = hardOnlineMaxPlayers,
                        onSelectMaxPlayers = onSelectHardOnlineMaxPlayers,
                        modeLabelOverride = tr(
                            if (hardMpStyle == GrowingBoardMode.COOPERATIVE) R.string.gb_hard_same_room_mode_coop
                            else R.string.gb_hard_same_room_mode_comp
                        ),
                        showBoardFormatHeading = false,
                        boardFormatSelector = {
                            GbHardStyleSelector(
                                style = hardMpStyle,
                                onSelect = onSelectHardMpStyle
                            )
                        },
                        onSelectTransport = onSelectHardSameRoomTransport,
                        onToggleWebPin = onToggleHardWebPin,
                        onRegenerateWebPin = onRegenerateHardWebPin,
                        onStartLanHost = onStartHardLanHost,
                        onStartLanDiscover = onStartHardLanDiscover,
                        onConnectLanHost = onConnectHardLanHost,
                        onStartLocalWebHost = onStartHardLocalWebHost,
                        onStartNearbyHost = onStartHardNearbyHost,
                        onStartNearbyDiscover = onStartHardNearbyDiscover,
                        onJoinNearbyEndpoint = onJoinHardNearbyEndpoint,
                        onStartUsbHost = onStartHardUsbHost,
                        onConnectUsbHost = onConnectHardUsbHost,
                        onStartMatch = onStartHardSameRoomMatch,
                        onLeaveRoom = onLeaveHardSameRoom
                    )
                    return@Column
                }

                if (hardOpponentMode == GbHardOpponentMode.ONLINE_HUMANS) {
                    GbHardOnlineHumansPanel(
                        authenticatedUid = authenticatedUid,
                        hardMpStyle = hardMpStyle,
                        onSelectHardMpStyle = onSelectHardMpStyle,
                        onlineRoom = hardOnlineRoom,
                        openOnlineRooms = hardOpenRooms,
                        onlineStatus = hardOnlineStatus,
                        onlineBusy = hardOnlineBusy,
                        onlineMaxPlayers = hardOnlineMaxPlayers,
                        onSelectOnlineMaxPlayers = onSelectHardOnlineMaxPlayers,
                        joinCodeInput = hardJoinCodeInput,
                        onJoinCodeChange = onHardJoinCodeChange,
                        onRequestSignIn = onRequestSignIn,
                        onHostOnline = onHostHardOnline,
                        onJoinByCode = onJoinHardByCode,
                        onJoinOpenRoom = onJoinHardOpenRoom,
                        onStartOnlineMatch = onStartHardOnlineMatch,
                        onLeaveOnlineRoom = onLeaveHardOnlineRoom
                    )
                    return@Column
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

                    if (selectedMode == GrowingBoardMode.COMPETITIVE) {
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
                    } else if (selectedMode == GrowingBoardMode.COOPERATIVE) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().testTag("gb_coop_human_only_note")
                        ) {
                            Text(
                                text = tr(R.string.gb_coop_human_only_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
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
private fun GbHardStyleSelector(
    style: GrowingBoardMode,
    onSelect: (GrowingBoardMode) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = tr(R.string.gb_hard_mp_style_heading),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = style != GrowingBoardMode.COOPERATIVE,
                onClick = { onSelect(GrowingBoardMode.COMPETITIVE) },
                label = { Text(tr(R.string.gb_mode_comp_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("gb_hard_style_comp")
            )
            FilterChip(
                selected = style == GrowingBoardMode.COOPERATIVE,
                onClick = { onSelect(GrowingBoardMode.COOPERATIVE) },
                label = { Text(tr(R.string.gb_mode_coop_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("gb_hard_style_coop")
            )
        }
    }
}

@Composable
private fun GbHardOnlineHumansPanel(
    authenticatedUid: String,
    hardMpStyle: GrowingBoardMode,
    onSelectHardMpStyle: (GrowingBoardMode) -> Unit,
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
    onLeaveOnlineRoom: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var copiedCode by remember(onlineRoom?.roomCode) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("gb_hard_online_signin_btn")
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
                modifier = Modifier.fillMaxWidth().testTag("gb_hard_online_waiting_card")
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
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("gb_hard_copy_code_btn")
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
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("gb_hard_leave_room_btn")
                        ) {
                            Text(tr(R.string.ffa_online_leave_btn), maxLines = 1)
                        }
                        if (isHost) {
                            Button(
                                onClick = onStartOnlineMatch,
                                enabled = onlineRoom.members.size >= 2 && !onlineBusy,
                                modifier = Modifier.weight(1.4f).defaultMinSize(minHeight = 48.dp).testTag("gb_hard_start_online_btn")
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
            GbHardStyleSelector(style = hardMpStyle, onSelect = onSelectHardMpStyle)

            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr(R.string.gb_hard_online_host_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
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
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("gb_hard_host_online_btn")
                    ) {
                        if (onlineBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text(tr(R.string.ffa_online_host_btn), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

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
                            modifier = Modifier.weight(1f).testTag("gb_hard_join_code_input")
                        )
                        Button(
                            onClick = onJoinByCode,
                            enabled = joinCodeInput.length == 6 && !onlineBusy,
                            modifier = Modifier.defaultMinSize(minHeight = 52.dp).testTag("gb_hard_join_code_btn")
                        ) {
                            Text(tr(R.string.ffa_online_join_btn), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(R.string.ffa_online_open_rooms_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (openOnlineRooms.isEmpty()) {
                        Text(
                            text = tr(R.string.gb_hard_online_no_open_rooms),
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
}

@Composable
private fun GrowingBoardHudCard(
    session: GrowingBoardSession,
    displaySeatIndex: Int,
    displaySlot: GrowingBoardEngine.BoardSlotState,
    onSelectCompetitiveSeat: (Int) -> Unit,
    onToggleAllRacks: () -> Unit,
    onOpenScoreBreakdown: (Int) -> Unit = {}
) {
    val seatScore = session.effectiveScoreForSeat(displaySeatIndex)
    val currentStage = session.currentStageForSeat(displaySeatIndex)
    val nextStage = session.nextStageForSeat(displaySeatIndex)
    val currentThreshold = session.effectiveThreshold(currentStage, displaySeatIndex)
    val nextThreshold = nextStage?.let { session.effectiveThreshold(it, displaySeatIndex) }
    val nextRefillTiles = nextStage?.let { session.effectiveRefillTiles(it) } ?: 0
    val ringsBehind = GrowingBoardEngine.competitiveRingsBehindLeader(session, displaySeatIndex)
    val seatDecaySec = session.decaySecondsForSeat(displaySeatIndex)
    val seatGraceSec = session.decayGraceSecondsForSeat(displaySeatIndex)
    val progress = if (nextThreshold == null) {
        1f
    } else {
        val span = (nextThreshold - currentThreshold).coerceAtLeast(1)
        ((seatScore - currentThreshold).toFloat() / span.toFloat()).coerceIn(0f, 1f)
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
                        val playable = if (session.mode == GrowingBoardMode.COMPETITIVE) {
                            session.unlockedSizeForSeat(displaySeatIndex)
                        } else {
                            displaySlot.activePlayableSize
                        }
                        Text(
                            text = "${playable}×${playable}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (session.hardModeDecay) {
                        val inGrace = seatGraceSec > 0
                        val urgent = !inGrace && seatDecaySec <= 12
                        Surface(
                            color = when {
                                inGrace -> MaterialTheme.colorScheme.secondary
                                urgent -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.tertiary
                            },
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.testTag("gb_decay_timer_pill")
                        ) {
                            Text(
                                text = if (inGrace) {
                                    "⏸ ${seatGraceSec}s · ${seatDecaySec}s"
                                } else {
                                    "⏱ ${seatDecaySec}s"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = when {
                                    inGrace -> MaterialTheme.colorScheme.onSecondary
                                    urgent -> MaterialTheme.colorScheme.onError
                                    else -> MaterialTheme.colorScheme.onTertiary
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (ringsBehind > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondary,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = tr(R.string.gb_underdog_chip, ringsBehind * GrowingBoardEngine.UNDERDOG_BONUS_PER_RING),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSecondary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .testTag("gb_score_breakdown_trigger")
                            .clickable { onOpenScoreBreakdown(displaySeatIndex) }
                    ) {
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
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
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
                        nextStage == null || nextThreshold == null ->
                            tr(R.string.gb_max_size_reached, displaySlot.board.width, displaySlot.board.height)
                        nextStage.rewardType == StageRewardType.BOARD_SIZE ->
                            tr(R.string.gb_next_size_progress, seatScore, nextThreshold, nextStage.boardSize, nextStage.boardSize)
                        else ->
                            tr(R.string.gb_next_tiles_progress, seatScore, nextThreshold, nextRefillTiles)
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

            // Competitive: shared board with per-player expanding boundary & independent timer chips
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
                        val timerPart = if (session.hardModeDecay) " · ⏱${session.decaySecondsForSeat(seat.seatIndex)}s" else ""
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectCompetitiveSeat(seat.seatIndex) },
                            label = {
                                Text(
                                    text = "${if (isTurn) "▶ " else ""}${seat.displayName} · $sc (${sz}×${sz})$timerPart",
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
    onShowScoreBreakdown: () -> Unit = {},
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
                        val pen = session.endgameRackPenalties[seat.seatIndex] ?: 0
                        val penPart = if (session.mode == GrowingBoardMode.COMPETITIVE && pen > 0) {
                            " · ${tr(R.string.gb_endgame_rack_penalty, pen)}"
                        } else {
                            ""
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "#${rank + 1} ${seat.displayName}: ${session.scores[seat.seatIndex] ?: 0} (${session.unlockedSizeForSeat(seat.seatIndex)}×${session.unlockedSizeForSeat(seat.seatIndex)})$penPart",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = onShowScoreBreakdown,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("gb_score_breakdown_btn")
            ) {
                Text(tr(R.string.score_breakdown_open_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
