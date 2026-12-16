package com.competitivewords.app.ui

import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.engine.GridlockEngine
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Coord
import java.time.LocalDate
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GridlockScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val isDark = resolveDarkTheme(uiState.accessibilitySettings)
    val highContrast = uiState.accessibilitySettings.highContrast

    val session = uiState.gridlockSession
    val loading = uiState.gridlockLoading
    val activeSizePreset = session?.gridSizePreset ?: uiState.gridlockSizePreset
    val gridN = session?.gridSize ?: activeSizePreset.size

    var selectedCoord by remember(session?.isoDate, activeSizePreset) {
        mutableStateOf(Coord(gridN / 2, gridN / 2))
    }
    var highlightedWord by remember(session?.isoDate, activeSizePreset) {
        mutableStateOf<GridlockEngine.FoundWord?>(null)
    }
    var showHelpDialog by remember { mutableStateOf(false) }

    // Back while a puzzle is loading cancels that load and returns to the menu.
    val returnToMenuOnBack = session != null || loading
    BackHandler(enabled = returnToMenuOnBack) {
        highlightedWord = null
        viewModel.openDailyGridlockMenu()
    }

    // Clear highlighted word if it is no longer present on the current board
    LaunchedEffect(session?.currentEvaluation?.words) {
        val currentHighlight = highlightedWord
        if (currentHighlight != null && session != null && currentHighlight !in session.currentEvaluation.words) {
            highlightedWord = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = tr(R.string.gridlock_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (session != null) {
                            Text(
                                text = tr(R.string.gridlock_subtitle_sized, session.isoDate, session.gridSize),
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
                        onClick = {
                            if (returnToMenuOnBack) {
                                highlightedWord = null
                                viewModel.openDailyGridlockMenu()
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.size(48.dp).testTag("gridlock_back_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.action_back))
                    }
                },
                actions = {
                    // A locked-in result is final; Try Again starts a new attempt.
                    if (session != null && session.moveHistory.isNotEmpty() && !session.isSubmitted) {
                        IconButton(
                            onClick = { viewModel.undoGridlockShift() },
                            modifier = Modifier.size(48.dp).testTag("gridlock_undo_btn")
                        ) {
                            Icon(AppIcons.Undo, contentDescription = tr(R.string.gridlock_undo))
                        }
                    }
                    if (session != null && session.moveHistory.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.resetGridlock() },
                            modifier = Modifier.size(48.dp).testTag("gridlock_reset_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = tr(R.string.gridlock_reset))
                        }
                    }
                    if (session != null && session.isSubmitted) {
                        IconButton(
                            onClick = {
                                val text = GridlockEngine.formatShareCard(session)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(
                                    Intent.createChooser(intent, res.getString(R.string.gridlock_share_btn))
                                )
                            },
                            modifier = Modifier.size(48.dp).testTag("gridlock_share_btn")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = tr(R.string.gridlock_share_btn))
                        }
                    }
                    IconButton(
                        onClick = { showHelpDialog = true },
                        modifier = Modifier.size(48.dp).testTag("gridlock_help_btn")
                    ) {
                        Icon(AppIcons.HelpOutline, contentDescription = tr(R.string.gridlock_help_title))
                    }
                }
            )
        }
    ) { pad ->
        if (loading) {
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
                    CircularProgressIndicator()
                    Text(
                        text = tr(R.string.gridlock_loading_sized, activeSizePreset.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return@Scaffold
        }

        if (session == null) {
            Column(modifier = Modifier.fillMaxSize().padding(pad)) {
                uiState.gridlockUnavailableSize?.let { size ->
                    Text(
                        text = tr(R.string.gridlock_unavailable, size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("gridlock_unavailable")
                    )
                }
                GridlockSizePickerMenu(
                    uiState = uiState,
                    highContrast = highContrast,
                    onSelectSize = { preset ->
                        highlightedWord = null
                        viewModel.loadDailyGridlock(sizePreset = preset)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
            return@Scaffold
        }

        val eval = session.currentEvaluation
        val stars = session.starsForScore()
        val bestTodayScore = maxOf(
            uiState.dailyProgress.gridlockBestScoreFor(session.storageKey()),
            if (session.isSubmitted) eval.totalScore else 0
        )

        AdaptiveScreenContainer(modifier = Modifier.padding(pad)) { metrics ->
            CenteredReadableColumn {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = metrics.horizontalPadding.coerceAtMost(12.dp), vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 0. Grid Size Selector: Small (5×5) / Medium (10×10) / Large (15×15)
                    Row(
                        modifier = Modifier.fillMaxWidth().testTag("gridlock_size_selector"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            GridlockEngine.GridSizePreset.SMALL to R.string.gridlock_size_small,
                            GridlockEngine.GridSizePreset.MEDIUM to R.string.gridlock_size_medium,
                            GridlockEngine.GridSizePreset.LARGE to R.string.gridlock_size_large
                        ).forEach { (preset, labelRes) ->
                            FilterChip(
                                selected = activeSizePreset == preset,
                                enabled = !loading,
                                onClick = {
                                    if (activeSizePreset != preset) {
                                        highlightedWord = null
                                        viewModel.loadDailyGridlock(sizePreset = preset)
                                    }
                                },
                                label = {
                                    Text(
                                        text = tr(labelRes),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (activeSizePreset == preset) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("gridlock_size_${preset.size}")
                            )
                        }
                    }

                    // 1. Live Score / Words / Shifts HUD + Star Progress
                    GridlockHudStrip(
                        session = session,
                        stars = stars
                    )

                    // 2. Completion Banner when submitted
                    if (session.isSubmitted) {
                        GridlockResultBanner(
                            session = session,
                            stars = stars,
                            bestTodayScore = bestTodayScore,
                            onShare = {
                                val text = GridlockEngine.formatShareCard(session)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(
                                    Intent.createChooser(intent, res.getString(R.string.gridlock_share_btn))
                                )
                            },
                            onRetry = {
                                highlightedWord = null
                                viewModel.resetGridlock()
                            }
                        )
                    }

                    // 3. Interactive 15x15 Gridlock Board (swipe rows/cols directly or tap to select)
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        val boardSide = minOf(maxWidth, maxHeight)
                        GridlockBoardCanvas(
                            session = session,
                            selectedCoord = selectedCoord,
                            highlightedWord = highlightedWord,
                            isDark = isDark,
                            highContrast = highContrast,
                            onSelectCoord = { coord ->
                                selectedCoord = coord
                                val matchingWord = eval.words.firstOrNull { coord in it.coords() }
                                highlightedWord = matchingWord
                            },
                            onShift = { axis, index, delta ->
                                val n = session.gridSize
                                val accepted = viewModel.shiftGridlock(axis, index, delta)
                                if (accepted) selectedCoord = when (axis) {
                                    GridlockEngine.ShiftAxis.ROW -> if (selectedCoord.y == index) {
                                        val nx = ((selectedCoord.x + delta) % n + n) % n
                                        Coord(nx, index)
                                    } else Coord(selectedCoord.x.coerceIn(0, n - 1), index)
                                    GridlockEngine.ShiftAxis.COLUMN -> if (selectedCoord.x == index) {
                                        val ny = ((selectedCoord.y + delta) % n + n) % n
                                        Coord(index, ny)
                                    } else Coord(index, selectedCoord.y.coerceIn(0, n - 1))
                                }
                                accepted
                            },
                            modifier = Modifier
                                .size(boardSide)
                                .testTag("gridlock_board_canvas")
                        )
                    }

                    // 4. Active Words Strip (scrollable chips sorted by score; tap to highlight on grid)
                    GridlockActiveWordsStrip(
                        eval = eval,
                        highlightedWord = highlightedWord,
                        onSelectWord = { word ->
                            highlightedWord = if (highlightedWord == word) null else word
                            selectedCoord = word.start
                        }
                    )

                    // 5. Precision Row/Column Shift Controls + Lock In Button
                    if (!session.isSubmitted) {
                        val n = session.gridSize
                        val clampedSel = Coord(
                            selectedCoord.x.coerceIn(0, n - 1),
                            selectedCoord.y.coerceIn(0, n - 1)
                        )
                        GridlockControlBar(
                            selectedCoord = clampedSel,
                            canShift = !session.hasShiftLimit || session.shiftsRemaining > 0,
                            canSubmit = session.shiftsUsed > 0,
                            onShiftRowLeft = {
                                val r = clampedSel.y
                                val nx = (clampedSel.x - 1 + n) % n
                                if (viewModel.shiftGridlock(GridlockEngine.ShiftAxis.ROW, r, -1)) selectedCoord = Coord(nx, r)
                            },
                            onShiftRowRight = {
                                val r = clampedSel.y
                                val nx = (clampedSel.x + 1) % n
                                if (viewModel.shiftGridlock(GridlockEngine.ShiftAxis.ROW, r, +1)) selectedCoord = Coord(nx, r)
                            },
                            onShiftColUp = {
                                val c = clampedSel.x
                                val ny = (clampedSel.y - 1 + n) % n
                                if (viewModel.shiftGridlock(GridlockEngine.ShiftAxis.COLUMN, c, -1)) selectedCoord = Coord(c, ny)
                            },
                            onShiftColDown = {
                                val c = clampedSel.x
                                val ny = (clampedSel.y + 1) % n
                                if (viewModel.shiftGridlock(GridlockEngine.ShiftAxis.COLUMN, c, +1)) selectedCoord = Coord(c, ny)
                            },
                            onSubmit = { viewModel.submitGridlock() }
                        )
                    }
                }
            }
        }
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = { Text(tr(R.string.gridlock_help_title)) },
            text = { Text(tr(R.string.gridlock_help_body), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(
                    onClick = { showHelpDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.gridlock_help_close))
                }
            }
        )
    }
}

@Composable
private fun GridlockHudStrip(
    session: GridlockEngine.GridlockSession,
    stars: Int
) {
    val eval = session.currentEvaluation
    val scoreDelta = session.scoreDeltaFromStart
    val wordsDelta = session.wordsDeltaFromStart

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("gridlock_hud")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Score
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = tr(R.string.gridlock_stat_score),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = eval.totalScore.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (scoreDelta != 0) {
                            Text(
                                text = if (scoreDelta > 0) tr(R.string.gridlock_delta_positive, scoreDelta)
                                else tr(R.string.gridlock_delta_negative, scoreDelta),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (scoreDelta > 0) Color(0xFF0D9488) else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                // Word count
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = tr(R.string.gridlock_stat_words),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = eval.wordCount.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (wordsDelta != 0) {
                            Text(
                                text = if (wordsDelta > 0) tr(R.string.gridlock_delta_positive, wordsDelta)
                                else tr(R.string.gridlock_delta_negative, wordsDelta),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (wordsDelta > 0) Color(0xFF0D9488) else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                // Shifts counter (unlimited by default)
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = tr(R.string.gridlock_stat_shifts),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (session.hasShiftLimit) {
                            "${session.shiftsRemaining}/${session.maxShifts}"
                        } else {
                            session.shiftsUsed.toString()
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (session.hasShiftLimit && session.shiftsRemaining <= 5) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }

            // Star milestones row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(3) { idx ->
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = if (idx < stars) Color(0xFFFFB300)
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Text(
                    text = tr(
                        R.string.gridlock_star_targets,
                        session.oneStarThreshold,
                        session.twoStarThreshold,
                        session.threeStarThreshold
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun GridlockResultBanner(
    session: GridlockEngine.GridlockSession,
    stars: Int,
    bestTodayScore: Int,
    onShare: () -> Unit,
    onRetry: () -> Unit
) {
    val eval = session.currentEvaluation
    val bestWordLabel = eval.bestWord?.let { "${it.word} (+${it.totalScore})" } ?: "—"
    Surface(
        color = if (stars >= 3) MaterialTheme.colorScheme.tertiaryContainer
        else MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("gridlock_result_card")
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
                            tint = if (idx < stars) Color(0xFFFFB300)
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tr(R.string.gridlock_result_title, eval.totalScore, eval.wordCount),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Text(
                text = if (session.hasShiftLimit) {
                    tr(
                        R.string.gridlock_result_meta,
                        session.shiftsUsed,
                        session.maxShifts,
                        bestWordLabel,
                        bestTodayScore
                    )
                } else {
                    tr(
                        R.string.gridlock_result_meta_unlimited,
                        session.shiftsUsed,
                        bestWordLabel,
                        bestTodayScore
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onShare,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("gridlock_result_share_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.gridlock_share_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("gridlock_retry_btn")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.gridlock_try_again), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun GridlockBoardCanvas(
    session: GridlockEngine.GridlockSession,
    selectedCoord: Coord,
    highlightedWord: GridlockEngine.FoundWord?,
    isDark: Boolean,
    highContrast: Boolean,
    onSelectCoord: (Coord) -> Unit,
    /** Returns true when the shift was applied. */
    onShift: (GridlockEngine.ShiftAxis, Int, Int) -> Boolean,
    modifier: Modifier = Modifier
) {
    val latestSession by rememberUpdatedState(session)
    val latestOnSelect by rememberUpdatedState(onSelectCoord)
    val latestOnShift by rememberUpdatedState(onShift)
    val latestSelected by rememberUpdatedState(selectedCoord)

    // Keyboard and screen-reader lane selection: moves the selected row or column without
    // shifting the board, like a tap does.
    fun moveSelection(dx: Int, dy: Int): Boolean {
        val n = latestSession.gridSize
        if (n <= 0) return false
        val cur = latestSelected
        val next = Coord((cur.x + dx).coerceIn(0, n - 1), (cur.y + dy).coerceIn(0, n - 1))
        if (next == cur) return false
        latestOnSelect(next)
        return true
    }
    val laneDescription = stringResource(R.string.gridlock_a11y_lane_selected, selectedCoord.y + 1, selectedCoord.x + 1)
    val previousRowLabel = stringResource(R.string.gridlock_a11y_previous_row)
    val nextRowLabel = stringResource(R.string.gridlock_a11y_next_row)
    val previousColumnLabel = stringResource(R.string.gridlock_a11y_previous_column)
    val nextColumnLabel = stringResource(R.string.gridlock_a11y_next_column)

    // Live drag gesture state for smooth row/column sliding preview
    var activeDragAxis by remember { mutableStateOf<GridlockEngine.ShiftAxis?>(null) }
    var activeDragIndex by remember { mutableIntStateOf(-1) }
    var activeDragOffsetPx by remember { mutableFloatStateOf(0f) }

    val highlightedCells = remember(highlightedWord) {
        highlightedWord?.coords()?.toSet() ?: emptySet()
    }

    val boardBg = if (isDark) Color(0xFF141820) else Color(0xFFD8D2C5)
    val tileBase = when {
        highContrast && isDark -> Color(0xFF1F2430)
        highContrast -> Color(0xFFFFFFFF)
        isDark -> Color(0xFF252A36)
        else -> Color(0xFFFAF5E8)
    }
    val tileText = if (isDark) Color(0xFFF3F4F6) else Color(0xFF1C1917)
    val tilePointColor = if (isDark) Color(0xFF9CA3AF) else Color(0xFF57534E)
    val horizFill = if (isDark) Color(0xFF115E59) else Color(0xFFCCFBF1)
    val horizAccent = if (isDark) Color(0xFF2DD4BF) else Color(0xFF0D9488)
    val vertFill = if (isDark) Color(0xFF1E3A8A) else Color(0xFFDBEAFE)
    val vertAccent = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val interFill = if (isDark) Color(0xFF78350F) else Color(0xFFFEF3C7)
    val interAccent = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val laneTint = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.16f else 0.11f)
    val selectedOutline = MaterialTheme.colorScheme.primary
    val highlightOutline = MaterialTheme.colorScheme.tertiary

    val letterPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    val pointPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 2.dp,
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = laneDescription
                    customActions = listOf(
                        CustomAccessibilityAction(previousRowLabel) { moveSelection(0, -1) },
                        CustomAccessibilityAction(nextRowLabel) { moveSelection(0, 1) },
                        CustomAccessibilityAction(previousColumnLabel) { moveSelection(-1, 0) },
                        CustomAccessibilityAction(nextColumnLabel) { moveSelection(1, 0) }
                    )
                }
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (ev.key) {
                        Key.DirectionUp -> moveSelection(0, -1)
                        Key.DirectionDown -> moveSelection(0, 1)
                        Key.DirectionLeft -> moveSelection(-1, 0)
                        Key.DirectionRight -> moveSelection(1, 0)
                        else -> false
                    }
                }
                .focusable()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val n = latestSession.gridSize
                        val cellPx = size.width.toFloat() / n
                        if (cellPx <= 0f) return@detectTapGestures
                        val cx = (offset.x / cellPx).toInt().coerceIn(0, n - 1)
                        val cy = (offset.y / cellPx).toInt().coerceIn(0, n - 1)
                        latestOnSelect(Coord(cx, cy))
                    }
                }
                .pointerInput(Unit) {
                    var startCell = Coord(0, 0)
                    var accumX = 0f
                    var accumY = 0f
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val n = latestSession.gridSize
                            val cellPx = size.width.toFloat() / n
                            if (cellPx > 0f) {
                                val cx = (startOffset.x / cellPx).toInt().coerceIn(0, n - 1)
                                val cy = (startOffset.y / cellPx).toInt().coerceIn(0, n - 1)
                                startCell = Coord(cx, cy)
                                latestOnSelect(startCell)
                            }
                            accumX = 0f
                            accumY = 0f
                            activeDragAxis = null
                            activeDragIndex = -1
                            activeDragOffsetPx = 0f
                        },
                        onDragEnd = {
                            activeDragAxis = null
                            activeDragIndex = -1
                            activeDragOffsetPx = 0f
                        },
                        onDragCancel = {
                            activeDragAxis = null
                            activeDragIndex = -1
                            activeDragOffsetPx = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val curSession = latestSession
                            if (curSession.isSubmitted || (curSession.hasShiftLimit && curSession.shiftsRemaining <= 0)) {
                                return@detectDragGestures
                            }
                            val n = curSession.gridSize
                            val cellPx = size.width.toFloat() / n
                            if (cellPx <= 0f) return@detectDragGestures

                            accumX += dragAmount.x
                            accumY += dragAmount.y

                            if (activeDragAxis == null) {
                                val lockThreshold = cellPx * 0.22f
                                if (abs(accumX) >= lockThreshold || abs(accumY) >= lockThreshold) {
                                    if (abs(accumX) >= abs(accumY)) {
                                        activeDragAxis = GridlockEngine.ShiftAxis.ROW
                                        activeDragIndex = startCell.y.coerceIn(0, n - 1)
                                    } else {
                                        activeDragAxis = GridlockEngine.ShiftAxis.COLUMN
                                        activeDragIndex = startCell.x.coerceIn(0, n - 1)
                                    }
                                }
                            }

                            when (activeDragAxis) {
                                GridlockEngine.ShiftAxis.ROW -> {
                                    while (accumX >= cellPx && (!latestSession.hasShiftLimit || latestSession.shiftsRemaining > 0)) {
                                        // A rejected shift stops consuming the drag.
                                        if (!latestOnShift(GridlockEngine.ShiftAxis.ROW, activeDragIndex, +1)) break
                                        accumX -= cellPx
                                    }
                                    while (accumX <= -cellPx && (!latestSession.hasShiftLimit || latestSession.shiftsRemaining > 0)) {
                                        // A rejected shift stops consuming the drag.
                                        if (!latestOnShift(GridlockEngine.ShiftAxis.ROW, activeDragIndex, -1)) break
                                        accumX += cellPx
                                    }
                                    activeDragOffsetPx = accumX.coerceIn(-cellPx * 0.95f, cellPx * 0.95f)
                                }
                                GridlockEngine.ShiftAxis.COLUMN -> {
                                    while (accumY >= cellPx && (!latestSession.hasShiftLimit || latestSession.shiftsRemaining > 0)) {
                                        // A rejected shift stops consuming the drag.
                                        if (!latestOnShift(GridlockEngine.ShiftAxis.COLUMN, activeDragIndex, +1)) break
                                        accumY -= cellPx
                                    }
                                    while (accumY <= -cellPx && (!latestSession.hasShiftLimit || latestSession.shiftsRemaining > 0)) {
                                        // A rejected shift stops consuming the drag.
                                        if (!latestOnShift(GridlockEngine.ShiftAxis.COLUMN, activeDragIndex, -1)) break
                                        accumY += cellPx
                                    }
                                    activeDragOffsetPx = accumY.coerceIn(-cellPx * 0.95f, cellPx * 0.95f)
                                }
                                null -> Unit
                            }
                        }
                    )
                }
        ) {
            val n = session.gridSize
            val cellSize = minOf(size.width, size.height) / n.toFloat()
            val gridSpan = cellSize * n
            val originX = (size.width - gridSpan) / 2f
            val originY = (size.height - gridSpan) / 2f
            val gap = (cellSize * 0.06f).coerceAtLeast(1f)
            val cornerRadius = CornerRadius(cellSize * 0.16f, cellSize * 0.16f)

            drawRect(color = boardBg)

            val eval = session.currentEvaluation
            val grid = session.currentGrid

            letterPaint.textSize = cellSize * 0.56f
            pointPaint.textSize = cellSize * 0.24f

            fun drawSingleTile(
                cell: GridlockEngine.GridCell,
                coord: Coord,
                drawLeft: Float,
                drawTop: Float
            ) {
                val isInter = coord in eval.intersectionCells
                val isHoriz = coord in eval.horizontalWordCells
                val isVert = coord in eval.verticalWordCells
                val isHighlighted = coord in highlightedCells

                val fillColor = when {
                    isInter -> interFill
                    isHoriz -> horizFill
                    isVert -> vertFill
                    else -> tileBase
                }

                val rectLeft = drawLeft + gap
                val rectTop = drawTop + gap
                val rectSize = (cellSize - gap * 2f).coerceAtLeast(2f)

                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(rectLeft, rectTop),
                    size = Size(rectSize, rectSize),
                    cornerRadius = cornerRadius
                )

                // Directional word bars so players instantly see horizontal vs vertical vs crossings
                val barThickness = (cellSize * 0.10f).coerceAtLeast(1.8f)
                if (isHoriz) {
                    drawRoundRect(
                        color = if (isInter) interAccent else horizAccent,
                        topLeft = Offset(rectLeft + rectSize * 0.08f, rectTop + rectSize - barThickness),
                        size = Size(rectSize * 0.84f, barThickness),
                        cornerRadius = CornerRadius(barThickness / 2f, barThickness / 2f)
                    )
                }
                if (isVert) {
                    drawRoundRect(
                        color = if (isInter) interAccent else vertAccent,
                        topLeft = Offset(rectLeft, rectTop + rectSize * 0.08f),
                        size = Size(barThickness, rectSize * 0.84f),
                        cornerRadius = CornerRadius(barThickness / 2f, barThickness / 2f)
                    )
                }
                if (isInter) {
                    drawRoundRect(
                        color = interAccent,
                        topLeft = Offset(rectLeft, rectTop),
                        size = Size(rectSize, rectSize),
                        cornerRadius = cornerRadius,
                        style = Stroke(width = (cellSize * 0.07f).coerceAtLeast(1.2f))
                    )
                }
                if (isHighlighted) {
                    drawRoundRect(
                        color = highlightOutline,
                        topLeft = Offset(rectLeft, rectTop),
                        size = Size(rectSize, rectSize),
                        cornerRadius = cornerRadius,
                        style = Stroke(width = (cellSize * 0.11f).coerceAtLeast(2f))
                    )
                }

                // Draw letter & subtle point value
                letterPaint.color = tileText.toArgb()
                val textX = drawLeft + cellSize * 0.48f
                val fm = letterPaint.fontMetrics
                val textY = drawTop + cellSize * 0.52f - (fm.ascent + fm.descent) / 2f
                drawContext.canvas.nativeCanvas.drawText(cell.symbol, textX, textY, letterPaint)

                pointPaint.color = tilePointColor.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    cell.points.toString(),
                    rectLeft + rectSize - cellSize * 0.06f,
                    rectTop + cellSize * 0.25f,
                    pointPaint
                )
            }

            clipRect(
                left = originX,
                top = originY,
                right = originX + gridSpan,
                bottom = originY + gridSpan
            ) {
                // Draw all tiles; apply live cyclic drag offset on the actively dragged row/column
                for (y in 0 until n) {
                    for (x in 0 until n) {
                        val cell = grid[y][x]
                        val coord = Coord(x, y)
                        val isDraggedRow = activeDragAxis == GridlockEngine.ShiftAxis.ROW && activeDragIndex == y
                        val isDraggedCol = activeDragAxis == GridlockEngine.ShiftAxis.COLUMN && activeDragIndex == x

                        val dx = if (isDraggedRow) activeDragOffsetPx else 0f
                        val dy = if (isDraggedCol) activeDragOffsetPx else 0f

                        val baseLeft = originX + x * cellSize + dx
                        val baseTop = originY + y * cellSize + dy
                        drawSingleTile(cell, coord, baseLeft, baseTop)

                        // Wrap-around ghost tile peeking in from opposite edge during active drag
                        if (isDraggedRow && dx != 0f) {
                            val wrappedLeft = if (dx > 0f) baseLeft - gridSpan else baseLeft + gridSpan
                            if (wrappedLeft + cellSize > originX && wrappedLeft < originX + gridSpan) {
                                drawSingleTile(cell, coord, wrappedLeft, baseTop)
                            }
                        } else if (isDraggedCol && dy != 0f) {
                            val wrappedTop = if (dy > 0f) baseTop - gridSpan else baseTop + gridSpan
                            if (wrappedTop + cellSize > originY && wrappedTop < originY + gridSpan) {
                                drawSingleTile(cell, coord, baseLeft, wrappedTop)
                            }
                        }
                    }
                }

                val selX = selectedCoord.x.coerceIn(0, n - 1)
                val selY = selectedCoord.y.coerceIn(0, n - 1)

                // Selected row & column subtle crosshair tint
                drawRect(
                    color = laneTint,
                    topLeft = Offset(originX, originY + selY * cellSize),
                    size = Size(gridSpan, cellSize)
                )
                drawRect(
                    color = laneTint,
                    topLeft = Offset(originX + selX * cellSize, originY),
                    size = Size(cellSize, gridSpan)
                )

                // Selected cell crisp focus ring
                val selLeft = originX + selX * cellSize + gap
                val selTop = originY + selY * cellSize + gap
                val selSize = (cellSize - gap * 2f).coerceAtLeast(2f)
                drawRoundRect(
                    color = selectedOutline,
                    topLeft = Offset(selLeft, selTop),
                    size = Size(selSize, selSize),
                    cornerRadius = cornerRadius,
                    style = Stroke(width = (cellSize * 0.11f).coerceAtLeast(2f))
                )
            }
        }
    }
}

@Composable
private fun GridlockActiveWordsStrip(
    eval: GridlockEngine.BoardEvaluation,
    highlightedWord: GridlockEngine.FoundWord?,
    onSelectWord: (GridlockEngine.FoundWord) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tr(R.string.gridlock_words_heading, eval.wordCount),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            if (eval.intersectionBonus > 0) {
                Surface(
                    color = Color(0xFFFEF3C7),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = tr(R.string.gridlock_intersections_badge, eval.intersectionBonus),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF92400E),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        if (eval.words.isEmpty()) {
            Text(
                text = tr(R.string.gridlock_no_words_yet),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().testTag("gridlock_words_list")
            ) {
                items(eval.words, key = { "${it.axis.name}_${it.start.x}_${it.start.y}_${it.word}" }) { word ->
                    val isSelected = highlightedWord == word
                    val dirGlyph = if (word.axis == Axis.HORIZONTAL) "→" else "↓"
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectWord(word) },
                        label = {
                            Text(
                                text = "$dirGlyph ${word.word} +${word.totalScore}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (word.length >= 5) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1
                            )
                        },
                        modifier = Modifier.height(34.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun GridlockControlBar(
    selectedCoord: Coord,
    canShift: Boolean,
    canSubmit: Boolean,
    onShiftRowLeft: () -> Unit,
    onShiftRowRight: () -> Unit,
    onShiftColUp: () -> Unit,
    onShiftColDown: () -> Unit,
    onSubmit: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Row nudge group
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onShiftRowLeft,
                        enabled = canShift,
                        modifier = Modifier.size(48.dp).testTag("gridlock_shift_row_left")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = tr(R.string.gridlock_shift_left)
                        )
                    }
                    Text(
                        text = tr(R.string.gridlock_row_label, selectedCoord.y + 1),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    IconButton(
                        onClick = onShiftRowRight,
                        enabled = canShift,
                        modifier = Modifier.size(48.dp).testTag("gridlock_shift_row_right")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = tr(R.string.gridlock_shift_right)
                        )
                    }
                }
            }

            // Column nudge group
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onShiftColUp,
                        enabled = canShift,
                        modifier = Modifier.size(48.dp).testTag("gridlock_shift_col_up")
                    ) {
                        Icon(
                            AppIcons.ArrowUpward,
                            contentDescription = tr(R.string.gridlock_shift_up)
                        )
                    }
                    Text(
                        text = tr(R.string.gridlock_col_label, selectedCoord.x + 1),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    IconButton(
                        onClick = onShiftColDown,
                        enabled = canShift,
                        modifier = Modifier.size(48.dp).testTag("gridlock_shift_col_down")
                    ) {
                        Icon(
                            AppIcons.ArrowDownward,
                            contentDescription = tr(R.string.gridlock_shift_down)
                        )
                    }
                }
            }
        }

        Button(
            onClick = onSubmit,
            enabled = canSubmit,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("gridlock_submit_btn")
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(tr(R.string.gridlock_submit), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun GridlockSizePickerMenu(
    uiState: AppUiState,
    highContrast: Boolean,
    onSelectSize: (GridlockEngine.GridSizePreset) -> Unit,
    modifier: Modifier = Modifier
) {
    val todayIso = remember { LocalDate.now().toString() }
    val sizeItems = listOf(
        Triple(GridlockEngine.GridSizePreset.SMALL, R.string.gridlock_size_small, R.string.gridlock_size_small_desc),
        Triple(GridlockEngine.GridSizePreset.MEDIUM, R.string.gridlock_size_medium, R.string.gridlock_size_medium_desc),
        Triple(GridlockEngine.GridSizePreset.LARGE, R.string.gridlock_size_large, R.string.gridlock_size_large_desc)
    )

    AdaptiveScreenContainer(modifier = modifier) { metrics ->
        CenteredReadableColumn {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = metrics.horizontalPadding, vertical = 14.dp)
                    .testTag("gridlock_size_picker_menu"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = AppIcons.SwapHoriz,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr(R.string.gridlock_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = todayIso,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Text(
                            text = tr(R.string.gridlock_menu_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Text(
                    text = tr(R.string.gridlock_pick_size_heading),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                sizeItems.forEachIndexed { idx, (preset, titleRes, descRes) ->
                    val storageKey = GridlockEngine.storageKeyFor(
                        todayIso,
                        preset,
                        resolveGridlockLanguage(
                            uiState.installedLexicons,
                            uiState.activeRuleset.languageCodes.firstOrNull() ?: "en"
                        )
                    )
                    val stars = uiState.dailyProgress.gridlockStarsFor(storageKey)
                    val bestScore = uiState.dailyProgress.gridlockBestScoreFor(storageKey)
                    val bestWords = uiState.dailyProgress.gridlockBestWordsFor(storageKey)

                    val accentColor = when (idx) {
                        0 -> MaterialTheme.colorScheme.primary
                        1 -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.tertiary
                    }
                    val onAccentColor = when (idx) {
                        0 -> MaterialTheme.colorScheme.onPrimary
                        1 -> MaterialTheme.colorScheme.onSecondary
                        else -> MaterialTheme.colorScheme.onTertiary
                    }
                    val containerColor = when (idx) {
                        0 -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        1 -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f)
                        else -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                    }

                    OutlinedCard(
                        border = BorderStroke(
                            width = if (highContrast) 2.dp else 1.dp,
                            color = accentColor.copy(alpha = 0.6f)
                        ),
                        colors = CardDefaults.outlinedCardColors(containerColor = containerColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 84.dp)
                            .testTag("gridlock_menu_size_${preset.size}")
                            .clickable { onSelectSize(preset) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                color = accentColor,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.size(54.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "${preset.size}×${preset.size}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = onAccentColor
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = tr(titleRes),
                                    style = MaterialTheme.typography.titleMedium,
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
                                Text(
                                    text = tr(
                                        R.string.gridlock_star_targets,
                                        preset.oneStarGain,
                                        preset.twoStarGain,
                                        preset.threeStarGain
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (bestScore > 0) {
                                    val starStr = "★".repeat(stars.coerceIn(0, 3)) + "☆".repeat((3 - stars).coerceIn(0, 3))
                                    Text(
                                        text = tr(R.string.gridlock_menu_best_today, starStr, bestScore, bestWords),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = accentColor
                                    )
                                }
                            }
                            Icon(
                                imageVector = AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}


/**
 * Language the Daily Gridlock puzzle is generated in: the ruleset's first language when a matching
 * dictionary is installed, otherwise the first installed dictionary's language.
 */
internal fun resolveGridlockLanguage(
    installed: List<com.competitivewords.core.model.LexiconRef>,
    preferredLanguageCode: String
): String =
    (installed.firstOrNull { it.languageCode.equals(preferredLanguageCode, ignoreCase = true) }
        ?: installed.firstOrNull())?.languageCode ?: "en"
