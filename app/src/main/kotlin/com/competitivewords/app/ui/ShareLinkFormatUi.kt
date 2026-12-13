package com.competitivewords.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.util.ShareLinkFormat

/** Current user preference for outgoing share links (`false` = `competitivewords://`, `true` = GitHub Pages HTTPS redirect). */
val LocalUseWebRedirectLinks = compositionLocalOf { false }

/** Callback to persist changes to [LocalUseWebRedirectLinks] from any share dialog or screen. */
val LocalOnSetUseWebRedirectLinks = compositionLocalOf<(Boolean) -> Unit> { {} }

/** Callback invoked whenever the user exports or copies a Word Search or Crossword puzzle. */
val LocalOnPuzzleExported = compositionLocalOf<() -> Unit> { {} }

/**
 * Compact two-choice toggle between short `competitivewords://` direct links and clickable
 * `https://senorsunday.github.io/competitive-words/...` GitHub Pages redirect URLs.
 */
@Composable
fun ShareLinkFormatSelector(
    useWebRedirect: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    tagPrefix: String = "share_link_format"
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
    ) {
        Text(
            text = tr(R.string.share_link_format_title),
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = !useWebRedirect,
                onClick = { onToggle(false) },
                label = {
                    Text(
                        tr(R.string.share_link_format_direct),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_direct_chip")
            )
            FilterChip(
                selected = useWebRedirect,
                onClick = { onToggle(true) },
                label = {
                    Text(
                        tr(R.string.share_link_format_web),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_web_chip")
            )
        }
        Text(
            text = if (useWebRedirect) {
                tr(R.string.share_link_format_web_hint)
            } else {
                tr(R.string.share_link_format_direct_hint)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

fun currentShareLinkFormat(useWebRedirect: Boolean): ShareLinkFormat =
    ShareLinkFormat.fromUseWebRedirect(useWebRedirect)
