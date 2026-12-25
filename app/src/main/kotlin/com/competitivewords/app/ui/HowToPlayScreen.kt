package com.competitivewords.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HowToPlayScreen(
    onBack: () -> Unit
) {
    var showMultiplayerGuide by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.guide_screen_title),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.action_back))
                    }
                }
            )
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Section 1: Forming Words & Scoring
            GuideSectionCard(
                title = tr(R.string.guide_sec_basics_title),
                body = tr(R.string.guide_sec_basics_body)
            )

            // Section 2: Bonus Squares & Full-Rack Bingo (with visual legend)
            GuideSectionCard(
                title = tr(R.string.guide_sec_bonus_title),
                body = tr(R.string.guide_sec_bonus_body)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BonusLegendBadge("2L", BoardPalette.DoubleLetterBg, Modifier.weight(1f))
                    BonusLegendBadge("3L", BoardPalette.TripleLetterBg, Modifier.weight(1f))
                    BonusLegendBadge("2W", BoardPalette.DoubleWordBg, Modifier.weight(1f))
                    BonusLegendBadge("3W", BoardPalette.TripleWordBg, Modifier.weight(1f))
                }
            }

            // Section 3: Wrapped Boards (Cylinder & Torus) with mini Canvas illustration
            GuideSectionCard(
                title = tr(R.string.guide_sec_wrap_title),
                body = tr(R.string.guide_sec_wrap_body)
            ) {
                WrapTopologyMiniDiagram(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                )
            }

            // Section 4: Challenges & Honor Rules
            GuideSectionCard(
                title = tr(R.string.guide_sec_challenge_title),
                body = tr(R.string.guide_sec_challenge_body)
            )

            // Section 5: 4-Way Directions & Mirror/Palindrome House Rules
            GuideSectionCard(
                title = tr(R.string.guide_four_way_title),
                body = tr(R.string.guide_four_way_body)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    BonusLegendBadge("→", MaterialTheme.colorScheme.primary, Modifier.widthIn(min = 54.dp))
                    BonusLegendBadge("↓", MaterialTheme.colorScheme.primary, Modifier.widthIn(min = 54.dp))
                    BonusLegendBadge("←", BoardPalette.TripleLetterBg, Modifier.widthIn(min = 54.dp))
                    BonusLegendBadge("↑", BoardPalette.TripleLetterBg, Modifier.widthIn(min = 54.dp))
                    BonusLegendBadge("↔×2", BoardPalette.DoubleWordBg, Modifier.widthIn(min = 68.dp))
                    BonusLegendBadge("×3", BoardPalette.TripleWordBg, Modifier.widthIn(min = 58.dp))
                }
            }

            // Section 6: Offline/Online Play Modes, Hints & Elo Ratings
            GuideSectionCard(
                title = tr(R.string.guide_modes_rating_title),
                body = tr(
                    if (LocalCloudAccountAvailable.current) R.string.guide_modes_rating_body
                    else R.string.guide_modes_rating_body_no_cloud
                )
            )

            // Section 7: Multiplayer Options — Power, Audio, Security & Privacy Implications
            GuideSectionCard(
                title = tr(R.string.mp_guide_title),
                body = tr(R.string.mp_guide_subtitle)
            ) {
                FilledTonalButton(
                    onClick = { showMultiplayerGuide = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("guide_mp_implications_btn")
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.mp_guide_open_btn))
                }
            }
        }
    }

    if (showMultiplayerGuide) {
        MultiplayerImplicationsDialog(
            onDismiss = { showMultiplayerGuide = false }
        )
    }
}

@Composable
private fun GuideSectionCard(
    title: String,
    body: String,
    visual: (@Composable () -> Unit)? = null
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            if (visual != null) {
                visual()
            }
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BonusLegendBadge(code: String, bg: Color, modifier: Modifier = Modifier) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.height(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                code,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
        }
    }
}

@Composable
private fun WrapTopologyMiniDiagram(modifier: Modifier = Modifier) {
    val surfaceBg = MaterialTheme.colorScheme.surfaceVariant
    val gridColor = MaterialTheme.colorScheme.outline
    Canvas(modifier = modifier) {
        val cols = 7
        val cell = minOf(size.width / cols, size.height)
        val totalW = cell * cols
        val startX = (size.width - totalW) / 2f
        val topY = (size.height - cell) / 2f

        // "CAT" wraps across the seam: C and A sit at the right edge of the live row and T at
        // the left. Each faded ghost column mirrors the live column on the opposite edge.
        val liveLetters = listOf("T", "", "", "C", "A")
        val letters = listOf(liveLetters.last()) + liveLetters + listOf(liveLetters.first())
        val isGhost = List(cols) { it == 0 || it == cols - 1 }
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
        val letterPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
            textSize = cell * 0.5f
        }

        for (i in 0 until cols) {
            val x = startX + i * cell
            val alpha = if (isGhost[i]) 0.35f else 1f
            drawRect(surfaceBg.copy(alpha = alpha), Offset(x, topY), Size(cell, cell))
            drawRect(gridColor.copy(alpha = alpha), Offset(x, topY), Size(cell, cell), style = Stroke(2f))
            if (letters[i].isNotEmpty()) {
                drawRect(
                    BoardPalette.TileFaceDraft.copy(alpha = alpha),
                    Offset(x + 4f, topY + 4f),
                    Size(cell - 8f, cell - 8f)
                )
                letterPaint.color = BoardPalette.TileText.copy(alpha = alpha).toArgb()
                val baseline = topY + cell / 2f - (letterPaint.descent() + letterPaint.ascent()) / 2f
                drawContext.canvas.nativeCanvas.drawText(letters[i], x + cell / 2f, baseline, letterPaint)
            }
        }
        // Green wrap seams between ghost cols and live board
        val seamLeft = startX + cell
        val seamRight = startX + (cols - 1) * cell
        drawLine(BoardPalette.WrapSeamLine, Offset(seamLeft, topY - 4f), Offset(seamLeft, topY + cell + 4f), 6f, pathEffect = dash)
        drawLine(BoardPalette.WrapSeamLine, Offset(seamRight, topY - 4f), Offset(seamRight, topY + cell + 4f), 6f, pathEffect = dash)
    }
}
