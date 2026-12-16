package com.competitivewords.app.ui

import android.widget.Toast
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
    onStartShiftyMatch: (intervalTurns: Int, boardSize: Int, mode: Int, aiTier: Int, lineShiftsEnabled: Boolean, ringRotationEnabled: Boolean, ringCenterOnly: Boolean) -> Unit = { _, _, _, _, _, _, _ -> },
    onOpenShiftyLobby: (intervalTurns: Int, boardSize: Int, lineShiftsEnabled: Boolean, ringRotationEnabled: Boolean, ringCenterOnly: Boolean) -> Unit = { _, _, _, _, _ -> },
    onOpenDailyPuzzle: () -> Unit = {},
    onOpenDailyGridlock: () -> Unit = {},
    onOpenDailyBridge: () -> Unit = {},
    onOpenDailyBoardClear: () -> Unit = {},
    onOpenClearBag: () -> Unit = {},
    onOpenSpeedBlitz: () -> Unit = {},
    onOpenSpecialMode: (com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind?) -> Unit = {},
    onOpenFinishedMatch: (matchId: String) -> Unit,
    onReplaySameTiles: (MatchHistoryEntry) -> Unit = {},
    onOpenLexicons: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestSignIn: () -> Unit = {}
) {
    val res = LocalAppResources.current
    val context = LocalContext.current
    var pendingDeleteRuleset by remember { mutableStateOf<Ruleset?>(null) }
    var showQuickDisplayDialog by remember { mutableStateOf(false) }
    var showQuickPlayCustomizeDialog by remember { mutableStateOf(false) }
    var showShiftySetupDialog by remember { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var pendingAbandonMatch by remember { mutableStateOf<ActiveMatchSnapshot?>(null) }
    var pendingCapacityAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showAllSavedMatches by rememberSaveable { mutableStateOf(false) }
    var showAllRulesets by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0=Play, 1=Compete, 2=Progress, 3=Tools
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
            if (isGuestMode) {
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
                            modifier = Modifier.defaultMinSize(minHeight = 40.dp)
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
                                        onReadyForGrowingBoard = onOpenGrowingBoard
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
                                            onReadyForGrowingBoard = onOpenGrowingBoard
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

            // Multi-Slot In-Progress Games Discovery Section (Issue #56 — Human multiplayer pinned first)
            if (savedMatches.isNotEmpty()) {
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
                                tr(R.string.saved_games_section_title, savedMatches.size),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                        }
                        Surface(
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

            // Hero Quick-Play Card with editorial tabletop banner, tactile letter tiles & skill bar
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
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {

                    // One-tap Primary CTA + Quick Play Customize button
                    val activeBand = AiDifficulty.Band.of(currentAiTier)
                    val activeBandLabel = AppLocalization.aiBandLabel(res, activeBand)
                    val activeLevelLabel = AppLocalization.aiLevelLabel(res, currentAiTier)
                    val activeLevelSummary = AppLocalization.aiLevelSummary(res, currentAiTier)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { launchNewGame { onStartQuickPlay() } },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 52.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    tr(R.string.home_quick_play_cta, activeBandLabel),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalIconButton(
                                onClick = { showQuickPlayCustomizeDialog = true },
                                modifier = Modifier.size(52.dp)
                            ) {
                                Icon(
                                    AppIcons.Tune,
                                    contentDescription = tr(R.string.quick_play_customize_btn)
                                )
                            }
                        }
                        Text(
                            text = quickPlaySummaryText(uiState, viewModel),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Clean single-row 4-band Computer Skill segmented selector
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            tr(R.string.home_computer_skill_heading, activeLevelLabel),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val bands = listOf(
                            AiDifficulty.Band.EASY,
                            AiDifficulty.Band.MEDIUM,
                            AiDifficulty.Band.HARD,
                            AiDifficulty.Band.EXPERT
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                for (band in bands) {
                                    val selected = activeBand == band
                                    val bandLabel = AppLocalization.aiBandLabel(res, band)
                                    Surface(
                                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        shape = RoundedCornerShape(9.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 42.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .clickable { viewModel.setQuickAiDifficulty(band.presetLevel) }
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = bandLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Text(
                            activeLevelSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Balanced 2-column Quick Mode Action Cards (full-width, matched height)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeActionTile(
                    icon = AppIcons.Groups,
                    title = tr(R.string.home_play_friends_title),
                    subtitle = tr(R.string.home_play_friends_sub),
                    highContrast = highContrast,
                    onClick = onOpenLobby,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                HomeActionTile(
                    icon = AppIcons.Tune,
                    title = tr(R.string.home_custom_rules_title),
                    subtitle = tr(R.string.home_custom_rules_sub),
                    highContrast = highContrast,
                    onClick = {
                        viewModel.selectRuleset(uiState.activeRuleset)
                        onOpenRulesetEditor()
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            // Growing Board Mode Card (Solo, Cooperative, Competitive)
            OutlinedCard(
                border = BorderStroke(
                    width = if (highContrast) 2.dp else 1.dp,
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                ),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_growing_board_card")
                    .clickable(onClick = onOpenGrowingBoard)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondary,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.TrendingUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr(R.string.gb_home_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = tr(R.string.gb_home_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Free-for-All Mode Card (Real-Time, No Turns)
            OutlinedCard(
                border = BorderStroke(
                    width = if (highContrast) 2.dp else 1.dp,
                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.60f)
                ),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_ffa_card")
                    .clickable(onClick = onOpenFreeForAll)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiary,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr(R.string.ffa_home_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = tr(R.string.ffa_home_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Item Mode Card (14 Unlockable Single-Use Tactical Items)
            val unlockedItemCount = uiState.itemModeProgress.unlockedItems().size
            val totalItemCount = com.competitivewords.core.engine.ItemType.entries.size
            OutlinedCard(
                border = BorderStroke(
                    width = if (highContrast) 2.dp else 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.60f)
                ),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.40f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_item_mode_card")
                    .clickable(onClick = onOpenItemMode)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr(R.string.item_home_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = tr(R.string.item_home_sub, unlockedItemCount, totalItemCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Shifty Mode Card (Telegraphed Sliding Rows & Columns)
            OutlinedCard(
                border = BorderStroke(
                    width = if (highContrast) 2.dp else 1.dp,
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
                ),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_shifty_mode_card")
                    .clickable { showShiftySetupDialog = true }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondary,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.SwapHoriz,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr(R.string.shifty_home_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = tr(R.string.shifty_home_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // In-Development Modes Section Header + 6 Individual Mode Cards
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_in_dev_modes_section"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = tr(R.string.in_development_modes_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() }
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = tr(R.string.in_development_badge),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Text(
                    text = tr(R.string.in_development_modes_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val inDevModes = listOf(
                    Triple(
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.THEME_MODE,
                        R.string.mode_theme_title to R.string.mode_theme_desc,
                        AppIcons.MenuBook
                    ),
                    Triple(
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.TERRITORY,
                        R.string.mode_territory_title to R.string.mode_territory_desc,
                        AppIcons.Map
                    ),
                    Triple(
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.DRAFT,
                        R.string.mode_draft_title to R.string.mode_draft_desc,
                        AppIcons.Style
                    ),
                    Triple(
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.BOMB_SQUARES,
                        R.string.mode_bombs_title to R.string.mode_bombs_desc,
                        AppIcons.Whatshot
                    ),
                    Triple(
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.COOP_CROSSWORD,
                        R.string.mode_coop_title to R.string.mode_coop_desc,
                        AppIcons.Groups
                    ),
                    Triple(
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.KING_OF_THE_HILL,
                        R.string.mode_koth_title to R.string.mode_koth_desc,
                        AppIcons.WorkspacePremium
                    )
                )

                inDevModes.forEachIndexed { idx, (kind, textPair, icon) ->
                    val (titleRes, descRes) = textPair
                    val accentColor = when (idx % 3) {
                        0 -> MaterialTheme.colorScheme.primary
                        1 -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.tertiary
                    }
                    val onAccentColor = when (idx % 3) {
                        0 -> MaterialTheme.colorScheme.onPrimary
                        1 -> MaterialTheme.colorScheme.onSecondary
                        else -> MaterialTheme.colorScheme.onTertiary
                    }
                    val containerColor = when (idx % 3) {
                        0 -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
                        1 -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.38f)
                        else -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.32f)
                    }
                    OutlinedCard(
                        border = BorderStroke(
                            width = if (highContrast) 2.dp else 1.dp,
                            color = accentColor.copy(alpha = 0.55f)
                        ),
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = containerColor
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_special_card_${kind.name.lowercase()}")
                            .clickable { onOpenSpecialMode(kind) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                color = accentColor,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = onAccentColor,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tr(titleRes),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tr(descRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Curated 1-Tap Featured Game Presets Strip (Issue #40)
            val featuredPresets = remember(uiState.installedLexicons) {
                RulesetPresets.allPresets(uiState.installedLexicons)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(R.string.preset_gallery_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(featuredPresets, key = { it.id.name }) { preset ->
                        val isActive = uiState.activeRuleset.id == preset.ruleset.id
                        OutlinedCard(
                            border = BorderStroke(
                                width = if (isActive) 2.dp else 1.dp,
                                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            colors = CardDefaults.outlinedCardColors(
                                containerColor = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier
                                .width(196.dp)
                                .clickable { viewModel.applyRulesetPreset(preset) }
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = AppLocalization.presetTitle(res, preset.id),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isActive) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = tr(R.string.home_active_badge),
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                val revDirTag = buildString {
                                    if (preset.ruleset.allowReverseHorizontal) append("←")
                                    if (preset.ruleset.allowReverseVertical) append("↑")
                                }.takeIf { it.isNotEmpty() }?.let { " • $it" }.orEmpty()
                                val houseBonusTag = buildList {
                                    if (preset.ruleset.isBidirectionalDoubleEffective()) add("↔×2")
                                    if (preset.ruleset.isPalindromeTripleEffective()) add("×3")
                                    if (preset.ruleset.isShiftyMode) add(tr(R.string.shifty_short_badge, preset.ruleset.shiftyIntervalTurns))
                                }.takeIf { it.isNotEmpty() }?.joinToString(" • ")?.let { " • $it" }.orEmpty()
                                Text(
                                    text = "${tr(R.string.home_spec_board, preset.ruleset.boardWidth, preset.ruleset.boardHeight)} • ${AppLocalization.topologyLabel(res, preset.ruleset.topology)}$revDirTag$houseBonusTag",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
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
                        FilledTonalButton(
                            onClick = onOpenDailyPuzzle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("home_daily_puzzle_btn")
                        ) {
                            Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (todayPuzzleStars > 0) {
                                    val starStr = "★".repeat(todayPuzzleStars.coerceIn(0, 3)) + "☆".repeat((3 - todayPuzzleStars).coerceIn(0, 3))
                                    tr(R.string.daily_puzzle_home_stars, starStr, todayPuzzleBest)
                                } else {
                                    tr(R.string.daily_puzzle_home_btn)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onOpenDailyGridlock,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("home_daily_gridlock_btn")
                        ) {
                            Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (todayGridlockBestScore > 0) {
                                    val starStr = "★".repeat(todayGridlockStars.coerceIn(0, 3)) + "☆".repeat((3 - todayGridlockStars).coerceIn(0, 3))
                                    tr(R.string.gridlock_home_best, starStr, todayGridlockBestScore, todayGridlockBestWords)
                                } else {
                                    tr(R.string.gridlock_home_btn)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onOpenDailyBridge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("home_daily_bridge_btn")
                        ) {
                            Icon(AppIcons.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (todayBridgeBest > 0) {
                                    val starStr = "★".repeat(todayBridgeStars.coerceIn(0, 3)) + "☆".repeat((3 - todayBridgeStars).coerceIn(0, 3))
                                    tr(R.string.bridge_home_best, starStr, todayBridgeBest)
                                } else {
                                    tr(R.string.bridge_home_btn)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onOpenDailyBoardClear,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("home_daily_board_clear_btn")
                        ) {
                            Icon(AppIcons.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (todayBoardClearBest > 0) {
                                    val starStr = "★".repeat(todayBoardClearStars.coerceIn(0, 3)) + "☆".repeat((3 - todayBoardClearStars).coerceIn(0, 3))
                                    tr(R.string.board_clear_home_best, starStr, todayBoardClearBest)
                                } else {
                                    tr(R.string.board_clear_home_btn)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onOpenClearBag,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("home_clear_bag_btn")
                            ) {
                                Icon(AppIcons.Style, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (clearBagBestTurns > 0) {
                                        tr(R.string.clear_bag_home_best, clearBagBestTurns)
                                    } else if (clearBagBestScore > 0) {
                                        tr(R.string.clear_bag_home_best_score, clearBagBestScore)
                                    } else {
                                        tr(R.string.clear_bag_home_btn)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalButton(
                                onClick = onOpenSpeedBlitz,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("home_speed_blitz_btn")
                            ) {
                                Icon(AppIcons.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (speedBlitzBest > 0) {
                                        tr(R.string.blitz_home_best, speedBlitzBest)
                                    } else {
                                        tr(R.string.blitz_home_btn)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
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
                                    viewModel.startDuplicateMatch(currentAiTier)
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
                    }
                }
            }
        }
    }

    @Composable
    fun CompeteLadderSection() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // AI Ladder (1-12) & Best-of-3 Series Progression Card (Issue #34)
            val ladder = uiState.aiLadder
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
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
                                tr(R.string.ladder_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                if (ladder.isAllCleared) tr(R.string.ladder_all_cleared)
                                else tr(R.string.ladder_progress, ladder.clearedCount, ladder.totalLevels),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = onOpenStats,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.stats_view_details)) }
                            if (uiState.matchHistory.isNotEmpty()) {
                                TextButton(
                                    onClick = onOpenHistory,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.home_past_games)) }
                            }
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
                            TextButton(
                                onClick = onOpenAchievements,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.ach_home_view_all)) }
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
        val orderedRulesets = remember(uiState.savedRulesets, uiState.activeRuleset.id, pinnedIds) {
            uiState.savedRulesets.sortedWith(
                compareByDescending<Ruleset> { it.id == uiState.activeRuleset.id }
                    .thenByDescending { it.id in pinnedIds }
            )
        }
        val collapsedCount = remember(orderedRulesets, uiState.activeRuleset.id, pinnedIds) {
            maxOf(2, orderedRulesets.count { it.id == uiState.activeRuleset.id || it.id in pinnedIds })
        }
        val displayedRulesets = if (showAllRulesets || orderedRulesets.size <= collapsedCount) {
            orderedRulesets
        } else {
            orderedRulesets.take(collapsedCount)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    tr(R.string.home_game_rules),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
                FilledTonalButton(
                    onClick = {
                        viewModel.selectRuleset(Ruleset.classic(uiState.installedLexicons.take(1)))
                        onOpenRulesetEditor()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 44.dp)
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
                        .clickable { viewModel.selectRuleset(r) }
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
                                    r.name,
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
                                if (r.isBuiltIn) {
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
                                viewModel.selectRuleset(r)
                                onOpenRulesetEditor()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                if (r.isBuiltIn) AppIcons.ContentCopy else Icons.Default.Edit,
                                contentDescription = if (r.isBuiltIn) tr(R.string.home_copy_customize) else tr(R.string.action_edit)
                            )
                        }
                        if (!r.isBuiltIn) {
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
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp)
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
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp)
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
    fun ToolsSection() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeActionTile(
                    icon = Icons.Default.Search,
                    title = tr(R.string.word_lookup_home_btn),
                    subtitle = if (uiState.wordBank.isNotEmpty()) {
                        tr(R.string.wordbank_count, uiState.wordBank.size)
                    } else {
                        tr(R.string.wordbank_title)
                    },
                    highContrast = highContrast,
                    onClick = onOpenWordLookup,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("tools_word_lookup_tile")
                )
                HomeActionTile(
                    icon = AppIcons.School,
                    title = tr(R.string.practice_tools_home_btn),
                    subtitle = tr(R.string.practice_tools_home_sub),
                    highContrast = highContrast,
                    onClick = onOpenPractice,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("tools_practice_tools_tile")
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeActionTile(
                    icon = AppIcons.HelpOutline,
                    title = tr(R.string.guide_home_btn),
                    subtitle = tr(R.string.guide_screen_title),
                    highContrast = highContrast,
                    onClick = onOpenGuide,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                HomeActionTile(
                    icon = AppIcons.MenuBook,
                    title = tr(R.string.home_dictionaries_title),
                    subtitle = tr(R.string.home_dictionaries_sub, uiState.installedLexicons.size),
                    highContrast = highContrast,
                    onClick = onOpenLexicons,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeActionTile(
                    icon = AppIcons.TextFields,
                    title = tr(R.string.home_display_size_title),
                    subtitle = if (uiState.accessibilitySettings.isEasyReadActive) tr(R.string.home_easy_read_on) else tr(R.string.home_text_size_contrast),
                    highContrast = highContrast,
                    onClick = { showQuickDisplayDialog = true },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                HomeActionTile(
                    icon = Icons.Default.Settings,
                    title = tr(R.string.home_settings),
                    subtitle = if (isGuestMode) {
                        "${uiState.profile.displayName} • ${tr(R.string.guest_mode_badge)}"
                    } else {
                        uiState.authenticatedEmail?.takeIf { it.isNotBlank() } ?: uiState.profile.displayName
                    },
                    highContrast = highContrast,
                    onClick = onOpenSettings,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            if (isGuestMode) {
                GuestDisabledFeaturesCard(
                    onRequestSignIn = onRequestSignIn,
                    testTagPrefix = "tools"
                )
            }
        }
    }

    val navItems = listOf(
        Triple(0, tr(R.string.nav_tab_play), Icons.Default.PlayArrow),
        Triple(1, tr(R.string.nav_tab_compete), AppIcons.EmojiEvents),
        Triple(2, tr(R.string.nav_tab_progress), AppIcons.TrendingUp),
        Triple(3, tr(R.string.nav_tab_tools), Icons.Default.Build)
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
                        Box {
                            IconButton(
                                onClick = { showAccountMenu = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("home_account_menu_button")
                            ) {
                                Icon(
                                    imageVector = if (isGuestMode) Icons.Default.Lock else Icons.Default.AccountCircle,
                                    contentDescription = tr(R.string.home_menu_a11y),
                                    tint = if (isGuestMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = showAccountMenu,
                                onDismissRequest = { showAccountMenu = false },
                                modifier = Modifier.widthIn(min = 260.dp, max = 320.dp)
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = if (isGuestMode) tr(R.string.guest_mode_badge) else uiState.profile.displayName,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = if (isGuestMode) {
                                                    tr(R.string.guest_account_status)
                                                } else {
                                                    uiState.authenticatedEmail ?: tr(R.string.settings_signed_in_as)
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.AccountCircle,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showAccountMenu = false
                                        onOpenSettings()
                                    }
                                )
                                HorizontalDivider()
                                if (isGuestMode) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = tr(R.string.guest_disabled_cloud_rooms),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Lock, contentDescription = null)
                                        },
                                        enabled = false,
                                        onClick = {}
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = tr(R.string.guest_disabled_cloud_backup),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Lock, contentDescription = null)
                                        },
                                        enabled = false,
                                        onClick = {}
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = tr(R.string.auth_sign_in_google),
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.AccountCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        modifier = Modifier.testTag("menu_sign_in_item"),
                                        onClick = {
                                            showAccountMenu = false
                                            onRequestSignIn()
                                        }
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text(tr(R.string.conn_firebase_online)) },
                                        leadingIcon = { Icon(AppIcons.CloudUpload, contentDescription = null) },
                                        onClick = {
                                            showAccountMenu = false
                                            onOpenLobby()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(tr(R.string.home_settings)) },
                                        leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                        onClick = {
                                            showAccountMenu = false
                                            onOpenSettings()
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { showQuickDisplayDialog = true },
                            modifier = Modifier.size(48.dp).testTag("home_accessibility_button")
                        ) {
                            Icon(AppIcons.TextFields, contentDescription = tr(R.string.home_display_btn))
                        }
                        IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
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
                                Column(
                                    modifier = Modifier
                                        .weight(1.05f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) { HeroPlaySection() }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) { RulesetsSection() }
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
                            2 -> {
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
                                ) { RecentHistorySection() }
                            }
                            else -> {
                                CenteredReadableColumn {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                    ) { ToolsSection() }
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
                                RulesetsSection()
                            }
                            1 -> {
                                CompeteDailySection()
                                CompeteLadderSection()
                            }
                            2 -> {
                                StatsSection()
                                RecentHistorySection()
                            }
                            else -> {
                                ToolsSection()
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

    // Quick Display & Easy-Read Dialog accessible right from Home
    if (showQuickDisplayDialog) {
        val a11y = uiState.accessibilitySettings
        AlertDialog(
            onDismissRequest = { showQuickDisplayDialog = false },
            title = { Text(tr(R.string.home_dialog_display_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.isEasyReadActive,
                            onCheckedChange = { enabled ->
                                viewModel.updateAccessibilitySettings(a11y.withEasyReadEnabled(enabled))
                            }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.home_easy_read_mode), fontWeight = FontWeight.Bold)
                            Text(tr(R.string.home_easy_read_short_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    HorizontalDivider()
                    Text(tr(R.string.home_text_tile_size), style = MaterialTheme.typography.labelLarge)
                    val scaleOptions = listOf(
                        1.0f to tr(R.string.home_size_normal),
                        1.25f to tr(R.string.home_size_large),
                        1.5f to tr(R.string.home_size_extra_large),
                        1.8f to tr(R.string.home_size_huge)
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((mult, label) in scaleOptions) {
                            FilterChip(
                                selected = kotlin.math.abs(a11y.fontScaleMultiplier - mult) < 0.05f,
                                onClick = { viewModel.updateAccessibilitySettings(a11y.copy(fontScaleMultiplier = mult)) },
                                label = { Text(label) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }

                    HorizontalDivider()
                    Text(tr(R.string.settings_a11y_presets_heading), style = MaterialTheme.typography.labelLarge)
                    Text(
                        tr(R.string.settings_a11y_presets_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val presetItems = listOf(
                        AccessibilityPreset.LOW_VISION to tr(R.string.settings_preset_low_vision),
                        AccessibilityPreset.SCREEN_READER to tr(R.string.settings_preset_screen_reader),
                        AccessibilityPreset.MOTOR_ONE_HANDED to tr(R.string.settings_preset_motor),
                        AccessibilityPreset.DEAF_HOH to tr(R.string.settings_preset_deaf_hoh),
                        AccessibilityPreset.FOCUS_CALM to tr(R.string.settings_preset_focus_calm)
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((preset, label) in presetItems) {
                            AssistChip(
                                onClick = { viewModel.updateAccessibilitySettings(a11y.applyPreset(preset)) },
                                label = { Text(label) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("home_preset_${preset.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                    ) {
                        Switch(
                            checked = a11y.highContrast,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(highContrast = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(tr(R.string.home_high_contrast), fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showQuickDisplayDialog = false
                        onOpenSettings()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("home_all_a11y_settings_btn")
                ) { Text(tr(R.string.home_all_a11y_settings_btn)) }
            },
            confirmButton = {
                Button(
                    onClick = { showQuickDisplayDialog = false },
                    modifier = Modifier.defaultMinSize(minWidth = 100.dp, minHeight = 52.dp)
                ) { Text(tr(R.string.action_done)) }
            }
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

    if (showShiftySetupDialog) {
        var selectedInterval by remember { mutableIntStateOf(com.competitivewords.core.engine.ShiftyBoardEngine.DEFAULT_INTERVAL_TURNS) }
        var selectedBoardSize by remember { mutableIntStateOf(11) }
        var selectedMode by remember { mutableIntStateOf(0) } // 0 = vs Computer, 1 = Pass & Play (2P), 2 = Solo
        var lineShiftsEnabled by remember { mutableStateOf(true) }
        var ringRotationEnabled by remember { mutableStateOf(false) }
        var ringCenterOnly by remember { mutableStateOf(false) }
        val playerCount = if (selectedMode == 2) 1 else 2
        val isBalancedOrder = com.competitivewords.core.engine.ShiftyBoardEngine.isTurnOrderBalanced(selectedInterval, playerCount)
        AlertDialog(
            onDismissRequest = { showShiftySetupDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(AppIcons.SwapHoriz, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Text(tr(R.string.shifty_setup_title), fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = tr(R.string.shifty_setup_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = tr(R.string.shifty_setup_interval_label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            for (interval in com.competitivewords.core.engine.ShiftyBoardEngine.SUPPORTED_INTERVALS) {
                                FilterChip(
                                    selected = selectedInterval == interval,
                                    onClick = { selectedInterval = interval },
                                    label = { Text(tr(R.string.shifty_interval_chip, interval)) },
                                    modifier = Modifier.testTag("shifty_setup_interval_$interval")
                                )
                            }
                        }
                        if (!isBalancedOrder) {
                            Text(
                                text = tr(R.string.shifty_balance_tip),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                    ShiftyShiftOptionsPanel(
                        lineShiftsEnabled = lineShiftsEnabled,
                        ringRotationEnabled = ringRotationEnabled,
                        ringCenterOnly = ringCenterOnly,
                        tagPrefix = "shifty_setup",
                        onChange = { lines, rings, centerOnly ->
                            lineShiftsEnabled = lines
                            ringRotationEnabled = rings
                            ringCenterOnly = centerOnly
                        }
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = tr(R.string.shifty_setup_board_label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (size in listOf(9, 11, 15)) {
                                FilterChip(
                                    selected = selectedBoardSize == size,
                                    onClick = { selectedBoardSize = size },
                                    label = { Text("${size}×${size}") },
                                    modifier = Modifier.testTag("shifty_setup_size_$size")
                                )
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = tr(R.string.shifty_setup_mode_label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(
                                selected = selectedMode == 0,
                                onClick = { selectedMode = 0 },
                                label = { Text(tr(R.string.shifty_mode_vs_ai, currentAiTier)) },
                                modifier = Modifier.testTag("shifty_setup_mode_ai")
                            )
                            FilterChip(
                                selected = selectedMode == 1,
                                onClick = { selectedMode = 1 },
                                label = { Text(tr(R.string.shifty_mode_pass_play)) },
                                modifier = Modifier.testTag("shifty_setup_mode_pnp")
                            )
                            FilterChip(
                                selected = selectedMode == 2,
                                onClick = { selectedMode = 2 },
                                label = { Text(tr(R.string.shifty_mode_solo)) },
                                modifier = Modifier.testTag("shifty_setup_mode_solo")
                            )
                        }
                    }
                    HorizontalDivider()
                    FilledTonalButton(
                        onClick = {
                            showShiftySetupDialog = false
                            onOpenShiftyLobby(
                                selectedInterval,
                                selectedBoardSize,
                                lineShiftsEnabled,
                                ringRotationEnabled,
                                ringCenterOnly
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("shifty_setup_multiplayer_lobby_btn")
                    ) {
                        Icon(AppIcons.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = tr(R.string.shifty_setup_multiplayer_lobby_btn),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showShiftySetupDialog = false
                        launchNewGame {
                            onStartShiftyMatch(
                                selectedInterval,
                                selectedBoardSize,
                                selectedMode,
                                currentAiTier,
                                lineShiftsEnabled,
                                ringRotationEnabled,
                                ringCenterOnly
                            )
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shifty_setup_start_btn")
                ) {
                    Text(tr(R.string.shifty_start_btn))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showShiftySetupDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.action_cancel))
                }
            }
        )
    }
}



