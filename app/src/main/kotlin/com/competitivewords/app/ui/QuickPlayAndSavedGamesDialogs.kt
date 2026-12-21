package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.data.ActiveMatchSnapshot
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.QuickPlaySettings
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.MatchClockMode
import kotlin.math.roundToInt

/**
 * Formats a concise human-readable summary of the player's saved Quick Play preferences (Issue #53).
 */
@Composable
internal fun quickPlaySummaryText(
    uiState: AppUiState,
    viewModel: AppViewModel
): String {
    val res = LocalAppResources.current
    val qp = uiState.quickPlaySettings
    val resolved = remember(qp, uiState.savedRulesets, uiState.installedLexicons, uiState.activeRuleset) {
        viewModel.resolveQuickPlayRuleset(qp)
    }
    val parts = mutableListOf<String>()
    parts += resolved.name
    parts += "${resolved.boardWidth}×${resolved.boardHeight}"
    parts += res.getString(R.string.quick_play_bots_count, qp.opponentCount)
    if (qp.languageCode.isNotBlank()) {
        parts += qp.languageCode.uppercase()
    }
    if (resolved.matchClock.mode != MatchClockMode.NONE) {
        parts += AppLocalization.clockModeLabel(res, resolved.matchClock.mode)
    }
    return parts.joinToString(" • ")
}

/**
 * Interactive dialog for customizing & persisting Quick Play defaults (Issue #53),
 * including one-tap Reset to Defaults.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickPlayCustomizeDialog(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onDismiss: () -> Unit
) {
    val res = LocalAppResources.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(uiState.quickPlaySettings) { mutableStateOf(uiState.quickPlaySettings) }

    val availableRulesets = remember(uiState.savedRulesets, uiState.installedLexicons) {
        val presets = RulesetPresets.allPresets(uiState.installedLexicons).map { it.ruleset }
        val byId = LinkedHashMap<String, com.competitivewords.core.model.Ruleset>()
        uiState.savedRulesets.forEach { byId[it.id] = it }
        presets.forEach { byId.putIfAbsent(it.id, it) }
        byId.values.toList()
    }
    val availableLanguages = remember(uiState.installedLexicons) {
        uiState.installedLexicons.map { it.languageCode }.distinct()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(AppIcons.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    tr(R.string.new_game_rules_row),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // One control per question, each sized to its choices (Hick's law):
                // long lists become dropdowns, short exclusive sets become segmented rows.
                val defaultLabel = tr(R.string.quick_play_default_option)
                QuickPlayDropdown(
                    label = tr(R.string.quick_play_ruleset_label),
                    options = availableRulesets.map { it.id },
                    selected = draft.rulesetId,
                    optionLabel = { id ->
                        availableRulesets.firstOrNull { it.id == id }
                            ?.let { rs -> if (rs.name.contains("${rs.boardWidth}×")) rs.name else "${rs.name} (${rs.boardWidth}×${rs.boardHeight})" }
                            ?: defaultLabel
                    },
                    onSelect = { draft = draft.copy(rulesetId = it) },
                    testTag = "quick_play_ruleset_dropdown"
                )
                QuickPlayDropdown(
                    label = tr(R.string.quick_play_language_label),
                    options = listOf("") + availableLanguages,
                    selected = availableLanguages.firstOrNull { it.equals(draft.languageCode, ignoreCase = true) } ?: "",
                    optionLabel = { code -> if (code.isBlank()) defaultLabel else AppLocalization.nativeLanguageName(code) },
                    onSelect = { draft = draft.copy(languageCode = it) },
                    testTag = "quick_play_language_dropdown"
                )
                QuickPlaySegmented(
                    label = tr(R.string.quick_play_opponents_label),
                    options = listOf(1, 2, 3),
                    selected = draft.opponentCount,
                    optionLabel = { it.toString() },
                    onSelect = { draft = draft.copy(opponentCount = it) },
                    testTagPrefix = "quick_play_bots"
                )

                // Rarely changed options stay folded until asked for.
                var showMore by rememberSaveable { mutableStateOf(false) }
                TextButton(
                    onClick = { showMore = !showMore },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            stateDescription = res.getString(
                                if (showMore) R.string.section_state_expanded else R.string.section_state_collapsed
                            )
                        }
                        .testTag("quick_play_more_options_toggle")
                ) {
                    Text(tr(R.string.quick_play_more_options))
                    Spacer(Modifier.width(4.dp))
                    Icon(if (showMore) AppIcons.ExpandLess else AppIcons.ExpandMore, contentDescription = null)
                }
                if (showMore) {
                    // Exact level (1 to 12) for players who want finer steps than the four bands.
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            tr(R.string.home_computer_skill_heading, AppLocalization.aiLevelLabel(res, draft.aiTier)),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Slider(
                            value = draft.aiTier.toFloat(),
                            onValueChange = { draft = draft.copy(aiTier = it.roundToInt().coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)) },
                            valueRange = AiDifficulty.MIN_LEVEL.toFloat()..AiDifficulty.MAX_LEVEL.toFloat(),
                            steps = AiDifficulty.MAX_LEVEL - AiDifficulty.MIN_LEVEL - 1
                        )
                    }
                    QuickPlayDropdown(
                        label = tr(R.string.quick_play_ai_style_label),
                        options = AiStyle.values().toList(),
                        selected = draft.aiStyle,
                        optionLabel = { AppLocalization.aiStyleName(res, it) },
                        onSelect = { draft = draft.copy(aiStyle = it) },
                        testTag = "quick_play_ai_style_dropdown"
                    )
                    QuickPlayDropdown(
                        label = tr(R.string.quick_play_board_size_label),
                        options = listOf(0, 9, 11, 15, 21),
                        selected = draft.boardSizeOverride,
                        optionLabel = { sz -> if (sz == 0) defaultLabel else "${sz}×${sz}" },
                        onSelect = { draft = draft.copy(boardSizeOverride = it) },
                        testTag = "quick_play_board_size_dropdown"
                    )
                    val timerOptions = listOf<Pair<MatchClockMode?, Int>>(
                        null to 0,
                        MatchClockMode.NONE to 0,
                        MatchClockMode.PER_TURN to 60,
                        MatchClockMode.CHESS_CLOCK to 600
                    )
                    QuickPlayDropdown(
                        label = tr(R.string.quick_play_timer_label),
                        options = timerOptions,
                        selected = timerOptions.firstOrNull { it.first == draft.clockModeOverride } ?: timerOptions.first(),
                        optionLabel = { (mode, _) ->
                            when (mode) {
                                null -> defaultLabel
                                MatchClockMode.PER_TURN -> "${AppLocalization.clockModeLabel(res, mode)} (60s)"
                                MatchClockMode.CHESS_CLOCK -> "${AppLocalization.clockModeLabel(res, mode)} (10m)"
                                else -> AppLocalization.clockModeLabel(res, mode)
                            }
                        },
                        onSelect = { (mode, secs) -> draft = draft.copy(clockModeOverride = mode, clockSecondsOverride = secs) },
                        testTag = "quick_play_timer_dropdown"
                    )
                }

                OutlinedButton(
                    // Resets the draft only; Save commits it and Cancel keeps the saved settings.
                    onClick = { draft = QuickPlaySettings() },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(AppIcons.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.quick_play_reset_btn))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 52.dp)
                ) {
                    Text(tr(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        viewModel.updateQuickPlaySettings(draft)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1.4f).defaultMinSize(minHeight = 52.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.quick_play_save_btn))
                }
            }
        }
    }
}

/** A labelled, read-only dropdown for one choice out of a long list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> QuickPlayDropdown(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    testTag: String
) {
    var expanded by remember { mutableStateOf(false) }
    val labels = options.map { optionLabel(it) }
    val selectedLabel = labels.getOrNull(options.indexOf(selected)) ?: labels.firstOrNull().orEmpty()
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth().testTag(testTag)
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(
                    text = { Text(labels[index]) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                    leadingIcon = if (option == selected) {
                        { Icon(Icons.Default.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                )
            }
        }
    }
}

/** A labelled segmented row for a short set of mutually exclusive choices. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> QuickPlaySegmented(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    testTagPrefix: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_${optionLabel(option)}")
                ) {
                    Text(optionLabel(option))
                }
            }
        }
    }
}

/**
 * Capacity-limit eviction warning dialog (Issue #56):
 * Never silently overwrites an older unfinished game. Lets the user explicitly pick
 * which unfinished game to archive/remove before starting a new game, or cancel.
 */
