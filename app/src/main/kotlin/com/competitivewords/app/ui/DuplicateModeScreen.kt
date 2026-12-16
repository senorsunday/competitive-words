package com.competitivewords.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchShareCardFormatter
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.Tile
import com.competitivewords.core.tiles.LanguageRegistry

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DuplicateModeScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val session = uiState.duplicateSession
    val drafts = uiState.duplicateDrafts
    val preview = uiState.duplicatePreview
    val dupStats = uiState.duplicateStats
    val a11y = uiState.accessibilitySettings
    val systemDark = isSystemInDarkTheme()
    val isDark = when (a11y.themePreference) {
        ThemePreference.SYSTEM -> systemDark
        ThemePreference.LIGHT -> false
        ThemePreference.DARK -> true
    }

    var cursor by remember(session?.sessionId) {
        mutableStateOf(session?.board?.startZone?.squares()?.firstOrNull() ?: Coord(7, 7))
    }
    var axis by remember(session?.sessionId) { mutableStateOf(Axis.HORIZONTAL) }
    var stepDir by remember(session?.sessionId) { mutableIntStateOf(1) }
    var scale by remember(session?.sessionId) { mutableStateOf(1f) }
    var pan by remember(session?.sessionId) { mutableStateOf(Offset.Zero) }
    var pendingBlank by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }
    var showRoundLog by remember(session?.sessionId) { mutableStateOf(false) }
    var showLeaveConfirm by remember(session?.sessionId) { mutableStateOf(false) }
    var inspectedTile by remember(session?.sessionId) { mutableStateOf<PlayedTileInspection?>(null) }
    val hasActiveProgress = session != null && !session.isFinished && (session.history.isNotEmpty() || drafts.isNotEmpty())

    fun advanceCursorFrom(
        board: com.competitivewords.core.model.Board,
        occupiedDraftCoords: Set<Coord>,
        start: Coord
    ) {
        var nextProbe: Coord? = start
        var advSteps = 0
        while (advSteps < board.width + board.height) {
            val curr = nextProbe ?: break
            val nx = if (axis == Axis.HORIZONTAL) curr.x + stepDir else curr.x
            val ny = if (axis == Axis.VERTICAL) curr.y + stepDir else curr.y
            val candidate = board.topology.normalize(nx, ny, board.width, board.height) ?: break
            if (board.isBlocked(candidate)) break
            nextProbe = candidate
            if (board.tileAt(candidate) == null && candidate !in occupiedDraftCoords) {
                cursor = candidate
                break
            }
            advSteps++
        }
    }

    fun shareDuplicateCard() {
        val s = session ?: return
        val card = MatchShareCardFormatter.formatDuplicateCard(s)
        try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, s.ruleset.name)
                putExtra(Intent.EXTRA_TEXT, card)
            }
            context.startActivity(Intent.createChooser(sendIntent, null))
        } catch (_: Throwable) {}
    }

    LaunchedEffect(Unit) {
        if (uiState.duplicateSession == null) {
            val aiTier = uiState.lobbySeats.firstOrNull { it.aiTier != null }?.aiTier ?: 6
            viewModel.startDuplicateMatch(aiTier)
        }
    }

    BackHandler(enabled = showRoundLog || hasActiveProgress) {
        if (showRoundLog) {
            showRoundLog = false
        } else if (hasActiveProgress) {
            showLeaveConfirm = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.dup_screen_title),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (hasActiveProgress) {
                                showLeaveConfirm = true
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
                    if (session != null && session.history.isNotEmpty()) {
                        IconButton(onClick = { showRoundLog = !showRoundLog }) {
                            Icon(AppIcons.History, contentDescription = tr(R.string.dup_round_log_title))
                        }
                        IconButton(onClick = { shareDuplicateCard() }) {
                            Icon(Icons.Default.Share, contentDescription = tr(R.string.dup_share_btn))
                        }
                    }
                    IconButton(onClick = {
                        val tier = session?.aiTier ?: 6
                        viewModel.startDuplicateMatch(tier)
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = tr(R.string.dup_new_btn))
                    }
                }
            )
        }
    ) { pad ->
        if (session == null) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        val draftMap = remember(drafts) { drafts.associateBy { it.coord } }
        val usedIds = remember(drafts) { drafts.map { it.tile.id }.toSet() }
        val remainingRack = remember(session.sharedRack, usedIds) {
            session.sharedRack.filterNot { it.id in usedIds }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Scoreboard, Persistent Personal Best & Round Header
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            tr(R.string.dup_round_label, session.roundNumber),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            tr(R.string.dup_score_line, session.humanTotalScore, session.aiTotalScore, session.efficiencyPercent),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    val lastRound = session.history.lastOrNull()
                    if (lastRound != null) {
                        val hWords = lastRound.humanWords.joinToString("+").ifBlank { "—" }
                        val aWords = lastRound.aiWords.joinToString("+").ifBlank { "—" }
                        Text(
                            tr(R.string.dup_round_outcome, lastRound.roundNumber, hWords, lastRound.humanScore, aWords, lastRound.aiScore),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            tr(R.string.dup_banner_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    if (session.isSandboxBranch) {
                        Text(
                            tr(R.string.dup_sandbox_branch_note),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("dup_sandbox_branch_badge")
                        )
                    } else if (dupStats.matchesCompleted > 0) {
                        Text(
                            tr(R.string.dup_stats_line, dupStats.matchesCompleted, dupStats.bestEfficiencyPercent, dupStats.bestHumanScore),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Round-by-Round Comparison Log (when toggled on)
            if (showRoundLog && session.history.isNotEmpty()) {
                OutlinedCard(modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            tr(R.string.dup_round_log_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(session.history.asReversed()) { r ->
                                val hW = r.humanWords.joinToString("+").ifBlank { "—" }
                                val aW = r.aiWords.joinToString("+").ifBlank { "—" }
                                Text(
                                    tr(R.string.dup_round_outcome, r.roundNumber, hW, r.humanScore, aW, r.aiScore),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            // Shared Board Canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                InteractiveBoardCanvas(
                    board = session.board,
                    draftMap = draftMap,
                    selectedCursor = cursor,
                    cursorAxis = axis,
                    cursorStepDir = stepDir,
                    isDark = isDark,
                    highContrast = a11y.highContrast,
                    scale = scale,
                    pan = pan,
                    lastPlayTurn = (session.roundNumber - 1).takeIf { it > 0 },
                    mysteryBonusSquares = session.ruleset.mysteryBonusSquares && !session.isFinished,
                    onTransform = { z, d ->
                        scale = (scale * z).coerceIn(1f, 5f)
                        pan = if (scale <= 1.01f) Offset.Zero else pan + d
                    },
                    onTapSquare = { coord ->
                        if (session.board.isBlocked(coord)) return@InteractiveBoardCanvas
                        if (draftMap.containsKey(coord)) {
                            if (uiState.duplicateLoading) return@InteractiveBoardCanvas
                            viewModel.removeDuplicateDraftAt(coord)
                            cursor = coord
                        } else if (session.board.tileAt(coord) != null) {
                            val synthetic = DuplicateMatchEngine.asSyntheticMatchState(session)
                            TileInspector.inspectPlayedTile(synthetic, coord)?.let { inspectedTile = it }
                        } else if (cursor == coord) {
                            val allowed = buildList {
                                add(Axis.HORIZONTAL to 1)
                                add(Axis.VERTICAL to 1)
                                if (session.ruleset.allowReverseHorizontal) add(Axis.HORIZONTAL to -1)
                                if (session.ruleset.allowReverseVertical) add(Axis.VERTICAL to -1)
                            }
                            val idx = allowed.indexOf(axis to stepDir)
                            val (nextAxis, nextDir) = allowed[(idx + 1) % allowed.size]
                            axis = nextAxis
                            stepDir = nextDir
                        } else {
                            cursor = coord
                        }
                    }
                )
            }

            if (session.isFinished) {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            tr(R.string.dup_finished_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            tr(R.string.dup_score_line, session.humanTotalScore, session.aiTotalScore, session.efficiencyPercent),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(onClick = { shareDuplicateCard() }) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.dup_share_btn))
                            }
                            Button(onClick = { viewModel.startDuplicateMatch(session.aiTier) }) {
                                Text(tr(R.string.dup_new_btn))
                            }
                        }
                    }
                }
            } else {
                // Live Preview Line
                val previewText = when (preview) {
                    is MatchEngine.MovePreviewResult.Valid ->
                        "${preview.formedWords.joinToString(" + ") { it.displayLabel() }}  (+${preview.totalScore})"
                    is MatchEngine.MovePreviewResult.Invalid -> preview.reason
                    else -> ""
                }
                if (previewText.isNotEmpty()) {
                    Text(
                        previewText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (preview is MatchEngine.MovePreviewResult.Valid) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (session.ruleset.mysteryBonusSquares && preview is MatchEngine.MovePreviewResult.Valid) {
                        Text(
                            tr(R.string.dup_mystery_preview_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Shared Rack Tiles (scrolls on narrow windows so every tile stays reachable)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                ) {
                    remainingRack.forEach { tile ->
                        Surface(
                            color = BoardPalette.tileFaceColor(a11y.tileTheme),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.5.dp, BoardPalette.tileBorderColor(a11y.tileTheme)),
                            modifier = Modifier
                                .size(46.dp)
                                .clickable(enabled = !uiState.duplicateLoading) {
                                    var target: Coord? = cursor
                                    var steps = 0
                                    while (
                                        target != null &&
                                        (session.board.tileAt(target) != null || session.board.isBlocked(target) || draftMap.containsKey(target)) &&
                                        steps < session.board.width + session.board.height
                                    ) {
                                        val nx = if (axis == Axis.HORIZONTAL) target.x + stepDir else target.x
                                        val ny = if (axis == Axis.VERTICAL) target.y + stepDir else target.y
                                        target = session.board.topology.normalize(nx, ny, session.board.width, session.board.height)
                                        steps++
                                    }
                                    if (target != null && session.board.tileAt(target) == null && !session.board.isBlocked(target) && !draftMap.containsKey(target)) {
                                        if (tile.isBlank) {
                                            pendingBlank = target to tile
                                        } else {
                                            viewModel.placeDuplicateDraft(target, tile, null)
                                            advanceCursorFrom(session.board, draftMap.keys + target, target)
                                        }
                                    }
                                }
                        ) {
                            val tileText = BoardPalette.tileTextColor(a11y.tileTheme)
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

                // Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { viewModel.recallDuplicateDrafts() },
                        enabled = drafts.isNotEmpty() && !uiState.duplicateLoading,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(AppIcons.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    OutlinedButton(
                        onClick = { viewModel.submitDuplicateRound(isPass = true) },
                        enabled = !uiState.duplicateLoading,
                        modifier = Modifier.weight(0.9f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(tr(R.string.dup_pass_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = { viewModel.submitDuplicateRound(isPass = false) },
                        enabled = preview is MatchEngine.MovePreviewResult.Valid && !uiState.duplicateLoading,
                        modifier = Modifier.weight(1.2f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        if (uiState.duplicateLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text(tr(R.string.dup_play_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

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
                            enabled = !uiState.duplicateLoading,
                            onClick = {
                                viewModel.placeDuplicateDraft(coord, tile, sym)
                                session?.let { s ->
                                    advanceCursorFrom(s.board, drafts.map { it.coord }.toSet() + coord, coord)
                                }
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

    inspectedTile?.let { inspection ->
        PlayedTileInspectionDialog(
            inspection = inspection,
            highContrast = a11y.highContrast,
            languageCode = session?.ruleset?.languageCodes?.firstOrNull() ?: "en",
            onDismiss = { inspectedTile = null }
        )
    }

    if (showLeaveConfirm) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirm = false },
            modifier = Modifier.testTag("dup_leave_confirm_dialog"),
            title = { Text(tr(R.string.dup_leave_dialog_title)) },
            text = { Text(tr(R.string.dup_leave_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showLeaveConfirm = false
                        onBack()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("dup_leave_confirm_btn")
                ) {
                    Text(tr(R.string.dup_leave_confirm_btn))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLeaveConfirm = false },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("dup_leave_stay_btn")
                ) {
                    Text(tr(R.string.dup_leave_stay_btn))
                }
            }
        )
    }
}
