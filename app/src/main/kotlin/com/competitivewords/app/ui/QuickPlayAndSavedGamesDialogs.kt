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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
                    tr(R.string.quick_play_customize_title),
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
                // Ruleset / Preset
                Text(
                    tr(R.string.quick_play_ruleset_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    availableRulesets.forEach { rs ->
                        FilterChip(
                            selected = draft.rulesetId == rs.id,
                            onClick = { draft = draft.copy(rulesetId = rs.id) },
                            label = { Text(rs.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }

                // Dictionary Language
                Text(
                    tr(R.string.quick_play_language_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = draft.languageCode.isBlank(),
                        onClick = { draft = draft.copy(languageCode = "") },
                        label = { Text(tr(R.string.quick_play_default_option)) }
                    )
                    availableLanguages.forEach { code ->
                        FilterChip(
                            selected = draft.languageCode.equals(code, ignoreCase = true),
                            onClick = { draft = draft.copy(languageCode = code) },
                            label = { Text(AppLocalization.nativeLanguageName(code)) }
                        )
                    }
                }

                // Number of AI Opponents (1..3)
                Text(
                    tr(R.string.quick_play_opponents_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (count in 1..3) {
                        FilterChip(
                            selected = draft.opponentCount == count,
                            onClick = { draft = draft.copy(opponentCount = count) },
                            label = { Text(tr(R.string.quick_play_bots_count, count)) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // AI Difficulty Level (1..12)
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

                // AI Play Style
                Text(
                    tr(R.string.quick_play_ai_style_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AiStyle.values().forEach { style ->
                        FilterChip(
                            selected = draft.aiStyle == style,
                            onClick = { draft = draft.copy(aiStyle = style) },
                            label = { Text(AppLocalization.aiStyleName(res, style)) }
                        )
                    }
                }

                // Board Size Override
                Text(
                    tr(R.string.quick_play_board_size_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                val sizeOptions = listOf(0, 9, 11, 15, 21)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    sizeOptions.forEach { sz ->
                        FilterChip(
                            selected = draft.boardSizeOverride == sz,
                            onClick = { draft = draft.copy(boardSizeOverride = sz) },
                            label = {
                                Text(
                                    if (sz == 0) tr(R.string.quick_play_default_option) else "${sz}×${sz}"
                                )
                            }
                        )
                    }
                }

                // Timer Override
                Text(
                    tr(R.string.quick_play_timer_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = draft.clockModeOverride == null,
                        onClick = { draft = draft.copy(clockModeOverride = null, clockSecondsOverride = 0) },
                        label = { Text(tr(R.string.quick_play_default_option)) }
                    )
                    FilterChip(
                        selected = draft.clockModeOverride == MatchClockMode.NONE,
                        onClick = { draft = draft.copy(clockModeOverride = MatchClockMode.NONE, clockSecondsOverride = 0) },
                        label = { Text(AppLocalization.clockModeLabel(res, MatchClockMode.NONE)) }
                    )
                    FilterChip(
                        selected = draft.clockModeOverride == MatchClockMode.PER_TURN,
                        onClick = { draft = draft.copy(clockModeOverride = MatchClockMode.PER_TURN, clockSecondsOverride = 60) },
                        label = { Text("${AppLocalization.clockModeLabel(res, MatchClockMode.PER_TURN)} (60s)") }
                    )
                    FilterChip(
                        selected = draft.clockModeOverride == MatchClockMode.CHESS_CLOCK,
                        onClick = { draft = draft.copy(clockModeOverride = MatchClockMode.CHESS_CLOCK, clockSecondsOverride = 600) },
                        label = { Text("${AppLocalization.clockModeLabel(res, MatchClockMode.CHESS_CLOCK)} (10m)") }
                    )
                }

                OutlinedButton(
                    onClick = {
                        draft = QuickPlaySettings()
                        viewModel.resetQuickPlaySettings()
                    },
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
