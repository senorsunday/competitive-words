package com.competitivewords.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.competitivewords.app.R
import com.competitivewords.app.network.UsbDirectTransport

/**
 * Real-time **Same-Room Multiplayer** setup and waiting room panel for Free-for-All.
 *
 * Exposes all four same-room transports capable of simultaneous low-latency turnless play:
 * 1. **Same Wi-Fi (LAN)** — NSD auto-discovery + direct `IP:Port` encrypted TCP sockets
 * 2. **Browser Join (Web Host)** — embedded local Wi-Fi HTTP server with QR code & optional Join PIN
 * 3. **Nearby Offline (BT / Wi-Fi Direct)** — Google Nearby Connections with zero router/internet
 * 4. **USB Direct (Cable)** — USB-C tethered TCP / USB Accessory link with zero Wi-Fi/internet
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FreeForAllSameRoomPanel(
    sameRoom: FfaSameRoomState,
    maxPlayers: Int,
    onSelectMaxPlayers: (Int) -> Unit,
    boardFormatSelector: @Composable () -> Unit,
    onSelectTransport: (FfaSameRoomTransport) -> Unit,
    onToggleWebPin: (Boolean) -> Unit,
    onRegenerateWebPin: () -> Unit,
    onStartLanHost: () -> Unit,
    onStartLanDiscover: () -> Unit,
    onConnectLanHost: (String, Int) -> Unit,
    onStartLocalWebHost: () -> Unit,
    onStartNearbyHost: () -> Unit,
    onStartNearbyDiscover: () -> Unit,
    onJoinNearbyEndpoint: (String) -> Unit,
    onStartUsbHost: () -> Unit,
    onConnectUsbHost: (String) -> Unit,
    onStartMatch: () -> Unit,
    onLeaveRoom: () -> Unit,
    modeLabelOverride: String? = null,
    showBoardFormatHeading: Boolean = true
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current

    var lanAddressInput by remember { mutableStateOf("") }
    var usbIpInput by remember { mutableStateOf("") }
    var copiedAddress by remember(sameRoom.hostAddressDisplay) { mutableStateOf(false) }
    var pendingNearbyAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var nearbyPermissionDenied by remember { mutableStateOf(false) }

    val nearbyPermissions = remember {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.NEARBY_WIFI_DEVICES
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> arrayOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
            else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    val nearbyPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            nearbyPermissionDenied = false
            pendingNearbyAction?.invoke()
        } else {
            nearbyPermissionDenied = true
        }
        pendingNearbyAction = null
    }

    fun runWithNearbyPermissions(action: () -> Unit) {
        val allGranted = nearbyPermissions.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            nearbyPermissionDenied = false
            action()
        } else {
            pendingNearbyAction = action
            nearbyPermLauncher.launch(nearbyPermissions)
        }
    }

    sameRoom.errorMessage?.let { err ->
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(12.dp)
            )
        }
    }

    if (nearbyPermissionDenied) {
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = tr(R.string.ffa_sameroom_nearby_perm_denied),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(12.dp)
            )
        }
    }

    if (sameRoom.isActive) {
        val transportBadge = ffaSameRoomTransportShortLabel(sameRoom.transport)
        ElevatedCard(
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
            ),
            modifier = Modifier.fillMaxWidth().testTag("ffa_sameroom_waiting_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr(R.string.ffa_sameroom_waiting_title, transportBadge),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        val modeTag = modeLabelOverride ?: if (sameRoom.growingBoard) {
                            tr(R.string.ffa_board_growing_title)
                        } else {
                            val sz = sameRoom.boardSizeOverride ?: 11
                            "${sz}×${sz}"
                        }
                        Text(
                            text = "$modeTag · ${tr(R.string.ffa_online_players_joined, sameRoom.players.size, sameRoom.maxPlayers)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = transportBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Transport-specific connection info (QR / URL / IP:Port / PIN)
                if (sameRoom.isHost && sameRoom.transport == FfaSameRoomTransport.LOCAL_WEB_HOST) {
                    val baseUrl = sameRoom.webHostUrls.firstOrNull() ?: "http://localhost:8080"
                    val shareUrl = if (sameRoom.webHostRequirePin && sameRoom.webHostJoinPin.isNotBlank()) {
                        "$baseUrl/?pin=${sameRoom.webHostJoinPin}"
                    } else {
                        baseUrl
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable { onToggleWebPin(!sameRoom.webHostRequirePin) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr(R.string.web_pin_toggle_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = tr(R.string.web_pin_toggle_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = sameRoom.webHostRequirePin,
                            onCheckedChange = onToggleWebPin,
                            modifier = Modifier.testTag("ffa_web_pin_toggle")
                        )
                    }

                    if (sameRoom.webHostRequirePin && sameRoom.webHostJoinPin.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = tr(R.string.web_pin_badge, sameRoom.webHostJoinPin),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                TextButton(
                                    onClick = onRegenerateWebPin,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr(R.string.web_pin_regenerate))
                                }
                            }
                        }
                    }

                    if (sameRoom.webHostUrls.isNotEmpty()) {
                        QrCodeCard(
                            url = shareUrl,
                            caption = tr(R.string.web_server_scan_qr),
                            qrSize = 172.dp
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                sameRoom.webHostUrls.forEach { url ->
                                    Text(
                                        text = url,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(shareUrl))
                                    copiedAddress = true
                                },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (copiedAddress) tr(R.string.ffa_online_code_copied) else tr(R.string.action_copy_link),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, res.getString(R.string.web_server_share_text, shareUrl))
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, res.getString(R.string.web_server_share_chooser)))
                                },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.action_share), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else if (sameRoom.isHost && sameRoom.hostAddressDisplay.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr(R.string.ffa_sameroom_host_address_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = sameRoom.hostAddressDisplay,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(sameRoom.hostAddressDisplay))
                                    copiedAddress = true
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(if (copiedAddress) tr(R.string.ffa_online_code_copied) else tr(R.string.ffa_online_copy_code_btn))
                            }
                        }
                    }
                }

                // Connected player roster
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sameRoom.players.forEach { player ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = player.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (player.isHost) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = tr(R.string.ffa_online_host_badge),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (!sameRoom.isHost) {
                    Text(
                        text = tr(R.string.ffa_online_waiting_for_host),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onLeaveRoom,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ffa_sameroom_leave_btn")
                    ) {
                        Text(tr(R.string.ffa_online_leave_btn), maxLines = 1)
                    }
                    if (sameRoom.isHost) {
                        Button(
                            onClick = onStartMatch,
                            enabled = sameRoom.players.size >= 2,
                            modifier = Modifier.weight(1.4f).defaultMinSize(minHeight = 48.dp).testTag("ffa_sameroom_start_btn")
                        ) {
                            Text(tr(R.string.ffa_online_start_match_btn), fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
        return
    }

    // ---- Transport Picker (all 4 real-time same-room options) ----
    Text(
        text = tr(R.string.ffa_sameroom_transport_heading),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val options = listOf(
            Triple(FfaSameRoomTransport.LAN_WIFI, R.string.conn_home_wifi, R.string.ffa_sameroom_lan_desc),
            Triple(FfaSameRoomTransport.LOCAL_WEB_HOST, R.string.conn_web_browser, R.string.ffa_sameroom_web_desc),
            Triple(FfaSameRoomTransport.NEARBY_OFFLINE, R.string.conn_same_room, R.string.ffa_sameroom_nearby_desc),
            Triple(FfaSameRoomTransport.USB_DIRECT, R.string.usb_direct_label, R.string.ffa_sameroom_usb_desc)
        )
        options.forEach { (transport, titleRes, descRes) ->
            val selected = sameRoom.transport == transport
            val icon = when (transport) {
                FfaSameRoomTransport.LAN_WIFI -> AppIcons.SwapHoriz
                FfaSameRoomTransport.LOCAL_WEB_HOST -> AppIcons.Language
                FfaSameRoomTransport.NEARBY_OFFLINE -> Icons.Default.Phone
                FfaSameRoomTransport.USB_DIRECT -> AppIcons.SwapHoriz
            }
            OutlinedCard(
                onClick = { onSelectTransport(transport) },
                border = BorderStroke(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.surface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    // Single-choice semantics so TalkBack says which transport is selected.
                    .semantics {
                        this.selected = selected
                        role = Role.RadioButton
                    }
                    .testTag("ffa_sameroom_opt_${transport.name.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = tr(titleRes),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = tr(descRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (selected) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    // Board format + max players for hosting
    if (showBoardFormatHeading) {
        Text(tr(R.string.ffa_board_section_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    boardFormatSelector()

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr(R.string.ffa_online_max_players_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (cnt in 2..4) {
                    FilterChip(
                        selected = maxPlayers == cnt,
                        onClick = { onSelectMaxPlayers(cnt) },
                        label = { Text(tr(R.string.ffa_online_players_chip, cnt), maxLines = 1) },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    )
                }
            }

            when (sameRoom.transport) {
                FfaSameRoomTransport.LAN_WIFI -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onStartLanHost,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ffa_lan_host_btn")
                        ) {
                            Text(tr(R.string.lan_host_game), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onStartLanDiscover,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ffa_lan_find_btn")
                        ) {
                            Text(tr(R.string.ffa_sameroom_find_lan_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (sameRoom.isDiscovering) {
                        Text(
                            text = tr(R.string.ffa_sameroom_scanning_lan),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    sameRoom.discoveredLanRooms.forEach { lobby ->
                        OutlinedButton(
                            onClick = { onConnectLanHost(lobby.host, lobby.port) },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(tr(R.string.nearby_join_room, "${lobby.serviceName} (${lobby.host}:${lobby.port})"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = lanAddressInput,
                            onValueChange = { lanAddressInput = it },
                            label = { Text(tr(R.string.ffa_sameroom_lan_addr_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("ffa_lan_addr_input")
                        )
                        FilledTonalButton(
                            onClick = {
                                val raw = lanAddressInput.trim()
                                val colon = raw.lastIndexOf(':')
                                if (colon > 0) {
                                    val host = raw.substring(0, colon)
                                    val port = raw.substring(colon + 1).toIntOrNull() ?: 0
                                    onConnectLanHost(host, port)
                                }
                            },
                            enabled = lanAddressInput.contains(':'),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("ffa_lan_connect_btn")
                        ) {
                            Text(tr(R.string.ffa_online_join_btn), fontWeight = FontWeight.Bold)
                        }
                    }
                }

                FfaSameRoomTransport.LOCAL_WEB_HOST -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable { onToggleWebPin(!sameRoom.webHostRequirePin) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr(R.string.web_pin_toggle_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.web_pin_toggle_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = sameRoom.webHostRequirePin, onCheckedChange = onToggleWebPin)
                    }
                    Button(
                        onClick = onStartLocalWebHost,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("ffa_web_host_start_btn")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.web_server_start_btn), fontWeight = FontWeight.Bold)
                    }
                }

                FfaSameRoomTransport.NEARBY_OFFLINE -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { runWithNearbyPermissions(onStartNearbyHost) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ffa_nearby_host_btn")
                        ) {
                            Text(tr(R.string.nearby_host_room), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { runWithNearbyPermissions(onStartNearbyDiscover) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ffa_nearby_find_btn")
                        ) {
                            Text(tr(R.string.nearby_find_game), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (sameRoom.isDiscovering) {
                        Text(
                            text = tr(R.string.status_nearby_scanning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    sameRoom.discoveredNearbyEndpoints.forEach { (id, name) ->
                        OutlinedButton(
                            onClick = { onJoinNearbyEndpoint(id) },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(tr(R.string.nearby_join_room, name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                FfaSameRoomTransport.USB_DIRECT -> {
                    Button(
                        onClick = onStartUsbHost,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("ffa_usb_host_btn")
                    ) {
                        Text(tr(R.string.usb_direct_host_btn), fontWeight = FontWeight.Bold)
                    }
                    if (sameRoom.statusMessage != null) {
                        Text(
                            text = sameRoom.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = usbIpInput,
                            onValueChange = { usbIpInput = it },
                            label = { Text(tr(R.string.usb_direct_ip_hint)) },
                            placeholder = { Text("192.168.42.129") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("ffa_usb_ip_input")
                        )
                        FilledTonalButton(
                            onClick = { onConnectUsbHost(usbIpInput) },
                            enabled = usbIpInput.isNotBlank(),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("ffa_usb_connect_btn")
                        ) {
                            Text(tr(R.string.usb_direct_connect_btn), fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        text = tr(R.string.ffa_sameroom_usb_port_note, UsbDirectTransport.DEFAULT_USB_TCP_PORT),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
internal fun ffaSameRoomTransportShortLabel(transport: FfaSameRoomTransport): String = when (transport) {
    FfaSameRoomTransport.LAN_WIFI -> tr(R.string.ffa_sameroom_badge_lan)
    FfaSameRoomTransport.LOCAL_WEB_HOST -> tr(R.string.ffa_sameroom_badge_web)
    FfaSameRoomTransport.NEARBY_OFFLINE -> tr(R.string.ffa_sameroom_badge_nearby)
    FfaSameRoomTransport.USB_DIRECT -> tr(R.string.ffa_sameroom_badge_usb)
}
