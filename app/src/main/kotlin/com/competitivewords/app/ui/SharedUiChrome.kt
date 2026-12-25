package com.competitivewords.app.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.util.UhfAcousticModem

/**
 * Unified top app bar shared across all mode setup, active match, and solo challenge screens.
 * Ensures consistent ExtraBold title typography, optional subtitle, and 48.dp back navigation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppScreenTopBar(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    backTestTag: String? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        title = {
            if (subtitle.isNullOrBlank()) {
                Text(
                    text = title,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Column {
                    Text(
                        text = title,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .then(if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = tr(R.string.action_back)
                )
            }
        },
        actions = actions
    )
}

/**
 * Unified Pass-and-Play privacy handoff card with Lock badge, incoming player title,
 * optional status pill (such as a paused decay timer), and full-width 56.dp Ready CTA.
 */
@Composable
internal fun PassAndPlayHandoffCard(
    title: String,
    subtitle: String,
    readyButtonText: String,
    onReady: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    cardTestTag: String? = null,
    readyButtonTestTag: String? = null
) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        ),
        modifier = modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .then(if (cardTestTag != null) Modifier.testTag(cardTestTag) else Modifier)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                textAlign = TextAlign.Center
            )
            if (badgeText != null) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiary,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onTertiary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
            Button(
                onClick = onReady,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 120.dp, minHeight = 56.dp)
                    .then(if (readyButtonTestTag != null) Modifier.testTag(readyButtonTestTag) else Modifier)
            ) {
                Text(
                    text = readyButtonText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * Full-screen opaque Pass-and-Play privacy handoff overlay shared by Classic Match,
 * Growing Board, and Item Mode.
 */
@Composable
internal fun PassAndPlayHandoffOverlay(
    title: String,
    subtitle: String,
    readyButtonText: String,
    onReady: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    coverTestTag: String? = null,
    readyButtonTestTag: String? = null
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxSize()
            .then(if (coverTestTag != null) Modifier.testTag(coverTestTag) else Modifier)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            PassAndPlayHandoffCard(
                title = title,
                subtitle = subtitle,
                readyButtonText = readyButtonText,
                onReady = onReady,
                badgeText = badgeText,
                readyButtonTestTag = readyButtonTestTag
            )
        }
    }
}

/**
 * Unified Blank Tile letter chooser dialog with 48.dp-accessible adaptive grid cells
 * and scrollable bounds so large alphabets never clip.
 */
