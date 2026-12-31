package com.competitivewords.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.competitivewords.app.R
import com.competitivewords.core.util.QrCodeEncoder
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reusable high-contrast QR Code display dialog for QR Join Invites (`CWJ2:`) and
 * QR Turn Transfers (`CWT3:`). Automatically encodes payloads up to 666 bytes using
 * pure-Kotlin ISO/IEC 18004 Versions 1–20!
 */
@Composable
fun QrCodeDisplayDialog(
    title: String,
    subtitle: String,
    payload: String,
    onScanAnother: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val qrMatrix = remember(payload) {
        runCatching { QrCodeEncoder.encode(payload) }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (qrMatrix != null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .size(260.dp)
                            .testTag("qr_display_canvas")
                    ) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp)
                        ) {
                            val modules = qrMatrix.size
                            // Four blank modules on every side (the QR quiet zone), as in QrCodeCard.
                            val quietModules = 4
                            val cell = minOf(size.width, size.height) / (modules + quietModules * 2).toFloat()
                            val offsetX = (size.width - cell * modules) / 2f
                            val offsetY = (size.height - cell * modules) / 2f
                            for (y in 0 until modules) {
                                for (x in 0 until modules) {
                                    if (qrMatrix.isDark(x, y)) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset(offsetX + x * cell, offsetY + y * cell),
                                            size = Size(cell + 0.5f, cell + 0.5f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(R.string.qr_payload_too_large),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                if (onScanAnother != null) {
                    FilledTonalButton(
                        onClick = onScanAnother,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("qr_switch_to_scan_btn")
                    ) {
                        Text(tr(R.string.qr_scan_btn))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) { Text(tr(R.string.action_close)) }
        }
    )
}

/**
 * In-app CameraX + ZXing QR Code Scanner dialog for scanning QR Join Invites,
 * QR Turn Transfers, and Resume-from-QR codes — with runtime CAMERA permission handling
 * and a manual code paste fallback if camera access is unavailable or denied.
 */
@Composable
fun QrScannerDialog(
    title: String,
    subtitle: String,
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var manualCode by remember { mutableStateOf("") }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPerm = granted
    }
    // One result per dialog: the camera, manual Import and Cancel all go through this main-thread gate.
    val handledOnce = remember { AtomicBoolean(false) }
    // Analyzer-side only: stops decoding further frames once one has been queued for the gate.
    val frameQueued = remember { AtomicBoolean(false) }
    val dialogOpen = remember { AtomicBoolean(true) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val cameraBinding = remember {
        java.util.concurrent.atomic.AtomicReference<Pair<ProcessCameraProvider, List<androidx.camera.core.UseCase>>?>(null)
    }

    fun finishWith(result: String?) {
        if (!handledOnce.compareAndSet(false, true)) return
        dialogOpen.set(false)
        if (result != null) onScanned(result) else onDismiss()
    }

    DisposableEffect(Unit) {
        onDispose {
            dialogOpen.set(false)
            // Use cases are bound to the host's lifecycle owner, not the PreviewView: release ours.
            cameraBinding.getAndSet(null)?.let { (provider, useCases) ->
                useCases.filterIsInstance<ImageAnalysis>().forEach { it.clearAnalyzer() }
                val _ = runCatching { provider.unbind(*useCases.toTypedArray()) }
            }
            analysisExecutor.shutdownNow()
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    AlertDialog(
        onDismissRequest = { finishWith(null) },
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (hasCameraPerm) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black)
                            .testTag("qr_camera_preview")
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                val previewView = PreviewView(ctx).apply {
                                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                }
                                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                                cameraProviderFuture.addListener({
                                    if (!dialogOpen.get()) return@addListener
                                    val cameraProvider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@addListener
                                    val preview = Preview.Builder().build().also {
                                        it.surfaceProvider = previewView.surfaceProvider
                                    }
                                    val reader = QRCodeReader()
                                    val hints = mapOf(DecodeHintType.TRY_HARDER to true)
                                    val analysis = ImageAnalysis.Builder()
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        .build()
                                    analysis.setAnalyzer(analysisExecutor) { proxy: ImageProxy ->
                                        try {
                                            if (handledOnce.get() || frameQueued.get()) return@setAnalyzer
                                            val yPlane = proxy.planes.firstOrNull() ?: return@setAnalyzer
                                            val buf = yPlane.buffer
                                            val data = ByteArray(buf.remaining())
                                            buf.get(data)
                                            val source = PlanarYUVLuminanceSource(
                                                data,
                                                yPlane.rowStride,
                                                proxy.height,
                                                0,
                                                0,
                                                proxy.width,
                                                proxy.height,
                                                false
                                            )
                                            val bitmap = BinaryBitmap(HybridBinarizer(source))
                                            val decoded = runCatching { reader.decode(bitmap, hints) }.getOrNull()
                                            val text = decoded?.text?.trim()
                                            if (!text.isNullOrBlank() && frameQueued.compareAndSet(false, true)) {
                                                ContextCompat.getMainExecutor(ctx).execute {
                                                    // Dropped by the gate if Cancel or Import already finished the dialog.
                                                    if (dialogOpen.get()) finishWith(text)
                                                }
                                            }
                                        } finally {
                                            reader.reset()
                                            proxy.close()
                                        }
                                    }
                                    try {
                                        cameraProvider.unbindAll()
                                        cameraProvider.bindToLifecycle(
                                            lifecycleOwner,
                                            CameraSelector.DEFAULT_BACK_CAMERA,
                                            preview,
                                            analysis
                                        )
                                        cameraBinding.set(cameraProvider to listOf(preview, analysis))
                                    } catch (_: Throwable) {}
                                }, ContextCompat.getMainExecutor(ctx))
                                previewView
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = tr(R.string.qr_camera_permission_needed),
                                style = MaterialTheme.typography.bodySmall
                            )
                            FilledTonalButton(
                                onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.qr_grant_camera_btn)) }
                        }
                    }
                }

                // Graceful manual code paste fallback
                OutlinedTextField(
                    value = manualCode,
                    onValueChange = { manualCode = it },
                    label = { Text(tr(R.string.qr_manual_paste_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            if (manualCode.isNotBlank()) {
                Button(
                    onClick = { finishWith(manualCode.trim()) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_import)) }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { finishWith(null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) { Text(tr(R.string.action_cancel)) }
        }
    )
}
