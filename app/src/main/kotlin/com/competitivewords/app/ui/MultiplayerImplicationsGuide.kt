package com.competitivewords.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings

private enum class ImplicationFilter(@StringRes val labelRes: Int) {
    ALL(R.string.mp_guide_filter_all),
    LOCAL(R.string.mp_guide_filter_local),
    ONLINE(R.string.mp_guide_filter_online),
    TRANSFERS(R.string.mp_guide_filter_transfers)
}

private enum class PowerTier(@StringRes val labelRes: Int) {
    MINIMAL(R.string.mp_guide_power_minimal),
    LOW(R.string.mp_guide_power_low),
    MODERATE(R.string.mp_guide_power_moderate),
    HIGH(R.string.mp_guide_power_high)
}

private enum class AudioSignalTier(@StringRes val labelRes: Int) {
    SILENT(R.string.mp_guide_audio_silent),
    ULTRASONIC_AUDIBLE(R.string.mp_guide_audio_ultrasonic),
    VISUAL(R.string.mp_guide_audio_visual)
}

private data class MultiplayerOptionImplication(
    val id: String,
    val connectionMode: ConnectionMode?,
    val filter: ImplicationFilter,
    val icon: ImageVector,
    @StringRes val titleRes: Int,
    val powerTier: PowerTier,
    val audioTier: AudioSignalTier,
    val eloEligible: Boolean,
    val hasSecurityCaution: Boolean,
    @StringRes val powerBodyRes: Int,
    @StringRes val audioBodyRes: Int,
    @StringRes val securityBodyRes: Int,
    @StringRes val privacyEloBodyRes: Int
)

