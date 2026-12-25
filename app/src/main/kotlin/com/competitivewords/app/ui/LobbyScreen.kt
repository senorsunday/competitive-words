package com.competitivewords.app.ui

import androidx.compose.ui.semantics.stateDescription
import android.widget.Toast
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.BonusLayoutKind
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LobbyScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onMatchStarted: () -> Unit,
    onItemModeMatchStarted: () -> Unit = onMatchStarted,
    onGrowingBoardMatchStarted: () -> Unit = onMatchStarted,
    onFreeForAllMatchStarted: () -> Unit = onMatchStarted,
    onSpecialModeMatchStarted: () -> Unit = onMatchStarted,
    onRequestSignIn: () -> Unit = {}
) {
    val res = LocalAppResources.current
    var joinCodeInput by remember { mutableStateOf("") }
    var zeroServerTokenInput by remember { mutableStateOf("") }
    var showManualInviteFallback by remember { mutableStateOf(false) }
    var editingAiSeat by remember { mutableStateOf<PlayerSeat?>(null) }
    var showCapacityWarning by remember { mutableStateOf(false) }
    var navigatedToOnlineMatchId by remember { mutableStateOf<String?>(null) }
    var navigatedToItemSessionId by remember { mutableStateOf(uiState.itemModeSession?.sessionId) }
    var navigatedToGrowingSessionId by remember { mutableStateOf(uiState.growingBoardSession?.sessionId) }
    var navigatedToFfaSessionId by remember { mutableStateOf(uiState.freeForAllSession?.sessionId) }
    var ffaBotCount by remember {
        mutableIntStateOf(uiState.lobbySeats.count { it.kind == PlayerKind.AI }.coerceIn(1, 3))
    }
    var ffaAiTier by remember {
        mutableIntStateOf(
            uiState.lobbySeats.firstOrNull { it.kind == PlayerKind.AI }?.aiTier
                ?: uiState.quickPlaySettings.aiTier
        )
    }
    var specialPassAndPlay by remember { mutableStateOf(false) }
    var specialBotCount by remember { mutableIntStateOf(1) }
    var specialAiTier by remember { mutableIntStateOf(uiState.quickPlaySettings.aiTier) }
    var ffaOnlineMaxPlayers by remember { mutableIntStateOf(4) }
    var ffaJoinCodeInput by remember { mutableStateOf("") }
    var showNfcJoinDialog by remember { mutableStateOf(false) }
    var showUhfJoinDialog by remember { mutableStateOf(false) }
    var showQrJoinDisplayDialog by remember { mutableStateOf(false) }
    var showQrJoinScanDialog by remember { mutableStateOf(false) }
    var showResumeTransferDialog by remember { mutableStateOf(false) }
    var showResumeMsgImportDialog by remember { mutableStateOf(false) }
    var showMultiplayerGuide by remember { mutableStateOf(false) }
    var usbHostIpInput by remember { mutableStateOf("") }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val cloudAccountAvailable = LocalCloudAccountAvailable.current

    // A saved or imported Cloud match can leave Cloud selected in a build that has no Cloud Games.
    LaunchedEffect(cloudAccountAvailable, uiState.connectionMode) {
        if (!cloudAccountAvailable && uiState.connectionMode == ConnectionMode.FIREBASE_CLOUD) {
            viewModel.setConnectionMode(ConnectionMode.INTERNET_WEBRTC)
        }
    }

    val activeFbRoom = uiState.activeFirebaseRoom
    val activeMatchId = uiState.activeMatch?.matchId
    LaunchedEffect(activeFbRoom?.status, activeFbRoom?.matchId, activeMatchId) {
        if (activeFbRoom != null &&
            activeFbRoom.status == RoomStatus.IN_PROGRESS &&
            !activeMatchId.isNullOrBlank() &&
            activeMatchId == activeFbRoom.matchId &&
            navigatedToOnlineMatchId != activeMatchId
        ) {
            navigatedToOnlineMatchId = activeMatchId
            onMatchStarted()
        }
    }

    LaunchedEffect(uiState.liveP2pMatchId, activeMatchId) {
        if (activeMatchId != null &&
            activeMatchId == uiState.liveP2pMatchId &&
            uiState.activeMatch?.status != MatchStatus.FINISHED &&
            navigatedToOnlineMatchId != activeMatchId
        ) {
            navigatedToOnlineMatchId = activeMatchId
            onMatchStarted()
        }
    }

    val activeItemFbRoom = uiState.itemModeActiveFirebaseRoom
    val activeItemSessionId = uiState.itemModeSession?.sessionId
    LaunchedEffect(activeItemFbRoom?.status, activeItemFbRoom?.matchId, activeItemSessionId, uiState.itemModeConnectionMode) {
        if (!activeItemSessionId.isNullOrBlank() && activeItemSessionId != navigatedToItemSessionId) {
            val cloudStarted = activeItemFbRoom != null &&
                activeItemFbRoom.status == RoomStatus.IN_PROGRESS &&
                activeItemSessionId == activeItemFbRoom.matchId
            val liveP2pStarted = uiState.itemModeConnectionMode == ConnectionMode.LAN_WIFI ||
                uiState.itemModeConnectionMode == ConnectionMode.NEARBY_OFFLINE ||
                uiState.itemModeConnectionMode == ConnectionMode.USB_DIRECT ||
                uiState.itemModeConnectionMode == ConnectionMode.INTERNET_WEBRTC
            if (cloudStarted || liveP2pStarted) {
                navigatedToItemSessionId = activeItemSessionId
                onItemModeMatchStarted()
            }
        }
    }

    val activeGbFbRoom = uiState.growingBoardActiveFirebaseRoom
    val activeGbSessionId = uiState.growingBoardSession?.sessionId
    LaunchedEffect(activeGbFbRoom?.status, activeGbFbRoom?.matchId, activeGbSessionId, uiState.growingBoardConnectionMode) {
        if (!activeGbSessionId.isNullOrBlank() && activeGbSessionId != navigatedToGrowingSessionId) {
            val cloudStarted = activeGbFbRoom != null &&
                activeGbFbRoom.status == RoomStatus.IN_PROGRESS &&
                activeGbSessionId == activeGbFbRoom.matchId
            val liveP2pStarted = uiState.growingBoardConnectionMode == ConnectionMode.LAN_WIFI ||
                uiState.growingBoardConnectionMode == ConnectionMode.NEARBY_OFFLINE ||
                uiState.growingBoardConnectionMode == ConnectionMode.USB_DIRECT ||
                uiState.growingBoardConnectionMode == ConnectionMode.INTERNET_WEBRTC
            if (cloudStarted || liveP2pStarted) {
                navigatedToGrowingSessionId = activeGbSessionId
                onGrowingBoardMatchStarted()
            }
        }
    }

    val activeFfaSessionId = uiState.freeForAllSession?.sessionId
    LaunchedEffect(activeFfaSessionId) {
        if (activeFfaSessionId == null) {
            navigatedToFfaSessionId = null
        } else if (activeFfaSessionId != navigatedToFfaSessionId &&
            uiState.lobbyGameVariant == LobbyGameVariant.FREE_FOR_ALL
        ) {
            navigatedToFfaSessionId = activeFfaSessionId
            onFreeForAllMatchStarted()
        }
    }

    val shouldObserveFfaOpenRooms =
        uiState.lobbyGameVariant == LobbyGameVariant.FREE_FOR_ALL &&
            uiState.authenticatedUid.isNotBlank() &&
            uiState.freeForAllSession == null
    DisposableEffect(shouldObserveFfaOpenRooms) {
        if (shouldObserveFfaOpenRooms) {
            viewModel.startObservingFfaOpenRooms()
        }
        onDispose {
            if (shouldObserveFfaOpenRooms) {
                viewModel.stopObservingFfaOpenRooms()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.lobby_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            CenteredReadableColumn {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = metrics.horizontalPadding, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val isFreeForAll = uiState.lobbyGameVariant == LobbyGameVariant.FREE_FOR_ALL
                    val specialModeKind = uiState.lobbyGameVariant.toSpecialModeKindOrNull()
                    val isSpecialMode = specialModeKind != null
                    val isStandardVariant = uiState.lobbyGameVariant == LobbyGameVariant.STANDARD
                    val ffaLockedInRoom = uiState.ffaOnlineRoom != null || uiState.ffaSameRoom.isActive

                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                val headerTitle = when (uiState.lobbyGameVariant) {
                                    LobbyGameVariant.STANDARD -> uiState.activeRuleset.name
                                    LobbyGameVariant.SHIFTY -> tr(
                                        R.string.shifty_ruleset_name_format,
                                        uiState.lobbyShiftyBoardSize,
                                        uiState.lobbyShiftyBoardSize,
                                        uiState.lobbyShiftyInterval
                                    )
                                    LobbyGameVariant.ITEM_MODE -> tr(R.string.item_mode_title)
                                    LobbyGameVariant.GROWING_BOARD -> tr(R.string.gb_title)
                                    LobbyGameVariant.FREE_FOR_ALL -> tr(R.string.ffa_title)
                                    LobbyGameVariant.TERRITORY -> tr(R.string.special_mode_territory_title)
                                    LobbyGameVariant.DRAFT -> tr(R.string.special_mode_draft_title)
                                    LobbyGameVariant.BOMB_SQUARES -> tr(R.string.special_mode_bomb_title)
                                    LobbyGameVariant.COOP_CROSSWORD -> tr(R.string.special_mode_coop_title)
                                    LobbyGameVariant.KING_OF_THE_HILL -> tr(R.string.special_mode_koth_title)
                                    LobbyGameVariant.THEME_MODE -> tr(R.string.special_mode_theme_title)
                                }
                                Text(
                                    text = headerTitle,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val summarySubtitle = when (uiState.lobbyGameVariant) {
                                    LobbyGameVariant.STANDARD -> tr(
                                        R.string.lobby_board_summary,
                                        uiState.activeRuleset.boardWidth,
                                        uiState.activeRuleset.boardHeight
                                    )
                                    LobbyGameVariant.SHIFTY -> tr(
                                        R.string.lobby_board_summary,
                                        uiState.lobbyShiftyBoardSize,
                                        uiState.lobbyShiftyBoardSize
                                    )
                                    LobbyGameVariant.ITEM_MODE -> tr(
                                        R.string.lobby_board_summary,
                                        uiState.lobbyItemBoardSize,
                                        uiState.lobbyItemBoardSize
                                    )
                                    LobbyGameVariant.GROWING_BOARD -> tr(
                                        R.string.lobby_board_summary,
                                        com.competitivewords.core.engine.GrowingBoardEngine.INITIAL_BOARD_SIZE,
                                        com.competitivewords.core.engine.GrowingBoardEngine.INITIAL_BOARD_SIZE
                                    )
                                    LobbyGameVariant.FREE_FOR_ALL -> when (uiState.lobbyFfaBoardChoice) {
                                        FfaBoardChoice.BLITZ_11 -> tr(R.string.ffa_board_blitz_title)
                                        FfaBoardChoice.CLASSIC_15 -> tr(R.string.ffa_board_classic_title)
                                        FfaBoardChoice.GROWING -> tr(R.string.ffa_board_growing_title)
                                    }
                                    LobbyGameVariant.TERRITORY,
                                    LobbyGameVariant.DRAFT,
                                    LobbyGameVariant.BOMB_SQUARES,
                                    LobbyGameVariant.COOP_CROSSWORD,
                                    LobbyGameVariant.KING_OF_THE_HILL -> tr(
                                        R.string.lobby_board_summary,
                                        com.competitivewords.core.engine.SpecialModesEngine.BOARD_SIZE,
                                        com.competitivewords.core.engine.SpecialModesEngine.BOARD_SIZE
                                    )
                                    LobbyGameVariant.THEME_MODE -> {
                                        val selectedCustom = uiState.customThemeDictionaries.firstOrNull {
                                            it.id == uiState.lobbySelectedCustomThemeId
                                        }
                                        if (selectedCustom != null) {
                                            tr(
                                                R.string.theme_rule_banner,
                                                selectedCustom.name,
                                                selectedCustom.words.size,
                                                uiState.lobbyThemeRackSize
                                            )
                                        } else {
                                            tr(
                                                R.string.theme_rule_banner,
                                                tr(themeCategoryLabelRes(uiState.lobbyThemeCategory)),
                                                com.competitivewords.core.engine.ThemeModeEngine.wordsFor(uiState.lobbyThemeCategory).size,
                                                uiState.lobbyThemeRackSize
                                            )
                                        }
                                    }
                                }
                                Text(
                                    summarySubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isStandardVariant && !uiState.activeRuleset.isBuiltIn) {
                                TextButton(
                                    onClick = { viewModel.saveRuleset(uiState.activeRuleset) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.lobby_save_rules)) }
                            }
                        }
                    }

                    // Game Mode (Standard / Shifty / Item Mode / Growing / Free-for-All)
                    val canEditVariant = (activeFbRoom == null || activeFbRoom.hostUid == uiState.authenticatedUid) &&
                        !ffaLockedInRoom
                    val currentShiftyInterval = uiState.lobbyShiftyInterval
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = tr(R.string.lobby_game_variant_heading),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("lobby_variant_selector"),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Primary hero selector: Standard (full-width & tallest button)
                                val standardSelected = uiState.lobbyGameVariant == LobbyGameVariant.STANDARD
                                Surface(
                                    selected = standardSelected,
                                    enabled = canEditVariant,
                                    onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.STANDARD) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (standardSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    contentColor = if (standardSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    border = BorderStroke(
                                        width = if (standardSelected) 2.dp else 1.dp,
                                        color = if (standardSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        }
                                    ),
                                    tonalElevation = if (standardSelected) 2.dp else 0.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 58.dp)
                                        .testTag("lobby_variant_standard")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.SportsEsports,
                                            contentDescription = null,
                                            modifier = Modifier.size(24.dp),
                                            tint = if (standardSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                        Text(
                                            text = tr(R.string.lobby_variant_standard),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (standardSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }

                                // Specialty modes in a balanced 2x2 grid below Standard
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterChip(
                                        selected = uiState.lobbyGameVariant == LobbyGameVariant.SHIFTY,
                                        enabled = canEditVariant,
                                        onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.SHIFTY) },
                                        leadingIcon = {
                                            Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                        label = {
                                            Text(
                                                text = tr(R.string.lobby_variant_shifty),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lobby_variant_shifty")
                                    )
                                    FilterChip(
                                        selected = uiState.lobbyGameVariant == LobbyGameVariant.ITEM_MODE,
                                        enabled = canEditVariant,
                                        onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.ITEM_MODE) },
                                        leadingIcon = {
                                            Icon(AppIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                        label = {
                                            Text(
                                                text = tr(R.string.lobby_variant_item_mode),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lobby_variant_item")
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterChip(
                                        selected = uiState.lobbyGameVariant == LobbyGameVariant.GROWING_BOARD,
                                        enabled = canEditVariant,
                                        onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.GROWING_BOARD) },
                                        leadingIcon = {
                                            Icon(AppIcons.TrendingUp, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                        label = {
                                            Text(
                                                text = tr(R.string.lobby_variant_growing),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lobby_variant_growing")
                                    )
                                    FilterChip(
                                        selected = uiState.lobbyGameVariant == LobbyGameVariant.FREE_FOR_ALL,
                                        enabled = canEditVariant,
                                        onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.FREE_FOR_ALL) },
                                        leadingIcon = {
                                            Icon(AppIcons.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                        label = {
                                            Text(
                                                text = tr(R.string.ffa_title),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lobby_variant_ffa")
                                    )
                                }
                                // In-Development Modes: collapsed by default behind an expanding toggle
                                val isInDevVariantSelected = uiState.lobbyGameVariant == LobbyGameVariant.TERRITORY ||
                                    uiState.lobbyGameVariant == LobbyGameVariant.DRAFT ||
                                    uiState.lobbyGameVariant == LobbyGameVariant.BOMB_SQUARES ||
                                    uiState.lobbyGameVariant == LobbyGameVariant.COOP_CROSSWORD ||
                                    uiState.lobbyGameVariant == LobbyGameVariant.KING_OF_THE_HILL ||
                                    uiState.lobbyGameVariant == LobbyGameVariant.THEME_MODE
                                var inDevVariantsExpanded by rememberSaveable { mutableStateOf(isInDevVariantSelected) }
                                LaunchedEffect(isInDevVariantSelected) {
                                    if (isInDevVariantSelected) inDevVariantsExpanded = true
                                }
                                val inDevExpandedState = tr(R.string.a11y_state_expanded)
                                val inDevCollapsedState = tr(R.string.a11y_state_collapsed)
                                val lobbyReduceMotion = LocalAccessibilitySettings.current.reduceMotion
                                Surface(
                                    onClick = { inDevVariantsExpanded = !inDevVariantsExpanded },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics {
                                            stateDescription = if (inDevVariantsExpanded) inDevExpandedState else inDevCollapsedState
                                        }
                                        .testTag("lobby_in_dev_modes_toggle")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = tr(R.string.in_development_modes_title),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            shape = RoundedCornerShape(999.dp)
                                        ) {
                                            Text(
                                                text = tr(R.string.in_development_badge),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                        Icon(
                                            imageVector = if (inDevVariantsExpanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                AnimatedVisibility(
                                    visible = inDevVariantsExpanded,
                                    enter = if (lobbyReduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
                                    exit = if (lobbyReduceMotion) ExitTransition.None else fadeOut() + shrinkVertically()
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterChip(
                                                selected = uiState.lobbyGameVariant == LobbyGameVariant.TERRITORY,
                                                enabled = canEditVariant,
                                                onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.TERRITORY) },
                                                leadingIcon = {
                                                    Icon(AppIcons.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                                                },
                                                label = {
                                                    Text(
                                                        text = tr(R.string.special_mode_territory_title),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("lobby_variant_territory")
                                            )
                                            FilterChip(
                                                selected = uiState.lobbyGameVariant == LobbyGameVariant.DRAFT,
                                                enabled = canEditVariant,
                                                onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.DRAFT) },
                                                leadingIcon = {
                                                    Icon(AppIcons.Style, contentDescription = null, modifier = Modifier.size(16.dp))
                                                },
                                                label = {
                                                    Text(
                                                        text = tr(R.string.special_mode_draft_title),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("lobby_variant_draft")
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterChip(
                                                selected = uiState.lobbyGameVariant == LobbyGameVariant.BOMB_SQUARES,
                                                enabled = canEditVariant,
                                                onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.BOMB_SQUARES) },
                                                leadingIcon = {
                                                    Icon(AppIcons.Whatshot, contentDescription = null, modifier = Modifier.size(16.dp))
                                                },
                                                label = {
                                                    Text(
                                                        text = tr(R.string.special_mode_bomb_title),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("lobby_variant_bomb")
                                            )
                                            FilterChip(
                                                selected = uiState.lobbyGameVariant == LobbyGameVariant.COOP_CROSSWORD,
                                                enabled = canEditVariant,
                                                onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.COOP_CROSSWORD) },
                                                leadingIcon = {
                                                    Icon(AppIcons.Groups, contentDescription = null, modifier = Modifier.size(16.dp))
                                                },
                                                label = {
                                                    Text(
                                                        text = tr(R.string.special_mode_coop_title),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("lobby_variant_coop")
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterChip(
                                                selected = uiState.lobbyGameVariant == LobbyGameVariant.KING_OF_THE_HILL,
                                                enabled = canEditVariant,
                                                onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.KING_OF_THE_HILL) },
                                                leadingIcon = {
                                                    Icon(AppIcons.WorkspacePremium, contentDescription = null, modifier = Modifier.size(16.dp))
                                                },
                                                label = {
                                                    Text(
                                                        text = tr(R.string.special_mode_koth_title),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("lobby_variant_koth")
                                            )
                                            FilterChip(
                                                selected = uiState.lobbyGameVariant == LobbyGameVariant.THEME_MODE,
                                                enabled = canEditVariant,
                                                onClick = { viewModel.setLobbyGameVariant(LobbyGameVariant.THEME_MODE) },
                                                leadingIcon = {
                                                    Icon(AppIcons.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                                                },
                                                label = {
                                                    Text(
                                                        text = tr(R.string.special_mode_theme_title),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("lobby_variant_theme")
                                            )
                                        }
                                    }
                                }
                            }

                            when (uiState.lobbyGameVariant) {
                                LobbyGameVariant.STANDARD -> {
                                    // Pure Standard mode: no Shifty board toggles displayed
                                }
                                LobbyGameVariant.SHIFTY -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = tr(R.string.lobby_shifty_label),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            for (interval in com.competitivewords.core.engine.ShiftyBoardEngine.SUPPORTED_INTERVALS) {
                                                FilterChip(
                                                    selected = currentShiftyInterval == interval,
                                                    enabled = canEditVariant,
                                                    onClick = { viewModel.setLobbyShiftyInterval(interval) },
                                                    label = { Text(tr(R.string.shifty_interval_chip, interval)) },
                                                    modifier = Modifier.testTag("lobby_shifty_$interval")
                                                )
                                            }
                                        }
                                        ShiftyShiftOptionsPanel(
                                            lineShiftsEnabled = uiState.lobbyShiftyLineShiftsEnabled,
                                            ringRotationEnabled = uiState.lobbyShiftyRingRotationEnabled,
                                            ringCenterOnly = uiState.lobbyShiftyRingCenterOnly,
                                            enabled = canEditVariant,
                                            tagPrefix = "lobby_shifty",
                                            onChange = { lines, rings, centerOnly ->
                                                viewModel.setLobbyShiftyShiftOptions(lines, rings, centerOnly)
                                            }
                                        )
                                    }
                                }
                                LobbyGameVariant.ITEM_MODE -> {
                                    Text(
                                        text = tr(R.string.lobby_item_mode_active_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LobbyGameVariant.GROWING_BOARD -> {
                                    Text(
                                        text = tr(R.string.lobby_growing_mode_active_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = tr(R.string.lobby_growing_mode_heading),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterChip(
                                                selected = uiState.lobbyGrowingBoardMode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
                                                enabled = canEditVariant,
                                                onClick = {
                                                    viewModel.setLobbyGrowingBoardMode(
                                                        com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
                                                    )
                                                },
                                                label = { Text(tr(R.string.gb_mode_comp_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                modifier = Modifier.weight(1f).testTag("lobby_growing_comp")
                                            )
                                            FilterChip(
                                                selected = uiState.lobbyGrowingBoardMode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE,
                                                enabled = canEditVariant,
                                                onClick = {
                                                    viewModel.setLobbyGrowingBoardMode(
                                                        com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE
                                                    )
                                                },
                                                label = { Text(tr(R.string.gb_mode_coop_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                modifier = Modifier.weight(1f).testTag("lobby_growing_coop")
                                            )
                                        }
                                    }
                                }
                                LobbyGameVariant.FREE_FOR_ALL -> {
                                    Text(
                                        text = tr(R.string.ffa_setup_hero_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = tr(R.string.ffa_board_section_title),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            listOf(
                                                Triple(FfaBoardChoice.BLITZ_11, R.string.ffa_board_blitz_title, "lobby_ffa_board_blitz"),
                                                Triple(FfaBoardChoice.CLASSIC_15, R.string.ffa_board_classic_title, "lobby_ffa_board_standard"),
                                                Triple(FfaBoardChoice.GROWING, R.string.ffa_board_growing_title, "lobby_ffa_board_growing")
                                            ).forEach { (choice, labelRes, tag) ->
                                                FilterChip(
                                                    selected = uiState.lobbyFfaBoardChoice == choice,
                                                    enabled = !ffaLockedInRoom,
                                                    onClick = { viewModel.setLobbyFfaBoardChoice(choice) },
                                                    label = {
                                                        Text(
                                                            text = tr(labelRes),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    },
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag(tag)
                                                )
                                            }
                                        }
                                    }
                                }
                                LobbyGameVariant.TERRITORY -> {
                                    Text(
                                        text = tr(R.string.special_mode_territory_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LobbyGameVariant.DRAFT -> {
                                    Text(
                                        text = tr(R.string.special_mode_draft_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LobbyGameVariant.BOMB_SQUARES -> {
                                    Text(
                                        text = tr(R.string.special_mode_bomb_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LobbyGameVariant.COOP_CROSSWORD -> {
                                    Text(
                                        text = tr(R.string.special_mode_coop_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = tr(R.string.special_mode_coop_goal_label),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(250, 350, 500).forEach { target ->
                                                FilterChip(
                                                    selected = uiState.lobbyCoopTargetScore == target,
                                                    onClick = { viewModel.setLobbyCoopTargetScore(target) },
                                                    label = { Text("$target") },
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("lobby_coop_target_$target")
                                                )
                                            }
                                        }
                                    }
                                }
                                LobbyGameVariant.KING_OF_THE_HILL -> {
                                    Text(
                                        text = tr(R.string.special_mode_koth_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LobbyGameVariant.THEME_MODE -> {
                                    Text(
                                        text = tr(R.string.special_mode_theme_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    ThemeModeSetupPanel(
                                        selectedCategory = uiState.lobbyThemeCategory,
                                        customThemes = uiState.customThemeDictionaries,
                                        selectedCustomThemeId = uiState.lobbySelectedCustomThemeId,
                                        selectedRackSize = uiState.lobbyThemeRackSize,
                                        onSelectCategory = { viewModel.setLobbyThemeCategory(it) },
                                        onSelectCustomTheme = { viewModel.selectLobbyCustomTheme(it) },
                                        onSaveCustomTheme = { name, rawWords, editingId ->
                                            viewModel.saveCustomThemeDictionary(name, rawWords, editingId)
                                        },
                                        onDeleteCustomTheme = { viewModel.deleteCustomThemeDictionary(it) },
                                        onSelectRackSize = { viewModel.setLobbyThemeRackSize(it) }
                                    )
                                }
                            }
                        }
                    }

                    if (isSpecialMode) {
                        val isCoop = uiState.lobbyGameVariant == LobbyGameVariant.COOP_CROSSWORD
                        ModeSetupSectionCard(title = tr(R.string.lobby_how_to_play)) {
                            ModeSetupPlayModeTabs(
                                options = listOf(
                                    ModeSetupTabOption(
                                        value = false,
                                        label = tr(R.string.special_mode_vs_bot),
                                        testTag = "lobby_special_vs_bot"
                                    ),
                                    ModeSetupTabOption(
                                        value = true,
                                        label = tr(R.string.special_mode_pass_and_play),
                                        testTag = "lobby_special_pass_and_play"
                                    )
                                ),
                                selected = specialPassAndPlay,
                                onSelect = { specialPassAndPlay = it },
                                rowTestTag = "lobby_special_play_tabs"
                            )
                            SpecialModeRosterControls(
                                isCoop = isCoop,
                                passAndPlay = specialPassAndPlay,
                                botOrExtraPlayers = specialBotCount,
                                onSelectCount = { specialBotCount = it },
                                aiTier = specialAiTier,
                                onSelectAiTier = { specialAiTier = it },
                                minAiLevel = AiDifficulty.MIN_LEVEL,
                                maxAiLevel = AiDifficulty.MAX_LEVEL,
                                countTagPrefix = "lobby_special_count"
                            )
                            ModeSetupPrimaryActionButton(
                                text = tr(R.string.lobby_start_game),
                                testTag = "lobby_start_game_btn",
                                busy = uiState.specialModeBusy,
                                onClick = {
                                    viewModel.startSpecialModeFromLobby(
                                        passAndPlay = specialPassAndPlay,
                                        botCount = specialBotCount,
                                        aiTier = specialAiTier
                                    )
                                    onSpecialModeMatchStarted()
                                }
                            )
                        }
                    } else {
                    if (!isFreeForAll) {
                    ExpandableSection(
                        title = tr(R.string.lobby_other_ways_title),
                        summary = tr(R.string.lobby_other_ways_sub),
                        testTag = "lobby_other_ways_section",
                        icon = AppIcons.QrCode
                    ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showNfcJoinDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lobby_nfc_join_btn")
                        ) {
                            Icon(AppIcons.Nfc, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.lobby_nfc_join_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { showUhfJoinDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lobby_uhf_join_btn")
                        ) {
                            Icon(AppIcons.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.lobby_uhf_join_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showQrJoinDisplayDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lobby_qr_show_btn")
                        ) {
                            Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.qr_join_show_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { showQrJoinScanDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lobby_qr_scan_btn")
                        ) {
                            Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.qr_join_scan_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    FilledTonalButton(
                        onClick = { showResumeTransferDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lobby_resume_transfer_btn")
                    ) {
                        Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.resume_transfer_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    }
                    } // end !isFreeForAll turn-based transfer shortcuts

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            tr(R.string.lobby_how_to_play),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() }
                        )
                        TextButton(
                            onClick = { showMultiplayerGuide = true },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lobby_mp_implications_btn")
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.mp_guide_short_btn))
                        }
                    }
                    // Remote Free-for-All runs only through Cloud Games.
                    val categories = LobbyCategory.entries.filter {
                        it != LobbyCategory.ONLINE || cloudAccountAvailable || !isFreeForAll
                    }
                    val selectedCategory = when {
                        isFreeForAll && uiState.ffaOnlineRoom != null -> LobbyCategory.ONLINE
                        isFreeForAll && uiState.ffaSameRoom.isActive -> LobbyCategory.SAME_ROOM_WIFI
                        uiState.connectionMode == ConnectionMode.PASS_AND_PLAY -> LobbyCategory.THIS_DEVICE
                        uiState.connectionMode == ConnectionMode.LAN_WIFI ||
                            uiState.connectionMode == ConnectionMode.LOCAL_WEB_HOST ||
                            uiState.connectionMode == ConnectionMode.NEARBY_OFFLINE ||
                            uiState.connectionMode == ConnectionMode.USB_DIRECT ||
                            uiState.connectionMode == ConnectionMode.UHF_RADIO -> LobbyCategory.SAME_ROOM_WIFI
                        else -> LobbyCategory.ONLINE
                    }
                    val activeCategory = selectedCategory.takeIf { it in categories } ?: LobbyCategory.THIS_DEVICE

                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lobby_category_tabs")
                    ) {
                        categories.forEachIndexed { index, category ->
                            val selected = activeCategory == category
                            val labelRes = when (category) {
                                LobbyCategory.THIS_DEVICE -> R.string.lobby_cat_this_device
                                LobbyCategory.SAME_ROOM_WIFI -> R.string.lobby_cat_local
                                LobbyCategory.ONLINE -> R.string.lobby_cat_online
                            }
                            SegmentedButton(
                                selected = selected,
                                enabled = !isFreeForAll || !ffaLockedInRoom || selected,
                                onClick = {
                                    if (!selected) {
                                        val defaultMode = when (category) {
                                            LobbyCategory.THIS_DEVICE -> ConnectionMode.PASS_AND_PLAY
                                            LobbyCategory.SAME_ROOM_WIFI -> ConnectionMode.LAN_WIFI
                                            LobbyCategory.ONLINE -> if (uiState.authenticatedUid.isNotBlank() || isFreeForAll) {
                                                ConnectionMode.FIREBASE_CLOUD
                                            } else {
                                                ConnectionMode.INTERNET_WEBRTC
                                            }
                                        }
                                        viewModel.setConnectionMode(defaultMode)
                                    }
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = categories.size
                                ),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("lobby_cat_${category.name.lowercase()}")
                            ) {
                                Text(
                                    text = tr(labelRes),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (isFreeForAll) {
                        val isGrowingSelected = uiState.lobbyFfaBoardChoice == FfaBoardChoice.GROWING
                        val sizeOverrideSelected = when (uiState.lobbyFfaBoardChoice) {
                            FfaBoardChoice.BLITZ_11 -> 11
                            FfaBoardChoice.CLASSIC_15 -> 15
                            FfaBoardChoice.GROWING -> null
                        }
                        when (activeCategory) {
                            LobbyCategory.THIS_DEVICE -> {
                                FfaBotsSetupPanel(
                                    botCount = ffaBotCount,
                                    onSelectBotCount = { ffaBotCount = it },
                                    aiTier = ffaAiTier,
                                    onSelectAiTier = { ffaAiTier = it },
                                    busy = uiState.freeForAllBusy,
                                    startButtonTag = "lobby_start_game_btn",
                                    onStart = {
                                        viewModel.startFreeForAllSession(
                                            botCount = ffaBotCount,
                                            aiTier = ffaAiTier,
                                            growingBoard = isGrowingSelected,
                                            boardSizeOverride = sizeOverrideSelected
                                        )
                                    }
                                )
                            }
                            LobbyCategory.SAME_ROOM_WIFI -> {
                                FreeForAllSameRoomPanel(
                                    sameRoom = uiState.ffaSameRoom,
                                    maxPlayers = ffaOnlineMaxPlayers,
                                    onSelectMaxPlayers = { ffaOnlineMaxPlayers = it },
                                    boardFormatSelector = {},
                                    showBoardFormatHeading = false,
                                    onSelectTransport = { viewModel.selectFfaSameRoomTransport(it) },
                                    onToggleWebPin = { viewModel.setFfaWebHostRequirePin(it) },
                                    onRegenerateWebPin = { viewModel.regenerateFfaWebHostPin() },
                                    onStartLanHost = {
                                        viewModel.startFfaLanHost(
                                            maxPlayers = ffaOnlineMaxPlayers,
                                            growingBoard = isGrowingSelected,
                                            boardSizeOverride = sizeOverrideSelected
                                        )
                                    },
                                    onStartLanDiscover = { viewModel.startFfaLanDiscovery() },
                                    onConnectLanHost = { host, port -> viewModel.connectFfaLanHost(host, port) },
                                    onStartLocalWebHost = {
                                        viewModel.startFfaLocalWebHost(
                                            maxPlayers = ffaOnlineMaxPlayers,
                                            growingBoard = isGrowingSelected,
                                            boardSizeOverride = sizeOverrideSelected
                                        )
                                    },
                                    onStartNearbyHost = {
                                        viewModel.startFfaNearbyHost(
                                            maxPlayers = ffaOnlineMaxPlayers,
                                            growingBoard = isGrowingSelected,
                                            boardSizeOverride = sizeOverrideSelected
                                        )
                                    },
                                    onStartNearbyDiscover = { viewModel.startFfaNearbyDiscovery() },
                                    onJoinNearbyEndpoint = { viewModel.joinFfaNearbyEndpoint(it) },
                                    onStartUsbHost = {
                                        viewModel.startFfaUsbHost(
                                            maxPlayers = ffaOnlineMaxPlayers,
                                            growingBoard = isGrowingSelected,
                                            boardSizeOverride = sizeOverrideSelected
                                        )
                                    },
                                    onConnectUsbHost = { viewModel.connectFfaUsbHost(it) },
                                    onStartMatch = { viewModel.startFfaSameRoomMatch() },
                                    onLeaveRoom = { viewModel.leaveFfaSameRoom() }
                                )
                            }
                            LobbyCategory.ONLINE -> {
                                FfaOnlineSetupPanel(
                                    boardChoice = uiState.lobbyFfaBoardChoice,
                                    onSelectBoardChoice = { viewModel.setLobbyFfaBoardChoice(it) },
                                    authenticatedUid = uiState.authenticatedUid,
                                    onlineRoom = uiState.ffaOnlineRoom,
                                    openOnlineRooms = uiState.ffaOpenRooms,
                                    onlineStatus = uiState.ffaOnlineStatus,
                                    onlineBusy = uiState.ffaOnlineBusy,
                                    onlineMaxPlayers = ffaOnlineMaxPlayers,
                                    onSelectOnlineMaxPlayers = { ffaOnlineMaxPlayers = it },
                                    joinCodeInput = ffaJoinCodeInput,
                                    onJoinCodeChange = { ffaJoinCodeInput = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(6) },
                                    onRequestSignIn = onRequestSignIn,
                                    onHostOnline = {
                                        viewModel.hostOnlineFreeForAllRoom(
                                            maxPlayers = ffaOnlineMaxPlayers,
                                            growingBoard = isGrowingSelected,
                                            boardSizeOverride = sizeOverrideSelected
                                        )
                                    },
                                    onJoinByCode = { viewModel.joinOnlineFreeForAllByCode(ffaJoinCodeInput) },
                                    onJoinOpenRoom = { viewModel.joinOnlineFreeForAllRoom(it) },
                                    onStartOnlineMatch = { viewModel.startOnlineFreeForAllMatch() },
                                    onLeaveOnlineRoom = { viewModel.leaveOnlineFreeForAllRoom() },
                                    showBoardFormatSelector = false
                                )
                            }
                        }
                    } else {
                    val subModes = when (activeCategory) {
                        LobbyCategory.THIS_DEVICE -> emptyList()
                        LobbyCategory.SAME_ROOM_WIFI -> listOf(
                            ConnectionMode.LAN_WIFI,
                            ConnectionMode.LOCAL_WEB_HOST,
                            ConnectionMode.NEARBY_OFFLINE,
                            ConnectionMode.USB_DIRECT,
                            ConnectionMode.UHF_RADIO
                        )
                        LobbyCategory.ONLINE -> listOfNotNull(
                            ConnectionMode.FIREBASE_CLOUD.takeIf { cloudAccountAvailable },
                            ConnectionMode.INTERNET_WEBRTC,
                            ConnectionMode.SMS_MMS_RCS
                        )
                    }
                    // Show the one or two usual connections; fold the rest (Tesler's law: the app
                    // picks a sensible default, and rarer transports stay one tap away).
                    val primarySubModes = subModes.filter {
                        it == ConnectionMode.LAN_WIFI || it == ConnectionMode.NEARBY_OFFLINE ||
                            it == ConnectionMode.FIREBASE_CLOUD || it == ConnectionMode.INTERNET_WEBRTC
                    }
                    val moreSubModes = subModes - primarySubModes.toSet()
                    var showMoreSubModes by rememberSaveable(activeCategory) { mutableStateOf(false) }
                    val moreExpanded = showMoreSubModes || uiState.connectionMode in moreSubModes
                    val visibleSubModes = if (moreExpanded) subModes else primarySubModes
                    if (subModes.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (mode in visibleSubModes) {
                                val selected = uiState.connectionMode == mode
                                val isCloudLocked = mode == ConnectionMode.FIREBASE_CLOUD && uiState.authenticatedUid.isBlank()
                                val modeIcon = when (mode) {
                                    ConnectionMode.FIREBASE_CLOUD -> AppIcons.CloudUpload
                                    ConnectionMode.LOCAL_WEB_HOST -> AppIcons.Language
                                    ConnectionMode.NEARBY_OFFLINE -> Icons.Default.Phone
                                    ConnectionMode.LAN_WIFI -> AppIcons.SwapHoriz
                                    ConnectionMode.USB_DIRECT -> AppIcons.SwapHoriz
                                    ConnectionMode.INTERNET_WEBRTC -> Icons.Default.Share
                                    ConnectionMode.SMS_MMS_RCS -> Icons.Default.Email
                                    ConnectionMode.UHF_RADIO -> AppIcons.Sensors
                                    ConnectionMode.PASS_AND_PLAY -> AppIcons.Groups
                                }
                                val tagText = when (mode) {
                                    ConnectionMode.LAN_WIFI -> tr(R.string.lobby_tag_same_wifi)
                                    ConnectionMode.LOCAL_WEB_HOST -> tr(R.string.lobby_tag_web_browser)
                                    ConnectionMode.NEARBY_OFFLINE -> tr(R.string.lobby_tag_no_internet)
                                    ConnectionMode.USB_DIRECT -> tr(R.string.lobby_tag_no_internet)
                                    ConnectionMode.FIREBASE_CLOUD -> tr(R.string.lobby_tag_cloud_account)
                                    ConnectionMode.INTERNET_WEBRTC -> tr(R.string.lobby_tag_no_account_live)
                                    ConnectionMode.SMS_MMS_RCS -> tr(R.string.lobby_tag_sms_rcs)
                                    ConnectionMode.UHF_RADIO -> tr(R.string.lobby_tag_uhf_radio)
                                    ConnectionMode.PASS_AND_PLAY -> ""
                                }
                                OutlinedCard(
                                    onClick = { viewModel.setConnectionMode(mode) },
                                    border = BorderStroke(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    colors = CardDefaults.outlinedCardColors(
                                        containerColor = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .testTag("lobby_mode_${mode.name.lowercase()}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = modeIcon,
                                            contentDescription = null,
                                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = AppLocalization.connectionModeLabel(res, mode),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (tagText.isNotEmpty()) {
                                                Text(
                                                    text = tagText,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (isCloudLocked) {
                                            Icon(
                                                imageVector = Icons.Default.Lock,
                                                contentDescription = tr(R.string.guest_disabled_badge),
                                                tint = MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        } else if (selected) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (moreSubModes.isNotEmpty() && uiState.connectionMode !in moreSubModes) {
                                TextButton(
                                    onClick = { showMoreSubModes = !showMoreSubModes },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics {
                                            stateDescription = res.getString(
                                                if (showMoreSubModes) R.string.section_state_expanded else R.string.section_state_collapsed
                                            )
                                        }
                                        .testTag("lobby_more_connections_toggle")
                                ) {
                                    Text(
                                        tr(if (showMoreSubModes) R.string.lobby_fewer_connections else R.string.lobby_more_connections, moreSubModes.size),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        if (showMoreSubModes) AppIcons.ExpandLess else AppIcons.ExpandMore,
                                        contentDescription = null
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        AppLocalization.connectionModeDesc(res, uiState.connectionMode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    when (uiState.connectionMode) {
                        ConnectionMode.FIREBASE_CLOUD -> {
                            FirebaseOnlineRoomPanel(
                                uiState = uiState,
                                viewModel = viewModel,
                                joinCodeInput = joinCodeInput,
                                onJoinCodeChange = { joinCodeInput = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(6) },
                                onCopyCode = { code -> clipboard.setText(AnnotatedString(code)) },
                                onShareCode = { code ->
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, res.getString(R.string.fb_room_share_text, code))
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, res.getString(R.string.fb_room_share_chooser))
                                    )
                                },
                                onResumeCloudMatch = onMatchStarted,
                                onResumeItemModeMatch = onItemModeMatchStarted,
                                onResumeGrowingBoardMatch = onGrowingBoardMatchStarted,
                                onRequestSignIn = onRequestSignIn
                            )
                        }
                        ConnectionMode.LOCAL_WEB_HOST -> {
                            ElevatedCard(
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = if (uiState.webHostRunning) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            AppIcons.Language,
                                            contentDescription = null,
                                            tint = if (uiState.webHostRunning) MaterialTheme.colorScheme.onSecondaryContainer
                                            else MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            if (uiState.webHostRunning) tr(R.string.web_server_running)
                                            else tr(R.string.web_server_host_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clickable { viewModel.setWebHostRequirePin(!uiState.webHostRequirePin) },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = tr(R.string.web_pin_toggle_title),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = tr(R.string.web_pin_toggle_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Switch(
                                            checked = uiState.webHostRequirePin,
                                            onCheckedChange = { viewModel.setWebHostRequirePin(it) },
                                            modifier = Modifier.testTag("web_host_pin_toggle")
                                        )
                                    }

                                    if (uiState.webHostRequirePin && uiState.webHostJoinPin.isNotBlank()) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = tr(R.string.web_pin_badge, uiState.webHostJoinPin),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.testTag("web_host_pin_badge")
                                                )
                                                TextButton(
                                                    onClick = { viewModel.regenerateWebHostPin() },
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("web_host_pin_regenerate")
                                                ) {
                                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(tr(R.string.web_pin_regenerate))
                                                }
                                            }
                                        }
                                    }

                                    if (!uiState.webHostRunning) {
                                        Text(
                                            tr(R.string.web_server_start_desc),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Button(
                                            onClick = { viewModel.startLocalWebHost() },
                                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 54.dp)
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                                            Spacer(Modifier.width(8.dp))
                                            Text(tr(R.string.web_server_start_btn))
                                        }
                                    } else {
                                        val basePrimaryUrl = uiState.webHostUrls.firstOrNull() ?: "http://localhost:8080"
                                        val shareablePrimaryUrl = if (uiState.webHostRequirePin && uiState.webHostJoinPin.isNotBlank()) {
                                            "$basePrimaryUrl/?pin=${uiState.webHostJoinPin}"
                                        } else {
                                            basePrimaryUrl
                                        }
                                        Text(
                                            tr(R.string.web_server_open_prompt),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        QrCodeCard(
                                            url = shareablePrimaryUrl,
                                            caption = tr(R.string.web_server_scan_qr),
                                            qrSize = 180.dp
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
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
                                        val wasmAppUrl = uiState.webHostWasmAppUrls.firstOrNull()
                                        if (uiState.networkSettings.serveWasmWebApp && uiState.wasmBundleStatus.isInstalled && wasmAppUrl != null) {
                                            Text(
                                                text = tr(R.string.wasm_host_lobby_also_available, wasmAppUrl),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        val webJoinedCount = uiState.lobbySeats.count { it.playerId.startsWith("web-") }
                                        Text(
                                            if (webJoinedCount == 0) tr(R.string.web_server_waiting)
                                            else tr(R.string.web_server_joined_count, webJoinedCount),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { clipboard.setText(AnnotatedString(shareablePrimaryUrl)) },
                                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                            ) {
                                                Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(tr(R.string.action_copy_link), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/plain"
                                                        putExtra(Intent.EXTRA_TEXT, res.getString(R.string.web_server_share_text, shareablePrimaryUrl))
                                                    }
                                                    context.startActivity(Intent.createChooser(shareIntent, res.getString(R.string.web_server_share_chooser)))
                                                },
                                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                            ) {
                                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(tr(R.string.action_share), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.stopLocalWebHost() },
                                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                                        ) {
                                            Icon(AppIcons.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(tr(R.string.web_server_stop_btn))
                                        }
                                    }
                                }
                            }
                        }
                        ConnectionMode.NEARBY_OFFLINE -> {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { viewModel.startNearbyHost() }, modifier = Modifier.defaultMinSize(minHeight = 52.dp)) { Text(tr(R.string.nearby_host_room)) }
                                OutlinedButton(onClick = { viewModel.startNearbyDiscover() }, modifier = Modifier.defaultMinSize(minHeight = 52.dp)) { Text(tr(R.string.nearby_find_game)) }
                            }
                            for ((id, name) in uiState.discoveredLocalLobbies) {
                                OutlinedButton(onClick = { viewModel.joinNearbyEndpoint(id) }, modifier = Modifier.defaultMinSize(minHeight = 52.dp)) { Text(tr(R.string.nearby_join_room, name)) }
                            }
                        }
                        ConnectionMode.LAN_WIFI -> {
                            Button(onClick = { viewModel.startLanHost() }, modifier = Modifier.defaultMinSize(minHeight = 52.dp)) { Text(tr(R.string.lan_host_game)) }
                        }
                        ConnectionMode.USB_DIRECT -> {
                            ElevatedCard(
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = tr(R.string.usb_direct_label),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = tr(R.string.usb_direct_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Button(
                                        onClick = { viewModel.startUsbDirectHost() },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lobby_usb_host_btn")
                                    ) {
                                        Text(tr(R.string.usb_direct_host_btn))
                                    }
                                    if (uiState.usbDirectIp.isNotBlank()) {
                                        Text(
                                            text = "${uiState.usbDirectIp}:${com.competitivewords.app.network.UsbDirectTransport.DEFAULT_USB_TCP_PORT}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    if (uiState.usbDirectStatus.isNotBlank()) {
                                        Text(
                                            text = uiState.usbDirectStatus,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = usbHostIpInput,
                                            onValueChange = { usbHostIpInput = it },
                                            label = { Text(tr(R.string.usb_direct_ip_hint)) },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        FilledTonalButton(
                                            onClick = { viewModel.joinUsbDirectHost(usbHostIpInput) },
                                            enabled = usbHostIpInput.isNotBlank(),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("lobby_usb_connect_btn")
                                        ) {
                                            Text(tr(R.string.usb_direct_connect_btn))
                                        }
                                    }
                                }
                            }
                        }
                        ConnectionMode.INTERNET_WEBRTC -> {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { viewModel.startInternetRoomCodeHost() }, modifier = Modifier.defaultMinSize(minHeight = 52.dp)) { Text(tr(R.string.online_create_code)) }
                                uiState.roomCode?.let {
                                    Text(
                                        tr(R.string.online_share_code, it),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = 10.dp)
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = joinCodeInput,
                                    onValueChange = { joinCodeInput = it.uppercase().take(6) },
                                    label = { Text(tr(R.string.online_enter_code)) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true
                                )
                                Button(onClick = { viewModel.joinInternetRoomCode(joinCodeInput) }, modifier = Modifier.defaultMinSize(minHeight = 52.dp)) { Text(tr(R.string.action_join)) }
                            }

                            // Progressive disclosure: hide technical manual invite codes unless expanded
                            TextButton(
                                onClick = { showManualInviteFallback = !showManualInviteFallback },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(
                                    if (showManualInviteFallback) AppIcons.ExpandLess else AppIcons.ExpandMore,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(tr(R.string.online_manual_toggle))
                            }
                            if (showManualInviteFallback) {
                                OutlinedButton(onClick = { viewModel.createZeroServerOffer() }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text(tr(R.string.online_create_invite)) }
                                uiState.zeroServerInviteToken?.let {
                                    OutlinedTextField(value = it, onValueChange = {}, label = { Text(tr(R.string.online_copy_invite)) }, maxLines = 2, modifier = Modifier.fillMaxWidth())
                                }
                                OutlinedTextField(
                                    value = zeroServerTokenInput,
                                    onValueChange = { zeroServerTokenInput = it },
                                    label = { Text(tr(R.string.online_paste_invite)) },
                                    maxLines = 2,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { viewModel.acceptZeroServerOffer(zeroServerTokenInput) }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text(tr(R.string.online_accept_invite)) }
                                    OutlinedButton(onClick = { viewModel.completeZeroServerAnswer(zeroServerTokenInput) }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text(tr(R.string.online_apply_reply)) }
                                }
                                uiState.zeroServerAnswerToken?.let {
                                    OutlinedTextField(value = it, onValueChange = {}, label = { Text(tr(R.string.online_send_reply)) }, maxLines = 2, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                        ConnectionMode.SMS_MMS_RCS -> {
                            var showImportTurnDialog by remember { mutableStateOf(false) }
                            ElevatedCard(
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Email,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            tr(R.string.sms_turn_lobby_card_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        tr(R.string.sms_turn_lobby_card_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                tr(R.string.sms_turn_auto_import_title),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                tr(R.string.sms_turn_auto_import_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Switch(
                                            checked = uiState.networkSettings.autoImportMessageTurns,
                                            onCheckedChange = { viewModel.setAutoImportMessageTurns(it) },
                                            modifier = Modifier.testTag("lobby_sms_auto_import_switch")
                                        )
                                    }
                                    ShareLinkFormatSelector(
                                        useWebRedirect = uiState.networkSettings.useWebRedirectLinks,
                                        onToggle = { viewModel.setUseWebRedirectLinks(it) },
                                        compact = true,
                                        tagPrefix = "lobby_share_link_format"
                                    )
                                    OutlinedButton(
                                        onClick = { showImportTurnDialog = true },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lobby_sms_import_turn_btn")
                                    ) {
                                        Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(tr(R.string.sms_turn_import_btn))
                                    }
                                }
                            }
                            if (showImportTurnDialog) {
                                MessageTurnImportDialog(
                                    onImport = { raw ->
                                        val isItem = com.competitivewords.app.firebase.ItemModeSessionCodec.isItemTurnCode(raw)
                                        val ok = viewModel.importMessageTurn(raw)
                                        if (ok) {
                                            if (isItem) onItemModeMatchStarted() else onMatchStarted()
                                        }
                                        ok
                                    },
                                    onDismiss = { showImportTurnDialog = false }
                                )
                            }
                        }
                        ConnectionMode.UHF_RADIO -> {
                            ElevatedCard(
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            AppIcons.Sensors,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            tr(R.string.uhf_lobby_card_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        tr(R.string.uhf_lobby_card_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterChip(
                                                selected = uiState.uhfBand == com.competitivewords.core.util.UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC,
                                                onClick = { viewModel.setUhfBand(com.competitivewords.core.util.UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC) },
                                                label = { Text(tr(R.string.uhf_band_ultrasonic), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                modifier = Modifier.weight(1f)
                                            )
                                            FilterChip(
                                                selected = uiState.uhfBand == com.competitivewords.core.util.UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK,
                                                onClick = { viewModel.setUhfBand(com.competitivewords.core.util.UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK) },
                                                label = { Text(tr(R.string.uhf_band_audible), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        FilterChip(
                                            selected = uiState.uhfBand == com.competitivewords.core.util.UhfAcousticModem.UhfBand.NARROWBAND_VOICE,
                                            onClick = { viewModel.setUhfBand(com.competitivewords.core.util.UhfAcousticModem.UhfBand.NARROWBAND_VOICE) },
                                            label = { Text(tr(R.string.uhf_band_narrowband), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { showUhfJoinDialog = true },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lobby_uhf_beacon_btn")
                                    ) {
                                        Icon(AppIcons.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(tr(R.string.uhf_lobby_beacon_btn))
                                    }
                                }
                            }
                        }
                        ConnectionMode.PASS_AND_PLAY -> Unit
                    }

                    if (showNfcJoinDialog) {
                        val invite = remember(
                            uiState.connectionMode,
                            uiState.activeFirebaseRoom?.roomCode,
                            uiState.roomCode,
                            uiState.webHostUrls,
                            uiState.activeRuleset,
                            uiState.uhfBand
                        ) { viewModel.buildJoinInviteForCurrentLobby() }
                        val code = remember(invite) { com.competitivewords.core.util.JoinInviteCodec.encode(invite) }
                        val uri = remember(code) { com.competitivewords.core.util.JoinInviteCodec.buildDeepLink(code) }
                        NfcJoinAndHandoffDialog(
                            title = tr(R.string.nfc_join_dialog_title),
                            outboundPayloadText = uri,
                            outboundDeepLinkUri = uri,
                            onPayloadReceived = { payload ->
                                val route = viewModel.applyJoinInvitePayload(payload)
                                when (route) {
                                    "match" -> onMatchStarted()
                                    "item_mode" -> onItemModeMatchStarted()
                                    "growing_board" -> onGrowingBoardMatchStarted()
                                }
                                route != null
                            },
                            onDismiss = { showNfcJoinDialog = false }
                        )
                    }

                    if (showUhfJoinDialog) {
                        val invite = remember(
                            uiState.connectionMode,
                            uiState.activeFirebaseRoom?.roomCode,
                            uiState.roomCode,
                            uiState.webHostUrls,
                            uiState.activeRuleset,
                            uiState.uhfBand
                        ) { viewModel.buildJoinInviteForCurrentLobby() }
                        UhfJoinDialog(
                            selectedBand = uiState.uhfBand,
                            onSelectBand = { viewModel.setUhfBand(it) },
                            outboundInvite = invite,
                            onInviteReceived = { decoded ->
                                val route = viewModel.applyJoinInvite(decoded)
                                when (route) {
                                    "match" -> onMatchStarted()
                                    "item_mode" -> onItemModeMatchStarted()
                                    "growing_board" -> onGrowingBoardMatchStarted()
                                }
                            },
                            onTurnBytesReceived = { bytes ->
                                val isItemBytes = com.competitivewords.app.firebase.ItemModeSessionCodec.decodeCompactBytes(bytes) != null
                                val isGbBytes = com.competitivewords.app.firebase.GrowingBoardSessionCodec.decodeCompactBytes(bytes) != null
                                val imported = viewModel.importUhfTurnBytes(bytes)
                                if (imported) {
                                    when {
                                        isItemBytes -> onItemModeMatchStarted()
                                        isGbBytes -> onGrowingBoardMatchStarted()
                                        else -> onMatchStarted()
                                    }
                                }
                                imported
                            },
                            onDismiss = { showUhfJoinDialog = false }
                        )
                    }

                    if (showQrJoinDisplayDialog) {
                        val invite = remember(
                            uiState.connectionMode,
                            uiState.activeFirebaseRoom?.roomCode,
                            uiState.roomCode,
                            uiState.webHostUrls,
                            uiState.usbDirectIp,
                            uiState.activeRuleset,
                            uiState.uhfBand
                        ) { viewModel.buildJoinInviteForCurrentLobby() }
                        val qrPayload = remember(invite) {
                            com.competitivewords.core.util.JoinInviteCodec.encode(invite)
                        }
                        QrCodeDisplayDialog(
                            title = tr(R.string.qr_join_dialog_title),
                            subtitle = tr(R.string.qr_join_dialog_subtitle),
                            payload = qrPayload,
                            onScanAnother = {
                                showQrJoinDisplayDialog = false
                                showQrJoinScanDialog = true
                            },
                            onDismiss = { showQrJoinDisplayDialog = false }
                        )
                    }

                    if (showQrJoinScanDialog) {
                        QrScannerDialog(
                            title = tr(R.string.qr_scan_dialog_title),
                            subtitle = tr(R.string.qr_scan_dialog_subtitle),
                            onScanned = { scanned ->
                                showQrJoinScanDialog = false
                                val route = viewModel.applyJoinInvitePayload(scanned)
                                when (route) {
                                    "match" -> onMatchStarted()
                                    "item_mode" -> onItemModeMatchStarted()
                                    "growing_board" -> onGrowingBoardMatchStarted()
                                }
                            },
                            onDismiss = { showQrJoinScanDialog = false }
                        )
                    }

                    if (showResumeTransferDialog) {
                        ResumeFromTransferDialog(
                            onPickNfc = { showNfcJoinDialog = true },
                            onPickAudio = { showUhfJoinDialog = true },
                            onPickQr = { showQrJoinScanDialog = true },
                            onPickMessageCode = { showResumeMsgImportDialog = true },
                            onDismiss = { showResumeTransferDialog = false }
                        )
                    }

                    if (showResumeMsgImportDialog) {
                        MessageTurnImportDialog(
                            onImport = { raw ->
                                val isItem = com.competitivewords.app.firebase.ItemModeSessionCodec.isItemTurnCode(raw)
                                val isGb = com.competitivewords.app.firebase.GrowingBoardSessionCodec.isGrowingBoardTurnCode(raw)
                                val ok = viewModel.importMessageTurn(raw)
                                if (ok) {
                                    when {
                                        isItem -> onItemModeMatchStarted()
                                        isGb -> onGrowingBoardMatchStarted()
                                        else -> onMatchStarted()
                                    }
                                }
                                ok
                            },
                            onDismiss = { showResumeMsgImportDialog = false }
                        )
                    }

                    if (uiState.connectionMode != ConnectionMode.FIREBASE_CLOUD) {
                    val isSameRoomMode = uiState.connectionMode == ConnectionMode.LAN_WIFI ||
                        uiState.connectionMode == ConnectionMode.LOCAL_WEB_HOST ||
                        uiState.connectionMode == ConnectionMode.NEARBY_OFFLINE ||
                        uiState.connectionMode == ConnectionMode.USB_DIRECT ||
                        uiState.connectionMode == ConnectionMode.UHF_RADIO
                    val isRemoteMode = uiState.connectionMode == ConnectionMode.INTERNET_WEBRTC ||
                        uiState.connectionMode == ConnectionMode.SMS_MMS_RCS
                    val isMultiDeviceMode = isSameRoomMode || isRemoteMode
                    val humanCount = uiState.lobbySeats.count { it.kind == PlayerKind.HUMAN }
                    val needsMoreHumans = isMultiDeviceMode && humanCount < 2

                    HorizontalDivider()

                    Text(tr(R.string.lobby_players_count, uiState.lobbySeats.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    for (seat in uiState.lobbySeats) {
                        val isAi = seat.kind == PlayerKind.AI
                        val isWeb = seat.playerId.startsWith("web-")
                        val isExplicitLocal = seat.playerId.startsWith("local-human-")
                        val isExplicitNearby = seat.playerId.startsWith("nearby-human-")
                        val isExplicitRemote = seat.playerId.startsWith("remote-human-")
                        val isManualHuman = !isAi && !isWeb && seat.seatIndex >= 1 &&
                            (isExplicitLocal || isExplicitNearby || isExplicitRemote)
                        val roleBadgeLabel: String? = when {
                            isAi -> null
                            seat.seatIndex == 0 -> tr(R.string.lobby_badge_local_you)
                            isWeb -> tr(R.string.lobby_badge_nearby_web)
                            isExplicitNearby -> tr(R.string.lobby_badge_nearby_device)
                            isExplicitRemote -> tr(R.string.lobby_badge_remote_device)
                            isExplicitLocal -> tr(R.string.lobby_badge_local_device)
                            isSameRoomMode -> tr(R.string.lobby_badge_nearby_connected)
                            isRemoteMode -> tr(R.string.lobby_badge_remote_connected)
                            else -> tr(R.string.lobby_badge_local_device)
                        }
                        val isOtherDeviceSeat = !isAi && seat.seatIndex >= 1 && !isExplicitLocal
                        OutlinedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isAi) Modifier.clickable { editingAiSeat = seat } else Modifier)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(tr(R.string.lobby_seat_title, seat.seatIndex + 1, seat.displayName), fontWeight = FontWeight.Bold)
                                    if (isAi) {
                                        val styleTag = if (seat.aiStyle != AiStyle.BALANCED) {
                                            " • ${AppLocalization.aiStyleName(res, seat.aiStyle)}"
                                        } else ""
                                        val levelTag = "${AppLocalization.aiLevelLabel(res, seat.aiTier ?: 5)}$styleTag"
                                        Text(
                                            tr(R.string.lobby_ai_customize_hint, levelTag),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else if (roleBadgeLabel != null) {
                                        Surface(
                                            color = when {
                                                seat.seatIndex == 0 -> MaterialTheme.colorScheme.secondaryContainer
                                                isOtherDeviceSeat -> MaterialTheme.colorScheme.tertiaryContainer
                                                else -> MaterialTheme.colorScheme.surfaceVariant
                                            },
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = roleBadgeLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = when {
                                                    seat.seatIndex == 0 -> MaterialTheme.colorScheme.onSecondaryContainer
                                                    isOtherDeviceSeat -> MaterialTheme.colorScheme.onTertiaryContainer
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isMultiDeviceMode && isManualHuman) {
                                        IconButton(
                                            onClick = {
                                                val targetPrefix = when {
                                                    isExplicitLocal && isSameRoomMode -> "nearby-human-"
                                                    isExplicitLocal && isRemoteMode -> "remote-human-"
                                                    else -> "local-human-"
                                                }
                                                val updated = uiState.lobbySeats.map { s ->
                                                    if (s.seatIndex == seat.seatIndex) {
                                                        s.copy(playerId = "$targetPrefix${s.seatIndex}")
                                                    } else s
                                                }
                                                viewModel.updateLobbySeats(updated)
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("lobby_toggle_seat_scope_${seat.seatIndex}")
                                        ) {
                                            Icon(
                                                AppIcons.SwapHoriz,
                                                contentDescription = tr(R.string.lobby_a11y_toggle_seat_scope)
                                            )
                                        }
                                    }
                                    if (isAi) {
                                        IconButton(onClick = { editingAiSeat = seat }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Default.Edit, tr(R.string.lobby_a11y_edit_ai, seat.displayName))
                                        }
                                    }
                                    if (seat.seatIndex >= 1) {
                                        IconButton(onClick = { viewModel.removeSeat(seat.seatIndex) }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Default.Delete, tr(R.string.lobby_a11y_remove_player, seat.seatIndex + 1))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (uiState.lobbySeats.size < 4) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isSameRoomMode) {
                                FilledTonalButton(
                                    onClick = {
                                        val idx = uiState.lobbySeats.size
                                        viewModel.updateLobbySeats(
                                            uiState.lobbySeats + PlayerSeat(
                                                idx,
                                                "nearby-human-$idx",
                                                res.getString(R.string.label_player_number, idx + 1),
                                                PlayerKind.HUMAN
                                            )
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 52.dp)
                                        .testTag("lobby_add_nearby_player_btn")
                                ) {
                                    Icon(AppIcons.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.lobby_add_nearby_person))
                                }
                            } else if (isRemoteMode) {
                                FilledTonalButton(
                                    onClick = {
                                        val idx = uiState.lobbySeats.size
                                        viewModel.updateLobbySeats(
                                            uiState.lobbySeats + PlayerSeat(
                                                idx,
                                                "remote-human-$idx",
                                                res.getString(R.string.label_player_number, idx + 1),
                                                PlayerKind.HUMAN
                                            )
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 52.dp)
                                        .testTag("lobby_add_remote_player_btn")
                                ) {
                                    Icon(AppIcons.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.lobby_add_remote_person))
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val idx = uiState.lobbySeats.size
                                    viewModel.updateLobbySeats(
                                        uiState.lobbySeats + PlayerSeat(
                                            idx,
                                            "local-human-$idx",
                                            res.getString(R.string.label_player_number, idx + 1),
                                            PlayerKind.HUMAN
                                        )
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 52.dp)
                                    .testTag("lobby_add_local_player_btn")
                            ) {
                                Icon(AppIcons.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.lobby_add_local_person))
                            }
                            OutlinedButton(
                                onClick = {
                                    val idx = uiState.lobbySeats.size
                                    val tier = (idx * 3 + 2).coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
                                    viewModel.updateLobbySeats(
                                        uiState.lobbySeats + PlayerSeat(
                                            idx,
                                            "ai-$idx",
                                            AppLocalization.computerSeatName(res, tier),
                                            PlayerKind.AI,
                                            aiTier = tier,
                                            aiRunnerPeerId = uiState.profile.publicKeyHex
                                        )
                                    )
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                            ) {
                                Icon(AppIcons.SmartToy, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.lobby_add_computer))
                            }
                        }
                    }

                    if (uiState.lobbySeats.size < 2) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                tr(R.string.lobby_min_players_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    } else if (needsMoreHumans) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.testTag("lobby_min_humans_warning")
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                tr(
                                    if (isSameRoomMode) R.string.lobby_same_room_min_humans_warning
                                    else R.string.lobby_remote_min_humans_warning
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    uiState.statusMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

                    Button(
                        onClick = {
                            when (uiState.lobbyGameVariant) {
                                LobbyGameVariant.ITEM_MODE -> {
                                    viewModel.startLobbyItemModeMatch()
                                    onItemModeMatchStarted()
                                }
                                LobbyGameVariant.GROWING_BOARD -> {
                                    viewModel.startLobbyGrowingBoardMatch()
                                    onGrowingBoardMatchStarted()
                                }
                                LobbyGameVariant.SHIFTY, LobbyGameVariant.STANDARD -> {
                                    if (viewModel.isAtSavedMatchCapacity()) {
                                        showCapacityWarning = true
                                    } else {
                                        if (viewModel.startLobbyMatch()) onMatchStarted()
                                    }
                                }
                                LobbyGameVariant.FREE_FOR_ALL,
                                LobbyGameVariant.TERRITORY,
                                LobbyGameVariant.DRAFT,
                                LobbyGameVariant.BOMB_SQUARES,
                                LobbyGameVariant.COOP_CROSSWORD,
                                LobbyGameVariant.KING_OF_THE_HILL,
                                LobbyGameVariant.THEME_MODE -> Unit
                            }
                        },
                        enabled = uiState.lobbySeats.size in 2..4 && !needsMoreHumans,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .testTag("lobby_start_game_btn")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.lobby_start_game))
                    }
                    } // end non-Firebase local lobby controls
                    } // end else (!isFreeForAll)
                    } // end else (!isSpecialMode)
                }
            }
        }
    }

    if (showCapacityWarning) {
        SavedGamesFullDialog(
            savedMatches = uiState.savedMatches,
            localPlayerId = uiState.profile.publicKeyHex,
            onEvictAndContinue = { evictId ->
                if (!viewModel.abandonSavedMatch(evictId)) {
                    // Still full: keep the dialog open so the player can retry or pick another game.
                    Toast.makeText(context, res.getString(R.string.saved_game_delete_failed), Toast.LENGTH_SHORT).show()
                    return@SavedGamesFullDialog
                }
                showCapacityWarning = false
                when (uiState.lobbyGameVariant) {
                    LobbyGameVariant.ITEM_MODE -> {
                        viewModel.startLobbyItemModeMatch()
                        onItemModeMatchStarted()
                    }
                    LobbyGameVariant.GROWING_BOARD -> {
                        viewModel.startLobbyGrowingBoardMatch()
                        onGrowingBoardMatchStarted()
                    }
                    LobbyGameVariant.SHIFTY, LobbyGameVariant.STANDARD -> {
                        if (viewModel.startLobbyMatch()) onMatchStarted()
                    }
                    LobbyGameVariant.FREE_FOR_ALL,
                    LobbyGameVariant.TERRITORY,
                    LobbyGameVariant.DRAFT,
                    LobbyGameVariant.BOMB_SQUARES,
                    LobbyGameVariant.COOP_CROSSWORD,
                    LobbyGameVariant.KING_OF_THE_HILL,
                    LobbyGameVariant.THEME_MODE -> Unit
                }
            },
            onDismiss = { showCapacityWarning = false }
        )
    }

    // Edit Computer Player Bottom Sheet (with tactile − / + steppers and playstyle buttons)
    editingAiSeat?.let { seat ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var tier by remember(seat.seatIndex) { mutableIntStateOf(seat.aiTier ?: 5) }
        var style by remember(seat.seatIndex) { mutableStateOf(seat.aiStyle) }
        var aiName by remember(seat.seatIndex) { mutableStateOf(seat.displayName) }
        var customNameEdited by remember(seat.seatIndex) { mutableStateOf(false) }

        fun applyTier(nextTier: Int) {
            val clamped = nextTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
            tier = clamped
            if (!customNameEdited) {
                aiName = AppLocalization.computerSeatName(res, clamped)
            }
        }

        val currentLabel = AppLocalization.aiLevelLabel(res, tier)
        val currentSummary = AppLocalization.aiLevelSummary(res, tier)

        ModalBottomSheet(
            onDismissRequest = { editingAiSeat = null },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    tr(R.string.ai_dialog_title, seat.seatIndex + 1),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = aiName,
                        onValueChange = { raw ->
                            val clean = raw.replace("\r", "").replace("\n", "")
                            aiName = clean
                            customNameEdited = clean.isNotBlank()
                        },
                        label = { Text(tr(R.string.ai_dialog_name_label)) },
                        singleLine = true,
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(tr(R.string.ai_dialog_difficulty_heading), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalIconButton(
                            onClick = { applyTier(tier - 1) },
                            enabled = tier > AiDifficulty.MIN_LEVEL,
                            modifier = Modifier.size(48.dp)
                        ) { Icon(AppIcons.Remove, tr(R.string.ai_dialog_make_easier)) }
                        Text(
                            currentLabel,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                        FilledTonalIconButton(
                            onClick = { applyTier(tier + 1) },
                            enabled = tier < AiDifficulty.MAX_LEVEL,
                            modifier = Modifier.size(48.dp)
                        ) { Icon(Icons.Default.Add, tr(R.string.ai_dialog_make_harder)) }
                    }
                    Slider(
                        value = tier.toFloat(),
                        onValueChange = { applyTier(it.roundToInt()) },
                        valueRange = AiDifficulty.MIN_LEVEL.toFloat()..AiDifficulty.MAX_LEVEL.toFloat(),
                        steps = AiDifficulty.MAX_LEVEL - AiDifficulty.MIN_LEVEL - 1
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            currentSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }

                    HorizontalDivider()

                    Text(tr(R.string.ai_dialog_playstyle_heading), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    val styleRows = listOf(
                        listOf(AiStyle.BALANCED, AiStyle.AGGRESSIVE),
                        listOf(AiStyle.DEFENSIVE, AiStyle.WORDSMITH)
                    )
                    for (row in styleRows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (option in row) {
                                val selected = style == option
                                val optionLabel = AppLocalization.aiStyleName(res, option)
                                if (selected) {
                                    FilledTonalButton(
                                        onClick = { style = option },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(optionLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { style = option },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text(optionLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        AppLocalization.aiStyleSummary(res, style),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { editingAiSeat = null },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 52.dp)
                    ) { Text(tr(R.string.action_cancel)) }
                    Button(
                        onClick = {
                            viewModel.updateAiSeat(seat.seatIndex, aiName, tier, style)
                            editingAiSeat = null
                        },
                        modifier = Modifier
                            .weight(1.4f)
                            .defaultMinSize(minHeight = 52.dp)
                            .testTag("save_ai_seat_button")
                    ) { Text(tr(R.string.action_save)) }
                }
            }
        }
    }

    if (showMultiplayerGuide) {
        MultiplayerImplicationsDialog(
            highlightMode = uiState.connectionMode,
            onDismiss = { showMultiplayerGuide = false }
        )
    }
}

private enum class LobbyCategory {
    THIS_DEVICE,
    SAME_ROOM_WIFI,
    ONLINE
}

/**
 * Explains the browser's certificate warning and shows the fingerprint guests can compare with their
 * browser's certificate details, so they know they reached this phone.
 */
@Composable
internal fun WebHostCertificateNote(fingerprint: String?) {
    if (fingerprint.isNullOrBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(tr(R.string.web_host_cert_note), style = MaterialTheme.typography.bodySmall)
        Text(
            fingerprint,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
        )
    }
}
