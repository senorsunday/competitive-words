package com.competitivewords.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import kotlin.math.roundToInt

/**
 * Skippable 3-step first-launch welcome flow (Issue #42):
 * 1) Player Name & UI Language
 * 2) Comfort Text Size & High-Contrast Toggle
 * 3) Controls & Quick Play Tips
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FirstTimeOnboardingDialog(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onDismiss: () -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    var nameInput by remember(uiState.profile.displayName) { mutableStateOf(uiState.profile.displayName) }
    val a11y = uiState.accessibilitySettings
    // The name is a draft until the player leaves the name step, so typing doesn't write the
    // profile and trigger a cloud sync on every keystroke.
    val commitName = {
        val clean = nameInput.trim()
        if (clean.isNotBlank() && clean != uiState.profile.displayName) {
            viewModel.updateProfile(clean, uiState.profile.avatarColorHex)
        }
    }
    val finish = {
        if (step == 0) commitName()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = finish,
        icon = {
            Icon(
                AppIcons.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                tr(R.string.onboarding_welcome_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OnboardingCorporateMemphisHero(
                    step = step,
                    tileTheme = a11y.tileTheme
                )

                Text(
                    tr(R.string.onboarding_welcome_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when (step) {
                    0 -> {
                        Text(
                            tr(R.string.onboarding_step1_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { raw ->
                                nameInput = raw.replace("\r", "").replace("\n", "")
                            },
                            label = { Text(tr(R.string.settings_your_name_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = a11y.appLanguageCode.isEmpty(),
                                onClick = { viewModel.updateAccessibilitySettings(a11y.copy(appLanguageCode = "")) },
                                label = { Text(tr(R.string.settings_language_system)) }
                            )
                            for (code in AppLocalization.SUPPORTED_LANGUAGE_CODES) {
                                FilterChip(
                                    selected = a11y.appLanguageCode.equals(code, ignoreCase = true),
                                    onClick = { viewModel.updateAccessibilitySettings(a11y.copy(appLanguageCode = code)) },
                                    label = { Text(AppLocalization.nativeLanguageName(code)) }
                                )
                            }
                        }
                    }

                    1 -> {
                        Text(
                            tr(R.string.onboarding_step2_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        val pct = (a11y.fontScaleMultiplier * 100f).roundToInt()
                        Text(
                            "${tr(R.string.home_text_size_contrast)}: $pct%",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Slider(
                            value = a11y.fontScaleMultiplier,
                            onValueChange = { viewModel.updateAccessibilitySettings(a11y.copy(fontScaleMultiplier = it)) },
                            valueRange = 1.0f..1.5f
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(tr(R.string.settings_high_contrast_title), style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = a11y.highContrast,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(highContrast = it)) }
                            )
                        }
                    }

                    else -> {
                        Text(
                            tr(R.string.onboarding_step3_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            tr(R.string.onboarding_step3_body),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (step < 2) {
                Button(
                    onClick = {
                        if (step == 0) commitName()
                        step++
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.onboarding_next_btn))
                }
            } else {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.onboarding_start_btn))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = finish,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.onboarding_skip_btn))
            }
        }
    )
}
