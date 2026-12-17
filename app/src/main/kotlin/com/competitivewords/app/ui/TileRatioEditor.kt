package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.competitivewords.app.R
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.model.TileSpec
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.tiles.TileRatioBreakdown
import com.competitivewords.core.tiles.TileRatioCategory
import com.competitivewords.core.tiles.TileRatioPreset
import com.competitivewords.core.tiles.TileRatioPresets

private enum class TileStudioFilter {
    ALL,
    VOWELS,
    CONSONANTS,
    HIGH_VALUE,
    EXCLUDED
}

/**
 * Modular Tile Ratios & Distribution section embedded inside [RulesetEditorScreen].
 * Lets players apply 1-tap ratio presets, nudge vowel/consonant/high-value/blank groups,
 * or open the full-screen [TileRatioStudioDialog] to customize individual tile counts & points.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TileRatioControlsSection(
    languageBase: TileDistribution,
    customDistribution: TileDistribution?,
    effectiveBagSize: Int,
    onCustomDistributionChange: (TileDistribution?) -> Unit,
    onUseExactCount: (Int) -> Unit
) {
    var showStudioDialog by remember { mutableStateOf(false) }

    // Rows set to zero drop out of the saved distribution, but their edited points are kept here
    // so turning a tile back on restores what the player set rather than the language default.
    var zeroRowEdits by remember(languageBase) { mutableStateOf<Map<String, TileSpec>>(emptyMap()) }
    val alignedSpecs = remember(languageBase, customDistribution, zeroRowEdits) {
        if (customDistribution != null) {
            TileRatioPresets.alignWithBase(customDistribution, languageBase).map { spec ->
                if (spec.count == 0 && !spec.isBlank) zeroRowEdits[spec.symbol] ?: spec else spec
            }
        } else {
            TileRatioPresets.orderBaseSpecs(languageBase)
        }
    }
    val breakdown = remember(alignedSpecs) {
        TileRatioPresets.computeBreakdown(alignedSpecs)
    }
    val isCustomEnabled = customDistribution != null
    val isScaled = breakdown.totalTiles > 0 && breakdown.totalTiles != effectiveBagSize

    fun updateSpecs(updated: List<TileSpec>) {
        zeroRowEdits = updated.filter { it.count == 0 && !it.isBlank }.associateBy { it.symbol }
        val active = TileRatioPresets.toActiveDistribution(updated)
        if (active != null) {
            onCustomDistributionChange(active)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = tr(R.string.ruleset_tile_ratios_toggle_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = tr(R.string.ruleset_tile_ratios_toggle_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = isCustomEnabled,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        val initial = TileRatioPresets.toActiveDistribution(TileRatioPresets.orderBaseSpecs(languageBase))
                        onCustomDistributionChange(initial)
                    } else {
                        onCustomDistributionChange(null)
                    }
                },
                modifier = Modifier.testTag("ruleset_tile_ratios_toggle_switch")
            )
        }

        // Live visual ratio bar (always visible so players see current language or custom mix)
        TileRatioSummaryCard(
            breakdown = breakdown,
            effectiveBagSize = effectiveBagSize,
            isCustomEnabled = isCustomEnabled,
            isScaled = isScaled,
            onUseExactCount = if (isCustomEnabled && isScaled && breakdown.totalTiles in 12..10_000) {
                { onUseExactCount(breakdown.totalTiles) }
            } else null
        )

        // 1-tap ratio presets strip
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(TileRatioPreset.entries, key = { it.name }) { preset ->
                val isSelected = preset == TileRatioPreset.LANGUAGE_DEFAULT && !isCustomEnabled
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        if (preset == TileRatioPreset.LANGUAGE_DEFAULT) {
                            onCustomDistributionChange(null)
                        } else {
                            updateSpecs(TileRatioPresets.applyPreset(languageBase, preset))
                        }
                    },
                    label = { Text(presetLabel(preset)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("tile_ratio_preset_${preset.name}")
                )
            }
        }

        // Quick group adjusters & full individual-tile studio button
        if (isCustomEnabled) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (breakdown.hasVowelConsonantSplit) {
                    AssistChip(
                        onClick = { updateSpecs(TileRatioPresets.adjustCategory(alignedSpecs, TileRatioCategory.VOWELS, +1)) },
                        label = { Text(tr(R.string.ruleset_tile_ratios_quick_vowels_plus)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("tile_ratio_quick_vowels_plus")
                    )
                    AssistChip(
                        onClick = { updateSpecs(TileRatioPresets.adjustCategory(alignedSpecs, TileRatioCategory.VOWELS, -1)) },
                        label = { Text(tr(R.string.ruleset_tile_ratios_quick_vowels_minus)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("tile_ratio_quick_vowels_minus")
                    )
                }
                AssistChip(
                    onClick = { updateSpecs(TileRatioPresets.adjustCategory(alignedSpecs, TileRatioCategory.HIGH_VALUE, +1)) },
                    label = { Text(tr(R.string.ruleset_tile_ratios_quick_high_plus)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("tile_ratio_quick_high_plus")
                )
                AssistChip(
                    onClick = { updateSpecs(TileRatioPresets.adjustCategory(alignedSpecs, TileRatioCategory.BLANKS, +1)) },
                    label = { Text(tr(R.string.ruleset_tile_ratios_quick_blanks_plus)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("tile_ratio_quick_blanks_plus")
                )
            }
        }

        FilledTonalButton(
            onClick = {
                if (!isCustomEnabled) {
                    val initial = TileRatioPresets.toActiveDistribution(TileRatioPresets.orderBaseSpecs(languageBase))
                    onCustomDistributionChange(initial)
                }
                showStudioDialog = true
            },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("ruleset_open_tile_ratio_studio")
        ) {
            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(tr(R.string.ruleset_tile_ratios_open_studio_btn, alignedSpecs.size))
        }
    }

    if (showStudioDialog) {
        TileRatioStudioDialog(
            languageBase = languageBase,
            specs = alignedSpecs,
            effectiveBagSize = effectiveBagSize,
            onSpecsChange = { updateSpecs(it) },
            onResetToDefault = {
                onCustomDistributionChange(null)
            },
            onUseExactCount = onUseExactCount,
            onDismiss = { showStudioDialog = false }
        )
    }
}

@Composable
private fun TileRatioSummaryCard(
    breakdown: TileRatioBreakdown,
    effectiveBagSize: Int,
    isCustomEnabled: Boolean,
    isScaled: Boolean,
    onUseExactCount: (() -> Unit)?
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Segmented horizontal ratio bar (Vowels | Consonants | Blanks)
            val totalF = breakdown.totalTiles.coerceAtLeast(1).toFloat()
            val vWeight = (breakdown.vowelCount / totalF).coerceAtLeast(0f)
            val cWeight = (breakdown.consonantCount / totalF).coerceAtLeast(0f)
            val bWeight = (breakdown.blankCount / totalF).coerceAtLeast(0f)
            val oWeight = (breakdown.otherCount / totalF).coerceAtLeast(0f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.outlineVariant),
                horizontalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                if (vWeight > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(vWeight)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
                if (cWeight > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(cWeight)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.secondary)
                    )
                }
                if (oWeight > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(oWeight)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.secondary)
                    )
                }
                if (bWeight > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(bWeight)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.tertiary)
                    )
                }
            }

            Text(
                text = if (breakdown.hasVowelConsonantSplit) {
                    tr(
                        R.string.ruleset_tile_ratios_vcb_summary,
                        breakdown.vowelPercent,
                        breakdown.consonantPercent,
                        breakdown.blankPercent
                    )
                } else {
                    tr(
                        R.string.ruleset_tile_ratios_symbols_summary,
                        breakdown.otherPercent,
                        breakdown.blankPercent
                    )
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(R.string.ruleset_tile_ratios_avg_pts, breakdown.averagePoints),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (breakdown.excludedCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = tr(R.string.ruleset_tile_ratios_excluded_count, breakdown.excludedCount),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (isCustomEnabled && isScaled) {
                Text(
                    text = tr(R.string.ruleset_tile_ratios_scaled_hint, breakdown.totalTiles, effectiveBagSize),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
                if (onUseExactCount != null) {
                    OutlinedButton(
                        onClick = onUseExactCount,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("tile_ratio_use_exact_count_btn")
                    ) {
                        Text(tr(R.string.ruleset_tile_ratios_use_exact_btn, breakdown.totalTiles))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TileRatioStudioDialog(
    languageBase: TileDistribution,
    specs: List<TileSpec>,
    effectiveBagSize: Int,
    onSpecsChange: (List<TileSpec>) -> Unit,
    onResetToDefault: () -> Unit,
    onUseExactCount: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var activeFilter by remember { mutableStateOf(TileStudioFilter.ALL) }
    var editPoints by remember { mutableStateOf(false) }

    val breakdown = remember(specs) { TileRatioPresets.computeBreakdown(specs) }
    val isScaled = breakdown.totalTiles > 0 && breakdown.totalTiles != effectiveBagSize
    // A symbol can have several rows (e.g. two "A" rows with different points), so each row is
    // identified by its position in [specs]; list keys, edits and scaled counts all use that index.
    val scaledCountByIndex = remember(specs, effectiveBagSize, isScaled) {
        if (!isScaled || effectiveBagSize < 12) {
            emptyMap()
        } else {
            val active = TileRatioPresets.toActiveDistribution(specs)
            if (active == null) {
                emptyMap()
            } else {
                // toActiveDistribution keeps the count > 0 rows in order, and scaleRowCounts maps them one
                // to one (rows that scale to zero included), so the zip lines up with the source rows.
                val scaled = LanguageRegistry.scaleRowCounts(active, effectiveBagSize)
                val activeIndices = specs.indices.filter { specs[it].count > 0 }
                activeIndices.zip(scaled).associate { (index, spec) -> index to spec.count }
            }
        }
    }

    val activeNonBlankTypes = remember(specs) { specs.count { !it.isBlank && it.count > 0 } }
    // Vowel and consonant filters only apply to alphabetic tile sets (not Hanzi).
    val hasAlphabeticTiles = remember(specs) {
        specs.any { !it.isBlank && TileRatioPresets.isAlphabeticSymbol(it.symbol) }
    }
    val visibleFilters = remember(hasAlphabeticTiles) {
        TileStudioFilter.entries.filter {
            hasAlphabeticTiles || (it != TileStudioFilter.VOWELS && it != TileStudioFilter.CONSONANTS)
        }
    }
    val filteredSpecs = remember(specs, activeFilter) {
        specs.withIndex().filter { (_, spec) ->
            when (activeFilter) {
                TileStudioFilter.ALL -> true
                TileStudioFilter.VOWELS -> !spec.isBlank && TileRatioPresets.isVowelSymbol(spec.symbol)
                TileStudioFilter.CONSONANTS -> !spec.isBlank && TileRatioPresets.isConsonantSymbol(spec.symbol)
                TileStudioFilter.HIGH_VALUE -> !spec.isBlank && spec.points >= 4
                TileStudioFilter.EXCLUDED -> spec.count == 0
            }
        }
    }

    fun updateSingleSpec(targetIndex: Int, transform: (TileSpec) -> TileSpec) {
        val next = specs.mapIndexed { index, spec ->
            if (index == targetIndex) transform(spec) else spec
        }
        if (next.any { !it.isBlank && it.count > 0 }) {
            onSpecsChange(next)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("tile_ratio_studio_dialog"),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = tr(R.string.ruleset_tile_ratios_studio_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Close, contentDescription = tr(R.string.action_close))
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                onResetToDefault()
                                activeFilter = TileStudioFilter.ALL
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("tile_ratio_studio_reset_btn")
                        ) {
                            Text(tr(R.string.ruleset_tile_ratios_reset_btn))
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("tile_ratio_studio_done_btn")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = tr(R.string.action_done))
                        }
                    }
                )
            }
        ) { pad ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TileRatioSummaryCard(
                    breakdown = breakdown,
                    effectiveBagSize = effectiveBagSize,
                    isCustomEnabled = true,
                    isScaled = isScaled,
                    onUseExactCount = if (isScaled && breakdown.totalTiles in 12..10_000) {
                        { onUseExactCount(breakdown.totalTiles) }
                    } else null
                )

                // Presets row inside studio
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(TileRatioPreset.entries, key = { it.name }) { preset ->
                        AssistChip(
                            onClick = {
                                if (preset == TileRatioPreset.LANGUAGE_DEFAULT) {
                                    onResetToDefault()
                                } else {
                                    onSpecsChange(TileRatioPresets.applyPreset(languageBase, preset))
                                }
                            },
                            label = { Text(presetLabel(preset)) },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        )
                    }
                }

                // Filter chips + Edit Points toggle
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        FilterChip(
                            selected = editPoints,
                            onClick = { editPoints = !editPoints },
                            label = { Text(tr(R.string.ruleset_tile_ratios_edit_points)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("tile_ratio_edit_points_chip")
                        )
                    }
                    items(visibleFilters, key = { it.name }) { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            label = { Text(filterLabel(filter)) },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = filteredSpecs,
                        key = { "row_${it.index}" }
                    ) { (specIndex, spec) ->
                        val sharePct = if (breakdown.totalTiles > 0) {
                            (spec.count * 100.0) / breakdown.totalTiles.toDouble()
                        } else 0.0
                        val scaledCount = if (isScaled) (scaledCountByIndex[specIndex] ?: 0) else null
                        val canDecrementCount = when {
                            spec.count <= 0 -> false
                            spec.isBlank -> true
                            spec.count > 1 -> true
                            else -> activeNonBlankTypes > 1
                        }
                        TileRatioEditorRow(
                            spec = spec,
                            sharePercent = sharePct,
                            scaledBagCount = scaledCount,
                            showPointsEditor = editPoints,
                            canDecrementCount = canDecrementCount,
                            onCountChange = { newCount ->
                                updateSingleSpec(specIndex) { it.copy(count = newCount.coerceIn(0, TileRatioPresets.MAX_TILE_COUNT)) }
                            },
                            onPointsChange = { newPts ->
                                if (!spec.isBlank) {
                                    updateSingleSpec(specIndex) { it.copy(points = newPts.coerceIn(0, TileRatioPresets.MAX_TILE_POINTS)) }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TileRatioEditorRow(
    spec: TileSpec,
    sharePercent: Double,
    scaledBagCount: Int?,
    showPointsEditor: Boolean,
    canDecrementCount: Boolean,
    onCountChange: (Int) -> Unit,
    onPointsChange: (Int) -> Unit
) {
    val label = if (spec.isBlank) tr(R.string.ruleset_tile_ratios_blank_label) else spec.symbol
    val isExcluded = spec.count == 0
    val tileKey = if (spec.isBlank) "blank" else spec.symbol

    OutlinedCard(
        border = BorderStroke(
            width = 1.dp,
            color = if (isExcluded) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isExcluded) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tile_ratio_row_$tileKey")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Mini tile preview badge
                Surface(
                    color = when {
                        isExcluded -> MaterialTheme.colorScheme.surfaceVariant
                        spec.isBlank -> MaterialTheme.colorScheme.tertiaryContainer
                        TileRatioPresets.isVowelSymbol(spec.symbol) -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.secondaryContainer
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize().padding(4.dp)) {
                        Text(
                            text = if (spec.isBlank) "★" else spec.symbol,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = when {
                                isExcluded -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                spec.isBlank -> MaterialTheme.colorScheme.onTertiaryContainer
                                TileRatioPresets.isVowelSymbol(spec.symbol) -> MaterialTheme.colorScheme.onPrimaryContainer
                                else -> MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            maxLines = 1,
                            modifier = Modifier.align(Alignment.Center)
                        )
                        if (!spec.isBlank) {
                            Text(
                                text = spec.points.toString(),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.BottomEnd)
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = tr(R.string.ruleset_tile_ratios_pts_label, spec.points),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val detail = buildString {
                        append(tr(R.string.ruleset_tile_ratios_share_label, sharePercent))
                        if (scaledBagCount != null) {
                            append("  ")
                            append(tr(R.string.ruleset_tile_ratios_scaled_to, scaledBagCount))
                        }
                    }
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Count stepper (48dp touch targets)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { onCountChange(spec.count - 1) },
                        enabled = canDecrementCount,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("tile_ratio_dec_$tileKey")
                    ) {
                        Icon(
                            AppIcons.Remove,
                            contentDescription = tr(R.string.ruleset_tile_ratios_a11y_dec_count, label)
                        )
                    }
                    Text(
                        text = spec.count.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 32.dp)
                    )
                    FilledTonalIconButton(
                        onClick = { onCountChange(spec.count + 1) },
                        enabled = spec.count < TileRatioPresets.MAX_TILE_COUNT,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("tile_ratio_inc_$tileKey")
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = tr(R.string.ruleset_tile_ratios_a11y_inc_count, label)
                        )
                    }
                }
            }

            if (showPointsEditor && !spec.isBlank) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr(R.string.ruleset_tile_ratios_pts_label, spec.points),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedIconButton(
                            onClick = { onPointsChange(spec.points - 1) },
                            enabled = spec.points > 0,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("tile_ratio_pts_dec_$tileKey")
                        ) {
                            Icon(
                                AppIcons.Remove,
                                contentDescription = tr(R.string.ruleset_tile_ratios_a11y_dec_points, label)
                            )
                        }
                        Text(
                            text = "${spec.points}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(min = 28.dp)
                        )
                        OutlinedIconButton(
                            onClick = { onPointsChange(spec.points + 1) },
                            enabled = spec.points < TileRatioPresets.MAX_TILE_POINTS,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("tile_ratio_pts_inc_$tileKey")
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = tr(R.string.ruleset_tile_ratios_a11y_inc_points, label)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun presetLabel(preset: TileRatioPreset): String = when (preset) {
    TileRatioPreset.LANGUAGE_DEFAULT -> tr(R.string.ruleset_tile_ratios_preset_default)
    TileRatioPreset.VOWEL_BOOST -> tr(R.string.ruleset_tile_ratios_preset_vowels)
    TileRatioPreset.HIGH_VALUE_CHAOS -> tr(R.string.ruleset_tile_ratios_preset_high_value)
    TileRatioPreset.EXTRA_BLANKS -> tr(R.string.ruleset_tile_ratios_preset_blanks)
    TileRatioPreset.EQUAL_RATIOS -> tr(R.string.ruleset_tile_ratios_preset_equal)
    TileRatioPreset.NO_RARE_TILES -> tr(R.string.ruleset_tile_ratios_preset_no_rare)
}

@Composable
private fun filterLabel(filter: TileStudioFilter): String = when (filter) {
    TileStudioFilter.ALL -> tr(R.string.ruleset_tile_ratios_filter_all)
    TileStudioFilter.VOWELS -> tr(R.string.ruleset_tile_ratios_filter_vowels)
    TileStudioFilter.CONSONANTS -> tr(R.string.ruleset_tile_ratios_filter_consonants)
    TileStudioFilter.HIGH_VALUE -> tr(R.string.ruleset_tile_ratios_filter_high_value)
    TileStudioFilter.EXCLUDED -> tr(R.string.ruleset_tile_ratios_filter_zero)
}
