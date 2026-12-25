package com.competitivewords.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.util.JoinInviteCodec

/**
 * Mid-match dialog allowing non-same-device multiplayer players to switch turn sync mechanisms
 * live without losing the board, scores, racks, or Mental Poker session keys:
 * - Live transports: Direct USB Cable, Home Wi-Fi (LAN), Nearby Offline, Local Web Browser,
 *   Relay Room Code (WebRTC), and Firebase Cloud (two-way migration).
 * - Turn-by-turn transfers (freezes Elo): SMS/MMS/RCS, UHF/Audible/Phone Call Audio, QR Code, NFC.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MatchSyncMethodDialog(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onOpenWebHostDialog: () -> Unit,
    onOpenSmsSend: () -> Unit,
    onOpenSmsImport: () -> Unit,
    onOpenNfc: () -> Unit,
    onOpenQrTurnSend: () -> Unit,
    onOpenQrTurnScan: () -> Unit,
    onDismiss: () -> Unit
) {
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current
    var usbHostIp by remember { mutableStateOf(uiState.usbDirectIp) }
    var lanHostInput by remember { mutableStateOf("") }
    var handoffScanError by remember { mutableStateOf<String?>(null) }
    var webrtcCodeInput by remember { mutableStateOf("") }
    var cloudCodeInput by remember { mutableStateOf("") }
    var showHandoffQr by remember { mutableStateOf(false) }
    var showScanHandoffQr by remember { mutableStateOf(false) }
    var showMultiplayerGuide by remember { mutableStateOf(false) }
    // Nearby host/discovery need runtime Bluetooth/Nearby grants; ask before switching transports.
    val runWithNearbyPermissions = rememberNearbyPermissionRunner(
        onDenied = { viewModel.postStatus(res.getString(R.string.ffa_sameroom_nearby_perm_denied)) }
    )

    val currentModeLabel = AppLocalization.connectionModeLabel(res, uiState.connectionMode)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(AppIcons.SwapHoriz, contentDescription = null)
                Text(
                    text = tr(R.string.sync_method_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sync_method_current_banner")
                ) {
                    Text(
                        text = tr(R.string.sync_method_current_label, currentModeLabel),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                OutlinedButton(
                    onClick = { showMultiplayerGuide = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sync_mp_implications_btn")
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.mp_guide_open_btn))
                }

                // --- Section 1: Live Connections ---
                Text(
                    text = tr(R.string.sync_method_live_section),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = tr(R.string.sync_method_live_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Quick Handoff QR row for instant transport jump
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { showHandoffQr = true },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_show_handoff_qr_btn")
                    ) {
                        Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.sync_show_handoff_qr_btn))
                    }
                    OutlinedButton(
                        onClick = {
                            handoffScanError = null
                            showScanHandoffQr = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_scan_handoff_qr_btn")
                    ) {
                        Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.qr_join_scan_btn))
                    }
                }
                handoffScanError?.let { err ->
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }

                // 1A. Direct USB Cable
                SyncOptionCard(title = tr(R.string.usb_direct_label)) {
                    FilledTonalButton(
                        onClick = {
                            viewModel.switchActiveMatchSyncMode(ConnectionMode.USB_DIRECT)
                            viewModel.startUsbDirectHost(forActiveMatch = true)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_usb_host_btn")
                    ) {
                        Text(tr(R.string.usb_direct_host_btn))
                    }
                    if (uiState.usbDirectStatus.isNotBlank()) {
                        Text(
                            text = uiState.usbDirectStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = usbHostIp,
                            onValueChange = { usbHostIp = it.trim() },
                            label = { Text(tr(R.string.usb_direct_ip_hint)) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sync_usb_ip_input")
                        )
                        Button(
                            onClick = {
                                if (usbHostIp.isNotBlank()) {
                                    viewModel.switchActiveMatchSyncMode(ConnectionMode.USB_DIRECT)
                                    viewModel.joinUsbDirectHost(usbHostIp, forActiveMatch = true)
                                }
                            },
                            enabled = usbHostIp.isNotBlank(),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_usb_connect_btn")
                        ) {
                            Text(tr(R.string.usb_direct_connect_btn))
                        }
                    }
                }

                // 1B. Home Wi-Fi (LAN)
                SyncOptionCard(title = tr(R.string.conn_home_wifi)) {
                    FilledTonalButton(
                        onClick = {
                            viewModel.switchActiveMatchSyncMode(ConnectionMode.LAN_WIFI)
                            viewModel.startLanHost(forActiveMatch = true)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_lan_host_btn")
                    ) {
                        Text(tr(R.string.lan_host_game))
                    }
                    if (uiState.activeLanHostDisplay.isNotBlank()) {
                        Text(
                            text = uiState.activeLanHostDisplay,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // The host listens on a port chosen at startup and shows it, so the port is required.
                        val lanParsed = com.competitivewords.app.network.UsbDirectTransport.parseHostAndPort(lanHostInput, NO_PORT)
                            ?.takeIf { it.first.isNotBlank() && it.second != NO_PORT }
                        val lanInputInvalid = lanHostInput.isNotBlank() && lanParsed == null
                        OutlinedTextField(
                            value = lanHostInput,
                            onValueChange = { lanHostInput = it.trim() },
                            label = { Text(tr(R.string.sync_lan_connect_hint)) },
                            isError = lanInputInvalid,
                            supportingText = if (lanInputInvalid) {
                                { Text(tr(R.string.sync_lan_address_invalid)) }
                            } else null,
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sync_lan_input")
                        )
                        Button(
                            onClick = {
                                // "[::1]:41927" or "192.168.1.5:41927": the port the host shows.
                                val parsed = lanParsed ?: return@Button
                                viewModel.switchActiveMatchSyncMode(ConnectionMode.LAN_WIFI)
                                viewModel.connectToLanHost(parsed.first, parsed.second, forActiveMatch = true)
                            },
                            enabled = lanParsed != null,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_lan_connect_btn")
                        ) {
                            Text(tr(R.string.action_join))
                        }
                    }
                }

                // 1C. Nearby (Offline)
                SyncOptionCard(title = tr(R.string.conn_same_room)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                runWithNearbyPermissions {
                                    viewModel.switchActiveMatchSyncMode(ConnectionMode.NEARBY_OFFLINE)
                                    viewModel.startNearbyHost(forActiveMatch = true)
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_nearby_host_btn")
                        ) {
                            Text(tr(R.string.nearby_host_room))
                        }
                        OutlinedButton(
                            onClick = {
                                runWithNearbyPermissions {
                                    viewModel.switchActiveMatchSyncMode(ConnectionMode.NEARBY_OFFLINE)
                                    viewModel.startNearbyDiscover(forActiveMatch = true)
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_nearby_find_btn")
                        ) {
                            Text(tr(R.string.nearby_find_game))
                        }
                    }
                    if (uiState.discoveredLocalLobbies.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((endpointId, endpointName) in uiState.discoveredLocalLobbies) {
                                Button(
                                    onClick = {
                                        viewModel.switchActiveMatchSyncMode(ConnectionMode.NEARBY_OFFLINE)
                                        viewModel.joinNearbyEndpoint(endpointId)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sync_nearby_join_$endpointId")
                                ) {
                                    Text(tr(R.string.nearby_join_room, endpointName))
                                }
                            }
                        }
                    }
                }

                // 1D. Local Web Browser
                SyncOptionCard(title = tr(R.string.conn_web_browser)) {
                    FilledTonalButton(
                        onClick = {
                            viewModel.switchActiveMatchSyncMode(ConnectionMode.LOCAL_WEB_HOST)
                            onDismiss()
                            onOpenWebHostDialog()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_web_host_btn")
                    ) {
                        Icon(AppIcons.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.match_a11y_web_address))
                    }
                }

                // 1E. Online Relay Room Code (WebRTC)
                SyncOptionCard(title = tr(R.string.conn_online_code)) {
                    FilledTonalButton(
                        onClick = {
                            viewModel.switchActiveMatchSyncMode(ConnectionMode.INTERNET_WEBRTC)
                            viewModel.startInternetRoomCodeHost(forActiveMatch = true)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_webrtc_host_btn")
                    ) {
                        Text(tr(R.string.conn_online_code))
                    }
                    val activeWebRtcCode = uiState.roomCode.orEmpty()
                    if (uiState.connectionMode == ConnectionMode.INTERNET_WEBRTC && activeWebRtcCode.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = tr(R.string.status_room_code, activeWebRtcCode),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(activeWebRtcCode)) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("sync_webrtc_copy_btn")
                            ) {
                                Icon(AppIcons.ContentCopy, contentDescription = tr(R.string.action_copy_link))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = webrtcCodeInput,
                            onValueChange = { webrtcCodeInput = it.trim().uppercase() },
                            label = { Text(tr(R.string.conn_online_code)) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sync_webrtc_code_input")
                        )
                        Button(
                            onClick = {
                                if (webrtcCodeInput.length >= 4) {
                                    viewModel.switchActiveMatchSyncMode(ConnectionMode.INTERNET_WEBRTC)
                                    viewModel.joinInternetRoomCode(webrtcCodeInput, forActiveMatch = true)
                                }
                            },
                            enabled = webrtcCodeInput.length >= 4,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_webrtc_join_btn")
                        ) {
                            Text(tr(R.string.action_join))
                        }
                    }
                }

                // 1F. Firebase Cloud (Online)
                if (LocalCloudAccountAvailable.current) {
                    SyncOptionCard(title = tr(R.string.conn_firebase_online)) {
                        if (uiState.authenticatedUid.isNotBlank()) {
                            if (uiState.firebaseBusy) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            uiState.firebaseError?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Button(
                                onClick = { viewModel.promoteActiveMatchToFirebaseCloud() },
                                enabled = !uiState.firebaseBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("sync_cloud_move_btn")
                            ) {
                                Icon(AppIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.sync_cloud_move_btn))
                            }
                            val activeCloudCode = uiState.activeFirebaseRoom?.roomCode.orEmpty()
                            if (activeCloudCode.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${tr(R.string.fb_room_code_label)}: $activeCloudCode",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { clipboard.setText(AnnotatedString(activeCloudCode)) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("sync_cloud_copy_code_btn")
                                    ) {
                                        Icon(AppIcons.ContentCopy, contentDescription = tr(R.string.action_copy_link))
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = cloudCodeInput,
                                    onValueChange = { cloudCodeInput = it.trim().uppercase() },
                                    label = { Text(tr(R.string.fb_room_code_label)) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("sync_cloud_code_input")
                                )
                                FilledTonalButton(
                                    onClick = {
                                        if (cloudCodeInput.length >= 4) {
                                            viewModel.joinFirebaseCloudRoomMidMatch(cloudCodeInput)
                                        }
                                    },
                                    enabled = !uiState.firebaseBusy && cloudCodeInput.length >= 4,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sync_cloud_join_btn")
                                ) {
                                    Text(tr(R.string.sync_cloud_join_btn))
                                }
                            }
                        } else {
                            Text(
                                text = tr(R.string.sync_cloud_signin_required),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                HorizontalDivider()

                // --- Section 2: Turn-by-Turn Transfers (No Elo) ---
                Text(
                    text = tr(R.string.sync_method_transfer_section),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = tr(R.string.sync_method_transfer_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            // The sync mode changes only once a turn is actually sent (see onSent).
                            onDismiss()
                            onOpenSmsSend()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_transfer_sms_send_btn")
                    ) {
                        Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.sms_turn_send_short_btn))
                    }
                    OutlinedButton(
                        onClick = {
                            // A successful import switches the match to message sync; Cancel leaves it unchanged.
                            onDismiss()
                            onOpenSmsImport()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_transfer_sms_import_btn")
                    ) {
                        Text(tr(R.string.sms_turn_import_short_btn))
                    }
                    FilledTonalButton(
                        onClick = {
                            viewModel.switchActiveMatchSyncMode(ConnectionMode.UHF_RADIO)
                            onDismiss()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_transfer_uhf_btn")
                    ) {
                        Icon(AppIcons.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.conn_uhf_radio))
                    }
                    FilledTonalButton(
                        onClick = {
                            onDismiss()
                            onOpenQrTurnSend()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_transfer_qr_send_btn")
                    ) {
                        Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.qr_turn_show_btn))
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenQrTurnScan()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_transfer_qr_scan_btn")
                    ) {
                        Text(tr(R.string.qr_turn_scan_btn))
                    }
                    FilledTonalButton(
                        onClick = {
                            onDismiss()
                            onOpenNfc()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sync_transfer_nfc_btn")
                    ) {
                        Icon(AppIcons.Nfc, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.nfc_turn_handoff_title))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sync_method_close_btn")
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )

    if (showHandoffQr) {
        val invitePayload = remember(
            uiState.connectionMode,
            uiState.activeFirebaseRoom?.roomCode,
            uiState.roomCode,
            uiState.activeLanHostDisplay,
            uiState.usbDirectIp,
            uiState.webHostUrls
        ) {
            JoinInviteCodec.encode(viewModel.buildJoinInviteForCurrentLobby())
        }
        QrCodeDisplayDialog(
            title = tr(R.string.sync_show_handoff_qr_btn),
            subtitle = tr(R.string.qr_join_dialog_subtitle),
            payload = invitePayload,
            onScanAnother = {
                showHandoffQr = false
                showScanHandoffQr = true
            },
            onDismiss = { showHandoffQr = false }
        )
    }

    if (showScanHandoffQr) {
        QrScannerDialog(
            title = tr(R.string.qr_scan_dialog_title),
            subtitle = tr(R.string.qr_scan_dialog_subtitle),
            onScanned = { scanned ->
                showScanHandoffQr = false
                if (viewModel.applyJoinInvitePayload(scanned) != null) {
                    onDismiss()
                } else {
                    // Rejected code: stay in the switch dialog so the player can scan again.
                    handoffScanError = res.getString(R.string.sync_handoff_scan_rejected)
                }
            },
            onDismiss = { showScanHandoffQr = false }
        )
    }

    if (showMultiplayerGuide) {
        MultiplayerImplicationsDialog(
            highlightMode = uiState.connectionMode,
            onDismiss = { showMultiplayerGuide = false }
        )
    }
}

@Composable
private fun SyncOptionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            content()
        }
    }
}

/**
 * Compact, high-visibility sync status strip displayed at the top of non-same-device multiplayer
 * matches so players can see connection health and jump straight into Change Sync Method in 1 tap.
 */
