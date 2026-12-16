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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
import com.competitivewords.core.engine.ItemModeEngine.ItemTarget
import com.competitivewords.core.engine.ItemTargetKind
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.ScoreBreakdownBuilder
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import com.competitivewords.app.firebase.ItemModeSessionCodec

/**
 * **Item Mode** game screen with 14 unlockable, single-use tactical items:
 * Rotate 90°, Tile Stacker (place on top of another tile), Spyglass (peek opponent rack),
 * Overflow Rack (+3 tiles), Bag X-Ray (reveal tile bag), Letter Embargo + Amnesty (ban/unban
 * letters with FREE swaps), Extra Turn, Rack Scramble (replace any rack keeping tile count),
 * Expand/Shrink Board, Hyper Blitz (30s unlimited turns for everyone), 2× Golden Word,
 * and Wildcard Forge.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ItemModeScreen(
    viewModel: AppViewModel,
    uiState: AppUiState,
    onBack: () -> Unit,
    onOpenReplay: (String) -> Unit = {},
    onOpenMultiplayerLobby: (boardSize: Int) -> Unit = {}
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val session = uiState.itemModeSession
    val drafts = uiState.itemModeDrafts
    val blankExchanges = uiState.itemModeBlankExchanges
    val preview = uiState.itemModePreview
    val busy = uiState.itemModeBusy
    val progress = uiState.itemModeProgress
    val newlyUnlocked = uiState.itemModeNewlyUnlocked
    val pendingItemSplash = uiState.itemModePendingItemSplash
    val a11y = uiState.accessibilitySettings
    val isDark = resolveDarkTheme(a11y)

    // Setup state
    var boardSize by remember { mutableIntStateOf(11) }
    var botCount by remember { mutableIntStateOf(1) }
    var aiTier by remember { mutableIntStateOf(uiState.quickPlaySettings.aiTier) }
    var showVaultDialog by remember { mutableStateOf(false) }

    // Active board interaction state
    var cursor by remember(session?.sessionId) { mutableStateOf(Coord(5, 5)) }
    var axis by remember { mutableStateOf(Axis.HORIZONTAL) }
    var stepDir by remember { mutableIntStateOf(1) }
    var scale by remember(session?.sessionId) { mutableFloatStateOf(1f) }
    var pan by remember(session?.sessionId) { mutableStateOf(Offset.Zero) }
    var pendingBlank by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }
    var swapMode by remember(session?.sessionId) { mutableStateOf(false) }
    var selectedSwapIds by remember(session?.sessionId) { mutableStateOf(setOf<Int>()) }
    var showItemMenu by remember(session?.sessionId) { mutableStateOf(false) }
    var pendingItemForTarget by remember { mutableStateOf<Pair<ItemInstance, ItemType>?>(null) }
    var pendingBoardTarget by remember(session?.sessionId) { mutableStateOf<Pair<ItemInstance, ItemType>?>(null) }
    var showBagDialog by remember { mutableStateOf(false) }
    var showFinishDialog by remember { mutableStateOf(false) }
    var inspectedTile by remember { mutableStateOf<PlayedTileInspection?>(null) }
    var scoreBreakdownSeat by remember(session?.sessionId) { mutableStateOf<Int?>(null) }
    var exportEntry by remember { mutableStateOf<MatchHistoryEntry?>(null) }
    var rackOrderIds by remember(session?.sessionId) { mutableStateOf<List<Int>>(emptyList()) }
    var rackSortMode by remember { mutableStateOf(RackSortMode.SHUFFLE) }
    var selectedTapTileId by remember(session?.sessionId, session?.turnNumber) { mutableStateOf<Int?>(null) }
    var showItemPlayConfirm by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(false) }
    var showItemPassConfirm by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(false) }
    var showItemSwapConfirm by remember(session?.sessionId, session?.turnNumber) { mutableStateOf(false) }
    val speakTurn = rememberLocalizedTtsSpeaker(
        enabled = a11y.announceTurnsAloud || a11y.showAccessibleNavigator,
        speechRate = a11y.speechRate,
        appLanguageCode = a11y.appLanguageCode
    )
    var pendingTurnRecap by remember(session?.sessionId) { mutableStateOf<TurnRecapInfo?>(null) }
    var lastClarityTurnCount by remember(session?.sessionId) { mutableIntStateOf(session?.turnHistory?.size ?: 0) }
    var lastSpokenSplashSeq by remember(session?.sessionId) { mutableIntStateOf(0) }
    var showItemImportTurnDialog by remember { mutableStateOf(false) }
    var showItemQrDisplayDialog by remember { mutableStateOf(false) }
    var showItemQrScanDialog by remember { mutableStateOf(false) }
    var showItemNfcDialog by remember { mutableStateOf(false) }

    // Speak item activations aloud when Spoken Turn Announcements is enabled
    LaunchedEffect(pendingItemSplash?.sequenceNumber, a11y.announceTurnsAloud) {
        val splash = pendingItemSplash
        if (splash != null && splash.sequenceNumber > lastSpokenSplashSeq && a11y.announceTurnsAloud) {
            lastSpokenSplashSeq = splash.sequenceNumber
            speakTurn(splash.message)
        }
    }

    // Announce & optionally pause for opponent turn recap between turns
    LaunchedEffect(session?.sessionId, session?.turnHistory?.size, a11y.announceTurnsAloud, a11y.pauseForTurnRecap) {
        val cur = session ?: return@LaunchedEffect
        if (cur.turnHistory.size > lastClarityTurnCount) {
            lastClarityTurnCount = cur.turnHistory.size
            val latest = cur.turnHistory.lastOrNull()
            if (latest != null) {
                val recap = buildTurnRecapInfo(latest, cur.seats, res)
                if (a11y.announceTurnsAloud && pendingItemSplash == null) {
                    speakTurn("${recap.headline}. ${recap.detail}")
                }
                val viewerSeat = viewModel.resolveItemModeViewingSeat(cur, uiState)
                if (a11y.pauseForTurnRecap &&
                    pendingItemSplash == null &&
                    uiState.itemModeHandoffSeatName == null &&
                    !cur.isFinished &&
                    !cur.isFrenzyActive &&
                    latest.seatIndex != viewerSeat
                ) {
                    pendingTurnRecap = recap
                }
            }
        }
    }

    // Keep cursor inside board when board starts, rotates, expands, or shrinks
    LaunchedEffect(session?.sessionId, session?.board?.width, session?.board?.height) {
        if (session != null) {
            val b = session.board
            if (cursor.x !in 0 until b.width || cursor.y !in 0 until b.height) {
                cursor = Coord(b.width / 2, b.height / 2)
            } else if (session.turnHistory.isEmpty() && drafts.isEmpty()) {
                cursor = Coord(b.width / 2, b.height / 2)
            }
        }
    }

    // Real-time 250ms ticker whenever Hyper Blitz (BLITZ_FRENZY) is active (pauses while Item Splash is shown!)
    LaunchedEffect(session?.sessionId, session?.isFrenzyActive, session?.isFinished, busy, pendingItemSplash) {
        if (session != null && session.isFrenzyActive && !session.isFinished && !busy && pendingItemSplash == null) {
            while (true) {
                delay(250L)
                viewModel.tickItemModeFrenzy(250L)
            }
        }
    }

    BackHandler(enabled = pendingBoardTarget != null || (session != null && !session.isFinished)) {
        if (pendingBoardTarget != null) {
            pendingBoardTarget = null
        } else {
            viewModel.exitItemModeSession()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.item_mode_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (session != null && !session.isFinished) {
                                viewModel.exitItemModeSession()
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
                    TextButton(
                        onClick = { showVaultDialog = true },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("item_mode_vault_top_btn")
                    ) {
                        Text(
                            tr(R.string.item_vault_chip, progress.unlockedItems().size, ItemType.entries.size),
                            maxLines = 1
                        )
                    }
                    if (session != null && !session.isFinished) {
                        TextButton(
                            onClick = { showFinishDialog = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("item_mode_end_btn")
                        ) {
                            Text(tr(R.string.ffa_end_match_btn), maxLines = 1)
                        }
                    } else if (session != null) {
                        IconButton(
                            onClick = { viewModel.exitItemModeSession() },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = tr(R.string.gb_new_setup_btn))
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (session == null) {
            ItemModeSetupContent(
                modifier = Modifier.fillMaxSize().padding(pad),
                boardSize = boardSize,
                onSelectBoardSize = { boardSize = it },
                botCount = botCount,
                onSelectBotCount = { botCount = it },
                aiTier = aiTier,
                onSelectAiTier = { aiTier = it },
                progress = progress,
                busy = busy,
                onOpenVault = { showVaultDialog = true },
                onOpenMultiplayerLobby = { onOpenMultiplayerLobby(boardSize) },
                onStart = {
                    viewModel.startItemModeSession(
                        botCount = botCount,
                        aiTier = aiTier,
                        boardSize = boardSize
                    )
                }
            )
            return@Scaffold
        }

        val humanSeat = viewModel.resolveItemModeViewingSeat(session, uiState)
        val isHumanTurn = viewModel.isLocalItemModePlayersTurn(session, uiState)
        val stackArmed = session.overwriteArmedSeat == humanSeat
        val alreadyStackedDraft = drafts.any { session.board.tileAt(it.coord) != null }
        val baseRack = session.racks[humanSeat].orEmpty()
        val (effectiveBoard, effectiveRack) = remember(session.board, baseRack, blankExchanges) {
            if (blankExchanges.isEmpty()) {
                session.board to baseRack
            } else {
                MatchEngine.applyBlankExchanges(session.board, baseRack, blankExchanges)
                    ?: (session.board to baseRack)
            }
        }
        val orderedRack = remember(effectiveRack, rackOrderIds) {
            val byId = effectiveRack.associateBy { it.id }
            val kept = rackOrderIds.mapNotNull { byId[it] }
            val extras = effectiveRack.filter { t -> kept.none { it.id == t.id } }
            kept + extras
        }
        val draftIds = remember(drafts) { drafts.map { it.tile.id }.toSet() }
        val draftMap = remember(drafts) { drafts.associateBy { it.coord } }
        val remainingRack = remember(orderedRack, draftIds) {
            orderedRack.filterNot { it.id in draftIds }
        }
        val stealableBlankCoords = remember(effectiveBoard, remainingRack, session.ruleset.allowStealBlank, isHumanTurn, session.cagedCoords) {
            if (!isHumanTurn || !session.ruleset.allowStealBlank) {
                emptySet()
            } else {
                val rackSyms = remainingRack.filterNot { it.isBlank }.map { it.symbol.uppercase() }.toSet()
                effectiveBoard.placedTiles.values
                    .filter { pt ->
                        pt.coord !in session.cagedCoords &&
                            pt.tile.isBlank &&
                            !pt.tile.assignedBlankSymbol.isNullOrEmpty() &&
                            pt.tile.assignedBlankSymbol!!.uppercase() in rackSyms
                    }
                    .map { it.coord }
                    .toSet()
            }
        }
        val canSwap = isHumanTurn && session.tileBag.isNotEmpty()
        val heldItems = session.heldItems(humanSeat)

        fun isCoordPlaceable(c: Coord): Boolean {
            if (c.x !in 0 until effectiveBoard.width || c.y !in 0 until effectiveBoard.height) return false
            if (effectiveBoard.isBlocked(c) || draftMap.containsKey(c)) return false
            val occupied = effectiveBoard.tileAt(c) != null
            if (!occupied) return true
            return stackArmed && !alreadyStackedDraft && c !in session.stackedCoords && c !in session.cagedCoords
        }

        fun findNextPlaceableCoord(start: Coord): Coord? {
            if (isCoordPlaceable(start)) return start
            return SharedBoardControls.findNextPlaceableCoord(
                board = effectiveBoard,
                draftCoords = draftMap.keys,
                from = start,
                axis = axis,
                stepDir = stepDir
            )
        }

        fun advanceCursorFrom(from: Coord) {
            SharedBoardControls.advanceCursorPast(
                board = effectiveBoard,
                draftCoords = draftMap.keys,
                start = from,
                axis = axis,
                stepDir = stepDir
            )?.let { cursor = it }
        }

        @Composable
        fun ItemHudSection(modifier: Modifier = Modifier) {
            val lastTurnRecap = remember(session.turnHistory, session.seats, recapLanguageKey(res)) {
                session.turnHistory.lastOrNull()?.let { buildTurnRecapInfo(it, session.seats, res) }
            }
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ItemModeHudCard(
                    session = session,
                    humanSeat = humanSeat,
                    onClickScore = { seatIdx -> scoreBreakdownSeat = seatIdx },
                    onClickBag = {
                        if (session.isBagRevealed()) showBagDialog = true
                    }
                )

                // Multiplayer transport status & sync controls (when playing via Cloud, Wi-Fi, Web, SMS, UHF, etc.)
                val mpMode = uiState.itemModeConnectionMode
                if (mpMode != ConnectionMode.PASS_AND_PLAY && !session.isFinished) {
                    val activeSeatName = session.activeSeat().displayName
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
                            onExportTurnBytes = { viewModel.exportActiveItemModeUhfBytes() },
                            onImportTurnBytes = { bytes -> viewModel.importItemModeUhfBytes(bytes) },
                            onOpenNfcHandoff = { showItemNfcDialog = true },
                            onOpenQrTurn = { showItemQrDisplayDialog = true }
                        )
                    } else {
                        val mpDetail = when (mpMode) {
                            ConnectionMode.FIREBASE_CLOUD -> uiState.itemModeActiveFirebaseRoom?.roomCode?.let { "#$it" }
                            ConnectionMode.LOCAL_WEB_HOST -> uiState.webHostUrls.firstOrNull()
                            ConnectionMode.INTERNET_WEBRTC -> uiState.roomCode?.takeIf { it.isNotBlank() }?.let { "#$it" }
                            else -> null
                        }
                        Surface(
                            color = if (isHumanTurn) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("item_mp_sync_bar")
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
                                            append(AppLocalization.connectionModeLabel(res, mpMode))
                                            if (!mpDetail.isNullOrBlank()) append(" · ").append(mpDetail)
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isHumanTurn) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (isHumanTurn) {
                                            tr(R.string.item_mp_your_turn, activeSeatName)
                                        } else {
                                            tr(R.string.item_mp_waiting_for_player, activeSeatName)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isHumanTurn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSecondaryContainer,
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
                                                val exported = viewModel.exportActiveItemModeMessageTurn() ?: return@FilledTonalButton
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, exported.second)
                                                }
                                                context.startActivity(
                                                    Intent.createChooser(shareIntent, res.getString(R.string.item_mp_share_turn_btn))
                                                )
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("item_mp_share_turn_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_share_turn_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { showItemImportTurnDialog = true },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("item_mp_import_turn_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_import_turn_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { showItemQrDisplayDialog = true },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("item_mp_qr_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_qr_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { showItemNfcDialog = true },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 40.dp)
                                                .testTag("item_mp_nfc_btn")
                                        ) {
                                            Text(tr(R.string.item_mp_nfc_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (a11y.showTurnSummaryBanner && lastTurnRecap != null) {
                    LastTurnClarityBanner(recap = lastTurnRecap)
                }

                // Newly unlocked item celebration banner
                if (newlyUnlocked.isNotEmpty()) {
                    val names = newlyUnlocked.map { "${it.badgeGlyph} ${itemTypeDisplayName(it)}" }.joinToString(", ")
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("item_unlocked_banner")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = tr(R.string.item_newly_unlocked_banner, names),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { viewModel.dismissItemModeNewlyUnlocked() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = tr(R.string.action_close),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // Opponent Spyglass strip when PEEK_RACK is active for human
                val peek = session.peekEffectsBySeat[humanSeat]
                if (peek != null && !session.isFinished) {
                    val targetSeat = session.seats.firstOrNull { it.seatIndex == peek.targetSeatIndex }
                    val oppTiles = session.racks[peek.targetSeatIndex].orEmpty()
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("item_peek_strip")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = tr(
                                    R.string.item_peek_label,
                                    targetSeat?.displayName ?: "Bot",
                                    peek.turnsRemaining
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            oppTiles.forEach { t ->
                                Surface(
                                    color = BoardPalette.tileFaceColor(a11y.tileTheme),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, BoardPalette.tileBorderColor(a11y.tileTheme))
                                ) {
                                    Text(
                                        text = if (t.isBlank) "?" else t.symbol,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = BoardPalette.tileTextColor(a11y.tileTheme),
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        @Composable
        fun ItemBoardSection(modifier: Modifier = Modifier) {
            val activeBoardTarget = pendingBoardTarget
            val highlightedTargetCoords = remember(activeBoardTarget, session.board, session.cagedCoords, session.itemDropCoords) {
                when (activeBoardTarget?.second?.targetKind) {
                    ItemTargetKind.HOTSPOT_COORD -> ItemModeEngine.validHotspotCoords(session)
                    ItemTargetKind.CAGED_COORD -> session.cagedCoords
                    else -> emptySet()
                }
            }
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (activeBoardTarget != null) {
                    val targetType = activeBoardTarget.second
                    val bannerText = when (targetType.targetKind) {
                        ItemTargetKind.CAGED_COORD -> tr(R.string.item_board_target_cage_breaker_banner)
                        else -> tr(R.string.item_board_target_hotspot_banner, itemTypeDisplayName(targetType))
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("item_board_target_banner")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${targetType.badgeGlyph} $bannerText",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            TextButton(
                                onClick = { pendingBoardTarget = null },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(tr(R.string.action_cancel), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    InteractiveBoardCanvas(
                        board = effectiveBoard,
                        draftMap = draftMap,
                        selectedCursor = if (isHumanTurn && activeBoardTarget == null) cursor else null,
                        cursorAxis = axis,
                        cursorStepDir = stepDir,
                        isDark = isDark,
                        highContrast = a11y.highContrast,
                        scale = scale,
                        pan = pan,
                        lastPlayTurn = session.turnHistory.lastOrNull()?.turnNumber,
                        stealableBlankCoords = stealableBlankCoords,
                        itemDropCoords = session.itemDropCoords,
                        cagedCoords = session.cagedCoords,
                        itemTargetHighlightCoords = highlightedTargetCoords,
                        emphasizeLastMove = a11y.emphasizeLastMoveTiles,
                        mysteryBonusSquares = false,
                        onTransform = { z, d ->
                            val next = SharedBoardControls.applyPinchTransform(scale, pan, z, d)
                            scale = next.scale
                            pan = next.pan
                        },
                        onTapSquare = { coord ->
                            if (activeBoardTarget != null) {
                                if (coord in highlightedTargetCoords) {
                                    viewModel.useItemModeItem(activeBoardTarget.first.instanceId, ItemTarget.BoardCoord(coord))
                                    pendingBoardTarget = null
                                }
                                return@InteractiveBoardCanvas
                            }
                            if (isHumanTurn && draftMap.containsKey(coord)) {
                                viewModel.removeItemModeDraftTile(coord)
                                cursor = coord
                                return@InteractiveBoardCanvas
                            }
                            if (isHumanTurn && coord in stealableBlankCoords && !stackArmed) {
                                if (viewModel.stealItemModeBlankAt(coord)) {
                                    return@InteractiveBoardCanvas
                                }
                            }
                            val occupied = effectiveBoard.tileAt(coord) != null
                            if (occupied) {
                                // Tile Stacker (OVERWRITE_TILE): allow selecting an unstacked, uncaged occupied square!
                                if (isHumanTurn && stackArmed && !alreadyStackedDraft &&
                                    coord !in session.stackedCoords && coord !in session.cagedCoords
                                ) {
                                    cursor = coord
                                    // With a tile already selected, a legal stack target places it,
                                    // the same way a tap on an empty square does.
                                    val stackTile = if (a11y.tapTileFirstMode && !swapMode) {
                                        remainingRack.firstOrNull { it.id == selectedTapTileId }
                                    } else null
                                    if (stackTile != null) {
                                        selectedTapTileId = null
                                        if (stackTile.isBlank) {
                                            pendingBlank = coord to stackTile
                                        } else {
                                            viewModel.placeItemModeDraftTile(coord, stackTile.id, null)
                                            advanceCursorFrom(coord)
                                        }
                                    }
                                    return@InteractiveBoardCanvas
                                }
                                val synthetic = ItemModeEngine.asSyntheticMatchState(session, humanSeat)
                                TileInspector.inspectPlayedTile(synthetic, coord)?.let { inspectedTile = it }
                                return@InteractiveBoardCanvas
                            }
                            if (!isHumanTurn || effectiveBoard.isBlocked(coord)) return@InteractiveBoardCanvas
                            val tapTile = if (a11y.tapTileFirstMode && !swapMode) {
                                remainingRack.firstOrNull { it.id == selectedTapTileId }
                            } else null
                            if (tapTile != null) {
                                cursor = coord
                                selectedTapTileId = null
                                if (tapTile.isBlank) {
                                    pendingBlank = coord to tapTile
                                } else {
                                    viewModel.placeItemModeDraftTile(coord, tapTile.id, null)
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
                            rackOrderIds = SharedBoardControls.sortRackTiles(orderedRack, RackSortMode.SHUFFLE).map { it.id }
                            rackSortMode = RackSortMode.SHUFFLE
                        }
                    } else null,
                    rackSortLabel = if (isHumanTurn) AppLocalization.rackSortLabel(res, rackSortMode) else null,
                    onCycleRackSort = if (isHumanTurn) {
                        {
                            val next = rackSortMode.next()
                            rackSortMode = next
                            rackOrderIds = SharedBoardControls.sortRackTiles(orderedRack, next).map { it.id }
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
                    val itemCue: Pair<String, VisualCueKind>? = when (preview) {
                        is MatchEngine.MovePreviewResult.Invalid -> preview.reason to VisualCueKind.ERROR_ALERT
                        is MatchEngine.MovePreviewResult.Valid -> tr(
                            R.string.match_preview_valid,
                            preview.formedWords.joinToString(" + ") { it.displayLabel() },
                            preview.totalScore
                        ) to VisualCueKind.VALID_PLAY
                        else -> tr(R.string.a11y_visual_cue_your_turn) to VisualCueKind.TURN_READY
                    }
                    itemCue?.let { (text, kind) ->
                        VisualAudioCueBanner(
                            cueText = text,
                            kind = kind,
                            highContrast = a11y.highContrast,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                if (a11y.showAccessibleNavigator && !session.isFinished && isHumanTurn) {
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
                                speakTurn(describeBoardSquare(res, effectiveBoard, draftMap, nextCoord, nextCoord in lastMoveCoords))
                            }
                        },
                        onToggleDirection = {
                            axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                            stepDir = 1
                        },
                        onJumpNextAnchor = {
                            findNextAnchorSquare(effectiveBoard, cursor)?.let { anchor ->
                                cursor = anchor
                                speakTurn(describeBoardSquare(res, effectiveBoard, draftMap, anchor, anchor in lastMoveCoords))
                            }
                        },
                        onJumpLastPlay = {
                            lastMoveCenter?.let { target ->
                                cursor = target
                                speakTurn(describeBoardSquare(res, effectiveBoard, draftMap, target, isLastMove = true))
                            }
                        },
                        onReadSquare = { speakTurn(squareDesc) },
                        onReadRack = { speakTurn(describeRack(res, remainingRack)) },
                        onReadBoardSummary = {
                            val synthetic = ItemModeEngine.asSyntheticMatchState(session, humanSeat)
                            speakTurn(describeBoardSummary(res, synthetic, humanSeat))
                        },
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        @Composable
        fun ItemBeltAndRackSection(useFlowRack: Boolean, modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (session.isFinished) {
                    ItemModeFinishedCard(
                        session = session,
                        onShowScoreBreakdown = { scoreBreakdownSeat = humanSeat },
                        onWatchReplay = { onOpenReplay(session.sessionId) },
                        onExportReplay = { exportEntry = viewModel.buildItemModeReplayEntry() },
                        onPlayAgain = {
                            if (session.isMultiHuman()) {
                                viewModel.startLobbyItemModeMatch()
                            } else {
                                viewModel.startItemModeSession(
                                    botCount = session.seats.count { it.kind == PlayerKind.AI }.coerceAtLeast(1),
                                    aiTier = session.seats.firstOrNull { it.kind == PlayerKind.AI }?.aiTier
                                        ?: uiState.quickPlaySettings.aiTier,
                                    boardSize = boardSize
                                )
                            }
                        },
                        onChangeSetup = { viewModel.exitItemModeSession() }
                    )
                    return@Column
                }

                // Item Menu Launcher (opens full menu showing each item's count & effect before activating)
                ItemMenuLauncherBar(
                    items = heldItems,
                    session = session,
                    onOpenMenu = { showItemMenu = true }
                )

                // Free Exchange Banned Tiles button (does NOT consume turn!)
                if (session.hasBannedTilesOnRack(humanSeat) && session.tileBag.isNotEmpty() && !swapMode) {
                    FilledTonalButton(
                        onClick = { viewModel.freeExchangeBannedTilesItemMode() },
                        enabled = !busy,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("item_free_swap_banned_btn")
                    ) {
                        Text(
                            tr(R.string.item_free_swap_banned_btn),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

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

                // Rack tiles (supports overflow racks > 7 tiles smoothly!)
                val tilesToShow = if (swapMode) orderedRack else remainingRack
                val tileSizeDp = if (a11y.largeTouchTargets) 56.dp else 48.dp
                val tileGapDp = if (a11y.largeTouchTargets) 10.dp else 6.dp
                val actionBtnSize = if (a11y.largeTouchTargets) 56.dp else 48.dp
                if (a11y.tapTileFirstMode && !a11y.distractionFreeHud && !swapMode && isHumanTurn) {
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
                    val isBanned = !tile.isBlank && tile.symbol.uppercase() in session.bannedLetters
                    Surface(
                        color = when {
                            isHighlighted -> MaterialTheme.colorScheme.primaryContainer
                            isBanned -> MaterialTheme.colorScheme.errorContainer
                            else -> BoardPalette.tileFaceColor(a11y.tileTheme)
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            width = if (isHighlighted || isBanned) 2.5.dp else 1.5.dp,
                            color = when {
                                isHighlighted -> MaterialTheme.colorScheme.primary
                                isBanned -> MaterialTheme.colorScheme.error
                                else -> BoardPalette.tileBorderColor(a11y.tileTheme)
                            }
                        ),
                        modifier = Modifier
                            .size(tileSizeDp)
                            .clickable(enabled = isHumanTurn && !busy) {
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
                                            viewModel.placeItemModeDraftTile(target, tile.id, null)
                                            advanceCursorFrom(target)
                                        }
                                    }
                                }
                            }
                    ) {
                        val tileText = when {
                            isHighlighted -> MaterialTheme.colorScheme.onPrimaryContainer
                            isBanned -> MaterialTheme.colorScheme.onErrorContainer
                            else -> BoardPalette.tileTextColor(a11y.tileTheme)
                        }
                        Box(Modifier.fillMaxSize()) {
                            Text(
                                text = if (tile.isBlank) "?" else tile.symbol,
                                fontSize = if (a11y.largeTouchTargets) 21.sp else 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = tileText,
                                modifier = Modifier.align(Alignment.Center)
                            )
                            Text(
                                text = if (isBanned) "⊘" else tile.points.toString(),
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
                        horizontalArrangement = Arrangement.spacedBy(tileGapDp)
                    ) {
                        tilesToShow.forEach { RenderTile(it) }
                    }
                }

                if (showItemPlayConfirm) {
                    val validPreview = preview as? MatchEngine.MovePreviewResult.Valid
                    AlertDialog(
                        onDismissRequest = { showItemPlayConfirm = false },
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
                                    showItemPlayConfirm = false
                                    viewModel.submitItemModePlay()
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.gb_play_btn)) }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { showItemPlayConfirm = false },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.action_cancel)) }
                        }
                    )
                }
                if (showItemPassConfirm) {
                    AlertDialog(
                        onDismissRequest = { showItemPassConfirm = false },
                        title = { Text(tr(R.string.match_pass_title), fontWeight = FontWeight.Bold) },
                        text = { Text(tr(R.string.match_pass_body)) },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showItemPassConfirm = false
                                    viewModel.passItemModeTurn()
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.match_btn_pass)) }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { showItemPassConfirm = false },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.action_cancel)) }
                        }
                    )
                }
                if (showItemSwapConfirm) {
                    AlertDialog(
                        onDismissRequest = { showItemSwapConfirm = false },
                        title = { Text(tr(R.string.a11y_confirm_swap_title), fontWeight = FontWeight.Bold) },
                        text = { Text(tr(R.string.a11y_confirm_swap_body, selectedSwapIds.size)) },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showItemSwapConfirm = false
                                    viewModel.submitItemModeSwap(selectedSwapIds.toList())
                                    swapMode = false
                                    selectedSwapIds = emptySet()
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.gb_swap_confirm_btn, selectedSwapIds.size)) }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { showItemSwapConfirm = false },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.action_cancel)) }
                        }
                    )
                }

                // Action buttons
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
                                if (a11y.confirmPassAndSwap) {
                                    showItemSwapConfirm = true
                                } else {
                                    viewModel.submitItemModeSwap(selectedSwapIds.toList())
                                    swapMode = false
                                    selectedSwapIds = emptySet()
                                }
                            },
                            enabled = swapCount in 1..maxSwappable && !busy,
                            modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = actionBtnSize).testTag("item_confirm_swap_btn")
                        ) {
                            Text(tr(R.string.gb_swap_confirm_btn, swapCount), maxLines = 1)
                        }
                    }
                } else {
                    @Composable
                    fun ItemSecondaryActions() {
                        OutlinedButton(
                            onClick = {
                                val lastCoord = drafts.lastOrNull()?.coord
                                if (lastCoord != null) {
                                    viewModel.removeItemModeDraftTile(lastCoord)
                                    cursor = lastCoord
                                }
                            },
                            enabled = drafts.isNotEmpty() && !busy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.size(actionBtnSize).testTag("item_undo_btn")
                        ) {
                            Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(20.dp))
                        }
                        if (drafts.size >= 2 || blankExchanges.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    val first = drafts.firstOrNull()?.coord
                                    viewModel.clearItemModeDrafts()
                                    if (first != null) cursor = first
                                },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.size(actionBtnSize).testTag("item_clear_btn")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = tr(R.string.match_btn_clear), modifier = Modifier.size(20.dp))
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.clearItemModeDrafts()
                                swapMode = true
                                selectedSwapIds = emptySet()
                            },
                            enabled = canSwap && !busy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.size(actionBtnSize).testTag("item_swap_btn")
                        ) {
                            Icon(AppIcons.SwapHoriz, contentDescription = tr(R.string.gb_swap_btn), modifier = Modifier.size(20.dp))
                        }
                        OutlinedButton(
                            onClick = {
                                if (a11y.confirmPassAndSwap) {
                                    showItemPassConfirm = true
                                } else {
                                    viewModel.passItemModeTurn()
                                }
                            },
                            enabled = isHumanTurn && !busy && !session.isFrenzyActive,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.size(actionBtnSize).testTag("item_pass_btn")
                        ) {
                            Icon(AppIcons.SkipNext, contentDescription = tr(R.string.match_btn_pass), modifier = Modifier.size(20.dp))
                        }
                    }
                    val onItemPlayClick: () -> Unit = {
                        if (a11y.confirmBeforePlay) {
                            showItemPlayConfirm = true
                        } else {
                            viewModel.submitItemModePlay()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (a11y.leftHandedControls) {
                            Button(
                                onClick = onItemPlayClick,
                                enabled = isHumanTurn && preview is MatchEngine.MovePreviewResult.Valid && !busy,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize).testTag("item_play_btn")
                            ) {
                                Text(tr(R.string.gb_play_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            ItemSecondaryActions()
                        } else {
                            ItemSecondaryActions()
                            Button(
                                onClick = onItemPlayClick,
                                enabled = isHumanTurn && preview is MatchEngine.MovePreviewResult.Valid && !busy,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = actionBtnSize).testTag("item_play_btn")
                            ) {
                                Text(tr(R.string.gb_play_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    first = { ItemBoardSection(modifier = Modifier.fillMaxSize()) },
                    second = {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(end = 4.dp, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ItemHudSection(modifier = Modifier.fillMaxWidth())
                            HorizontalDivider()
                            ItemBeltAndRackSection(useFlowRack = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ItemHudSection(modifier = Modifier.fillMaxWidth())
                    ItemBoardSection(modifier = Modifier.fillMaxWidth().weight(1f))
                    ItemBeltAndRackSection(useFlowRack = false, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    // ---- Dialogs ----

    if (showVaultDialog) {
        ItemVaultDialog(
            progress = progress,
            achievements = uiState.achievements,
            onToggleSandboxAll = { viewModel.setItemModeSandboxAllUnlocked(it) },
            onDismiss = { showVaultDialog = false }
        )
    }

    if (showItemMenu && session != null) {
        val viewingSeat = viewModel.resolveItemModeViewingSeat(session, uiState)
        val isHumanTurnNow = viewModel.isLocalItemModePlayersTurn(session, uiState)
        ItemMenuDialog(
            items = session.heldItems(viewingSeat),
            session = session,
            viewingSeatIndex = viewingSeat,
            canInteract = isHumanTurnNow && !busy && !swapMode && pendingItemSplash == null,
            onSelectItem = { inst ->
                showItemMenu = false
                val effectiveType = if (inst.type == ItemType.MIRROR_CHARM) {
                    session.lastMirrorableItemForSeat(viewingSeat) ?: inst.type
                } else {
                    inst.type
                }
                when (effectiveType.targetKind) {
                    ItemTargetKind.NONE -> {
                        viewModel.useItemModeItem(inst.instanceId, ItemTarget.None)
                    }
                    ItemTargetKind.HOTSPOT_COORD,
                    ItemTargetKind.CAGED_COORD -> {
                        viewModel.clearItemModeDrafts()
                        pendingBoardTarget = inst to effectiveType
                    }
                    else -> {
                        pendingItemForTarget = inst to effectiveType
                    }
                }
            },
            onDismiss = { showItemMenu = false }
        )
    }

    pendingItemForTarget?.let { (inst, effectiveType) ->
        if (session != null) {
            val viewingSeat = viewModel.resolveItemModeViewingSeat(session, uiState)
            ItemTargetPickerDialog(
                instance = inst,
                session = session,
                viewingSeatIndex = viewingSeat,
                effectiveTypeOverride = effectiveType,
                onConfirm = { target ->
                    viewModel.useItemModeItem(inst.instanceId, target)
                    pendingItemForTarget = null
                },
                onDismiss = { pendingItemForTarget = null }
            )
        }
    }

    pendingItemSplash?.let { splashEvent ->
        ItemUsedSplashDialog(
            event = splashEvent,
            onDismiss = { viewModel.dismissItemModeSplash() }
        )
    }

    pendingTurnRecap?.let { recap ->
        if (pendingItemSplash == null) {
            BetweenTurnRecapDialog(
                recap = recap,
                onDismiss = { pendingTurnRecap = null }
            )
        }
    }

    if (showBagDialog && session != null) {
        RevealedTileBagDialog(
            session = session,
            onDismiss = { showBagDialog = false }
        )
    }

    pendingBlank?.let { (coord, tile) ->
        val symbols = remember(session?.ruleset, session?.bannedLetters) {
            session?.let { s ->
                LanguageRegistry.resolveTileDistribution(s.ruleset).nonBlankSymbols
                    .filterNot { it.uppercase() in s.bannedLetters }
            } ?: emptyList()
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
                                viewModel.placeItemModeDraftTile(coord, tile.id, sym)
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
                        viewModel.finishItemModeSession()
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

    val breakdownSeat = scoreBreakdownSeat
    val breakdownSession = session
    if (breakdownSeat != null && breakdownSession != null) {
        PlayerScoreBreakdownDialog(
            seats = breakdownSession.seats,
            scores = breakdownSession.scores,
            initialSeatIndex = breakdownSeat,
            entriesForSeat = { seatIdx -> ScoreBreakdownBuilder.fromItemSession(breakdownSession, seatIdx) },
            onDismiss = { scoreBreakdownSeat = null }
        )
    }

    if (showItemImportTurnDialog) {
        MessageTurnImportDialog(
            onImport = { raw -> viewModel.importItemModeTurnCode(raw, uiState.itemModeConnectionMode) },
            onDismiss = { showItemImportTurnDialog = false }
        )
    }

    if (showItemQrDisplayDialog && session != null) {
        val qrCode = remember(session.sessionId, session.turnHistory.size, session.recentEvents.size) {
            viewModel.exportActiveItemModeMessageTurn()?.first.orEmpty()
        }
        if (qrCode.isNotEmpty()) {
            QrCodeDisplayDialog(
                title = tr(R.string.qr_turn_dialog_title),
                subtitle = tr(R.string.qr_turn_dialog_subtitle),
                payload = qrCode,
                onScanAnother = {
                    showItemQrDisplayDialog = false
                    showItemQrScanDialog = true
                },
                onDismiss = { showItemQrDisplayDialog = false }
            )
        }
    }

    if (showItemQrScanDialog) {
        QrScannerDialog(
            title = tr(R.string.qr_scan_dialog_title),
            subtitle = tr(R.string.qr_scan_dialog_subtitle),
            onScanned = { scanned ->
                showItemQrScanDialog = false
                viewModel.importItemModeTurnCode(scanned, uiState.itemModeConnectionMode)
            },
            onDismiss = { showItemQrScanDialog = false }
        )
    }

    if (showItemNfcDialog && session != null) {
        val code = remember(session.sessionId, session.turnHistory.size, session.recentEvents.size) {
            viewModel.exportActiveItemModeMessageTurn()?.first.orEmpty()
        }
        val uri = remember(code) {
            if (code.isNotEmpty()) "${ItemModeSessionCodec.DEEP_LINK_PREFIX}$code" else ""
        }
        NfcJoinAndHandoffDialog(
            title = tr(R.string.nfc_turn_handoff_title),
            outboundPayloadText = uri,
            outboundDeepLinkUri = uri,
            onPayloadReceived = { payload ->
                viewModel.importItemModeTurnCode(payload, uiState.itemModeConnectionMode)
            },
            onDismiss = { showItemNfcDialog = false }
        )
    }

    // Pass-and-Play Privacy Handoff Cover (hides next human player's rack & held items until ready)
    uiState.itemModeHandoffSeatName?.let { nextName ->
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxSize()
                .testTag("item_handoff_cover")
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
                            onClick = { viewModel.dismissItemModeHandoff() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minWidth = 120.dp, minHeight = 56.dp)
                                .testTag("item_handoff_ready_btn")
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemModeHudCard(
    session: ItemModeSession,
    humanSeat: Int,
    onClickScore: (Int) -> Unit,
    onClickBag: () -> Unit
) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (session.isFrenzyActive) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (session.isFrenzyActive) {
                val secs = ((session.frenzyRemainingMs + 999L) / 1000L).coerceAtLeast(1L)
                Surface(
                    color = MaterialTheme.colorScheme.tertiary,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().testTag("item_frenzy_banner")
                ) {
                    Text(
                        text = tr(R.string.item_frenzy_banner, secs.toInt()),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onTertiary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Scores & Bag row (tap any player score chip to open full Score Breakdown)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                session.seats.forEach { seat ->
                    val isCurrent = !session.isFrenzyActive && session.activeSeatIndex == seat.seatIndex
                    val sc = session.scores[seat.seatIndex] ?: 0
                    val itemCnt = session.heldItems(seat.seatIndex).size
                    val isCursed = seat.seatIndex in session.wordStealTargetToThief
                    Surface(
                        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(8.dp),
                        border = if (isCursed) BorderStroke(1.5.dp, MaterialTheme.colorScheme.error) else null,
                        modifier = Modifier
                            .testTag("item_score_chip_${seat.seatIndex}")
                            .clickable { onClickScore(seat.seatIndex) }
                    ) {
                        val curseTag = if (isCursed) " 💸" else ""
                        Text(
                            text = "${seat.displayName}: $sc · ★$itemCnt$curseTag ▾",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }

                val bagRevealed = session.isBagRevealed()
                Surface(
                    color = if (bagRevealed) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .testTag("item_bag_chip")
                        .clickable(enabled = bagRevealed, onClick = onClickBag)
                ) {
                    Text(
                        text = if (bagRevealed) {
                            tr(R.string.item_bag_revealed_chip, session.tileBag.size)
                        } else {
                            tr(R.string.item_bag_chip, session.tileBag.size)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (bagRevealed) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            // Active status pills
            val shieldTurns = session.scrambleImmunityTurnsBySeat[humanSeat] ?: 0
            val humanThiefSeat = session.wordStealTargetToThief[humanSeat]
            val humanStealVictims = session.wordStealTargetToThief.filterValues { it == humanSeat }.keys
            val hasStatus = session.bannedLetters.isNotEmpty() ||
                session.overwriteArmedSeat == humanSeat ||
                session.doubleWordArmedSeat == humanSeat ||
                session.cagedWordsArmedSeat == humanSeat ||
                session.islandAnchorArmedSeat == humanSeat ||
                humanThiefSeat != null ||
                humanStealVictims.isNotEmpty() ||
                (session.extraTurnsQueuedBySeat[humanSeat] ?: 0) > 0 ||
                (session.extraRackSlotsBySeat[humanSeat] ?: 0) > 0 ||
                session.isOnBonusTurn ||
                session.frenzyCooldownTurns > 0 ||
                shieldTurns > 0
            if (hasStatus) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (humanThiefSeat != null) {
                        val thiefName = session.seats.firstOrNull { it.seatIndex == humanThiefSeat }?.displayName ?: "Bot"
                        StatusPill(
                            text = tr(R.string.item_pill_word_stealer_victim, thiefName),
                            isError = true
                        )
                    }
                    humanStealVictims.forEach { victimIdx ->
                        val victimName = session.seats.firstOrNull { it.seatIndex == victimIdx }?.displayName ?: "Bot"
                        StatusPill(
                            text = tr(R.string.item_pill_word_stealer_armed, victimName)
                        )
                    }
                    if (session.bannedLetters.isNotEmpty()) {
                        val bannedSummary = session.bannedLetterTurnsLeft.entries
                            .sortedBy { it.key }
                            .joinToString(", ") { "${it.key} (${it.value}t)" }
                        StatusPill(
                            text = tr(R.string.item_pill_banned, bannedSummary),
                            isError = true
                        )
                    }
                    if (session.overwriteArmedSeat == humanSeat) {
                        StatusPill(text = tr(R.string.item_pill_stacker_armed))
                    }
                    if (session.doubleWordArmedSeat == humanSeat) {
                        StatusPill(text = tr(R.string.item_pill_double_word_armed))
                    }
                    if (session.cagedWordsArmedSeat == humanSeat) {
                        StatusPill(text = tr(R.string.item_pill_caged_armed))
                    }
                    if (session.islandAnchorArmedSeat == humanSeat) {
                        StatusPill(text = tr(R.string.item_pill_island_armed))
                    }
                    if (session.isOnBonusTurn) {
                        StatusPill(text = tr(R.string.item_pill_bonus_turn))
                    }
                    val extraTurns = session.extraTurnsQueuedBySeat[humanSeat] ?: 0
                    if (extraTurns > 0) {
                        StatusPill(text = tr(R.string.item_pill_extra_turn, extraTurns))
                    }
                    val extraRack = session.extraRackSlotsBySeat[humanSeat] ?: 0
                    if (extraRack > 0) {
                        StatusPill(text = tr(R.string.item_pill_overflow_rack, extraRack))
                    }
                    if (shieldTurns > 0) {
                        StatusPill(text = tr(R.string.item_pill_scramble_shield, shieldTurns))
                    }
                    if (session.frenzyCooldownTurns > 0) {
                        StatusPill(text = tr(R.string.item_pill_blitz_cooldown, session.frenzyCooldownTurns))
                    }
                }
            }

            // Latest event message
            session.recentEvents.lastOrNull()?.let { ev ->
                Text(
                    text = ev.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, isError: Boolean = false) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ItemMenuLauncherBar(
    items: List<ItemInstance>,
    session: ItemModeSession,
    onOpenMenu: () -> Unit
) {
    val grouped = items.groupBy { it.type }
    val statusText = when {
        session.isFrenzyActive -> tr(R.string.item_belt_locked_blitz)
        !session.canUseMoreItemsThisTurn() -> tr(R.string.item_belt_limit_reached)
        items.isEmpty() -> tr(R.string.item_belt_empty)
        else -> tr(R.string.item_menu_bar_hint)
    }

    OutlinedCard(
        border = BorderStroke(
            width = 1.5.dp,
            color = if (items.isNotEmpty() && session.canUseMoreItemsThisTurn()) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (items.isNotEmpty() && session.canUseMoreItemsThisTurn()) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .testTag("item_menu_open_btn")
            .clickable(onClick = onOpenMenu)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = tr(R.string.item_menu_btn_label, items.size, ItemModeEngine.MAX_HELD_ITEMS),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (grouped.isNotEmpty()) {
                        grouped.forEach { (type, list) ->
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = if (list.size > 1) "${type.badgeGlyph}×${list.size}" else type.badgeGlyph,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!session.canUseMoreItemsThisTurn() || session.isFrenzyActive) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalButton(
                onClick = onOpenMenu,
                modifier = Modifier.defaultMinSize(minHeight = 44.dp)
            ) {
                Text(
                    text = tr(R.string.item_menu_open_short),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ItemModeSetupContent(
    modifier: Modifier = Modifier,
    boardSize: Int,
    onSelectBoardSize: (Int) -> Unit,
    botCount: Int,
    onSelectBotCount: (Int) -> Unit,
    aiTier: Int,
    onSelectAiTier: (Int) -> Unit,
    progress: ItemUnlockProgress,
    busy: Boolean,
    onOpenVault: () -> Unit,
    onOpenMultiplayerLobby: () -> Unit = {},
    onStart: () -> Unit
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero Banner
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    AppIcons.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr(R.string.item_mode_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = tr(R.string.item_setup_hero_sub),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            // Item Vault Progress Card
            OutlinedCard(
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("item_setup_vault_card")
                    .clickable(onClick = onOpenVault)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = tr(
                                R.string.item_setup_vault_title,
                                progress.unlockedItems().size,
                                ItemType.entries.size
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = tr(R.string.item_setup_vault_sub, ItemType.entries.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = onOpenVault,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(tr(R.string.item_vault_open_btn))
                    }
                }
            }

            // Board Size Selector
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        tr(R.string.item_setup_board_size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            9 to tr(R.string.item_board_9),
                            11 to tr(R.string.item_board_11),
                            15 to tr(R.string.item_board_15)
                        ).forEach { (size, label) ->
                            FilterChip(
                                selected = boardSize == size,
                                onClick = { onSelectBoardSize(size) },
                                label = { Text(label, maxLines = 1) },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }
                }
            }

            // Bot Count & AI Difficulty
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        tr(R.string.ffa_bots_heading),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        (1..3).forEach { cnt ->
                            FilterChip(
                                selected = botCount == cnt,
                                onClick = { onSelectBotCount(cnt) },
                                label = { Text("$cnt", fontWeight = FontWeight.Bold) },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }
                    Text(
                        tr(R.string.gb_ai_level_label, aiTier),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Slider(
                        value = aiTier.toFloat(),
                        onValueChange = { onSelectAiTier(it.roundToInt().coerceIn(1, PlayerSeat.MAX_AI_LEVEL)) },
                        valueRange = 1f..PlayerSeat.MAX_AI_LEVEL.toFloat(),
                        steps = PlayerSeat.MAX_AI_LEVEL - 2
                    )
                }
            }

            Button(
                onClick = onStart,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .testTag("item_mode_start_btn")
            ) {
                Text(
                    tr(R.string.item_setup_start_btn),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            FilledTonalButton(
                onClick = onOpenMultiplayerLobby,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .testTag("item_mode_multiplayer_lobby_btn")
            ) {
                Icon(AppIcons.Groups, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = tr(R.string.item_setup_multiplayer_lobby_btn),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
