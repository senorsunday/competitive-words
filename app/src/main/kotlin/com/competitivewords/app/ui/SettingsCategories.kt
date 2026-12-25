package com.competitivewords.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import com.competitivewords.app.R

/**
 * Settings are grouped into a short list of categories the player taps into, instead of one long
 * page of ~45 controls (choice overload / cognitive load). Accessibility comes first after the
 * account row so its presets stay one tap from the top of Settings.
 */
enum class SettingsCategory(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    val testTagSuffix: String
) {
    ACCOUNT(R.string.settings_cat_account, R.string.settings_cat_account_sub, "account"),
    ACCESSIBILITY(R.string.settings_cat_accessibility, R.string.settings_cat_accessibility_sub, "accessibility"),
    DISPLAY(R.string.settings_cat_display, R.string.settings_cat_display_sub, "display"),
    GAMEPLAY(R.string.settings_cat_gameplay, R.string.settings_cat_gameplay_sub, "gameplay"),
    MULTIPLAYER(R.string.settings_cat_multiplayer, R.string.settings_cat_multiplayer_sub, "multiplayer"),
    SOUND(R.string.settings_cat_sound, R.string.settings_cat_sound_sub, "sound"),
    LANGUAGE(R.string.settings_cat_language, R.string.settings_cat_language_sub, "language"),
    ABOUT(R.string.settings_cat_about, R.string.settings_cat_about_sub, "about");

    val icon: ImageVector
        get() = when (this) {
            ACCOUNT -> Icons.Default.AccountCircle
            ACCESSIBILITY -> AppIcons.TouchApp
            DISPLAY -> AppIcons.Palette
            GAMEPLAY -> AppIcons.SportsEsports
            MULTIPLAYER -> AppIcons.Groups
            SOUND -> Icons.Default.Notifications
            LANGUAGE -> AppIcons.Language
            ABOUT -> Icons.Default.Info
        }
}

/** The categories listed below the account row, in display order. */
internal val SettingsListCategories: List<SettingsCategory> =
    SettingsCategory.entries.filter { it != SettingsCategory.ACCOUNT }

/** Account header row: the player's name with any sign-in status, opening the Account category. */
@Composable
internal fun SettingsAccountHeaderRow(
    displayName: String,
    statusLine: String?,
    onClick: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_category_${SettingsCategory.ACCOUNT.testTagSuffix}")
    ) {
        SettingsCategoryRowContent(
            icon = SettingsCategory.ACCOUNT.icon,
            title = displayName,
            summary = statusLine,
            onClick = onClick
        )
    }
}

/** One card holding every category row (law of common region), each a 64dp tappable row. */
@Composable
internal fun SettingsCategoryList(onOpen: (SettingsCategory) -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            SettingsListCategories.forEachIndexed { index, category ->
                if (index > 0) HorizontalDivider()
                Box(Modifier.testTag("settings_category_${category.testTagSuffix}")) {
                    SettingsCategoryRowContent(
                        icon = category.icon,
                        title = tr(category.titleRes),
                        summary = tr(category.summaryRes),
                        onClick = { onOpen(category) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryRowContent(
    icon: ImageVector,
    title: String,
    summary: String?,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (summary != null) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(AppIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Section heading inside a category page, announced as a heading by screen readers. */
@Composable
internal fun SettingsSectionHeading(@StringRes titleRes: Int) {
    Text(
        tr(titleRes),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .padding(top = 4.dp)
            .semantics { heading() }
    )
}
