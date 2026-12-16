package com.competitivewords.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R

/**
 * Shared Material 3 controls for configuring independent Shifty Board shift types:
 * - Row / Column cyclic shifts (independent toggle)
 * - 90° Square Ring rotations (2×2 up to board borders, independent toggle)
 * - Ring placement sub-option: Center of Board Only vs Fully Random
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShiftyShiftOptionsPanel(
    lineShiftsEnabled: Boolean,
    ringRotationEnabled: Boolean,
    ringCenterOnly: Boolean,
    enabled: Boolean = true,
    tagPrefix: String = "shifty",
    onChange: (lineShiftsEnabled: Boolean, ringRotationEnabled: Boolean, ringCenterOnly: Boolean) -> Unit
) {
    val effectiveLine = lineShiftsEnabled || !ringRotationEnabled
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = tr(R.string.shifty_shift_types_label),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = effectiveLine,
                enabled = enabled,
                onClick = {
                    val nextLine = !effectiveLine
                    // If user turns off line shifts while ring rotations are off, enable ring rotations automatically
                    val nextRing = if (!nextLine && !ringRotationEnabled) true else ringRotationEnabled
                    onChange(nextLine, nextRing, ringCenterOnly)
                },
                label = {
                    Text(
                        text = tr(R.string.shifty_line_shifts_chip),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = AppIcons.SwapHoriz,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_lines_chip")
            )
            FilterChip(
                selected = ringRotationEnabled,
                enabled = enabled,
                onClick = {
                    val nextRing = !ringRotationEnabled
                    // If user turns off ring rotations while line shifts are off, re-enable line shifts automatically
                    val nextLine = if (!nextRing && !effectiveLine) true else effectiveLine
                    onChange(nextLine, nextRing, ringCenterOnly)
                },
                label = {
                    Text(
                        text = tr(R.string.shifty_ring_rotation_chip),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = AppIcons.Replay,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_rings_chip")
            )
        }

        if (ringRotationEnabled) {
            Text(
                text = tr(R.string.shifty_ring_placement_label),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !ringCenterOnly,
                    enabled = enabled,
                    onClick = { onChange(effectiveLine, true, false) },
                    label = {
                        Text(
                            text = tr(R.string.shifty_ring_random_chip),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_ring_random")
                )
                FilterChip(
                    selected = ringCenterOnly,
                    enabled = enabled,
                    onClick = { onChange(effectiveLine, true, true) },
                    label = {
                        Text(
                            text = tr(R.string.shifty_ring_center_chip),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_ring_center")
                )
            }
            Text(
                text = tr(R.string.shifty_ring_placement_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
