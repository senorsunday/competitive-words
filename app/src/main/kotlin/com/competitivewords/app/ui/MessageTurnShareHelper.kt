package com.competitivewords.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import java.io.File
import java.io.FileOutputStream

/**
 * Zero-permission SMS / MMS / RCS turn sharing utilities.
 *
 * Uses standard Android [Intent.ACTION_SENDTO] (`smsto:`) for direct SMS/RCS messaging
 * and [Intent.ACTION_SEND] (`image/png` + `EXTRA_TEXT`) for MMS/RCS with a live board snapshot,
 * requiring zero restricted SMS permissions.
 */
object MessageTurnShareHelper {

    fun sendViaSmsRcs(context: Context, messageBody: String): Boolean {
        val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
            putExtra("sms_body", messageBody)
        }
        return runCatching {
            // resolveActivity can miss SMS apps on Android 11+ (package visibility), so try the
            // SMS intent first and use the generic chooser only if no app takes it.
            try {
                context.startActivity(smsIntent)
            } catch (_: android.content.ActivityNotFoundException) {
                val fallback = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, messageBody)
                }
                context.startActivity(Intent.createChooser(fallback, null))
            }
            true
        }.getOrDefault(false)
    }

    fun sendViaMmsRcsWithBoard(
        context: Context,
        match: MatchState,
        messageBody: String,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY
    ): Boolean {
        return runCatching {
            val bmp = renderCompactBoardBitmap(match, boardTheme, tileTheme)
            val dir = File(context.cacheDir, "replays").apply { mkdirs() }
            val safeId = match.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifEmpty { "turn" }
            ShareCacheFiles.pruneStale(dir)
            val outFile = File(dir, "turn_${safeId}_t${match.turnNumber}_${ShareCacheFiles.uniqueToken()}.png")
            try {
                val encoded = FileOutputStream(outFile).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 92, fos)
                }
                if (!encoded) {
                    outFile.delete()
                    error("PNG encoding failed")
                }
            } finally {
                bmp.recycle()
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val mmsIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, messageBody)
                putExtra("sms_body", messageBody)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(mmsIntent, null))
            true
        }.getOrDefault(false)
    }

    fun shareViaAnyMessenger(context: Context, subject: String, messageBody: String): Boolean {
        return runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, messageBody)
            }
            context.startActivity(Intent.createChooser(sendIntent, null))
            true
        }.getOrDefault(false)
    }

    private fun renderCompactBoardBitmap(
        match: MatchState,
        boardTheme: BoardTheme,
        tileTheme: TileTheme
    ): Bitmap {
        val width = 720
        val height = 820
        val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Bitmap.createBitmap(
                width,
                height,
                Bitmap.Config.ARGB_8888,
                true,
                ColorSpace.get(ColorSpace.Named.SRGB)
            )
        } else {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFF0E2924.toInt())

        val headerBg = Paint().apply { color = 0xFF143C34.toInt() }
        canvas.drawRect(0f, 0f, width.toFloat(), 96f, headerBg)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(match.ruleset.name.take(28), 24f, 40f, titlePaint)

        val scoreLine = match.seats.joinToString("  •  ") {
            "${it.displayName}: ${match.scores[it.seatIndex] ?: 0}"
        }
        val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4D58D.toInt()
            textSize = 22f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(scoreLine.take(46), 24f, 78f, scorePaint)

        drawBoard(
            canvas = canvas,
            board = match.board,
            lastTurn = match.turnHistory.lastOrNull()?.turnNumber,
            left = 20f,
            top = 112f,
            size = 680f,
            boardTheme = boardTheme,
            tileTheme = tileTheme,
            hideMystery = match.ruleset.mysteryBonusSquares &&
                match.status != com.competitivewords.core.model.MatchStatus.FINISHED
        )
        return bmp
    }

    private fun drawBoard(
        canvas: Canvas,
        board: Board,
        lastTurn: Int?,
        left: Float,
        top: Float,
        size: Float,
        boardTheme: BoardTheme,
        tileTheme: TileTheme,
        hideMystery: Boolean = false
    ) {
        val cols = board.width.coerceAtLeast(1)
        val rows = board.height.coerceAtLeast(1)
        val cell = minOf(size / cols, size / rows)
        val ox = left + (size - cell * cols) / 2f
        val oy = top + (size - cell * rows) / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = 0x55000000
        }
        val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = 0xFFF59E0B.toInt()
        }
        val tileFace = BoardPalette.tileFaceColor(tileTheme).toArgb()
        val tileInk = (BoardPalette.tileTextHex(tileTheme) or 0xFF000000L).toInt()
        val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tileInk
            textAlign = Paint.Align.CENTER
            textSize = (cell * 0.56f).coerceIn(10f, 34f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val mysteryColor = BoardPalette.mysteryBonusColor(highContrast = false).toArgb()
        val mysteryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = (cell * 0.48f).coerceIn(9f, 28f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val c = Coord(x, y)
                val rx = ox + x * cell
                val ry = oy + y * cell
                val rect = RectF(rx + 1f, ry + 1f, rx + cell - 1f, ry + cell - 1f)
                val placed = board.placedTiles[c]
                if (placed != null) {
                    val isLatest = lastTurn != null && placed.placedOnTurn == lastTurn
                    fillPaint.color = if (isLatest) 0xFFFFE599.toInt() else tileFace
                    val radius = (cell * 0.14f).coerceIn(2f, 6f)
                    canvas.drawRoundRect(rect, radius, radius, fillPaint)
                    canvas.drawRoundRect(rect, radius, radius, if (isLatest) highlightPaint else borderPaint)
                    val base = ry + cell * 0.5f - (letterPaint.descent() + letterPaint.ascent()) / 2f
                    // The pale last-turn highlight needs dark ink whatever the tile theme's ink is.
                    letterPaint.color = if (isLatest) 0xFF1A1A1A.toInt() else tileInk
                    canvas.drawText(placed.tile.effectiveSymbol, rx + cell * 0.5f, base, letterPaint)
                } else {
                    val bonus = board.bonusAt(c)
                    val isHiddenMystery = hideMystery &&
                        bonus != BonusSquareType.NONE &&
                        bonus != BonusSquareType.BLOCKED
                    fillPaint.color = when {
                        bonus == BonusSquareType.BLOCKED -> 0xFF1F2937.toInt()
                        isHiddenMystery -> mysteryColor
                        else -> BoardPalette.bonusColor(bonus, dark = true, highContrast = false, boardTheme = boardTheme).toArgb()
                    }
                    canvas.drawRect(rect, fillPaint)
                    canvas.drawRect(rect, borderPaint)
                    if (isHiddenMystery && cell >= 12f) {
                        val base = ry + cell * 0.5f - (mysteryPaint.descent() + mysteryPaint.ascent()) / 2f
                        canvas.drawText("?", rx + cell * 0.5f, base, mysteryPaint)
                    }
                }
            }
        }
    }
}

