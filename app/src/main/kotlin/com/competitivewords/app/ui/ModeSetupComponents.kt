package com.competitivewords.app.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.model.PlayerSeat
import kotlin.math.roundToInt

/**
 * Shared Home screen entry card for Growing Board, Free-for-All, Item Mode,
 * Shifty Mode, and all In-Development Modes.
 */
@Composable
internal fun ModeLauncherCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accentColor: Color,
    onAccentColor: Color,
    containerColor: Color,
    highContrast: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedCard(
        border = BorderStroke(
            width = if (highContrast) 2.dp else 1.dp,
            color = accentColor.copy(alpha = 0.60f)
        ),
        colors = CardDefaults.outlinedCardColors(containerColor = containerColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(onClick = onClick)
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
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Shared responsive scroll shell for all special-mode setup screens
 * (Growing Board, Free-for-All, Item Mode, Shifty Mode, and In-Development Modes).
 * Centers content at max 600.dp on tablets/foldables while preserving consistent 16.dp edges.
 */
@Composable
internal fun ModeSetupScrollContainer(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}

/**
 * Unified hero banner shared by Growing Board, Free-for-All, Item Mode, Shifty Mode,
 * and all In-Development Modes.
 */
@Composable
internal fun ModeSetupHeroCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    onContainerColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    badgeColor: Color = MaterialTheme.colorScheme.primary,
    badgeContentColor: Color = MaterialTheme.colorScheme.onPrimary,
    pillBadgeText: String? = null,
    metaText: String? = null,
    modifier: Modifier = Modifier
) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = containerColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = badgeColor,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = badgeContentColor,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = onContainerColor,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .semantics { heading() }
                        )
                        if (pillBadgeText != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = pillBadgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = onContainerColor.copy(alpha = 0.88f)
                    )
                }
            }
            if (metaText != null) {
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeColor
                )
            }
        }
    }
}

internal data class ModeSetupTabOption<T>(
    val value: T,
    val label: String,
    val testTag: String
)

/**
 * Unified top-level play-format segmented switcher placed directly beneath the hero card
 * on every mode setup screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> ModeSetupPlayModeTabs(
    options: List<ModeSetupTabOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    locked: Boolean = false,
    rowTestTag: String? = null,
    modifier: Modifier = Modifier
) {
    SingleChoiceSegmentedButtonRow(
        modifier = modifier
            .fillMaxWidth()
            .then(if (rowTestTag != null) Modifier.testTag(rowTestTag) else Modifier)
    ) {
        options.forEachIndexed { idx, option ->
            val isSelected = selected == option.value
            SegmentedButton(
                selected = isSelected,
                onClick = { if (!locked) onSelect(option.value) },
                enabled = !locked || isSelected,
                shape = SegmentedButtonDefaults.itemShape(index = idx, count = options.size),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(option.testTag)
            ) {
                Text(
                    text = option.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Standard 2-tab Local / Bots vs Multiplayer switcher shared by Growing Board (Normal),
 * Item Mode, and Shifty Mode.
 */
@Composable
internal fun ModeSetupLocalMultiplayerTabs(
    isMultiplayer: Boolean,
    onSelectMultiplayer: (Boolean) -> Unit,
    localTestTag: String,
    multiplayerTestTag: String,
    rowTestTag: String,
    modifier: Modifier = Modifier
) {
    ModeSetupPlayModeTabs(
        options = listOf(
            ModeSetupTabOption(
                value = false,
                label = tr(R.string.gb_hard_mp_local_tab),
                testTag = localTestTag
            ),
            ModeSetupTabOption(
                value = true,
                label = tr(R.string.mode_setup_tab_multiplayer),
                testTag = multiplayerTestTag
            )
        ),
        selected = isMultiplayer,
        onSelect = onSelectMultiplayer,
        rowTestTag = rowTestTag,
        modifier = modifier
    )
}

/**
 * Unified settings section container using an OutlinedCard with consistent padding and header typography.
 */
@Composable
internal fun ModeSetupSectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    OutlinedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
            }
            content()
        }
    }
}

internal data class ModeSetupChipOption<T>(
    val value: T,
    val label: String,
    val testTag: String? = null
)

/**
 * Shared 48.dp-accessible FilterChip selector row (equal-width Row or wrapping FlowRow).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ModeSetupChipRow(
    options: List<ModeSetupChipOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    equalWidth: Boolean = true,
    modifier: Modifier = Modifier
) {
    if (equalWidth) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = selected == option.value,
                    onClick = { onSelect(option.value) },
                    label = {
                        Text(
                            text = option.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .then(if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier)
                )
            }
        }
    } else {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = selected == option.value,
                    onClick = { onSelect(option.value) },
                    label = { Text(option.label) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .then(if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier)
                )
            }
        }
    }
}

/**
 * Unified selectable option card (border highlight + tonal fill + CheckCircle indicator)
 * shared by Growing Board, Free-for-All board format picker, and In-Dev mode selector.
 */
