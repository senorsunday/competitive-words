package com.competitivewords.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind

/**
 * A card whose header row expands or collapses its content (progressive disclosure).
 * The header is a real button with a 56dp target that announces its expanded state, and its
 * title is a heading for screen readers.
 */
@Composable
internal fun ExpandableSection(
    title: String,
    summary: String?,
    testTag: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by rememberSaveable(testTag) { mutableStateOf(initiallyExpanded) }
    val stateLabel = tr(if (expanded) R.string.section_state_expanded else R.string.section_state_collapsed)
    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics { stateDescription = stateLabel }
                .testTag(testTag)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
                if (!summary.isNullOrBlank()) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val reduceMotion = LocalAccessibilitySettings.current.reduceMotion
        AnimatedVisibility(
            visible = expanded,
            enter = if (reduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
            exit = if (reduceMotion) ExitTransition.None else fadeOut() + shrinkVertically()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
            )
        }
    }
}

/** A plain navigation row: icon, title, optional summary and a chevron, at least 56dp tall. */
@Composable
internal fun HomeNavRow(
    icon: ImageVector,
    title: String,
    summary: String?,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (!summary.isNullOrBlank()) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(AppIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The modes offered in the New game sheet. Standard starts right away; the others open their setup. */
private data class NewGameModeRow(
    val mode: NewGameMode,
    val icon: ImageVector,
    val title: String,
    val subtitle: String
)

enum class NewGameMode { STANDARD, GROWING_BOARD, FREE_FOR_ALL, ITEM_MODE, SHIFTY }

internal val LabsModes: List<Pair<SpecialModeKind, Int>> = listOf(
    SpecialModeKind.THEME_MODE to R.string.mode_theme_title,
    SpecialModeKind.TERRITORY to R.string.mode_territory_title,
    SpecialModeKind.DRAFT to R.string.mode_draft_title,
    SpecialModeKind.BOMB_SQUARES to R.string.mode_bombs_title,
    SpecialModeKind.COOP_CROSSWORD to R.string.mode_coop_title,
    SpecialModeKind.KING_OF_THE_HILL to R.string.mode_koth_title
)

/**
 * New game sheet: everything needed to start a game against the computer, one decision per row
 * (computer skill, mode, rules), with one filled Start button at the bottom. In-development modes
 * stay folded under Labs, and detailed options open the Customize dialog only when asked for.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NewGameSheet(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onDismiss: () -> Unit,
    onStartStandard: () -> Unit,
    onOpenGrowingBoard: () -> Unit,
    onOpenFreeForAll: () -> Unit,
    onOpenItemMode: () -> Unit,
    onOpenShiftyMode: () -> Unit,
    onOpenSpecialMode: (SpecialModeKind) -> Unit,
    onCustomize: () -> Unit
) {
    val res = LocalAppResources.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var mode by rememberSaveable { mutableStateOf(NewGameMode.STANDARD) }
    var labsExpanded by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("home_new_game_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                tr(R.string.home_new_game),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )

            // Mode: Standard is the default; the others open their own setup screen.
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.selectableGroup()
            ) {
                Text(
                    tr(R.string.new_game_mode_heading),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() }
                )
                val unlockedItems = uiState.itemModeProgress.unlockedItems().size
                val totalItems = com.competitivewords.core.engine.ItemType.entries.size
                val modeRows = listOf(
                    NewGameModeRow(NewGameMode.STANDARD, AppIcons.SportsEsports, tr(R.string.new_game_mode_standard), tr(R.string.new_game_mode_standard_sub)),
                    NewGameModeRow(NewGameMode.GROWING_BOARD, AppIcons.TrendingUp, tr(R.string.gb_home_title), tr(R.string.gb_home_sub)),
                    NewGameModeRow(NewGameMode.FREE_FOR_ALL, AppIcons.Bolt, tr(R.string.ffa_home_title), tr(R.string.ffa_home_sub)),
                    NewGameModeRow(NewGameMode.ITEM_MODE, AppIcons.AutoAwesome, tr(R.string.item_home_title), tr(R.string.item_home_sub, unlockedItems, totalItems)),
                    NewGameModeRow(NewGameMode.SHIFTY, AppIcons.SwapHoriz, tr(R.string.shifty_home_title), tr(R.string.shifty_home_sub))
                )
                for ((m, modeIcon, title, sub) in modeRows) {
                    val selected = mode == m
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            if (selected) 2.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .selectable(selected = selected, role = Role.RadioButton) { mode = m }
                            .testTag("new_game_mode_${m.name.lowercase()}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 56.dp)
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                modeIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Labs: in-development modes, collapsed by default
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { labsExpanded = !labsExpanded }
                        .semantics {
                            stateDescription = res.getString(
                                if (labsExpanded) R.string.section_state_expanded else R.string.section_state_collapsed
                            )
                        }
                        .testTag("home_in_dev_modes_toggle")
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text(
                        tr(R.string.in_development_modes_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        tr(R.string.in_development_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        if (labsExpanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                val labsReduceMotion = LocalAccessibilitySettings.current.reduceMotion
                AnimatedVisibility(
                    visible = labsExpanded,
                    enter = if (labsReduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
                    exit = if (labsReduceMotion) ExitTransition.None else fadeOut() + shrinkVertically()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            tr(R.string.in_development_modes_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for ((kind, titleRes) in LabsModes) {
                                OutlinedButton(
                                    onClick = { onOpenSpecialMode(kind) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("home_special_card_${kind.name.lowercase()}")
                                ) {
                                    Text(tr(titleRes))
                                }
                            }
                        }
                    }
                }
            }

            // Rules and options sit at the bottom, next to Start. Only Standard starts from here;
            // every other mode has its own setup page with its own bot and skill choices.
            if (mode == NewGameMode.STANDARD) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        tr(R.string.new_game_rules_row),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() }
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        HomeNavRow(
                            icon = AppIcons.Tune,
                            title = tr(R.string.quick_play_ruleset_label),
                            summary = quickPlaySummaryText(uiState, viewModel),
                            testTag = "new_game_customize_row",
                            onClick = onCustomize
                        )
                    }
                    // Computer skill only matters when at least one bot plays.
                    if (uiState.quickPlaySettings.opponentCount > 0) {
                        NewGameSkillPicker(
                            aiTier = uiState.quickPlaySettings.aiTier,
                            onSelectLevel = { viewModel.setQuickAiDifficulty(it) }
                        )
                    }
                }
            }

            HorizontalDivider()
            val startLabel = when (mode) {
                NewGameMode.STANDARD -> tr(R.string.new_game_start_btn)
                NewGameMode.GROWING_BOARD -> tr(R.string.new_game_setup_btn, tr(R.string.gb_home_title))
                NewGameMode.FREE_FOR_ALL -> tr(R.string.new_game_setup_btn, tr(R.string.ffa_home_title))
                NewGameMode.ITEM_MODE -> tr(R.string.new_game_setup_btn, tr(R.string.item_home_title))
                NewGameMode.SHIFTY -> tr(R.string.new_game_setup_btn, tr(R.string.shifty_home_title))
            }
            Button(
                onClick = {
                    when (mode) {
                        NewGameMode.STANDARD -> onStartStandard()
                        NewGameMode.GROWING_BOARD -> onOpenGrowingBoard()
                        NewGameMode.FREE_FOR_ALL -> onOpenFreeForAll()
                        NewGameMode.ITEM_MODE -> onOpenItemMode()
                        NewGameMode.SHIFTY -> onOpenShiftyMode()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .testTag("home_quick_play_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(startLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

/**
 * Computer skill as one segmented control: four mutually exclusive bands in a single row,
 * with the chosen band's level and a one-line description under it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewGameSkillPicker(aiTier: Int, onSelectLevel: (Int) -> Unit) {
    val res = LocalAppResources.current
    val activeBand = AiDifficulty.Band.of(aiTier)
    val bands = listOf(AiDifficulty.Band.EASY, AiDifficulty.Band.MEDIUM, AiDifficulty.Band.HARD, AiDifficulty.Band.EXPERT)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            tr(R.string.home_computer_skill_heading, AppLocalization.aiLevelLabel(res, aiTier)),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            bands.forEachIndexed { index, band ->
                SegmentedButton(
                    selected = activeBand == band,
                    onClick = { onSelectLevel(band.presetLevel) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = bands.size),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("new_game_skill_${band.name.lowercase()}")
                ) {
                    Text(AppLocalization.aiBandLabel(res, band), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(
            AppLocalization.aiLevelSummary(res, aiTier),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** A game from another mode that can be picked up again from Home. */
internal data class HomeResumable(
    val key: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val onResume: () -> Unit
)

/** One Continue row: tapping anywhere on it, or its play button, resumes the game. */
@Composable
internal fun HomeResumableRow(game: HomeResumable) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = game.onResume)
            .testTag("home_resume_${game.key}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(game.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    game.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    game.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalIconButton(onClick = game.onResume, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.PlayArrow, contentDescription = tr(R.string.home_continue_game))
            }
        }
    }
}