@Composable
fun MatchSyncStatusPill(
    uiState: AppUiState,
    isDisconnected: Boolean,
    onChangeSyncClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val res = LocalAppResources.current
    val modeLabel = AppLocalization.connectionModeLabel(res, uiState.connectionMode)
    val detailSuffix = when (uiState.connectionMode) {
        ConnectionMode.FIREBASE_CLOUD -> uiState.activeFirebaseRoom?.roomCode?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        ConnectionMode.INTERNET_WEBRTC -> uiState.roomCode?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        ConnectionMode.LAN_WIFI -> uiState.activeLanHostDisplay.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        ConnectionMode.USB_DIRECT -> uiState.usbDirectIp.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        else -> ""
    }
    val containerColor = when {
        isDisconnected -> MaterialTheme.colorScheme.errorContainer
        uiState.connectionMode == ConnectionMode.SMS_MMS_RCS || uiState.connectionMode == ConnectionMode.UHF_RADIO ->
            MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = when {
        isDisconnected -> MaterialTheme.colorScheme.onErrorContainer
        uiState.connectionMode == ConnectionMode.SMS_MMS_RCS || uiState.connectionMode == ConnectionMode.UHF_RADIO ->
            MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    val statusDotColor = when {
        isDisconnected -> MaterialTheme.colorScheme.error
        uiState.connectionMode == ConnectionMode.SMS_MMS_RCS || uiState.connectionMode == ConnectionMode.UHF_RADIO ->
            MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }

    // The status dot is color only, so state it for accessibility services (and tests) too.
    val connectionState = tr(if (isDisconnected) R.string.sync_status_disconnected else R.string.sync_status_connected)
    Surface(
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = false) { stateDescription = connectionState }
            .testTag("match_sync_status_pill")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = statusDotColor,
                shape = RoundedCornerShape(50),
                modifier = Modifier.size(10.dp)
            ) {}
            Text(
                text = "$modeLabel$detailSuffix",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                modifier = Modifier.weight(1f).testTag("match_sync_status_text")
            )
            TextButton(
                onClick = onChangeSyncClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .testTag("match_sync_status_switch_btn")
            ) {
                Icon(
                    AppIcons.SwapHoriz,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = tr(R.string.sync_method_menu_item),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor
                )
            }
        }
    }
}

private const val NO_PORT = -1