@Composable
internal fun BlankTilePickerDialog(
    symbols: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    enabled: Boolean = true
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = tr(R.string.match_blank_picker_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(48.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
            ) {
                items(symbols) { sym ->
                    FilledTonalButton(
                        onClick = { onSelect(sym) },
                        enabled = enabled,
                        contentPadding = PaddingValues(4.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text(
                            text = sym,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        },
        confirmButton = {},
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

/**
 * Shared in-game multiplayer transport & turn-sync status bar used by Growing Board and Item Mode.
 * Supports UHF acoustic transceiver mode, Cloud/LAN/Web/WebRTC status, and SMS/QR/NFC turn exchange.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MultiplayerMatchSyncBar(
    connectionMode: ConnectionMode,
    activeSeatName: String,
    isLocalTurn: Boolean,
    detailLabel: String?,
    uhfBand: UhfAcousticModem.UhfBand,
    onSetUhfBand: (UhfAcousticModem.UhfBand) -> Unit,
    onExportUhfBytes: () -> ByteArray?,
    onImportUhfBytes: (ByteArray) -> Boolean,
    onExportMessageTurn: () -> Pair<String, String>?,
    onOpenImportDialog: () -> Unit,
    onOpenQrDialog: () -> Unit,
    onOpenNfcDialog: () -> Unit,
    tagPrefix: String
) {
    val context = LocalContext.current
    val appRes = LocalAppResources.current

    if (connectionMode == ConnectionMode.UHF_RADIO) {
        UhfMatchTransceiverBar(
            activePlayerName = activeSeatName,
            selectedBand = uhfBand,
            onToggleBand = {
                val next = when (uhfBand) {
                    UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC -> UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK
                    UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK -> UhfAcousticModem.UhfBand.NARROWBAND_VOICE
                    UhfAcousticModem.UhfBand.NARROWBAND_VOICE -> UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC
                }
                onSetUhfBand(next)
            },
            onExportTurnBytes = onExportUhfBytes,
            onImportTurnBytes = onImportUhfBytes,
            onOpenNfcHandoff = onOpenNfcDialog,
            onOpenQrTurn = onOpenQrDialog
        )
        return
    }

    Surface(
        color = if (isLocalTurn) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
        },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_mp_sync_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        append(AppLocalization.connectionModeLabel(appRes, connectionMode))
                        if (!detailLabel.isNullOrBlank()) append(" · ").append(detailLabel)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isLocalTurn) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (isLocalTurn) {
                        tr(R.string.item_mp_your_turn, activeSeatName)
                    } else {
                        tr(R.string.item_mp_waiting_for_player, activeSeatName)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (isLocalTurn) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    maxLines = 1
                )
            }
            if (connectionMode == ConnectionMode.SMS_MMS_RCS) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            val exported = onExportMessageTurn() ?: return@FilledTonalButton
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, exported.second)
                            }
                            context.startActivity(
                                Intent.createChooser(shareIntent, appRes.getString(R.string.item_mp_share_turn_btn))
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_mp_share_turn_btn")
                    ) {
                        Text(tr(R.string.item_mp_share_turn_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onOpenImportDialog,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_mp_import_turn_btn")
                    ) {
                        Text(tr(R.string.item_mp_import_turn_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onOpenQrDialog,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_mp_qr_btn")
                    ) {
                        Text(tr(R.string.item_mp_qr_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onOpenNfcDialog,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_mp_nfc_btn")
                    ) {
                        Text(tr(R.string.item_mp_nfc_btn), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Shared dialog host for Message Turn Import, QR Display, QR Scanner, and NFC Handoff
 * across Growing Board and Item Mode.
 */
@Composable
internal fun TurnTransferDialogsHost(
    showImportDialog: Boolean,
    showQrDisplayDialog: Boolean,
    showQrScanDialog: Boolean,
    showNfcDialog: Boolean,
    deepLinkPrefix: String,
    exportCodeProvider: () -> String,
    onImportPayload: (String) -> Boolean,
    onDismissImport: () -> Unit,
    onDismissQrDisplay: () -> Unit,
    onSwitchQrToScan: () -> Unit,
    onDismissQrScan: () -> Unit,
    onDismissNfc: () -> Unit
) {
    if (showImportDialog) {
        MessageTurnImportDialog(
            onImport = onImportPayload,
            onDismiss = onDismissImport
        )
    }

    if (showQrDisplayDialog) {
        val qrCode = exportCodeProvider()
        if (qrCode.isNotEmpty()) {
            QrCodeDisplayDialog(
                title = tr(R.string.qr_turn_dialog_title),
                subtitle = tr(R.string.qr_turn_dialog_subtitle),
                payload = qrCode,
                onScanAnother = onSwitchQrToScan,
                onDismiss = onDismissQrDisplay
            )
        }
    }

    if (showQrScanDialog) {
        QrScannerDialog(
            title = tr(R.string.qr_scan_dialog_title),
            subtitle = tr(R.string.qr_scan_dialog_subtitle),
            onScanned = { scanned ->
                if (onImportPayload(scanned)) {
                    onDismissQrScan()
                } else {
                    onDismissQrScan()
                }
            },
            onDismiss = onDismissQrScan
        )
    }

    if (showNfcDialog) {
        val code = exportCodeProvider()
        val uri = if (code.isNotEmpty()) "$deepLinkPrefix$code" else ""
        NfcJoinAndHandoffDialog(
            title = tr(R.string.nfc_turn_handoff_title),
            outboundPayloadText = uri,
            outboundDeepLinkUri = uri,
            onPayloadReceived = onImportPayload,
            onDismiss = onDismissNfc
        )
    }
}

/** For news about something the current screen has no place for, such as a link that couldn't be opened. */
internal fun showLongToast(context: android.content.Context, text: String) {
    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
}
