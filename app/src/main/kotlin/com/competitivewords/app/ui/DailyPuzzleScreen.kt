package com.competitivewords.app.ui

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.engine.DailyPuzzleEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.Tile
import com.competitivewords.core.tiles.LanguageRegistry

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyPuzzleScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val isDark = resolveDarkTheme(uiState.accessibilitySettings)
    val highContrast = uiState.accessibilitySettings.highContrast
    val tileTheme = uiState.accessibilitySettings.tileTheme

    val spec = uiState.dailyPuzzle
    val loading = uiState.dailyPuzzleLoading
    val drafts = uiState.dailyPuzzleDrafts
    val draftMap = remember(drafts) { drafts.associateBy { it.coord } }
    val preview = uiState.dailyPuzzlePreview
    val attempt = uiState.dailyPuzzleAttempt
    val showOptimal = uiState.dailyPuzzleShowOptimal

    var selectedCursor by remember(spec?.isoDate) { mutableStateOf<Coord?>(null) }
    var cursorAxis by remember(spec?.isoDate) { mutableStateOf(Axis.HORIZONTAL) }
    var cursorStepDir by remember(spec?.isoDate) { mutableIntStateOf(1) }
    var scale by remember(spec?.isoDate) { mutableFloatStateOf(1f) }
    var pan by remember(spec?.isoDate) { mutableStateOf(Offset.Zero) }
    var pendingBlankPlacement by remember(spec?.isoDate) { mutableStateOf<Pair<Tile, Coord>?>(null) }

    LaunchedEffect(Unit) {
        if (uiState.dailyPuzzle == null && !uiState.dailyPuzzleLoading && !uiState.dailyPuzzleUnavailable) {
            viewModel.loadDailyPuzzle()
        }
    }

    fun advanceCursorFrom(start: Coord, axis: Axis, stepDir: Int) {
        val board = spec?.board ?: return
        var cur = start
        for (i in 0 until maxOf(board.width, board.height)) {
            val next = board.topology.step(cur, axis, stepDir, board.width, board.height) ?: break
            if (next == start) break
            if (board.tileAt(next) == null && next !in draftMap) {
                selectedCursor = next
                return
            }
            cur = next
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            tr(R.string.daily_puzzle_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (spec != null) {
                            val themeLabel = when (spec.theme) {
                                DailyPuzzleEngine.PuzzleTheme.CLASSIC_CROSSWORD -> tr(R.string.daily_puzzle_theme_classic)
                                DailyPuzzleEngine.PuzzleTheme.BONUS_HUNTER -> tr(R.string.daily_puzzle_theme_bonus)
                                DailyPuzzleEngine.PuzzleTheme.MIRROR_PALINDROME -> tr(R.string.daily_puzzle_theme_mirror)
                            }
                            Text(
                                text = "${spec.isoDate} • $themeLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(48.dp).testTag("daily_puzzle_back_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.action_back))
                    }
                },
                actions = {
                    if (spec != null && attempt != null && attempt.isValid) {
                        IconButton(
                            onClick = {
                                val text = DailyPuzzleEngine.formatShareCard(spec, attempt.score, attempt.starsEarned)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(intent, res.getString(R.string.daily_puzzle_share_btn)))
                            },
                            modifier = Modifier.size(48.dp).testTag("daily_puzzle_share_btn")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = tr(R.string.daily_puzzle_share_btn))
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (loading || spec == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val unavailable = !loading && uiState.dailyPuzzleUnavailable
                    if (!unavailable) CircularProgressIndicator()
                    Text(
                        tr(if (unavailable) R.string.daily_puzzle_unavailable else R.string.daily_puzzle_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return@Scaffold
        }

        val usedIds = remember(drafts) { drafts.map { it.tile.id }.toSet() }
        val availableRack = remember(uiState.dailyPuzzleRackOrder, usedIds) {
            uiState.dailyPuzzleRackOrder.filter { it.id !in usedIds }
        }
        val bestStarsToday = uiState.dailyProgress.puzzleStarsByDate[spec.isoDate] ?: 0
        val bestScoreToday = uiState.dailyProgress.puzzleBestScoreByDate[spec.isoDate] ?: 0

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Goal / Thresholds / Star Medal Banner
            if (attempt != null && attempt.isValid) {
                Surface(
                    color = if (attempt.starsEarned >= 3) MaterialTheme.colorScheme.tertiaryContainer
                    else MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("daily_puzzle_result_card")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                repeat(3) { idx ->
                                    Icon(
                                        imageVector = Icons.Default.Star,
                                        contentDescription = null,
                                        tint = if (idx < attempt.starsEarned) Color(0xFFFFB300)
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = tr(R.string.daily_puzzle_result_title, attempt.score, spec.optimalScore),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "${attempt.percentOfOptimal}%",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = tr(
                                R.string.daily_puzzle_result_meta,
                                attempt.displayWords.joinToString(", "),
                                spec.optimalDisplayWords.joinToString(", "),
                                spec.optimalScore
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.toggleDailyPuzzleOptimalOverlay() },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("daily_puzzle_optimal_toggle")
                            ) {
                                Icon(
                                    imageVector = if (showOptimal) Icons.Default.Close else AppIcons.Lightbulb,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (showOptimal) tr(R.string.daily_puzzle_hide_optimal)
                                    else tr(R.string.daily_puzzle_show_optimal),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = {
                                    viewModel.resetDailyPuzzleAttempt()
                                    selectedCursor = null
                                },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("daily_puzzle_retry_btn")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.daily_puzzle_try_again), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                ShareCardRenderer.shareDailyPuzzleCard(
                                    context = context,
                                    spec = spec,
                                    attempt = attempt,
                                    boardTheme = uiState.accessibilitySettings.boardTheme,
                                    tileTheme = tileTheme
                                )
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).testTag("daily_puzzle_share_png_btn")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.share_card_image_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr(R.string.daily_puzzle_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = tr(
                                    R.string.daily_puzzle_optimal_label,
                                    spec.oneStarThreshold,
                                    spec.twoStarThreshold,
                                    spec.threeStarThreshold
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (bestStarsToday > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                repeat(bestStarsToday.coerceIn(0, 3)) {
                                    Icon(
                                        Icons.Default.Star,
                                        contentDescription = null,
                                        tint = Color(0xFFFFB300),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    " $bestScoreToday",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Board Canvas with live floating score badge & optional optimal move ghost overlay
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                InteractiveBoardCanvas(
                    board = spec.board,
                    draftMap = draftMap,
                    selectedCursor = selectedCursor,
                    cursorAxis = cursorAxis,
                    cursorStepDir = cursorStepDir,
                    isDark = isDark,
                    highContrast = highContrast,
                    scale = scale,
                    pan = pan,
                    coachGhostTiles = if (showOptimal) spec.optimalGhostTiles else emptyMap(),
                    onTransform = { zoomDelta, panDelta ->
                        val nextScale = (scale * zoomDelta).coerceIn(1f, 4f)
                        scale = nextScale
                        pan = if (nextScale <= 1.01f) Offset.Zero else pan + panDelta
                    },
                    onTapSquare = { coord ->
                        when {
                            coord in draftMap -> {
                                viewModel.removeDailyPuzzleDraftAt(coord)
                                selectedCursor = coord
                            }
                            spec.board.tileAt(coord) == null -> {
                                if (selectedCursor == coord) {
                                    val allowRevH = spec.ruleset.allowReverseHorizontal
                                    val allowRevV = spec.ruleset.allowReverseVertical
                                    val cycle = buildList {
                                        add(Axis.HORIZONTAL to 1)
                                        add(Axis.VERTICAL to 1)
                                        if (allowRevH) add(Axis.HORIZONTAL to -1)
                                        if (allowRevV) add(Axis.VERTICAL to -1)
                                    }
                                    val idx = cycle.indexOf(cursorAxis to cursorStepDir)
                                    val next = cycle[(idx + 1) % cycle.size]
                                    cursorAxis = next.first
                                    cursorStepDir = next.second
                                } else {
                                    selectedCursor = coord
                                }
                            }
                        }
                    }
                )

                // Live score preview badge
                if (preview != null && drafts.isNotEmpty()) {
                    val isValid = preview is MatchEngine.MovePreviewResult.Valid
                    val badgeText = when (preview) {
                        is MatchEngine.MovePreviewResult.Valid -> "+${preview.totalScore}"
                        is MatchEngine.MovePreviewResult.Invalid -> AppLocalization.invalidMoveMessage(res, preview)
                        is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> tr(R.string.err_move_generic)
                    }
                    Surface(
                        color = if (isValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isValid) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // Rack strip
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                ) {
                    items(availableRack, key = { it.id }) { tile ->
                        Surface(
                            color = BoardPalette.tileFaceColor(tileTheme),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(if (highContrast) 2.5.dp else 1.5.dp, BoardPalette.tileBorderColor(tileTheme)),
                            shadowElevation = 2.dp,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("daily_puzzle_rack_tile_${tile.id}")
                                .clickable {
                                    val target = selectedCursor
                                        ?.takeIf { spec.board.tileAt(it) == null && it !in draftMap }
                                        ?: spec.board.startZone.squares().firstOrNull { spec.board.tileAt(it) == null && it !in draftMap }
                                        ?: return@clickable
                                    if (!viewModel.canPlaceDailyPuzzleTileAt(target)) {
                                        // Keep the cursor where it is so the player can see the rejected square.
                                        Toast.makeText(context, res.getString(R.string.daily_puzzle_off_line), Toast.LENGTH_SHORT).show()
                                    } else if (tile.isBlank) {
                                        pendingBlankPlacement = tile to target
                                    } else if (viewModel.placeDailyPuzzleTile(tile, target)) {
                                        advanceCursorFrom(target, cursorAxis, cursorStepDir)
                                    }
                                }
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                val inkColor = Color(BoardPalette.tileTextHex(tileTheme) or 0xFF000000L)
                                Text(
                                    text = if (tile.isBlank) "?" else tile.symbol,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = inkColor,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                                Text(
                                    text = tile.points.toString(),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = inkColor.copy(alpha = 0.85f),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(end = 4.dp, bottom = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Action Controls Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { viewModel.recallDailyPuzzleDrafts() },
                    enabled = drafts.isNotEmpty(),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("daily_puzzle_recall_btn")
                ) {
                    Text(tr(R.string.match_btn_undo))
                }
                OutlinedButton(
                    onClick = { viewModel.shuffleDailyPuzzleRack() },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("daily_puzzle_shuffle_btn")
                ) {
                    Icon(AppIcons.Shuffle, contentDescription = tr(R.string.match_a11y_shuffle_rack), modifier = Modifier.size(18.dp))
                }
                Button(
                    onClick = { viewModel.submitDailyPuzzleAttempt() },
                    enabled = preview is MatchEngine.MovePreviewResult.Valid,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("daily_puzzle_submit_btn")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.match_btn_play_word), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    // Blank Tile Letter Picker Dialog
    val blankPair = pendingBlankPlacement
    if (blankPair != null && spec != null) {
        val (blankTile, coord) = blankPair
        val letters = remember(spec.ruleset) {
            LanguageRegistry.resolveTileDistribution(spec.ruleset)
                .specs
                .filter { !it.isBlank }
                .map { it.symbol }
                .distinct()
        }
        AlertDialog(
            onDismissRequest = { pendingBlankPlacement = null },
            title = { Text(tr(R.string.match_blank_picker_title)) },
            text = {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.heightIn(max = 280.dp)
                ) {
                    items(letters) { sym ->
                        FilledTonalButton(
                            onClick = {
                                val placed = viewModel.placeDailyPuzzleTile(blankTile, coord, sym)
                                pendingBlankPlacement = null
                                if (placed) advanceCursorFrom(coord, cursorAxis, cursorStepDir)
                            },
                            contentPadding = PaddingValues(4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text(sym, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingBlankPlacement = null }) {
                    Text(tr(R.string.action_cancel))
                }
            }
        )
    }
}