@Composable
fun MessageTurnSendDialog(
    match: MatchState,
    turnCode: String,
    smsBody: String,
    boardTheme: BoardTheme,
    tileTheme: TileTheme,
    onDismiss: () -> Unit,
    /** Called when the player actually sends, shares or copies the turn (not on Cancel). */
    onSent: () -> Unit = {}
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current
    val useWebRedirect = LocalUseWebRedirectLinks.current
    val onToggleWebRedirect = LocalOnSetUseWebRedirectLinks.current
    var sendFailed by remember { mutableStateOf(false) }
    val activeSmsBody = remember(match, turnCode, useWebRedirect, smsBody) {
        if (turnCode.isNotBlank()) {
            com.competitivewords.core.util.MessageTurnCodec.formatShareMessage(
                state = match,
                code = turnCode,
                linkFormat = currentShareLinkFormat(useWebRedirect)
            )
        } else {
            smsBody
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.sms_turn_send_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    tr(R.string.sms_turn_send_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ShareLinkFormatSelector(
                    useWebRedirect = useWebRedirect,
                    onToggle = onToggleWebRedirect,
                    compact = true,
                    tagPrefix = "sms_dialog_link_format"
                )
                if (sendFailed) {
                    Text(
                        tr(R.string.sms_turn_send_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Button(
                    onClick = {
                        if (MessageTurnShareHelper.sendViaSmsRcs(context, activeSmsBody)) {
                            onSent()
                            onDismiss()
                        } else {
                            sendFailed = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sms_turn_send_sms_btn")
                ) {
                    Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.sms_turn_send_sms_btn))
                }
                FilledTonalButton(
                    onClick = {
                        val sent = MessageTurnShareHelper.sendViaMmsRcsWithBoard(
                            context = context,
                            match = match,
                            messageBody = activeSmsBody,
                            boardTheme = boardTheme,
                            tileTheme = tileTheme
                        )
                        if (sent) {
                            onSent()
                            onDismiss()
                        } else {
                            sendFailed = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sms_turn_send_mms_btn")
                ) {
                    Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.sms_turn_send_mms_btn))
                }
                FilledTonalButton(
                    onClick = {
                        if (MessageTurnShareHelper.shareViaAnyMessenger(context, match.ruleset.name, activeSmsBody)) {
                            onSent()
                            onDismiss()
                        } else {
                            sendFailed = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sms_turn_share_any_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.sms_turn_share_any_btn))
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(activeSmsBody))
                        Toast.makeText(
                            context,
                            res.getString(R.string.sms_turn_copied_toast),
                            Toast.LENGTH_SHORT
                        ).show()
                        onSent()
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sms_turn_copy_btn")
                ) {
                    Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.sms_turn_copy_btn))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.action_close)) }
        }
    )
}

@Composable
fun MessageTurnImportDialog(
    onImport: (String) -> Boolean,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.sms_turn_import_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(R.string.sms_turn_import_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        showError = false
                    },
                    label = { Text(tr(R.string.sms_turn_import_hint)) },
                    minLines = 3,
                    maxLines = 5,
                    isError = showError,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sms_turn_import_input")
                )
                OutlinedButton(
                    onClick = {
                        val clip = clipboard.getText()?.text
                        if (!clip.isNullOrBlank()) {
                            input = clip
                            showError = false
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                ) {
                    Text(tr(R.string.sms_turn_paste_clipboard_btn))
                }
                if (showError) {
                    Text(
                        tr(R.string.sms_turn_import_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (onImport(input)) {
                        onDismiss()
                    } else {
                        showError = true
                    }
                },
                enabled = input.isNotBlank(),
                modifier = Modifier.testTag("sms_turn_import_confirm_btn")
            ) {
                Text(tr(R.string.sms_turn_import_btn))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.action_cancel)) }
        }
    )
}
