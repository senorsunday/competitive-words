package com.competitivewords.app.ui

import android.widget.Toast
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.data.ActiveMatchSnapshot
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.AccessibilityPreset
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.engine.DailyChallengeGenerator
import com.competitivewords.core.engine.RulesetPresets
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
fun HomeScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onStartQuickPlay: () -> Unit,
    onQuickPlayVsComputer: (aiTier: Int) -> Unit,
    onOpenLobby: () -> Unit,
    onOpenRulesetEditor: () -> Unit,
    onResumeMatch: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenAchievements: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenWordLookup: () -> Unit,
    onOpenPractice: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenDuplicate: () -> Unit,
    onOpenGrowingBoard: () -> Unit = {},
    onOpenFreeForAll: () -> Unit = {},
    onOpenItemMode: () -> Unit = {},
    onOpenShiftyMode: () -> Unit = {},
    onOpenDailyPuzzle: () -> Unit = {},
    onOpenDailyGridlock: () -> Unit = {},
    onOpenDailyBridge: () -> Unit = {},
    onOpenDailyBoardClear: () -> Unit = {},
    onOpenClearBag: () -> Unit = {},
    onOpenSpeedBlitz: () -> Unit = {},
    onOpenSpecialMode: (com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind?) -> Unit = {},
    onResumeSpecialMode: () -> Unit = {},
    onOpenFinishedMatch: (matchId: String) -> Unit,
    onReplaySameTiles: (MatchHistoryEntry) -> Unit = {},
    onOpenLexicons: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestSignIn: () -> Unit = {}
) {
    val res = LocalAppResources.current
    val context = LocalContext.current
    var pendingDeleteRuleset by remember { mutableStateOf<Ruleset?>(null) }
    var showQuickPlayCustomizeDialog by remember { mutableStateOf(false) }
    var pendingAbandonMatch by remember { mutableStateOf<ActiveMatchSnapshot?>(null) }
    var pendingCapacityAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showAllSavedMatches by rememberSaveable { mutableStateOf(false) }
    var showAllRulesets by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0=Play, 1=Daily, 2=You
    var showNewGameSheet by rememberSaveable { mutableStateOf(false) }
    val isGuestMode = uiState.authenticatedUid.isBlank()
    val savedMatches = uiState.savedMatches
    val localPlayerId = uiState.profile.publicKeyHex
    val currentAiTier = uiState.quickPlaySettings.aiTier
    val highContrast = uiState.accessibilitySettings.highContrast
    val tileTheme = uiState.accessibilitySettings.tileTheme

    fun launchNewGame(action: () -> Unit) {
        if (viewModel.isAtSavedMatchCapacity()) {
            pendingCapacityAction = action
        } else {
            action()
        }
    }

    @Composable
    fun HeroPlaySection() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (isGuestMode && LocalCloudAccountAvailable.current) {
                GuestDisabledFeaturesCard(
                    onRequestSignIn = onRequestSignIn,
                    testTagPrefix = "home"
                )
            }
            // Async Cloud Multiplayer Games ("Play at Your Own Pace" — Your Turn pinned first)
            if (uiState.authenticatedUid.isNotBlank() && uiState.myFirebaseRooms.isNotEmpty()) {
                val myUid = uiState.authenticatedUid
                val cloudRooms = uiState.myFirebaseRooms.take(4)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                AppIcons.CloudUpload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                tr(R.string.fb_room_my_rooms_heading),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                        }
                        TextButton(
                            onClick = onOpenLobby,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(tr(R.string.fb_room_rejoin_btn))
                        }
                    }

                    cloudRooms.forEach { room ->
                        val isYourTurn = room.status == RoomStatus.IN_PROGRESS && room.activeTurnUid == myUid
                        val isFinished = room.status == RoomStatus.FINISHED
                        val isInProgress = room.status == RoomStatus.IN_PROGRESS
                        val containerColor = when {
                            isYourTurn -> MaterialTheme.colorScheme.tertiaryContainer
                            isInProgress -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                        val onContainer = when {
                            isYourTurn -> MaterialTheme.colorScheme.onTertiaryContainer
                            isInProgress -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val badgeBg = when {
                            isYourTurn -> MaterialTheme.colorScheme.tertiary
                            isFinished -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
                        }
                        val badgeFg = when {
                            isYourTurn -> MaterialTheme.colorScheme.onTertiary
                            isFinished -> MaterialTheme.colorScheme.onSecondary
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                        val badgeText = when {
                            isYourTurn -> tr(R.string.saved_games_your_turn)
                            isInProgress -> tr(R.string.saved_games_waiting_turn)
                            isFinished -> tr(R.string.match_btn_rematch)
                            else -> tr(R.string.fb_room_rejoin_btn)
                        }
                        val subtitleLine = room.scoresSummary.ifBlank {
                            room.members.joinToString(" • ") { it.displayName }
                        }
                        ElevatedCard(
                            colors = CardDefaults.elevatedCardColors(containerColor = containerColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_room_card_${room.roomCode}")
                                .clickable {
                                    viewModel.resumeFirebaseCloudRoom(
                                        roomId = room.id,
                                        onReadyForMatch = onResumeMatch,
                                        onOpenWaitingLobby = onOpenLobby,
                                        onReadyForItemMode = onOpenItemMode,
                                        onReadyForGrowingBoard = onOpenGrowingBoard,
                                        onFailed = { showLongToast(context, it) }
                                    )
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            color = badgeBg,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = badgeText,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = badgeFg,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "#${room.roomCode}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (room.turnNumber > 0) {
                                            Text(
                                                text = tr(R.string.saved_games_turn_label, room.turnNumber),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = onContainer.copy(alpha = 0.85f),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    Text(
                                        text = room.rulesetName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = onContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (subtitleLine.isNotBlank()) {
                                        Text(
                                            text = subtitleLine,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = onContainer.copy(alpha = 0.9f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        viewModel.resumeFirebaseCloudRoom(
                                            roomId = room.id,
                                            onReadyForMatch = onResumeMatch,
                                            onOpenWaitingLobby = onOpenLobby,
                                            onReadyForItemMode = onOpenItemMode,
                                            onReadyForGrowingBoard = onOpenGrowingBoard,
                                            onFailed = { showLongToast(context, it) }
                                        )
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isFinished) Icons.Default.Refresh else Icons.Default.PlayArrow,
                                        contentDescription = badgeText
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // One primary action (Von Restorff): New game opens a sheet with skill, mode and rules.
            // The tabletop banner art stays on top so Home keeps its look.
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                HomeHeroBannerHeader(
                    displayName = uiState.profile.displayName,
                    activeRulesetName = uiState.activeRuleset.name,
                    tileTheme = tileTheme
                )
                Box(Modifier.padding(12.dp)) {
                    Button(
                        onClick = { showNewGameSheet = true },
                        shape = RoundedCornerShape(20.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 72.dp)
                            .testTag("home_new_game_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                tr(R.string.home_new_game),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                quickPlaySummaryText(uiState, viewModel),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Multiplayer and bots: named like the screen it opens.
            ModeLauncherCard(
                icon = AppIcons.Groups,
                title = tr(R.string.home_play_friends_title),
                subtitle = tr(R.string.home_play_friends_sub),
                accentColor = MaterialTheme.colorScheme.primary,
                onAccentColor = MaterialTheme.colorScheme.onPrimary,
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                highContrast = highContrast,
                testTag = "home_multiplayer_card",
                onClick = onOpenLobby
            )

            // Continue: every game you can pick up again, whatever its mode, one tap from Home. It sits below
            // the main actions because the list can keep growing.
            // Standard games come first (human opponents pinned), then saved Growing Boards and
            // any Item Mode or Free-for-All game still open in this session.
            val otherResumables = buildList {
                uiState.savedGrowingBoardSlots.forEach { slot ->
                    val modeLabel = when (slot.mode) {
                        com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.SOLO -> tr(R.string.gb_mode_solo_title)
                        com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE -> tr(R.string.gb_mode_coop_title)
                        com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE -> tr(R.string.gb_mode_comp_title)
                    }
                    add(
                        HomeResumable(
                            key = "gb_${slot.slotKey}",
                            icon = AppIcons.TrendingUp,
                            title = "${tr(R.string.gb_home_title)} · $modeLabel",
                            subtitle = "${slot.boardSize}×${slot.boardSize} · ${tr(R.string.gb_hud_score, slot.scoreSummary)} · ${tr(R.string.saved_games_turn_label, slot.turnNumber)}",
                            onResume = {
                                viewModel.resumeGrowingBoardSlot(slot.slotKey)
                                onOpenGrowingBoard()
                            }
                        )
                    )
                }
                uiState.itemModeSession?.takeIf { !it.isFinished }?.let { session ->
                    add(
                        HomeResumable(
                            key = "item",
                            icon = AppIcons.AutoAwesome,
                            title = tr(R.string.item_home_title),
                            subtitle = tr(R.string.saved_games_turn_label, session.turnNumber),
                            onResume = onOpenItemMode
                        )
                    )
                }
                uiState.freeForAllSession?.takeIf { !it.isFinished }?.let { session ->
                    add(
                        HomeResumable(
                            key = "ffa",
                            icon = AppIcons.Bolt,
                            title = tr(R.string.ffa_home_title),
                            subtitle = tr(R.string.gb_hud_score, session.totalCombinedScore()),
                            onResume = onOpenFreeForAll
                        )
                    )
                }
                uiState.setAsideGames.forEach { game ->
                    val turnOrScore = when (game) {
                        is SetAsideGame.ItemMode -> tr(R.string.saved_games_turn_label, game.session.turnNumber)
                        is SetAsideGame.FreeForAll -> tr(R.string.gb_hud_score, game.session.totalCombinedScore())
                        is SetAsideGame.SpecialMode -> tr(R.string.saved_games_turn_label, game.session.matchState.turnNumber)
                    }
                    add(
                        HomeResumable(
                            key = "aside_${game.sessionId}",
                            icon = when (game) {
                                is SetAsideGame.ItemMode -> AppIcons.AutoAwesome
                                is SetAsideGame.FreeForAll -> AppIcons.Bolt
                                is SetAsideGame.SpecialMode -> AppIcons.PlayCircle
                            },
                            title = when (game) {
                                is SetAsideGame.ItemMode -> tr(R.string.item_home_title)
                                is SetAsideGame.FreeForAll -> tr(R.string.ffa_home_title)
                                is SetAsideGame.SpecialMode -> tr(LabsModes.first { it.first == game.session.modeKind }.second)
                            },
                            subtitle = turnOrScore,
                            onResume = {
                                viewModel.resumeSetAsideGame(game.sessionId)
                                when (game) {
                                    is SetAsideGame.ItemMode -> onOpenItemMode()
                                    is SetAsideGame.FreeForAll -> onOpenFreeForAll()
                                    is SetAsideGame.SpecialMode -> onResumeSpecialMode()
                                }
                            }
                        )
                    )
                }
                uiState.duplicateSession?.takeIf { uiState.hasDuplicateToContinue() }?.let { session ->
                    add(
                        HomeResumable(
                            key = "duplicate",
                            icon = AppIcons.EmojiEvents,
                            title = tr(R.string.dup_screen_title),
                            subtitle = tr(R.string.dup_round_label, session.roundNumber),
                            onResume = onOpenDuplicate
                        )
                    )
                }
                uiState.clearBagSession?.takeIf { uiState.hasClearBagToContinue() }?.let { session ->
                    add(
                        HomeResumable(
                            key = "clear_bag",
                            icon = AppIcons.Style,
                            title = tr(R.string.clear_bag_title),
                            subtitle = tr(R.string.clear_bag_score_line, session.totalScore, session.turnsTaken),
                            onResume = onOpenClearBag
                        )
                    )
                }
                uiState.speedBlitzSession?.takeIf { uiState.hasSpeedBlitzToContinue() }?.let { session ->
                    add(
                        HomeResumable(
                            key = "speed_blitz",
                            icon = AppIcons.Timer,
                            title = tr(R.string.blitz_title),
                            subtitle = tr(R.string.blitz_score_line, session.score, session.wordsPlayed.size),
                            onResume = onOpenSpeedBlitz
                        )
                    )
                }
            }
            // Multi-Slot In-Progress Games Discovery Section (Issue #56 — Human multiplayer pinned first)
            if (savedMatches.isNotEmpty() || otherResumables.isNotEmpty()) {
                val humanCount = savedMatches.count { it.hasHumanOpponent(localPlayerId) }
                val visibleMatches = if (showAllSavedMatches || savedMatches.size <= 3) {
                    savedMatches
                } else {
                    savedMatches.take(maxOf(3, humanCount))
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                AppIcons.PlayCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                tr(R.string.saved_games_section_title, savedMatches.size + otherResumables.size),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                        }
                        if (savedMatches.isNotEmpty()) Surface(
                            color = if (savedMatches.size >= LocalStorageRepository.MAX_SAVED_IN_PROGRESS_MATCHES) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                "${savedMatches.size}/${LocalStorageRepository.MAX_SAVED_IN_PROGRESS_MATCHES}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (savedMatches.size >= LocalStorageRepository.MAX_SAVED_IN_PROGRESS_MATCHES) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    visibleMatches.forEach { snap ->
                        val isHumanGame = snap.hasHumanOpponent(localPlayerId)
                        val isYourTurn = snap.isLocalPlayersTurn(localPlayerId)
                        val scoresLine = snap.state.seats.joinToString(" • ") { s ->
                            "${s.displayName}: ${snap.state.scores[s.seatIndex] ?: 0}"
                        }
                        val langBadge = snap.state.ruleset.languageCodes.joinToString("/") { it.uppercase() }
                        val connMode = runCatching { ConnectionMode.valueOf(snap.connectionModeName) }.getOrNull()
                        ElevatedCard(
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = if (isHumanGame) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (viewModel.resumeSavedMatch(snap.state.matchId)) {
                                        onResumeMatch()
                                    }
                                }
                        ) {
                            val onContainer = if (isHumanGame) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            color = if (isHumanGame) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = if (isHumanGame) tr(R.string.saved_games_human_badge) else tr(R.string.saved_games_bot_badge),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isHumanGame) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Surface(
                                            color = if (isYourTurn) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = if (isYourTurn) tr(R.string.saved_games_your_turn) else tr(R.string.saved_games_waiting_turn),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isYourTurn) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (isHumanGame && connMode != null) {
                                            Text(
                                                text = AppLocalization.connectionModeLabel(res, connMode),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = onContainer.copy(alpha = 0.85f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        "${snap.state.ruleset.name} ($langBadge) • ${tr(R.string.saved_games_turn_label, snap.state.turnNumber)}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = onContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        scoresLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = onContainer.copy(alpha = 0.9f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        if (viewModel.resumeSavedMatch(snap.state.matchId)) {
                                            onResumeMatch()
                                        }
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = tr(R.string.home_continue_game)
                                    )
                                }
                                IconButton(
                                    onClick = { pendingAbandonMatch = snap },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = tr(R.string.saved_games_abandon_cd),
                                        tint = onContainer.copy(alpha = 0.8f)
                                    )
                                }
                            }
                        }
                    }

                    otherResumables.forEach { game -> HomeResumableRow(game) }

                    if (savedMatches.size > maxOf(3, humanCount)) {
                        TextButton(
                            onClick = { showAllSavedMatches = !showAllSavedMatches },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (showAllSavedMatches) tr(R.string.saved_games_show_fewer)
                                else tr(R.string.saved_games_show_all, savedMatches.size)
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun CompeteDailySection() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Daily Seeded Solo Challenge, Daily One-Move Puzzle, 1-Player Solitaire & Duplicate Mode Card
            val todayIso = remember { java.time.LocalDate.now().toString() }
            val dailyDoneToday = uiState.dailyProgress.isDateCompleted(todayIso)
            val dailyLang = uiState.activeRuleset.languageCodes.firstOrNull() ?: "en"
            val todayTheme = remember(todayIso, dailyLang) {
                DailyChallengeGenerator.themeForDate(
                    isoDate = todayIso,
                    seed = DailyChallengeGenerator.seedForDate(todayIso, dailyLang)
                )
            }
            val todayThemeLabel = AppLocalization.dailyThemeLabel(res, todayTheme)
            val todayPuzzleStars = uiState.dailyProgress.puzzleStarsFor(todayIso)
            val todayPuzzleBest = uiState.dailyProgress.puzzleBestScoreFor(todayIso)
            val todayGridlockBestEntry = com.competitivewords.core.engine.GridlockEngine.GridSizePreset.entries
                .map { preset ->
                    val key = com.competitivewords.core.engine.GridlockEngine.storageKeyFor(
                        todayIso,
                        preset,
                        resolveGridlockLanguage(uiState.installedLexicons, dailyLang)
                    )
                    Triple(
                        uiState.dailyProgress.gridlockStarsFor(key),
                        uiState.dailyProgress.gridlockBestScoreFor(key),
                        uiState.dailyProgress.gridlockBestWordsFor(key)
                    )
                }
                .maxWithOrNull(compareBy<Triple<Int, Int, Int>> { it.first }.thenBy { it.second })
            val todayGridlockStars = todayGridlockBestEntry?.first ?: 0
            val todayGridlockBestScore = todayGridlockBestEntry?.second ?: 0
            val todayGridlockBestWords = todayGridlockBestEntry?.third ?: 0
            val todayBridgeStars = uiState.dailyProgress.bridgeStarsFor(todayIso)
            val todayBridgeBest = uiState.dailyProgress.bridgeBestScoreFor(todayIso)
            val todayBoardClearStars = uiState.dailyProgress.boardClearStarsFor(todayIso)
            val todayBoardClearBest = uiState.dailyProgress.boardClearBestScoreFor(todayIso)
            val clearBagBestTurns = uiState.dailyProgress.clearBagBestTurns
            val clearBagBestScore = uiState.dailyProgress.clearBagBestScore
            val speedBlitzBest = uiState.dailyProgress.blitzBestScore
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                AppIcons.CalendarToday,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                tr(R.string.home_daily_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.tertiary,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.testTag("home_daily_theme_badge")
                        ) {
                            Text(
                                text = tr(R.string.home_daily_theme_badge, todayThemeLabel),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        tr(
                            R.string.home_daily_meta,
                            todayIso,
                            uiState.dailyProgress.totalCompleted,
                            uiState.dailyProgress.bestDailyScore
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    if (uiState.dailyProgress.solitaireBestScore > 0) {
                        Text(
                            tr(R.string.home_solitaire_best, uiState.dailyProgress.solitaireBestScore),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    if (uiState.duplicateStats.matchesCompleted > 0) {
                        Text(
                            tr(
                                R.string.dup_stats_line,
                                uiState.duplicateStats.matchesCompleted,
                                uiState.duplicateStats.bestEfficiencyPercent,
                                uiState.duplicateStats.bestHumanScore
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                launchNewGame {
                                    viewModel.startDailyChallenge(todayIso)
                                    onResumeMatch()
                                }
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                if (dailyDoneToday) tr(R.string.home_daily_done_btn) else tr(R.string.home_daily_play_btn),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            ExpandableSection(
                title = tr(R.string.home_daily_puzzles_title),
                summary = tr(R.string.home_daily_puzzles_sub),
                testTag = "home_daily_puzzles_section",
                icon = Icons.Default.Star,
                initiallyExpanded = true
            ) {
                DailyChallengeActionButton(
                    icon = Icons.Default.Star,
                    label = if (todayPuzzleStars > 0) {
                        tr(R.string.daily_puzzle_home_stars, formatStarRating(todayPuzzleStars), todayPuzzleBest)
                    } else {
                        tr(R.string.daily_puzzle_home_btn)
                    },
                    testTag = "home_daily_puzzle_btn",
                    onClick = onOpenDailyPuzzle,
                    modifier = Modifier.fillMaxWidth()
                )
                DailyChallengeActionButton(
                    icon = AppIcons.SwapHoriz,
                    label = if (todayGridlockBestScore > 0) {
                        tr(R.string.gridlock_home_best, formatStarRating(todayGridlockStars), todayGridlockBestScore, todayGridlockBestWords)
                    } else {
                        tr(R.string.gridlock_home_btn)
                    },
                    testTag = "home_daily_gridlock_btn",
                    onClick = onOpenDailyGridlock,
                    modifier = Modifier.fillMaxWidth()
                )
                DailyChallengeActionButton(
                    icon = AppIcons.Map,
                    label = if (todayBridgeBest > 0) {
                        tr(R.string.bridge_home_best, formatStarRating(todayBridgeStars), todayBridgeBest)
                    } else {
                        tr(R.string.bridge_home_btn)
                    },
                    testTag = "home_daily_bridge_btn",
                    onClick = onOpenDailyBridge,
                    modifier = Modifier.fillMaxWidth()
                )
                DailyChallengeActionButton(
                    icon = AppIcons.DeleteOutline,
                    label = if (todayBoardClearBest > 0) {
                        tr(R.string.board_clear_home_best, formatStarRating(todayBoardClearStars), todayBoardClearBest)
                    } else {
                        tr(R.string.board_clear_home_btn)
                    },
                    testTag = "home_daily_board_clear_btn",
                    onClick = onOpenDailyBoardClear,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            ExpandableSection(
                title = tr(R.string.home_practice_title),
                summary = tr(R.string.home_practice_sub),
                testTag = "home_practice_section",
                icon = AppIcons.School
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DailyChallengeActionButton(
                        icon = AppIcons.Style,
                        label = if (clearBagBestTurns > 0) {
                            tr(R.string.clear_bag_home_best, clearBagBestTurns)
                        } else if (clearBagBestScore > 0) {
                            tr(R.string.clear_bag_home_best_score, clearBagBestScore)
                        } else {
                            tr(R.string.clear_bag_home_btn)
                        },
                        testTag = "home_clear_bag_btn",
                        onClick = onOpenClearBag,
                        modifier = Modifier.weight(1f),
                        iconSize = 16.dp
                    )
                    DailyChallengeActionButton(
                        icon = AppIcons.Timer,
                        label = if (speedBlitzBest > 0) {
                            tr(R.string.blitz_home_best, speedBlitzBest)
                        } else {
                            tr(R.string.blitz_home_btn)
                        },
                        testTag = "home_speed_blitz_btn",
                        onClick = onOpenSpeedBlitz,
                        modifier = Modifier.weight(1f),
                        iconSize = 16.dp
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            launchNewGame {
                                viewModel.startSolitaireMatch()
                                onResumeMatch()
                            }
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            tr(R.string.home_solitaire_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.openDuplicate(currentAiTier)
                            onOpenDuplicate()
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            tr(R.string.dup_home_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                FilledTonalButton(
                    onClick = onOpenPractice,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("home_practice_tools_btn")
                ) {
                    Icon(AppIcons.School, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.practice_tools_home_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    @Composable
    fun CompeteLadderSection() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // AI Ladder (1-12) & Best-of-3 Series Progression Card (Issue #34)
            val ladder = uiState.aiLadder
            ExpandableSection(
                title = tr(R.string.ladder_title),
                summary = if (ladder.isAllCleared) tr(R.string.ladder_all_cleared)
                    else tr(R.string.ladder_progress, ladder.clearedCount, ladder.totalLevels),
                testTag = "home_ladder_section",
                icon = AppIcons.EmojiEvents
            ) {
                    LinearProgressIndicator(
                        progress = { ladder.completionFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    // Clean 6x2 grid of level badges (1..12)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (rowLevels in listOf(1..6, 7..12)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (lvl in rowLevels) {
                                    val beaten = lvl in ladder.beatenLevels
                                    Surface(
                                        color = if (beaten) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(8.dp),
                                        border = if (lvl == ladder.nextTargetLevel && !ladder.isAllCleared) {
                                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                        } else null,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 38.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { launchNewGame { onQuickPlayVsComputer(lvl) } }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = if (beaten) "✓$lvl" else "$lvl",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (beaten || lvl == ladder.nextTargetLevel) FontWeight.Bold else FontWeight.Medium,
                                                color = if (beaten) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { launchNewGame { onQuickPlayVsComputer(ladder.nextTargetLevel) } },
                            modifier = Modifier.weight(1.2f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                tr(R.string.ladder_challenge_next, ladder.nextTargetLevel),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                launchNewGame {
                                    viewModel.startBestOf3Series(currentAiTier)
                                    onResumeMatch()
                                }
                            },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                tr(R.string.series_best_of_3_btn),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
            }
        }
    }

    @Composable
    fun StatsSection() {
        val stats = uiState.stats
        val achievements = uiState.achievements
        val unlockedCount = achievements.count { it.isUnlocked }
        val totalBadges = achievements.size
        val overallFraction = if (totalBadges == 0) 0f else unlockedCount.toFloat() / totalBadges.toFloat()
        val spotlightBadges = remember(achievements) {
            val inProgress = achievements.filter { it.isInProgress }
                .sortedByDescending { it.progressFraction }
            if (inProgress.isNotEmpty()) {
                inProgress.take(2)
            } else {
                achievements.filter { !it.isUnlocked }.take(2)
                    .ifEmpty { achievements.take(2) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenStats() }
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                tr(R.string.home_your_stats),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                tr(R.string.home_elo_estimate, uiState.analytics.currentElo),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tr(R.string.stats_view_details),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Icon(
                                imageVector = AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatMetricTile(
                            label = tr(R.string.home_stat_games),
                            value = stats.matchesPlayed.toString(),
                            modifier = Modifier.weight(1f)
                        )
                        StatMetricTile(
                            label = tr(R.string.home_stat_wins),
                            value = stats.wins.toString(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatMetricTile(
                            label = tr(R.string.home_stat_avg_score),
                            value = if (stats.matchesPlayed > 0) tr(R.string.unit_pts, stats.averageScore) else "—",
                            modifier = Modifier.weight(1f)
                        )
                        StatMetricTile(
                            label = tr(R.string.home_stat_best_word),
                            value = if (stats.highestWordScore > 0) "${stats.highestScoringWord} (${stats.highestWordScore})" else "—",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (totalBadges > 0) {
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenAchievements() }
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = AppIcons.EmojiEvents,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column {
                                    Text(
                                        text = tr(R.string.ach_home_card_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    Text(
                                        text = tr(R.string.ach_earned_summary, unlockedCount, totalBadges),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tr(R.string.ach_home_view_all),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    imageVector = AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { overallFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )

                        if (spotlightBadges.isNotEmpty()) {
                            Text(
                                text = tr(R.string.ach_home_next_up),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            spotlightBadges.forEach { badge ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    BadgeMedallion(progress = badge, size = 38.dp)
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = AppLocalization.achievementTitle(res, badge.id),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        AchievementProgressBarRow(progress = badge)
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
    fun RulesetsSection() {
        val pinnedIds = uiState.pinnedRulesetIds
        val presetDescriptors = remember(uiState.installedLexicons) {
            RulesetPresets.allPresets(uiState.installedLexicons)
        }
        val presetById = remember(presetDescriptors) {
            presetDescriptors.associateBy { it.ruleset.id }
        }
        val savedIds = remember(uiState.savedRulesets) {
            uiState.savedRulesets.map { it.id }.toSet()
        }
        val mergedRulesets = remember(uiState.savedRulesets, presetDescriptors) {
            val savedById = uiState.savedRulesets.associateBy { it.id }
            val extraPresets = presetDescriptors
                .map { it.ruleset }
                .filterNot { it.id in savedById }
            uiState.savedRulesets + extraPresets
        }
        val orderedRulesets = remember(mergedRulesets, uiState.activeRuleset.id, pinnedIds, savedIds) {
            mergedRulesets.sortedWith(
                compareByDescending<Ruleset> { it.id == uiState.activeRuleset.id }
                    .thenByDescending { it.id in pinnedIds }
                    .thenByDescending { it.id in savedIds }
            )
        }
        val collapsedCount = remember(orderedRulesets, uiState.activeRuleset.id, pinnedIds, savedIds) {
            maxOf(3, orderedRulesets.count { it.id == uiState.activeRuleset.id || it.id in pinnedIds || (it.id in savedIds && !it.isBuiltIn) })
        }
        val displayedRulesets = if (showAllRulesets || orderedRulesets.size <= collapsedCount) {
            orderedRulesets
        } else {
            orderedRulesets.take(collapsedCount)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = {
                        viewModel.selectRuleset(Ruleset.classic(uiState.installedLexicons.take(1)))
                        onOpenRulesetEditor()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.home_new_rules))
                }
            }

            for (r in displayedRulesets) {
                val isSelected = uiState.activeRuleset.id == r.id
                val isPinned = r.id in pinnedIds
                val bonusLabel = AppLocalization.bonusLayoutPillLabel(res, r.bonusLayout.kind)
                val specParts = buildList {
                    add(tr(R.string.home_spec_board, r.boardWidth, r.boardHeight))
                    add(AppLocalization.topologyLabel(res, r.topology))
                    add(tr(R.string.home_spec_tiles, r.rackSize))
                    add(bonusLabel)
                    if (r.customTileDistribution != null) add(tr(R.string.home_spec_custom_tiles))
                    val revDirTag = buildString {
                        if (r.allowReverseHorizontal) append("←")
                        if (r.allowReverseVertical) append("↑")
                    }
                    if (revDirTag.isNotEmpty()) add("→↓$revDirTag")
                    if (r.hasOppositeDirections && r.doubleBidirectionalWords) add("↔×2")
                    if (r.hasOppositeDirections && r.triplePalindromeWords) add("×3")
                    if (r.matchClock.mode != MatchClockMode.NONE) {
                        add(
                            if (r.matchClock.mode == MatchClockMode.PER_TURN) tr(R.string.home_spec_per_turn, r.matchClock.perTurnSeconds)
                            else tr(R.string.home_spec_chess_clock, r.matchClock.chessTotalSeconds / 60)
                        )
                    }
                }.joinToString(" • ")

                val isCatalogPresetOnly = r.id !in savedIds && r.id in presetById
                val presetDescriptor = presetById[r.id]
                val displayName = if (isCatalogPresetOnly && presetDescriptor != null) {
                    AppLocalization.presetTitle(res, presetDescriptor.id)
                } else {
                    r.name
                }
                OutlinedCard(
                    border = BorderStroke(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (isCatalogPresetOnly && presetDescriptor != null) {
                                viewModel.applyRulesetPreset(presetDescriptor)
                            } else {
                                viewModel.selectRuleset(r)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = tr(R.string.home_active_badge),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    displayName,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isPinned) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            tr(R.string.home_pinned_badge),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                if (r.isBuiltIn || isCatalogPresetOnly) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            tr(R.string.home_standard_badge),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = specParts,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { viewModel.togglePinnedRuleset(r.id) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("pin_ruleset_${r.id}")
                        ) {
                            Icon(
                                imageVector = if (isPinned) AppIcons.Bookmark else AppIcons.BookmarkBorder,
                                contentDescription = tr(if (isPinned) R.string.home_unpin_ruleset else R.string.home_pin_ruleset),
                                tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                val target = if (isCatalogPresetOnly && !r.isBuiltIn) {
                                    r.copy(id = java.util.UUID.randomUUID().toString())
                                } else {
                                    r
                                }
                                viewModel.selectRuleset(target)
                                onOpenRulesetEditor()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                if (r.isBuiltIn || isCatalogPresetOnly) AppIcons.ContentCopy else Icons.Default.Edit,
                                contentDescription = if (r.isBuiltIn || isCatalogPresetOnly) tr(R.string.home_copy_customize) else tr(R.string.action_edit)
                            )
                        }
                        if (!r.isBuiltIn && !isCatalogPresetOnly) {
                            IconButton(
                                onClick = { pendingDeleteRuleset = r },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = tr(R.string.action_delete))
                            }
                        }
                    }
                }
            }

            if (orderedRulesets.size > collapsedCount) {
                TextButton(
                    onClick = { showAllRulesets = !showAllRulesets },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        if (showAllRulesets) tr(R.string.saved_games_show_fewer)
                        else tr(R.string.saved_games_show_all, orderedRulesets.size)
                    )
                }
            }
        }
    }

    @Composable
    fun RecentHistorySection() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (uiState.matchHistory.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        tr(R.string.home_recent_games, uiState.matchHistory.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    TextButton(
                        onClick = onOpenHistory,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text(tr(R.string.home_see_all)) }
                }
                for (entry in uiState.matchHistory.take(5)) {
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenFinishedMatch(entry.matchId) }
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(entry.rulesetName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    entry.boardSizeLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val scoreLine = entry.playerNamesBySeat.entries
                                .sortedBy { it.key }
                                .joinToString("  •  ") { (seat, name) -> "$name: ${entry.finalScores[seat] ?: 0}" }
                            Text(scoreLine, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    tr(R.string.home_best_word_inline, entry.highestWord, entry.highestWordScore),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(
                                        AppIcons.Visibility,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        tr(R.string.home_view_board),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (entry.canReplaySameTiles) {
                                FilledTonalButton(
                                    onClick = { launchNewGame { onReplaySameTiles(entry) } },
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(AppIcons.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.replay_same_tiles_btn))
                                }
                            }
                        }
                    }
                }
            }

            // Friendly quick-start tips when no finished games yet
            if (uiState.matchHistory.isEmpty()) {
                OutlinedCard(
                    border = BorderStroke(if (highContrast) 2.dp else 1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            tr(R.string.home_quick_tips),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        HomeTipRow(
                            icon = AppIcons.TouchApp,
                            text = tr(R.string.home_tip_1)
                        )
                        HomeTipRow(
                            icon = Icons.Default.Info,
                            text = tr(R.string.home_tip_2)
                        )
                        HomeTipRow(
                            icon = AppIcons.SwapHoriz,
                            text = tr(R.string.home_tip_3)
                        )
                    }
                }
            }
        }
    }

    @Composable
fun MyRulesSection() {
        ExpandableSection(
            title = tr(R.string.home_game_rules),
            summary = uiState.activeRuleset.name,
            testTag = "home_rulesets_section",
            icon = AppIcons.Rule
        ) {
            RulesetsSection()
        }
    }

    @Composable
    fun YouLinksSection() {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column {
                HomeNavRow(
                    icon = AppIcons.HelpOutline,
                    title = tr(R.string.guide_home_btn),
                    summary = tr(R.string.guide_screen_title),
                    testTag = "you_guide_row",
                    onClick = onOpenGuide
                )
                HorizontalDivider()
                HomeNavRow(
                    icon = AppIcons.MenuBook,
                    title = tr(R.string.home_dictionaries_title),
                    summary = tr(R.string.home_dictionaries_sub, uiState.installedLexicons.size),
                    testTag = "you_dictionaries_row",
                    onClick = onOpenLexicons
                )
            }
        }
    }

    val navItems = listOf(
        Triple(0, tr(R.string.nav_tab_play), Icons.Default.PlayArrow),
        Triple(1, tr(R.string.nav_tab_daily), AppIcons.CalendarToday),
        Triple(2, tr(R.string.nav_tab_you), Icons.Default.Person)
    )

    AdaptiveScreenContainer { metrics ->
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            tr(R.string.app_name),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = onOpenWordLookup,
                            modifier = Modifier.size(48.dp).testTag("home_word_lookup_button")
                        ) {
                            Icon(Icons.Default.Search, contentDescription = tr(R.string.home_search_words_cd))
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.size(48.dp).testTag("home_settings_button")
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = tr(R.string.home_settings))
                        }
                    }
                )
            },
            bottomBar = {
                if (!metrics.useTwoPaneLayout) {
                    NavigationBar {
                        navItems.forEach { (index, label, icon) ->
                            NavigationBarItem(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
            }
        ) { padding ->
            if (metrics.useTwoPaneLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    NavigationRail {
                        Spacer(Modifier.height(12.dp))
                        navItems.forEach { (index, label, icon) ->
                            NavigationRailItem(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = metrics.horizontalPadding, vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(metrics.paneSpacing)
                    ) {
                        when (selectedTab) {
                            0 -> {
                                CenteredReadableColumn {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                    ) { HeroPlaySection() }
                                }
                            }
                            1 -> {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) { CompeteDailySection() }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) { CompeteLadderSection() }
                            }
                            else -> {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) { StatsSection() }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    RecentHistorySection()
                                    MyRulesSection()
                                    YouLinksSection()
                                }
                            }
                        }
                    }
                }
            } else {
                CenteredReadableColumn(modifier = Modifier.padding(padding)) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = metrics.horizontalPadding, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        when (selectedTab) {
                            0 -> {
                                HeroPlaySection()
                            }
                            1 -> {
                                CompeteDailySection()
                                CompeteLadderSection()
                            }
                            else -> {
                                StatsSection()
                                RecentHistorySection()
                                MyRulesSection()
                                YouLinksSection()
                            }
                        }
                    }
                }
            }
        }
    }

    // First-Time Skippable Onboarding Dialog (Issue #42)
    if (uiState.showOnboarding) {
        FirstTimeOnboardingDialog(
            uiState = uiState,
            viewModel = viewModel,
            onDismiss = { viewModel.completeOnboarding() }
        )
    }

    // Customizable Quick Play Dialog (Issue #53)
    if (showQuickPlayCustomizeDialog) {
        QuickPlayCustomizeDialog(
            uiState = uiState,
            viewModel = viewModel,
            onDismiss = { showQuickPlayCustomizeDialog = false }
        )
    }

    // Capacity Warning Dialog before starting a new game when slots are full (Issue #56)
    pendingCapacityAction?.let { proceedAction ->
        SavedGamesFullDialog(
            savedMatches = savedMatches,
            localPlayerId = localPlayerId,
            onEvictAndContinue = { evictMatchId ->
                if (viewModel.abandonSavedMatch(evictMatchId)) {
                    pendingCapacityAction = null
                    proceedAction()
                } else {
                    // Still full: keep the dialog open so the player can retry or pick another game.
                    Toast.makeText(context, res.getString(R.string.saved_game_delete_failed), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { pendingCapacityAction = null }
        )
    }

    // Confirm Abandoning an In-Progress Game (Issue #56)
    pendingAbandonMatch?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingAbandonMatch = null },
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(tr(R.string.saved_games_abandon_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    tr(
                        R.string.saved_games_abandon_body,
                        target.state.ruleset.name,
                        target.state.turnNumber
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.abandonSavedMatch(target.state.matchId)
                        pendingAbandonMatch = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.saved_games_remove_btn)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingAbandonMatch = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    // New game sheet: skill, mode and rules in one place, opened from the Play tab
    if (showNewGameSheet) {
        NewGameSheet(
            uiState = uiState,
            viewModel = viewModel,
            onDismiss = { showNewGameSheet = false },
            onStartStandard = {
                showNewGameSheet = false
                launchNewGame { onStartQuickPlay() }
            },
            onOpenGrowingBoard = {
                showNewGameSheet = false
                viewModel.clearFinishedGrowingBoardGame()
                onOpenGrowingBoard()
            },
            onOpenFreeForAll = {
                showNewGameSheet = false
                viewModel.clearFinishedFreeForAllGame()
                onOpenFreeForAll()
            },
            onOpenItemMode = {
                showNewGameSheet = false
                viewModel.clearFinishedItemModeGame()
                onOpenItemMode()
            },
            onOpenShiftyMode = {
                showNewGameSheet = false
                onOpenShiftyMode()
            },
            onOpenSpecialMode = { kind ->
                showNewGameSheet = false
                onOpenSpecialMode(kind)
            },
            onCustomize = { showQuickPlayCustomizeDialog = true }
        )
    }

    pendingDeleteRuleset?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRuleset = null },
            title = { Text(tr(R.string.home_delete_rules_title)) },
            text = { Text(tr(R.string.home_delete_rules_body, toDelete.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteRuleset(toDelete.id)
                        pendingDeleteRuleset = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                ) { Text(tr(R.string.action_delete)) }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { pendingDeleteRuleset = null },
                    modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                ) { Text(tr(R.string.action_cancel)) }
            }
        )
    }
}



