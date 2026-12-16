package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.RackPracticeEngine
import kotlinx.coroutines.launch

/**
 * Interactive Coach Lab tab inside Word Lookup & Practice:
 *  1) Global Match Coach Strategy selector (Max Points, Strategic Leave, Defensive Control, Bingo Hunter)
 *  2) Rack Leave Equity Quiz — compare real candidate plays and learn why leave equity beats raw score
 *  3) Hook Master Drill — spot valid front/back single-letter hooks on real lexicon words
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CoachLabTab(
    uiState: AppUiState,
    viewModel: AppViewModel,
    selectedLexId: String
) {
    val scope = rememberCoroutineScope()
    val res = LocalAppResources.current
    val tileTheme = uiState.accessibilitySettings.tileTheme
    val tileText = BoardPalette.tileTextColor(tileTheme)

    // Leave Equity Quiz state
    var leaveQuiz by remember(selectedLexId) { mutableStateOf<RackPracticeEngine.LeaveCoachQuiz?>(null) }
    var loadingQuiz by remember(selectedLexId) { mutableStateOf(false) }
    var selectedQuizIdx by remember(selectedLexId) { mutableStateOf<Int?>(null) }
    var quizStreak by remember { mutableIntStateOf(0) }

    // Hook Master Drill state
    var hookDrill by remember(selectedLexId) { mutableStateOf<RackPracticeEngine.HookDrillChallenge?>(null) }
    var loadingHook by remember(selectedLexId) { mutableStateOf(false) }
    var pickedHooks by remember(selectedLexId) { mutableStateOf<Set<String>>(emptySet()) }
    var hookChecked by remember(selectedLexId) { mutableStateOf(false) }
    var hookStreak by remember { mutableIntStateOf(0) }

    fun loadLeaveQuiz() {
        if (selectedLexId.isBlank()) return
        loadingQuiz = true
        selectedQuizIdx = null
        scope.launch {
            try {
                leaveQuiz = viewModel.generateLeaveCoachQuiz(selectedLexId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Dictionary read failed: leave the quiz empty so the screen offers a new attempt.
                android.util.Log.w("CoachLab", "Could not load leave quiz", e)
                leaveQuiz = null
            } finally {
                loadingQuiz = false
            }
        }
    }

    fun loadHookDrill() {
        if (selectedLexId.isBlank()) return
        loadingHook = true
        pickedHooks = emptySet()
        hookChecked = false
        scope.launch {
            try {
                hookDrill = viewModel.generateHookDrill(selectedLexId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("CoachLab", "Could not load hook drill", e)
                hookDrill = null
            } finally {
                loadingHook = false
            }
        }
    }

    LaunchedEffect(selectedLexId) {
        if (selectedLexId.isNotBlank()) {
            loadLeaveQuiz()
            loadHookDrill()
        }
    }

    // 1. Default Match Coach Strategy Card
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("coach_lab_strategy_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = tr(R.string.coach_lab_strategy_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = tr(R.string.coach_lab_strategy_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    RackLeaveEvaluator.CoachMode.MAX_POINTS to R.string.coach_mode_max_points,
                    RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE to R.string.coach_mode_strategic_leave,
                    RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL to R.string.coach_mode_defensive,
                    RackLeaveEvaluator.CoachMode.BINGO_HUNTER to R.string.coach_mode_bingo_hunter
                ).forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = uiState.coachMode == mode,
                        onClick = { viewModel.setCoachMode(mode) },
                        label = { Text(tr(labelRes), fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("coach_lab_mode_${mode.name.lowercase()}")
                    )
                }
            }
            val strategyDescRes = when (uiState.coachMode) {
                RackLeaveEvaluator.CoachMode.MAX_POINTS -> R.string.coach_mode_desc_max_points
                RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE -> R.string.coach_mode_desc_strategic
                RackLeaveEvaluator.CoachMode.DEFENSIVE_CONTROL -> R.string.coach_mode_desc_defensive
                RackLeaveEvaluator.CoachMode.BINGO_HUNTER -> R.string.coach_mode_desc_bingo_hunter
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = tr(strategyDescRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }

    // 2. Rack Leave Equity Coach Quiz Card
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("coach_lab_leave_quiz_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(R.string.coach_leave_quiz_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (quizStreak > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = tr(R.string.coach_streak_badge, quizStreak),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Text(
                text = tr(R.string.coach_leave_quiz_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (loadingQuiz) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
            } else {
                val quiz = leaveQuiz
                if (quiz == null) {
                    Text(
                        text = tr(R.string.coach_drill_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (selectedLexId.isNotBlank()) {
                        OutlinedButton(
                            onClick = { loadLeaveQuiz() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("coach_leave_quiz_retry_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.coach_retry_btn))
                        }
                    }
                } else {
                    // Display Rack Tiles: wraps onto a second line on narrow screens.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        quiz.rack.forEach { tile ->
                            Surface(
                                color = BoardPalette.tileFaceColor(tileTheme),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.5.dp, BoardPalette.tileBorderColor(tileTheme)),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    Text(
                                        text = if (tile.isBlank) "?" else tile.symbol,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = tileText,
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                    Text(
                                        text = tile.points.toString(),
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = tileText,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(end = 3.dp, bottom = 1.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Candidate Play Options
                    quiz.options.forEachIndexed { idx, opt ->
                        val answered = selectedQuizIdx != null
                        val isBest = idx == quiz.bestOptionIndex
                        val isPicked = idx == selectedQuizIdx
                        val containerColor = when {
                            !answered -> MaterialTheme.colorScheme.surfaceVariant
                            isBest -> MaterialTheme.colorScheme.secondaryContainer
                            isPicked -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        }
                        Surface(
                            onClick = {
                                if (!answered) {
                                    selectedQuizIdx = idx
                                    quizStreak = if (isBest) quizStreak + 1 else 0
                                }
                            },
                            color = containerColor,
                            shape = RoundedCornerShape(12.dp),
                            border = if (answered && isBest) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary)
                            } else {
                                null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .testTag("coach_leave_quiz_option_$idx")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${opt.word}  (+${opt.score})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    val leaveStr = opt.leaveSymbols.joinToString(" ").ifBlank { "—" }
                                    Text(
                                        text = tr(R.string.coach_leave_quiz_keeps, leaveStr),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (answered) {
                                    val eqSign = if (opt.leaveEquity >= 0.0) "+" else ""
                                    val reasonText = AppLocalization.leaveReasonLabel(res, opt.reasonCode, opt.leaveSymbols)
                                    Text(
                                        text = tr(
                                            R.string.coach_leave_quiz_breakdown,
                                            "$eqSign${String.format(java.util.Locale.US, "%.1f", opt.leaveEquity)}",
                                            String.format(java.util.Locale.US, "%.1f", opt.totalEquity),
                                            reasonText
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    FilledTonalButton(
                        onClick = { loadLeaveQuiz() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("coach_leave_quiz_next_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.coach_next_puzzle_btn))
                    }
                }
            }
        }
    }

    // 3. Hook Master Drill Card
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("coach_lab_hook_drill_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(R.string.coach_hook_drill_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (hookStreak > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = tr(R.string.coach_streak_badge, hookStreak),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Text(
                text = tr(R.string.coach_hook_drill_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (loadingHook) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
            } else {
                val drill = hookDrill
                if (drill == null) {
                    Text(
                        text = tr(R.string.coach_drill_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val promptWord = if (drill.direction == RackPracticeEngine.HookDirection.FRONT) {
                        "_ · ${drill.baseWord}"
                    } else {
                        "${drill.baseWord} · _"
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = promptWord,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = tr(
                                    if (drill.direction == RackPracticeEngine.HookDirection.FRONT) {
                                        R.string.coach_hook_front_prompt
                                    } else {
                                        R.string.coach_hook_back_prompt
                                    },
                                    drill.validHooks.size
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        drill.candidateLetters.forEach { letter ->
                            val isSelected = letter in pickedHooks
                            val isValid = letter in drill.validHooks
                            val chipColors = when {
                                !hookChecked -> FilterChipDefaults.filterChipColors()
                                isValid && isSelected -> FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                isValid && !isSelected -> FilterChipDefaults.filterChipColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    labelColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                !isValid && isSelected -> FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                                else -> FilterChipDefaults.filterChipColors()
                            }
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    if (!hookChecked) {
                                        pickedHooks = if (isSelected) pickedHooks - letter else pickedHooks + letter
                                    }
                                },
                                colors = chipColors,
                                label = {
                                    val display = if (hookChecked && isValid) {
                                        if (drill.direction == RackPracticeEngine.HookDirection.FRONT) "$letter${drill.baseWord}"
                                        else "${drill.baseWord}$letter"
                                    } else {
                                        letter
                                    }
                                    Text(display, fontWeight = FontWeight.Bold)
                                },
                                trailingIcon = if (hookChecked) {
                                    when {
                                        isValid -> {
                                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                        }
                                        isSelected -> {
                                            { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                        }
                                        else -> null
                                    }
                                } else null,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("coach_hook_letter_$letter")
                            )
                        }
                    }

                    if (hookChecked) {
                        val hits = pickedHooks.intersect(drill.validHooks).size
                        val wrong = (pickedHooks - drill.validHooks).size
                        val perfect = hits == drill.validHooks.size && wrong == 0
                        Text(
                            text = if (perfect) {
                                tr(R.string.coach_hook_perfect, drill.validHooks.size)
                            } else {
                                tr(R.string.coach_hook_result, hits, drill.validHooks.size, wrong)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (perfect) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!hookChecked) {
                            Button(
                                onClick = {
                                    hookChecked = true
                                    val perfect = pickedHooks == drill.validHooks
                                    hookStreak = if (perfect) hookStreak + 1 else 0
                                },
                                enabled = pickedHooks.isNotEmpty(),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("coach_hook_check_btn")
                            ) {
                                Text(tr(R.string.practice_drill_check))
                            }
                        }
                        FilledTonalButton(
                            onClick = { loadHookDrill() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("coach_hook_next_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.coach_next_puzzle_btn))
                        }
                    }
                }
            }
        }
    }
}