private val ALL_MULTIPLAYER_IMPLICATIONS: List<MultiplayerOptionImplication> = listOf(
    MultiplayerOptionImplication(
        id = "pass_and_play",
        connectionMode = ConnectionMode.PASS_AND_PLAY,
        filter = ImplicationFilter.LOCAL,
        icon = AppIcons.Groups,
        titleRes = R.string.conn_pass_play,
        powerTier = PowerTier.MINIMAL,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = false,
        hasSecurityCaution = false,
        powerBodyRes = R.string.mp_imp_pass_power,
        audioBodyRes = R.string.mp_imp_pass_audio,
        securityBodyRes = R.string.mp_imp_pass_security,
        privacyEloBodyRes = R.string.mp_imp_pass_privacy
    ),
    MultiplayerOptionImplication(
        id = "usb_direct",
        connectionMode = ConnectionMode.USB_DIRECT,
        filter = ImplicationFilter.LOCAL,
        icon = AppIcons.SwapHoriz,
        titleRes = R.string.usb_direct_label,
        powerTier = PowerTier.LOW,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = true,
        hasSecurityCaution = false,
        powerBodyRes = R.string.mp_imp_usb_power,
        audioBodyRes = R.string.mp_imp_usb_audio,
        securityBodyRes = R.string.mp_imp_usb_security,
        privacyEloBodyRes = R.string.mp_imp_usb_privacy
    ),
    MultiplayerOptionImplication(
        id = "lan_wifi",
        connectionMode = ConnectionMode.LAN_WIFI,
        filter = ImplicationFilter.LOCAL,
        icon = AppIcons.SwapHoriz,
        titleRes = R.string.conn_home_wifi,
        powerTier = PowerTier.MODERATE,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = true,
        hasSecurityCaution = true,
        powerBodyRes = R.string.mp_imp_lan_power,
        audioBodyRes = R.string.mp_imp_lan_audio,
        securityBodyRes = R.string.mp_imp_lan_security,
        privacyEloBodyRes = R.string.mp_imp_lan_privacy
    ),
    MultiplayerOptionImplication(
        id = "local_web_host",
        connectionMode = ConnectionMode.LOCAL_WEB_HOST,
        filter = ImplicationFilter.LOCAL,
        icon = AppIcons.Language,
        titleRes = R.string.conn_web_browser,
        powerTier = PowerTier.HIGH,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = false,
        hasSecurityCaution = true,
        powerBodyRes = R.string.mp_imp_web_power,
        audioBodyRes = R.string.mp_imp_web_audio,
        securityBodyRes = R.string.mp_imp_web_security,
        privacyEloBodyRes = R.string.mp_imp_web_privacy
    ),
    MultiplayerOptionImplication(
        id = "nearby_offline",
        connectionMode = ConnectionMode.NEARBY_OFFLINE,
        filter = ImplicationFilter.LOCAL,
        icon = Icons.Default.Phone,
        titleRes = R.string.conn_same_room,
        powerTier = PowerTier.HIGH,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = true,
        hasSecurityCaution = true,
        powerBodyRes = R.string.mp_imp_nearby_power,
        audioBodyRes = R.string.mp_imp_nearby_audio,
        securityBodyRes = R.string.mp_imp_nearby_security,
        privacyEloBodyRes = R.string.mp_imp_nearby_privacy
    ),
    MultiplayerOptionImplication(
        id = "uhf_audio",
        connectionMode = ConnectionMode.UHF_RADIO,
        filter = ImplicationFilter.TRANSFERS,
        icon = AppIcons.Sensors,
        titleRes = R.string.conn_uhf_radio,
        powerTier = PowerTier.HIGH,
        audioTier = AudioSignalTier.ULTRASONIC_AUDIBLE,
        eloEligible = false,
        hasSecurityCaution = true,
        powerBodyRes = R.string.mp_imp_uhf_power,
        audioBodyRes = R.string.mp_imp_uhf_audio,
        securityBodyRes = R.string.mp_imp_uhf_security,
        privacyEloBodyRes = R.string.mp_imp_uhf_privacy
    ),
    MultiplayerOptionImplication(
        id = "qr_code",
        connectionMode = null,
        filter = ImplicationFilter.TRANSFERS,
        icon = AppIcons.QrCode,
        titleRes = R.string.mp_imp_qr_title,
        powerTier = PowerTier.LOW,
        audioTier = AudioSignalTier.VISUAL,
        eloEligible = false,
        hasSecurityCaution = false,
        powerBodyRes = R.string.mp_imp_qr_power,
        audioBodyRes = R.string.mp_imp_qr_audio,
        securityBodyRes = R.string.mp_imp_qr_security,
        privacyEloBodyRes = R.string.mp_imp_qr_privacy
    ),
    MultiplayerOptionImplication(
        id = "nfc_tap",
        connectionMode = null,
        filter = ImplicationFilter.TRANSFERS,
        icon = AppIcons.Nfc,
        titleRes = R.string.mp_imp_nfc_title,
        powerTier = PowerTier.MINIMAL,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = false,
        hasSecurityCaution = false,
        powerBodyRes = R.string.mp_imp_nfc_power,
        audioBodyRes = R.string.mp_imp_nfc_audio,
        securityBodyRes = R.string.mp_imp_nfc_security,
        privacyEloBodyRes = R.string.mp_imp_nfc_privacy
    ),
    MultiplayerOptionImplication(
        id = "firebase_cloud",
        connectionMode = ConnectionMode.FIREBASE_CLOUD,
        filter = ImplicationFilter.ONLINE,
        icon = AppIcons.CloudUpload,
        titleRes = R.string.conn_firebase_online,
        powerTier = PowerTier.LOW,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = false,
        hasSecurityCaution = false,
        powerBodyRes = R.string.mp_imp_cloud_power,
        audioBodyRes = R.string.mp_imp_cloud_audio,
        securityBodyRes = R.string.mp_imp_cloud_security,
        privacyEloBodyRes = R.string.mp_imp_cloud_privacy
    ),
    MultiplayerOptionImplication(
        id = "internet_relay",
        connectionMode = ConnectionMode.INTERNET_WEBRTC,
        filter = ImplicationFilter.ONLINE,
        icon = Icons.Default.Share,
        titleRes = R.string.conn_online_code,
        powerTier = PowerTier.MODERATE,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = true,
        hasSecurityCaution = false,
        powerBodyRes = R.string.mp_imp_relay_power,
        audioBodyRes = R.string.mp_imp_relay_audio,
        securityBodyRes = R.string.mp_imp_relay_security,
        privacyEloBodyRes = R.string.mp_imp_relay_privacy
    ),
    MultiplayerOptionImplication(
        id = "sms_mms_rcs",
        connectionMode = ConnectionMode.SMS_MMS_RCS,
        filter = ImplicationFilter.TRANSFERS,
        icon = Icons.Default.Email,
        titleRes = R.string.conn_sms_mms_rcs,
        powerTier = PowerTier.MINIMAL,
        audioTier = AudioSignalTier.SILENT,
        eloEligible = false,
        hasSecurityCaution = true,
        powerBodyRes = R.string.mp_imp_sms_power,
        audioBodyRes = R.string.mp_imp_sms_audio,
        securityBodyRes = R.string.mp_imp_sms_security,
        privacyEloBodyRes = R.string.mp_imp_sms_privacy
    )
)

