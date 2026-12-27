package com.competitivewords.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.firebase.AuthDeleteOutcome
import kotlinx.coroutines.launch

private const val PRIVACY_POLICY_WEB_URL = "https://senorsunday.github.io/competitive-words/privacy-policy.html"
private const val ACCOUNT_DELETION_WEB_URL = "https://senorsunday.github.io/competitive-words/account-deletion.html"

@Composable
internal fun SettingsClearLocalDataDialog(
    onConfirmClear: (includeCustomRulesets: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var includeCustomRulesets by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("clear_local_data_dialog"),
        icon = { Icon(AppIcons.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(tr(R.string.settings_clear_local_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = tr(
                        if (LocalCloudAccountAvailable.current) R.string.settings_clear_local_body
                        else R.string.settings_clear_local_body_no_cloud
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { includeCustomRulesets = !includeCustomRulesets }
                ) {
                    Checkbox(
                        checked = includeCustomRulesets,
                        onCheckedChange = { includeCustomRulesets = it },
                        modifier = Modifier.testTag("clear_local_include_rulesets_checkbox")
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(R.string.settings_clear_local_include_rulesets),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmClear(includeCustomRulesets) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("clear_local_data_confirm_btn")
            ) {
                Text(tr(R.string.settings_clear_local_confirm))
            }
        },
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

@Composable
internal fun SettingsDeleteAccountDialog(
    onDeleteAccount: suspend () -> AuthDeleteOutcome,
    onDismiss: () -> Unit
) {
    var isDeletingAccount by remember { mutableStateOf(false) }
    var deleteAccountError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val partialDeletionMessage = tr(R.string.settings_delete_account_partial)

    AlertDialog(
        onDismissRequest = {
            if (!isDeletingAccount) onDismiss()
        },
        modifier = Modifier.testTag("delete_account_confirm_dialog"),
        title = {
            Text(
                text = tr(R.string.settings_delete_account_dialog_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = tr(R.string.settings_delete_account_dialog_body),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = tr(R.string.settings_delete_account_local_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                deleteAccountError?.let { errMsg ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errMsg,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isDeletingAccount) return@Button
                    deleteAccountError = null
                    isDeletingAccount = true
                    scope.launch {
                        when (val outcome = onDeleteAccount()) {
                            is AuthDeleteOutcome.Success -> {
                                isDeletingAccount = false
                                onDismiss()
                            }
                            is AuthDeleteOutcome.Cancelled -> {
                                isDeletingAccount = false
                            }
                            is AuthDeleteOutcome.Error -> {
                                isDeletingAccount = false
                                deleteAccountError = outcome.message
                            }
                            is AuthDeleteOutcome.CloudDataDeletedAccountRemains -> {
                                isDeletingAccount = false
                                deleteAccountError = partialDeletionMessage
                            }
                        }
                    }
                },
                enabled = !isDeletingAccount,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("delete_account_confirm_btn")
            ) {
                if (isDeletingAccount) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.settings_delete_account_deleting))
                } else {
                    Text(tr(R.string.settings_delete_account_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isDeletingAccount,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun SettingsLicensesDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedLicense by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    val licenseEntries = remember {
        listOf(
            Triple(
                "ENABLE1 English Word List",
                "Public Domain (M. Cooper & A. Beale, 1997) · Tap for full notice",
                "SCOWL-COPYRIGHT.txt"
            ),
            Triple(
                "SCOWL & UKACD Familiarity Ranks",
                "Permissive MIT-like (Kevin Atkinson 2000–2020) & UKACD (J. Ross Beresford 1993–1999) · Tap for full notice",
                "SCOWL-COPYRIGHT.txt"
            ),
            Triple(
                "Word Lists for the Other Languages",
                "Apache 2.0, CC BY, CC0, BSD & MIT (Android Open Source Project, OpenTaal, Morfologik, CanCLID and others) · Tap for full notices",
                "WORD-LISTS.txt"
            ),
            Triple(
                "Built-in Word Glossary",
                "Public Domain Dedication (CC0 1.0) · Tap for full notice",
                "SCOWL-COPYRIGHT.txt"
            ),
            Triple(
                "Wiktionary Online Word Definitions",
                "Creative Commons Attribution-ShareAlike 4.0 (CC BY-SA 4.0) — Wikimedia Contributors · Tap for full notice",
                "SCOWL-COPYRIGHT.txt"
            ),
            Triple(
                "Fraunces & Plus Jakarta Sans Fonts",
                "SIL Open Font License 1.1 (OFL-1.1 · Undercase Type & Tokotype) · Tap for full text",
                "OFL-1.1.txt"
            ),
            Triple(
                "Zstd-JNI & Meta Zstandard Compression",
                "BSD 2-Clause (Luben Karavelov) & BSD 3-Clause (Meta Platforms, Inc.) · Tap for full text",
                "BSD-MIT-MPL-NOTICES.txt"
            ),
            Triple(
                "Protobuf JavaLite, RE2J, CameraX libyuv & Animal Sniffer",
                "BSD 3-Clause (Google Inc., The Go Authors, LibYuv) & MIT License · Tap for full text",
                "BSD-MIT-MPL-NOTICES.txt"
            ),
            Triple(
                "Mozilla Public Suffix List (bundled in OkHttp)",
                "Mozilla Public License 2.0 (MPL-2.0 · publicsuffix.org) · Tap for full notice",
                "BSD-MIT-MPL-NOTICES.txt"
            ),
            Triple(
                "AndroidX, Jetpack Compose, Material Icons, Kotlin, Firebase, OkHttp, ZXing & gRPC",
                "Apache License, Version 2.0 · Tap for full text",
                "APACHE-2.0.txt"
            ),
            Triple(
                "Google Play Services, Play Core & Play Integrity SDKs",
                "Android SDK License & Google Play SDK Terms of Service · Tap for details",
                "BSD-MIT-MPL-NOTICES.txt"
            ),
            Triple(
                "Trademark & Independence Notice",
                "Independent crossword board game; not affiliated with or endorsed by third-party trademark holders · Tap for details",
                "BSD-MIT-MPL-NOTICES.txt"
            )
        )
    }

    AlertDialog(
        onDismissRequest = {
            selectedLicense = null
            onDismiss()
        },
        modifier = Modifier.testTag("settings_licenses_dialog"),
        title = { Text(tr(R.string.settings_licenses_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    tr(R.string.settings_licenses_intro),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                licenseEntries.forEachIndexed { index, item ->
                    val (name, summary, _) = item
                    Surface(
                        onClick = { selectedLicense = item },
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("license_item_$index")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text(
                                    summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    selectedLicense = null
                    onDismiss()
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) { Text(tr(R.string.action_close)) }
        }
    )

    selectedLicense?.let { (title, _, assetName) ->
        val fullText = remember(assetName) {
            runCatching {
                context.assets.open("licenses/$assetName").bufferedReader().use { it.readText() }
            }.getOrElse { "License text file ($assetName) unavailable." }
        }
        AlertDialog(
            onDismissRequest = { selectedLicense = null },
            modifier = Modifier.testTag("settings_license_detail_dialog"),
            title = { Text(title, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = fullText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { selectedLicense = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_close)) }
            }
        )
    }
}

@Composable
fun PrivacyPolicyDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val policyText = remember {
        runCatching {
            context.assets.open("licenses/PRIVACY_POLICY.txt").bufferedReader().use { it.readText() }
        }.getOrElse {
            "Privacy Policy: $PRIVACY_POLICY_WEB_URL\nAccount Deletion: $ACCOUNT_DELETION_WEB_URL"
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("privacy_policy_dialog"),
        title = {
            Text(
                text = tr(R.string.settings_privacy_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = policyText,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_WEB_URL)))
                            } catch (_: Throwable) {}
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("privacy_open_web_btn")
                    ) {
                        Text(tr(R.string.settings_privacy_open_web), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ACCOUNT_DELETION_WEB_URL)))
                            } catch (_: Throwable) {}
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("privacy_open_deletion_web_btn")
                    ) {
                        Text(tr(R.string.settings_privacy_deletion_web), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}
