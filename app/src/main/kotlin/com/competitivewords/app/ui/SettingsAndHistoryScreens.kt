package com.competitivewords.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.competitivewords.app.firebase.AuthDeleteOutcome
import com.competitivewords.app.firebase.CloudTurnNotificationManager
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.CompetitiveWordsApplication
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.AccessibilityPreset
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.ColorVisionPalette
import com.competitivewords.app.ui.theme.ReadingFont
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.BonusLayoutKind
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import kotlin.math.roundToInt


@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileAndSettingsScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onOpenLexicons: () -> Unit,
    onOpenPlayGamesAchievements: () -> Unit = {},
    onOpenPlayGamesLeaderboards: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onDeleteAccount: suspend () -> AuthDeleteOutcome = { AuthDeleteOutcome.Cancelled },
    onRequestSignIn: () -> Unit = {},
    initialCategory: SettingsCategory? = null,
    onBack: () -> Unit
) {
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    BackHandler(enabled = category != null) { category = null }
    var displayName by remember(uiState.profile.displayName) { mutableStateOf(uiState.profile.displayName) }
    // Keyed to the applied URL so a restored backup or other change refreshes the draft.
    var signalingUrl by remember(uiState.networkSettings.signalingServerUrl) { mutableStateOf(uiState.networkSettings.signalingServerUrl) }
    var showAdvancedTechnical by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showMultiplayerGuide by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var showKeyboardShortcutsDialog by remember { mutableStateOf(false) }
    var showClearLocalDataDialog by remember { mutableStateOf(false) }
    var showBackupExportPassphraseDialog by remember { mutableStateOf(false) }
    val backupPassphrasePrompt by viewModel.backupPassphrasePrompt.collectAsState()

    if (showMultiplayerGuide) {
        MultiplayerImplicationsDialog(
            onDismiss = { showMultiplayerGuide = false }
        )
    }

    if (showPrivacyDialog) {
        PrivacyPolicyDialog(
            onDismiss = { showPrivacyDialog = false }
        )
    }

    if (showClearLocalDataDialog) {
        SettingsClearLocalDataDialog(
            onConfirmClear = { includeCustomRulesets ->
                viewModel.clearLocalData(includeCustomRulesets)
                showClearLocalDataDialog = false
            },
            onDismiss = { showClearLocalDataDialog = false }
        )
    }

    if (showDeleteAccountDialog) {
        SettingsDeleteAccountDialog(
            onDeleteAccount = onDeleteAccount,
            onDismiss = { showDeleteAccountDialog = false }
        )
    }
    val a11y: AccessibilitySettings = uiState.accessibilitySettings
    val earnedBadges = remember(uiState.achievements) { uiState.achievements.count { it.isUnlocked } }
    val res = LocalAppResources.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    if (showLicensesDialog) {
        SettingsLicensesDialog(
            onDismiss = { showLicensesDialog = false }
        )
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) viewModel.exportBackupToUri(uri) else viewModel.clearPendingBackupExport()
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }

    if (showBackupExportPassphraseDialog) {
        BackupExportPassphraseDialog(
            onContinue = { passphrase ->
                showBackupExportPassphraseDialog = false
                viewModel.setPendingBackupExportPassphrase(passphrase)
                exportBackupLauncher.launch("competitive-words-backup.json")
            },
            onDismiss = { showBackupExportPassphraseDialog = false }
        )
    }
    backupPassphrasePrompt?.let { prompt ->
        BackupRestorePassphraseDialog(
            wrongPassphrase = prompt.wrongPassphrase,
            onRestore = { passphrase ->
                viewModel.dismissBackupPassphrasePrompt()
                viewModel.importBackupFromUri(prompt.uri, passphrase)
            },
            onDismiss = { viewModel.dismissBackupPassphrasePrompt() }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(category?.let { tr(it.titleRes) } ?: tr(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = { if (category != null) category = null else onBack() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            CenteredReadableColumn {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(remember(category) { ScrollState(0) })
                        .padding(horizontal = metrics.horizontalPadding, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val isSignedIn = uiState.authenticatedUid.isNotBlank()
                    val cloudAccountAvailable = LocalCloudAccountAvailable.current
                    val notifContext = LocalContext.current
                    // The switch shows on only when alerts can appear, so a first tap asks Android for permission.
                    var notificationsAllowed by remember {
                        mutableStateOf(CloudTurnNotificationManager.hasNotificationPermission(notifContext))
                    }
                    val notifPermissionLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission()
                    ) { granted ->
                        notificationsAllowed = granted
                        viewModel.updateAccessibilitySettings(a11y.copy(enableTurnNotifications = granted))
                    }
                    if (showKeyboardShortcutsDialog) {
                        KeyboardShortcutsDialog(onDismiss = { showKeyboardShortcutsDialog = false })
                    }

                    when (category) {
                    null -> {
                        SettingsAccountHeaderRow(
                            displayName = uiState.profile.displayName,
                            statusLine = if (isSignedIn) {
                                uiState.authenticatedEmail ?: tr(R.string.settings_signed_in_as)
                            } else if (cloudAccountAvailable) {
                                tr(R.string.guest_account_status)
                            } else {
                                null
                            },
                            onClick = { category = SettingsCategory.ACCOUNT }
                        )
                        SettingsCategoryList(onOpen = { category = it })
                    }
                    SettingsCategory.ACCOUNT -> {
                        if (cloudAccountAvailable) {
                            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = if (isSignedIn) Icons.Default.AccountCircle else Icons.Default.Lock,
                                                contentDescription = tr(R.string.settings_account_heading),
                                                tint = if (isSignedIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.size(32.dp)
                                            )
                                            Column {
                                                Text(
                                                    text = uiState.profile.displayName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = if (isSignedIn) {
                                                        uiState.authenticatedEmail ?: tr(R.string.settings_signed_in_as)
                                                    } else {
                                                        tr(R.string.guest_account_status)
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (isSignedIn) {
                                            OutlinedButton(
                                                onClick = onSignOut,
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("sign_out_button")
                                            ) {
                                                Text(tr(R.string.settings_sign_out_btn))
                                            }
                                        }
                                    }
                                    if (isSignedIn) {
                                        OutlinedButton(
                                            onClick = { showDeleteAccountDialog = true },
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = MaterialTheme.colorScheme.error
                                            ),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("delete_account_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(tr(R.string.settings_delete_account_btn))
                                        }
                                    }
                                    if (!isSignedIn) {
                                        Text(
                                            text = tr(R.string.guest_disabled_cloud_rooms),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = tr(R.string.guest_disabled_cloud_backup),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Button(
                                            onClick = onRequestSignIn,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_sign_in_button")
                                        ) {
                                            Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(tr(R.string.auth_sign_in_google))
                                        }
                                    }
                                }
                            }
                        }

                        Text(tr(R.string.settings_player_name_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { raw ->
                                val clean = raw.replace("\r", "").replace("\n", "")
                                displayName = clean
                                if (clean.isNotBlank()) {
                                    viewModel.updateProfile(clean, uiState.profile.avatarColorHex)
                                }
                            },
                            label = { Text(tr(R.string.settings_your_name_label)) },
                            supportingText = { Text(tr(R.string.settings_saved_auto)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )


                        Text(
                            tr(R.string.backup_section_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            tr(R.string.backup_section_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (uiState.authenticatedUid.isNotBlank()) {
                            ElevatedCard(
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.CloudUpload,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = uiState.authenticatedEmail?.takeIf { it.isNotBlank() } ?: uiState.profile.displayName,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val syncStatusText = when {
                                                uiState.cloudBackupSyncing -> tr(R.string.fb_room_syncing_badge)
                                                !uiState.cloudBackupError.isNullOrBlank() -> uiState.cloudBackupError
                                                uiState.cloudBackupLastSyncedEpochMs != null -> tr(R.string.fb_room_synced_badge)
                                                else -> tr(R.string.cloud_backup_none_yet)
                                            }
                                            Text(
                                                text = syncStatusText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (!uiState.cloudBackupError.isNullOrBlank()) {
                                                    MaterialTheme.colorScheme.error
                                                } else {
                                                    MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                                },
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (uiState.cloudBackupSyncing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else if (uiState.cloudBackupLastSyncedEpochMs != null && uiState.cloudBackupError.isNullOrBlank()) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { viewModel.syncCloudBackupNow(showStatus = true) },
                                            enabled = !uiState.cloudBackupSyncing,
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 48.dp)
                                        ) {
                                            Icon(AppIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(tr(R.string.pgs_cloud_save_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.restoreCloudBackupNow() },
                                            enabled = !uiState.cloudBackupSyncing,
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 48.dp)
                                        ) {
                                            Icon(AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(tr(R.string.pgs_cloud_restore_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        } else if (cloudAccountAvailable) {
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.tertiary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = tr(R.string.guest_disabled_cloud_backup),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = tr(R.string.guest_backup_disabled_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    OutlinedButton(
                                        onClick = onRequestSignIn,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("backup_sign_in_button")
                                    ) {
                                        Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(tr(R.string.auth_sign_in_google))
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { showBackupExportPassphraseDialog = true },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.backup_export_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.backup_import_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OutlinedButton(
                            onClick = { showClearLocalDataDialog = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("clear_local_data_button")
                        ) {
                            Icon(AppIcons.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(tr(R.string.settings_clear_local_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        val pgs = uiState.playGamesStatus
                        if (pgs.isConfigured) {
                            HorizontalDivider()
                            Text(
                                tr(R.string.pgs_section_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                tr(R.string.pgs_section_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val pgsStatusLabel = when {
                                pgs.isSignedIn && !pgs.playerDisplayName.isNullOrBlank() ->
                                    tr(R.string.pgs_status_signed_in, pgs.playerDisplayName)
                                pgs.isSignedIn -> tr(R.string.pgs_status_signed_in_generic)
                                else -> tr(R.string.pgs_status_signed_out)
                            }
                            Surface(
                                color = if (pgs.isSignedIn) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.SportsEsports,
                                        contentDescription = null,
                                        tint = if (pgs.isSignedIn) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = pgsStatusLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (pgs.isSignedIn) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (pgs.cloudSyncInProgress || uiState.playGamesBackupBusy) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    }
                                }
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!pgs.isSignedIn) {
                                    Button(
                                        onClick = { viewModel.signInToPlayGames() },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(AppIcons.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr(R.string.pgs_sign_in_btn))
                                    }
                                }
                                FilledTonalButton(
                                    onClick = onOpenPlayGamesAchievements,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(AppIcons.EmojiEvents, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.pgs_achievements_btn))
                                }
                                FilledTonalButton(
                                    onClick = onOpenPlayGamesLeaderboards,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(AppIcons.Leaderboard, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.pgs_leaderboards_btn))
                                }
                                OutlinedButton(
                                    onClick = { viewModel.saveBackupToPlayGamesCloud() },
                                    enabled = !pgs.cloudSyncInProgress && !uiState.playGamesBackupBusy,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(AppIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.pgs_cloud_save_btn))
                                }
                                OutlinedButton(
                                    onClick = { viewModel.restoreBackupFromPlayGamesCloud() },
                                    enabled = !pgs.cloudSyncInProgress && !uiState.playGamesBackupBusy,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.pgs_cloud_restore_btn))
                                }
                            }
                        }

                        Text(tr(R.string.settings_stats_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text(tr(R.string.settings_stats_line1, uiState.stats.matchesPlayed, uiState.stats.wins, uiState.stats.losses))
                        Text(tr(R.string.settings_stats_line2, uiState.stats.averageScore, uiState.stats.highestScoringWord, uiState.stats.highestWordScore))
                    }
                    SettingsCategory.ACCESSIBILITY -> {
                        // Prominent One-Tap Easy-Read / Senior Mode Card
                        ElevatedCard(
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(16.dp)
                            ) {
                                Switch(
                                    checked = a11y.isEasyReadActive,
                                    onCheckedChange = { enabled ->
                                        viewModel.updateAccessibilitySettings(a11y.withEasyReadEnabled(enabled))
                                    }
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        tr(R.string.settings_easy_read_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        tr(R.string.settings_easy_read_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }

                        // Goal-Based One-Tap Accessibility Presets
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                tr(R.string.settings_a11y_presets_heading),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                tr(R.string.settings_a11y_presets_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val presetChips = listOf(
                                AccessibilityPreset.LOW_VISION to tr(R.string.settings_preset_low_vision),
                                AccessibilityPreset.SCREEN_READER to tr(R.string.settings_preset_screen_reader),
                                AccessibilityPreset.MOTOR_ONE_HANDED to tr(R.string.settings_preset_motor),
                                AccessibilityPreset.DEAF_HOH to tr(R.string.settings_preset_deaf_hoh),
                                AccessibilityPreset.FOCUS_CALM to tr(R.string.settings_preset_focus_calm)
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((preset, label) in presetChips) {
                                    AssistChip(
                                        onClick = { viewModel.updateAccessibilitySettings(a11y.applyPreset(preset)) },
                                        label = { Text(label) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("settings_preset_${preset.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        SettingsSectionHeading(R.string.settings_group_seeing)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.simplifiedTileFaces,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(simplifiedTileFaces = it)) },
                                modifier = Modifier.testTag("settings_simplified_tiles_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_simplified_tiles_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_simplified_tiles_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.thickBoardGridlines,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(thickBoardGridlines = it)) },
                                modifier = Modifier.testTag("settings_thick_gridlines_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_thick_gridlines_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_thick_gridlines_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.autoZoomToCursor,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(autoZoomToCursor = it)) },
                                modifier = Modifier.testTag("settings_auto_zoom_cursor_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_auto_zoom_cursor_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_auto_zoom_cursor_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.showZoomControls,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showZoomControls = it)) }
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_zoom_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_zoom_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        SettingsSectionHeading(R.string.settings_group_hearing)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.visualAudioCues,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(visualAudioCues = it)) },
                                modifier = Modifier.testTag("settings_visual_audio_cues_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_visual_audio_cues_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_visual_audio_cues_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.announceTurnsAloud,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(announceTurnsAloud = it)) },
                                modifier = Modifier.testTag("settings_announce_turns_aloud_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_announce_turns_aloud_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_announce_turns_aloud_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        if (a11y.announceTurnsAloud || a11y.showAccessibleNavigator) {
                            Column(
                                modifier = Modifier.padding(start = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(tr(R.string.settings_speech_rate_heading), style = MaterialTheme.typography.labelLarge)
                                val speechRates = listOf(
                                    0.75f to tr(R.string.settings_speech_rate_slow),
                                    1.0f to tr(R.string.settings_speech_rate_normal),
                                    1.25f to tr(R.string.settings_speech_rate_fast)
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for ((rate, label) in speechRates) {
                                        FilterChip(
                                            selected = kotlin.math.abs(a11y.speechRate - rate) < 0.08f,
                                            onClick = { viewModel.updateAccessibilitySettings(a11y.copy(speechRate = rate)) },
                                            label = { Text(label) },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_speech_rate_${(rate * 100).roundToInt()}")
                                        )
                                    }
                                }
                            }
                        }

                        SettingsSectionHeading(R.string.settings_group_touch)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.showAccessibleNavigator,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showAccessibleNavigator = it)) },
                                modifier = Modifier.testTag("settings_accessible_navigator_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_accessible_navigator_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_accessible_navigator_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.largeTouchTargets,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(largeTouchTargets = it)) },
                                modifier = Modifier.testTag("settings_large_touch_targets_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_large_touch_targets_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_large_touch_targets_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.tapTileFirstMode,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(tapTileFirstMode = it)) },
                                modifier = Modifier.testTag("settings_tap_tile_first_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_tap_tile_first_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_tap_tile_first_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.leftHandedControls,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(leftHandedControls = it)) },
                                modifier = Modifier.testTag("settings_left_handed_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_left_handed_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_left_handed_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        SettingsSectionHeading(R.string.settings_group_timing)

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr(R.string.settings_solo_timer_heading), style = MaterialTheme.typography.labelLarge)
                            val timerChoices = listOf(
                                Triple(1.0f, tr(R.string.settings_solo_timer_standard), "standard"),
                                Triple(1.5f, tr(R.string.settings_solo_timer_relaxed), "relaxed"),
                                Triple(2.0f, tr(R.string.settings_solo_timer_extended), "extended"),
                                Triple(0.0f, tr(R.string.settings_solo_timer_untimed), "untimed")
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((mult, label, tagSuffix) in timerChoices) {
                                    FilterChip(
                                        selected = kotlin.math.abs(a11y.soloTimerMultiplier - mult) < 0.08f,
                                        onClick = { viewModel.updateAccessibilitySettings(a11y.copy(soloTimerMultiplier = mult)) },
                                        label = { Text(label) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("settings_solo_timer_$tagSuffix")
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.distractionFreeHud,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(distractionFreeHud = it)) },
                                modifier = Modifier.testTag("settings_distraction_free_hud_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_distraction_free_hud_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_distraction_free_hud_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.reduceMotion,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(reduceMotion = it)) },
                                modifier = Modifier.testTag("settings_reduce_motion_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_reduce_motion_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_reduce_motion_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.respectSystemAccessibility,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(respectSystemAccessibility = it)) },
                                modifier = Modifier.testTag("settings_respect_system_a11y_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_respect_system_a11y_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_respect_system_a11y_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        OutlinedButton(
                            onClick = { showKeyboardShortcutsDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_keyboard_shortcuts_btn")
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(tr(R.string.a11y_shortcuts_menu_item))
                        }

                        OutlinedButton(
                            onClick = { viewModel.updateAccessibilitySettings(a11y.withAccessibilityDefaultsReset()) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_reset_a11y_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(tr(R.string.settings_reset_a11y_btn))
                        }
                    }
                    SettingsCategory.DISPLAY -> {
                        Text(tr(R.string.settings_text_tile_size), style = MaterialTheme.typography.labelLarge)
                        val scaleOptions = listOf(
                            1.0f to tr(R.string.settings_size_100),
                            1.25f to tr(R.string.settings_size_125),
                            1.5f to tr(R.string.settings_size_150),
                            1.8f to tr(R.string.settings_size_180)
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((mult, label) in scaleOptions) {
                                FilterChip(
                                    selected = kotlin.math.abs(a11y.fontScaleMultiplier - mult) < 0.05f,
                                    onClick = { viewModel.updateAccessibilitySettings(a11y.copy(fontScaleMultiplier = mult)) },
                                    label = { Text(label) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                )
                            }
                        }

                        Text(tr(R.string.settings_reading_font_heading), style = MaterialTheme.typography.labelLarge)
                        Text(
                            tr(R.string.settings_reading_font_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (font in ReadingFont.entries) {
                                val label = when (font) {
                                    ReadingFont.DEFAULT -> tr(R.string.settings_font_default)
                                    ReadingFont.HYPERLEGIBLE -> tr(R.string.settings_font_hyperlegible)
                                    ReadingFont.DYSLEXIA_FRIENDLY -> tr(R.string.settings_font_dyslexia)
                                }
                                FilterChip(
                                    selected = a11y.readingFont == font,
                                    onClick = { viewModel.updateAccessibilitySettings(a11y.copy(readingFont = font)) },
                                    label = { Text(label) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("settings_reading_font_${font.name.lowercase()}")
                                )
                            }
                        }

                        Text(tr(R.string.settings_theme_heading), style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (pref in ThemePreference.entries) {
                                val label = when (pref) {
                                    ThemePreference.SYSTEM -> tr(R.string.settings_theme_system)
                                    ThemePreference.LIGHT -> tr(R.string.settings_theme_light)
                                    ThemePreference.DARK -> tr(R.string.settings_theme_dark)
                                }
                                FilterChip(
                                    selected = a11y.themePreference == pref,
                                    onClick = { viewModel.updateAccessibilitySettings(a11y.copy(themePreference = pref)) },
                                    label = { Text(label) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.highContrast,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(highContrast = it)) }
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_high_contrast_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_high_contrast_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr(R.string.settings_color_vision_heading), style = MaterialTheme.typography.labelLarge)
                            Text(
                                tr(R.string.settings_color_vision_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (palette in ColorVisionPalette.entries) {
                                    val label = when (palette) {
                                        ColorVisionPalette.STANDARD -> tr(R.string.settings_palette_standard)
                                        ColorVisionPalette.DEUTERANOPIA_PROTANOPIA -> tr(R.string.settings_palette_red_green)
                                        ColorVisionPalette.TRITANOPIA -> tr(R.string.settings_palette_blue_yellow)
                                        ColorVisionPalette.MONOCHROME -> tr(R.string.settings_palette_monochrome)
                                    }
                                    val twSwatch = Color(BoardPalette.bonusHex(com.competitivewords.core.model.BonusSquareType.TRIPLE_WORD, a11y.highContrast, palette))
                                    val tlSwatch = Color(BoardPalette.bonusHex(com.competitivewords.core.model.BonusSquareType.TRIPLE_LETTER, a11y.highContrast, palette))
                                    FilterChip(
                                        selected = a11y.colorVisionPalette == palette,
                                        onClick = { viewModel.updateAccessibilitySettings(a11y.copy(colorVisionPalette = palette)) },
                                        leadingIcon = {
                                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Box(
                                                    Modifier
                                                        .size(10.dp)
                                                        .clip(CircleShape)
                                                        .background(twSwatch)
                                                )
                                                Box(
                                                    Modifier
                                                        .size(10.dp)
                                                        .clip(CircleShape)
                                                        .background(tlSwatch)
                                                )
                                            }
                                        },
                                        label = { Text(label) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("settings_palette_${palette.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.showBonusPatterns,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showBonusPatterns = it)) },
                                modifier = Modifier.testTag("settings_bonus_patterns_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_bonus_patterns_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_bonus_patterns_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.showBoardCoordinates,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showBoardCoordinates = it)) },
                                modifier = Modifier.testTag("settings_board_coords_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_board_coords_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_board_coords_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        // Live Board & Tile Preview (Issue #55)
                        val isDarkPreview = resolveDarkTheme(a11y)
                        val previewBg = BoardPalette.bonusColor(
                            com.competitivewords.core.model.BonusSquareType.NONE,
                            dark = isDarkPreview,
                            highContrast = a11y.highContrast,
                            boardTheme = a11y.boardTheme
                        )
                        val previewGrid = BoardPalette.gridLineColor(isDarkPreview, a11y.highContrast, a11y.boardTheme)
                        val previewTileFace = BoardPalette.tileFaceColor(a11y.tileTheme)
                        val previewTileText = BoardPalette.tileTextColor(a11y.tileTheme)
                        val previewTileBorder = BoardPalette.tileBorderColor(a11y.tileTheme)

                        Text(
                            tr(R.string.theme_preview_heading),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Surface(
                            color = previewBg,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.5.dp, previewGrid),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Sample bonus square (2W)
                                Surface(
                                    color = BoardPalette.bonusColor(
                                        com.competitivewords.core.model.BonusSquareType.DOUBLE_WORD,
                                        dark = isDarkPreview,
                                        highContrast = a11y.highContrast,
                                        boardTheme = a11y.boardTheme
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, previewGrid),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("2W", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                                // Sample letter tiles ("W", "O", "R", "D")
                                val sampleTiles = listOf("W" to 4, "O" to 1, "R" to 1, "D" to 2)
                                sampleTiles.forEach { (sym, pts) ->
                                    Surface(
                                        color = previewTileFace,
                                        shape = RoundedCornerShape(6.dp),
                                        shadowElevation = 2.dp,
                                        border = BorderStroke(1.5.dp, previewTileBorder),
                                        modifier = Modifier.size(42.dp)
                                    ) {
                                        Box(Modifier.fillMaxSize()) {
                                            Text(
                                                sym,
                                                color = previewTileText,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 18.sp,
                                                modifier = Modifier.align(Alignment.Center)
                                            )
                                            Text(
                                                pts.toString(),
                                                color = previewTileText,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 9.sp,
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp)
                                            )
                                        }
                                    }
                                }
                                // Sample bonus square (3L)
                                Surface(
                                    color = BoardPalette.bonusColor(
                                        com.competitivewords.core.model.BonusSquareType.TRIPLE_LETTER,
                                        dark = isDarkPreview,
                                        highContrast = a11y.highContrast,
                                        boardTheme = a11y.boardTheme
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, previewGrid),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("3L", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        Text(
                            tr(R.string.theme_board_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BoardTheme.values().forEach { bTheme ->
                                val unlocked = bTheme.isUnlocked(earnedBadges)
                                val selected = a11y.boardTheme == bTheme
                                val (boardSwatch, gridSwatch) = BoardPalette.boardPreviewSwatch(bTheme)
                                OutlinedCard(
                                    border = BorderStroke(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = unlocked) {
                                            viewModel.updateAccessibilitySettings(a11y.copy(boardTheme = bTheme))
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(boardSwatch)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(gridSwatch)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                AppLocalization.boardThemeLabel(res, bTheme),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                            Text(
                                                if (unlocked) {
                                                    tr(R.string.theme_board_unlocked)
                                                } else {
                                                    tr(R.string.theme_board_unlock_req, bTheme.requiredBadges)
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (unlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (selected) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        } else if (!unlocked) {
                                            Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            tr(R.string.theme_tile_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TileTheme.values().forEach { tTheme ->
                                val selected = a11y.tileTheme == tTheme
                                val (faceSwatch, inkSwatch) = BoardPalette.tilePreviewSwatch(tTheme)
                                OutlinedCard(
                                    border = BorderStroke(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.updateAccessibilitySettings(a11y.copy(tileTheme = tTheme))
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            color = faceSwatch,
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.5.dp, BoardPalette.tileBorderColor(tTheme)),
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Box(Modifier.fillMaxSize()) {
                                                Text(
                                                    "A",
                                                    color = inkSwatch,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 15.sp,
                                                    modifier = Modifier.align(Alignment.Center)
                                                )
                                                Text(
                                                    "1",
                                                    color = inkSwatch,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 8.sp,
                                                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 2.dp)
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                AppLocalization.tileThemeLabel(res, tTheme),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        }
                                        if (selected) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    SettingsCategory.GAMEPLAY -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.enableDragAndDrop,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableDragAndDrop = it)) }
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_dnd_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_dnd_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.confirmBeforePlay,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(confirmBeforePlay = it)) },
                                modifier = Modifier.testTag("settings_confirm_play_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_confirm_play_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_confirm_play_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.confirmPassAndSwap,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(confirmPassAndSwap = it)) },
                                modifier = Modifier.testTag("settings_confirm_pass_swap_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_confirm_pass_swap_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_confirm_pass_swap_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.showStepHints,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showStepHints = it)) }
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_hints_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_hints_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.enableAiMessages,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableAiMessages = it)) }
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_ai_comments_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_ai_comments_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.keepScreenOn,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(keepScreenOn = it)) },
                                modifier = Modifier.testTag("settings_keep_screen_on_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_keep_screen_on_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_keep_screen_on_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    SettingsCategory.MULTIPLAYER -> {
                        Text(
                            tr(R.string.settings_turn_clarity_heading),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.showTurnSummaryBanner,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showTurnSummaryBanner = it)) },
                                modifier = Modifier.testTag("settings_turn_summary_banner_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_turn_summary_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_turn_summary_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.pauseForTurnRecap,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(pauseForTurnRecap = it)) },
                                modifier = Modifier.testTag("settings_pause_turn_recap_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_pause_turn_recap_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_pause_turn_recap_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.emphasizeLastMoveTiles,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(emphasizeLastMoveTiles = it)) },
                                modifier = Modifier.testTag("settings_emphasize_last_move_switch")
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_emphasize_last_move_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_emphasize_last_move_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        if (cloudAccountAvailable) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                            ) {
                                Switch(
                                    checked = a11y.enableTurnNotifications && notificationsAllowed,
                                    onCheckedChange = { enable ->
                                        if (enable &&
                                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            !CloudTurnNotificationManager.hasNotificationPermission(notifContext)
                                        ) {
                                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            viewModel.updateAccessibilitySettings(a11y.copy(enableTurnNotifications = enable))
                                        }
                                    },
                                    modifier = Modifier.testTag("turn_notifications_switch")
                                )
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(tr(R.string.settings_turn_notif_title), fontWeight = FontWeight.SemiBold)
                                    Text(tr(R.string.settings_turn_notif_desc), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }

                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tr(R.string.sms_turn_auto_import_title), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        tr(R.string.sms_turn_auto_import_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = uiState.networkSettings.autoImportMessageTurns,
                                    onCheckedChange = { viewModel.setAutoImportMessageTurns(it) },
                                    modifier = Modifier.testTag("settings_sms_auto_import_switch")
                                )
                            }
                        }

                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            ShareLinkFormatSelector(
                                useWebRedirect = uiState.networkSettings.useWebRedirectLinks,
                                onToggle = { viewModel.setUseWebRedirectLinks(it) },
                                tagPrefix = "settings_share_link_format",
                                modifier = Modifier.padding(14.dp)
                            )
                        }

                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(tr(R.string.wasm_host_title), fontWeight = FontWeight.SemiBold)
                                        Text(
                                            tr(R.string.wasm_host_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = uiState.networkSettings.serveWasmWebApp,
                                        onCheckedChange = { viewModel.setServeWasmWebApp(it) },
                                        modifier = Modifier.testTag("settings_wasm_host_switch")
                                    )
                                }

                                if (uiState.networkSettings.serveWasmWebApp) {
                                    val status = uiState.wasmBundleStatus
                                    val sizeLabel = if (status.totalBytes < 1024L * 1024L) {
                                        String.format(java.util.Locale.US, "%.0f KB", status.totalBytes / 1024.0)
                                    } else {
                                        String.format(java.util.Locale.US, "%.1f MB", status.totalBytes / (1024.0 * 1024.0))
                                    }
                                    Text(
                                        text = if (status.isInstalled) {
                                            tr(R.string.wasm_host_status_installed, status.fileCount, sizeLabel)
                                        } else {
                                            tr(R.string.wasm_host_status_not_installed)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (status.isInstalled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    if (uiState.wasmBundleDownloading) {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        uiState.wasmBundleProgressText?.let { progress ->
                                            Text(
                                                text = progress,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    uiState.wasmBundleError?.let { err ->
                                        Text(
                                            text = err,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { viewModel.downloadOrUpdateWasmBundle() },
                                            enabled = !uiState.wasmBundleDownloading,
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_wasm_download_btn")
                                        ) {
                                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                if (status.isInstalled) tr(R.string.wasm_host_update_btn)
                                                else tr(R.string.wasm_host_download_btn),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (status.isInstalled) {
                                            OutlinedButton(
                                                onClick = { viewModel.deleteWasmBundle() },
                                                enabled = !uiState.wasmBundleDownloading,
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_wasm_delete_btn")
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(tr(R.string.wasm_host_delete_btn))
                                            }
                                        }
                                    }

                                    if (status.isInstalled) {
                                        if (!uiState.wasmStandaloneHostRunning) {
                                            Button(
                                                onClick = { viewModel.startStandaloneWasmServer() },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_wasm_start_server_btn")
                                            ) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(tr(R.string.wasm_host_start_btn))
                                            }
                                        } else {
                                            val primaryWasmUrl = uiState.wasmHostUrls.firstOrNull() ?: "https://127.0.0.1:${com.competitivewords.app.network.LocalWebHostServer.DEFAULT_WASM_APP_PORT}"
                                            Text(
                                                text = tr(R.string.wasm_host_running_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            QrCodeCard(
                                                url = primaryWasmUrl,
                                                caption = tr(R.string.wasm_host_scan_qr),
                                                qrSize = 160.dp
                                            )
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceVariant,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    for (url in uiState.wasmHostUrls) {
                                                        Text(
                                                            text = url,
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                    }
                                                }
                                            }
                                            WebHostCertificateNote(uiState.wasmHostCertFingerprint)
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = { clipboard.setText(AnnotatedString(primaryWasmUrl)) },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_wasm_copy_url_btn")
                                                ) {
                                                    Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(tr(R.string.action_copy_link), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                            type = "text/plain"
                                                            putExtra(Intent.EXTRA_TEXT, res.getString(R.string.wasm_host_share_text, primaryWasmUrl))
                                                        }
                                                        context.startActivity(Intent.createChooser(shareIntent, res.getString(R.string.wasm_host_share_chooser)))
                                                    },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_wasm_share_url_btn")
                                                ) {
                                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(tr(R.string.action_share), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = { viewModel.stopStandaloneWasmServer() },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_wasm_stop_server_btn")
                                            ) {
                                                Icon(AppIcons.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(tr(R.string.wasm_host_stop_btn))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        OutlinedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .clickable { showMultiplayerGuide = true }
                                .testTag("settings_mp_implications_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tr(R.string.mp_guide_title), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        tr(R.string.mp_guide_settings_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(AppIcons.ChevronRight, contentDescription = tr(R.string.mp_guide_title))
                            }
                        }
                    }
                    SettingsCategory.SOUND -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.enableSoundEffects,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableSoundEffects = it)) }
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_sound_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_sound_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                        ) {
                            Switch(
                                checked = a11y.enableHaptics,
                                onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableHaptics = it)) }
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tr(R.string.settings_haptics_title), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.settings_haptics_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    SettingsCategory.LANGUAGE -> {
                        // App Language Selector (defaults to system language; switches UI & AI commentary live)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr(R.string.settings_language_heading), style = MaterialTheme.typography.labelLarge)
                            Text(
                                tr(R.string.settings_language_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = a11y.appLanguageCode.isEmpty(),
                                    onClick = { viewModel.updateAccessibilitySettings(a11y.copy(appLanguageCode = "")) },
                                    label = { Text(tr(R.string.settings_language_system)) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                )
                                for (code in AppLocalization.SUPPORTED_LANGUAGE_CODES) {
                                    FilterChip(
                                        selected = a11y.appLanguageCode.equals(code, ignoreCase = true),
                                        onClick = { viewModel.updateAccessibilitySettings(a11y.copy(appLanguageCode = code)) },
                                        label = { Text(AppLocalization.nativeLanguageName(code)) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = onOpenLexicons,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_open_dictionaries_btn")
                        ) {
                            Icon(AppIcons.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(tr(R.string.home_dictionaries_title))
                        }
                    }
                    SettingsCategory.ABOUT -> {
                        // Progressive disclosure: hide technical public key & WebRTC/TURN server settings by default
                        OutlinedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvancedTechnical = !showAdvancedTechnical }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tr(R.string.settings_advanced_title), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        tr(R.string.settings_advanced_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    if (showAdvancedTechnical) AppIcons.ExpandLess else AppIcons.ExpandMore,
                                    contentDescription = if (showAdvancedTechnical) tr(R.string.settings_a11y_hide_advanced) else tr(R.string.settings_a11y_show_advanced)
                                )
                            }
                        }

                        if (showAdvancedTechnical) {
                            Text(tr(R.string.settings_public_key, uiState.profile.publicKeyHex), style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(
                                value = signalingUrl,
                                onValueChange = { raw ->
                                    val clean = raw.replace("\r", "").replace("\n", "").trim()
                                    val saved = viewModel.updateNetworkSettings(
                                        uiState.networkSettings.copy(signalingServerUrl = clean)
                                    )
                                    // Only show the draft as saved when storage accepted it.
                                    signalingUrl = if (saved) clean else uiState.networkSettings.signalingServerUrl
                                },
                                label = { Text(tr(R.string.settings_signaling_url)) },
                                supportingText = { Text(tr(R.string.settings_saved_auto)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        OutlinedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .clickable { showPrivacyDialog = true }
                                .testTag("settings_privacy_policy_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tr(R.string.settings_privacy_title), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        tr(R.string.settings_privacy_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(AppIcons.ChevronRight, contentDescription = tr(R.string.settings_privacy_title))
                            }
                        }

                        (context.applicationContext as? CompetitiveWordsApplication)?.crashReporter?.let { crashReporter ->
                            val crashReportsOn by crashReporter.enabled.collectAsState()
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(tr(R.string.settings_crash_reports_title), fontWeight = FontWeight.SemiBold)
                                        Text(
                                            tr(R.string.settings_crash_reports_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = crashReportsOn,
                                        onCheckedChange = { crashReporter.setEnabled(it) },
                                        modifier = Modifier.testTag("settings_crash_reports_switch")
                                    )
                                }
                            }
                        }

                        OutlinedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .clickable { showLicensesDialog = true }
                                .testTag("settings_licenses_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tr(R.string.settings_licenses_title), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        tr(R.string.settings_licenses_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(AppIcons.ChevronRight, contentDescription = tr(R.string.settings_licenses_title))
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}
