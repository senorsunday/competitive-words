package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.util.QrCodeEncoder

/**
 * Renders a high-contrast scannable QR code on a pure white card with a standard 4-module
 * quiet zone so phone and tablet cameras can scan the Local Wi-Fi Web Server URL reliably
 * in both Light and Dark themes (Issue #6).
 */
@Composable
fun QrCodeCard(
    url: String,
    caption: String,
    modifier: Modifier = Modifier,
    qrSize: Dp = 184.dp,
    /** What the code holds, for screen readers; defaults to describing [url] as a game address. */
    a11yDescription: String? = null
) {
    val matrix = remember(url) {
        runCatching { QrCodeEncoder.encode(url) }.getOrNull()
    } ?: return
    val a11yDesc = a11yDescription ?: tr(R.string.web_server_qr_a11y, url)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            color = Color.White,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
            shadowElevation = 2.dp
        ) {
            Canvas(
                modifier = Modifier
                    .padding(10.dp)
                    .size(qrSize)
                    .semantics { contentDescription = a11yDesc }
            ) {
                val quietModules = 4
                val totalModules = matrix.size + quietModules * 2
                val modulePx = minOf(size.width, size.height) / totalModules.toFloat()
                val offsetX = (size.width - modulePx * totalModules) / 2f
                val offsetY = (size.height - modulePx * totalModules) / 2f

                // Pure white quiet zone + background
                drawRect(Color.White, Offset.Zero, size)

                // Crisp black QR modules (slight +0.35px overlap avoids hairline anti-alias seams)
                val drawSize = Size(modulePx + 0.35f, modulePx + 0.35f)
                for (y in 0 until matrix.size) {
                    for (x in 0 until matrix.size) {
                        if (matrix.isDark(x, y)) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(
                                    offsetX + (x + quietModules) * modulePx,
                                    offsetY + (y + quietModules) * modulePx
                                ),
                                size = drawSize
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = caption,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
