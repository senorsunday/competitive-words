package com.competitivewords.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.SpecialModesEngine
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.model.*
import kotlinx.coroutines.delay

/**
 * Dedicated screen for the 5 isolated strategic Multiplayer & Bot modes:
 * - Territory / Area Control
 * - Draft Mode (Open 6-Tile Market)
 * - Bomb / Hot-Potato Squares
 * - Co-op Crossword (Shared Score Goal + Tile Gifting)
 * - King of the Hill (Moving 3×3 Crown Zone)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpecialModesScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onExitToHome: () -> Unit = onBack
) {
    val isDark = resolveDarkTheme(uiState.accessibilitySettings)
    val session = uiState.specialModeSession
    val busy = uiState.specialModeBusy

    var drafts by remember(session?.sessionId, session?.matchState?.turnNumber) {
        mutableStateOf<List<DraftPlacement>>(emptyList())
    }
    var selectedTileId by remember(session?.sessionId, session?.matchState?.turnNumber) {
        mutableStateOf<Int?>(null)
    }
    var pendingBlankCoord by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }
    var showGiftDialog by remember { mutableStateOf(false) }
    var showSwapDialog by remember { mutableStateOf(false) }
    var showThemeWordsDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    // A pass-and-play game opened again from Home starts covered, because anyone could have opened it.
    var handoffHiddenForSeat by remember(session?.sessionId) {
        mutableStateOf(
            session?.takeIf { game ->
                !game.isFinished && game.matchState.turnHistory.isNotEmpty() &&
                    game.activeSeat.kind == PlayerKind.HUMAN &&
                    game.matchState.seats.count { it.kind == PlayerKind.HUMAN } >= 2
            }?.activeSeatIndex
        )
    }

    // Detect pass-and-play handoff when active human seat changes between 2+ human seats
    val humanSeatCount = session?.matchState?.seats?.count { it.kind == PlayerKind.HUMAN } ?: 0
    var lastSeenHumanSeat by remember(session?.sessionId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.isFinished) {
        if (session != null && !session.isFinished && humanSeatCount >= 2 && session.activeSeat.kind == PlayerKind.HUMAN) {
            if (lastSeenHumanSeat != null && lastSeenHumanSeat != session.activeSeatIndex) {
                handoffHiddenForSeat = session.activeSeatIndex
            }
            lastSeenHumanSeat = session.activeSeatIndex
        }
    }

    // Automatically run AI turn when an AI seat is active (or drafting)
    LaunchedEffect(session?.sessionId, session?.activeSeatIndex, session?.awaitingDraftPick, session?.isFinished, busy) {
        if (session != null && !session.isFinished && !busy) {
            val isAiActive = if (session.awaitingDraftPick) {
                val ds = session.pendingDraftSeatIndex
                ds != null && session.matchState.seats.getOrNull(ds)?.kind == PlayerKind.AI
            } else {
                session.activeSeat.kind == PlayerKind.AI
            }
            if (isAiActive) {
                delay(450L)
                viewModel.runSpecialModeAiTurn()
            }
        }
    }

    val preview = remember(session, drafts) {
        if (session == null || drafts.isEmpty()) null
        else viewModel.previewSpecialModePlay(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
    }

    pendingBlankCoord?.let { (coord, tile) ->
        BlankSymbolChooserDialog(
            languageCode = session?.matchState?.ruleset?.languageCodes?.firstOrNull() ?: "en",
            onChoose = { sym ->
                drafts = drafts + DraftPlacement(coord, tile, sym)
                selectedTileId = null
                pendingBlankCoord = null
            },
            onDismiss = { pendingBlankCoord = null }
        )
    }

    if (showGiftDialog && session != null && session.modeKind == SpecialModeKind.COOP_CROSSWORD) {
        val activeRack = session.matchState.racks[session.activeSeatIndex].orEmpty()
        AlertDialog(
            onDismissRequest = { showGiftDialog = false },
            title = { Text(tr(R.string.coop_gift_dialog_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr(R.string.coop_gift_dialog_desc), style = MaterialTheme.typography.bodySmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (t in activeRack) {
                            FilledTonalButton(
                                onClick = {
                                    drafts = emptyList()
                                    selectedTileId = null
                                    viewModel.giftSpecialModeTile(t.id)
                                    showGiftDialog = false
                                },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Text(if (t.isBlank) "★" else "${t.symbol} (${t.points})", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showGiftDialog = false }) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    if (showExportDialog && session != null) {
        val ms = session.matchState
        val syntheticEntry = remember(session.sessionId, ms.turnNumber, ms.scores) {
            MatchHistoryEntry(
                matchId = session.sessionId,
                rulesetName = ms.ruleset.name,
                boardSizeLabel = "${ms.board.width}×${ms.board.height}",
                topologyLabel = ms.board.topology.label,
                completedEpochMs = System.currentTimeMillis(),
                playerNamesBySeat = ms.seats.associate { it.seatIndex to it.displayName },
                playerIdsBySeat = ms.seats.associate { it.seatIndex to it.playerId },
                finalScores = ms.scores,
                highestWord = ms.turnHistory.flatMap { it.formedWords }.maxByOrNull { it.score }?.word ?: "—",
                highestWordScore = ms.turnHistory.flatMap { it.formedWords }.maxByOrNull { it.score }?.score ?: 0,
                totalTurns = ms.turnNumber,
                endReason = ms.endReason ?: "Finished",
                finalBoard = ms.board,
                // Plays and non-plays are stored apart; the export merges them so each turn appears once.
                playTurnRecords = ms.turnHistory.filter { it.action is com.competitivewords.core.model.TurnAction.PlayWords },
                nonPlayTurnRecords = ms.turnHistory.filter { it.action !is com.competitivewords.core.model.TurnAction.PlayWords },
                removedTiles = ms.removedTiles,
                rulesetSnapshot = ms.ruleset,
                seatsSnapshot = ms.seats,
                teamWon = session.teamResult()
            )
        }
        ReplayExportDialog(
            entry = syntheticEntry,
            onDismiss = { showExportDialog = false }
        )
    }

    if (showSwapDialog && session != null && session.modeKind == SpecialModeKind.THEME_MODE) {
        val activeRack = session.matchState.racks[session.activeSeatIndex].orEmpty()
        var selectedSwapIds by remember(session.sessionId, session.matchState.turnNumber) {
            mutableStateOf<Set<Int>>(emptySet())
        }
        val maxSwap = session.remainingBag.size.coerceAtMost(activeRack.size)
        AlertDialog(
            onDismissRequest = { showSwapDialog = false },
            title = { Text(tr(R.string.theme_swap_dialog_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (t in activeRack) {
                            val checked = t.id in selectedSwapIds
                            FilterChip(
                                selected = checked,
                                onClick = {
                                    selectedSwapIds = if (checked) {
                                        selectedSwapIds - t.id
                                    } else if (selectedSwapIds.size < maxSwap) {
                                        selectedSwapIds + t.id
                                    } else {
                                        selectedSwapIds
                                    }
                                },
                                label = {
                                    Text(
                                        if (t.isBlank) "★" else "${t.symbol} (${t.points})",
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = selectedSwapIds.isNotEmpty(),
                    onClick = {
                        drafts = emptyList()
                        selectedTileId = null
                        viewModel.swapSpecialModeTiles(selectedSwapIds.toList())
                        showSwapDialog = false
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("theme_swap_confirm_btn")
                ) {
                    Text(tr(R.string.theme_swap_confirm, selectedSwapIds.size))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSwapDialog = false }) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    if (showThemeWordsDialog && session != null && session.modeKind == SpecialModeKind.THEME_MODE) {
        val activeCustom = session.customTheme
        val activeCategory = session.themeCategory ?: ThemeModeEngine.ThemeCategory.FOODS
        val themeDisplayName = activeCustom?.name ?: tr(themeCategoryLabelRes(activeCategory))
        val allWords = remember(activeCustom?.id, activeCustom?.words, activeCategory) {
            val base = activeCustom?.words ?: ThemeModeEngine.wordsFor(activeCategory)
            base.sortedWith(compareBy<String> { it.length }.thenBy { it })
        }
        var query by remember(activeCustom?.id, activeCategory) { mutableStateOf("") }
        val filtered = remember(allWords, query) {
            val q = query.trim().uppercase()
            if (q.isEmpty()) allWords.take(120) else allWords.filter { q in it }.take(120)
        }
        AlertDialog(
            onDismissRequest = { showThemeWordsDialog = false },
            title = {
                Text(
                    tr(
                        R.string.theme_words_dialog_title,
                        themeDisplayName,
                        allWords.size
                    ),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(tr(R.string.theme_words_search_hint)) },
                        modifier = Modifier.fillMaxWidth().testTag("theme_words_search_input")
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (w in filtered) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = w,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemeWordsDialog = false }) { Text(tr(R.string.action_close)) }
            }
        )
    }

    val activeKind = session?.modeKind ?: uiState.selectedSpecialModeSetupKind
    val titleRes = when (activeKind) {
        SpecialModeKind.TERRITORY -> R.string.mode_territory_title
        SpecialModeKind.DRAFT -> R.string.mode_draft_title
        SpecialModeKind.BOMB_SQUARES -> R.string.mode_bombs_title
        SpecialModeKind.COOP_CROSSWORD -> R.string.mode_coop_title
        SpecialModeKind.KING_OF_THE_HILL -> R.string.mode_koth_title
        SpecialModeKind.THEME_MODE -> R.string.mode_theme_title
        null -> R.string.in_development_modes_title
    }

    // Back in the middle of a game keeps it for Home; a finished game goes back to the mode's setup.
    val gameInProgress = session != null && !session.isFinished
    val returnToSubmenuOnBack = session?.isFinished == true && uiState.selectedSpecialModeSetupKind != null
    var showAbandonConfirm by remember(session?.sessionId) { mutableStateOf(false) }
    fun handleBack() {
        when {
            gameInProgress -> {
                viewModel.leaveSpecialModeGame()
                onExitToHome()
            }
            returnToSubmenuOnBack -> {
                drafts = emptyList()
                selectedTileId = null
                viewModel.exitSpecialModeToSetup()
            }
            else -> onBack()
        }
    }
    BackHandler(enabled = gameInProgress || returnToSubmenuOnBack) { handleBack() }

    if (showAbandonConfirm && session != null) {
        AlertDialog(
            onDismissRequest = { showAbandonConfirm = false },
            title = { Text(tr(R.string.saved_games_abandon_title)) },
            text = { Text(tr(R.string.saved_games_abandon_body, tr(titleRes), session.matchState.turnNumber)) },
            confirmButton = {
                Button(
                    onClick = {
                        showAbandonConfirm = false
                        drafts = emptyList()
                        selectedTileId = null
                        viewModel.exitSpecialModeToSetup()
                        if (uiState.selectedSpecialModeSetupKind == null) onExitToHome()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("special_mode_abandon_btn")
                ) { Text(tr(R.string.saved_games_remove_btn)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAbandonConfirm = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            AppScreenTopBar(
                title = tr(titleRes),
                onBack = { handleBack() },
                actions = {
                    if (gameInProgress) {
                        TextButton(
                            onClick = { showAbandonConfirm = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("special_mode_end_btn")
                        ) {
                            Text(tr(R.string.ffa_end_match_btn), maxLines = 1)
                        }
                    }
                    if (session != null) {
                        if (session.matchState.board.placedTiles.isNotEmpty()) {
                            IconButton(
                                onClick = { showExportDialog = true },
                                modifier = Modifier.size(48.dp).testTag("special_mode_export_btn")
                            ) {
                                Icon(Icons.Default.Share, tr(R.string.replay_export_dialog_title))
                            }
                        }
                        IconButton(
                            onClick = {
                                drafts = emptyList()
                                selectedTileId = null
                                viewModel.restartSpecialMode()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, tr(R.string.match_btn_rematch))
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (session == null) {
            SpecialModeSetupSubmenu(
                uiState = uiState,
                viewModel = viewModel,
                modifier = Modifier.fillMaxSize().padding(pad)
            )
            return@Scaffold
        }

        val ms = session.matchState
        val activeSeat = session.activeSeat
        val isHumanTurn = activeSeat.kind == PlayerKind.HUMAN && !session.isFinished
        val activeRack = ms.racks[session.activeSeatIndex].orEmpty()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Mode-Specific Header / Scoreboard
            when (session.modeKind) {
                SpecialModeKind.COOP_CROSSWORD -> {
                    val teamScore = session.combinedTeamScore()
                    val progress = (teamScore.toFloat() / session.coopTargetScore.coerceAtLeast(1)).coerceIn(0f, 1f)
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    tr(R.string.coop_team_progress, teamScore, session.coopTargetScore),
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    tr(R.string.special_bag_count, session.remainingBag.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                ms.seats.forEach { seat ->
                                    val sc = ms.scores[seat.seatIndex] ?: 0
                                    val gifts = session.giftsRemainingBySeat[seat.seatIndex] ?: 0
                                    Text(
                                        "${seat.displayName}: $sc (🎁$gifts)",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (seat.seatIndex == session.activeSeatIndex) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ms.seats.forEach { seat ->
                                    val isCur = seat.seatIndex == session.activeSeatIndex && !session.isFinished
                                    val sc = ms.scores[seat.seatIndex] ?: 0
                                    Surface(
                                        color = if (isCur) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                            Text(
                                                seat.displayName,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text("$sc", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                            if (session.modeKind == SpecialModeKind.TERRITORY) {
                                                Text(
                                                    tr(
                                                        R.string.territory_seat_stats,
                                                        session.claimedCountFor(seat.seatIndex),
                                                        session.largestClusterFor(seat.seatIndex)
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                val modeStatus = when (session.modeKind) {
                                    SpecialModeKind.TERRITORY -> tr(R.string.territory_rule_banner)
                                    SpecialModeKind.DRAFT -> tr(R.string.draft_rule_banner, session.marketTiles.size)
                                    SpecialModeKind.BOMB_SQUARES -> tr(R.string.bombs_rule_banner, session.bombsByCoord.size)
                                    SpecialModeKind.KING_OF_THE_HILL -> tr(R.string.koth_rule_banner, session.turnsUntilCrownMoves)
                                    SpecialModeKind.THEME_MODE -> {
                                        val activeCustom = session.customTheme
                                        if (activeCustom != null) {
                                            tr(
                                                R.string.theme_rule_banner,
                                                activeCustom.name,
                                                activeCustom.words.size,
                                                session.themeRackSize
                                            )
                                        } else {
                                            val activeCategory = session.themeCategory ?: ThemeModeEngine.ThemeCategory.FOODS
                                            tr(
                                                R.string.theme_rule_banner,
                                                tr(themeCategoryLabelRes(activeCategory)),
                                                ThemeModeEngine.wordsFor(activeCategory).size,
                                                session.themeRackSize
                                            )
                                        }
                                    }
                                    SpecialModeKind.COOP_CROSSWORD -> ""
                                }
                                Text(
                                    modeStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    tr(R.string.special_bag_count, ms.remainingBagCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Event alert banner (steals, bomb blasts, crown moves, gifts)
            session.lastEventMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Match Finished summary card
            if (session.isFinished) {
                val winner = ms.seats.maxByOrNull { ms.scores[it.seatIndex] ?: 0 }
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val headline = if (session.modeKind == SpecialModeKind.COOP_CROSSWORD) {
                            if (session.coopVictory) tr(R.string.coop_victory_title) else tr(R.string.coop_ended_title)
                        } else {
                            tr(R.string.special_winner_title, winner?.displayName ?: "—", ms.scores[winner?.seatIndex ?: 0] ?: 0)
                        }
                        Text(headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (session.modeKind == SpecialModeKind.TERRITORY && session.territoryBonusBySeat.isNotEmpty()) {
                            val bonusSummary = ms.seats.joinToString(" • ") { s ->
                                "${s.displayName} +${session.territoryBonusBySeat[s.seatIndex] ?: 0}"
                            }
                            Text(tr(R.string.territory_end_bonus_line, bonusSummary), style = MaterialTheme.typography.bodySmall)
                        }
                        SideBySideOrStacked {
                            OutlinedButton(
                                onClick = { showExportDialog = true },
                                shape = FullLabelShape,
                                contentPadding = FullLabelPadding,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Share, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                FullButtonLabel(tr(R.string.replay_export_dialog_title))
                            }
                            Button(
                                onClick = { drafts = emptyList(); viewModel.restartSpecialMode() },
                                shape = FullLabelShape,
                                contentPadding = FullLabelPadding,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                FullButtonLabel(tr(R.string.match_btn_rematch))
                            }
                        }
                    }
                }
            }

            // Draft Market Strip (Always visible in Draft Mode; interactive when drafting!)
            if (session.modeKind == SpecialModeKind.DRAFT && !session.isFinished) {
                val canDraftNow = session.awaitingDraftPick && isHumanTurn
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = if (canDraftNow) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (canDraftNow) tr(R.string.draft_pick_prompt, session.pendingDraftCount)
                                else tr(R.string.draft_market_heading),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            if (canDraftNow) {
                                TextButton(onClick = { viewModel.autoPickSpecialModeDraft() }) {
                                    Text(tr(R.string.draft_autopick_btn))
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                        ) {
                            val tileTheme = uiState.accessibilitySettings.tileTheme
                            val tileFace = BoardPalette.tileFaceColor(tileTheme)
                            val tileInk = BoardPalette.tileTextColor(tileTheme)
                            val tileBorder = BoardPalette.tileBorderColor(tileTheme)
                            for (tile in session.marketTiles) {
                                val tileDesc = if (tile.isBlank) {
                                    tr(R.string.match_a11y_blank_tile, tile.points)
                                } else {
                                    tr(R.string.match_a11y_letter_tile, tile.symbol, tile.points)
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = tileFace,
                                    border = BorderStroke(
                                        width = if (canDraftNow) 2.dp else 1.dp,
                                        color = if (canDraftNow) MaterialTheme.colorScheme.primary else tileBorder
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = tileDesc
                                        }
                                        .clickable(enabled = canDraftNow, role = Role.Button) {
                                            viewModel.pickSpecialModeDraftTile(tile.id)
                                        }
                                        .testTag("draft_market_tile_${tile.id}")
                                ) {
                                    Box(Modifier.fillMaxSize()) {
                                        Text(
                                            if (tile.isBlank) "★" else tile.symbol,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = tileInk,
                                            modifier = Modifier.align(Alignment.Center)
                                        )
                                        if (tile.points > 0) {
                                            Text(
                                                tile.points.toString(),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = tileInk.copy(alpha = 0.82f),
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Interactive Board
            InteractiveMiniBoardCanvas(
                board = ms.board,
                drafts = drafts,
                territoryOwnerByCoord = if (session.modeKind == SpecialModeKind.TERRITORY) session.territoryOwnerByCoord else emptyMap(),
                bombsByCoord = if (session.modeKind == SpecialModeKind.BOMB_SQUARES) session.bombsByCoord else emptyMap(),
                crownZoneCoords = if (session.modeKind == SpecialModeKind.KING_OF_THE_HILL) session.crownZoneCoords() else emptySet(),
                crownCenter = if (session.modeKind == SpecialModeKind.KING_OF_THE_HILL) session.crownCenter else null,
                isDark = isDark,
                onTapCell = { coord ->
                    if (!isHumanTurn || session.awaitingDraftPick || handoffHiddenForSeat != null) return@InteractiveMiniBoardCanvas
                    val existing = drafts.firstOrNull { it.coord == coord }
                    if (existing != null) {
                        drafts = drafts.filterNot { it.coord == coord }
                        return@InteractiveMiniBoardCanvas
                    }
                    if (ms.board.placedTiles[coord] != null) return@InteractiveMiniBoardCanvas
                    val tile = activeRack.firstOrNull { it.id == selectedTileId }
                        ?: activeRack.firstOrNull { t -> drafts.none { it.tile.id == t.id } }
                        ?: return@InteractiveMiniBoardCanvas
                    if (tile.isBlank) {
                        pendingBlankCoord = coord to tile
                    } else {
                        drafts = drafts + DraftPlacement(coord, tile, null)
                        selectedTileId = null
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("special_mode_board")
            )

            // Handoff curtain for Pass-and-Play
            if (handoffHiddenForSeat == session.activeSeatIndex && isHumanTurn) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    PassAndPlayHandoffCard(
                        title = tr(R.string.match_handoff_title, activeSeat.displayName),
                        subtitle = tr(R.string.match_handoff_body, activeSeat.displayName),
                        readyButtonText = tr(R.string.match_handoff_ready),
                        onReady = { handoffHiddenForSeat = null }
                    )
                }
            } else if (!session.isFinished) {
                if (!isHumanTurn) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.special_ai_thinking, activeSeat.displayName))
                    }
                } else {
                    // Live play preview
                    when (preview) {
                        is MatchEngine.MovePreviewResult.Valid -> {
                            Text(
                                preview.formedWords.joinToString(" + ") { it.word } + " (+${preview.totalScore})",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        is MatchEngine.MovePreviewResult.Invalid -> {
                            Text(preview.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        else -> Unit
                    }

                    TactileRackBar(
                        rack = activeRack,
                        placedIds = drafts.map { it.tile.id }.toSet(),
                        selectedTileId = selectedTileId,
                        onSelectTile = { t -> selectedTileId = if (selectedTileId == t.id) null else t.id }
                    )

                    SideBySideOrStacked(spacing = 6.dp) {
                        OutlinedButton(
                            enabled = drafts.isNotEmpty(),
                            onClick = { drafts = emptyList(); selectedTileId = null },
                            shape = FullLabelShape,
                            contentPadding = FullLabelPadding,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) { FullButtonLabel(tr(R.string.match_recall)) }

                        OutlinedButton(
                            enabled = !session.awaitingDraftPick,
                            onClick = { drafts = emptyList(); selectedTileId = null; viewModel.passSpecialModeTurn() },
                            shape = FullLabelShape,
                            contentPadding = FullLabelPadding,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) { FullButtonLabel(tr(R.string.match_pass)) }

                        if (session.modeKind == SpecialModeKind.COOP_CROSSWORD) {
                            val giftsLeft = session.giftsRemainingBySeat[session.activeSeatIndex] ?: 0
                            FilledTonalButton(
                                enabled = giftsLeft > 0 && !session.giftedThisTurn && activeRack.isNotEmpty(),
                                onClick = { showGiftDialog = true },
                                shape = FullLabelShape,
                                contentPadding = FullLabelPadding,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("coop_gift_btn")
                            ) { FullButtonLabel(tr(R.string.coop_gift_btn, giftsLeft)) }
                        }

                        Button(
                            enabled = !session.awaitingDraftPick && preview is MatchEngine.MovePreviewResult.Valid,
                            onClick = {
                                viewModel.playSpecialMode(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
                                drafts = emptyList()
                                selectedTileId = null
                            },
                            shape = FullLabelShape,
                            contentPadding = FullLabelPadding,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("special_mode_play_btn")
                        ) {
                            Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            FullButtonLabel(tr(R.string.match_play_word))
                        }
                    }

                    if (session.modeKind == SpecialModeKind.THEME_MODE) {
                        SideBySideOrStacked {
                            FilledTonalButton(
                                enabled = session.remainingBag.isNotEmpty() && activeRack.isNotEmpty(),
                                onClick = { showSwapDialog = true },
                                shape = FullLabelShape,
                                contentPadding = FullLabelPadding,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("theme_swap_btn")
                            ) {
                                FullButtonLabel(tr(R.string.theme_swap_btn))
                            }
                            OutlinedButton(
                                onClick = { showThemeWordsDialog = true },
                                shape = FullLabelShape,
                                contentPadding = FullLabelPadding,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("theme_words_btn")
                            ) {
                                Icon(AppIcons.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                FullButtonLabel(tr(R.string.theme_words_btn))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecialModeSetupSubmenu(
    uiState: AppUiState,
    viewModel: AppViewModel,
    modifier: Modifier = Modifier
) {
    val lockedKind = uiState.selectedSpecialModeSetupKind
    var selectedMode by remember(lockedKind) { mutableStateOf(lockedKind ?: SpecialModeKind.THEME_MODE) }
    var passAndPlay by remember(selectedMode) { mutableStateOf(false) }
    var botOrExtraPlayers by remember(selectedMode) { mutableIntStateOf(1) }
    var aiTier by remember(selectedMode) {
        mutableIntStateOf(uiState.quickPlaySettings.aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL))
    }
    var coopTarget by remember(selectedMode) { mutableIntStateOf(uiState.lobbyCoopTargetScore) }
    var themeCategory by remember { mutableStateOf(uiState.lobbyThemeCategory) }
    var themeRackSize by remember { mutableIntStateOf(uiState.lobbyThemeRackSize) }

    val modeIcon = when (selectedMode) {
        SpecialModeKind.TERRITORY -> AppIcons.Map
        SpecialModeKind.DRAFT -> AppIcons.Style
        SpecialModeKind.BOMB_SQUARES -> AppIcons.Whatshot
        SpecialModeKind.COOP_CROSSWORD -> AppIcons.Groups
        SpecialModeKind.KING_OF_THE_HILL -> AppIcons.WorkspacePremium
        SpecialModeKind.THEME_MODE -> AppIcons.MenuBook
    }
    val modeTitleRes = when (selectedMode) {
        SpecialModeKind.TERRITORY -> R.string.mode_territory_title
        SpecialModeKind.DRAFT -> R.string.mode_draft_title
        SpecialModeKind.BOMB_SQUARES -> R.string.mode_bombs_title
        SpecialModeKind.COOP_CROSSWORD -> R.string.mode_coop_title
        SpecialModeKind.KING_OF_THE_HILL -> R.string.mode_koth_title
        SpecialModeKind.THEME_MODE -> R.string.mode_theme_title
    }
    val modeDescRes = when (selectedMode) {
        SpecialModeKind.TERRITORY -> R.string.special_mode_territory_desc
        SpecialModeKind.DRAFT -> R.string.special_mode_draft_desc
        SpecialModeKind.BOMB_SQUARES -> R.string.special_mode_bomb_desc
        SpecialModeKind.COOP_CROSSWORD -> R.string.special_mode_coop_desc
        SpecialModeKind.KING_OF_THE_HILL -> R.string.special_mode_koth_desc
        SpecialModeKind.THEME_MODE -> R.string.special_mode_theme_desc
    }
    val isCoop = selectedMode == SpecialModeKind.COOP_CROSSWORD
    val boardSize = if (selectedMode == SpecialModeKind.THEME_MODE) {
        ThemeModeEngine.BOARD_SIZE
    } else {
        SpecialModesEngine.BOARD_SIZE
    }

    ModeSetupScrollContainer(modifier = modifier) {
        ModeSetupHeroCard(
            icon = modeIcon,
            title = tr(modeTitleRes),
            subtitle = tr(modeDescRes),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            onContainerColor = MaterialTheme.colorScheme.onPrimaryContainer,
            badgeColor = MaterialTheme.colorScheme.primary,
            badgeContentColor = MaterialTheme.colorScheme.onPrimary,
            pillBadgeText = tr(R.string.in_development_badge),
            metaText = tr(R.string.lobby_board_summary, boardSize, boardSize),
            modifier = Modifier.testTag("special_mode_submenu_hero")
        )

        // Top-level Play Mode switcher directly beneath the Hero Card (matching all other mode menus)
        ModeSetupPlayModeTabs(
            options = listOf(
                ModeSetupTabOption(
                    value = false,
                    label = tr(R.string.special_mode_vs_bot),
                    testTag = "submenu_vs_bot_chip"
                ),
                ModeSetupTabOption(
                    value = true,
                    label = tr(R.string.special_mode_pass_and_play),
                    testTag = "submenu_pass_play_chip"
                )
            ),
            selected = passAndPlay,
            onSelect = { passAndPlay = it },
            rowTestTag = "submenu_play_mode_tabs"
        )

        if (lockedKind == null) {
            ModeSetupSectionCard(title = tr(R.string.in_development_modes_title)) {
                Text(
                    text = tr(R.string.in_development_modes_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                listOf(
                    Triple(SpecialModeKind.THEME_MODE, R.string.mode_theme_title, R.string.mode_theme_desc),
                    Triple(SpecialModeKind.TERRITORY, R.string.mode_territory_title, R.string.mode_territory_desc),
                    Triple(SpecialModeKind.DRAFT, R.string.mode_draft_title, R.string.mode_draft_desc),
                    Triple(SpecialModeKind.BOMB_SQUARES, R.string.mode_bombs_title, R.string.mode_bombs_desc),
                    Triple(SpecialModeKind.COOP_CROSSWORD, R.string.mode_coop_title, R.string.mode_coop_desc),
                    Triple(SpecialModeKind.KING_OF_THE_HILL, R.string.mode_koth_title, R.string.mode_koth_desc)
                ).forEach { (kind, titleR, descR) ->
                    ModeSetupSelectableOptionCard(
                        title = tr(titleR),
                        description = tr(descR),
                        selected = selectedMode == kind,
                        onClick = { selectedMode = kind },
                        testTag = "submenu_pick_${kind.name.lowercase()}"
                    )
                }
            }
        }

        // Mode-Specific Configuration Card
        if (selectedMode == SpecialModeKind.THEME_MODE) {
            ModeSetupSectionCard {
                ThemeModeSetupPanel(
                    selectedCategory = themeCategory,
                    customThemes = uiState.customThemeDictionaries,
                    selectedCustomThemeId = uiState.lobbySelectedCustomThemeId,
                    selectedRackSize = themeRackSize,
                    onSelectCategory = {
                        themeCategory = it
                        viewModel.setLobbyThemeCategory(it)
                    },
                    onSelectCustomTheme = { id ->
                        viewModel.selectLobbyCustomTheme(id)
                    },
                    onSaveCustomTheme = { name, rawWords, editingId ->
                        viewModel.saveCustomThemeDictionary(name, rawWords, editingId)
                    },
                    onDeleteCustomTheme = { id ->
                        viewModel.deleteCustomThemeDictionary(id)
                    },
                    onSelectRackSize = {
                        themeRackSize = it
                        viewModel.setLobbyThemeRackSize(it)
                    }
                )
            }
        }

        if (isCoop) {
            ModeSetupSectionCard(title = tr(R.string.special_mode_coop_goal_label)) {
                ModeSetupChipRow(
                    options = listOf(250, 350, 500).map { target ->
                        ModeSetupChipOption(
                            value = target,
                            label = "$target pts",
                            testTag = "submenu_coop_target_$target"
                        )
                    },
                    selected = coopTarget,
                    onSelect = { target ->
                        coopTarget = target
                        viewModel.setLobbyCoopTargetScore(target)
                    }
                )
            }
        }

        // Roster & AI Difficulty Setup Card (only shown when controls apply)
        if (!isCoop || !passAndPlay) {
            ModeSetupSectionCard {
                SpecialModeRosterControls(
                    isCoop = isCoop,
                    passAndPlay = passAndPlay,
                    botOrExtraPlayers = botOrExtraPlayers,
                    onSelectCount = { botOrExtraPlayers = it },
                    aiTier = aiTier,
                    onSelectAiTier = { aiTier = it },
                    minAiLevel = AiDifficulty.MIN_LEVEL,
                    maxAiLevel = AiDifficulty.MAX_LEVEL,
                    countTagPrefix = "submenu_count"
                )
            }
        }

        ModeSetupPrimaryActionButton(
            text = tr(R.string.lobby_start_game),
            testTag = "special_mode_launch_btn",
            busy = uiState.specialModeBusy,
            onClick = {
                val activeCustom = uiState.customThemeDictionaries.firstOrNull {
                    it.id == uiState.lobbySelectedCustomThemeId
                }
                viewModel.startSpecialModeWithRoster(
                    modeKind = selectedMode,
                    passAndPlay = passAndPlay,
                    botCount = botOrExtraPlayers,
                    aiTier = aiTier,
                    coopTargetScore = coopTarget,
                    themeCategory = themeCategory,
                    customTheme = activeCustom,
                    themeRackSize = themeRackSize
                )
            }
        )
    }
}

internal fun themeCategoryLabelRes(category: ThemeModeEngine.ThemeCategory): Int = when (category) {
    ThemeModeEngine.ThemeCategory.FOODS -> R.string.theme_cat_foods
    ThemeModeEngine.ThemeCategory.COUNTRIES -> R.string.theme_cat_countries
    ThemeModeEngine.ThemeCategory.EMOTIONS -> R.string.theme_cat_emotions
    ThemeModeEngine.ThemeCategory.ANIMALS -> R.string.theme_cat_animals
    ThemeModeEngine.ThemeCategory.SCIENCE_SPACE -> R.string.theme_cat_science
    ThemeModeEngine.ThemeCategory.SPORTS_GAMES -> R.string.theme_cat_sports
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemeModeSetupPanel(
    selectedCategory: ThemeModeEngine.ThemeCategory,
    customThemes: List<ThemeModeEngine.CustomThemeDictionary>,
    selectedCustomThemeId: String?,
    selectedRackSize: Int,
    onSelectCategory: (ThemeModeEngine.ThemeCategory) -> Unit,
    onSelectCustomTheme: (String) -> Unit,
    onSaveCustomTheme: (name: String, rawWords: String, editingId: String?) -> Unit,
    onDeleteCustomTheme: (String) -> Unit,
    onSelectRackSize: (Int) -> Unit
) {
    var showEditorDialog by remember { mutableStateOf(false) }
    var editingDictionary by remember { mutableStateOf<ThemeModeEngine.CustomThemeDictionary?>(null) }

    val activeCustom = remember(customThemes, selectedCustomThemeId) {
        customThemes.firstOrNull { it.id == selectedCustomThemeId }
    }

    val report = remember(activeCustom?.id, activeCustom?.updatedAtEpochMs, selectedCategory, selectedRackSize) {
        if (activeCustom != null) {
            ThemeModeEngine.analyzeBalance(
                customTheme = activeCustom,
                rackSize = selectedRackSize,
                samples = 70
            )
        } else {
            ThemeModeEngine.analyzeBalance(
                category = selectedCategory,
                rackSize = selectedRackSize,
                samples = 70
            )
        }
    }
    val gradeLabelRes = when (report.grade) {
        ThemeModeEngine.BalanceGrade.EXCELLENT -> R.string.theme_balance_excellent
        ThemeModeEngine.BalanceGrade.GOOD -> R.string.theme_balance_good
        ThemeModeEngine.BalanceGrade.TIGHT -> R.string.theme_balance_tight
        ThemeModeEngine.BalanceGrade.HARD -> R.string.theme_balance_hard
    }

    if (showEditorDialog) {
        CustomThemeDictionaryDialog(
            initialDictionary = editingDictionary,
            rackSize = selectedRackSize,
            onSave = { name, rawWords, editingId ->
                onSaveCustomTheme(name, rawWords, editingId)
            },
            onDelete = { id ->
                onDeleteCustomTheme(id)
            },
            onDismiss = {
                showEditorDialog = false
                editingDictionary = null
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = tr(R.string.theme_category_heading),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ThemeModeEngine.ThemeCategory.entries.forEach { cat ->
                FilterChip(
                    selected = activeCustom == null && selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text(tr(themeCategoryLabelRes(cat))) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_cat_${cat.name.lowercase()}")
                )
            }
        }

        // Custom Theme Dictionaries section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tr(R.string.custom_themes_section_heading),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            FilledTonalButton(
                onClick = {
                    editingDictionary = null
                    showEditorDialog = true
                },
                shape = FullLabelShape,
                contentPadding = FullLabelPadding,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("theme_create_custom_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                FullButtonLabel(tr(R.string.custom_theme_new_btn))
            }
        }

        if (customThemes.isEmpty()) {
            Text(
                text = tr(R.string.custom_themes_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                customThemes.forEach { dict ->
                    val isSelected = activeCustom?.id == dict.id
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectCustomTheme(dict.id) },
                        label = {
                            Text("${dict.name} (${dict.words.size})")
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("theme_custom_${dict.id}")
                    )
                }
            }
            if (activeCustom != null) {
                OutlinedButton(
                    onClick = {
                        editingDictionary = activeCustom
                        showEditorDialog = true
                    },
                    shape = FullLabelShape,
                    contentPadding = FullLabelPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_edit_custom_btn")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    FullButtonLabel(tr(R.string.custom_theme_edit_selected_btn, activeCustom.name))
                }
            }
        }

        Text(
            text = tr(R.string.theme_rack_size_heading),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            (ThemeModeEngine.MIN_RACK_SIZE..ThemeModeEngine.MAX_RACK_SIZE).forEach { sz ->
                FilterChip(
                    selected = selectedRackSize == sz,
                    onClick = { onSelectRackSize(sz) },
                    label = { Text(tr(R.string.theme_rack_size_chip, sz)) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_rack_size_$sz")
                )
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = tr(
                    R.string.theme_balance_summary,
                    report.wordCount,
                    report.openingPlayableRatePercent,
                    String.format(java.util.Locale.US, "%.1f", report.avgWordsPerOpeningRack),
                    report.blankCount,
                    tr(gradeLabelRes)
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
}