@Composable
internal fun SavedGamesFullDialog(
    savedMatches: List<ActiveMatchSnapshot>,
    localPlayerId: String,
    onEvictAndContinue: (evictMatchId: String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text(
                tr(R.string.saved_games_full_title, savedMatches.size, LocalStorageRepository.MAX_SAVED_IN_PROGRESS_MATCHES),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    tr(R.string.saved_games_full_body, LocalStorageRepository.MAX_SAVED_IN_PROGRESS_MATCHES),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                savedMatches.forEach { snap ->
                    val isHuman = snap.hasHumanOpponent(localPlayerId)
                    val scoreLine = snap.state.seats.joinToString(" • ") { s ->
                        "${s.displayName}: ${snap.state.scores[s.seatIndex] ?: 0}"
                    }
                    OutlinedCard(
                        border = BorderStroke(
                            width = if (isHuman) 2.dp else 1.dp,
                            color = if (isHuman) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        snap.state.ruleset.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isHuman) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(4.dp)
                                        ) {
                                            Text(
                                                tr(R.string.saved_games_human_badge),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    scoreLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    tr(R.string.saved_games_turn_label, snap.state.turnNumber),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            FilledTonalButton(
                                onClick = { onEvictAndContinue(snap.state.matchId) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr(R.string.saved_games_remove_btn))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_cancel))
            }
        }
    )
}