/**
 * Full-screen interactive reference dialog comparing power/battery, audio/human & pet audibility,
 * security & historical wireless/protocol vulnerabilities, privacy/permissions, and Elo impact
 * for all 11 multiplayer and turn-transfer options (without Cloud Games when this build can't sign in).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MultiplayerImplicationsDialog(
    highlightMode: ConnectionMode? = null,
    onDismiss: () -> Unit
) {
    val cloudAccountAvailable = LocalCloudAccountAvailable.current
    val options = remember(cloudAccountAvailable) {
        ALL_MULTIPLAYER_IMPLICATIONS.filter {
            cloudAccountAvailable || it.connectionMode != ConnectionMode.FIREBASE_CLOUD
        }
    }
    var selectedFilter by remember { mutableStateOf(ImplicationFilter.ALL) }
    val initialExpanded = remember(highlightMode) {
        val highlighted = options.firstOrNull { it.connectionMode == highlightMode }?.id
        if (highlighted != null) setOf(highlighted) else setOf(options.first().id)
    }
    var expandedIds by remember(highlightMode) { mutableStateOf(initialExpanded) }

    val filteredItems = remember(options, selectedFilter, highlightMode) {
        val base = if (selectedFilter == ImplicationFilter.ALL) {
            options
        } else {
            options.filter { it.filter == selectedFilter }
        }
        // Keep highlighted mode at top when viewing All so users immediately see their selected option
        if (selectedFilter == ImplicationFilter.ALL && highlightMode != null) {
            base.sortedByDescending { it.connectionMode == highlightMode }
        } else {
            base
        }
    }

    val allExpanded = remember(filteredItems, expandedIds) {
        filteredItems.isNotEmpty() && filteredItems.all { it.id in expandedIds }
    }

    Dialog(
        onDismissRequest = onDismiss,
        // decorFitsSystemWindows = false hands the system bar insets to the Scaffold, so the
        // last card scrolls clear of the navigation bar instead of ending behind it.
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("mp_implications_dialog"),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = tr(R.string.mp_guide_title),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("mp_implications_close_btn")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = tr(R.string.action_close))
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                // Only the cards in the current filter change; hidden cards keep their state.
                                val visibleIds = filteredItems.map { it.id }.toSet()
                                expandedIds = if (allExpanded) expandedIds - visibleIds else expandedIds + visibleIds
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mp_implications_toggle_all_btn")
                        ) {
                            Text(
                                text = if (allExpanded) {
                                    tr(R.string.mp_guide_collapse_all)
                                } else {
                                    tr(R.string.mp_guide_expand_all)
                                }
                            )
                        }
                    }
                )
            }
        ) { padding ->
            AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
                CenteredReadableColumn {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = metrics.horizontalPadding),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Text(
                                text = tr(R.string.mp_guide_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("mp_implications_filters")
                            ) {
                                ImplicationFilter.entries.forEach { filter ->
                                    FilterChip(
                                        selected = selectedFilter == filter,
                                        onClick = { selectedFilter = filter },
                                        label = { Text(tr(filter.labelRes)) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("mp_guide_filter_${filter.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        items(filteredItems, key = { it.id }) { item ->
                            val isHighlighted = highlightMode != null && item.connectionMode == highlightMode
                            val isExpanded = item.id in expandedIds
                            MultiplayerImplicationCard(
                                item = item,
                                isHighlighted = isHighlighted,
                                isExpanded = isExpanded,
                                onToggleExpand = {
                                    expandedIds = if (isExpanded) {
                                        expandedIds - item.id
                                    } else {
                                        expandedIds + item.id
                                    }
                                }
                            )
                        }

                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp)
                                    .testTag("mp_guide_general_tips_card")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = tr(R.string.mp_guide_general_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.semantics { heading() }
                                        )
                                    }
                                    Text(
                                        text = tr(R.string.mp_guide_general_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiplayerImplicationCard(
    item: MultiplayerOptionImplication,
    isHighlighted: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val powerBg = when (item.powerTier) {
        PowerTier.MINIMAL, PowerTier.LOW -> MaterialTheme.colorScheme.secondaryContainer
        PowerTier.MODERATE -> MaterialTheme.colorScheme.tertiaryContainer
        PowerTier.HIGH -> MaterialTheme.colorScheme.errorContainer
    }
    val powerFg = when (item.powerTier) {
        PowerTier.MINIMAL, PowerTier.LOW -> MaterialTheme.colorScheme.onSecondaryContainer
        PowerTier.MODERATE -> MaterialTheme.colorScheme.onTertiaryContainer
        PowerTier.HIGH -> MaterialTheme.colorScheme.onErrorContainer
    }
    val audioBg = when (item.audioTier) {
        AudioSignalTier.SILENT -> MaterialTheme.colorScheme.surfaceVariant
        AudioSignalTier.VISUAL -> MaterialTheme.colorScheme.secondaryContainer
        AudioSignalTier.ULTRASONIC_AUDIBLE -> MaterialTheme.colorScheme.errorContainer
    }
    val audioFg = when (item.audioTier) {
        AudioSignalTier.SILENT -> MaterialTheme.colorScheme.onSurfaceVariant
        AudioSignalTier.VISUAL -> MaterialTheme.colorScheme.onSecondaryContainer
        AudioSignalTier.ULTRASONIC_AUDIBLE -> MaterialTheme.colorScheme.onErrorContainer
    }

    val expandedState = tr(R.string.a11y_state_expanded)
    val collapsedState = tr(R.string.a11y_state_collapsed)
    OutlinedCard(
        onClick = onToggleExpand,
        border = BorderStroke(
            width = if (isHighlighted) 2.dp else 1.dp,
            color = if (isHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isHighlighted) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = if (isExpanded) expandedState else collapsedState
            }
            .testTag("mp_guide_card_${item.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = if (isHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = tr(item.titleRes),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (isHighlighted) {
                        Text(
                            text = tr(R.string.mp_guide_current_badge),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Icon(
                    imageVector = if (isExpanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                    // Decorative: the card itself announces its expanded state below.
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // At-a-glance tradeoff badges
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ImplicationBadge(
                    text = tr(item.powerTier.labelRes),
                    containerColor = powerBg,
                    contentColor = powerFg
                )
                ImplicationBadge(
                    text = tr(item.audioTier.labelRes),
                    containerColor = audioBg,
                    contentColor = audioFg
                )
                ImplicationBadge(
                    text = if (item.eloEligible) tr(R.string.mp_guide_elo_eligible) else tr(R.string.mp_guide_elo_frozen),
                    containerColor = if (item.eloEligible) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = if (item.eloEligible) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            val reduceMotion = LocalAccessibilitySettings.current.reduceMotion
            AnimatedVisibility(
                visible = isExpanded,
                enter = if (reduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
                exit = if (reduceMotion) ExitTransition.None else fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider()
                    ImplicationDetailRow(
                        icon = AppIcons.Bolt,
                        tint = powerFg,
                        heading = tr(R.string.mp_guide_label_power),
                        body = tr(item.powerBodyRes)
                    )
                    ImplicationDetailRow(
                        icon = AppIcons.Sensors,
                        tint = if (item.audioTier == AudioSignalTier.ULTRASONIC_AUDIBLE) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        heading = tr(R.string.mp_guide_label_audio),
                        body = tr(item.audioBodyRes)
                    )
                    ImplicationDetailRow(
                        icon = if (item.hasSecurityCaution) Icons.Default.Warning else Icons.Default.Lock,
                        tint = if (item.hasSecurityCaution) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        heading = tr(R.string.mp_guide_label_security),
                        body = tr(item.securityBodyRes)
                    )
                    ImplicationDetailRow(
                        icon = Icons.Default.Info,
                        tint = MaterialTheme.colorScheme.secondary,
                        heading = tr(R.string.mp_guide_label_privacy),
                        body = tr(item.privacyEloBodyRes)
                    )
                }
            }
        }
    }
}

@Composable
private fun ImplicationBadge(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ImplicationDetailRow(
    icon: ImageVector,
    tint: Color,
    heading: String,
    body: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