@Composable
internal fun ModeSetupSelectableOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
    testTag: String? = null,
    modifier: Modifier = Modifier
) {
    OutlinedCard(
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        modifier = modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            // Single-choice semantics so TalkBack says which option is selected.
            .semantics {
                this.selected = selected
                role = Role.RadioButton
            }
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * Unified AI Difficulty Slider control shared across all mode setup screens.
 */
@Composable
internal fun ModeSetupAiDifficultyControl(
    aiTier: Int,
    onSelectAiTier: (Int) -> Unit,
    minLevel: Int = 1,
    maxLevel: Int = PlayerSeat.MAX_AI_LEVEL,
    modifier: Modifier = Modifier
) {
    val safeMin = minLevel.coerceAtLeast(1)
    val safeMax = maxLevel.coerceAtLeast(safeMin + 1)
    val clamped = aiTier.coerceIn(safeMin, safeMax)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = tr(R.string.gb_ai_level_label, clamped),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Slider(
            value = clamped.toFloat(),
            onValueChange = { onSelectAiTier(it.roundToInt().coerceIn(safeMin, safeMax)) },
            valueRange = safeMin.toFloat()..safeMax.toFloat(),
            steps = (safeMax - safeMin - 1).coerceAtLeast(0),
            modifier = Modifier.testTag("mode_setup_ai_slider")
        )
    }
}

/**
 * Unified Board Size selector card shared by Item Mode and Shifty Mode.
 */
@Composable
internal fun ModeSetupBoardSizeCard(
    title: String,
    selectedBoardSize: Int,
    onSelectBoardSize: (Int) -> Unit,
    sizes: List<Int> = listOf(9, 11, 15),
    labelForSize: @Composable (Int) -> String = { "${it}×${it}" },
    tagForSize: ((Int) -> String)? = null,
    modifier: Modifier = Modifier
) {
    ModeSetupSectionCard(title = title, modifier = modifier) {
        ModeSetupChipRow(
            options = sizes.map { size ->
                ModeSetupChipOption(
                    value = size,
                    label = labelForSize(size),
                    testTag = tagForSize?.invoke(size)
                )
            },
            selected = selectedBoardSize,
            onSelect = onSelectBoardSize
        )
    }
}

/**
 * Shared roster & AI difficulty controls for all In-Development Modes,
 * reused in both SpecialModesScreen and LobbyScreen.
 */
@Composable
internal fun SpecialModeRosterControls(
    isCoop: Boolean,
    passAndPlay: Boolean,
    botOrExtraPlayers: Int,
    onSelectCount: (Int) -> Unit,
    aiTier: Int,
    onSelectAiTier: (Int) -> Unit,
    minAiLevel: Int,
    maxAiLevel: Int,
    countTagPrefix: String = "submenu_count"
) {
    if (!isCoop) {
        Text(
            text = if (passAndPlay) {
                tr(R.string.special_mode_players_count, botOrExtraPlayers + 1)
            } else {
                tr(R.string.special_mode_bots_count, botOrExtraPlayers)
            },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        ModeSetupChipRow(
            options = listOf(1, 2, 3).map { count ->
                ModeSetupChipOption(
                    value = count,
                    label = if (passAndPlay) "${count + 1}P" else tr(R.string.gb_bots_chip, count),
                    testTag = "${countTagPrefix}_$count"
                )
            },
            selected = botOrExtraPlayers,
            onSelect = onSelectCount
        )
    }

    if (!passAndPlay) {
        ModeSetupAiDifficultyControl(
            aiTier = aiTier,
            onSelectAiTier = onSelectAiTier,
            minLevel = minAiLevel,
            maxLevel = maxAiLevel
        )
    }
}

/**
 * Unified Multiplayer Lobby entry card for turn-based special modes
 * (Growing Board Normal, Item Mode, Shifty Mode).
 */
@Composable
internal fun ModeMultiplayerLobbyCard(
    buttonTestTag: String,
    onOpenLobby: () -> Unit,
    enabled: Boolean = true,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    OutlinedCard(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.28f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondary,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Groups,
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
                        text = tr(R.string.mode_setup_mp_card_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = tr(
                            if (LocalCloudAccountAvailable.current) R.string.mode_setup_mp_card_desc
                            else R.string.mode_setup_mp_card_desc_no_cloud
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (extraContent != null) {
                extraContent()
            }

            Button(
                onClick = onOpenLobby,
                enabled = enabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .testTag(buttonTestTag)
            ) {
                Icon(
                    imageVector = AppIcons.Groups,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = tr(R.string.mode_setup_mp_open_lobby_btn),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Unified primary launch CTA button shared across all mode setup screens.
 */
@Composable
internal fun ModeSetupPrimaryActionButton(
    text: String,
    onClick: () -> Unit,
    testTag: String,
    icon: ImageVector = Icons.Default.PlayArrow,
    enabled: Boolean = true,
    busy: Boolean = false,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .testTag(testTag)
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
